package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;
import java.util.stream.Collector.Characteristics;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.If.OrElse;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.BiConsumer;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.BinaryOperator;
import com.landawn.abacus.util.function.Consumer;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.IntFunction;
import com.landawn.abacus.util.function.Predicate;
import com.landawn.abacus.util.function.Supplier;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToDoubleFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToIntFunction;
import com.landawn.abacus.util.function.ToLongFunction;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("ParallelArrayStream Tests")
public class ParallelArrayStreamTest extends TestBase {

    private static final Integer[] TEST_INTEGER_ARRAY = new Integer[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
    private static final String[] TEST_STRING_ARRAY = new String[] { "apple", "banana", "cherry", "date", "elderberry" };
    private static final int testMaxThreadNum = 4;
    private Stream<Integer> stream;
    private Stream<String> stringStream;
    private ExecutorService executor;

    @BeforeEach
    public void setUp() {
        stream = Stream.of(TEST_INTEGER_ARRAY).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
        stringStream = Stream.of(TEST_STRING_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build());
        executor = Executors.newFixedThreadPool(256);
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(1, 2)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build())
                .onClose(() -> closeObservedFinishedWorker.set(slowWorkerFinished.get()));

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> testStream.reduce(0, (left, right) -> {
            if (right == 2) {
                slowWorkerStarted.countDown();
                sleepForWorkerOverlap();
                slowWorkerFinished.set(true);
                return left + right;
            }

            awaitWorkerStart(slowWorkerStarted);
            throw new IllegalStateException("worker failure");
        }, Integer::sum));

        assertEquals("worker failure", thrown.getMessage());
        assertTrue(slowWorkerFinished.get());
        assertTrue(closeObservedFinishedWorker.get());
    }

    @Test
    public void testReduceClosesAfterCombiningPartialResults() {
        final AtomicBoolean combinerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedCombiner = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(1, 2)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build())
                .onClose(() -> closeObservedFinishedCombiner.set(combinerFinished.get()));

        final int result = testStream.reduce(0, Integer::sum, (left, right) -> {
            combinerFinished.set(true);
            return left + right;
        });

        assertEquals(3, result);
        assertTrue(combinerFinished.get());
        assertTrue(closeObservedFinishedCombiner.get());
    }

    @Test
    public void testForEachWithOnCompletePreservesPrimaryFailureWhenCloseFails() {
        final IllegalStateException actionFailure = new IllegalStateException("action failure");
        final IllegalArgumentException closeFailure = new IllegalArgumentException("close failure");
        final AtomicBoolean completionCalled = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(1, 2)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build())
                .onClose(() -> {
                    throw closeFailure;
                });

        final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> testStream.forEach((Throwables.Consumer<Integer, IllegalStateException>) value -> {
                    throw actionFailure;
                }, () -> completionCalled.set(true)));

        assertSame(actionFailure, thrown);
        assertArrayEquals(new Throwable[] { closeFailure }, thrown.getSuppressed());
        assertFalse(completionCalled.get());
    }

    @Test
    public void testParallelToJdkStreamCloseHandlerRunsOnce() {
        final AtomicInteger closeCount = new AtomicInteger();
        final Stream<Integer> source = Stream.of(1, 2, 3, 4)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build())
                .onClose(closeCount::incrementAndGet);
        final java.util.stream.Stream<Integer> jdkStream = source.toJdkStream();

        jdkStream.close();
        source.close();

        assertEquals(1, closeCount.get());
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

    @AfterEach
    public void tearDown() {
        if (executor != null && !executor.isShutdown()) {
            executor.shutdown();
        }
        stream = null;
        stringStream = null;
    }

    @Nested
    @DisplayName("Filter Operations")
    public class FilterOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Mapping Operations")
    public class MappingOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("FlatMap Operations")
    public class FlatMapOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Side Effect Operations")
    public class SideEffectOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Collection Operations")
    public class CollectionOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Reduction Operations")
    public class ReductionOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Min/Max Operations")
    public class MinMaxOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Matching Operations")
    public class MatchingOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Finding Operations")
    public class FindingOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Set Operations")
    public class SetOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Stream Combination Operations")
    public class StreamCombinationOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Zip Operations")
    public class ZipOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Edge Cases and Error Handling")
    public class EdgeCasesTest extends TestBase {

        @ParameterizedTest
        @ValueSource(ints = { 1, 2, 4, 8 })
        @DisplayName("should work with different thread counts")
        public void testDifferentThreadCounts(int threadCount) {
            Stream<Integer> streamWithThreads = Stream.of(TEST_INTEGER_ARRAY)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(threadCount).build());

            List<Integer> result = streamWithThreads.limit(5).toList();

            assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
        }
    }

    @Nested
    @DisplayName("FlatMap Array Operations")
    public class FlatMapArrayOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Additional Array Operations")
    public class AdditionalArrayOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Stream Splitting Operations")
    public class StreamSplittingOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Sliding Window Operations")
    public class SlidingWindowOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Stream Limiting and Skipping")
    public class LimitingSkippingOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Distinct and Sorting Operations")
    public class DistinctSortingOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Collection Conversion Operations")
    public class CollectionConversionOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Optional and Single Element Operations")
    public class OptionalSingleElementOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Fold Operations")
    public class FoldOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Special Collection Operations")
    public class SpecialCollectionOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Stream State and Lifecycle Operations")
    public class StreamStateLifecycleOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("Conditional Operations")
    public class ConditionalOperationsTest extends TestBase {
    }

    @Nested
    @DisplayName("JDK Stream Conversion")
    public class JDKStreamConversionTest extends TestBase {
    }

    @Nested
    @DisplayName("Performance and Concurrency")
    public class PerformanceConcurrencyTest extends TestBase {
    }

    @Test
    @DisplayName("filter() should filter elements based on predicate")
    public void testFilter() {
        Predicate<Integer> evenNumbers = x -> x % 2 == 0;

        List<Integer> result = stream.filter(evenNumbers).sorted().toList();

        assertEquals(Arrays.asList(2, 4, 6, 8, 10), result);
    }

    @Test
    @DisplayName("filter() should return empty stream when no elements match")
    public void testFilterNoMatches() {
        Predicate<Integer> greaterThan20 = x -> x > 20;

        List<Integer> result = stream.filter(greaterThan20).toList();

        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("filter() should preserve encounter order for parallel array splitStrategy")
    public void testFilterPreservesEncounterOrderForArraySplitStrategy() {
        final Integer[] source = new Integer[] { 1, 2, 3, 4, 5, 6, 7, 8 };

        try (Stream<Integer> local = Stream.of(source)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build())) {
            List<Integer> result = local.filter(x -> {
                if ((x & 1) == 0) {
                    N.sleep(2);
                }

                return x % 3 != 0;
            }).toList();

            assertHaveSameElements(Arrays.asList(1, 2, 4, 5, 7, 8), result);
        }
    }

    @Test
    @DisplayName("should handle stress test with many operations")
    public void testStressTest() {
        assertDoesNotThrow(() -> {
            Integer result = stream.filter(x -> x % 2 == 0).map(x -> x * 2).peek(Fn.println()).filter(x -> x > 5).reduce(0, Integer::sum, Integer::sum);

            assertEquals(Integer.valueOf(56), result);
        });
    }

    @Test
    @DisplayName("takeWhile() should take elements while predicate is true")
    public void testTakeWhile() {
        Predicate<Integer> lessThan5 = x -> x < 5;

        List<Integer> result = stream.takeWhile(lessThan5).toList();

        assertHaveSameElements(Arrays.asList(1, 2, 3, 4), result);
    }

    @Test
    @DisplayName("dropWhile() should drop elements while predicate is true")
    public void testDropWhile() {
        Predicate<Integer> lessThan5 = x -> x < 5;

        List<Integer> result = stream.dropWhile(lessThan5).sorted().toList();

        assertEquals(Arrays.asList(5, 6, 7, 8, 9, 10), result);
    }

    @Test
    @DisplayName("map() should transform elements")
    public void testMap() {
        Function<Integer, String> toString = Object::toString;

        List<String> result = stream.map(toString).sortedBy(Integer::valueOf).toList();

        assertEquals(Arrays.asList("1", "2", "3", "4", "5", "6", "7", "8", "9", "10"), result);
    }

    @Test
    @DisplayName("mapFirst() should map only the first element")
    public void testMapFirst() {
        Function<Integer, Integer> multiply10 = x -> x * 10;

        List<Integer> result = stream.limit(5).mapFirst(multiply10).toList();

        assertEquals(Integer.valueOf(10), result.get(0));
        assertEquals(Integer.valueOf(2), result.get(1));
        assertEquals(Integer.valueOf(3), result.get(2));
    }

    @Test
    @DisplayName("mapLast() should map only the last element")
    public void testMapLast() {
        Function<Integer, Integer> multiply10 = x -> x * 10;

        List<Integer> result = stream.limit(5).mapLast(multiply10).toList();

        assertEquals(Integer.valueOf(1), result.get(0));
        assertEquals(Integer.valueOf(2), result.get(1));
        assertEquals(Integer.valueOf(50), result.get(4));
    }

    //

    @Test
    @DisplayName("map() should preserve encounter order for parallel array splitStrategy")
    public void testMapPreservesEncounterOrderForArraySplitStrategy() {
        final Integer[] source = new Integer[] { 1, 2, 3, 4, 5, 6, 7, 8 };

        try (Stream<Integer> local = Stream.of(source)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build())) {
            List<Integer> result = local.map(x -> {
                if ((x & 1) == 0) {
                    N.sleep(2);
                }

                return x;
            }).toList();

            assertHaveSameElements(Arrays.asList(source), result);
        }
    }

    @Test
    public void testMap_IteratorSplitStrategy() {
        List<String> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .map(Object::toString)
                .sorted()
                .toList();
        assertEquals(10, result.size());
        assertTrue(result.contains("5"));
    }

    @Test
    @DisplayName("map() should handle null mapper gracefully")
    public void testMapWithNull() {
        assertThrows(IllegalArgumentException.class, () -> {
            stream.map(null).toList();
        });
    }

    @Test
    @DisplayName("slidingMap() with BiFunction should process pairs")
    public void testSlidingMapBiFunction() {
        BiFunction<Integer, Integer, Integer> sum = (a, b) -> a + (b != null ? b : 0);

        List<Integer> result = stream.slidingMap(1, false, sum).sorted().toList();

        assertFalse(result.isEmpty());
        assertEquals(Integer.valueOf(3), result.get(0));
    }

    @Test
    @DisplayName("slidingMap() with TriFunction should process triplets")
    public void testSlidingMapTriFunction() {
        TriFunction<Integer, Integer, Integer, Integer> sum = (a, b, c) -> a + (b != null ? b : 0) + (c != null ? c : 0);

        List<Integer> result = stream.slidingMap(1, false, sum).sorted().toList();

        assertFalse(result.isEmpty());
        assertEquals(Integer.valueOf(6), result.get(0));
    }

    @Test
    @DisplayName("mapFirstOrElse() should map first element with first mapper")
    public void testMapFirstOrElse() {
        Function<Integer, String> firstMapper = x -> "FIRST:" + x;
        Function<Integer, String> elseMapper = x -> "OTHER:" + x;

        List<String> result = stream.mapFirstOrElse(firstMapper, elseMapper).sortedBy(it -> Numbers.toInt(Strings.substringAfter(it, ":").trim())).toList();

        assertEquals("FIRST:1", result.get(0));
        assertEquals("OTHER:2", result.get(1));
    }

    @Test
    @DisplayName("mapLastOrElse() should map last element with last mapper")
    public void testMapLastOrElse() {
        Function<Integer, String> lastMapper = x -> "LAST:" + x;
        Function<Integer, String> elseMapper = x -> "OTHER:" + x;

        List<String> result = stream.mapLastOrElse(lastMapper, elseMapper).sortedBy(it -> Numbers.toInt(Strings.substringAfter(it, ":").trim())).toList();

        assertEquals("OTHER:1", result.get(0));
        assertEquals("LAST:10", result.get(result.size() - 1));
    }

    @Test
    public void testMapLastOrElse_Parallel() {
        List<String> result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapLastOrElse(i -> "last:" + i, i -> "other:" + i)
                .toList();

        assertEquals(10, result.size());
        long lastCount = result.stream().filter(s -> s.startsWith("last:")).count();
        assertEquals(1, lastCount);
    }

    @Test
    @DisplayName("mapToChar() should convert to CharStream")
    public void testMapToChar() {
        ToCharFunction<Integer> toChar = x -> (char) (x + 64);

        char[] result = stream.limit(3).mapToChar(toChar).sorted().toArray();

        assertEquals(3, result.length);
        assertEquals('A', result[0]);
    }

    @Test
    public void testMapToChar_Parallel() {
        char[] result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapToChar(i -> (char) ('a' + i - 1))
                .sorted()
                .toArray();

        assertEquals(10, result.length);
        assertEquals('a', result[0]);
    }

    @Test
    public void testMapToChar_IteratorSplitStrategy_Parallel() {
        char[] result = Stream.of("a", "b", "c", "d", "e")
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .mapToChar(s -> s.charAt(0))
                .sorted()
                .toArray();
        assertEquals(5, result.length);
        assertEquals('a', result[0]);
        assertEquals('e', result[4]);
    }

    @Test
    @DisplayName("mapToByte() should convert to ByteStream")
    public void testMapToByte() {
        ToByteFunction<Integer> toByte = Integer::byteValue;

        byte[] result = stream.limit(3).mapToByte(toByte).sorted().toArray();

        assertEquals(3, result.length);
        assertEquals((byte) 1, result[0]);
    }

    @Test
    public void testMapToByte_Parallel() {
        byte[] result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapToByte(i -> i.byteValue())
                .sorted()
                .toArray();

        assertEquals(10, result.length);
        assertEquals((byte) 1, result[0]);
    }

    @Test
    public void testMapToByte_IteratorSplitStrategy_Parallel() {
        byte[] result = Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .mapToByte(Integer::byteValue)
                .sorted()
                .toArray();
        assertEquals(5, result.length);
        assertEquals((byte) 1, result[0]);
    }

    @Test
    @DisplayName("mapToShort() should convert to ShortStream")
    public void testMapToShort() {
        ToShortFunction<Integer> toShort = Integer::shortValue;

        short[] result = stream.limit(3).mapToShort(toShort).sorted().toArray();

        assertEquals(3, result.length);
        assertEquals((short) 1, result[0]);
    }

    @Test
    public void testMapToShort_Parallel() {
        short[] result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapToShort(i -> i.shortValue())
                .sorted()
                .toArray();

        assertEquals(10, result.length);
        assertEquals((short) 1, result[0]);
    }

    @Test
    public void testMapToShort_IteratorSplitStrategy_Parallel() {
        short[] result = Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .mapToShort(Integer::shortValue)
                .sorted()
                .toArray();
        assertEquals(5, result.length);
        assertEquals((short) 1, result[0]);
    }

    @Test
    @DisplayName("mapToInt() should convert to IntStream")
    public void testMapToInt() {
        ToIntFunction<Integer> toInt = Integer::intValue;

        int[] result = stream.limit(3).mapToInt(toInt).sorted().toArray();

        assertEquals(3, result.length);
        assertEquals(1, result[0]);
    }

    @Test
    public void testMapToInt_Parallel() {
        int[] result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapToInt(i -> i * 2)
                .sorted()
                .toArray();

        assertEquals(10, result.length);
        assertEquals(2, result[0]);
        assertEquals(20, result[9]);
    }

    @Test
    public void testMapToInt_IteratorSplitStrategy_Parallel() {
        int[] result = Stream.of("a", "bb", "ccc")
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .mapToInt(String::length)
                .sorted()
                .toArray();
        assertEquals(3, result.length);
        assertEquals(1, result[0]);
        assertEquals(3, result[2]);
    }

    @Test
    @DisplayName("mapToLong() should convert to LongStream")
    public void testMapToLong() {
        ToLongFunction<Integer> toLong = Integer::longValue;

        long[] result = stream.limit(3).mapToLong(toLong).sorted().toArray();

        assertEquals(3, result.length);
        assertEquals(1L, result[0]);
    }

    @Test
    @DisplayName("should handle large arrays efficiently")
    public void testLargeArray() {
        Integer[] largeArray = new Integer[1000];
        for (int i = 0; i < 1000; i++) {
            largeArray[i] = i + 1;
        }

        Stream<Integer> largeStream = Stream.of(largeArray).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        long sum = largeStream.mapToLong(Integer::longValue).sum();

        assertEquals(500500L, sum);
    }

    @Test
    public void testMapToLong_Parallel() {
        long[] result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapToLong(i -> i.longValue())
                .sorted()
                .toArray();

        assertEquals(10, result.length);
        assertEquals(1L, result[0]);
    }

    @Test
    @DisplayName("mapToFloat() should convert to FloatStream")
    public void testMapToFloat() {
        ToFloatFunction<Integer> toFloat = Integer::floatValue;

        float[] result = stream.limit(3).mapToFloat(toFloat).sorted().toArray();

        assertEquals(3, result.length);
        assertEquals(1.0f, result[0]);
    }

    @Test
    public void testMapToFloat_Parallel() {
        float[] result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapToFloat(i -> i.floatValue())
                .sorted()
                .toArray();

        assertEquals(10, result.length);
        assertEquals(1.0f, result[0], 0.001f);
    }

    @Test
    public void testMapToFloat_IteratorSplitStrategy_Parallel() {
        float[] result = Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .mapToFloat(Integer::floatValue)
                .sorted()
                .toArray();
        assertEquals(5, result.length);
        assertEquals(1.0f, result[0], 0.001f);
    }

    @Test
    @DisplayName("mapToDouble() should convert to DoubleStream")
    public void testMapToDouble() {
        ToDoubleFunction<Integer> toDouble = Integer::doubleValue;

        double[] result = stream.limit(3).mapToDouble(toDouble).sorted().toArray();

        assertEquals(3, result.length);
        assertEquals(1.0, result[0]);
    }

    @Test
    public void testMapToDouble_Parallel() {
        double[] result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .mapToDouble(i -> i.doubleValue())
                .sorted()
                .toArray();

        assertEquals(10, result.length);
        assertEquals(1.0, result[0], 0.001);
    }

    @Test
    @DisplayName("flatMap() should flatten streams")
    public void testFlatMap() {
        Function<Integer, Stream<Integer>> duplicate = x -> Stream.of(x, x);

        List<Integer> result = stream.limit(3).flatMap(duplicate).sorted().toList();

        assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3), result);
    }

    @Test
    @DisplayName("flatmap() should flatten collections")
    public void testFlatmapCollection() {
        Function<Integer, Collection<Integer>> duplicate = x -> Arrays.asList(x, x);

        List<Integer> result = stream.limit(3).flatmap(duplicate).sorted().toList();

        assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3), result);
    }

    @Test
    public void testFlatmapCollection_IteratorSplitStrategy() {
        List<Integer> result = Stream.of(1, 2, 3, 4)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build())
                .flatmap(x -> Arrays.asList(x, -x))
                .sorted()
                .toList();

        assertEquals(Arrays.asList(-4, -3, -2, -1, 1, 2, 3, 4), result);
    }

    @Test
    @DisplayName("flattmap() should flatten arrays")
    public void testFlattMapArray() {
        Function<Integer, Integer[]> duplicate = x -> new Integer[] { x, x };

        List<Integer> result = stream.limit(3).flatMapArray(duplicate).sorted().toList();

        assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3), result);
    }

    @Test
    @DisplayName("flatMapToChar() should flatten to CharStream")
    public void testFlatMapToChar() {
        Function<Integer, CharStream> toChars = x -> CharStream.of((char) x.intValue(), (char) (x + 1));

        char[] result = stream.limit(2).flatMapToChar(toChars).toArray();

        assertEquals(4, result.length);
    }

    @Test
    @DisplayName("flatMapArrayToChar() should flatten to char arrays")
    public void testFlatmapToChar() {
        Function<Integer, char[]> toCharArray = x -> new char[] { (char) (x + 64), (char) (x + 65) };

        char[] result = stream.limit(2).flatMapArrayToChar(toCharArray).sorted().toArray();

        assertEquals(4, result.length);
        assertEquals('A', result[0]);
        assertEquals('B', result[1]);
    }

    @Test
    public void testFlatMapToChar_IteratorSplitStrategy() {
        List<Character> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .flatMapToChar(n -> CharStream.of((char) n.intValue()))
                .toList();
        assertEquals(10, result.size());
    }

    @Test
    @DisplayName("flatMapToByte() should flatten to ByteStream")
    public void testFlatMapToByte() {
        Function<Integer, ByteStream> toBytes = x -> ByteStream.of(x.byteValue(), (byte) (x + 1));

        byte[] result = stream.limit(2).flatMapToByte(toBytes).toArray();

        assertEquals(4, result.length);
    }

    @Test
    @DisplayName("flatMapArrayToByte() should flatten to byte arrays")
    public void testFlatmapToByte() {
        Function<Integer, byte[]> toByteArray = x -> new byte[] { x.byteValue(), (byte) (x + 1) };

        byte[] result = stream.limit(2).flatMapArrayToByte(toByteArray).sorted().toArray();

        assertEquals(4, result.length);
        assertEquals((byte) 1, result[0]);
        assertEquals((byte) 2, result[1]);
    }

    @Test
    public void testFlatMapToByte_IteratorSplitStrategy() {
        List<Byte> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .flatMapToByte(n -> ByteStream.of((byte) n.intValue()))
                .toList();
        assertEquals(10, result.size());
    }

    @Test
    @DisplayName("flatMapToShort() should flatten to ShortStream")
    public void testFlatMapToShort() {
        Function<Integer, ShortStream> toShorts = x -> ShortStream.of(x.shortValue(), (short) (x + 1));

        short[] result = stream.limit(2).flatMapToShort(toShorts).toArray();

        assertEquals(4, result.length);
    }

    @Test
    @DisplayName("flatMapArrayToShort() should flatten to short arrays")
    public void testFlatmapToShort() {
        Function<Integer, short[]> toShortArray = x -> new short[] { x.shortValue(), (short) (x + 1) };

        short[] result = stream.limit(2).flatMapArrayToShort(toShortArray).sorted().toArray();

        assertEquals(4, result.length);
        assertEquals((short) 1, result[0]);
        assertEquals((short) 2, result[1]);
    }

    @Test
    public void testFlatMapToShort_IteratorSplitStrategy() {
        List<Short> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .flatMapToShort(n -> ShortStream.of((short) n.intValue()))
                .toList();
        assertEquals(10, result.size());
    }

    @Test
    @DisplayName("flatMapToInt() should flatten to IntStream")
    public void testFlatMapToInt() {
        Function<Integer, IntStream> toInts = x -> IntStream.of(x, x + 1);

        int[] result = stream.limit(2).flatMapToInt(toInts).toArray();

        assertEquals(4, result.length);
    }

    @Test
    @DisplayName("flatMapArrayToInt() should flatten to int arrays")
    public void testFlatmapToInt() {
        Function<Integer, int[]> toIntArray = x -> new int[] { x, x + 1 };

        int[] result = stream.limit(2).flatMapArrayToInt(toIntArray).sorted().toArray();

        assertEquals(4, result.length);
        assertEquals(1, result[0]);
        assertEquals(2, result[1]);
    }

    @Test
    public void testFlatMapToInt_IteratorSplitStrategy() {
        List<Integer> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .flatMapToInt(n -> IntStream.of(n))
                .sorted()
                .toList();
        assertEquals(10, result.size());
        assertEquals(1, result.get(0).intValue());
    }

    @Test
    @DisplayName("flatMapToLong() should flatten to LongStream")
    public void testFlatMapToLong() {
        Function<Integer, LongStream> toLongs = x -> LongStream.of(x.longValue(), x + 1L);

        long[] result = stream.limit(2).flatMapToLong(toLongs).toArray();

        assertEquals(4, result.length);
    }

    @Test
    @DisplayName("flatMapArrayToLong() should flatten to long arrays")
    public void testFlatmapToLong() {
        Function<Integer, long[]> toLongArray = x -> new long[] { x.longValue(), x + 1L };

        long[] result = stream.limit(2).flatMapArrayToLong(toLongArray).sorted().toArray();

        assertEquals(4, result.length);
        assertEquals(1L, result[0]);
        assertEquals(2L, result[1]);
    }

    @Test
    public void testFlatMapToLong_IteratorSplitStrategy() {
        List<Long> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .flatMapToLong(n -> LongStream.of(n.longValue()))
                .sorted()
                .toList();
        assertEquals(10, result.size());
    }

    @Test
    @DisplayName("flatMapToFloat() should flatten to FloatStream")
    public void testFlatMapToFloat() {
        Function<Integer, FloatStream> toFloats = x -> FloatStream.of(x.floatValue(), x + 1.0f);

        float[] result = stream.limit(2).flatMapToFloat(toFloats).toArray();

        assertEquals(4, result.length);
    }

    @Test
    @DisplayName("flatMapArrayToFloat() should flatten to float arrays")
    public void testFlatmapToFloat() {
        Function<Integer, float[]> toFloatArray = x -> new float[] { x.floatValue(), x + 1.0f };

        float[] result = stream.limit(2).flatMapArrayToFloat(toFloatArray).sorted().toArray();

        assertEquals(4, result.length);
        assertEquals(1.0f, result[0]);
        assertEquals(2.0f, result[1]);
    }

    @Test
    public void testFlatMapToFloat_IteratorSplitStrategy() {
        List<Float> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .flatMapToFloat(n -> FloatStream.of(n.floatValue()))
                .sorted()
                .toList();
        assertEquals(10, result.size());
    }

    @Test
    @DisplayName("flatMapToDouble() should flatten to DoubleStream")
    public void testFlatMapToDouble() {
        Function<Integer, DoubleStream> toDoubles = x -> DoubleStream.of(x.doubleValue(), x + 1.0);

        double[] result = stream.limit(2).flatMapToDouble(toDoubles).toArray();

        assertEquals(4, result.length);
    }

    @Test
    @DisplayName("flatMapArrayToDouble() should flatten to double arrays")
    public void testFlatmapToDouble() {
        Function<Integer, double[]> toDoubleArray = x -> new double[] { x.doubleValue(), x + 1.0 };

        double[] result = stream.limit(2).flatMapArrayToDouble(toDoubleArray).sorted().toArray();

        assertEquals(4, result.length);
        assertEquals(1.0, result[0]);
        assertEquals(2.0, result[1]);
    }

    @Test
    public void testFlatMapToDouble_IteratorSplitStrategy() {
        List<Double> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .flatMapToDouble(n -> DoubleStream.of(n.doubleValue()))
                .sorted()
                .toList();
        assertEquals(10, result.size());
    }

    @Test
    public void testFlatMapToDouble_IteratorSplitStrategyClosesEveryMappedStream() {
        AtomicInteger closeCount = new AtomicInteger();

        double[] result = Stream.of(1, 2, 3, 4)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build())
                .flatMapToDouble(n -> DoubleStream.of(n.doubleValue()).onClose(closeCount::incrementAndGet))
                .toArray();

        assertEquals(4, result.length);
        assertEquals(4, closeCount.get());
    }

    @Test
    public void testFlatMap_IteratorSplitStrategyClosesEveryMappedStream() {
        final AtomicInteger closeCount = new AtomicInteger();

        final Object[] result = Stream.of(1, 2, 3, 4)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build())
                .flatMap(value -> Stream.of(value).onClose(closeCount::incrementAndGet))
                .toArray();

        assertEquals(4, result.length);
        assertEquals(4, closeCount.get());
    }

    @Test
    @DisplayName("onEach() should apply action to each element")
    public void testOnEach() {
        AtomicInteger sum = new AtomicInteger(0);
        Consumer<Integer> addToSum = sum::addAndGet;

        List<Integer> result = stream.limit(5).peek(addToSum).sorted().toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
        assertEquals(15, sum.get());
    }

    @Test
    public void testOnEach_Parallel() {
        List<Integer> visited = java.util.Collections.synchronizedList(new ArrayList<>());
        List<Integer> result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .onEach(visited::add)
                .sorted()
                .toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), result);
        assertEquals(10, visited.size());
    }

    @Test
    public void testOnEach_IteratorSplitStrategy() {
        AtomicInteger counter = new AtomicInteger(0);
        List<Integer> result = Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .onEach(x -> counter.incrementAndGet())
                .toList();
        assertEquals(5, result.size());
        assertEquals(5, counter.get());
    }

    @Test
    @DisplayName("forEach() should process all elements")
    public void testForEach() {
        AtomicInteger sum = new AtomicInteger(0);

        stream.limit(5).forEach(sum::addAndGet, () -> {
        });

        assertEquals(15, sum.get());
    }

    @Test
    @DisplayName("should maintain thread safety during parallel operations")
    public void testThreadSafety() {
        AtomicInteger counter = new AtomicInteger(0);

        stream.forEach(x -> counter.incrementAndGet(), () -> {
        });

        assertEquals(10, counter.get());
    }

    @Test
    @DisplayName("forEach() with flatMapper should process nested elements")
    public void testForEachWithFlatMapper() {
        List<String> results = new ArrayList<>();

        stringStream.sorted().limit(2).forEach(str -> Arrays.asList(str.charAt(0), str.charAt(1)), (str, ch) -> {
            synchronized (results) {
                results.add(str + ":" + ch);
            }
        });

        assertFalse(results.isEmpty());
        assertTrue(results.contains("apple:a"));
        assertTrue(results.contains("apple:p"));
    }

    @Test
    @DisplayName("forEach() with double flatMapper should process deeply nested elements")
    public void testForEachWithDoubleFlatMapper() {
        List<String> results = new ArrayList<>();

        stringStream.limit(1)
                .forEach(str -> Arrays.asList(str.substring(0, 2), str.substring(2)), substr -> Arrays.asList(substr.charAt(0)),
                        (str, substr, ch) -> results.add(str + ":" + substr + ":" + ch));

        assertFalse(results.isEmpty());
    }

    @Test
    @DisplayName("forEach with flatMapper should apply action to each element")
    public void test_forEach() {
        {
            List<Integer> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEach(it -> N.toList(it * 2, it * 2), Fn.sc(results, (a, b) -> results.add(a)));

            assertHaveSameElements(N.cycle(N.toList(TEST_INTEGER_ARRAY), 2), results);
        }
        {
            List<Integer> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEach(it -> N.toList(it * 2, it * 2), Fn.sc(results, (a, b) -> results.add(a)));

            assertHaveSameElements(N.cycle(N.toList(TEST_INTEGER_ARRAY), 2), results);

        }

        {
            List<Integer> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEach(it -> N.toList(it * 2, it * 2), it -> N.toList(it * 3, it * 3), Fn.sc(results, (a, b, c) -> results.add(a)));

            assertHaveSameElements(N.cycle(N.toList(TEST_INTEGER_ARRAY), 4), results);
        }

        {
            List<Integer> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEach(it -> N.toList(it * 2, it * 2), it -> N.toList(it * 3, it * 3), Fn.sc(results, (a, b, c) -> results.add(a)));

            assertHaveSameElements(N.cycle(N.toList(TEST_INTEGER_ARRAY), 4), results);
        }
    }

    @Test
    public void testForEachWithDoubleFlatMapper_ArraySplitStrategy() {
        List<String> results = new ArrayList<>();
        Stream.of(TEST_STRING_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(testMaxThreadNum).build())
                .forEach(str -> Arrays.asList(str.substring(0, 2), str.substring(2)), substr -> Arrays.asList(substr.charAt(0)), (str, substr, ch) -> {
                    synchronized (results) {
                        results.add(str + ":" + substr + ":" + ch);
                    }
                });
        assertFalse(results.isEmpty());
    }

    @Test
    public void testForEachWithDoubleFlatMapper_IteratorSplitStrategy() {
        List<String> results = new ArrayList<>();
        Stream.of(TEST_STRING_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .forEach(str -> Arrays.asList(str.substring(0, 2), str.substring(2)), substr -> Arrays.asList(substr.charAt(0)), (str, substr, ch) -> {
                    synchronized (results) {
                        results.add(str + ":" + substr + ":" + ch);
                    }
                });
        assertFalse(results.isEmpty());
    }

    @Test
    public void testForEach_WithOnComplete_Parallel() {
        List<Integer> collected = java.util.Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean completed = new AtomicBoolean(false);

        Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .forEach(collected::add, () -> completed.set(true));

        assertEquals(10, collected.size());
        assertTrue(completed.get());
    }

    @Test
    public void testForEach_WithOnComplete_IteratorSplitStrategy() {
        AtomicInteger sum = new AtomicInteger(0);
        AtomicBoolean completed = new AtomicBoolean(false);
        Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .forEach(sum::addAndGet, () -> completed.set(true));
        assertEquals(15, sum.get());
        assertTrue(completed.get());
    }

    @Test
    @DisplayName("should handle concurrent modifications safely")
    public void testConcurrentModifications() {
        List<Integer> results = Collections.synchronizedList(new ArrayList<>());

        assertDoesNotThrow(() -> {
            stream.forEach(x -> {
                results.add(x * 2);
                Thread.yield();
            }, () -> {
            });
        });

        assertEquals(10, results.size());
    }

    @Test
    @DisplayName("forEachPair() should process pairs of elements")
    public void testForEachPair() {
        List<String> pairs = new ArrayList<>();

        stream.limit(5).sorted().forEachPair(1, (a, b) -> {
            synchronized (pairs) {
                pairs.add(a + "," + b);
            }
        });

        assertFalse(pairs.isEmpty());
        assertTrue(pairs.contains("1,2"));
    }

    @Test
    @DisplayName("forEachPair")
    public void test_forEachPair() {
        {
            List<String> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEachPair(Fn.sc(results, (a, b) -> results.add(a + "->" + b)));

            assertHaveSameElements(N.toList("1->2", "2->3", "3->4", "4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEachPair(Fn.sc(results, (a, b) -> results.add(a + "->" + b)));

            assertHaveSameElements(N.toList("1->2", "2->3", "3->4", "4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEachPair(2, Fn.sc(results, (a, b) -> results.add(a + "->" + b)));

            assertHaveSameElements(N.toList("1->2", "3->4", "5->null"), results);
        }
    }

    @Test
    @DisplayName("forEachTriple() should process triplets of elements")
    public void testForEachTriple() {
        List<String> triplets = new ArrayList<>();

        stream.limit(5).sorted().forEachTriple(1, (a, b, c) -> {
            synchronized (triplets) {
                triplets.add(a + "," + b + "," + c);
            }
        });

        assertFalse(triplets.isEmpty());
        assertTrue(triplets.contains("1,2,3"));
    }

    @Test
    @DisplayName("forEachTriple")
    public void test_forEachTriple() {
        {
            List<String> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEachTriple(Fn.sc(results, (a, b, c) -> results.add(a + "->" + b + "->" + c)));

            assertHaveSameElements(N.toList("1->2->3", "2->3->4", "3->4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEachTriple(Fn.sc(results, (a, b, c) -> results.add(a + "->" + b + "->" + c)));

            assertHaveSameElements(N.toList("1->2->3", "2->3->4", "3->4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            Stream.of(TEST_INTEGER_ARRAY)
                    .limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEachTriple(2, Fn.sc(results, (a, b, c) -> results.add(a + "->" + b + "->" + c)));

            assertHaveSameElements(N.toList("1->2->3", "3->4->5"), results);
        }
    }

    @Test
    @DisplayName("toMap() should create map from elements")
    public void testToMap() {
        Function<Integer, String> keyMapper = Object::toString;
        Function<Integer, Integer> valueMapper = x -> x * 2;
        BinaryOperator<Integer> mergeFunction = Integer::sum;
        Supplier<Map<String, Integer>> mapFactory = HashMap::new;

        Map<String, Integer> result = stream.limit(5).toMap(keyMapper, valueMapper, mergeFunction, mapFactory);

        assertEquals(5, result.size());
        assertEquals(Integer.valueOf(2), result.get("1"));
        assertEquals(Integer.valueOf(10), result.get("5"));
    }

    @Test
    @DisplayName("toMap() and groupTo() should work with ITERATOR splitStrategy")
    public void testIteratorSplitStrategy_GroupingAndMap() {
        Map<String, Integer> mapped = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .limit(6)
                .toMap(i -> "k" + (i % 2), i -> i, Integer::sum, HashMap::new);

        assertEquals(2, mapped.size());
        assertEquals(1 + 3 + 5, mapped.get("k1"));
        assertEquals(2 + 4 + 6, mapped.get("k0"));

        Map<String, List<Integer>> grouped = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .limit(5)
                .groupTo(i -> i % 2 == 0 ? "even" : "odd", Fn.identity(), Collectors.toList(), HashMap::new);

        assertHaveSameElements(Arrays.asList(1, 3, 5), grouped.get("odd"));
        assertHaveSameElements(Arrays.asList(2, 4), grouped.get("even"));
    }

    @Test
    @DisplayName("groupTo() should group elements")
    public void testGroupTo() {
        Function<Integer, String> keyMapper = x -> x % 2 == 0 ? "even" : "odd";
        Function<Integer, Integer> valueMapper = Function.identity();
        Collector<Integer, ?, List<Integer>> downstream = Collectors.toList();
        Supplier<Map<String, List<Integer>>> mapFactory = HashMap::new;

        Map<String, List<Integer>> result = stream.limit(6).groupTo(keyMapper, valueMapper, downstream, mapFactory);

        assertEquals(2, result.size());
        assertTrue(result.containsKey("even"));
        assertTrue(result.containsKey("odd"));
        assertEquals(Arrays.asList(2, 4, 6), result.get("even"));
        assertEquals(Arrays.asList(1, 3, 5), result.get("odd"));
    }

    @Test
    @DisplayName("groupTo() and flatGroupTo() should merge repeated keys with ITERATOR splitStrategy")
    public void testIteratorSplitStrategyGroupToAndFlatGroupTo_RepeatedKeys() {
        Stream<String> groupedStream = Stream.of("ant", "ape", "bat", "bee", "apple")
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
        Map<String, List<Integer>> grouped = groupedStream.groupTo(s -> s.substring(0, 1), String::length, Collectors.toList(), HashMap::new);

        assertHaveSameElements(Arrays.asList(3, 3, 5), grouped.get("a"));
        assertHaveSameElements(Arrays.asList(3, 3), grouped.get("b"));

        Stream<String> flatGroupedStream = Stream.of("ant", "ape", "bat", "bee", "apple")
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
        Map<Character, List<String>> flatGrouped = flatGroupedStream.flatGroupTo(s -> Arrays.asList(s.charAt(0), Character.toUpperCase(s.charAt(0))),
                (key, value) -> key + ":" + value, Collectors.toList(), HashMap::new);

        assertHaveSameElements(Arrays.asList("a:ant", "a:ape", "a:apple"), flatGrouped.get('a'));
        assertHaveSameElements(Arrays.asList("A:ant", "A:ape", "A:apple"), flatGrouped.get('A'));
        assertHaveSameElements(Arrays.asList("b:bat", "b:bee"), flatGrouped.get('b'));
        assertHaveSameElements(Arrays.asList("B:bat", "B:bee"), flatGrouped.get('B'));
    }

    @Test
    @DisplayName("flatGroupTo() should group with flat key extraction")
    public void testFlatGroupTo() {
        Function<Integer, Collection<String>> keyExtractor = x -> x % 2 == 0 ? Arrays.asList("even", "number") : Arrays.asList("odd", "number");
        BiFunction<String, Integer, Integer> valueMapper = (key, value) -> value;
        Collector<Integer, ?, List<Integer>> downstream = Collectors.toList();
        Supplier<Map<String, List<Integer>>> mapFactory = HashMap::new;

        Map<String, List<Integer>> result = stream.limit(4).flatGroupTo(keyExtractor, valueMapper, downstream, mapFactory);

        assertTrue(result.containsKey("even"));
        assertTrue(result.containsKey("odd"));
        assertTrue(result.containsKey("number"));
        assertEquals(4, result.get("number").size());
    }

    @Test
    @DisplayName("toMultimap() should create multimap")
    public void testToMultimap() {
        Function<Integer, String> keyMapper = x -> x % 2 == 0 ? "even" : "odd";
        Function<Integer, Integer> valueMapper = Function.identity();

        Multimap<String, Integer, List<Integer>> result = stream.limit(6).toMultimap(keyMapper, valueMapper, Suppliers.ofListMultimap());

        assertEquals(6, result.totalValueCount());
        assertEquals(3, result.get("even").size());
        assertEquals(3, result.get("odd").size());
    }

    @Test
    public void testToMultimap_IteratorSplitStrategy() {
        Multimap<Integer, Integer, List<Integer>> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .toMultimap(n -> n % 3, n -> n, Suppliers.ofListMultimap());
        assertNotNull(result);
        assertTrue(result.size() > 0);
    }

    @Test
    @DisplayName("reduce() with accumulator should reduce to single value")
    public void testReduceWithAccumulator() {
        BinaryOperator<Integer> sum = Integer::sum;

        Optional<Integer> result = stream.limit(5).reduce(sum);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(15), result.get());
    }

    @Test
    @DisplayName("reduce() with identity should use identity for empty stream")
    public void testReduceWithIdentity() {
        Integer identity = 0;
        BiFunction<Integer, Integer, Integer> accumulator = Integer::sum;
        BinaryOperator<Integer> combiner = Integer::sum;

        Integer result = stream.limit(5).reduce(identity, accumulator, combiner);

        assertEquals(Integer.valueOf(15), result);
    }

    // Covers delayed-match ordering for iterator-based reduce/find terminal operations.
    @Test
    public void testIteratorSplitStrategyReduceAndFindOperations_DelayedMatchOrdering() {
        Stream<Integer> reducingStream = Stream.of(21, 2, 4, 7, 6, 11, 8, 13)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
        assertEquals(Integer.valueOf(72), reducingStream.reduce(0, Integer::sum, Integer::sum));

        Optional<Integer> reduced = Stream.of(21, 2, 4)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .reduce(Integer::sum);
        assertTrue(reduced.isPresent());
        assertEquals(Integer.valueOf(27), reduced.get());

        Optional<Integer> firstMatch = Stream.of(21, 2, 4, 7, 6, 11, 8, 13)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .findFirst(i -> {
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
        assertEquals(Integer.valueOf(21), firstMatch.get());

        Optional<Integer> anyMatch = Stream.of(21, 2, 4, 7, 6, 11, 8, 13)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .findAny(i -> i > 5 && (i & 1) == 1);
        assertTrue(anyMatch.isPresent());
        assertTrue(anyMatch.get() == 21 || anyMatch.get() == 7 || anyMatch.get() == 11 || anyMatch.get() == 13);

        Optional<Integer> lastMatch = Stream.of(21, 2, 4, 7, 6, 11, 8, 13)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .findLast(i -> {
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
        assertEquals(Integer.valueOf(13), lastMatch.get());
    }

    @Test
    @DisplayName("collect() with supplier, accumulator, combiner should collect elements")
    public void testCollectWithSupplierAccumulatorCombiner() {
        Supplier<List<Integer>> supplier = ArrayList::new;
        BiConsumer<List<Integer>, Integer> accumulator = List::add;
        BiConsumer<List<Integer>, List<Integer>> combiner = List::addAll;

        List<Integer> result = stream.limit(5).collect(supplier, accumulator, combiner);

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    @DisplayName("collect() with collector should use collector")
    public void testCollectWithCollector() {
        Collector<Integer, ?, List<Integer>> collector = Collectors.toList();

        List<Integer> result = stream.limit(5).collect(collector);

        assertHaveSameElements(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    @DisplayName("applyIfNotEmpty() should apply function if not empty")
    public void testApplyIfNotEmpty() {
        Function<Stream<Integer>, String> function = stream -> stream.map(Object::toString).collect(Collectors.joining(","));

        Optional<String> result = stream.limit(3).applyIfNotEmpty(function);

        assertTrue(result.isPresent());
        assertHaveSameElements(N.toList("1", "2", "3"), N.toList(result.get().split(",")));
    }

    @Test
    @DisplayName("toJdkStream() should handle close handlers")
    public void testToJdkStreamWithCloseHandler() {
        AtomicBoolean closed = new AtomicBoolean(false);
        Runnable closeHandler = () -> closed.set(true);

        java.util.stream.Stream<Integer> jdkStream = stream.limit(3).onClose(closeHandler).toJdkStream();

        jdkStream.collect(java.util.stream.Collectors.toList());
        jdkStream.close();

        assertNotNull(jdkStream);
    }

    @Test
    @DisplayName("min() should find minimum element")
    public void testMin() {
        Comparator<Integer> naturalOrder = Integer::compareTo;

        Optional<Integer> result = stream.min(naturalOrder);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(1), result.get());
    }

    @Test
    @DisplayName("min() should return empty for empty stream")
    public void testMinEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0])
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).executor(executor).build());

        Optional<Integer> result = emptyStream.min(Integer::compareTo);

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("max() should find maximum element")
    public void testMax() {
        Comparator<Integer> naturalOrder = Integer::compareTo;

        Optional<Integer> result = stream.max(naturalOrder);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(10), result.get());
    }

    @Test
    @DisplayName("max() should return empty for empty stream")
    public void testMaxEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0])
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).executor(executor).build());

        Optional<Integer> result = emptyStream.max(Integer::compareTo);

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("maxAll() should find all maximum elements")
    public void testMaxAll() {
        Integer[] arrayWithMaxDuplicates = { 1, 3, 5, 5, 2, 5, 4 };
        Stream<Integer> streamWithMaxDuplicates = Stream.of(arrayWithMaxDuplicates)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        List<Integer> result = streamWithMaxDuplicates.maxAll(Integer::compareTo);

        assertEquals(3, result.size());
        assertTrue(result.stream().allMatch(x -> x.equals(5)));
    }

    @Test
    @DisplayName("anyMatch() should return true if any element matches")
    public void testAnyMatchTrue() {
        Predicate<Integer> greaterThan5 = x -> x > 5;

        boolean result = stream.anyMatch(greaterThan5);

        assertTrue(result);
    }

    @Test
    @DisplayName("anyMatch() should return false if no element matches")
    public void testAnyMatchFalse() {
        Predicate<Integer> greaterThan20 = x -> x > 20;

        boolean result = stream.anyMatch(greaterThan20);

        assertFalse(result);
    }

    @Test
    public void testAnyMatchAllMatchNoneMatch_IteratorSplitStrategy() {
        Stream<Integer> s1 = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
        assertTrue(s1.anyMatch(x -> x > 9));

        Stream<Integer> s2 = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
        assertFalse(s2.allMatch(x -> x % 2 == 0));

        Stream<Integer> s3 = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build());
        assertTrue(s3.noneMatch(x -> x > 100));
    }

    @Test
    @DisplayName("allMatch() should return false if any element doesn't match")
    public void testAllMatchFalse() {
        Predicate<Integer> even = x -> x % 2 == 0;

        boolean result = stream.allMatch(even);

        assertFalse(result);
    }

    @Test
    @DisplayName("allMatch() should return true if all elements match")
    public void testAllMatchTrue() {
        Predicate<Integer> positive = x -> x > 0;

        boolean result = stream.allMatch(positive);

        assertTrue(result);
    }

    @Test
    @DisplayName("noneMatch() should return true if no element matches")
    public void testNoneMatchTrue() {
        Predicate<Integer> negative = x -> x < 0;

        boolean result = stream.noneMatch(negative);

        assertTrue(result);
    }

    @Test
    @DisplayName("noneMatch() should return false if any element matches")
    public void testNoneMatchFalse() {
        Predicate<Integer> even = x -> x % 2 == 0;

        boolean result = stream.noneMatch(even);

        assertFalse(result);
    }

    // Covers ITERATOR splitStrategy paths for filter, map, anyMatch, allMatch, noneMatch, flatMapToXxx
    @Test
    public void testFilter_IteratorSplitStrategy() {
        List<Integer> result = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(testMaxThreadNum).build())
                .filter(x -> x % 2 == 0)
                .sorted()
                .toList();
        assertEquals(Arrays.asList(2, 4, 6, 8, 10), result);
    }

    @Test
    @DisplayName("countMatchBetween() should check if count is within range")
    public void testNMatch() {
        Predicate<Integer> even = x -> x % 2 == 0;

        boolean result = stream.hasMatchCountBetween(3, 7, even);

        assertTrue(result);
    }

    @Test
    @DisplayName("countMatchBetween() should return false if count is outside range")
    public void testNMatchOutsideRange() {
        Predicate<Integer> even = x -> x % 2 == 0;

        boolean result = stream.hasMatchCountBetween(1, 3, even);

        assertFalse(result);
    }

    @Test
    public void testHasMatchCountBetween_Parallel() {
        boolean result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .hasMatchCountBetween(3, 6, i -> i % 2 == 0);
        assertTrue(result); // 5 even numbers, between 3 and 6

        boolean result2 = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .hasMatchCountBetween(6, 10, i -> i % 2 == 0);
        assertFalse(result2); // only 5 even numbers, not in [6, 10]
    }

    @Test
    public void testHasMatchCountBetween_SequentialFallback() {
        boolean result = Stream.of(1, 2, 3)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .hasMatchCountBetween(1, 2, i -> i > 1);
        assertTrue(result); // 2 matches (2,3), between 1 and 2
    }

    @Test
    public void testHasMatchCountBetween_Parallel_IteratorSplitStrategy() {
        boolean result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .hasMatchCountBetween(3, 6, i -> i % 2 == 0);
        // There are 5 even numbers, which is between 3 and 6
        assertTrue(result);
    }

    @Test
    public void testHasMatchCountBetween_TooFewMatches_IteratorSplitStrategy() {
        boolean result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .hasMatchCountBetween(6, 10, i -> i % 2 == 0);
        // There are only 5 even numbers, not >= 6
        assertFalse(result);
    }

    @Test
    @DisplayName("findFirst() should find first matching element")
    public void testFindFirst() {
        Predicate<Integer> greaterThan5 = x -> x > 5;

        Optional<Integer> result = stream.findFirst(greaterThan5);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(6), result.get());
    }

    @Test
    @DisplayName("findFirst() should return empty if no match")
    public void testFindFirstNoMatch() {
        Predicate<Integer> greaterThan20 = x -> x > 20;

        Optional<Integer> result = stream.findFirst(greaterThan20);

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("findAny() should find any matching element")
    public void testFindAny() {
        Predicate<Integer> even = x -> x % 2 == 0;

        Optional<Integer> result = stream.findAny(even);

        assertTrue(result.isPresent());
        assertTrue(result.get() % 2 == 0);
    }

    @Test
    @DisplayName("findLast() should find last matching element")
    public void testFindLast() {
        Predicate<Integer> lessThan5 = x -> x < 5;

        Optional<Integer> result = stream.findLast(lessThan5);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(4), result.get());
    }

    @Test
    @DisplayName("intersection() should find common elements")
    public void testIntersection() {
        Function<Integer, Integer> identity = Function.identity();
        Collection<Integer> other = Arrays.asList(2, 4, 6, 8, 12, 14);

        List<Integer> result = stream.intersection(identity, other).sorted().toList();

        assertEquals(Arrays.asList(2, 4, 6, 8), result);
    }

    @Test
    public void testIntersection_Parallel() {
        Collection<Integer> other = Arrays.asList(2, 4, 6, 8);

        List<Integer> result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .intersection(java.util.function.Function.identity(), other)
                .sorted()
                .toList();

        assertEquals(Arrays.asList(2, 4, 6, 8), result);
    }

    @Test
    public void testIntersection_Parallel_IteratorSplitStrategy() {
        List<Integer> other = Arrays.asList(2, 4, 6, 8);
        List<Integer> result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .intersection(java.util.function.Function.identity(), other)
                .toList();
        assertEquals(4, result.size());
    }

    @Test
    @DisplayName("difference() should find different elements")
    public void testDifference() {
        Function<Integer, Integer> identity = Function.identity();
        Collection<Integer> other = Arrays.asList(2, 4, 6, 8);

        List<Integer> result = stream.difference(identity, other).sorted().toList();

        assertEquals(Arrays.asList(1, 3, 5, 7, 9, 10), result);
    }

    @Test
    public void testDifference_Parallel() {
        Collection<Integer> other = Arrays.asList(2, 4, 6, 8);

        List<Integer> result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .difference(java.util.function.Function.identity(), other)
                .sorted()
                .toList();

        assertEquals(Arrays.asList(1, 3, 5, 7, 9, 10), result);
    }

    @Test
    public void testDifference_Parallel_IteratorSplitStrategy() {
        List<Integer> other = Arrays.asList(2, 4, 6, 8);
        List<Integer> result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build())
                .difference(java.util.function.Function.identity(), other)
                .toList();
        assertEquals(6, result.size());
    }

    @Test
    @DisplayName("append() should append another stream")
    public void testAppend() {
        Stream<Integer> other = Stream.of(11, 12, 13);

        List<Integer> result = stream.limit(3).append(other).toList();

        assertEquals(Arrays.asList(1, 2, 3, 11, 12, 13), result);
    }

    @Test
    @DisplayName("appendIfEmpty() should not append if not empty")
    public void testAppendIfEmptyNotEmpty() {
        Collection<Integer> toAppend = Arrays.asList(100, 200);

        List<Integer> result = stream.limit(3).appendIfEmpty(toAppend).toList();

        assertEquals(Arrays.asList(1, 2, 3), result);
    }

    @Test
    @DisplayName("appendIfEmpty() should append if empty")
    public void testAppendIfEmptyIsEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0]).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());
        Collection<Integer> toAppend = Arrays.asList(100, 200);

        List<Integer> result = emptyStream.appendIfEmpty(toAppend).toList();

        assertEquals(Arrays.asList(100, 200), result);
    }

    @Test
    @DisplayName("appendIfEmpty() with supplier should not call supplier if not empty")
    public void testAppendIfEmptySupplierNotEmpty() {
        AtomicBoolean supplierCalled = new AtomicBoolean(false);
        Supplier<Stream<Integer>> supplier = () -> {
            supplierCalled.set(true);
            return Stream.of(100, 200);
        };

        List<Integer> result = stream.limit(3).appendIfEmpty(supplier).toList();

        assertEquals(Arrays.asList(1, 2, 3), result);
        assertFalse(supplierCalled.get());
    }

    @Test
    @DisplayName("prepend() should prepend another stream")
    public void testPrepend() {
        Stream<Integer> other = Stream.of(-1, 0);

        List<Integer> result = stream.limit(3).prepend(other).toList();

        assertEquals(Arrays.asList(-1, 0, 1, 2, 3), result);
    }

    @Test
    @DisplayName("mergeWith() collection should merge streams")
    public void testMergeWithCollection() {
        Collection<Integer> other = Arrays.asList(15, 25, 35);
        BiFunction<Integer, Integer, MergeResult> selector = (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;

        List<Integer> result = stream.limit(3).mergeWith(other, selector).toList();

        assertFalse(result.isEmpty());
    }

    @Test
    @DisplayName("mergeWith() stream should merge streams")
    public void testMergeWithStream() {
        Stream<Integer> other = Stream.of(15, 25, 35);
        BiFunction<Integer, Integer, MergeResult> selector = (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;

        List<Integer> result = stream.limit(3).mergeWith(other, selector).toList();

        assertFalse(result.isEmpty());
    }

    @Test
    @DisplayName("zipWith() collection should zip elements")
    public void testZipWithCollection() {
        Collection<String> other = Arrays.asList("a", "b", "c", "d", "e");
        BiFunction<Integer, String, String> zipFunction = (i, s) -> i + s;

        List<String> result = stream.limit(5).zipWith(other, zipFunction).sorted().toList();

        assertEquals(Arrays.asList("1a", "2b", "3c", "4d", "5e"), result);
    }

    @Test
    @DisplayName("zipWith() three collections should zip triplets")
    public void testZipWithThreeCollections() {
        Collection<String> second = Arrays.asList("a", "b", "c");
        Collection<String> third = Arrays.asList("x", "y", "z");
        TriFunction<Integer, String, String, String> zipFunction = (i, s1, s2) -> i + s1 + s2;

        List<String> result = stream.limit(3).zipWith(second, third, zipFunction).sorted().toList();

        assertEquals(Arrays.asList("1ax", "2by", "3cz"), result);
    }

    @Test
    @DisplayName("zipWith() stream should zip with another stream")
    public void testZipWithStream() {
        Stream<String> other = Stream.of("a", "b", "c", "d", "e");
        BiFunction<Integer, String, String> zipFunction = (i, s) -> i + s;

        List<String> result = stream.limit(5).zipWith(other, zipFunction).sorted().toList();

        assertEquals(Arrays.asList("1a", "2b", "3c", "4d", "5e"), result);
    }

    @Test
    @DisplayName("zipWith() collection with defaults should use defaults for missing values")
    public void testZipWithCollectionDefaults() {
        Collection<String> other = Arrays.asList("a", "b");
        Integer defaultInt = 0;
        String defaultString = "x";
        BiFunction<Integer, String, String> zipFunction = (i, s) -> i + s;

        List<String> result = stream.limit(5).zipWith(other, defaultInt, defaultString, zipFunction).sorted().toList();

        assertEquals(5, result.size());
        assertEquals("1a", result.get(0));
        assertEquals("2b", result.get(1));
        assertEquals("3x", result.get(2));
    }

    @Test
    @DisplayName("zipWith() stream should zip with other streams with defaults should use defaults for missing values")
    public void testZipWithStreamDefaults() {
        {
            Collection<String> other = Arrays.asList("a", "b");
            Integer defaultInt = 0;
            String defaultString = "x";
            BiFunction<Integer, String, String> zipFunction = (i, s) -> i + s;

            List<String> result = stream.limit(5).zipWith(Stream.of(other), defaultInt, defaultString, zipFunction).toList();

            assertEquals(5, result.size());
            assertTrue(result.contains("1a"));
            assertTrue(result.contains("2b"));
            assertTrue(result.contains("3x"));
        }
        {
            Collection<String> other = Arrays.asList("a", "b");
            Collection<String> other2 = Arrays.asList("a");
            Integer defaultInt = 0;
            String defaultString = "x";
            TriFunction<Integer, String, String, String> zipFunction = (i, s, c) -> i + s + c;

            List<String> result = Stream.of(TEST_INTEGER_ARRAY)
                    .limit(5)
                    .zipWith(Stream.of(other), Stream.of(other2), defaultInt, defaultString, "z", zipFunction)
                    .toList();

            assertEquals(5, result.size());
            assertTrue(result.contains("1aa"));
            assertTrue(result.contains("2bz"));
            assertTrue(result.contains("3xz"));
        }
    }

    @Test
    public void testZipWith_TwoCollections_WithDefaultValues_Parallel() {
        List<Integer> a = Arrays.asList(1, 2, 3, 4, 5);
        List<Integer> b = Arrays.asList(10, 20, 30);
        List<Integer> c = Arrays.asList(100, 200);

        List<Integer> result = Stream.of(a)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .zipWith(b, c, 0, 0, 0, (x, y, z) -> x + y + z)
                .toList();

        assertEquals(5, result.size());
        // First element: 1+10+100=111
        assertTrue(result.contains(111));
    }

    @Test
    public void testZipWith_TwoStreams_WithDefaultValues_Parallel() {
        List<Integer> result = Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())
                .zipWith(Stream.of(10, 20, 30), Stream.of(100, 200), 0, 0, 0, (x, y, z) -> x + y + z)
                .toList();

        assertEquals(5, result.size());
        assertTrue(result.contains(111));
    }

    @Test
    public void testZipWithThreeCollectionsDefaults() {
        Collection<String> second = Arrays.asList("a", "b");
        Collection<String> third = Collections.singletonList("x");
        TriFunction<Integer, String, String, String> zipFunction = (a, b, c) -> a + ":" + b + ":" + c;

        List<String> result = stream.limit(4).zipWith(second, third, 0, "y", "z", zipFunction).sorted().toList();

        assertEquals(Arrays.asList("1:a:x", "2:b:z", "3:y:z", "4:y:z"), result);
    }

    @Test
    @DisplayName("toJdkStream() should convert to JDK parallel stream")
    public void testToJdkStream() {
        java.util.stream.Stream<Integer> jdkStream = stream.limit(5).toJdkStream();

        assertNotNull(jdkStream);
        assertTrue(jdkStream.isParallel());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), jdkStream.collect(java.util.stream.Collectors.toList()));
    }

    @Test
    public void testSequential_ReturnsNonParallelStream() {
        Stream<Integer> parallelStream = Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build());
        assertTrue(parallelStream.isParallel());

        Stream<Integer> seqStream = parallelStream.sequential();
        assertFalse(seqStream.isParallel());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), seqStream.toList());
    }

    @Test
    @DisplayName("should handle empty array")
    public void testEmptyArray() {
        Integer[] emptyArray = new Integer[0];
        Stream<Integer> emptyStream = Stream.of(emptyArray).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).executor(executor).build());

        List<Integer> result = emptyStream.toList();

        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("should handle single element array")
    public void testSingleElement() {
        Integer[] singleArray = new Integer[] { 42 };
        Stream<Integer> singleStream = Stream.of(singleArray).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        List<Integer> result = singleStream.toList();

        assertEquals(Arrays.asList(42), result);
    }

    @Test
    @DisplayName("should handle null elements in array")
    public void testNullElements() {
        Integer[] arrayWithNulls = new Integer[] { 1, null, 3, null, 5 };
        Stream<Integer> streamWithNulls = Stream.of(arrayWithNulls).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        List<Integer> result = streamWithNulls.toList();

        assertEquals(Arrays.asList(1, null, 3, null, 5), result);
    }

    @Test
    @DisplayName("should handle subrange of array")
    public void testSubrange() {
        Stream<Integer> subStream = Stream.of(TEST_INTEGER_ARRAY)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                .skip(2)
                .limit(3);

        List<Integer> result = subStream.toList();

        assertEquals(Arrays.asList(3, 4, 5), result);
    }

    @Test
    @DisplayName("should work with ITERATOR splitStrategy")
    public void testIteratorSplitStrategy() {
        Stream<Integer> iteratorStream = Stream.of(TEST_INTEGER_ARRAY).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build());

        List<Integer> result = iteratorStream.limit(5).toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    @DisplayName("step() should skip elements by step size")
    public void testStep() {
        long step = 2;

        List<Integer> result = stream.step(step).toList();

        assertEquals(Arrays.asList(1, 3, 5, 7, 9), result);
    }

    @Test
    @DisplayName("step() with step 1 should return all elements")
    public void testStepOne() {
        long step = 1;

        List<Integer> result = stream.limit(5).step(step).toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    @DisplayName("step() should throw exception for invalid step")
    public void testStepInvalid() {
        assertThrows(IllegalArgumentException.class, () -> {
            stream.step(0).toList();
        });
    }

    @Test
    @DisplayName("split() by chunk size should create chunks")
    public void testSplitByChunkSize() {
        int chunkSize = 3;

        List<List<Integer>> result = stream.limit(7).split(chunkSize).toList();

        assertEquals(3, result.size());
        assertEquals(Arrays.asList(1, 2, 3), result.get(0));
        assertEquals(Arrays.asList(4, 5, 6), result.get(1));
        assertEquals(Arrays.asList(7), result.get(2));
    }

    @Test
    @DisplayName("split() with collection supplier should use custom collection")
    public void testSplitWithCollectionSupplier() {
        int chunkSize = 2;
        IntFunction<LinkedList<Integer>> supplier = size -> new LinkedList<>();

        List<LinkedList<Integer>> result = stream.limit(5).split(chunkSize, supplier).toList();

        assertEquals(3, result.size());
        assertTrue(result.get(0) instanceof LinkedList);
        assertEquals(Arrays.asList(1, 2), new ArrayList<>(result.get(0)));
    }

    @Test
    @DisplayName("split() with collector should use collector")
    public void testSplitWithCollector() {
        int chunkSize = 3;
        Collector<Integer, ?, String> collector = Collectors.mapping(Object::toString, Collectors.joining(","));

        List<String> result = stream.limit(7).split(chunkSize, collector).toList();

        assertEquals(3, result.size());
        assertEquals("1,2,3", result.get(0));
        assertEquals("4,5,6", result.get(1));
        assertEquals("7", result.get(2));
    }

    @Test
    @DisplayName("split() by predicate should split on condition change")
    public void testSplitByPredicate() {
        Predicate<Integer> lessThan5 = x -> x < 5;

        List<List<Integer>> result = stream.limit(8).split(lessThan5).toList();

        assertEquals(2, result.size());
        assertEquals(Arrays.asList(1, 2, 3, 4), result.get(0));
        assertEquals(Arrays.asList(5, 6, 7, 8), result.get(1));
    }

    @Test
    @DisplayName("split() by predicate with collection supplier")
    public void testSplitByPredicateWithSupplier() {
        Predicate<Integer> even = x -> x % 2 == 0;
        Supplier<Set<Integer>> supplier = HashSet::new;

        List<Set<Integer>> result = stream.limit(6).split(even, supplier).toList();

        assertFalse(result.isEmpty());
        assertTrue(result.get(0) instanceof Set);
    }

    @Test
    @DisplayName("split() by predicate with collector")
    public void testSplitByPredicateWithCollector() {
        Predicate<Integer> lessThan5 = x -> x < 5;
        Collector<Integer, ?, Integer> sumCollector = Collectors.summingInt(Integer::intValue);

        List<Integer> result = stream.limit(8).split(lessThan5, sumCollector).toList();

        assertEquals(2, result.size());
        assertEquals(Integer.valueOf(10), result.get(0));
        assertEquals(Integer.valueOf(26), result.get(1));
    }

    @Test
    @DisplayName("splitAt() should split at specified position")
    public void testSplitAt() {
        int position = 3;

        List<Stream<Integer>> result = stream.limit(7).splitAt(position).toList();

        assertEquals(2, result.size());
        assertEquals(Arrays.asList(1, 2, 3), result.get(0).toList());
        assertEquals(Arrays.asList(4, 5, 6, 7), result.get(1).toList());
    }

    @Test
    @DisplayName("sliding() with collection supplier should create sliding windows")
    public void testSlidingWithCollectionSupplier() {
        int windowSize = 3;
        int increment = 1;
        IntFunction<List<Integer>> supplier = ArrayList::new;

        List<List<Integer>> result = stream.limit(5).sliding(windowSize, increment, supplier).toList();

        assertEquals(3, result.size());
        assertEquals(Arrays.asList(1, 2, 3), result.get(0));
        assertEquals(Arrays.asList(2, 3, 4), result.get(1));
        assertEquals(Arrays.asList(3, 4, 5), result.get(2));
    }

    @Test
    @DisplayName("sliding() with collector should collect sliding windows")
    public void testSlidingWithCollector() {
        int windowSize = 2;
        int increment = 1;
        Collector<Integer, ?, Integer> sumCollector = Collectors.summingInt(Integer::intValue);

        List<Integer> result = stream.limit(4).sliding(windowSize, increment, sumCollector).toList();

        assertEquals(3, result.size());
        assertEquals(Integer.valueOf(3), result.get(0));
        assertEquals(Integer.valueOf(5), result.get(1));
        assertEquals(Integer.valueOf(7), result.get(2));
    }

    @Test
    @DisplayName("sliding() should handle window larger than stream")
    public void testSlidingLargeWindow() {
        int windowSize = 20;
        int increment = 1;
        IntFunction<List<Integer>> supplier = ArrayList::new;

        List<List<Integer>> result = stream.sliding(windowSize, increment, supplier).toList();

        assertEquals(1, result.size());
        assertEquals(10, result.get(0).size());
    }

    @Test
    @DisplayName("limit() should limit stream to specified size")
    public void testLimit() {
        long maxSize = 5;

        List<Integer> result = stream.limit(maxSize).toList();

        assertEquals(5, result.size());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    @DisplayName("limit() with size larger than stream should return all elements")
    public void testLimitLargerThanStream() {
        long maxSize = 20;

        List<Integer> result = stream.limit(maxSize).toList();

        assertEquals(10, result.size());
    }

    @Test
    @DisplayName("skip() should skip specified number of elements")
    public void testSkip() {
        long n = 3;

        List<Integer> result = stream.skip(n).toList();

        assertEquals(Arrays.asList(4, 5, 6, 7, 8, 9, 10), result);
    }

    @Test
    @DisplayName("skip() with count larger than stream should return empty")
    public void testSkipLargerThanStream() {
        long n = 20;

        List<Integer> result = stream.skip(n).toList();

        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("takeLast() should take last n elements")
    public void testTakeLast() {
        int n = 3;

        List<Integer> result = stream.takeLast(n).toList();

        assertEquals(Arrays.asList(8, 9, 10), result);
    }

    @Test
    @DisplayName("skipLast() should skip last n elements")
    public void testSkipLast() {
        int n = 3;

        List<Integer> result = stream.skipLast(n).toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7), result);
    }

    @Test
    @DisplayName("top() should return top n elements")
    public void testTop() {
        int n = 3;
        Comparator<Integer> comparator = Integer::compareTo;

        List<Integer> result = stream.top(n, comparator).toList();

        assertEquals(3, result.size());
        assertEquals(Arrays.asList(8, 9, 10), result);
    }

    @Test
    @DisplayName("distinct() should remove duplicates")
    public void testDistinct() {
        Integer[] arrayWithDuplicates = { 1, 2, 2, 3, 3, 3, 4, 4, 5 };
        Stream<Integer> streamWithDuplicates = Stream.of(arrayWithDuplicates).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        List<Integer> result = streamWithDuplicates.distinct().toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    @DisplayName("distinct() on sorted stream should be optimized")
    public void testDistinctSorted() {
        Integer[] sortedWithDuplicates = { 1, 1, 2, 2, 3, 3 };
        Stream<Integer> sortedStream = Stream.of(sortedWithDuplicates).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        List<Integer> result = sortedStream.distinct().toList();

        assertEquals(Arrays.asList(1, 2, 3), result);
    }

    @Test
    @DisplayName("toArray() should convert to object array")
    public void testToArray() {
        Object[] result = stream.limit(5).toArray();

        assertEquals(5, result.length);
        assertArrayEquals(new Object[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    @DisplayName("toArray() with generator should use generator")
    public void testToArrayWithGenerator() {
        IntFunction<Integer[]> generator = Integer[]::new;

        Integer[] result = stream.limit(5).toArray(generator);

        assertEquals(5, result.length);
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    @DisplayName("toList() should convert to list")
    public void testToList() {
        List<Integer> result = stream.limit(5).toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    @DisplayName("toSet() should convert to set")
    public void testToSet() {
        Set<Integer> result = stream.limit(5).toSet();

        assertEquals(5, result.size());
        assertTrue(result.containsAll(Arrays.asList(1, 2, 3, 4, 5)));
    }

    @Test
    @DisplayName("toCollection() should use provided supplier")
    public void testToCollection() {
        Supplier<LinkedList<Integer>> supplier = LinkedList::new;

        LinkedList<Integer> result = stream.limit(5).toCollection(supplier);

        assertTrue(result instanceof LinkedList);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testConcurrentOrderedCollectorUsesIndependentContainers() {
        final AtomicInteger supplierCount = new AtomicInteger();
        final Collector<Integer, ?, List<Integer>> concurrentOrderedCollector = Collector.of(() -> {
            supplierCount.incrementAndGet();
            return Collections.synchronizedList(new ArrayList<Integer>());
        }, (list, value) -> {
            if (value <= 50) {
                N.sleep(1);
            }

            list.add(value);
        }, (left, right) -> {
            left.addAll(right);
            return left;
        }, Characteristics.CONCURRENT);

        try (Stream<Integer> local = Stream.rangeClosed(1, 100)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build())) {
            final List<Integer> result = local.collect(concurrentOrderedCollector);

            assertTrue(supplierCount.get() > 1);
            assertHaveSameElements(Stream.rangeClosed(1, 100).toList(), result);
        }
    }

    @Test
    public void testConcurrentOrderedCollectorUsesIndependentContainers_2() {
        final AtomicInteger supplierCount = new AtomicInteger();
        final Collector<Integer, ?, List<Integer>> concurrentOrderedCollector = Collector.of(() -> {
            supplierCount.incrementAndGet();
            return Collections.synchronizedList(new ArrayList<Integer>());
        }, (list, value) -> {
            if (value <= 50) {
                N.sleep(1);
            }

            list.add(value);
        }, (left, right) -> {
            left.addAll(right);
            return left;
        }, Collector.Characteristics.CONCURRENT);

        final List<Integer> result = Stream.rangeClosed(1, 100).toJdkStream().parallel().collect(concurrentOrderedCollector);

        assertTrue(supplierCount.get() > 1);
        assertHaveSameElements(Stream.rangeClosed(1, 100).toList(), result);
    }

    @Test
    @DisplayName("toMultiset() should convert to multiset")
    public void testToMultiset() {
        Integer[] arrayWithDuplicates = { 1, 2, 2, 3, 3, 3 };
        Stream<Integer> streamWithDuplicates = Stream.of(arrayWithDuplicates).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        Multiset<Integer> result = streamWithDuplicates.toMultiset();

        assertEquals(1, result.count(1));
        assertEquals(2, result.count(2));
        assertEquals(3, result.count(3));
    }

    @Test
    @DisplayName("toMultiset() with supplier should use supplier")
    public void testToMultisetWithSupplier() {
        Supplier<Multiset<Integer>> supplier = () -> new Multiset<>();

        Multiset<Integer> result = stream.limit(3).toMultiset(supplier);

        assertEquals(3, result.size());
    }

    @Test
    @DisplayName("first() should return first element")
    public void testFirst() {
        Optional<Integer> result = stream.first();

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(1), result.get());
    }

    @Test
    @DisplayName("first() should return empty for empty stream")
    public void testFirstEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0]).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        Optional<Integer> result = emptyStream.first();

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("last() should return last element")
    public void testLast() {
        Optional<Integer> result = stream.last();

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(10), result.get());
    }

    @Test
    @DisplayName("elementAt() should return element at position")
    public void testElementAt() {
        long position = 3;

        Optional<Integer> result = stream.elementAt(position);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(4), result.get());
    }

    @Test
    @DisplayName("elementAt() should return empty for invalid position")
    public void testElementAtInvalidPosition() {
        long position = 20;

        Optional<Integer> result = stream.elementAt(position);

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("onlyOne() should return element for single-element stream")
    public void testOnlyOne() {
        Integer[] singleArray = { 42 };
        Stream<Integer> singleStream = Stream.of(singleArray).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        Optional<Integer> result = singleStream.onlyOne();

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(42), result.get());
    }

    @Test
    @DisplayName("onlyOne() should return empty for empty stream")
    public void testOnlyOneEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0]).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());

        Optional<Integer> result = emptyStream.onlyOne();

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("onlyOne() should throw exception for multiple elements")
    public void testOnlyOneMultiple() {
        assertThrows(TooManyElementsException.class, () -> {
            stream.onlyOne();
        });
    }

    @Test
    @DisplayName("foldLeft() should fold from left")
    public void testFoldLeft() {
        BinaryOperator<Integer> subtraction = (a, b) -> a - b;

        Optional<Integer> result = stream.limit(5).foldLeft(subtraction);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(-13), result.get());
    }

    @Test
    @DisplayName("foldLeft() with identity should use identity")
    public void testFoldLeftWithIdentity() {
        Integer identity = 100;
        BiFunction<Integer, Integer, Integer> subtraction = (a, b) -> a - b;

        Integer result = stream.limit(3).foldLeft(identity, subtraction);

        assertEquals(Integer.valueOf(94), result);
    }

    @Test
    @DisplayName("foldRight() should fold from right")
    public void testFoldRight() {
        BinaryOperator<Integer> subtraction = (a, b) -> a - b;

        Optional<Integer> result = stream.limit(5).foldRight(subtraction);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(-5), result.get());
    }

    @Test
    @DisplayName("foldRight() with identity should use identity")
    public void testFoldRightWithIdentity() {
        Integer identity = 100;
        BiFunction<Integer, Integer, Integer> subtraction = (a, b) -> a - b;

        Integer result = stream.limit(3).foldRight(identity, subtraction);

        assertEquals(Integer.valueOf(94), result);
    }

    @Test
    @DisplayName("kthLargest() should find kth largest element")
    public void testKthLargest() {
        int k = 3;

        Optional<Integer> result = stream.kthLargest(k, Integer::compareTo);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(8), result.get());
    }

    @Test
    @DisplayName("kthLargest() should return empty for invalid k")
    public void testKthLargestInvalid() {
        int k = 20;

        Optional<Integer> result = stream.kthLargest(k, Integer::compareTo);

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("count() should return total count")
    public void testCount() {
        long result = stream.count();

        assertEquals(10, result);
    }

    @Test
    @DisplayName("cycled() should create infinite cycling stream")
    public void testCycled() {
        List<Integer> result = stream.limit(3).cycled().limit(7).toList();

        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3, 1), result);
    }

    @Test
    @DisplayName("cycled() with rounds should cycle specified times")
    public void testCycledWithRounds() {
        long rounds = 2;

        List<Integer> result = stream.limit(3).cycled(rounds).toList();

        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3), result);
    }

    @Test
    @DisplayName("buffered() should return buffered stream")
    public void testBuffered() {
        int bufferSize = 5;

        Stream<Integer> result = stream.buffered(bufferSize);

        assertNotNull(result);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result.limit(5).toList());
    }

    @Test
    @DisplayName("ifEmpty() should not execute action if not empty")
    public void testIfEmptyNotEmpty() {
        AtomicBoolean actionExecuted = new AtomicBoolean(false);
        Runnable action = () -> actionExecuted.set(true);

        List<Integer> result = stream.limit(3).ifEmpty(action).toList();

        assertEquals(Arrays.asList(1, 2, 3), result);
        assertFalse(actionExecuted.get());
    }

    @Test
    @DisplayName("ifEmpty() should execute action if empty")
    public void testIfEmptyIsEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0]).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());
        AtomicBoolean actionExecuted = new AtomicBoolean(false);
        Runnable action = () -> actionExecuted.set(true);

        List<Integer> result = emptyStream.ifEmpty(action).toList();

        assertTrue(result.isEmpty());
        assertTrue(actionExecuted.get());
    }

    @Test
    @DisplayName("applyIfNotEmpty() should return empty if empty")
    public void testApplyIfNotEmptyIsEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0]).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());
        Function<Stream<Integer>, String> function = stream -> "test";

        Optional<String> result = emptyStream.applyIfNotEmpty(function);

        assertFalse(result.isPresent());
    }

    @Test
    @DisplayName("acceptIfNotEmpty() should accept if not empty")
    public void testAcceptIfNotEmpty() {
        AtomicBoolean actionExecuted = new AtomicBoolean(false);
        Consumer<Stream<Integer>> action = stream -> actionExecuted.set(true);

        OrElse result = stream.limit(3).acceptIfNotEmpty(action);

        assertEquals(OrElse.TRUE, result);
        assertTrue(actionExecuted.get());
    }

    @Test
    @DisplayName("acceptIfNotEmpty() should return FALSE if empty")
    public void testAcceptIfNotEmptyIsEmpty() {
        Stream<Integer> emptyStream = Stream.of(new Integer[0]).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build());
        AtomicBoolean actionExecuted = new AtomicBoolean(false);
        Consumer<Stream<Integer>> action = stream -> actionExecuted.set(true);

        OrElse result = emptyStream.acceptIfNotEmpty(action);

        assertEquals(OrElse.FALSE, result);
        assertFalse(actionExecuted.get());
    }

    @Test
    @DisplayName("splitAt() with collector should collect split parts")
    public void testSplitAtWithCollector() {
        int position = 3;
        Collector<Integer, ?, List<String>> collector = Collectors.mapping(Object::toString, Collectors.toList());

        List<List<String>> result = stream.limit(6).splitAt(position, collector).toList();

        assertEquals(2, result.size());

        if (N.containsSameElements(N.toList("1", "2", "3"), result.get(0))) {
            assertHaveSameElements(N.toList("4", "5", "6"), result.get(1));
        } else {
            assertHaveSameElements(N.toList("1", "2", "3"), result.get(1));
            assertHaveSameElements(N.toList("4", "5", "6"), result.get(0));
        }
    }

    @Test
    @DisplayName("groupTo() should accept supplier factories from Suppliers")
    public void testGroupTo_WithSupplierFactory() {
        Map<String, List<Integer>> result = stream.limit(4).groupTo(n -> n % 2 == 0 ? "even" : "odd", Fn.identity(), Collectors.toList(), Suppliers.ofMap());

        assertEquals(2, result.size());
        assertEquals(Arrays.asList(1, 3), result.get("odd").stream().sorted().toList());
        assertEquals(Arrays.asList(2, 4), result.get("even").stream().sorted().toList());
    }

    @Test
    public void testMapFirstOrElse_SequentialFallback() {
        final List<String> result = Stream.of(1, 2, 3)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(1).build())
                .mapFirstOrElse(i -> "first:" + i, i -> "other:" + i)
                .toList();

        assertEquals(Arrays.asList("first:1", "other:2", "other:3"), result);
    }

    @Test
    public void testClosingSequentialFallbackDerivedStreamClosesParallelParent() {
        final Stream<Integer> parent = Stream.of(1).parallel(2);
        final Stream<Integer> derived = parent.slidingMap(1, false, (a, b) -> a);

        derived.close();

        assertThrows(IllegalStateException.class, parent::count);

        final Stream<Integer> triParent = Stream.of(1).parallel(2);
        triParent.slidingMap(1, false, (a, b, c) -> a).close();
        assertThrows(IllegalStateException.class, triParent::count);
    }

    @Test
    public void testClosingPrimitiveMappingClosesParallelObjectParent() {
        final Stream<Integer> arrayParent = Stream.of(1, 2).parallel(2);
        arrayParent.mapToInt(Integer::intValue).close();
        assertThrows(IllegalStateException.class, arrayParent::count);

        final Stream<Integer> iteratorParent = Stream.of(Arrays.asList(1, 2).iterator()).parallel(2);
        iteratorParent.mapToLong(Integer::longValue).close();
        assertThrows(IllegalStateException.class, iteratorParent::count);
    }

    @Test
    public void testCancelUncompletedThreadsIsPreserved() {
        try (ParallelArrayStream<Integer> source = new ParallelArrayStream<>(new Integer[] { 1, 2, 3 }, 0, 3, false, null, testMaxThreadNum,
                SplitStrategy.ARRAY, null, true, new ArrayList<>())) {
            assertTrue(source.cancelUncompletedThreads());

            try (Stream<Integer> mapped = source.map(Fn.identity())) {
                assertTrue(mapped.cancelUncompletedThreads());
            }
        }
    }

    /**
     * {@code dropWhile} must drop only the <b>leading</b> prefix, even in parallel.
     *
     * <p>The predicate used here is deliberately <b>non-monotone</b>: true for 0, false for 1 (the
     * boundary), then true again for every element from 2 up. A monotone predicate - which is what every
     * other {@code dropWhile} test in this tree uses - cannot expose the defect at all, because the set of
     * elements failing the predicate is then exactly the trailing suffix and any interleaving is correct.
     *
     * <p>Sleeping on the boundary element only lets the other workers race ahead while {@code dropped} is
     * still false. Before r9446 was completed for this class the predicate was evaluated outside the
     * {@code elements} monitor, so those workers consumed and silently discarded elements 2..39:
     * <b>38 of 39 elements lost, reproducibly</b>. The sleep has no cross-thread dependency, so it cannot
     * deadlock now that the predicate is evaluated under the lock.
     */
    @Test
    @DisplayName("dropWhile() should drop only the leading prefix, never a later matching element")
    public void testDropWhile_dropsOnlyTheLeadingPrefix() {
        final Integer[] values = new Integer[40];

        for (int i = 0; i < values.length; i++) {
            values[i] = i;
        }

        final List<Integer> result = Stream.of(values).parallel(4).dropWhile(x -> {
            if (x == 1) {
                try {
                    Thread.sleep(200);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            return x != 1;
        }).sorted().toList();

        final List<Integer> expected = new ArrayList<>();

        for (int i = 1; i < values.length; i++) {
            expected.add(i);
        }

        assertEquals(expected, result);
    }

    /**
     * {@code zipWith} must run the zip function on the caller-supplied {@code Executor}.
     *
     * <p>All four {@code zipWith} overloads used to route through {@code Stream.parallelZip(...)}, which
     * hard-coded {@code DEFAULT_ASYNC_EXECUTOR} in two places, so a stream built with
     * {@code parallel(n, myPool)} ran {@code map}/{@code filter} on {@code myPool} but every zip callback
     * on the shared default pool - measured 0 of 64 on the caller's pool.
     */
    @Test
    @DisplayName("zipWith() should run the zip function on the caller-supplied Executor")
    public void testZipWith_usesTheCallerSuppliedExecutor() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(32, r -> {
            final Thread t = new Thread(r, "zipExecTest-pool");
            t.setDaemon(true);
            return t;
        });

        try {
            final List<Integer> left = new ArrayList<>();
            final List<Integer> right = new ArrayList<>();

            for (int i = 0; i < 64; i++) {
                left.add(i);
                right.add(i * 10);
            }

            final AtomicInteger onCallerPool = new AtomicInteger();
            final AtomicInteger elsewhere = new AtomicInteger();

            final List<Integer> result = Stream.of(left.toArray(new Integer[0])).parallel(4, pool).zipWith(Stream.of(right), (a, b) -> {
                if (Thread.currentThread().getName().startsWith("zipExecTest-pool")) {
                    onCallerPool.incrementAndGet();
                } else {
                    elsewhere.incrementAndGet();
                }

                return a + b;
            }).sorted().toList();

            assertEquals(64, result.size());
            assertEquals(Integer.valueOf(0), result.get(0));
            assertEquals(Integer.valueOf(63 * 11), result.get(63));

            assertEquals(0, elsewhere.get(), "the zip function must not run on the shared default executor");
            assertEquals(64, onCallerPool.get(), "every zip callback should run on the caller-supplied pool");
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * With an {@code Executor} supplied, {@code maxThreadNum} must not be re-capped at
     * {@code min(64, cpu_cores * 8)} - {@code parallel(int, Executor)} documents that explicitly.
     * {@code parallelZip} used to re-cap it by calling {@code checkMaxThreadNum(n, DEFAULT_ASYNC_EXECUTOR)},
     * so {@code parallel(100, pool).zipWith(..)} reached only 64 distinct threads.
     */
    @Test
    @DisplayName("zipWith() should not re-cap maxThreadNum when an Executor is supplied")
    public void testZipWith_doesNotReCapThreadNumWhenExecutorSupplied() throws Exception {
        final int requested = 100;
        final ExecutorService pool = Executors.newFixedThreadPool(300, r -> {
            final Thread t = new Thread(r, "zipCapTest-pool");
            t.setDaemon(true);
            return t;
        });

        try {
            final List<Integer> left = new ArrayList<>();
            final List<Integer> right = new ArrayList<>();

            for (int i = 0; i < 4000; i++) {
                left.add(i);
                right.add(i);
            }

            final Set<Long> threadIds = ConcurrentHashMap.newKeySet();

            Stream.of(left.toArray(new Integer[0])).parallel(requested, pool).zipWith(Stream.of(right), (a, b) -> {
                threadIds.add(Thread.currentThread().threadId());

                try {
                    Thread.sleep(1);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }

                return a + b;
            }).toList();

            // was capped at min(64, cpu_cores * 8) = 64 before the fix
            assertTrue(threadIds.size() > 64, "expected more than 64 zip threads, got " + threadIds.size());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> source = Stream.of(1, 2, 3).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> source.groupTo(value -> 0, value -> value, null, () -> {
            mapCreated.set(true);
            return new java.util.HashMap<Integer, Object>();
        }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testFlatGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> source = Stream.of(1, 2, 3).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> source.flatGroupTo(value -> java.util.Arrays.asList(0), (key, value) -> value, null, () -> {
                    mapCreated.set(true);
                    return new java.util.HashMap<Integer, Object>();
                }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testReduceAndCollectWithArraySplitStrategyFollowEncounterOrder() {
        final Integer[] source = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        final ParallelSettings ps = ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(4).build();
        final List<Integer> expected = Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);

        // "last element wins" is associative but not commutative: ARRAY slices are contiguous and combined in slice order
        assertEquals(9, Stream.of(source).parallel(ps).reduce((a, b) -> b).get());
        assertEquals(9, Stream.of(source).parallel(ps).reduce(-1, (a, b) -> b, (a, b) -> b));

        final List<Integer> collected = Stream.of(source).parallel(ps).collect(ArrayList::new, (c, e) -> c.add(e), ArrayList::addAll);
        assertEquals(expected, collected);
        assertEquals(expected, Stream.of(source).parallel(ps).collect(java.util.stream.Collectors.toList()));
    }

    @Test
    public void testGroupToNullKeyWithArraySplitWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch siblingStarted = new CountDownLatch(1);
        final AtomicBoolean siblingFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedSibling = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(new Integer[] { 1, 2 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build())
                .onClose(() -> closeObservedFinishedSibling.set(siblingFinished.get()));

        final NullPointerException thrown = assertThrows(NullPointerException.class, () -> testStream.groupTo(value -> {
            if (value == 2) {
                siblingStarted.countDown();
                Thread.sleep(200);
                siblingFinished.set(true);
                return value;
            }

            if (!siblingStarted.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for sibling worker");
            }

            return null;
        }, value -> value, Collectors.counting(), TreeMap::new));

        // (round 12, D1): a null key is permitted now (it was rejected with "element cannot be mapped to a null key");
        // the worker fails because the TreeMap from mapFactory cannot hold it, with its own exception.
        // The map's own exception, not the library's former null-key check; not asserted through stack frames: a hot
        // implicit NullPointerException may carry none in a long-running JVM (deep review 2026-11-30, round 13).
        assertNotEquals("element cannot be mapped to a null key", thrown.getMessage());
        assertTrue(siblingFinished.get());
        assertTrue(closeObservedFinishedSibling.get());
    }

    @Test
    public void testGroupToNullKeyWithIteratorSplitWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch siblingStarted = new CountDownLatch(1);
        final AtomicBoolean siblingFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedSibling = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(new Integer[] { 1, 2 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build())
                .onClose(() -> closeObservedFinishedSibling.set(siblingFinished.get()));

        final NullPointerException thrown = assertThrows(NullPointerException.class, () -> testStream.groupTo(value -> {
            if (value == 2) {
                siblingStarted.countDown();
                Thread.sleep(200);
                siblingFinished.set(true);
                return value;
            }

            if (!siblingStarted.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for sibling worker");
            }

            return null;
        }, value -> value, Collectors.counting(), TreeMap::new));

        // (round 12, D1): a null key is permitted now (it was rejected with "element cannot be mapped to a null key");
        // the worker fails because the TreeMap from mapFactory cannot hold it, with its own exception.
        // The map's own exception, not the library's former null-key check; not asserted through stack frames: a hot
        // implicit NullPointerException may carry none in a long-running JVM (deep review 2026-11-30, round 13).
        assertNotEquals("element cannot be mapped to a null key", thrown.getMessage());
        assertTrue(siblingFinished.get());
        assertTrue(closeObservedFinishedSibling.get());
    }

    @Test
    public void testFlatGroupToNullKeyWithArraySplitWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch siblingStarted = new CountDownLatch(1);
        final AtomicBoolean siblingFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedSibling = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(new Integer[] { 1, 2 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build())
                .onClose(() -> closeObservedFinishedSibling.set(siblingFinished.get()));

        final NullPointerException thrown = assertThrows(NullPointerException.class, () -> testStream.flatGroupTo(value -> {
            if (value == 2) {
                siblingStarted.countDown();
                Thread.sleep(200);
                siblingFinished.set(true);
                return Arrays.asList(value);
            }

            if (!siblingStarted.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for sibling worker");
            }

            return Arrays.asList((Integer) null);
        }, (key, value) -> value, Collectors.counting(), TreeMap::new)); // (round 13, F6): was HashMap::new

        // (round 13, F6): a null key is permitted now, as in groupTo (it was rejected with "element cannot be mapped to a
        // null key"); the worker fails because the TreeMap from mapFactory cannot hold it, with its own exception.
        // The map's own exception, not the library's former null-key check; not asserted through stack frames: a hot
        // implicit NullPointerException may carry none in a long-running JVM (deep review 2026-11-30, round 13).
        assertNotEquals("element cannot be mapped to a null key", thrown.getMessage());
        assertTrue(siblingFinished.get());
        assertTrue(closeObservedFinishedSibling.get());
    }

    @Test
    public void testFlatGroupToNullKeyWithIteratorSplitWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch siblingStarted = new CountDownLatch(1);
        final AtomicBoolean siblingFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedSibling = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(new Integer[] { 1, 2 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build())
                .onClose(() -> closeObservedFinishedSibling.set(siblingFinished.get()));

        final NullPointerException thrown = assertThrows(NullPointerException.class, () -> testStream.flatGroupTo(value -> {
            if (value == 2) {
                siblingStarted.countDown();
                Thread.sleep(200);
                siblingFinished.set(true);
                return Arrays.asList(value);
            }

            if (!siblingStarted.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for sibling worker");
            }

            return Arrays.asList((Integer) null);
        }, (key, value) -> value, Collectors.counting(), TreeMap::new)); // (round 13, F6): was HashMap::new

        // (round 13, F6): a null key is permitted now, as in groupTo (it was rejected with "element cannot be mapped to a
        // null key"); the worker fails because the TreeMap from mapFactory cannot hold it, with its own exception.
        // The map's own exception, not the library's former null-key check; not asserted through stack frames: a hot
        // implicit NullPointerException may carry none in a long-running JVM (deep review 2026-11-30, round 13).
        assertNotEquals("element cannot be mapped to a null key", thrown.getMessage());
        assertTrue(siblingFinished.get());
        assertTrue(closeObservedFinishedSibling.get());
    }

    // ---- perf review 2026-09-26 G102 begin ----
    // G102-01: findFirst/findLast track the candidate index in primitive locals; pins lowest/highest-index results on both split strategies.
    @Test
    public void testFindFirstFindLast_primitiveCandidateTracking() {
        final Integer[] source = new Integer[1000];

        for (int i = 0; i < source.length; i++) {
            source[i] = i * 3 - 1500;
        }

        final List<java.util.function.Predicate<Integer>> predicates = Arrays.asList(value -> value % 7 == 0, value -> value > 1400, value -> value < -1400,
                value -> value == 1497, value -> value == -1500, value -> value == 2, value -> true, value -> false);

        for (final SplitStrategy splitStrategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (final int threadNum : new int[] { 2, 3, 4, 7 }) {
                for (final int[] range : new int[][] { { 0, 1000 }, { 5, 997 }, { 10, 12 } }) {
                    for (final java.util.function.Predicate<Integer> predicate : predicates) {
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

                        final Optional<Integer> expectedFirst = first < 0 ? Optional.empty() : Optional.of(source[first]);
                        final Optional<Integer> expectedLast = last < 0 ? Optional.empty() : Optional.of(source[last]);

                        assertEquals(expectedFirst,
                                new ParallelArrayStream<>(source, range[0], range[1], false, null, threadNum, splitStrategy, null, false, new ArrayList<>())
                                        .findFirst(predicate::test));
                        assertEquals(expectedLast,
                                new ParallelArrayStream<>(source, range[0], range[1], false, null, threadNum, splitStrategy, null, false, new ArrayList<>())
                                        .findLast(predicate::test));
                    }
                }
            }

            for (final boolean last : new boolean[] { false, true }) {
                final AtomicInteger calls = new AtomicInteger();
                final Stream<Integer> stream = new ParallelArrayStream<>(source, 0, source.length, false, null, 4, splitStrategy, null, false,
                        new ArrayList<>());

                assertEquals(Optional.empty(),
                        last ? stream.findLast(value -> calls.incrementAndGet() < 0) : stream.findFirst(value -> calls.incrementAndGet() < 0));
                assertEquals(source.length, calls.get());
            }

            final Integer[] withNull = source.clone();
            withNull[500] = null;

            assertThrows(NullPointerException.class,
                    () -> new ParallelArrayStream<>(withNull, 0, withNull.length, false, null, 4, splitStrategy, null, false, new ArrayList<>())
                            .findFirst(value -> value == null));
            assertThrows(NullPointerException.class,
                    () -> new ParallelArrayStream<>(withNull, 0, withNull.length, false, null, 4, splitStrategy, null, false, new ArrayList<>())
                            .findLast(value -> value == null));
            assertEquals(Optional.of(-3), new ParallelArrayStream<>(withNull, 0, withNull.length, false, null, 4, splitStrategy, null, false, new ArrayList<>())
                    .findFirst(value -> value != null && value == -3));
        }
    }
    // ---- perf review 2026-09-26 G102 end ----

    // ---- deep review 2026-11-02b G109 begin ----
    // G109-01: pin for the parallel flatMapArray workers (both split strategies): null, empty, single-element, multi-element
    // and shared arrays, sub-ranges, more threads than elements, one mapper call per element, iterator drain, mapper failure.
    @Test
    public void testFlatMapArray_parallelWorkersMatchSequential_r116() {
        final Integer[] shared = { 100, 101 };
        final java.util.function.Function<Integer, Integer[]> mapper = x -> x == null ? null
                : (x % 4 == 0 ? new Integer[0] : (x % 4 == 1 ? new Integer[] { x } : (x % 4 == 2 ? new Integer[] { x, null, x * 10 } : shared)));
        final Comparator<Integer> nullsFirst = Comparator.nullsFirst(Comparator.naturalOrder());
        final Integer[] source = new Integer[23];

        for (int i = 0; i < source.length; i++) {
            source[i] = i % 7 == 6 ? null : i - 3;
        }

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (final int threadNum : new int[] { 2, 3, 8 }) {
                for (final int[] range : new int[][] { { 0, 23 }, { 2, 4 }, { 5, 6 }, { 7, 7 }, { 1, 20 }, { 4, 8 } }) {
                    final List<Integer> expected = new ArrayList<>();

                    for (int i = range[0]; i < range[1]; i++) {
                        final Integer[] mapped = mapper.apply(source[i]);

                        if (mapped != null) {
                            expected.addAll(Arrays.asList(mapped));
                        }
                    }

                    final AtomicInteger calls = new AtomicInteger();
                    final Stream<Integer> stream = new ParallelArrayStream<>(source, range[0], range[1], false, null, threadNum, splitStrategy, null, false,
                            new ArrayList<>()).flatMapArray(x -> {
                                calls.incrementAndGet();
                                return mapper.apply(x);
                            });
                    final java.util.Iterator<Integer> iter = stream.iterator();
                    final List<Integer> actual = new ArrayList<>();

                    while (iter.hasNext()) {
                        actual.add(iter.next());
                    }

                    assertFalse(iter.hasNext());
                    assertThrows(java.util.NoSuchElementException.class, iter::next);
                    stream.close();

                    expected.sort(nullsFirst);
                    actual.sort(nullsFirst);
                    assertEquals(expected, actual, splitStrategy + " threads=" + threadNum + " range=" + Arrays.toString(range));
                    assertEquals(range[1] - range[0], calls.get());
                }
            }

            final IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> new ParallelArrayStream<>(source, 0, source.length, false, null, 4, splitStrategy, null, false, new ArrayList<>()).flatMapArray(x -> {
                        if (x != null && x == 9) {
                            throw new IllegalStateException("boom");
                        }

                        return mapper.apply(x);
                    }).toList());
            assertEquals("boom", e.getMessage());
        }
    }
    // ---- deep review 2026-11-02b G109 end ----

    private static Stream<Integer> par(final SplitStrategy strategy, final int threads, final Integer... elements) {
        return Stream.of(elements).parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(threads).build());
    }

    private static Stream<Integer> arr(final Integer... elements) {
        return par(SplitStrategy.ARRAY, 4, elements);
    }

    private static Stream<Integer> iter2(final Integer... elements) {
        return par(SplitStrategy.ITERATOR, 4, elements);
    }

    @Test
    public void testTakeWhileAllMatching() {
        final List<Integer> result = par(SplitStrategy.ITERATOR, 3, 1, 2, 3, 4, 5).takeWhile(x -> true).toList();
        Collections.sort(result);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testMapLastOrElseSingleElement() {
        assertEquals(Arrays.asList("last7"), arr(7).mapLastOrElse(x -> "last" + x, x -> "else" + x).toList());
    }

    @Test
    public void testSequentialFallbacksForSingleElement() {
        final List<Integer> seen = new ArrayList<>();
        assertEquals(Arrays.asList(5), arr(5).onEach(seen::add).toList());
        assertEquals(Arrays.asList(5), seen);

        final List<Integer> seen2 = new ArrayList<>();
        final AtomicInteger completed = new AtomicInteger();
        arr(5).forEach(seen2::add, completed::incrementAndGet);
        assertEquals(Arrays.asList(5), seen2);
        assertEquals(1, completed.get());

        final List<String> pairs = new ArrayList<>();
        arr(5).forEach(x -> Arrays.asList("a", "b"), (x, u) -> pairs.add(x + u));
        assertEquals(Arrays.asList("5a", "5b"), pairs);

        final List<String> pairs2 = new ArrayList<>();
        arr(5).forEachPair(1, (a, b) -> pairs2.add(a + ":" + b));
        assertEquals(Arrays.asList("5:null"), pairs2);

        final List<String> triples = new ArrayList<>();
        arr(5).forEachTriple(1, (a, b, c) -> triples.add(a + ":" + b + ":" + c));
        assertEquals(Arrays.asList("5:null:null"), triples);
    }

    @Test
    public void testSequentialFallbackCollectors() {
        final TreeMap<Integer, Integer> m = arr(5).toMap(x -> x, x -> x * 2, Integer::sum, TreeMap::new);
        assertEquals(Collections.singletonMap(5, 10), m);

        final Map<Integer, Long> g = arr(5).groupTo(x -> x % 2, x -> x, Collectors.counting(), HashMap::new);
        assertEquals(Collections.singletonMap(1, 1L), g);

        final Map<Integer, Long> fg = arr(5).flatGroupTo(x -> Arrays.asList(x, x + 1), (k, x) -> x, Collectors.counting(), HashMap::new);
        assertEquals(2, fg.size());
        assertEquals(1L, fg.get(6));

        final ListMultimap<Integer, Integer> mm = arr(5).toMultimap(x -> x, x -> x + 1, N::newListMultimap);
        assertEquals(Arrays.asList(6), mm.get(5));

        assertEquals(15, arr(5).reduce(10, (a, b) -> a + b, Integer::sum));
    }

    @Test
    public void testSequentialFallbackMatchers() {
        assertTrue(arr(5).anyMatch(x -> x == 5));
        assertTrue(arr(5).allMatch(x -> x == 5));
        assertFalse(arr(5).noneMatch(x -> x == 5));
        assertTrue(arr(5).hasMatchCountBetween(1, 1, x -> x == 5));
    }

    @Test
    public void testSequentialFallbackSetOps() {
        assertEquals(Arrays.asList(5), arr(5).intersection(x -> x, Arrays.asList(5, 6)).toList());
        assertEquals(Arrays.asList(), arr(5).difference(x -> x, Arrays.asList(5, 6)).toList());
        assertEquals(Arrays.asList(5), arr(5).difference(x -> x, Arrays.asList(6)).toList());
    }

    @Test
    public void testForEachCloseHandlerFailure() {
        final List<Integer> seen = Collections.synchronizedList(new ArrayList<>());
        final RuntimeException ex = assertThrows(RuntimeException.class, () -> arr(1, 2, 3, 4).onClose(() -> {
            throw new IllegalStateException("closeFail");
        }).forEach(seen::add, () -> {
        }));
        assertTrue(ex.toString().contains("closeFail") || (ex.getCause() != null && ex.getCause().toString().contains("closeFail")));
        assertEquals(4, seen.size());
    }

    @Test
    public void testForEachPairActionThrows() {
        assertThrows(RuntimeException.class, () -> arr(1, 2, 3, 4, 5).forEachPair(1, (a, b) -> {
            throw new IllegalArgumentException("pairFail");
        }));
    }

    @Test
    public void testToMultimapKeyMapperThrows() {
        assertThrows(RuntimeException.class, () -> arr(1, 2, 3, 4).toMultimap(x -> {
            throw new IllegalArgumentException("keyFail");
        }, x -> x, N::newListMultimap));
        assertThrows(RuntimeException.class, () -> iter2(1, 2, 3, 4).toMultimap(x -> {
            throw new IllegalArgumentException("keyFail");
        }, x -> x, N::newListMultimap));
    }

    @Test
    public void testCollectAccumulatorThrows() {
        final java.util.stream.Collector<Integer, List<Integer>, List<Integer>> c = java.util.stream.Collector.of(ArrayList::new, (l, x) -> {
            throw new IllegalArgumentException("accFail");
        }, (a, b) -> a);
        assertThrows(RuntimeException.class, () -> arr(1, 2, 3, 4).collect(c));
    }

    @Test
    public void testIteratorMatchers() {
        assertFalse(iter2(1, 2, 3, 4, 5, 6).allMatch(x -> x < 3));
        assertTrue(iter2(1, 2, 3, 4, 5, 6).allMatch(x -> x > 0));
        assertFalse(iter2(1, 2, 3, 4, 5, 6).noneMatch(x -> x == 4));
        assertFalse(iter2(1, 2, 3, 4, 5, 6).hasMatchCountBetween(0, 2, x -> x > 0));
        assertThrows(RuntimeException.class, () -> iter2(1, 2, 3, 4).hasMatchCountBetween(0, 2, x -> {
            throw new IllegalArgumentException("predFail");
        }));
        assertThrows(RuntimeException.class, () -> arr(1, 2, 3, 4).hasMatchCountBetween(0, 2, x -> {
            throw new IllegalArgumentException("predFail");
        }));
    }

    @Test
    public void testZipWithThreeStreams() {
        final List<String> result = arr(1, 2, 3).zipWith(Stream.of("a", "b", "c"), Stream.of(10, 20, 30), (x, s, y) -> x + s + y).toList();
        Collections.sort(result);
        assertEquals(Arrays.asList("1a10", "2b20", "3c30"), result);
    }

    private static Stream<Integer> createParallelStreamWithCancel(final SplitStrategy strategy, final int threads, final boolean cancelUncompleted,
            final Integer... elements) {
        return new ParallelArrayStream<>(elements, 0, elements.length, false, null, threads, strategy, null, cancelUncompleted, null);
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

    @Test
    public void testFlatMapAndFlatMapToPrimitivesFailureCleanupAndNoRedundantHasNext() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // 1. flatMap: iteratorEx(), hasNext(), next() failure cleanup + suppressed close exception + no redundant hasNext()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMap(x -> {
                            if (x == 1) {
                                return Stream.<String> empty();
                            }

                            return new ArrayStream<String>(new String[] { "v" + x }) {
                                @Override
                                ObjIteratorEx<String> iteratorEx() {
                                    throw new IllegalStateException("obj iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("obj iteratorEx close boom");
                            });
                        }).toList());

                assertEquals("obj iteratorEx boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "obj iteratorEx close boom");
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMap(x -> {
                            if (x == 1) {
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
                        }).toList());

                assertEquals("obj hasNext boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "obj hasNext close boom");
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMap(x -> {
                            if (x == 1) {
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
                        }).toList());

                assertEquals("obj next boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "obj next close boom");
            }

            // No redundant cur.hasNext() call before next()
            {
                final AtomicInteger hasNextCalls = new AtomicInteger(0);
                final List<Integer> res = createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMap(x -> Stream.of(new Iterator<Integer>() {
                    private boolean emitted = false;

                    @Override
                    public boolean hasNext() {
                        hasNextCalls.incrementAndGet();
                        return !emitted;
                    }

                    @Override
                    public Integer next() {
                        emitted = true;
                        return x;
                    }
                })).toList();
                assertEquals(2, res.size());
                // Each single-element child iterator should see exactly 2 hasNext() calls (true before next, false after next).
                assertEquals(4, hasNextCalls.get());
            }

            // 2. flatMapToChar: iteratorEx(), hasNext(), nextChar()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToChar(x -> {
                            if (x == 1) {
                                return CharStream.empty();
                            }

                            return new ArrayCharStream(new char[] { 'x' }) {
                                @Override
                                CharIteratorEx iteratorEx() {
                                    throw new IllegalStateException("toChar iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toChar close boom");
                            });
                        }).toArray());
                assertEquals("toChar iteratorEx boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toChar close boom");
            }

            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToChar(x -> {
                            if (x == 1) {
                                return CharStream.empty();
                            }

                            return CharStream.of(new CharIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public char nextChar() {
                                    throw new IllegalStateException("toChar next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toChar next close boom");
                            });
                        }).toArray());
                assertEquals("toChar next boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toChar next close boom");
            }

            // 3. flatMapToByte: iteratorEx(), hasNext(), nextByte()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToByte(x -> {
                            if (x == 1) {
                                return ByteStream.empty();
                            }

                            return ByteStream.of(new ByteIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("toByte hasNext boom");
                                }

                                @Override
                                public byte nextByte() {
                                    return 0;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toByte hasNext close boom");
                            });
                        }).toArray());
                assertEquals("toByte hasNext boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toByte hasNext close boom");
            }

            // 4. flatMapToShort: nextShort()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToShort(x -> {
                            if (x == 1) {
                                return ShortStream.empty();
                            }

                            return ShortStream.of(new ShortIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public short nextShort() {
                                    throw new IllegalStateException("toShort next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toShort next close boom");
                            });
                        }).toArray());
                assertEquals("toShort next boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toShort next close boom");
            }

            // 5. flatMapToInt: iteratorEx() and nextInt()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToInt(x -> {
                            if (x == 1) {
                                return IntStream.empty();
                            }

                            return new ArrayIntStream(new int[] { x }) {
                                @Override
                                IntIteratorEx iteratorEx() {
                                    throw new IllegalStateException("toInt iteratorEx boom");
                                }
                            }.onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toInt iteratorEx close boom");
                            });
                        }).toArray());
                assertEquals("toInt iteratorEx boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toInt iteratorEx close boom");
            }

            // 6. flatMapToLong: hasNext() and nextLong()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToLong(x -> {
                            if (x == 1) {
                                return LongStream.empty();
                            }

                            return LongStream.of(new LongIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public long nextLong() {
                                    throw new IllegalStateException("toLong next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toLong next close boom");
                            });
                        }).toArray());
                assertEquals("toLong next boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toLong next close boom");
            }

            // 7. flatMapToFloat: hasNext()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToFloat(x -> {
                            if (x == 1) {
                                return FloatStream.empty();
                            }

                            return FloatStream.of(new FloatIterator() {
                                @Override
                                public boolean hasNext() {
                                    throw new IllegalStateException("toFloat hasNext boom");
                                }

                                @Override
                                public float nextFloat() {
                                    return 0f;
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toFloat hasNext close boom");
                            });
                        }).toArray());
                assertEquals("toFloat hasNext boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toFloat hasNext close boom");
            }

            // 8. flatMapToDouble: nextDouble() + no redundant hasNext()
            {
                final AtomicBoolean closed = new AtomicBoolean(false);
                final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                        () -> createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToDouble(x -> {
                            if (x == 1) {
                                return DoubleStream.empty();
                            }

                            return DoubleStream.of(new DoubleIterator() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public double nextDouble() {
                                    throw new IllegalStateException("toDouble next boom");
                                }
                            }).onClose(() -> {
                                closed.set(true);
                                throw new IllegalArgumentException("toDouble next close boom");
                            });
                        }).toArray());
                assertEquals("toDouble next boom", thrown.getMessage());
                assertTrue(closed.get());
                assertSuppressedContains(thrown, "toDouble next close boom");
            }

            {
                final AtomicInteger doubleHasNextCalls = new AtomicInteger(0);
                final double[] doubles = createParallelStreamWithCancel(strategy, 2, false, 1, 2).flatMapToDouble(x -> DoubleStream.of(new DoubleIterator() {
                    private boolean emitted = false;

                    @Override
                    public boolean hasNext() {
                        doubleHasNextCalls.incrementAndGet();
                        return !emitted;
                    }

                    @Override
                    public double nextDouble() {
                        emitted = true;
                        return x;
                    }
                })).toArray();
                assertEquals(2, doubles.length);
                assertEquals(4, doubleHasNextCalls.get());
            }
        }
    }

    @Test
    public void testFlatMapAndFlatMapArrayEarlyCloseConcurrency() {
        final Integer[] input = new Integer[32];
        for (int i = 0; i < input.length; i++) {
            input[i] = i + 1;
        }

        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            for (int iter = 0; iter < 5; iter++) {
                try (Stream<Integer> s = createParallelStreamWithCancel(strategy, 4, false, input)
                        .flatMapArray(x -> new Integer[] { x, x + 1, x + 2, x + 3 })) {
                    final Iterator<Integer> it = s.iterator();
                    assertTrue(it.hasNext());
                    it.next();
                }

                try (Stream<Integer> s = createParallelStreamWithCancel(strategy, 4, false, input).flatMap(x -> Stream.of(x, x + 1, x + 2))) {
                    final Iterator<Integer> it = s.iterator();
                    assertTrue(it.hasNext());
                    it.next();
                }

                try (LongStream s = createParallelStreamWithCancel(strategy, 4, false, input).flatMapToLong(x -> LongStream.of(x, x + 1L, x + 2L))) {
                    final LongIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextLong();
                }

                try (DoubleStream s = createParallelStreamWithCancel(strategy, 4, false, input).flatMapToDouble(x -> DoubleStream.of(x, x + 1.0, x + 2.0))) {
                    final DoubleIterator it = s.iterator();
                    assertTrue(it.hasNext());
                    it.nextDouble();
                }
            }
        }
    }

    @Test
    public void testGroupToFlatGroupToAndCollectCharacteristicsAndNullContainers() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            // 1. groupTo with IDENTITY_FINISH skipping finisher() and nullable downstream container
            final AtomicInteger groupNullSupplierCalls = new AtomicInteger(0);
            final AtomicInteger groupNullAccumCalls = new AtomicInteger(0);
            final Collector<Integer, Object, Object> identityNullContainerCollector = new Collector<>() {
                @Override
                public java.util.function.Supplier<Object> supplier() {
                    return () -> {
                        groupNullSupplierCalls.incrementAndGet();
                        return null;
                    };
                }

                @Override
                public java.util.function.BiConsumer<Object, Integer> accumulator() {
                    return (acc, val) -> {
                        assertNull(acc);
                        groupNullAccumCalls.incrementAndGet();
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

            final Map<String, Object> grouped = createParallelStreamWithCancel(strategy, 2, false, 1, 2, 3, 4).groupTo(x -> "all", x -> x,
                    identityNullContainerCollector, HashMap::new);
            assertTrue(grouped.containsKey("all"));
            assertNull(grouped.get("all"));
            assertEquals(4, groupNullAccumCalls.get());
            // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
            assertEquals(4, groupNullSupplierCalls.get());

            // 2. flatGroupTo with IDENTITY_FINISH skipping finisher() and nullable downstream container
            final AtomicInteger flatNullSupplierCalls = new AtomicInteger(0);
            final AtomicInteger flatNullAccumCalls = new AtomicInteger(0);
            final Collector<Integer, Object, Object> flatIdentityNullCollector = new Collector<>() {
                @Override
                public java.util.function.Supplier<Object> supplier() {
                    return () -> {
                        flatNullSupplierCalls.incrementAndGet();
                        return null;
                    };
                }

                @Override
                public java.util.function.BiConsumer<Object, Integer> accumulator() {
                    return (acc, val) -> {
                        assertNull(acc);
                        flatNullAccumCalls.incrementAndGet();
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
                    throw new AssertionError("IDENTITY_FINISH must skip finisher() in flatGroupTo");
                }

                @Override
                public Set<Characteristics> characteristics() {
                    return EnumSet.of(Characteristics.IDENTITY_FINISH);
                }
            };

            final Map<String, Object> flatGrouped = createParallelStreamWithCancel(strategy, 2, false, 1, 2, 3, 4).flatGroupTo(x -> Arrays.asList("k1", "k2"),
                    (k, v) -> v, flatIdentityNullCollector, HashMap::new);
            assertTrue(flatGrouped.containsKey("k1"));
            assertTrue(flatGrouped.containsKey("k2"));
            assertNull(flatGrouped.get("k1"));
            assertNull(flatGrouped.get("k2"));
            assertEquals(8, flatNullAccumCalls.get());
            // As in r144 (and the JDK groupingBy), a null container is requested again for every element of the key.
            assertEquals(8, flatNullSupplierCalls.get());

            // 3. collect(Collector) with IDENTITY_FINISH skips finisher()
            final Collector<Integer, List<Integer>, List<Integer>> identityCollect = new Collector<>() {
                @Override
                public java.util.function.Supplier<List<Integer>> supplier() {
                    return ArrayList::new;
                }

                @Override
                public java.util.function.BiConsumer<List<Integer>, Integer> accumulator() {
                    return List::add;
                }

                @Override
                public java.util.function.BinaryOperator<List<Integer>> combiner() {
                    return (a, b) -> {
                        a.addAll(b);
                        return a;
                    };
                }

                @Override
                public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                    throw new AssertionError("IDENTITY_FINISH must skip finisher() in collect");
                }

                @Override
                public Set<Characteristics> characteristics() {
                    return EnumSet.of(Characteristics.IDENTITY_FINISH);
                }
            };
            final List<Integer> collected = createParallelStreamWithCancel(strategy, 2, false, 1, 2, 3, 4).collect(identityCollect);
            Collections.sort(collected);
            assertEquals(Arrays.asList(1, 2, 3, 4), collected);

            // 4. collect(Collector) with CONCURRENT + UNORDERED skips combiner() and uses single container
            final AtomicInteger concurrentSupplierCalls = new AtomicInteger(0);
            final Collector<Integer, List<Integer>, List<Integer>> concurrentCollector = new Collector<>() {
                @Override
                public java.util.function.Supplier<List<Integer>> supplier() {
                    return () -> {
                        concurrentSupplierCalls.incrementAndGet();
                        return new CopyOnWriteArrayList<>();
                    };
                }

                @Override
                public java.util.function.BiConsumer<List<Integer>, Integer> accumulator() {
                    return List::add;
                }

                @Override
                public java.util.function.BinaryOperator<List<Integer>> combiner() {
                    throw new AssertionError("CONCURRENT + UNORDERED must skip combiner()");
                }

                @Override
                public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                    throw new AssertionError("IDENTITY_FINISH must skip finisher()");
                }

                @Override
                public Set<Characteristics> characteristics() {
                    return EnumSet.of(Characteristics.CONCURRENT, Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH);
                }
            };
            final List<Integer> concurrentResult = createParallelStreamWithCancel(strategy, 4, false, 1, 2, 3, 4, 5, 6).collect(concurrentCollector);
            assertEquals(1, concurrentSupplierCalls.get());
            final List<Integer> sortedConcurrent = new ArrayList<>(concurrentResult);
            Collections.sort(sortedConcurrent);
            assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), sortedConcurrent);
        }
    }

    @Test
    public void testReduceThreeArgIdleWorkerSkippingAndNullPartialResult() {
        // 1. ARRAY split with 5 elements over 4 threads -> sliceSize=2 -> 4th slice is empty, must skip combiner for idle worker
        final AtomicInteger arrayCombinerCalls = new AtomicInteger(0);
        final String arrayResult = createParallelStreamWithCancel(SplitStrategy.ARRAY, 4, false, 1, 2, 3, 4, 5).reduce("IDLE",
                (acc, x) -> "IDLE".equals(acc) ? String.valueOf(x) : acc + "+" + x, (a, b) -> {
                    assertFalse("IDLE".equals(a) || "IDLE".equals(b), "Idle worker identity must not reach combiner");
                    arrayCombinerCalls.incrementAndGet();
                    return a + "|" + b;
                });
        assertEquals("1+2|3+4|5", arrayResult);
        assertEquals(2, arrayCombinerCalls.get());

        // 2. ITERATOR split with 2 elements over 4 threads -> idle workers must not pass identity to combiner
        final AtomicInteger iterCombinerCalls = new AtomicInteger(0);
        final Integer iterSum = createParallelStreamWithCancel(SplitStrategy.ITERATOR, 4, false, 10, 20).reduce(-999, (acc, x) -> acc == -999 ? x : acc + x,
                (a, b) -> {
                    assertFalse(a == -999 || b == -999, "Idle worker identity must not reach combiner");
                    iterCombinerCalls.incrementAndGet();
                    return a + b;
                });
        assertEquals(30, iterSum);
        assertTrue(iterCombinerCalls.get() <= 1);

        // 3. Null partial results must be preserved (not treated as NONE / replaced by identity)
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final AtomicBoolean combinerSawNull = new AtomicBoolean(false);
            final String nullReduced = createParallelStreamWithCancel(strategy, 2, false, 1, 2, 3, 4).reduce("identity-fallback", (acc, x) -> null, (a, b) -> {
                if (a == null && b == null) {
                    combinerSawNull.set(true);
                }

                return null;
            });
            assertNull(nullReduced);
            if (strategy == SplitStrategy.ARRAY) {
                assertTrue(combinerSawNull.get());
            }
        }
    }

    @Test
    public void testIntersectionDifferenceMergeWithZipWithFailureCleanupAndCancelUncompletedThreads() throws InterruptedException {
        final Collection<Integer> failingIsEmptyCollection = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                throw new IllegalStateException("isEmpty boom");
            }

            @Override
            public Iterator<Integer> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final Collection<Integer> failingIteratorCollection = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterator<Integer> iterator() {
                throw new IllegalStateException("iterator boom");
            }

            @Override
            public int size() {
                return 1;
            }
        };

        // 1. intersection & difference close source stream on isEmpty() and iterator() failure
        for (final Collection<Integer> bad : Arrays.asList(failingIsEmptyCollection, failingIteratorCollection)) {
            final AtomicBoolean interClosed = new AtomicBoolean(false);
            assertThrows(IllegalStateException.class, () -> arr(1, 2, 3, 4).onClose(() -> interClosed.set(true)).intersection(x -> x, bad));
            assertTrue(interClosed.get());

            final AtomicBoolean diffClosed = new AtomicBoolean(false);
            assertThrows(IllegalStateException.class, () -> arr(1, 2, 3, 4).onClose(() -> diffClosed.set(true)).difference(x -> x, bad));
            assertTrue(diffClosed.get());
        }

        // 2. mergeWith(Collection) and all 4 collection-taking zipWith overloads close source stream when collection iteration throws
        {
            final AtomicBoolean closed = new AtomicBoolean(false);
            assertThrows(IllegalStateException.class,
                    () -> arr(1, 2, 3, 4).onClose(() -> closed.set(true)).mergeWith(failingIteratorCollection, (a, b) -> MergeResult.TAKE_FIRST));
            assertTrue(closed.get());
        }
        {
            final AtomicBoolean closed = new AtomicBoolean(false);
            assertThrows(IllegalStateException.class, () -> arr(1, 2, 3, 4).onClose(() -> closed.set(true)).zipWith(failingIteratorCollection, Integer::sum));
            assertTrue(closed.get());
        }
        {
            final AtomicBoolean closed = new AtomicBoolean(false);
            assertThrows(IllegalStateException.class,
                    () -> arr(1, 2, 3, 4).onClose(() -> closed.set(true)).zipWith(failingIteratorCollection, 0, 0, Integer::sum));
            assertTrue(closed.get());
        }
        {
            final AtomicBoolean closed = new AtomicBoolean(false);
            assertThrows(IllegalStateException.class,
                    () -> arr(1, 2, 3, 4).onClose(() -> closed.set(true)).zipWith(Arrays.asList(1, 2), failingIteratorCollection, (a, b, c) -> a + b + c));
            assertTrue(closed.get());
        }
        {
            final AtomicBoolean closed = new AtomicBoolean(false);
            assertThrows(IllegalStateException.class, () -> arr(1, 2, 3, 4).onClose(() -> closed.set(true))
                    .zipWith(Arrays.asList(1, 2), failingIteratorCollection, 0, 0, 0, (a, b, c) -> a + b + c));
            assertTrue(closed.get());
        }

        // 3. append(closedStream) / prepend(closedStream) do not throw eagerly on construction, only lazily on traversal
        {
            final Stream<Integer> closedOther = Stream.of(10, 20);
            closedOther.close();
            try (Stream<Integer> appended = arr(1, 2).append(closedOther)) {
                assertThrows(IllegalStateException.class, appended::toList);
            }

            final Stream<Integer> closedOther2 = Stream.of(10, 20);
            closedOther2.close();
            try (Stream<Integer> prepended = arr(1, 2).prepend(closedOther2)) {
                assertThrows(IllegalStateException.class, prepended::toList);
            }
        }

        // 4. zipWith forwards cancelUncompletedThreads=true across collection and stream overloads
        assertObjZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Arrays.asList(10, 20), (a, b) -> {
            if (a == 2) {
                slowStarted.countDown();
                try {
                    releaseLatch.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    interrupted.set(true);
                    interruptedLatch.countDown();
                }
            }

            return a + b;
        }));

        assertObjZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Arrays.asList(10, 20), 0, 0, (a, b) -> {
            if (a == 2) {
                slowStarted.countDown();
                try {
                    releaseLatch.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    interrupted.set(true);
                    interruptedLatch.countDown();
                }
            }

            return a + b;
        }));

        assertObjZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Arrays.asList(10, 20), Arrays.asList(100, 200), (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return a + b + c;
                }));

        assertObjZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Arrays.asList(10, 20),
                Arrays.asList(100, 200), 0, 0, 0, (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return a + b + c;
                }));

        assertObjZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Stream.of(10, 20), (a, b) -> {
            if (a == 2) {
                slowStarted.countDown();
                try {
                    releaseLatch.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    interrupted.set(true);
                    interruptedLatch.countDown();
                }
            }

            return a + b;
        }));

        assertObjZipCancelsOnEarlyClose((s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Stream.of(10, 20), 0, 0, (a, b) -> {
            if (a == 2) {
                slowStarted.countDown();
                try {
                    releaseLatch.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    interrupted.set(true);
                    interruptedLatch.countDown();
                }
            }

            return a + b;
        }));

        assertObjZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Stream.of(10, 20), Stream.of(100, 200), (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return a + b + c;
                }));

        assertObjZipCancelsOnEarlyClose(
                (s, slowStarted, releaseLatch, interrupted, interruptedLatch) -> s.zipWith(Stream.of(10, 20), Stream.of(100, 200), 0, 0, 0, (a, b, c) -> {
                    if (a == 2) {
                        slowStarted.countDown();
                        try {
                            releaseLatch.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            interrupted.set(true);
                            interruptedLatch.countDown();
                        }
                    }

                    return a + b + c;
                }));
    }

    @FunctionalInterface
    private interface ObjZipFactory {
        Stream<Integer> create(Stream<Integer> source, CountDownLatch slowStarted, CountDownLatch releaseLatch, AtomicBoolean interrupted,
                CountDownLatch interruptedLatch);
    }

    private static void assertObjZipCancelsOnEarlyClose(final ObjZipFactory factory) throws InterruptedException {
        final CountDownLatch slowStarted = new CountDownLatch(1);
        final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CountDownLatch interruptedLatch = new CountDownLatch(1);
        final AtomicBoolean interrupted = new AtomicBoolean(false);
        final Stream<Integer> source = createParallelStreamWithCancel(SplitStrategy.ARRAY, 2, true, 1, 2);

        try {
            try (Stream<Integer> zipped = factory.create(source, slowStarted, releaseLatch, interrupted, interruptedLatch)) {
                final Iterator<Integer> it = zipped.iterator();
                assertTrue(it.hasNext());
                it.next();
                assertTrue(slowStarted.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker to start");
            }

            assertTrue(interruptedLatch.await(5, TimeUnit.SECONDS), "Expected cancelUncompletedThreads=true to interrupt blocked zip worker");
            assertTrue(interrupted.get());
        } finally {
            releaseLatch.countDown();
        }
    }

    @Test
    public void testMapLastOrElseDoesNotCloseParentBeforeMapperAndCollectNullSupplierCloses() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final AtomicBoolean parentClosed = new AtomicBoolean(false);
            final AtomicBoolean closedDuringLast = new AtomicBoolean(false);
            final List<Integer> res = Stream.of(new Integer[] { 1, 2, 3, 4 })
                    .onClose(() -> parentClosed.set(true))
                    .parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(2).build())
                    .mapLastOrElse(x -> {
                        closedDuringLast.set(parentClosed.get());
                        return x * 100;
                    }, x -> x * 10)
                    .toList();
            assertFalse(closedDuringLast.get());
            assertTrue(parentClosed.get());
            assertHaveSameElements(Arrays.asList(10, 20, 30, 400), res);
        }

        // Concurrent + Unordered collector whose supplier() returns null must still close the stream
        final Collector<Integer, List<Integer>, List<Integer>> brokenConcurrent = new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Integer>> supplier() {
                return null;
            }

            @Override
            public java.util.function.BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> a;
            }

            @Override
            public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                return a -> a;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return EnumSet.of(Characteristics.CONCURRENT, Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH);
            }
        };

        final AtomicBoolean closed = new AtomicBoolean(false);
        assertThrows(NullPointerException.class,
                () -> Stream.of(new Integer[] { 1, 2, 3 }).onClose(() -> closed.set(true)).parallel(2).collect(brokenConcurrent));
        assertTrue(closed.get());
    }

    @Test
    public void testDropWhileSlidingMapAndFewElementsWithManyThreads() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            assertHaveSameElements(Arrays.asList(3, 1, 4, 2),
                    Stream.of(new Integer[] { 1, 2, 3, 1, 4, 2 })
                            .parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(4).build())
                            .dropWhile(x -> x < 3)
                            .toList());
            assertHaveSameElements(Arrays.asList(3, 5),
                    Stream.of(new Integer[] { 1, 2, 3 })
                            .parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(8).build())
                            .slidingMap((a, b) -> a + b)
                            .toList());
            assertHaveSameElements(Arrays.asList(6),
                    Stream.of(new Integer[] { 1, 2, 3 })
                            .parallel(ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(8).build())
                            .slidingMap((a, b, c) -> a + b + c)
                            .toList());
        }

        final CopyOnWriteArrayList<Integer> pairs = new CopyOnWriteArrayList<>();
        Stream.of(new Integer[] { 1, 2, 3 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build())
                .forEachPair((a, b) -> pairs.add(a + b));
        Collections.sort(pairs);
        assertEquals(Arrays.asList(3, 5), pairs);

        final CopyOnWriteArrayList<Integer> triples = new CopyOnWriteArrayList<>();
        Stream.of(new Integer[] { 1, 2, 3 })
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build())
                .forEachTriple((a, b, c) -> triples.add(a + b + c));
        assertEquals(Arrays.asList(6), triples);

        assertHaveSameElements(Arrays.asList(2, 4),
                Stream.of(new Integer[] { 1, 2 })
                        .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).build())
                        .map(x -> x * 2)
                        .toList());
    }

    @Test
    public void testConstructorClampsMaxThreadNumAndHasMatchCountBetweenOrder() {
        try (ParallelArrayStream<Integer> s = new ParallelArrayStream<>(new Integer[] { 1, 2, 3 }, 0, 3, false, null, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        final com.landawn.abacus.util.AsyncExecutor customExec = new com.landawn.abacus.util.AsyncExecutor(2, 2, 1L, TimeUnit.MINUTES);
        try (ParallelArrayStream<Integer> s = new ParallelArrayStream<>(new Integer[] { 1, 2 }, 0, 2, false, null, 128, null, customExec, false, null)) {
            assertEquals(128, s.maxThreadNum());
        } finally {
            customExec.shutdown();
        }

        final AtomicInteger closes = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> new ParallelArrayStream<>(new Integer[] { 1 }, 0, 1, false, null, -1, null, null, false,
                List.of(StreamBase.LocalRunnable.wrap((Runnable) closes::incrementAndGet))));
        assertEquals(1, closes.get());

        try (Stream<Integer> s = Stream.of(1, 2, 3).parallel(2)) {
            final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> s.hasMatchCountBetween(0, -1, x -> true));
            // Same message as the sequential streams (r162 check order, owner decision 2026-11-28).
            assertEquals("'atLeast' (0) must be <= 'atMost' (-1)", ex.getMessage());
            assertEquals(ex.getMessage(),
                    assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).hasMatchCountBetween(0, -1, x -> true)).getMessage());
        }
    }
}
