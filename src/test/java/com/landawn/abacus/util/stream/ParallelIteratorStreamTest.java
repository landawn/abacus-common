package com.landawn.abacus.util.stream;

import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.Predicate;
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

@ExtendWith(MockitoExtension.class)
public class ParallelIteratorStreamTest extends TestBase {

    private List<Integer> TEST_DATA;
    private List<Integer> testData;
    private Stream<Integer> stream;
    private Stream<Integer> stream2;

    @BeforeEach
    public void setUp() {
        TEST_DATA = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        testData = TEST_DATA;
        stream = createStream(TEST_DATA);
        stream2 = createStream(TEST_DATA);
    }

    @AfterEach
    public void tearDown() {
        if (stream != null) {
            stream.close();
        }
    }

    private <T> Stream<T> createStream(Collection<T> data) {
        return Stream.of(data.iterator()).parallel();
    }

    private <T> Stream<T> createIteratorParallelStream(Collection<T> data) {
        return Stream.of(data.iterator()).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build());
    }

    @Test
    public void testReduceWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch slowWorkerStarted = new CountDownLatch(1);
        final AtomicBoolean slowWorkerFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedWorker = new AtomicBoolean();
        final Stream<Integer> testStream = createIteratorParallelStream(Arrays.asList(1, 2))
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
        final AtomicBoolean partialResultsCombined = new AtomicBoolean();
        final AtomicBoolean closeObservedCombinedResults = new AtomicBoolean();
        final Stream<Integer> testStream = createIteratorParallelStream(Arrays.asList(1, 2))
                .onClose(() -> closeObservedCombinedResults.set(partialResultsCombined.get()));

        // Workers that receive no element are left out of the combination, so make sure two workers each take one
        // element: the first one waits inside the accumulator until the second has taken the other element.
        final CountDownLatch bothElementsTaken = new CountDownLatch(2);
        final int result = testStream.reduce(0, (acc, x) -> {
            bothElementsTaken.countDown();
            try {
                assertTrue(bothElementsTaken.await(10, TimeUnit.SECONDS), "a second worker must take the other element");
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return acc + x;
        }, (left, right) -> {
            partialResultsCombined.set(true);
            return left + right;
        });

        assertEquals(3, result);
        assertTrue(partialResultsCombined.get());
        assertTrue(closeObservedCombinedResults.get());
    }

    @Test
    public void testForEachWithOnCompletePreservesPrimaryFailureWhenCloseFails() {
        final IllegalStateException actionFailure = new IllegalStateException("action failure");
        final IllegalArgumentException closeFailure = new IllegalArgumentException("close failure");
        final AtomicBoolean completionCalled = new AtomicBoolean();
        final Stream<Integer> testStream = createIteratorParallelStream(Arrays.asList(1, 2)).onClose(() -> {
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
    public void testComplexChainedOperations() {
        List<String> result = stream.filter(n -> n % 2 == 0)
                .map(n -> n * 10)
                .flatMap(n -> Stream.of(n, n + 1, n + 2))
                .map(String::valueOf)
                .filter(s -> s.contains("2"))
                .toList();

        assertTrue(result.size() > 0);
        assertTrue(result.stream().allMatch(s -> s.contains("2")));
    }

    @Test
    public void testFilter() {
        Predicate<Integer> evenFilter = n -> n % 2 == 0;

        List<Integer> result = stream.filter(evenFilter).sorted().toList();

        assertEquals(Arrays.asList(2, 4, 6, 8, 10), result);
    }

    @Test
    public void testFilterWithLargeDataset() {
        List<Integer> largeData = new ArrayList<>();
        for (int i = 0; i < 10000; i++) {
            largeData.add(i);
        }

        try (Stream<Integer> largeStream = createStream(largeData)) {
            List<Integer> result = largeStream.filter(n -> n % 100 == 0).toList();

            assertEquals(100, result.size());
            assertTrue(result.contains(0));
            assertTrue(result.contains(100));
            assertTrue(result.contains(9900));
        }
    }

    @Test
    public void testWithNullElements() {
        List<String> dataWithNulls = Arrays.asList("a", null, "b", null, "c");
        try (Stream<String> nullStream = createStream(dataWithNulls)) {
            List<String> result = nullStream.filter(Objects::nonNull).map(String::toUpperCase).toList();

            assertHaveSameElements(Arrays.asList("A", "B", "C"), result);
        }
    }

    @Test
    public void testFilterPreservesEncounterOrder() {
        try (Stream<Integer> local = createIteratorParallelStream(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8))) {
            List<Integer> result = local.filter(n -> {
                if ((n & 1) == 0) {
                    N.sleep(2);
                }

                return n % 3 != 0;
            }).toList();

            assertHaveSameElements(Arrays.asList(1, 2, 4, 5, 7, 8), result);
        }
    }

    @Test
    public void testMemoryEfficientOperations() {
        Iterator<Integer> largeIterator = new Iterator<>() {
            private int current = 0;
            private final int max = 10000;

            @Override
            public boolean hasNext() {
                return current < max;
            }

            @Override
            public Integer next() {
                return current++;
            }
        };

        try (Stream<Integer> largeStream = Stream.of(N.toList(largeIterator).toArray(Integer[]::new)).parallel()) {

            long sum = largeStream.filter(n -> n % 2 == 0).mapToLong(Integer::longValue).sum();

            assertEquals(24995000L, sum);
        }
    }

    @Test
    public void testTakeWhile() {
        List<Integer> result = stream.takeWhile(n -> n < 5).sorted().toList();

        assertEquals(Arrays.asList(1, 2, 3, 4), result);
    }

    @Test
    public void testTakeWhileWithNoMatch() {
        List<Integer> result = stream.takeWhile(n -> n < 0).toList();

        assertTrue(result.isEmpty());
    }

    @Test
    public void testDropWhile() {
        List<Integer> result = stream.dropWhile(n -> n < 5).sorted().toList();

        assertEquals(Arrays.asList(5, 6, 7, 8, 9, 10), result);
    }

    //

    @Test
    public void testDropWhilePreservesPrefixSemantics() {
        try (Stream<Integer> local = createIteratorParallelStream(Arrays.asList(1, 2, 3, 4, 1, 2))) {
            List<Integer> result = local.dropWhile(n -> n < 3).toList();
            assertHaveSameElements(Arrays.asList(3, 4, 1, 2), result);
        }
    }

    @Test
    public void testDropWhileAll() {
        List<Integer> result = stream.dropWhile(n -> n > 0).toList();

        assertTrue(result.isEmpty());
    }

    @Test
    public void testMap() {
        Function<Integer, String> mapper = n -> "Number: " + n;

        List<String> result = stream.map(mapper).toList();

        assertEquals(10, result.size());
        assertTrue(result.contains("Number: 1"));
        assertTrue(result.contains("Number: 10"));
    }

    // map parallel path with a larger stream
    @Test
    public void testMap_FullParallelPath() {
        List<Integer> data = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        List<Integer> result = createIteratorParallelStream(data).map(n -> n * 2).sorted().toList();
        assertEquals(10, result.size());
        assertEquals(2, result.get(0));
        assertEquals(20, result.get(9));
    }

    @Test
    public void testMapPreservesEncounterOrder() {
        List<Integer> source = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8);

        try (Stream<Integer> local = createIteratorParallelStream(source)) {
            List<Integer> result = local.map(n -> {
                if ((n & 1) == 0) {
                    N.sleep(2);
                }

                return n;
            }).toList();

            assertHaveSameElements(source, result);
        }
    }

    @Test
    public void testMapWithNullHandling() {
        List<String> data = Arrays.asList("a", null, "b", "c");
        try (Stream<String> strStream = createStream(data)) {
            List<Integer> result = strStream.map(s -> s == null ? -1 : s.length()).toList();

            assertHaveSameElements(Arrays.asList(1, -1, 1, 1), result);
        }
    }

    @Test
    public void testSlidingMap() {
        BiFunction<Integer, Integer, String> mapper = (a, b) -> a + "+" + b;

        List<String> result = stream.slidingMap(1, false, mapper).sorted().toList();

        assertEquals(9, result.size());
        assertEquals("1+2", result.get(0));
        assertEquals("9+10", result.get(8));
    }

    @Test
    public void testSlidingMapWithIncrement() {
        BiFunction<Integer, Integer, String> mapper = (a, b) -> a + "+" + b;

        List<String> result = stream.slidingMap(2, false, mapper).sorted().toList();

        assertEquals(5, result.size());
        assertEquals("1+2", result.get(0));
        assertEquals("3+4", result.get(1));
    }

    @Test
    public void testSlidingMapTriFunction() {
        TriFunction<Integer, Integer, Integer, String> mapper = (a, b, c) -> a + "+" + b + "+" + c;

        List<String> result = stream.slidingMap(1, false, mapper).sorted().toList();

        assertEquals(8, result.size());
        assertEquals("1+2+3", result.get(0));
    }

    @Test
    public void testSlidingMap_BiFunction_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            bigData.add(i);
        }
        List<Integer> result = createIteratorParallelStream(bigData).slidingMap(1, false, (a, b) -> a + (b == null ? 0 : b)).sorted().toList();
        assertEquals(19, result.size());
        assertTrue(result.contains(3)); // 1+2
        assertTrue(result.contains(39)); // 19+20
    }

    @Test
    public void testSlidingMap_TriFunction_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            bigData.add(i);
        }
        List<Integer> result = createIteratorParallelStream(bigData).slidingMap(1, false, (a, b, c) -> a + (b == null ? 0 : b) + (c == null ? 0 : c))
                .sorted()
                .toList();
        assertEquals(18, result.size());
        assertTrue(result.contains(6)); // 1+2+3
    }

    @Test
    public void testSlidingMap_BiFunction_MultiThread_v2() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            bigData.add(i);
        }
        List<Integer> result = createIteratorParallelStream(bigData).slidingMap(1, false, (a, b) -> a + (b == null ? 0 : b)).sorted().toList();
        assertNotNull(result);
        assertFalse(result.isEmpty());
    }

    @Test
    public void testSlidingMap_BiFunction_SequentialFallback() {
        List<Integer> result = Stream.of(1, 2, 3, 4)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .slidingMap(2, true, Integer::sum)
                .toList();

        assertEquals(Arrays.asList(3, 7), result);
    }

    @Test
    public void testMapFirstOrElse() {
        Function<Integer, String> mapperForFirst = n -> "First: " + n;
        Function<Integer, String> mapperForElse = n -> "Other: " + n;

        List<String> result = stream.mapFirstOrElse(mapperForFirst, mapperForElse)
                .sortedBy(it -> Numbers.toInt(Strings.substringAfter(it, ":").trim()))
                .toList();

        assertEquals(10, result.size());
        assertEquals("First: 1", result.get(0));
        assertEquals("Other: 2", result.get(1));
        assertEquals("Other: 10", result.get(9));
    }

    @ParameterizedTest(name = "fail in hasNext={0}, fail on close={1}")
    @CsvSource({ "true, false", "false, false", "true, true", "false, true" })
    public void testMapFirstOrElseLazyReadFailureClosesSourceAtTerminal(final boolean failInHasNext, final boolean failOnClose) {
        final IllegalStateException failure = new IllegalStateException("source read failed");
        final IllegalArgumentException closeFailure = new IllegalArgumentException("source close failed");
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicInteger nextCalls = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final Iterator<Integer> iterator = new Iterator<>() {
            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                if (failInHasNext) {
                    throw failure;
                }
                return true;
            }

            @Override
            public Integer next() {
                nextCalls.incrementAndGet();
                throw failure;
            }
        };
        final Stream<Integer> source = Stream.of(iterator).onClose(() -> {
            closes.incrementAndGet();
            if (failOnClose) {
                throw closeFailure;
            }
        });
        // Force the eager parallel branch even on a single-processor test runner; no worker needs to start.
        final Stream<Integer> parallel = source.parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(2).build());
        assertEquals(ParallelIteratorStream.class, parallel.getClass());
        assertTrue(parallel.isParallel());

        final Stream<Integer> mapped = parallel.mapFirstOrElse(value -> value, value -> value);
        assertEquals(0, hasNextCalls.get(), "Intermediate mapFirstOrElse must stay lazy until terminal evaluation");
        assertEquals(0, closes.get());

        assertSame(failure, assertThrows(IllegalStateException.class, mapped::count));
        assertEquals(1, closes.get(), "Terminal failure must close the source");
        assertArrayEquals(failOnClose ? new Throwable[] { closeFailure } : new Throwable[0], failure.getSuppressed());
        assertThrows(IllegalStateException.class, source::count);
        assertThrows(IllegalStateException.class, parallel::count);
        assertThrows(IllegalStateException.class, mapped::count);
        assertEquals(1, hasNextCalls.get());
        assertEquals(failInHasNext ? 0 : 1, nextCalls.get());

        mapped.close();
        parallel.close();
        source.close();
        assertEquals(1, closes.get(), "Closing the failed stream again must not rerun the close handler");
    }

    @Test
    public void testMapLastOrElse() {
        Function<Integer, String> mapperForLast = n -> "Last: " + n;
        Function<Integer, String> mapperForElse = n -> "Other: " + n;

        List<String> result = stream.mapLastOrElse(mapperForLast, mapperForElse).sortedBy(it -> Numbers.toInt(Strings.substringAfter(it, ":").trim())).toList();

        assertEquals(10, result.size());
        assertEquals("Other: 1", result.get(0));
        assertEquals("Last: 10", result.get(9));
    }

    private static Iterator<Integer> singleProbeInput(final Integer... values) {
        return new Iterator<>() {
            private final Iterator<Integer> source = Arrays.asList(values).iterator();
            private boolean ready;

            @Override
            public boolean hasNext() {
                assertFalse(ready, "The previous probe already offered an element");
                ready = source.hasNext();
                return ready;
            }

            @Override
            public Integer next() {
                assertTrue(ready);
                ready = false;
                return source.next();
            }
        };
    }

    @Test
    public void parallelMapLastSharesTheSuccessfulLookaheadBetweenWorkers() {
        final Iterator<Integer> input = singleProbeInput(2, null, 7);
        assertEquals(List.of("item 2", "item null", "last 7"),
                Stream.of(input).parallel(3, Runnable::run).mapLastOrElse(v -> "last " + v, v -> "item " + v).toList());
    }

    @Test
    public void parallelExtremaReuseTheInitialProbe() {
        for (final int workers : new int[] { 1, 3 }) {
            assertEquals(2, Stream.of(singleProbeInput(4, 2, 7)).parallel(workers, Runnable::run).min(Integer::compare).get());
            assertEquals(7, Stream.of(singleProbeInput(4, 2, 7)).parallel(workers, Runnable::run).max(Integer::compare).get());
        }
    }

    @Test
    public void parallelSlidingWindowsSeekWideCallbackFreeGapsOnce() {
        final int increment = Integer.MAX_VALUE;
        for (final int width : new int[] { 2, 3 }) {
            for (final boolean terminal : new boolean[] { false, true }) {
                final AtomicInteger seeks = new AtomicInteger();
                final ObjIteratorEx<Long> input = new ObjIteratorEx<>() {
                    private long position;
                    private int reads;

                    @Override
                    public boolean hasNext() {
                        return remainingForCount() != 0;
                    }

                    @Override
                    public Long next() {
                        assertTrue(++reads <= width * 2, "An element inside the gap was read");
                        return position++;
                    }

                    @Override
                    long remainingForCount() {
                        return (long) increment + width - position;
                    }

                    @Override
                    protected boolean canSeekWithoutTraversal() {
                        return true;
                    }

                    @Override
                    public void advance(final long n) {
                        assertEquals(increment - width, n);
                        seeks.incrementAndGet();
                        position += n;
                    }
                };
                final Stream<Long> parallel = Stream.of(input).parallel(3, Runnable::run);
                final List<List<Long>> rows = new ArrayList<>();
                if (width == 2) {
                    if (terminal) {
                        parallel.forEachPair(increment, (a, b) -> rows.add(List.of(a, b)));
                    } else {
                        rows.addAll(parallel.slidingMap(increment, false, (a, b) -> List.of(a, b)).toList());
                    }
                    assertEquals(List.of(List.of(0L, 1L), List.of((long) increment, increment + 1L)), rows);
                } else {
                    if (terminal) {
                        parallel.forEachTriple(increment, (a, b, c) -> rows.add(List.of(a, b, c)));
                    } else {
                        rows.addAll(parallel.slidingMap(increment, false, (a, b, c) -> List.of(a, b, c)).toList());
                    }
                    assertEquals(List.of(List.of(0L, 1L, 2L), List.of((long) increment, increment + 1L, increment + 2L)), rows);
                }
                assertEquals(1, seeks.get());
            }
        }
    }

    @Test
    public void testMapToChar() {
        ToCharFunction<Integer> mapper = n -> (char) ('A' + n - 1);

        char[] result = stream.limit(5).mapToChar(mapper).sorted().toArray();

        assertArrayEquals(new char[] { 'A', 'B', 'C', 'D', 'E' }, result);
    }

    @Test
    public void testMapToByte() {
        ToByteFunction<Integer> mapper = n -> n.byteValue();

        byte[] result = stream.limit(5).mapToByte(mapper).sorted().toArray();

        assertArrayEquals(new byte[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testMapToShort() {
        ToShortFunction<Integer> mapper = n -> n.shortValue();

        short[] result = stream.limit(5).mapToShort(mapper).sorted().toArray();

        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testMapToInt() {
        ToIntFunction<Integer> mapper = n -> n * 10;

        int[] result = stream.mapToInt(mapper).sorted().toArray();

        assertArrayEquals(new int[] { 10, 20, 30, 40, 50, 60, 70, 80, 90, 100 }, result);
    }

    @Test
    public void testMapToLong() {
        ToLongFunction<Integer> mapper = n -> n * 1000L;

        long[] result = stream.mapToLong(mapper).sorted().toArray();

        assertArrayEquals(new long[] { 1000, 2000, 3000, 4000, 5000, 6000, 7000, 8000, 9000, 10000 }, result);
    }

    @Test
    public void testLargeDataProcessing() {
        List<Integer> largeData = new ArrayList<>();
        for (int i = 1; i <= 1000; i++) {
            largeData.add(i);
        }

        try (Stream<Integer> largeStream = createStream(largeData)) {
            long sum = largeStream.mapToLong(Integer::longValue).sum();

            assertEquals(500500L, sum);
        }
    }

    @Test
    public void testMapToFloat() {
        ToFloatFunction<Integer> mapper = n -> n / 2.0f;

        float[] result = stream.limit(3).mapToFloat(mapper).sorted().toArray();

        assertArrayEquals(new float[] { 0.5f, 1.0f, 1.5f }, result, 0.001f);
    }

    @Test
    public void testMapToDouble() {
        ToDoubleFunction<Integer> mapper = n -> n / 2.0;

        double[] result = stream.limit(3).mapToDouble(mapper).sorted().toArray();

        assertArrayEquals(new double[] { 0.5, 1.0, 1.5 }, result, 0.001);
    }

    @Test
    public void testFlatMap() {
        Function<Integer, Stream<String>> mapper = n -> Stream.of("A" + n, "B" + n);

        List<String> result = stream.limit(3).flatMap(mapper).toList();

        assertEquals(6, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B3"));
    }

    // flatMapToInt/Long/Double parallel paths require stream not limited to tiny size
    @Test
    public void testFlatMapToInt_FullParallelPath() {
        List<Integer> data = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        int[] result = createIteratorParallelStream(data).flatMapToInt(n -> IntStream.of(n, n * 10)).sorted().toArray();
        assertEquals(20, result.length);
        assertEquals(1, result[0]);
        assertEquals(100, result[19]);
    }

    // flatmap(Function<T, Collection>) parallel path
    @Test
    public void testFlatmap_FullParallelPath() {
        List<Integer> data = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        List<Integer> result = createIteratorParallelStream(data).flatmap(n -> Arrays.asList(n, n * 10)).sorted().toList();
        assertEquals(20, result.size());
        assertEquals(1, result.get(0));
    }

    @Test
    public void testFlatMap_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        List<Integer> result = createIteratorParallelStream(bigData).flatMap(n -> Stream.of(n, n * 10)).toList();
        assertEquals(100, result.size());
    }

    @Test
    public void testFlatMap_Parallel() {
        List<Integer> data = N.asList(1, 2, 3);
        List<Integer> result = createIteratorParallelStream(data).flatMap(n -> Stream.of(n, n * 10)).sorted().toList();
        assertEquals(6, result.size());
        assertTrue(result.contains(10));
        assertTrue(result.contains(30));
    }

    @Test
    public void testFlatMapWithEmptyStreams() {
        Function<Integer, Stream<Integer>> mapper = n -> n % 2 == 0 ? Stream.of(n, n * 10) : Stream.empty();

        List<Integer> result = stream.flatMap(mapper).sorted().toList();

        assertEquals(Arrays.asList(2, 4, 6, 8, 10, 20, 40, 60, 80, 100), result);
    }

    @Test
    public void testFlatmap() {
        Function<Integer, Collection<String>> mapper = n -> Arrays.asList("X" + n, "Y" + n);

        List<String> result = stream.limit(2).flatmap(mapper).toList();

        assertHaveSameElements(Arrays.asList("X1", "Y1", "X2", "Y2"), result);
    }

    @Test
    public void testFlattMap() {
        Function<Integer, String[]> mapper = n -> new String[] { "P" + n, "Q" + n };

        List<String> result = stream.limit(2).flatMapArray(mapper).toList();

        assertHaveSameElements(Arrays.asList("P1", "Q1", "P2", "Q2"), result);
    }

    @Test
    public void testFlatMapToChar() {
        Function<Integer, CharStream> mapper = n -> CharStream.of((char) ('A' + n - 1));

        char[] result = stream.limit(3).flatMapToChar(mapper).sorted().toArray();

        assertArrayEquals(new char[] { 'A', 'B', 'C' }, result);
    }

    @Test
    public void testFlatMapToChar_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 65; i <= 90; i++) {
            bigData.add(i);
        }
        long count = createIteratorParallelStream(bigData).flatMapToChar(n -> CharStream.of((char) n.intValue())).count();
        assertEquals(26, count);
    }

    @Test
    public void testFlatMapToChar_Parallel() {
        List<String> data = N.asList("ab", "cd", "ef");
        char[] result = createIteratorParallelStream(data).flatMapToChar(s -> CharStream.of(s.toCharArray())).sorted().toArray();
        assertEquals(6, result.length);
        assertEquals('a', result[0]);
    }

    @Test
    public void testFlatMapToByte() {
        Function<Integer, ByteStream> mapper = n -> ByteStream.of((byte) n.intValue(), (byte) (n + 10));

        byte[] result = stream.limit(2).flatMapToByte(mapper).sorted().toArray();

        assertArrayEquals(new byte[] { 1, 2, 11, 12 }, result);
    }

    @Test
    public void testFlatMapToByte_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        long count = createIteratorParallelStream(bigData).flatMapToByte(n -> ByteStream.of((byte) n.intValue())).count();
        assertEquals(50, count);
    }

    @Test
    public void testFlatMapToByte_Parallel() {
        List<Integer> data = N.asList(1, 2, 3);
        byte[] result = createIteratorParallelStream(data).flatMapToByte(n -> ByteStream.of(n.byteValue(), (byte) (n * 2))).sorted().toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testFlatMapToShort_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        long count = createIteratorParallelStream(bigData).flatMapToShort(n -> ShortStream.of((short) n.intValue())).count();
        assertEquals(50, count);
    }

    @Test
    public void testFlatMapToShort_Parallel() {
        List<Integer> data = N.asList(1, 2, 3);
        short[] result = createIteratorParallelStream(data).flatMapToShort(n -> ShortStream.of(n.shortValue(), (short) (n * 2))).sorted().toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testFlatMapToShort() {
        Function<Integer, ShortStream> mapper = n -> ShortStream.of(n.shortValue(), (short) (n * 10));

        short[] result = stream.limit(2).flatMapToShort(mapper).sorted().toArray();

        assertHaveSameElements(N.toList((short) 1, (short) 2, (short) 10, (short) 20), N.toList(result));
    }

    @Test
    public void testPrimitiveStreamOperations() {
        int[] intResult = stream.limit(3).flatMapToInt(n -> IntStream.range(n, n + 3)).sorted().toArray();

        assertEquals(9, intResult.length);
        assertEquals(1, intResult[0]);
        assertEquals(5, intResult[8]);

        double sum = stream2.flatMapToDouble(n -> DoubleStream.of(n * 0.1, n * 0.2)).sum();

        assertTrue(sum > 0);
    }

    @Test
    public void testFlatMapToInt() {
        Function<Integer, IntStream> mapper = n -> IntStream.of(n, n * 100);

        int[] result = stream.limit(2).flatMapToInt(mapper).sorted().toArray();

        assertArrayEquals(new int[] { 1, 2, 100, 200 }, result);
    }

    @Test
    public void testFlatMapToLong() {
        Function<Integer, LongStream> mapper = n -> LongStream.of(n, n * 1000L);

        long[] result = stream.limit(2).flatMapToLong(mapper).sorted().toArray();

        assertArrayEquals(new long[] { 1, 2, 1000, 2000 }, result);
    }

    @Test
    public void testFlatMapToLong_FullParallelPath() {
        List<Integer> data = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        long[] result = createIteratorParallelStream(data).flatMapToLong(n -> LongStream.of(n.longValue(), n * 100L)).sorted().toArray();
        assertEquals(20, result.length);
        assertEquals(1L, result[0]);
        assertEquals(1000L, result[19]);
    }

    @Test
    public void testFlatMapToFloat() {
        Function<Integer, FloatStream> mapper = n -> FloatStream.of(n * 0.1f, n * 0.2f);

        float[] result = stream.limit(2).flatMapToFloat(mapper).sorted().toArray();

        assertArrayEquals(new float[] { 0.1f, 0.2f, 0.2f, 0.4f }, result, 0.001f);
    }

    @Test
    public void testFlatMapToFloat_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        long count = createIteratorParallelStream(bigData).flatMapToFloat(n -> FloatStream.of((float) n.intValue())).count();
        assertEquals(50, count);
    }

    @Test
    public void testFlatMapToDouble() {
        Function<Integer, DoubleStream> mapper = n -> DoubleStream.of(n * 0.1, n * 0.2);

        double[] result = stream.limit(2).flatMapToDouble(mapper).sorted().toArray();

        assertArrayEquals(new double[] { 0.1, 0.2, 0.2, 0.4 }, result, 0.001);
    }

    @Test
    public void testFlatMapToDouble_FullParallelPath() {
        List<Integer> data = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        double[] result = createIteratorParallelStream(data).flatMapToDouble(n -> DoubleStream.of(n.doubleValue(), n * 0.5)).sorted().toArray();
        assertEquals(20, result.length);
        assertEquals(0.5, result[0], 0.001);
    }

    @Test
    public void testOnEach() {
        List<Integer> sideEffectList = new CopyOnWriteArrayList<>();

        List<Integer> result = stream.peek(sideEffectList::add).toList();

        assertHaveSameElements(TEST_DATA, result);
        assertHaveSameElements(TEST_DATA, sideEffectList);
    }

    @Test
    @DisplayName("forEach with flatMapper should apply action to each element")
    public void test_forEach() {
        {
            List<Integer> results = new ArrayList<>();

            createStream(TEST_DATA).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEach(it -> N.toList(it * 2, it * 2), Fn.sc(results, (a, b) -> results.add(a)));

            assertHaveSameElements(N.cycle(TEST_DATA, 2), results);
        }
        {
            List<Integer> results = new ArrayList<>();

            createStream(TEST_DATA).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEach(it -> N.toList(it * 2, it * 2), Fn.sc(results, (a, b) -> results.add(a)));

            assertHaveSameElements(N.cycle(TEST_DATA, 2), results);

        }

        {
            List<Integer> results = new ArrayList<>();

            createStream(TEST_DATA).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEach(it -> N.toList(it * 2, it * 2), it -> N.toList(it * 3, it * 3), Fn.sc(results, (a, b, c) -> results.add(a)));

            assertHaveSameElements(N.cycle(TEST_DATA, 4), results);
        }

        {
            List<Integer> results = new ArrayList<>();

            createStream(TEST_DATA).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEach(it -> N.toList(it * 2, it * 2), it -> N.toList(it * 3, it * 3), Fn.sc(results, (a, b, c) -> results.add(a)));

            assertHaveSameElements(N.cycle(TEST_DATA, 4), results);
        }
    }

    @Test
    public void testInterruptibility() throws InterruptedException {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicBoolean stop = new AtomicBoolean();
        final AtomicBoolean interrupted = new AtomicBoolean();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread caller = new Thread(() -> {
            // An unbounded source cannot finish before the interrupt, even on a slow test host.
            try (Stream<Integer> input = Stream.iterate(() -> !stop.get(), () -> 1).parallel(2)) {
                input.forEach(n -> started.countDown());
            } catch (final Throwable e) {
                failure.set(e);
                interrupted.set(Thread.currentThread().isInterrupted());
            }
        });

        caller.start();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            caller.interrupt();
            caller.join(5000);
            assertFalse(caller.isAlive(), "parallel traversal did not stop on interrupt");
        } finally {
            stop.set(true);
            caller.join(5000);
        }

        assertTrue(failure.get() instanceof UncheckedInterruptedException, String.valueOf(failure.get()));
        assertTrue(interrupted.get(), "the terminal operation should restore the caller's interrupt status");
    }

    @Test
    public void testForEach() throws Exception {
        List<Integer> collected = new CopyOnWriteArrayList<>();
        AtomicBoolean completed = new AtomicBoolean(false);

        stream.forEach(collected::add, () -> completed.set(true));

        assertTrue(completed.get());
        assertEquals(TEST_DATA.size(), collected.size());
        assertTrue(collected.containsAll(TEST_DATA));
    }

    @Test
    public void testForEachWithFlatMapper() throws Exception {
        List<String> result = new CopyOnWriteArrayList<>();

        stream.limit(3).forEach(n -> Arrays.asList("A" + n, "B" + n), (n, s) -> result.add(s));

        assertEquals(6, result.size());
        assertTrue(result.contains("A1"));
        assertTrue(result.contains("B3"));
    }

    @Test
    public void testConcurrentModification() {
        ConcurrentHashMap<Integer, Integer> map = new ConcurrentHashMap<>();

        stream.forEach(n -> {
            map.put(n, n * n);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertEquals(10, map.size());
        assertEquals(Integer.valueOf(100), map.get(10));
    }

    // forEach lambda$forEach$0 - covers the Throwables.Consumer path
    @Test
    public void testForEach_ThrowablesConsumer() throws Exception {
        CopyOnWriteArrayList<Integer> collected = new CopyOnWriteArrayList<>();
        createIteratorParallelStream(TEST_DATA).forEach((com.landawn.abacus.util.Throwables.Consumer<Integer, Exception>) collected::add);
        assertHaveSameElements(TEST_DATA, collected);
    }

    @Test
    @DisplayName("forEachPair")
    public void test_forEachPair() {
        {
            List<String> results = new ArrayList<>();

            createStream(TEST_DATA).limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEachPair(Fn.sc(results, (a, b) -> results.add(a + "->" + b)));

            assertHaveSameElements(N.toList("1->2", "2->3", "3->4", "4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            createStream(TEST_DATA).limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEachPair(Fn.sc(results, (a, b) -> results.add(a + "->" + b)));

            assertHaveSameElements(N.toList("1->2", "2->3", "3->4", "4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            createStream(TEST_DATA).limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEachPair(2, Fn.sc(results, (a, b) -> results.add(a + "->" + b)));

            assertHaveSameElements(N.toList("1->2", "3->4", "5->null"), results);
        }
    }

    @Test
    public void testForEachPair() throws Exception {
        List<String> result = new CopyOnWriteArrayList<>();

        stream.forEachPair(1, (a, b) -> {
            if (b != null) {
                result.add(a + "+" + b);
            }
        });

        assertEquals(9, result.size());
        assertTrue(result.contains("1+2"));
        assertTrue(result.contains("9+10"));
    }

    @Test
    @DisplayName("forEachTriple")
    public void test_forEachTriple() {
        {
            List<String> results = new ArrayList<>();

            createStream(TEST_DATA).limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).build())
                    .forEachTriple(Fn.sc(results, (a, b, c) -> results.add(a + "->" + b + "->" + c)));

            assertHaveSameElements(N.toList("1->2->3", "2->3->4", "3->4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            createStream(TEST_DATA).limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEachTriple(Fn.sc(results, (a, b, c) -> results.add(a + "->" + b + "->" + c)));

            assertHaveSameElements(N.toList("1->2->3", "2->3->4", "3->4->5"), results);
        }
        {
            List<String> results = new ArrayList<>();

            createStream(TEST_DATA).limit(5)
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).build())
                    .forEachTriple(2, Fn.sc(results, (a, b, c) -> results.add(a + "->" + b + "->" + c)));

            assertHaveSameElements(N.toList("1->2->3", "3->4->5"), results);
        }
    }

    @Test
    public void testForEachTriple() throws Exception {
        List<String> result = new CopyOnWriteArrayList<>();

        stream.limit(5).forEach(n -> Arrays.asList("X" + n, "Y" + n), s -> Arrays.asList(s + "1", s + "2"), (n, s, t) -> result.add(n + "-" + s + "-" + t));

        assertTrue(result.size() > 0);
    }

    @Test
    public void testForEachTripleConsumer() throws Exception {
        List<String> result = new CopyOnWriteArrayList<>();

        stream.forEachTriple(1, (a, b, c) -> {
            if (b != null && c != null) {
                result.add(a + "+" + b + "+" + c);
            }
        });

        assertEquals(8, result.size());
        assertTrue(result.contains("1+2+3"));
    }

    @Test
    public void testToMap_WithMergeAndSupplier_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        java.util.TreeMap<Integer, Integer> result = createIteratorParallelStream(bigData).toMap(n -> n % 5, n -> n, Integer::sum, java.util.TreeMap::new);
        assertNotNull(result);
        assertEquals(5, result.size()); // 0..4 mod 5
    }

    @Test
    public void testToMap_WithBinaryOperatorAndMapFactory_Parallel() {
        List<Integer> data = N.asList(1, 2, 3, 4, 5);
        java.util.TreeMap<Integer, Integer> result = createIteratorParallelStream(data).toMap(n -> n, n -> n * 2, (a, b) -> a + b, java.util.TreeMap::new);
        assertNotNull(result);
        assertEquals(5, result.size());
        assertEquals(Integer.valueOf(2), result.get(1));
        assertEquals(Integer.valueOf(10), result.get(5));
    }

    @Test
    public void testToMap() throws Exception {
        Map<String, Integer> result = stream.toMap(n -> "Key" + n, n -> n * 10);

        assertEquals(10, result.size());
        assertEquals(Integer.valueOf(10), result.get("Key1"));
        assertEquals(Integer.valueOf(100), result.get("Key10"));
    }

    @Test
    public void testToMapWithMergeFunction() throws Exception {
        List<Integer> duplicates = Arrays.asList(1, 2, 2, 3, 3, 3);

        try (Stream<Integer> dupStream = createStream(duplicates)) {
            Map<Integer, Integer> result = dupStream.toMap(n -> n, n -> 1, Integer::sum);

            assertEquals(3, result.size());
            assertEquals(Integer.valueOf(1), result.get(1));
            assertEquals(Integer.valueOf(2), result.get(2));
            assertEquals(Integer.valueOf(3), result.get(3));
        }
    }

    @Test
    public void testGroupTo_WithDownstreamAndMapFactory_Parallel() {
        List<Integer> data = N.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        java.util.Map<Integer, Long> result = createIteratorParallelStream(data).groupTo(n -> n % 3, n -> n,
                com.landawn.abacus.util.stream.Collectors.counting(), java.util.LinkedHashMap::new);
        assertNotNull(result);
        assertEquals(3, result.size());
    }

    @Test
    public void testParallelGroupingOperations() throws Exception {
        Map<String, List<String>> grouped = stream.groupTo(n -> n % 2 == 0 ? "even" : "odd", n -> "Value:" + n);

        assertEquals(2, grouped.size());
        assertEquals(5, grouped.get("even").size());
        assertEquals(5, grouped.get("odd").size());
    }

    @Test
    public void testGroupTo() throws Exception {
        Map<Integer, List<Integer>> result = stream.groupTo(n -> n % 3);

        assertEquals(3, result.size());
        assertHaveSameElements(Arrays.asList(3, 6, 9), result.get(0));
        assertHaveSameElements(Arrays.asList(1, 4, 7, 10), result.get(1));
        assertHaveSameElements(Arrays.asList(2, 5, 8), result.get(2));
    }

    @Test
    public void testGroupToWithDownstream() throws Exception {
        Map<Boolean, Long> result = stream.groupTo(n -> n % 2 == 0, Collectors.counting());

        assertEquals(2, result.size());
        assertEquals(Long.valueOf(5), result.get(true));
        assertEquals(Long.valueOf(5), result.get(false));
    }

    @Test
    public void testGroupTo_WithCollectorAndSupplier_MultiThread() throws Exception {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        java.util.TreeMap<Integer, Long> result = createIteratorParallelStream(bigData).groupTo(n -> n % 5, n -> n, Collectors.counting(),
                java.util.TreeMap::new);
        assertNotNull(result);
        assertEquals(5, result.size());
    }

    @Test
    public void testFlatGroupTo_WithDownstreamAndMapFactory_Parallel() {
        List<String> data = N.asList("apple", "apricot", "banana", "cherry");
        // flatKeyExtractor returns Collection<K>
        java.util.Map<Character, Long> result = createIteratorParallelStream(data).flatGroupTo(s -> N.asList(s.charAt(0)), (k, v) -> v,
                com.landawn.abacus.util.stream.Collectors.counting(), java.util.LinkedHashMap::new);
        assertNotNull(result);
        assertTrue(result.containsKey('a'));
    }

    @Test
    public void testParallelGroupingOperations2() throws Exception {
        Map<Integer, List<Integer>> flatGrouped = stream.limit(3).flatGroupTo(n -> Arrays.asList(n, n + 10), (k, v) -> v * 100);

        assertTrue(flatGrouped.containsKey(1));
        assertTrue(flatGrouped.containsKey(11));
        assertEquals(Arrays.asList(100), flatGrouped.get(1));
    }

    @Test
    public void testFlatGroupTo() throws Exception {
        Map<Integer, List<Integer>> result = stream.limit(3).flatGroupTo(n -> Arrays.asList(n, n + 10));

        assertEquals(6, result.size());
        assertTrue(result.containsKey(1));
        assertTrue(result.containsKey(11));
        assertEquals(Arrays.asList(1), result.get(1));
    }

    // flatGroupTo 4-arg variant: flatKeyExtractor, valueMapper, downstream, mapFactory
    @Test
    public void testFlatGroupTo_FourArg() throws Exception {
        Map<Integer, List<String>> result = createIteratorParallelStream(Arrays.asList(1, 2, 3, 4, 5)).flatGroupTo(n -> Arrays.asList(n % 2), (k, v) -> "v" + v,
                Collectors.toList(), java.util.HashMap::new);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.get(0).contains("v2"));
        assertTrue(result.get(1).contains("v1"));
    }

    @Test
    public void testFlatGroupTo_WithCollectorAndSupplier_MultiThread() throws Exception {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        java.util.TreeMap<Integer, Long> result = createIteratorParallelStream(bigData).flatGroupTo(n -> Arrays.asList(n % 5), (k, v) -> v,
                Collectors.counting(), java.util.TreeMap::new);
        assertNotNull(result);
        assertEquals(5, result.size());
    }

    @Test
    public void testToMultimap() throws Exception {
        ListMultimap<Integer, Integer> result = stream.toMultimap(n -> n % 3, n -> n);

        assertEquals(3, result.keySet().size());
        assertTrue(result.get(0).containsAll(Arrays.asList(3, 6, 9)));
        assertTrue(result.get(1).containsAll(Arrays.asList(1, 4, 7, 10)));
    }

    @Test
    public void testToMultimap_WithSupplier_MultiThread() throws Exception {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        // Use 2-arg toMultimap(keyMapper, valueMapper) that returns ListMultimap
        com.landawn.abacus.util.ListMultimap<Integer, Integer> result = createIteratorParallelStream(bigData).toMultimap(n -> n % 5, n -> n);
        assertNotNull(result);
        assertEquals(5, result.size());
    }

    @Test
    public void testReduce() {
        u.Optional<Integer> result = stream.reduce(Integer::sum);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(55), result.get());
    }

    @Test
    public void testReduceWithIdentity() {
        Integer result = stream.reduce(0, Integer::sum, Integer::sum);

        assertEquals(Integer.valueOf(55), result);
    }

    @Test
    public void testReduce_BinaryOperator_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            bigData.add(i);
        }
        u.Optional<Integer> result = createIteratorParallelStream(bigData).reduce(Integer::sum);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(5050), result.get());
    }

    @Test
    public void testReduce_WithCombiner_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            bigData.add(i);
        }
        Integer result = createIteratorParallelStream(bigData).reduce(0, (acc, t) -> acc + t, Integer::sum);
        assertEquals(Integer.valueOf(5050), result);
    }

    @Test
    public void testReduce_BinaryOperator_Parallel() {
        u.Optional<Integer> result = createIteratorParallelStream(N.asList(1, 2, 3, 4, 5)).reduce((a, b) -> a + b);
        assertTrue(result.isPresent());
        assertEquals(15, (int) result.get());
    }

    @Test
    public void testReduce_WithIdentity_Parallel() {
        Integer result = createIteratorParallelStream(N.asList(1, 2, 3, 4, 5)).reduce(0, (Integer a, Integer b) -> a + b, (a, b) -> a + b);
        assertEquals(15, (int) result);
    }

    @Test
    public void testReduce_BinaryOperator_Empty() {
        u.Optional<Integer> result = createIteratorParallelStream(new ArrayList<Integer>()).reduce((a, b) -> a + b);
        assertFalse(result.isPresent());
    }

    @Test
    public void testParallelCollectOperations() {
        Set<Integer> concurrentSet = stream.collect(Collectors.toConcurrentMap(n -> n, n -> n * 2, (a, b) -> a, ConcurrentHashMap::new)).keySet();

        assertEquals(10, concurrentSet.size());
    }

    @Test
    public void testParallelCollectOperations2() {

        String joined = stream.map(String::valueOf).collect(Collectors.joining(","));

        String[] parts = joined.split(",");
        assertEquals(10, parts.length);
    }

    @Test
    public void testCollectWithSupplier() {
        StringBuilder result = stream.collect(StringBuilder::new, (sb, n) -> sb.append(n).append(","), StringBuilder::append);

        String str = result.toString();
        assertTrue(str.contains("1,"));
        assertTrue(str.contains("10,"));
    }

    @Test
    public void testCollectWithCollector() {
        Set<Integer> result = stream.collect(Collectors.toSet());

        assertEquals(10, result.size());
        assertEquals(TEST_DATA.stream().collect(Collectors.toSet()), result);
    }

    @Test
    public void testCollect_WithCollector_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            bigData.add(i);
        }
        java.util.Set<Integer> result = createIteratorParallelStream(bigData).collect(Collectors.toSet());
        assertEquals(100, result.size());
    }

    @Test
    public void testCollect_WithCollector_Parallel() {
        List<Integer> data = N.asList(1, 2, 3, 4, 5);
        List<Integer> result = createIteratorParallelStream(data).collect(com.landawn.abacus.util.stream.Collectors.toList());
        assertNotNull(result);
        assertEquals(5, result.size());
    }

    @Test
    public void testConcurrentOrderedCollectorUsesIndependentContainers() {
        final AtomicInteger supplierCount = new AtomicInteger();
        final Collector<Integer, ?, List<Integer>> concurrentOrderedCollector = Collector.of(() -> {
            supplierCount.incrementAndGet();
            return Collections.synchronizedList(new ArrayList<Integer>());
        }, List::add, (left, right) -> {
            left.addAll(right);
            return left;
        }, Collector.Characteristics.CONCURRENT);

        final List<Integer> data = Stream.rangeClosed(1, 100).toList();

        try (Stream<Integer> local = createIteratorParallelStream(data)) {
            final List<Integer> result = local.collect(concurrentOrderedCollector);

            assertTrue(supplierCount.get() > 1);
            assertHaveSameElements(data, result);
        }
    }

    @Test
    public void testMin() {
        u.Optional<Integer> result = stream.min(Integer::compare);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(1), result.get());
    }

    @Test
    public void testMin_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            bigData.add(i);
        }
        u.Optional<Integer> result = createIteratorParallelStream(bigData).min(Integer::compare);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(1), result.get());
    }

    @Test
    public void testMax() {
        u.Optional<Integer> result = stream.max(Integer::compare);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(10), result.get());
    }

    @Test
    public void testMax_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            bigData.add(i);
        }
        u.Optional<Integer> result = createIteratorParallelStream(bigData).max(Integer::compare);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(100), result.get());
    }

    @Test
    public void testMax_Parallel() {
        u.Optional<Integer> result = createIteratorParallelStream(N.asList(3, 1, 4, 1, 5, 9, 2, 6)).max((a, b) -> a.compareTo(b));
        assertTrue(result.isPresent());
        assertEquals(9, (int) result.get());
    }

    @Test
    public void testMax_Empty() {
        u.Optional<Integer> result = createIteratorParallelStream(new ArrayList<Integer>()).max((a, b) -> a.compareTo(b));
        assertFalse(result.isPresent());
    }

    @Test
    public void testAnyMatch() throws Exception {
        boolean result = stream.anyMatch(n -> n > 5);

        assertTrue(result);
    }

    @Test
    public void testAnyMatchNoMatch() throws Exception {
        boolean result = stream.anyMatch(n -> n > 100);

        assertFalse(result);
    }

    @Test
    public void testAllMatch() throws Exception {
        boolean result = stream.allMatch(n -> n > 0);

        assertTrue(result);
    }

    @Test
    public void testAllMatchNotAll() throws Exception {
        boolean result = stream.allMatch(n -> n < 5);

        assertFalse(result);
    }

    @Test
    public void testNoneMatch() throws Exception {
        boolean result = stream.noneMatch(n -> n < 0);

        assertTrue(result);
    }

    @Test
    public void testNoneMatchWithMatch() throws Exception {
        boolean result = stream.noneMatch(n -> n == 5);

        assertFalse(result);
    }

    @Test
    public void testNMatch() throws Exception {
        boolean result = stream.hasMatchCountBetween(3, 5, n -> n % 2 == 0);

        assertTrue(result);
    }

    @Test
    public void testSingleElementStream() {
        try (Stream<Integer> singleStream = createStream(Collections.singletonList(42))) {

            assertEquals(Integer.valueOf(42), singleStream.min(Integer::compare).get());
        }
        try (Stream<Integer> singleStream = createStream(Collections.singletonList(42))) {

            assertEquals(Integer.valueOf(42), singleStream.max(Integer::compare).get());
        }
        try (Stream<Integer> singleStream = createStream(Collections.singletonList(42))) {

            assertEquals(Integer.valueOf(42), singleStream.findFirst(n -> true).get());
        }
    }

    @Test
    public void testFindFirst() throws Exception {
        u.Optional<Integer> result = stream.findFirst(n -> n > 5);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(6), result.get());
    }

    @Test
    public void testFindAny() throws Exception {
        u.Optional<Integer> result = stream.findAny(n -> n > 5);

        assertTrue(result.isPresent());
        assertTrue(result.get() > 5);
    }

    @Test
    public void testFindLast() throws Exception {
        u.Optional<Integer> result = stream.findLast(n -> n < 5);

        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(4), result.get());
    }

    @Test
    public void testIntersection() {
        List<Integer> result = stream.intersection(n -> n % 3, Arrays.asList(0, 1)).toList();

        assertEquals(2, result.size());
    }

    @Test
    public void testDifference() {
        List<Integer> result = stream.difference(n -> n % 3, Arrays.asList(0)).toList();

        assertEquals(9, result.size());
        N.println(result);
        assertTrue(N.toList(3, 6, 9).containsAll(N.difference(TEST_DATA, result)));
    }

    @Test
    public void testAppend() {
        Stream<Integer> toAppend = Stream.of(11, 12, 13);

        List<Integer> result = stream.append(toAppend).toList();

        assertEquals(13, result.size());
        assertEquals(Integer.valueOf(11), result.get(10));
        assertEquals(Integer.valueOf(13), result.get(12));
    }

    @Test
    public void testPrepend() {
        Stream<Integer> toPrepend = Stream.of(-2, -1, 0);

        List<Integer> result = stream.prepend(toPrepend).toList();

        assertEquals(13, result.size());
        assertEquals(Integer.valueOf(-2), result.get(0));
        assertEquals(Integer.valueOf(0), result.get(2));
        assertEquals(Integer.valueOf(1), result.get(3));
    }

    @Test
    public void testMergeWith() {
        List<Integer> other = Arrays.asList(5, 15, 25);

        List<Integer> result = stream.mergeWith(other, (a, b) -> a.compareTo(b) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toList();

        assertEquals(13, result.size());
    }

    @Test
    public void testMergeWith_Stream_Parallel() {
        List<Integer> result = createIteratorParallelStream(N.asList(1, 3, 5))
                .mergeWith(Stream.of(2, 4, 6), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                .sorted()
                .toList();
        assertEquals(6, result.size());
    }

    @Test
    public void testZipWith() {
        List<String> letters = Arrays.asList("A", "B", "C");

        List<String> result = stream.zipWith(letters, (n, s) -> n + s).sorted().toList();

        assertEquals(3, result.size());
        assertEquals("1A", result.get(0));
        assertEquals("2B", result.get(1));
        assertEquals("3C", result.get(2));
    }

    @Test
    public void testZipWithDefaultValues() {
        List<String> letters = Arrays.asList("X", "Y");

        List<String> result = stream.limit(4).zipWith(letters, -1, "Z", (n, s) -> n + s).sorted().toList();

        assertEquals(4, result.size());
        assertEquals("1X", result.get(0));
        assertEquals("2Y", result.get(1));
        assertEquals("3Z", result.get(2));
        assertEquals("4Z", result.get(3));
    }

    @Test
    public void testZipWithThreeCollections() {
        List<String> letters = Arrays.asList("A", "B");
        List<Integer> numbers = Arrays.asList(100, 200);

        List<String> result = stream.zipWith(letters, numbers, (a, b, c) -> a + b + c).sorted().toList();

        assertEquals(2, result.size());
        assertEquals("1A100", result.get(0));
        assertEquals("2B200", result.get(1));
    }

    @Test
    @DisplayName("zipWith() collection should zip elements")
    public void testZipWithCollection() {
        {
            Collection<String> other = Arrays.asList("a", "b", "c", "d", "e");
            BiFunction<Integer, String, String> zipFunction = (i, s) -> i + s;

            List<String> result = createStream(TEST_DATA).limit(5).zipWith(other, zipFunction).toList();

            assertTrue(N.isEqualCollection(Arrays.asList("1a", "2b", "3c", "4d", "5e"), result));
        }
        {
            Collection<String> other = Arrays.asList("a", "b", "c", "d", "e");
            Collection<String> other2 = Arrays.asList("a", "b", "c", "d", "e");
            TriFunction<Integer, String, String, String> zipFunction = (i, s, c) -> i + s + c;

            List<String> result = createStream(TEST_DATA).limit(5).zipWith(other, other2, zipFunction).toList();

            assertTrue(N.isEqualCollection(Arrays.asList("1aa", "2bb", "3cc", "4dd", "5ee"), result));
        }
    }

    @Test
    @DisplayName("zipWith() stream should zip with other streams")
    public void testZipWithStream() {
        {
            Collection<String> other = Arrays.asList("a", "b", "c", "d", "e");
            BiFunction<Integer, String, String> zipFunction = (i, s) -> i + s;

            List<String> result = stream.limit(5).zipWith(Stream.of(other), zipFunction).toList();

            assertTrue(N.isEqualCollection(Arrays.asList("1a", "2b", "3c", "4d", "5e"), result));
        }
        {
            Collection<String> other = Arrays.asList("a", "b", "c", "d", "e");
            Collection<String> other2 = Arrays.asList("a", "b", "c", "d", "e");
            TriFunction<Integer, String, String, String> zipFunction = (i, s, c) -> i + s + c;

            List<String> result = createStream(TEST_DATA).limit(5).zipWith(Stream.of(other), Stream.of(other2), zipFunction).toList();

            assertTrue(N.isEqualCollection(Arrays.asList("1aa", "2bb", "3cc", "4dd", "5ee"), result));
        }
    }

    // zipWith(Collection, Collection, O, O, O, TriFunction) - 3 streams with defaults
    @Test
    public void testZipWithThreeCollections_WithDefaults() {
        List<Integer> a = Arrays.asList(1, 2);
        List<Integer> b = Arrays.asList(10, 20, 30);
        List<Integer> c = Arrays.asList(100, 200, 300, 400);
        List<Integer> result = createIteratorParallelStream(a).zipWith(b, c, 0, 0, 0, (x, y, z) -> x + y + z).sorted().toList();
        assertEquals(4, result.size());
        assertEquals(111, result.get(0));
        assertEquals(222, result.get(1));
    }

    @Test
    @DisplayName("zipWith() collection with defaults should use defaults for missing values")
    public void testZipWithCollectionDefaults() {
        {
            Collection<String> other = Arrays.asList("a", "b");
            Integer defaultInt = 0;
            String defaultString = "x";
            BiFunction<Integer, String, String> zipFunction = (i, s) -> i + s;

            List<String> result = stream.limit(5).zipWith(other, defaultInt, defaultString, zipFunction).toList();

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

            List<String> result = createStream(TEST_DATA).limit(5).zipWith(other, other2, defaultInt, defaultString, "z", zipFunction).toList();

            assertEquals(5, result.size());
            assertTrue(result.contains("1aa"));
            assertTrue(result.contains("2bz"));
            assertTrue(result.contains("3xz"));
        }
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

            List<String> result = createStream(TEST_DATA).limit(5)
                    .zipWith(Stream.of(other), Stream.of(other2), defaultInt, defaultString, "z", zipFunction)
                    .toList();

            assertEquals(5, result.size());
            assertTrue(result.contains("1aa"));
            assertTrue(result.contains("2bz"));
            assertTrue(result.contains("3xz"));
        }
    }

    @Test
    public void testIsParallel() {
        assertTrue(stream.isParallel());
    }

    @Test
    public void testSequential() {
        Stream<Integer> seqStream = stream.sequential();

        assertFalse(seqStream.isParallel());

        List<Integer> result = seqStream.toList();
        assertEquals(TEST_DATA, result);
    }

    @Test
    public void testSequential_MultiThread() {
        List<Integer> bigData = new java.util.ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            bigData.add(i);
        }
        Stream<Integer> parallelS = createIteratorParallelStream(bigData);
        assertTrue(parallelS.isParallel());
        Stream<Integer> seqStream = parallelS.sequential();
        assertFalse(seqStream.isParallel());
        int sum = seqStream.mapToInt(Integer::intValue).sum();
        assertEquals(1275, sum);
    }

    @Test
    public void testConstructorWithStream() {
        Stream<Integer> sourceStream = Stream.of(1, 2, 3, 4, 5);
        Stream<Integer> parallelStream = sourceStream.parallel();

        List<Integer> result = parallelStream.toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testConstructorWithSortedStream() {
        Stream<Integer> sourceStream = Stream.of(5, 3, 1, 4, 2).sorted();
        Stream<Integer> parallelStream = sourceStream.parallel();

        List<Integer> result = parallelStream.toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testExceptionPropagation() {
        try {
            stream.map(n -> {
                if (n == 7) {
                    throw new IllegalArgumentException("Test error at 7");
                }
                return n;
            }).toList();

            fail("Expected exception to be thrown");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage().contains("Test error at 7") || e.getCause().getMessage().contains("Test error at 7"));
        }
    }

    @Test
    public void testOrderPreservation() {
        List<Integer> sortedData = Arrays.asList(1, 2, 3, 4, 5);
        try (Stream<Integer> sortedStream = Stream.of(sortedData.toArray(new Integer[0])).parallel().sorted()) {

            List<Integer> result = sortedStream.toList();
            assertEquals(sortedData, result);
        }
    }

    @Test
    public void testThreadLocalBehavior() {
        ThreadLocal<Integer> threadLocal = new ThreadLocal<>();
        Set<Integer> threadIds = N.newConcurrentHashSet();

        List<Integer> result = stream.map(n -> {
            if (threadLocal.get() == null) {
                threadLocal.set(Thread.currentThread().hashCode());
            }
            threadIds.add(threadLocal.get());
            return n;
        }).toList();

        assertEquals(10, result.size());
        assertTrue(threadIds.size() >= 1);
    }

    @Test
    public void testPerformanceCharacteristics() {
        long startTime = System.currentTimeMillis();

        List<Double> result = stream.map(n -> {
            double sum = 0;
            for (int i = 0; i < 1000; i++) {
                sum += Math.sqrt(n * i);
            }
            return sum;
        }).toList();

        long duration = System.currentTimeMillis() - startTime;

        assertEquals(10, result.size());
        assertTrue(duration < 5000, "Operation took too long: " + duration + "ms");
    }

    @Test
    public void testOnClose() {
        AtomicBoolean closed = new AtomicBoolean(false);

        Stream<Integer> streamWithCloseHandler = stream.onClose(() -> closed.set(true));

        streamWithCloseHandler.close();

        assertTrue(closed.get());
    }

    @Test
    public void testParallelExecution() {
        List<String> threadNames = new CopyOnWriteArrayList<>();

        List<Integer> result = stream.map(n -> {
            threadNames.add(Thread.currentThread().getName());
            return n * 2;
        }).toList();

        assertEquals(10, result.size());
    }

    @Test
    public void testOperationAfterClose() {
        stream.close();
        assertThrows(IllegalStateException.class, () -> stream.toList());
    }

    @Test
    public void testEmptyStream() {
        try (Stream<Integer> emptyStream = createStream(Collections.emptyList())) {
            List<Integer> result = emptyStream.toList();
            assertTrue(result.isEmpty());

            u.Optional<Integer> min = createStream(Collections.<Integer> emptyList()).min(Integer::compare);
            assertFalse(min.isPresent());
        }
    }

    @Test
    public void testErrorHandling() {
        AtomicInteger counter = new AtomicInteger(0);

        try {
            stream.map(n -> {
                if (n == 5) {
                    throw new RuntimeException("Test exception");
                }
                counter.incrementAndGet();
                return n;
            }).toList();

            fail("Expected exception");
        } catch (RuntimeException e) {
            assertTrue(e.getMessage().contains("Test exception"));
        }
    }

    @Test
    public void testErrorHandling_ErrorFromMapperPropagates() {
        // regression: an Error (e.g. AssertionError) thrown by a parallel mapper was swallowed by
        // catch(Exception) in the parallel-concat worker, silently truncating the stream instead of
        // propagating it. The worker now catches Throwable so the error reaches the caller.
        //
        // This asserted RuntimeException until StreamBase.toRuntimeException stopped passing
        // throwIfItIsError = false: the Error did reach the caller, but WRAPPED, so an ordinary
        // catch(Exception) still swallowed it - i.e. the assertion pinned the very defect the comment
        // above says this test exists to prevent. It now asserts the Error type itself, matching the
        // sequential path and parallel forEach.
        final List<Integer> data = N.asList(1, 2, 3, 4, 5, 6, 7, 8);

        assertThrows(AssertionError.class,
                () -> Stream.of(data.iterator()).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(4).build()).map(x -> {
                    throw new AssertionError("boom-" + x);
                }).count());
    }

    @Test
    public void testSlidingMapTriFunction_SequentialFallback() {
        List<Integer> result = Stream.of(1, 2, 3, 4, 5)
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .slidingMap(3, true, (a, b, c) -> a + b + c)
                .toList();

        assertEquals(Arrays.asList(6), result);
    }

    @Test
    public void testMapLastOrElse_SequentialFallback() {
        final List<String> result = Stream.of(Arrays.asList(1, 2, 3).iterator())
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(1).build())
                .mapLastOrElse(i -> "last:" + i, i -> "other:" + i)
                .toList();

        assertEquals(Arrays.asList("other:1", "other:2", "last:3"), result);
    }

    @Test
    public void testCancelUncompletedThreadsIsPreserved() {
        try (ParallelIteratorStream<Integer> source = new ParallelIteratorStream<>(Arrays.asList(1, 2, 3).iterator(), false, null, 4, SplitStrategy.ITERATOR,
                null, true, null)) {
            assertTrue(source.cancelUncompletedThreads());

            try (Stream<Integer> mapped = source.map(Fn.identity())) {
                assertTrue(mapped.cancelUncompletedThreads());
            }
        }
    }

    @Test
    public void testGroupToRejectsNullDownstreamBeforeMapFactory() {
        final java.util.concurrent.atomic.AtomicBoolean mapCreated = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> source = Stream.of(java.util.Arrays.asList(1, 2, 3).iterator()).parallel(2);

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
        final Stream<Integer> source = Stream.of(java.util.Arrays.asList(1, 2, 3).iterator()).parallel(2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> source.flatGroupTo(value -> java.util.Arrays.asList(0), (key, value) -> value, null, () -> {
                    mapCreated.set(true);
                    return new java.util.HashMap<Integer, Object>();
                }));
        org.junit.jupiter.api.Assertions.assertFalse(mapCreated.get());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, source::count);
    }

    @Test
    public void testGroupToNullKeyWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch siblingStarted = new CountDownLatch(1);
        final AtomicBoolean siblingFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedSibling = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(Arrays.asList(1, 2).iterator())
                .parallel(2)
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
        }, value -> value, Collectors.counting(), java.util.TreeMap::new));

        // (round 12, D1): a null key is permitted now (it was rejected with "element cannot be mapped to a null key");
        // the worker fails because the TreeMap from mapFactory cannot hold it, with its own exception.
        // The map's own exception, not the library's former null-key check; not asserted through stack frames: a hot
        // implicit NullPointerException may carry none in a long-running JVM (deep review 2026-11-30, round 13).
        assertNotEquals("element cannot be mapped to a null key", thrown.getMessage());
        assertTrue(siblingFinished.get());
        assertTrue(closeObservedFinishedSibling.get());
    }

    @Test
    public void testFlatGroupToNullKeyWaitsForSiblingWorkersBeforeClosing() {
        final CountDownLatch siblingStarted = new CountDownLatch(1);
        final AtomicBoolean siblingFinished = new AtomicBoolean();
        final AtomicBoolean closeObservedFinishedSibling = new AtomicBoolean();
        final Stream<Integer> testStream = Stream.of(Arrays.asList(1, 2).iterator())
                .parallel(2)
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
        }, (key, value) -> value, Collectors.counting(), java.util.TreeMap::new)); // (round 13, F6): was java.util.HashMap::new

        // (round 13, F6): a null key is permitted now, as in groupTo (it was rejected with "element cannot be mapped to a
        // null key"); the worker fails because the TreeMap from mapFactory cannot hold it, with its own exception.
        // The map's own exception, not the library's former null-key check; not asserted through stack frames: a hot
        // implicit NullPointerException may carry none in a long-running JVM (deep review 2026-11-30, round 13).
        assertNotEquals("element cannot be mapped to a null key", thrown.getMessage());
        assertTrue(siblingFinished.get());
        assertTrue(closeObservedFinishedSibling.get());
    }

    @Test
    public void testCollectWorkerContainersReceiveInterleavedElements() {
        final CountDownLatch secondTaken = new CountDownLatch(1);
        final CountDownLatch lastTaken = new CountDownLatch(1);

        final List<Integer> result = Stream.of(Arrays.asList(0, 1, 2, 3).iterator()).parallel(2).collect(ArrayList<Integer>::new, (container, e) -> {
            container.add(e);

            try {
                if (e == 0) {
                    assertTrue(secondTaken.await(5, TimeUnit.SECONDS));
                } else if (e == 1) {
                    secondTaken.countDown();
                    // Keep this worker blocked until its sibling has claimed the final element.
                    assertTrue(lastTaken.await(5, TimeUnit.SECONDS));
                } else if (e == 3) {
                    lastTaken.countDown();
                }
            } catch (final InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        }, List::addAll);

        // The worker that took 0 also took 2 and 3 while its sibling was still holding 1.
        assertTrue(result.equals(Arrays.asList(0, 2, 3, 1)) || result.equals(Arrays.asList(1, 0, 2, 3)), result.toString());
    }

    // ---- perf review 2026-09-26 G104 begin ----
    // G104-01: findFirst/findLast track the position as a primitive; findLast publishes one candidate per worker.
    private static List<Integer> g104Range(final int size) {
        final List<Integer> list = new ArrayList<>(size);

        for (int i = 0; i < size; i++) {
            list.add(i);
        }

        return list;
    }

    // G104-01
    @Test
    public void testFindLast_manyMatchesAcrossWorkers() {
        final List<Integer> data = g104Range(10_000);

        for (int round = 0; round < 20; round++) {
            final AtomicInteger calls = new AtomicInteger();
            assertEquals(Integer.valueOf(9_999), Stream.of(data.iterator()).parallel(4).findLast(x -> {
                calls.incrementAndGet();
                return true;
            }).get());
            // findLast never short-circuits: every element is tested exactly once.
            assertEquals(10_000, calls.get());

            assertEquals(Integer.valueOf(9_996), Stream.of(data.iterator()).parallel(4).findLast(x -> x % 7 == 0).get());
            assertEquals(Integer.valueOf(4_999), Stream.of(data.iterator()).parallel(3).findLast(x -> x < 5_000).get());
            assertEquals(Integer.valueOf(0), Stream.of(data.iterator()).parallel(4).findLast(x -> x == 0).get());
        }
    }

    // G104-01
    @Test
    public void testFindLast_noMatchEmptyNullAndFailure() {
        final List<Integer> data = g104Range(1_000);
        final AtomicInteger calls = new AtomicInteger();

        assertFalse(Stream.of(data.iterator()).parallel(4).findLast(x -> {
            calls.incrementAndGet();
            return false;
        }).isPresent());
        assertEquals(1_000, calls.get());
        assertFalse(Stream.of(new ArrayList<Integer>().iterator()).parallel(4).findLast(x -> true).isPresent());

        final List<Integer> withNull = new ArrayList<>(data);
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> Stream.of(withNull.iterator()).parallel(4).findLast(x -> true));

        final AtomicBoolean closed = new AtomicBoolean();
        final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> Stream.of(data.iterator()).parallel(4).onClose(() -> closed.set(true)).findLast(x -> {
                    if (x == 500) {
                        throw new IllegalStateException("findLast failure");
                    }

                    return true;
                }));
        assertEquals("findLast failure", thrown.getMessage());
        assertTrue(closed.get());
    }

    // G104-01
    @Test
    public void testFindFirst_positionsBeyondBoxCache() {
        final List<Integer> data = g104Range(10_000);

        for (int round = 0; round < 20; round++) {
            assertEquals(Integer.valueOf(1_234), Stream.of(data.iterator()).parallel(4).findFirst(x -> x >= 1_234).get());
            assertEquals(Integer.valueOf(999), Stream.of(data.iterator()).parallel(4).findFirst(x -> x % 1_000 == 999).get());
            assertEquals(Integer.valueOf(0), Stream.of(data.iterator()).parallel(3).findFirst(x -> true).get());
            assertFalse(Stream.of(data.iterator()).parallel(4).findFirst(x -> x < 0).isPresent());
        }

        assertFalse(Stream.of(new ArrayList<Integer>().iterator()).parallel(4).findFirst(x -> true).isPresent());

        final List<Integer> withNull = new ArrayList<>(Arrays.asList(1, 2, 3));
        withNull.add(0, null);
        assertThrows(NullPointerException.class, () -> Stream.of(withNull.iterator()).parallel(4).findFirst(x -> x == null));
    }
    // ---- perf review 2026-09-26 G104 end ----

    // ---- deep review 2026-11-02b G111 begin ----
    // G111-01: pin for the parallel flatMapArray worker that reads the mapped arrays in place (null, empty, single and
    // multi-element arrays, null elements, a shared array, mapper call count, close count, sequential fallback).
    @Test
    public void testFlatMapArray_parallelInPlaceArrays_r116() {
        final List<Integer> data = new ArrayList<>();

        for (int i = 0; i < 300; i++) {
            data.add(i);
        }

        final Integer[] shared = { 7, null, 8 };
        final java.util.function.Function<Integer, Integer[]> arrays = x -> {
            switch (x % 6) {
                case 0:
                    return null;
                case 1:
                    return new Integer[0];
                case 2:
                    return new Integer[] { x };
                case 3:
                    return new Integer[] { x, null, -x };
                case 4:
                    return shared;
                default:
                    return new Integer[] { x, x + 1000 };
            }
        };

        final java.util.Comparator<Integer> order = java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder());
        final List<Integer> expected = new ArrayList<>();

        for (final Integer x : data) {
            final Integer[] a = arrays.apply(x);

            if (a != null) {
                expected.addAll(Arrays.asList(a));
            }
        }

        expected.sort(order);

        for (final int threads : new int[] { 1, 2, 4, 7 }) {
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final List<Integer> actual = new ArrayList<>(Stream.of(data.iterator()).parallel(threads).onClose(closed::incrementAndGet).flatMapArray(x -> {
                calls.incrementAndGet();
                return arrays.apply(x);
            }).toList());

            actual.sort(order);
            assertEquals(expected, actual, "threads=" + threads);
            assertEquals(data.size(), calls.get(), "threads=" + threads);
            assertEquals(1, closed.get(), "threads=" + threads);
        }

        assertTrue(Stream.of(new ArrayList<Integer>().iterator()).parallel(4).flatMapArray(x -> new Integer[] { x }).toList().isEmpty());
        assertEquals(0, Stream.of(data.iterator()).parallel(4).flatMapArray(x -> (x & 1) == 0 ? null : new Integer[0]).count());
        assertEquals(600, Stream.of(data.iterator()).parallel(4).flatMapArray(x -> new Integer[] { x, x }).count());
    }

    // G111-01: pin - drained iterator, mapper failure and a null mapper on the parallel flatMapArray path.
    @Test
    public void testFlatMapArray_parallelIteratorAndFailure_r116() {
        try (Stream<Integer> s = Stream.of(Arrays.asList(1, 2, 3).iterator()).parallel(4).flatMapArray(x -> new Integer[] { x, null })) {
            final Iterator<Integer> it = s.iterator();
            int count = 0;
            int nulls = 0;

            while (it.hasNext()) {
                if (it.next() == null) {
                    nulls++;
                }

                count++;
            }

            assertEquals(6, count);
            assertEquals(3, nulls);
            assertFalse(it.hasNext());
            assertThrows(java.util.NoSuchElementException.class, it::next);
        }

        final List<Integer> data = new ArrayList<>();

        for (int i = 0; i < 100; i++) {
            data.add(i);
        }

        final AtomicBoolean closed = new AtomicBoolean();
        final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> Stream.of(data.iterator()).parallel(4).onClose(() -> closed.set(true)).flatMapArray(x -> {
                    if (x == 50) {
                        throw new IllegalStateException("flatMapArray failure");
                    }

                    return new Integer[] { x };
                }).toList());

        assertEquals("flatMapArray failure", thrown.getMessage());
        assertTrue(closed.get());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(data.iterator()).parallel(4).flatMapArray(null));
    }
    // ---- deep review 2026-11-02b G111 end ----

    @SafeVarargs
    private static <T> Stream<T> seq1(final T... a) {
        return new ParallelIteratorStream<>(Arrays.asList(a).iterator(), false, null, 1, null, null, false, null);
    }

    @SafeVarargs
    private static <T> Stream<T> par(final T... a) {
        return new ParallelIteratorStream<>(Arrays.asList(a).iterator(), false, null, 4, null, null, false, null);
    }

    private static <T extends Comparable<? super T>> List<T> sorted2(final List<T> list) {
        final List<T> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    @Test
    public void testDefaultsWhenZeroThreadsAndNullStrategy() {
        final Stream<Integer> s = new ParallelIteratorStream<>(Arrays.asList(1, 2, 3).iterator(), false, null, 0, null, null, false, null);
        assertEquals(Arrays.asList(2, 4, 6), sorted2(s.map(x -> x * 2).toList()));
    }

    @Test
    public void testSequentialFallbackIntermediateOps() {
        assertEquals(Arrays.asList(2, 4), seq1(1, 2, 3, 4).filter(x -> x % 2 == 0).toList());
        assertEquals(Arrays.asList(1, 2), seq1(1, 2, 3, 1).takeWhile(x -> x < 3).toList());
        assertEquals(Arrays.asList(10, 20), seq1(1, 2).map(x -> x * 10).toList());
        assertEquals(Arrays.asList(6, 9), seq1(1, 2, 3, 4).slidingMap(1, true, (a, b, c) -> a + b + c).toList());
        assertEquals(Arrays.asList("F1", "E2", "E3"), seq1(1, 2, 3).mapFirstOrElse(x -> "F" + x, x -> "E" + x).toList());
        assertEquals(Arrays.asList(1, 1, 2, 2), seq1(1, 2).flatMap(x -> Stream.of(x, x)).toList());

        final List<Integer> seen = new ArrayList<>();
        assertEquals(Arrays.asList(1, 2), seq1(1, 2).onEach(seen::add).toList());
        assertEquals(Arrays.asList(1, 2), seen);

        assertEquals(Arrays.asList(2, 3), seq1(1, 2, 3, 4).intersection(x -> x, Arrays.asList(2, 3)).toList());
        assertEquals(Arrays.asList(1, 4), seq1(1, 2, 3, 4).difference(x -> x, Arrays.asList(2, 3)).toList());
    }

    @Test
    public void testSequentialFallbackTerminalOps() throws Exception {
        final List<Integer> out = new ArrayList<>();
        final AtomicInteger done = new AtomicInteger();
        seq1(1, 2, 3).forEach(out::add, done::incrementAndGet);
        assertEquals(Arrays.asList(1, 2, 3), out);
        assertEquals(1, done.get());

        final List<String> pairs = new ArrayList<>();
        seq1(1, 2).forEach(x -> Arrays.asList("a" + x, "b" + x), (x, y) -> pairs.add(y));
        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), pairs);

        final List<String> triples = new ArrayList<>();
        seq1(1).forEach(x -> Arrays.asList(x, x + 1), y -> Arrays.asList(y * 10), (x, y, z) -> triples.add(x + ":" + y + ":" + z));
        assertEquals(Arrays.asList("1:1:10", "1:2:20"), triples);

        final List<String> fp = new ArrayList<>();
        seq1(1, 2, 3).forEachPair(1, (a, b) -> fp.add(a + "-" + b));
        assertEquals(Arrays.asList("1-2", "2-3"), fp);

        final List<String> ft = new ArrayList<>();
        seq1(1, 2, 3).forEachTriple(1, (a, b, c) -> ft.add(a + "-" + b + "-" + c));
        assertEquals(Arrays.asList("1-2-3"), ft);

        final Map<Integer, Integer> m = seq1(1, 2, 3).toMap(x -> x % 2, x -> x, Integer::sum, HashMap::new);
        assertEquals(4, m.get(1).intValue());
        assertEquals(2, m.get(0).intValue());

        final Map<Integer, Long> g = seq1(1, 2, 3).groupTo(x -> x % 2, x -> x, Collectors.counting(), HashMap::new);
        assertEquals(2L, g.get(1).longValue());

        final Map<Integer, Long> fg = seq1(1, 2).flatGroupTo(x -> Arrays.asList(x, 9), (k, x) -> x, Collectors.counting(), HashMap::new);
        assertEquals(2L, fg.get(9).longValue());

        final ListMultimap<Integer, Integer> mm = seq1(1, 2, 3).toMultimap(x -> x % 2, x -> x, Suppliers.ofListMultimap());
        assertEquals(Arrays.asList(1, 3), mm.get(1));

        assertEquals(6, seq1(1, 2, 3).reduce(0, (a, b) -> a + b, Integer::sum).intValue());
        assertEquals(Arrays.asList(1, 2), seq1(1, 2).collect(ArrayList::new, ArrayList::add, ArrayList::addAll));

        assertTrue(seq1(1, 2).anyMatch(x -> x == 2));
        assertTrue(seq1(1, 2).allMatch(x -> x > 0));
        assertTrue(seq1(1, 2).noneMatch(x -> x > 5));
        assertTrue(seq1(1, 2, 3).hasMatchCountBetween(1, 2, x -> x > 1));
    }

    @Test
    public void testHasMatchCountBetweenParallel() {
        assertThrows(IllegalArgumentException.class, () -> par(1, 2).hasMatchCountBetween(3, 1, x -> true));
        assertFalse(par(1, 2, 3, 4, 5, 6).hasMatchCountBetween(0, 1, x -> true));
        assertFalse(par(1, 2, 3).hasMatchCountBetween(5, 10, x -> true));
        assertTrue(par(1, 2, 3).hasMatchCountBetween(1, 3, x -> x > 1));
        assertThrows(IllegalStateException.class, () -> par(1, 2, 3).hasMatchCountBetween(1, 3, x -> {
            throw new IllegalStateException("boom");
        }));
    }

    @Test
    public void testSlidingMapPairParallelIncrementGreaterThanWindow() {
        final List<String> r = par(1, 2, 3, 4, 5, 6, 7).slidingMap(3, false, (a, b) -> a + "-" + b).toList();
        assertEquals(new HashSet<>(Arrays.asList("1-2", "4-5", "7-null")), new HashSet<>(r));
        assertEquals(3, r.size());

        final List<String> r2 = par(1, 2, 3, 4, 5, 6, 7).slidingMap(3, true, (a, b) -> a + "-" + b).toList();
        assertEquals(new HashSet<>(Arrays.asList("1-2", "4-5")), new HashSet<>(r2));
    }

    @Test
    public void testSlidingMapTripleParallelIncrementGreaterThanWindow() {
        final List<String> r = par(1, 2, 3, 4, 5, 6, 7, 8, 9).slidingMap(4, false, (a, b, c) -> a + "-" + b + "-" + c).toList();
        assertEquals(new HashSet<>(Arrays.asList("1-2-3", "5-6-7", "9-null-null")), new HashSet<>(r));
    }

    @Test
    public void testMapFirstOrElseParallelEmpty() {
        assertTrue(par().mapFirstOrElse(x -> x, x -> x).toList().isEmpty());
    }

    @Test
    public void testForEachParallelFailures() {
        final RuntimeException ex = assertThrows(RuntimeException.class, () -> par(1, 2, 3).forEach(x -> {
            throw new IllegalStateException("action");
        }, () -> {
        }));
        assertTrue(ex.getMessage().contains("action") || (ex.getCause() != null && ex.getCause().getMessage().contains("action")));

        final Stream<Integer> s = par(1, 2, 3).onClose(() -> {
            throw new IllegalArgumentException("close");
        });
        final List<Integer> seen = new CopyOnWriteArrayList<>();
        assertThrows(IllegalArgumentException.class, () -> s.forEach(seen::add, () -> {
        }));
        assertEquals(Arrays.asList(1, 2, 3), sorted2(seen));
    }

    @Test
    public void testForEachFlatMapperNullsParallel() throws Exception {
        final List<String> out = new CopyOnWriteArrayList<>();
        par(1, 2, 3).forEach(x -> x == 2 ? null : Arrays.asList("v" + x), (x, y) -> out.add(y));
        assertEquals(Arrays.asList("v1", "v3"), sorted2(out));

        final List<String> out2 = new CopyOnWriteArrayList<>();
        par(1, 2, 3).forEach(x -> x == 2 ? null : Arrays.asList(x), y -> y == 3 ? null : Arrays.asList(y * 10), (x, y, z) -> out2.add(x + ":" + z));
        assertEquals(Arrays.asList("1:10"), out2);
    }

    @Test
    public void testForEachPairParallel() throws Exception {
        final List<String> out = new CopyOnWriteArrayList<>();
        par(1, 2, 3, 4, 5, 6, 7).forEachPair(3, (a, b) -> out.add(a + "-" + b));
        assertEquals(new HashSet<>(Arrays.asList("1-2", "4-5", "7-null")), new HashSet<>(out));

        final List<String> out2 = new CopyOnWriteArrayList<>();
        par(1, 2, 3, 4, 5, 6).forEachPair(4, (a, b) -> out2.add(a + "-" + b));
        assertEquals(new HashSet<>(Arrays.asList("1-2", "5-6")), new HashSet<>(out2));

        final List<String> out3 = new CopyOnWriteArrayList<>();
        par(1, 2, 3).forEachPair(4, (a, b) -> out3.add(a + "-" + b));
        assertEquals(Arrays.asList("1-2"), out3);

        assertThrows(IllegalStateException.class, () -> par(1, 2, 3).forEachPair(1, (a, b) -> {
            throw new IllegalStateException("x");
        }));
    }

    @Test
    public void parallelWindowActionsPropagateTheOriginalCheckedException() {
        final IOException pairFailure = new IOException("pair");
        assertSame(pairFailure, assertThrows(IOException.class, () -> par(1, 2).forEachPair(1, (a, b) -> {
            throw pairFailure;
        })));

        final IOException tripleFailure = new IOException("triple");
        assertSame(tripleFailure, assertThrows(IOException.class, () -> par(1, 2, 3).forEachTriple(1, (a, b, c) -> {
            throw tripleFailure;
        })));
    }

    @Test
    public void testForEachTripleParallelSkip() throws Exception {
        final List<String> out = new CopyOnWriteArrayList<>();
        par(1, 2, 3, 4, 5, 6, 7, 8).forEachTriple(4, (a, b, c) -> out.add(a + "-" + b + "-" + c));
        assertEquals(new HashSet<>(Arrays.asList("1-2-3", "5-6-7")), new HashSet<>(out));
    }

    @Test
    public void testFlatGroupToEmptyKeysParallel() {
        final Map<Integer, Long> fg = par(1, 2, 3).flatGroupTo(x -> x == 2 ? Collections.<Integer> emptyList() : Arrays.asList(x), (k, x) -> x,
                Collectors.counting(), HashMap::new);
        assertEquals(2, fg.size());
        assertFalse(fg.containsKey(2));
    }

    @Test
    public void testToMultimapParallelFailure() {
        assertThrows(IllegalStateException.class, () -> par(1, 2, 3).toMultimap(x -> {
            throw new IllegalStateException("k");
        }, x -> x, Suppliers.ofListMultimap()));
    }

    @Test
    public void testParallelEmptyReductions() {
        assertEquals(0, ParallelIteratorStreamTest.<Integer> par().reduce(0, (a, b) -> a + b, Integer::sum).intValue());
        assertTrue(ParallelIteratorStreamTest.<Integer> par().collect(Collectors.toList()).isEmpty());
    }

    @Test
    public void testMinMaxSortedShortcut() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        final Stream<Integer> s = new ParallelIteratorStream<>(Arrays.asList(1, 2, 3).iterator(), true, cmp, 4, null, null, false, null);
        assertEquals(1, s.min(cmp).get().intValue());
    }

    @Test
    public void testFlatMapParallelWithNullMapped() {
        final List<Integer> r = par(1, 2, 3).flatMap(x -> x == 2 ? null : Stream.of(x, x)).toList();
        assertEquals(Arrays.asList(1, 1, 3, 3), sorted2(r));
        assertEquals(N.asList(), par(1).flatMap(x -> null).toList());
    }

    @Test
    public void testConstructorsNegativeMaxThreadNumClosesHandlers() {
        final AtomicBoolean iterHandlerClosed = new AtomicBoolean(false);
        final Collection<StreamBase.LocalRunnable> iterHandlers = Collections
                .singletonList(StreamBase.LocalRunnable.wrap((Runnable) () -> iterHandlerClosed.set(true)));

        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorStream<>(Arrays.asList(1, 2).iterator(), false, null, -1, SplitStrategy.ITERATOR, null, false, iterHandlers));
        assertTrue(iterHandlerClosed.get());

        final AtomicBoolean sourceStreamClosed = new AtomicBoolean(false);
        final AtomicBoolean extraHandlerClosed = new AtomicBoolean(false);
        final Stream<Integer> source = Stream.of(1, 2).onClose(() -> sourceStreamClosed.set(true));
        final Deque<StreamBase.LocalRunnable> extraHandlers = new ArrayDeque<>();
        extraHandlers.add(StreamBase.LocalRunnable.wrap((Runnable) () -> extraHandlerClosed.set(true)));

        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorStream<>(source, false, null, -1, SplitStrategy.ITERATOR, null, false, extraHandlers));
        assertTrue(sourceStreamClosed.get());
        assertTrue(extraHandlerClosed.get());
    }

    @Test
    public void testCloseConcurrentWithSequentialAndClosesViewOutsideMonitor() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Concurrent close() vs sequential() must never leave an unclosed view or run handlers twice.
            for (int i = 0; i < 40; i++) {
                final AtomicInteger closeCount = new AtomicInteger();
                final Stream<Integer> p = new ParallelIteratorStream<>(Arrays.asList(1, 2, 3, 4).iterator(), false, null, 4, SplitStrategy.ITERATOR, null,
                        false, Collections.singletonList(StreamBase.LocalRunnable.wrap((Runnable) closeCount::incrementAndGet)));

                final CountDownLatch go = new CountDownLatch(1);
                final Future<?> closeFuture = pool.submit(() -> {
                    awaitLatch(go);
                    p.close();
                });
                final Future<Stream<Integer>> seqFuture = pool.submit(() -> {
                    awaitLatch(go);
                    try {
                        return p.sequential();
                    } catch (final IllegalStateException closedFirst) {
                        return null;
                    }
                });

                go.countDown();
                closeFuture.get(5, TimeUnit.SECONDS);
                final Stream<Integer> seq = seqFuture.get(5, TimeUnit.SECONDS);

                assertEquals(1, closeCount.get());
                if (seq != null) {
                    assertThrows(IllegalStateException.class, seq::toList);
                }
            }

            // Closing the cached sequential view must run outside synchronized(p) to prevent lock-order deadlocks.
            final AtomicBoolean otherThreadAcquiredMonitor = new AtomicBoolean(false);
            final Stream<Integer> p = new ParallelIteratorStream<>(Arrays.asList(1, 2, 3).iterator(), false, null, 4, SplitStrategy.ITERATOR, null, false,
                    null);
            final Stream<Integer> seq = p.sequential();
            seq.onClose(() -> {
                final Future<?> helper = pool.submit(() -> {
                    synchronized (p) {
                        otherThreadAcquiredMonitor.set(true);
                    }
                    p.close();
                });
                try {
                    helper.get(5, TimeUnit.SECONDS);
                } catch (final Exception e) {
                    throw new RuntimeException(e);
                }
            });

            p.close();
            assertTrue(otherThreadAcquiredMonitor.get());
            assertThrows(IllegalStateException.class, p::toList);
            assertThrows(IllegalStateException.class, seq::toList);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testFlatMapAndFlatMapToPrimitiveCloseMappedStreamOnFailure() {
        // 1. flatMap: cur.hasNext() throws -> closes mapped stream.
        final AtomicBoolean hasNextMappedClosed = new AtomicBoolean(false);
        assertThrows(RuntimeException.class, () -> par(1, 2, 3).flatMap(x -> {
            if (x == 2) {
                return Stream.<Integer> of(new Iterator<Integer>() {
                    @Override
                    public boolean hasNext() {
                        throw new IllegalStateException("hasNext boom");
                    }

                    @Override
                    public Integer next() {
                        return 0;
                    }
                }).onClose(() -> hasNextMappedClosed.set(true));
            }
            return Stream.of(x);
        }).toList());
        assertTrue(hasNextMappedClosed.get());

        // 2. flatMap: cur.next() throws -> closes mapped stream.
        final AtomicBoolean nextMappedClosed = new AtomicBoolean(false);
        assertThrows(RuntimeException.class, () -> par(1, 2, 3).flatMap(x -> {
            if (x == 2) {
                return Stream.<Integer> of(new Iterator<Integer>() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public Integer next() {
                        throw new IllegalStateException("next boom");
                    }
                }).onClose(() -> nextMappedClosed.set(true));
            }
            return Stream.of(x);
        }).toList());
        assertTrue(nextMappedClosed.get());

        // 3. flatMap: mapped.iteratorEx() throws -> closes mapped stream.
        final AtomicBoolean iterExMappedClosed = new AtomicBoolean(false);
        assertThrows(RuntimeException.class, () -> par(1, 2, 3).flatMap(x -> {
            if (x == 2) {
                return new IteratorStream<Integer>(Arrays.asList(x).iterator()) {
                    @Override
                    ObjIteratorEx<Integer> iteratorEx() {
                        throw new IllegalStateException("iteratorEx boom");
                    }
                }.onClose(() -> iterExMappedClosed.set(true));
            }
            return Stream.of(x);
        }).toList());
        assertTrue(iterExMappedClosed.get());

        // 4. flatMapToInt: hasNext(), nextInt(), and iteratorEx() failures all close the active mapped IntStream.
        final AtomicBoolean intHasNextClosed = new AtomicBoolean(false);
        assertThrows(RuntimeException.class, () -> par(1, 2, 3).flatMapToInt(x -> {
            if (x == 2) {
                return IntStream.of(new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        throw new IllegalStateException("int hasNext boom");
                    }

                    @Override
                    public int nextInt() {
                        return 0;
                    }
                }).onClose(() -> intHasNextClosed.set(true));
            }
            return IntStream.of(x);
        }).toArray());
        assertTrue(intHasNextClosed.get());

        final AtomicBoolean intNextClosed = new AtomicBoolean(false);
        assertThrows(RuntimeException.class, () -> par(1, 2, 3).flatMapToInt(x -> {
            if (x == 2) {
                return IntStream.of(new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public int nextInt() {
                        throw new IllegalStateException("int next boom");
                    }
                }).onClose(() -> intNextClosed.set(true));
            }
            return IntStream.of(x);
        }).toArray());
        assertTrue(intNextClosed.get());

        final AtomicBoolean intIterExClosed = new AtomicBoolean(false);
        assertThrows(RuntimeException.class, () -> par(1, 2, 3).flatMapToInt(x -> {
            if (x == 2) {
                return new IteratorIntStream(IntIterator.of(x)) {
                    @Override
                    IntIteratorEx iteratorEx() {
                        throw new IllegalStateException("int iteratorEx boom");
                    }
                }.onClose(() -> intIterExClosed.set(true));
            }
            return IntStream.of(x);
        }).toArray());
        assertTrue(intIterExClosed.get());
    }

    @Test
    public void testFlatMapAndFlatMapToPrimitiveEarlyCloseNoHasNextRace() {
        final List<Integer> source = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            source.add(i + 1);
        }

        // flatMap early close while workers are active.
        for (int round = 0; round < 15; round++) {
            final AtomicInteger opened = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer> s = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null).flatMap(v -> {
                opened.incrementAndGet();
                final Integer[] vals = new Integer[64];
                Arrays.fill(vals, v);
                return Stream.of(vals).onClose(closed::incrementAndGet);
            });
            final Iterator<Integer> iter = s.iterator();
            assertTrue(iter.hasNext());
            iter.next();
            s.close();
            while (iter.hasNext()) {
                iter.next();
            }

            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (opened.get() != closed.get() && System.nanoTime() < deadline) {
                try {
                    Thread.sleep(5);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }
            assertTrue(opened.get() > 0);
            assertEquals(opened.get(), closed.get());
        }

        // All 7 primitive flatMapTo* early close while workers are active.
        for (int round = 0; round < 5; round++) {
            final CharStream cs = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .flatMapToChar(v -> CharStream.of(new char[64]));
            final CharIterator ci = cs.iterator();
            assertTrue(ci.hasNext());
            ci.nextChar();
            cs.close();
            while (ci.hasNext()) {
                ci.nextChar();
            }

            final ByteStream bs = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .flatMapToByte(v -> ByteStream.of(new byte[64]));
            final ByteIterator bi = bs.iterator();
            assertTrue(bi.hasNext());
            bi.nextByte();
            bs.close();
            while (bi.hasNext()) {
                bi.nextByte();
            }

            final ShortStream ss = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .flatMapToShort(v -> ShortStream.of(new short[64]));
            final ShortIterator si = ss.iterator();
            assertTrue(si.hasNext());
            si.nextShort();
            ss.close();
            while (si.hasNext()) {
                si.nextShort();
            }

            final IntStream is = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .flatMapToInt(v -> IntStream.of(new int[64]));
            final IntIterator ii = is.iterator();
            assertTrue(ii.hasNext());
            ii.nextInt();
            is.close();
            while (ii.hasNext()) {
                ii.nextInt();
            }

            final LongStream ls = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .flatMapToLong(v -> LongStream.of(new long[64]));
            final LongIterator li = ls.iterator();
            assertTrue(li.hasNext());
            li.nextLong();
            ls.close();
            while (li.hasNext()) {
                li.nextLong();
            }

            final FloatStream fs = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .flatMapToFloat(v -> FloatStream.of(new float[64]));
            final FloatIterator fi = fs.iterator();
            assertTrue(fi.hasNext());
            fi.nextFloat();
            fs.close();
            while (fi.hasNext()) {
                fi.nextFloat();
            }

            final DoubleStream ds = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .flatMapToDouble(v -> DoubleStream.of(new double[64]));
            final DoubleIterator di = ds.iterator();
            assertTrue(di.hasNext());
            di.nextDouble();
            ds.close();
            while (di.hasNext()) {
                di.nextDouble();
            }
        }
    }

    @Test
    public void testFlatMapArrayEarlyCloseWhileWorkersActive() {
        final List<Integer> source = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            source.add(i + 1);
        }

        for (int round = 0; round < 15; round++) {
            final AtomicBoolean closed = new AtomicBoolean(false);
            final Stream<Integer> s = new ParallelIteratorStream<>(source.iterator(), false, null, 4, SplitStrategy.ITERATOR, null, true, null)
                    .onClose(() -> closed.set(true))
                    .flatMapArray(v -> {
                        final Integer[] arr = new Integer[128];
                        Arrays.fill(arr, v);
                        return arr;
                    });
            final Iterator<Integer> iter = s.iterator();
            assertTrue(iter.hasNext());
            iter.next();
            s.close();
            while (iter.hasNext()) {
                iter.next();
            }
            assertTrue(closed.get());
        }
    }

    @Test
    public void testGroupToFlatGroupToCollectCharacteristicsAndNullableContainers() {
        final List<Integer> many = new ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            many.add(i);
        }

        // IDENTITY_FINISH collector: finisher() must NOT be called.
        final Collector<Integer, List<Integer>, List<Integer>> identityFinishCollector = new Collector<>() {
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
                return (left, right) -> {
                    left.addAll(right);
                    return left;
                };
            }

            @Override
            public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                throw new AssertionError("finisher() should not be called for IDENTITY_FINISH collector");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        final Map<Integer, List<Integer>> grouped = createIteratorParallelStream(many).groupTo(x -> x % 2, x -> x, identityFinishCollector, HashMap::new);
        assertEquals(20, grouped.get(0).size());
        assertEquals(20, grouped.get(1).size());

        final Map<Integer, List<Integer>> flatGrouped = createIteratorParallelStream(many).flatGroupTo(x -> Collections.singletonList(x % 2), (k, x) -> x,
                identityFinishCollector, HashMap::new);
        assertEquals(20, flatGrouped.get(0).size());
        assertEquals(20, flatGrouped.get(1).size());

        // Nullable downstream containers in groupTo and flatGroupTo.
        final AtomicInteger groupAccCount = new AtomicInteger();
        final Collector<Integer, Object, String> nullableGroupCollector = Collector.of(() -> null, (acc, v) -> groupAccCount.incrementAndGet(), (a, b) -> null,
                acc -> "n=" + groupAccCount.get());
        final Map<String, String> nullableGrouped = createIteratorParallelStream(many).groupTo(x -> "k", x -> x, nullableGroupCollector, HashMap::new);
        assertEquals("n=40", nullableGrouped.get("k"));

        final AtomicInteger flatGroupAccCount = new AtomicInteger();
        final Collector<Integer, Object, String> nullableFlatGroupCollector = Collector.of(() -> null, (acc, v) -> flatGroupAccCount.incrementAndGet(),
                (a, b) -> null, acc -> "n=" + flatGroupAccCount.get());
        final Map<String, String> nullableFlatGrouped = createIteratorParallelStream(many).flatGroupTo(x -> Collections.singletonList("k"), (k, x) -> x,
                nullableFlatGroupCollector, HashMap::new);
        assertEquals("n=40", nullableFlatGrouped.get("k"));

        // collect(): CONCURRENT + UNORDERED + IDENTITY_FINISH skips both combiner() and finisher().
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Collector<Integer, Set<Integer>, Set<Integer>> concurrentUnorderedCollector = new Collector<>() {
            @Override
            public java.util.function.Supplier<Set<Integer>> supplier() {
                return () -> {
                    supplierCalls.incrementAndGet();
                    return ConcurrentHashMap.newKeySet();
                };
            }

            @Override
            public java.util.function.BiConsumer<Set<Integer>, Integer> accumulator() {
                return Set::add;
            }

            @Override
            public java.util.function.BinaryOperator<Set<Integer>> combiner() {
                throw new AssertionError("combiner() should not be called for CONCURRENT + UNORDERED collector");
            }

            @Override
            public java.util.function.Function<Set<Integer>, Set<Integer>> finisher() {
                throw new AssertionError("finisher() should not be called for IDENTITY_FINISH collector");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return EnumSet.of(Characteristics.CONCURRENT, Characteristics.UNORDERED, Characteristics.IDENTITY_FINISH);
            }
        };

        final Set<Integer> collected = createIteratorParallelStream(many).collect(concurrentUnorderedCollector);
        assertEquals(new HashSet<>(many), collected);
        assertEquals(1, supplierCalls.get());

        // collect(): non-concurrent collector with nullable container.
        final AtomicInteger collectAccCount = new AtomicInteger();
        final Collector<Integer, Object, Integer> nullableCollectCollector = Collector.of(() -> null, (acc, v) -> collectAccCount.incrementAndGet(),
                (a, b) -> null, acc -> collectAccCount.get());
        assertEquals(40, createIteratorParallelStream(many).collect(nullableCollectCollector).intValue());
    }

    @Test
    public void testIntersectionAndDifferenceCloseSourceOnCollectionFailure() {
        final Collection<Integer> throwingIsEmpty = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                throw new IllegalStateException("isEmpty failure");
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

        final Collection<Integer> throwingIterator = new AbstractCollection<>() {
            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterator<Integer> iterator() {
                throw new IllegalStateException("iterator failure");
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final AtomicBoolean closedInterEmpty = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class,
                () -> createIteratorParallelStream(Arrays.asList(1, 2, 3)).onClose(() -> closedInterEmpty.set(true)).intersection(x -> x, throwingIsEmpty));
        assertTrue(closedInterEmpty.get());

        final AtomicBoolean closedInterIter = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class,
                () -> createIteratorParallelStream(Arrays.asList(1, 2, 3)).onClose(() -> closedInterIter.set(true)).intersection(x -> x, throwingIterator));
        assertTrue(closedInterIter.get());

        final AtomicBoolean closedDiffEmpty = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class,
                () -> createIteratorParallelStream(Arrays.asList(1, 2, 3)).onClose(() -> closedDiffEmpty.set(true)).difference(x -> x, throwingIsEmpty));
        assertTrue(closedDiffEmpty.get());

        final AtomicBoolean closedDiffIter = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class,
                () -> createIteratorParallelStream(Arrays.asList(1, 2, 3)).onClose(() -> closedDiffIter.set(true)).difference(x -> x, throwingIterator));
        assertTrue(closedDiffIter.get());
    }

    @Test
    public void testAppendAndPrependClosedArgumentThrowsLazilyNotEagerly() {
        final Stream<Integer> closedArg1 = Stream.of(10, 20);
        closedArg1.close();
        final Stream<Integer> appended = createIteratorParallelStream(Arrays.asList(1, 2)).append(closedArg1);
        appended.close();

        final Stream<Integer> closedArg2 = Stream.of(10, 20);
        closedArg2.close();
        final Stream<Integer> prepended = createIteratorParallelStream(Arrays.asList(1, 2)).prepend(closedArg2);
        assertThrows(IllegalStateException.class, prepended::toList);
    }

    @Test
    public void testMergeWithAndZipWithCollectionFailuresAndCancelPropagation() throws InterruptedException {
        final Collection<Integer> failingCollection = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                throw new IllegalStateException("collection iterate failure");
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final AtomicBoolean closedMerge = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class, () -> createIteratorParallelStream(Arrays.asList(1, 2)).onClose(() -> closedMerge.set(true))
                .mergeWith(failingCollection, (a, b) -> MergeResult.TAKE_FIRST));
        assertTrue(closedMerge.get());

        final AtomicBoolean closedZip2 = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class,
                () -> createIteratorParallelStream(Arrays.asList(1, 2)).onClose(() -> closedZip2.set(true)).zipWith(failingCollection, Integer::sum));
        assertTrue(closedZip2.get());

        final AtomicBoolean closedZip2Pad = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class,
                () -> createIteratorParallelStream(Arrays.asList(1, 2)).onClose(() -> closedZip2Pad.set(true)).zipWith(failingCollection, 0, 0, Integer::sum));
        assertTrue(closedZip2Pad.get());

        final AtomicBoolean closedZip3 = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class, () -> createIteratorParallelStream(Arrays.asList(1, 2)).onClose(() -> closedZip3.set(true))
                .zipWith(Arrays.asList(10, 20), failingCollection, (a, b, c) -> a + b + c));
        assertTrue(closedZip3.get());

        final AtomicBoolean closedZip3Pad = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class, () -> createIteratorParallelStream(Arrays.asList(1, 2)).onClose(() -> closedZip3Pad.set(true))
                .zipWith(Arrays.asList(10, 20), failingCollection, 0, 0, 0, (a, b, c) -> a + b + c));
        assertTrue(closedZip3Pad.get());

        // Forward cancelUncompletedThreads=true to Stream.parallelZip for both Collection and Stream zipWith overloads.
        assertZipWithCancelsBlockedWorker(false);
        assertZipWithCancelsBlockedWorker(true);
    }

    private static void assertZipWithCancelsBlockedWorker(final boolean streamOverload) throws InterruptedException {
        final CountDownLatch workerBlocked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch workerInterrupted = new CountDownLatch(1);

        final Stream<Integer> a = new ParallelIteratorStream<>(Arrays.asList(1, 2).iterator(), false, null, 2, SplitStrategy.ITERATOR, null, true, null);
        final Stream<Integer> zipped = streamOverload
                ? a.zipWith(Stream.of(10, 20), (x, y) -> blockOnSecondInt(x, x + y, workerBlocked, release, workerInterrupted))
                : a.zipWith(Arrays.asList(10, 20), (x, y) -> blockOnSecondInt(x, x + y, workerBlocked, release, workerInterrupted));

        try {
            final Iterator<Integer> iter = zipped.iterator();
            assertTrue(iter.hasNext());
            iter.next();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS), "Timed out waiting for blocked zip worker");

            zipped.close();
            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "Blocked zip worker should be interrupted on close");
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

    private static void awaitLatch(final CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting on latch");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    public void testDropWhileCollectNullSupplierClosesAndEmptyIntersectionDrains() {
        assertHaveSameElements(Arrays.asList(3, 1, 4, 2), Stream.of(Arrays.asList(1, 2, 3, 1, 4, 2).iterator()).parallel(4).dropWhile(x -> x < 3).toList());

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
                () -> Stream.of(Arrays.asList(1, 2, 3).iterator()).onClose(() -> closed.set(true)).parallel(2).collect(brokenConcurrent));
        assertTrue(closed.get());

        // Empty intersection still drains upstream, skips mapper, and preserves sortedness
        final AtomicInteger drained = new AtomicInteger(0);
        final AtomicInteger mapperCalls = new AtomicInteger(0);
        final Stream<Integer> intersected = Stream.of(Arrays.asList(1, 2, 3).iterator())
                .sorted()
                .peek(x -> drained.incrementAndGet())
                .parallel(2)
                .intersection(x -> {
                    mapperCalls.incrementAndGet();
                    return x;
                }, Collections.emptyList());
        assertTrue(intersected.isSorted());
        assertTrue(intersected.toList().isEmpty());
        assertEquals(3, drained.get());
        assertEquals(0, mapperCalls.get());
    }

    @Test
    public void testConstructorsClampMaxThreadNumAndHasMatchCountBetweenOrder() {
        try (ParallelIteratorStream<Integer> s = new ParallelIteratorStream<>(Arrays.asList(1, 2, 3).iterator(), false, null, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        try (ParallelIteratorStream<Integer> s = new ParallelIteratorStream<>(Stream.of(1, 2, 3), false, null, 256, null, null, false, null)) {
            assertEquals(StreamBase.MAX_THREAD_NUM_PER_OPERATION, s.maxThreadNum());
        }

        final AtomicInteger closes = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> new ParallelIteratorStream<>(Arrays.asList(1).iterator(), false, null, -1, null, null, false,
                List.of(StreamBase.LocalRunnable.wrap((Runnable) closes::incrementAndGet))));
        assertEquals(1, closes.get());

        try (Stream<Integer> s = Stream.of(Arrays.asList(1, 2, 3).iterator()).parallel(2)) {
            final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> s.hasMatchCountBetween(0, -1, x -> true));
            // Same message as the sequential streams (r162 check order, owner decision 2026-11-28).
            assertEquals("'atLeast' (0) must be <= 'atMost' (-1)", ex.getMessage());
            assertEquals(ex.getMessage(),
                    assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).hasMatchCountBetween(0, -1, x -> true)).getMessage());
        }
    }
}
