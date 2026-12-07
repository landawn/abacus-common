package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.IndexedLong;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.RateLimiter;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalLong;

public class AbstractLongStreamTest extends TestBase {

    @Test
    public void testScanInitializesOnlyAfterSuccessfulSourceRead() {
        final IllegalStateException failure = new IllegalStateException("first read failed");
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger accumulatorCalls = new java.util.concurrent.atomic.AtomicInteger();

        try (LongStream stream = LongStream.of(new long[] { 1, 2, 3 }).map(value -> {
            if (attempts.getAndIncrement() == 0) {
                throw failure;
            }
            return value;
        }).scan((left, right) -> {
            accumulatorCalls.incrementAndGet();
            return left + right;
        })) {
            final com.landawn.abacus.util.LongIterator iter = stream.iterator();
            org.junit.jupiter.api.Assertions.assertSame(failure, org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::nextLong));
            org.junit.jupiter.api.Assertions.assertEquals(2, iter.nextLong());
            org.junit.jupiter.api.Assertions.assertEquals(0, accumulatorCalls.get());
            org.junit.jupiter.api.Assertions.assertEquals(5, iter.nextLong());
            org.junit.jupiter.api.Assertions.assertEquals(1, accumulatorCalls.get());
            org.junit.jupiter.api.Assertions.assertFalse(iter.hasNext());
        }
    }

    private LongStream stream;

    @BeforeEach
    public void setUp() {
    }

    private LongStream createLongStream(long... elements) {
        return LongStream.of(elements).map(e -> e + 0);
    }

    @Test
    public void testRateLimited() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        RateLimiter rateLimiter = RateLimiter.create(2.0);

        long startTime = System.currentTimeMillis();
        long[] result = stream.rateLimited(rateLimiter).toArray();
        long duration = System.currentTimeMillis() - startTime;

        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);
        assertTrue(duration >= 1500);

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).rateLimited(null);
        });
    }

    @Test
    public void testDelay() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        Duration delay = Duration.ofMillis(100);

        long startTime = System.currentTimeMillis();
        long[] result = stream.delay(delay).toArray();
        long duration = System.currentTimeMillis() - startTime;

        assertArrayEquals(new long[] { 1, 2, 3 }, result);
        assertTrue(duration < 300);

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).delay((Duration) null);
        });
    }

    @Test
    public void testSkipUntil() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        long[] result = stream.skipUntil(x -> x > 3).toArray();
        assertArrayEquals(new long[] { 4, 5 }, result);

        stream = createLongStream(new long[] { 1, 2, 3 });
        result = stream.skipUntil(x -> x > 5).toArray();
        assertArrayEquals(new long[] {}, result);
    }

    @Test
    public void testDistinct() {
        stream = createLongStream(new long[] { 1, 2, 2, 3, 3, 3, 4, 4, 5 });
        long[] result = stream.distinct().toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);

        stream = createLongStream(new long[] {});
        result = stream.distinct().toArray();
        assertArrayEquals(new long[] {}, result);
    }

    @Test
    public void testFlatmap() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        long[] result = stream.flatMapArray(x -> new long[] { x, x * 2 }).toArray();
        assertArrayEquals(new long[] { 1, 2, 2, 4, 3, 6 }, result);

        stream = createLongStream(new long[] {});
        result = stream.flatMapArray(x -> new long[] { x, x * 2 }).toArray();
        assertArrayEquals(new long[] {}, result);
    }

    @Test
    public void testFlattmap() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        long[] result = stream.flattMap(x -> java.util.stream.LongStream.of(x, x * 2)).toArray();
        assertArrayEquals(new long[] { 1, 2, 2, 4, 3, 6 }, result);
    }

    @Test
    public void testFlattMapToObj() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        List<String> result = stream.flatMapArrayToObj(x -> new String[] { String.valueOf(x), String.valueOf(x * 2) }).toList();
        assertEquals(Arrays.asList("1", "2", "2", "4", "3", "6"), result);
    }

    @Test
    public void testFlatmapToObj() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        List<String> result = stream.flatmapToObj(x -> Arrays.asList(String.valueOf(x), String.valueOf(x * 2))).toList();
        assertEquals(Arrays.asList("1", "2", "2", "4", "3", "6"), result);
    }

    @Test
    public void testMapMulti() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        long[] result = stream.mapMulti((value, consumer) -> {
            consumer.accept(value);
            consumer.accept(value * 2);
        }).toArray();
        assertArrayEquals(new long[] { 1, 2, 2, 4, 3, 6 }, result);
    }

    @Test
    public void testMapPartial() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        long[] result = stream.mapPartial(x -> x % 2 == 0 ? OptionalLong.of(x * 2) : OptionalLong.empty()).toArray();
        assertArrayEquals(new long[] { 4, 8 }, result);
    }

    @Test
    public void testMapPartialJdk() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        long[] result = stream.mapPartialJdk(x -> x % 2 == 0 ? java.util.OptionalLong.of(x * 2) : java.util.OptionalLong.empty()).toArray();
        assertArrayEquals(new long[] { 4, 8 }, result);
    }

    @Test
    public void testRangeMap() {
        stream = createLongStream(new long[] { 1, 2, 3, 10, 11, 20, 21 });
        long[] result = stream.rangeMap((a, b) -> b - a <= 1, (first, last) -> first + last).toArray();
        assertArrayEquals(new long[] { 3, 6, 21, 41 }, result);
    }

    @Test
    public void testRangeMapToObj() {
        stream = createLongStream(new long[] { 1, 2, 3, 10, 11, 20, 21 });
        List<String> result = stream.rangeMapToObj((a, b) -> b - a <= 1, (first, last) -> first + "-" + last).toList();
        assertEquals(Arrays.asList("1-2", "3-3", "10-11", "20-21"), result);
    }

    @Test
    public void testCollapse() {
        stream = createLongStream(new long[] { 1, 2, 5, 6, 7, 10 });
        List<LongList> result = stream.collapse((a, b) -> b - a <= 1).toList();
        assertEquals(3, result.size());
        assertArrayEquals(new long[] { 1, 2 }, result.get(0).toArray());
        assertArrayEquals(new long[] { 5, 6, 7 }, result.get(1).toArray());
        assertArrayEquals(new long[] { 10 }, result.get(2).toArray());
    }

    @Test
    public void testCollapseWithMergeFunction() {
        stream = createLongStream(new long[] { 1, 2, 5, 6, 7, 10 });
        long[] result = stream.collapse((a, b) -> b - a <= 1, Long::sum).toArray();
        assertArrayEquals(new long[] { 3, 18, 10 }, result);
    }

    @Test
    public void testCollapseWithTriPredicate() {
        stream = createLongStream(new long[] { 1, 2, 5, 6, 7, 10 });
        long[] result = stream.collapse((first, prev, curr) -> curr - prev <= 1, Long::sum).toArray();
        assertArrayEquals(new long[] { 3, 18, 10 }, result);
    }

    @Test
    public void testSkipWithAction() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        List<Long> skipped = new ArrayList<>();
        long[] result = stream.skip(2, skipped::add).toArray();
        assertArrayEquals(new long[] { 3, 4, 5 }, result);
        assertEquals(Arrays.asList(1L, 2L), skipped);

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).skip(-1, x -> {
            });
        });

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).skip(1, null).count();
        });
    }

    @Test
    public void testFilterWithActionOnDropped() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        List<Long> dropped = new ArrayList<>();
        long[] result = stream.filter(x -> x % 2 == 0, dropped::add).toArray();
        assertArrayEquals(new long[] { 2, 4 }, result);
        assertEquals(Arrays.asList(1L, 3L, 5L), dropped);
    }

    @Test
    public void testDropWhileWithActionOnDropped() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        List<Long> dropped = new ArrayList<>();
        long[] result = stream.dropWhile(x -> x < 3, dropped::add).toArray();
        assertArrayEquals(new long[] { 3, 4, 5 }, result);
        assertEquals(Arrays.asList(1L, 2L), dropped);
    }

    @Test
    public void testStep() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 });
        long[] result = stream.step(3).toArray();
        assertArrayEquals(new long[] { 1, 4, 7, 10 }, result);

        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        result = stream.step(1).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).step(0);
        });

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).step(-1);
        });
    }

    @Test
    public void testScan() {
        stream = createLongStream(new long[] { 1, 2, 3, 4 });
        long[] result = stream.scan(Long::sum).toArray();
        assertArrayEquals(new long[] { 1, 3, 6, 10 }, result);

        stream = createLongStream(new long[] {});
        result = stream.scan(Long::sum).toArray();
        assertArrayEquals(new long[] {}, result);
    }

    @Test
    public void testScanWithInit() {
        stream = createLongStream(new long[] { 1, 2, 3, 4 });
        long[] result = stream.scan(10, Long::sum).toArray();
        assertArrayEquals(new long[] { 11, 13, 16, 20 }, result);
    }

    @Test
    public void testScanWithInitIncluded() {
        stream = createLongStream(new long[] { 1, 2, 3, 4 });
        long[] result = stream.scan(10, true, Long::sum).toArray();
        assertArrayEquals(new long[] { 10, 11, 13, 16, 20 }, result);

        stream = createLongStream(new long[] { 1, 2, 3, 4 });
        result = stream.scan(10, false, Long::sum).toArray();
        assertArrayEquals(new long[] { 11, 13, 16, 20 }, result);
    }

    @Test
    public void testTop() {
        stream = createLongStream(new long[] { 5, 2, 8, 1, 9, 3, 7 });
        long[] result = stream.top(3).toArray();
        assertArrayEquals(new long[] { 7, 9, 8 }, result);

        stream = createLongStream(new long[] { 1, 2, 3 });
        result = stream.top(5).toArray();
        assertArrayEquals(new long[] { 1, 2, 3 }, result);
    }

    @Test
    public void testIntersection() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        Collection<Long> c = Arrays.asList(2L, 4L, 6L);
        long[] result = stream.intersection(c).toArray();
        assertArrayEquals(new long[] { 2, 4 }, result);

        stream = createLongStream(new long[] { 1, 2, 2, 3, 4, 4, 5 });
        c = Arrays.asList(2L, 2L, 4L, 6L);
        result = stream.intersection(c).toArray();
        assertArrayEquals(new long[] { 2, 2, 4 }, result);
    }

    @Test
    public void testDifference() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        Collection<Long> c = Arrays.asList(2L, 4L, 6L);
        long[] result = stream.difference(c).toArray();
        assertArrayEquals(new long[] { 1, 3, 5 }, result);

        stream = createLongStream(new long[] { 1, 2, 2, 3, 4, 4, 5 });
        c = Arrays.asList(2L, 4L, 6L);
        result = stream.difference(c).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testSymmetricDifference() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        Collection<Long> c = Arrays.asList(2L, 4L, 6L, 8L);
        long[] result = stream.symmetricDifference(c).toArray();
        assertArrayEquals(new long[] { 1, 3, 5, 6, 8 }, result);
    }

    @Test
    public void testReversed() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        long[] result = stream.reversed().toArray();
        assertArrayEquals(new long[] { 5, 4, 3, 2, 1 }, result);

        stream = createLongStream(new long[] {});
        result = stream.reversed().toArray();
        assertArrayEquals(new long[] {}, result);
    }

    @Test
    public void testRotated() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        long[] result = stream.rotated(2).toArray();
        assertArrayEquals(new long[] { 4, 5, 1, 2, 3 }, result);

        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        result = stream.rotated(-2).toArray();
        assertArrayEquals(new long[] { 3, 4, 5, 1, 2 }, result);

        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        result = stream.rotated(0).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testShuffled() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        Random rnd = new Random(42);
        long[] result = stream.shuffled(rnd).toArray();
        assertEquals(5, result.length);
        Arrays.sort(result);
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).shuffled(null);
        });
    }

    @Test
    public void testSorted() {
        stream = createLongStream(new long[] { 5, 2, 8, 1, 9, 3, 7 });
        long[] result = stream.sorted().toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 5, 7, 8, 9 }, result);

        stream = createLongStream(new long[] {});
        result = stream.sorted().toArray();
        assertArrayEquals(new long[] {}, result);
    }

    @Test
    public void testReverseSorted() {
        stream = createLongStream(new long[] { 5, 2, 8, 1, 9, 3, 7 });
        long[] result = stream.reverseSorted().toArray();
        assertArrayEquals(new long[] { 9, 8, 7, 5, 3, 2, 1 }, result);
    }

    @Test
    public void testCycled() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        long[] result = stream.cycled().limit(10).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 1, 2, 3, 1, 2, 3, 1 }, result);

        stream = createLongStream(new long[] {});
        result = stream.cycled().limit(5).toArray();
        assertArrayEquals(new long[] {}, result);
    }

    @Test
    public void testCycled_long() {
        LongStream stream = LongStream.of(1L, 2L);
        List<Long> result = stream.cycled(3).collect(ArrayList::new, (list, value) -> list.add(value));
        assertEquals(Arrays.asList(1L, 2L, 1L, 2L, 1L, 2L), result);
    }

    @Test
    public void testCycledWithRounds() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        long[] result = stream.cycled(2).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 1, 2, 3 }, result);

        stream = createLongStream(new long[] { 1, 2, 3 });
        result = stream.cycled(0).toArray();
        assertArrayEquals(new long[] {}, result);

        stream = createLongStream(new long[] { 1, 2, 3 });
        result = stream.cycled(1).toArray();
        assertArrayEquals(new long[] { 1, 2, 3 }, result);

        assertThrows(IllegalArgumentException.class, () -> {
            createLongStream(new long[] { 1 }).cycled(-1);
        });
    }

    @Test
    public void testIndexed() {
        stream = createLongStream(new long[] { 10, 20, 30 });
        List<IndexedLong> result = stream.indexed().toList();
        assertEquals(3, result.size());
        assertEquals(10, result.get(0).value());
        assertEquals(0, result.get(0).index());
        assertEquals(20, result.get(1).value());
        assertEquals(1, result.get(1).index());
        assertEquals(30, result.get(2).value());
        assertEquals(2, result.get(2).index());
    }

    @Test
    public void testBoxed() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        List<Long> result = stream.boxed().toList();
        assertEquals(Arrays.asList(1L, 2L, 3L), result);
    }

    @Test
    public void testPrependAppend_Stream_Parallel() {
        long[] result = createLongStream(3L, 4L).parallel().prepend(LongStream.of(1L, 2L)).append(LongStream.of(5L)).toArray();
        assertArrayEquals(new long[] { 1L, 2L, 3L, 4L, 5L }, result);
    }

    @Test
    public void testPrependArray() {
        stream = createLongStream(new long[] { 3, 4, 5 });
        long[] result = stream.prepend(1, 2).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);

        stream = createLongStream(new long[] {});
        result = stream.prepend(1, 2).toArray();
        assertArrayEquals(new long[] { 1, 2 }, result);
    }

    @Test
    public void testPrependStream() {
        stream = createLongStream(new long[] { 3, 4, 5 });
        LongStream toPreppend = createLongStream(new long[] { 1, 2 });
        long[] result = stream.prepend(toPreppend).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testPrependOptional() {
        stream = createLongStream(new long[] { 2, 3 });
        long[] result = stream.prepend(OptionalLong.of(1)).toArray();
        assertArrayEquals(new long[] { 1, 2, 3 }, result);

        stream = createLongStream(new long[] { 2, 3 });
        result = stream.prepend(OptionalLong.empty()).toArray();
        assertArrayEquals(new long[] { 2, 3 }, result);
    }

    @Test
    public void testAppendArray() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        long[] result = stream.append(4, 5).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);

        stream = createLongStream(new long[] {});
        result = stream.append(1, 2).toArray();
        assertArrayEquals(new long[] { 1, 2 }, result);
    }

    @Test
    public void testAppendStream() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        LongStream toAppend = createLongStream(new long[] { 4, 5 });
        long[] result = stream.append(toAppend).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testAppendOptional() {
        stream = createLongStream(new long[] { 1, 2 });
        long[] result = stream.append(OptionalLong.of(3)).toArray();
        assertArrayEquals(new long[] { 1, 2, 3 }, result);

        stream = createLongStream(new long[] { 1, 2 });
        result = stream.append(OptionalLong.empty()).toArray();
        assertArrayEquals(new long[] { 1, 2 }, result);
    }

    @Test
    public void testAppendIfEmpty() {
        stream = createLongStream(new long[] {});
        long[] result = stream.appendIfEmpty(1, 2, 3).toArray();
        assertArrayEquals(new long[] { 1, 2, 3 }, result);

        stream = createLongStream(new long[] { 4, 5 });
        result = stream.appendIfEmpty(1, 2, 3).toArray();
        assertArrayEquals(new long[] { 4, 5 }, result);
    }

    @Test
    public void testMergeWith() {
        stream = createLongStream(new long[] { 1, 3, 5 });
        LongStream other = createLongStream(new long[] { 2, 4, 6 });
        long[] result = stream.mergeWith(other, (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray();
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5, 6 }, result);
    }

    @Test
    public void testZipWith() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        LongStream other = createLongStream(new long[] { 4, 5, 6 });
        long[] result = stream.zipWith(other, Long::sum).toArray();
        assertArrayEquals(new long[] { 5, 7, 9 }, result);

        stream = createLongStream(new long[] { 1, 2, 3 });
        other = createLongStream(new long[] { 4, 5 });
        result = stream.zipWith(other, Long::sum).toArray();
        assertArrayEquals(new long[] { 5, 7 }, result);
    }

    @Test
    public void testZipWithThreeStreams() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        LongStream second = createLongStream(new long[] { 4, 5, 6 });
        LongStream third = createLongStream(new long[] { 7, 8, 9 });
        long[] result = stream.zipWith(second, third, (a, b, c) -> a + b + c).toArray();
        assertArrayEquals(new long[] { 12, 15, 18 }, result);
    }

    @Test
    public void testZipWithDefaultValues() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        LongStream other = createLongStream(new long[] { 4, 5 });
        long[] result = stream.zipWith(other, 10, 20, Long::sum).toArray();
        assertArrayEquals(new long[] { 5, 7, 23 }, result);
    }

    @Test
    public void testZipWithThreeStreamsAndDefaultValues() {
        stream = createLongStream(new long[] { 1, 2 });
        LongStream second = createLongStream(new long[] { 3 });
        LongStream third = createLongStream(new long[] { 5, 6, 7 });
        long[] result = stream.zipWith(second, third, 10, 20, 30, (a, b, c) -> a + b + c).toArray();
        assertArrayEquals(new long[] { 9, 28, 37 }, result);
    }

    @Test
    public void testToMap() throws Exception {
        stream = createLongStream(new long[] { 1, 2, 3 });
        Map<String, Long> result = stream.toMap(x -> "key" + x, x -> x * 2);
        assertEquals(3, result.size());
        assertEquals(2L, result.get("key1"));
        assertEquals(4L, result.get("key2"));
        assertEquals(6L, result.get("key3"));
    }

    @Test
    public void testToMapWithSupplier() throws Exception {
        stream = createLongStream(new long[] { 1, 2, 3 });
        Map<String, Long> result = stream.toMap(x -> "key" + x, x -> x * 2, Suppliers.ofLinkedHashMap());
        assertEquals(3, result.size());
        assertEquals(2L, result.get("key1"));
        assertEquals(4L, result.get("key2"));
        assertEquals(6L, result.get("key3"));
    }

    @Test
    public void testToMapWithMergeFunction() throws Exception {
        stream = createLongStream(new long[] { 1, 2, 3, 1, 2 });
        Map<Long, Long> result = stream.toMap(x -> x, x -> x * 2, Long::sum);
        assertEquals(3, result.size());
        assertEquals(4L, result.get(1L));
        assertEquals(8L, result.get(2L));
        assertEquals(6L, result.get(3L));
    }

    @Test
    public void testToMapWithMergeFunctionAndSupplier() throws Exception {
        stream = createLongStream(new long[] { 1, 2, 3, 1, 2 });
        LinkedHashMap<Long, Long> result = stream.toMap(x -> x, x -> x * 2, Long::sum, LinkedHashMap::new);
        assertEquals(3, result.size());
        assertEquals(4L, result.get(1L));
        assertEquals(8L, result.get(2L));
        assertEquals(6L, result.get(3L));
    }

    @Test
    public void testGroupTo() throws Exception {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5, 6 });
        Map<String, List<Long>> result = stream.groupTo(x -> x % 2 == 0 ? "even" : "odd", Collectors.toList());
        assertEquals(2, result.size());
        assertEquals(Arrays.asList(1L, 3L, 5L), result.get("odd"));
        assertEquals(Arrays.asList(2L, 4L, 6L), result.get("even"));
    }

    @Test
    public void testGroupToWithSupplier() throws Exception {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5, 6 });
        LinkedHashMap<String, List<Long>> result = stream.groupTo(x -> x % 2 == 0 ? "even" : "odd", Collectors.toList(), LinkedHashMap::new);
        assertEquals(2, result.size());
        assertEquals(Arrays.asList(1L, 3L, 5L), result.get("odd"));
        assertEquals(Arrays.asList(2L, 4L, 6L), result.get("even"));
    }

    @Test
    public void testForEachIndexed() throws Exception {
        stream = createLongStream(new long[] { 10, 20, 30 });
        List<String> result = new ArrayList<>();
        stream.forEachIndexed((idx, value) -> result.add(idx + ":" + value));
        assertEquals(Arrays.asList("0:10", "1:20", "2:30"), result);
    }

    @Test
    public void testFirst() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        OptionalLong result = stream.first();
        assertTrue(result.isPresent());
        assertEquals(1, result.getAsLong());

        stream = createLongStream(new long[] {});
        result = stream.first();
        assertFalse(result.isPresent());
    }

    @Test
    public void testFirst_MultipleElements() {
        LongStream stream = LongStream.of(1L, 2L, 3L);
        OptionalLong result = stream.first();
        assertTrue(result.isPresent());
        assertEquals(1L, result.getAsLong());
    }

    @Test
    public void testLast() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        OptionalLong result = stream.last();
        assertTrue(result.isPresent());
        assertEquals(3, result.getAsLong());

        stream = createLongStream(new long[] {});
        result = stream.last();
        assertFalse(result.isPresent());
    }

    @Test
    public void testOnlyOne() {
        stream = createLongStream(new long[] { 42 });
        OptionalLong result = stream.onlyOne();
        assertTrue(result.isPresent());
        assertEquals(42, result.getAsLong());

        stream = createLongStream(new long[] {});
        result = stream.onlyOne();
        assertFalse(result.isPresent());

        stream = createLongStream(new long[] { 1, 2 });
        assertThrows(TooManyElementsException.class, () -> stream.onlyOne());
    }

    @Test
    public void testFindAny() throws Exception {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        OptionalLong result = stream.findAny(x -> x > 3);
        assertTrue(result.isPresent());
        assertEquals(4, result.getAsLong());

        stream = createLongStream(new long[] { 1, 2, 3 });
        result = stream.findAny(x -> x > 5);
        assertFalse(result.isPresent());
    }

    @Test
    public void testPercentiles() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 });
        Optional<Map<Percentage, Long>> result = stream.percentiles();
        assertTrue(result.isPresent());
        Map<Percentage, Long> percentiles = result.get();
        assertNotNull(percentiles);
        assertTrue(percentiles.containsKey(Percentage._50));

        stream = createLongStream(new long[] {});
        result = stream.percentiles();
        assertFalse(result.isPresent());
    }

    @Test
    public void testsummaryStatisticsAndPercentiles() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 });
        Pair<LongSummaryStatistics, Optional<Map<Percentage, Long>>> result = stream.summaryStatisticsAndPercentiles();

        LongSummaryStatistics stats = result.left();
        assertEquals(10, stats.getCount());
        assertEquals(1, stats.getMin());
        assertEquals(10, stats.getMax());
        assertEquals(55, stats.getSum());

        assertTrue(result.right().isPresent());
        Map<Percentage, Long> percentiles = result.right().get();
        assertNotNull(percentiles);
        assertTrue(percentiles.containsKey(Percentage._50));

        stream = createLongStream(new long[] {});
        result = stream.summaryStatisticsAndPercentiles();
        assertEquals(0, result.left().getCount());
        assertFalse(result.right().isPresent());
    }

    @Test
    public void testJoin() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        String result = stream.join(", ", "[", "]");
        assertEquals("[1, 2, 3]", result);

        stream = createLongStream(new long[] {});
        result = stream.join(", ", "[", "]");
        assertEquals("[]", result);
    }

    @Test
    public void testJoinTo() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        Joiner joiner = Joiner.with(", ", "[", "]");
        Joiner result = stream.joinTo(joiner);
        assertEquals("[1, 2, 3]", result.toString());
    }

    @Test
    public void testJoinToRejectsNullForEmptyStream() {
        assertThrows(IllegalArgumentException.class, () -> createLongStream().joinTo(null));
    }

    @Test
    public void testCollectWithSupplierAccumulator() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });
        LongList result = stream.collect(LongList::new, LongList::add);
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result.toArray());

        stream = createLongStream(new long[] { 1, 2, 3 });
        StringBuilder sb = stream.collect(StringBuilder::new, (builder, value) -> builder.append(value).append(","));
        assertEquals("1,2,3,", sb.toString());

        Object ret = new Object();

        assertEquals(ret, createLongStream(new long[] { 1 }).collect(() -> ret, (obj, value) -> {
        }));
    }

    @Test
    public void testCollectWithSupplierAccumulatorCombiner() {
        stream = createLongStream(new long[] { 1, 2, 3, 4, 5 });

        LongList result = stream.collect(Suppliers.ofLongList(), (c, e) -> c.add(e), (LongList a, LongList b) -> {
            a.addAll(b);
        });
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, result.toArray());
    }

    @Test
    public void testIterator() {
        stream = createLongStream(new long[] { 1, 2, 3 });
        LongIterator iter = stream.iterator();

        assertTrue(iter.hasNext());
        assertEquals(1, iter.nextLong());
        assertTrue(iter.hasNext());
        assertEquals(2, iter.nextLong());
        assertTrue(iter.hasNext());
        assertEquals(3, iter.nextLong());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testSummaryStatisticsAndPercentiles_NoOverflowOnSum() {
        // LongSummaryStatistics.accept silently wraps long overflow in its sum, so
        // summaryStatisticsAndPercentiles() must do the same — diverging behaviour
        // (e.g. throwing ArithmeticException) would make one API fail on the same
        // data the other handles cleanly.
        stream = createLongStream(Long.MAX_VALUE, Long.MAX_VALUE);

        Pair<LongSummaryStatistics, Optional<Map<Percentage, Long>>> result = stream.summaryStatisticsAndPercentiles();
        LongSummaryStatistics stats = result.left();

        assertEquals(2, stats.getCount());
        assertEquals(Long.MAX_VALUE, stats.getMin());
        assertEquals(Long.MAX_VALUE, stats.getMax());
        // Long.MAX_VALUE + Long.MAX_VALUE wraps to -2 (silent overflow), matching JDK accept().
        assertEquals(-2L, stats.getSum());
        assertTrue(result.right().isPresent());
    }

    @Test
    public void testReversedRotatedReverseSorted_CountExhaustsIterator() {
        // reversed(): count() must consume all remaining elements
        LongIteratorEx revIter = createLongStream(1L, 2L, 3L, 4L, 5L).reversed().iteratorEx();
        assertEquals(5L, revIter.count());
        assertFalse(revIter.hasNext());

        // rotated(): count() must consume all remaining elements
        LongIteratorEx rotIter = createLongStream(1L, 2L, 3L, 4L, 5L).rotated(2).iteratorEx();
        assertEquals(5L, rotIter.count());
        assertFalse(rotIter.hasNext());

        // reverseSorted(): count() must consume all remaining elements
        LongIteratorEx rsIter = createLongStream(3L, 1L, 4L, 1L, 5L).reverseSorted().iteratorEx();
        assertEquals(5L, rsIter.count());
        assertFalse(rsIter.hasNext());

        // After consuming a few elements first, count() returns the remaining count and exhausts the iterator
        LongIteratorEx revIter2 = createLongStream(1L, 2L, 3L, 4L, 5L).reversed().iteratorEx();
        revIter2.nextLong();
        revIter2.nextLong();
        assertEquals(3L, revIter2.count());
        assertFalse(revIter2.hasNext());
    }

    @Test
    public void testReversedRotatedReverseSorted_ToArrayExhaustsIterator() {
        LongIteratorEx reversed = createLongStream(1L, 2L, 3L, 4L, 5L).reversed().iteratorEx();
        assertEquals(5, reversed.toArray().length);
        assertFalse(reversed.hasNext());
        assertEquals(0, reversed.toArray().length);

        LongIteratorEx rotated = createLongStream(1L, 2L, 3L, 4L, 5L).rotated(2).iteratorEx();
        rotated.nextLong();
        assertEquals(4, rotated.toArray().length);
        assertFalse(rotated.hasNext());
        assertEquals(0, rotated.toArray().length);

        LongIteratorEx reverseSorted = createLongStream(3L, 1L, 4L, 1L, 5L).reverseSorted().iteratorEx();
        reverseSorted.nextLong();
        reverseSorted.nextLong();
        assertEquals(3, reverseSorted.toArray().length);
        assertFalse(reverseSorted.hasNext());
        assertEquals(0, reverseSorted.toArray().length);
    }

    @Test
    public void testDebounce_emptyEmitsNothing() {
        org.junit.jupiter.api.Assertions.assertEquals(0, createLongStream().debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray().length);
    }

    @Test
    public void testDebounce_singleElementSurvives() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new long[] { 42L },
                createLongStream(42).debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray());
    }

    @Test
    public void testDebounce_coldStreamEmitsOnlyLastElement() {
        // A cold in-memory stream yields all elements with ~0 inter-arrival gap, so every element
        // except the last is superseded within the quiet window; only the final element survives.
        org.junit.jupiter.api.Assertions.assertArrayEquals(new long[] { 5L },
                createLongStream(1, 2, 3, 4, 5).debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray());
    }

    @Test
    public void testDebounce_slowSourceAllSurviveWhenGapAtLeastDuration() {
        // delay() makes each element arrive >= 60ms after the previous; with a 20ms quiet window
        // every element clears the window and survives.
        org.junit.jupiter.api.Assertions.assertArrayEquals(new long[] { 1L, 2L, 3L },
                createLongStream(1, 2, 3).delay(com.landawn.abacus.util.Duration.ofMillis(60))
                        .debounce(com.landawn.abacus.util.Duration.ofMillis(20))
                        .toArray());
    }

    @Test
    public void testDebounce_invalidDurationThrows() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createLongStream(1, 2, 3).debounce((com.landawn.abacus.util.Duration) null).toArray());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createLongStream(1, 2, 3).debounce(com.landawn.abacus.util.Duration.ofMillis(0)).toArray());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createLongStream(1, 2, 3).debounce(com.landawn.abacus.util.Duration.ofMillis(-100)).toArray());
    }

    // ---- perf review 2026-09-26 G085 begin ----
    // G085-01: rotated() nextX()/toArray() replaced the per-element modulo with a conditional subtraction and two bulk copies.
    @Test
    public void testRotated_nextAndToArrayMatchModuloOracle() {
        final int[] distances = { 0, 1, 2, 3, 5, 7, 8, 13, -1, -2, -3, -7, -8, -13, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE + 1 };

        for (int len = 0; len <= 8; len++) {
            final int from = 2;
            final long[] backing = new long[len + 5];

            for (int i = 0; i < backing.length; i++) {
                backing[i] = i * 10_000_000_000L - 7;
            }

            for (final int distance : distances) {
                final long[] expected = new long[len];

                for (int i = 0; i < len; i++) {
                    expected[i] = backing[from + (int) Math.floorMod((long) i - distance, (long) len)];
                }

                for (int source = 0; source < 2; source++) {
                    final String msg = "len=" + len + ", distance=" + distance + ", source=" + source;
                    final long[] copy = Arrays.copyOfRange(backing, from, from + len);

                    // full toArray()
                    assertArrayEquals(expected,
                            (source == 0 ? LongStream.of(backing, from, from + len) : LongStream.of(LongIterator.of(copy))).rotated(distance).toArray(), msg);

                    // next() for every element, then partial consumption followed by toArray() / advance() followed by toArray()
                    for (int k = 0; k <= len + 1; k++) {
                        final LongIteratorEx byNext = (source == 0 ? LongStream.of(backing, from, from + len) : LongStream.of(LongIterator.of(copy)))
                                .rotated(distance)
                                .iteratorEx();

                        for (int j = 0; j < Math.min(k, len); j++) {
                            assertEquals(expected[j], byNext.nextLong(), msg + ", k=" + k + ", j=" + j);
                        }

                        assertArrayEquals(Arrays.copyOfRange(expected, Math.min(k, len), len), byNext.toArray(), msg + ", k=" + k);
                        org.junit.jupiter.api.Assertions.assertFalse(byNext.hasNext(), msg);

                        final LongIteratorEx byAdvance = (source == 0 ? LongStream.of(backing, from, from + len) : LongStream.of(LongIterator.of(copy)))
                                .rotated(distance)
                                .iteratorEx();
                        byAdvance.advance(k);
                        assertArrayEquals(Arrays.copyOfRange(expected, Math.min(k, len), len), byAdvance.toArray(), msg + ", advance=" + k);
                    }
                }
            }
        }
    }
    // ---- perf review 2026-09-26 G085 end ----

    // ---- deep review 2026-11-02b G091 begin ----
    private static LongList drainG091(final LongIterator iter) {
        final LongList result = new LongList();

        while (iter.hasNext()) {
            result.add(iter.nextLong());
        }

        return result;
    }

    private static String outcomeG091(final java.util.function.Supplier<LongList> action) {
        try {
            return "OK " + action.get();
        } catch (final RuntimeException e) {
            return "EX " + e.getClass().getName();
        }
    }

    private static LongIterator brokenSourceOpG091(final int op) {
        final LongIterator failingSource = new LongIterator() {
            private int cnt = 0;

            @Override
            public boolean hasNext() {
                if (cnt >= 2) {
                    throw new IllegalStateException("source failure");
                }

                return true;
            }

            @Override
            public long nextLong() {
                return cnt++;
            }
        };

        final LongStream stream = LongStream.of(failingSource);

        return (op == 0 ? stream.reversed() : op == 1 ? stream.reverseSorted() : stream.rotated(1)).iteratorEx();
    }

    // G091-03: reversed()/rotated()/reverseSorted() iterators build toList() (used by toLongList()) from an exactly sized
    // copy; pin it against the element-by-element walk for empty/single/partially consumed/sub-range/iterator/parallel sources.
    @Test
    public void testReversedRotatedReverseSorted_toLongList_r116() {
        assertEquals(LongList.of(5, 4, 3, 2, 1), LongStream.of(1, 2, 3, 4, 5).reversed().toLongList());
        assertEquals(LongList.of(4, 5, 1, 2, 3), LongStream.of(1, 2, 3, 4, 5).rotated(2).toLongList());
        assertEquals(LongList.of(2, 3, 4, 5, 1), LongStream.of(1, 2, 3, 4, 5).rotated(-1).toLongList());
        assertEquals(LongList.of(3, 2, 1), LongStream.of(3, 1, 2).reverseSorted().toLongList());
        assertTrue(LongStream.empty().reversed().toLongList().isEmpty());
        assertTrue(LongStream.empty().rotated(3).toLongList().isEmpty());
        assertTrue(LongStream.empty().reverseSorted().toLongList().isEmpty());

        final long[] source = { 3, 1, 2 };
        final LongList reversed = LongStream.of(source).reversed().toLongList();
        reversed.set(0, 100);
        reversed.add(7);
        final LongList rotated = LongStream.of(source).rotated(1).toLongList();
        rotated.set(0, 100);
        final LongList reverseSorted = LongStream.of(source).reverseSorted().toLongList();
        reverseSorted.set(0, 100);
        assertArrayEquals(new long[] { 3, 1, 2 }, source);
        assertEquals(LongList.of(100, 1, 3, 7), reversed);

        final int[] distances = { Integer.MIN_VALUE, -7, -1, 0, 1, 2, 6, Integer.MAX_VALUE };
        final List<java.util.function.UnaryOperator<LongStream>> ops = new ArrayList<>();
        ops.add(LongStream::reversed);
        ops.add(LongStream::reverseSorted);

        for (final int distance : distances) {
            ops.add(s -> s.rotated(distance));
        }

        for (int len = 0; len <= 6; len++) {
            final int n = len;
            final long[] padded = new long[n + 2];

            for (int i = 0; i < padded.length; i++) {
                padded[i] = (i * 5L) % 7 - 3;
            }

            final long[] a = Arrays.copyOfRange(padded, 1, 1 + n);
            final List<java.util.function.Supplier<LongStream>> sources = List.of(() -> LongStream.of(a.clone()), () -> LongStream.of(padded, 1, 1 + n),
                    () -> LongStream.of(LongList.of(a.clone()).iterator()), () -> LongStream.of(a.clone()).parallel(2));

            for (final java.util.function.Supplier<LongStream> src : sources) {
                for (final java.util.function.UnaryOperator<LongStream> op : ops) {
                    assertEquals(drainG091(op.apply(src.get()).iteratorEx()), op.apply(src.get()).toLongList());

                    for (int consumed = 0; consumed <= n + 1; consumed++) {
                        final LongIterator expectedIter = op.apply(src.get()).iteratorEx();
                        final LongIterator iter = op.apply(src.get()).iteratorEx();

                        for (int i = 0; i < consumed && iter.hasNext(); i++) {
                            assertEquals(expectedIter.nextLong(), iter.nextLong());
                        }

                        final LongList rest = iter.toList();
                        assertEquals(drainG091(expectedIter), rest);
                        assertFalse(iter.hasNext());
                        assertTrue(iter.toList().isEmpty());
                        rest.add(42);
                        assertEquals(42, rest.get(rest.size() - 1));
                    }
                }
            }
        }
    }

    // G091-03: after a failed materialization, toList() must keep behaving like the element-by-element walk on every retry.
    @Test
    public void testReversedRotatedReverseSorted_toListRetryAfterFailure_r116() {
        for (int op = 0; op < 3; op++) {
            final LongIterator viaToList = brokenSourceOpG091(op);
            final LongIterator viaWalk = brokenSourceOpG091(op);

            assertEquals("EX java.lang.IllegalStateException", outcomeG091(viaToList::toList));
            assertEquals("EX java.lang.IllegalStateException", outcomeG091(() -> drainG091(viaWalk)));

            for (int retry = 0; retry < 3; retry++) {
                assertEquals(outcomeG091(() -> drainG091(viaWalk)), outcomeG091(viaToList::toList), "op=" + op + ", retry=" + retry);
            }
        }
    }

    // G091-04 (perf pin, port of G090-01): sorted()/shuffled(Random) results read through toArray() - empty, single and
    // several elements; array, iterator, mapped and parallel sources; and the reversed()/skip()/limit() stages after them.
    @Test
    public void testSortedShuffledToArray_sourcesAndSizes_g091b() {
        final long[][] inputs = { {}, { 7 }, { 3, -1, 2, -1, 9, 0 }, { 5, 4, 3, 2, 1, 0, -1, -2, -3, -4, -5, 12, Long.MIN_VALUE, Long.MAX_VALUE } };

        for (final long[] a : inputs) {
            final long[] expected = a.clone();
            Arrays.sort(expected);
            final long[] descending = new long[expected.length];

            for (int i = 0; i < expected.length; i++) {
                descending[i] = expected[expected.length - 1 - i];
            }

            final int k = Math.min(2, a.length);
            final long[] original = a.clone();

            assertArrayEquals(expected, LongStream.of(a).sorted().toArray());
            assertArrayEquals(original, a);
            assertArrayEquals(expected, LongStream.of(LongIterator.of(a.clone())).sorted().toArray());
            assertArrayEquals(expected, LongStream.of(a.clone()).map(x -> x).sorted().toArray());
            assertArrayEquals(expected, LongStream.of(a.clone()).parallel(2).sorted().toArray());
            assertArrayEquals(descending, LongStream.of(a.clone()).map(x -> x).sorted().reversed().toArray());
            assertEquals(LongList.of(descending), LongStream.of(a.clone()).map(x -> x).sorted().reversed().toLongList());
            assertArrayEquals(Arrays.copyOfRange(expected, k, expected.length), LongStream.of(a.clone()).sorted().skip(2).toArray());
            assertArrayEquals(Arrays.copyOf(expected, k), LongStream.of(a.clone()).sorted().limit(2).toArray());

            final long[] shuffledExpected = a.clone();
            com.landawn.abacus.util.N.shuffle(shuffledExpected, new Random(42));
            assertArrayEquals(shuffledExpected, LongStream.of(a.clone()).shuffled(new Random(42)).toArray());
            assertArrayEquals(shuffledExpected, LongStream.of(LongIterator.of(a.clone())).shuffled(new Random(42)).toArray());
        }
    }

    // G091-04 (perf pin): toArray() on a partially consumed sorted() iterator returns exactly the remaining elements and
    // exhausts the iterator; an exhausted or empty one returns an empty array.
    @Test
    public void testSortedIterator_toArrayAfterPartialConsumption_g091b() {
        final LongIterator iter = LongStream.of(5, 3, 9, 1, 7).map(x -> x).sorted().iteratorEx();
        assertEquals(1L, iter.nextLong());
        assertTrue(iter.hasNext());
        assertEquals(3L, iter.nextLong());
        assertArrayEquals(new long[] { 5, 7, 9 }, iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toArray().length);
        assertThrows(java.util.NoSuchElementException.class, iter::nextLong);

        final LongIterator emptyIter = LongStream.of(LongIterator.of(new long[0])).sorted().iteratorEx();
        assertEquals(0, emptyIter.toArray().length);
        assertFalse(emptyIter.hasNext());
    }

    // G091-04 (perf pin): sorted() stays lazy, and a failure while loading its snapshot is rethrown as the same instance by
    // every later access (toArray() included) without reading the source again.
    @Test
    public void testSortedIterator_loadFailureRethrownByEveryAccess_g091b() {
        final int[] calls = { 0 };
        final LongIterator iter = LongStream.of(1, 2, 3).map(x -> {
            calls[0]++;

            if (x == 2) {
                throw new IllegalStateException("load failed");
            }

            return x;
        }).sorted().iteratorEx();

        assertEquals(0, calls[0]);

        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals("load failed", first.getMessage());
        org.junit.jupiter.api.Assertions.assertSame(first, assertThrows(IllegalStateException.class, iter::toArray));
        org.junit.jupiter.api.Assertions.assertSame(first, assertThrows(IllegalStateException.class, iter::hasNext));
        org.junit.jupiter.api.Assertions.assertSame(first, assertThrows(IllegalStateException.class, iter::nextLong));
        assertEquals(2, calls[0]);
    }

    // G091-04 (perf pin): the snapshot is loaded once on the terminal toArray() and the source's close handler runs once.
    @Test
    public void testSortedToArray_loadsOnceAndClosesSourceOnce_g091b() {
        final int[] closed = { 0 };
        final int[] calls = { 0 };
        final LongStream sorted = LongStream.of(3, 1, 2).map(x -> {
            calls[0]++;
            return x;
        }).onClose(() -> closed[0]++).sorted();

        assertEquals(0, calls[0]);
        assertArrayEquals(new long[] { 1, 2, 3 }, sorted.toArray());
        assertEquals(3, calls[0]);
        assertEquals(1, closed[0]);
    }
    // ---- deep review 2026-11-02b G091 end ----

    private static long[] sorted2(final LongStream s) {
        final long[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    @Test
    public void testRateLimitedAndDelayParallel() {
        assertArrayEquals(new long[] { 1, 2, 3 }, sorted2(LongStream.of(1, 2, 3).parallel().rateLimited(RateLimiter.create(100000))));
        final LongStream delayed = LongStream.of(1, 2, 3).parallel().delay(java.time.Duration.ofMillis(1));
        assertTrue(delayed.isParallel());
        assertArrayEquals(new long[] { 1, 2, 3 }, sorted2(delayed));
    }

    @Test
    public void testDebounceEmptyNext() {
        final LongIterator iter = LongStream.empty().debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).iterator();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextLong);
    }

    @Test
    public void testMapMultiMapperThrows() {
        final LongIterator iter = LongStream.of(1, 2, 3).mapMulti((x, c) -> {
            c.accept(x);
            if (x == 2) {
                throw new IllegalStateException("mapFail");
            }
        }).iterator();
        assertEquals(1L, iter.nextLong());
        assertThrows(IllegalStateException.class, iter::hasNext);
    }

    @Test
    public void testMapMultiLargeExpansionResetsBuffer() {
        final long count = LongStream.of(1, 2).mapMulti((x, c) -> {
            final int n = x == 1 ? 10241 : 2;
            for (int i = 0; i < n; i++) {
                c.accept(x);
            }
        }).count();
        assertEquals(10243L, count);
    }

    @Test
    public void testMergeWithParallel() {
        final LongStream merged = LongStream.of(1, 3, 5)
                .parallel()
                .mergeWith(LongStream.of(2, 4), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
        assertTrue(merged.isParallel());
        assertArrayEquals(new long[] { 1, 2, 3, 4, 5 }, sorted2(merged));
    }

    @Test
    public void testPercentilesParallelUnsorted() {
        final Optional<Map<Percentage, Long>> p = LongStream.of(5, 1, 4, 2, 3).parallel().percentiles();
        assertTrue(p.isPresent());
        assertEquals(LongStream.of(1, 2, 3, 4, 5).percentiles().get(), p.get());

        final Pair<LongSummaryStatistics, Optional<Map<Percentage, Long>>> sp = LongStream.of(5, 1, 4, 2, 3).parallel().summaryStatisticsAndPercentiles();
        assertEquals(5, sp.left().getCount());
        assertEquals(15, sp.left().getSum());
        assertEquals(p.get(), sp.right().get());
    }

    @Test
    public void testCycledRoundsEndsOnFinalElement() {
        final LongIterator iter = LongStream.of(LongIterator.of(10L, 20L)).cycled(2).iterator();

        assertEquals(10L, iter.nextLong());
        assertEquals(20L, iter.nextLong());
        assertEquals(10L, iter.nextLong());
        assertEquals(20L, iter.nextLong());

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextLong);

        final LongIterator emptyIter = LongStream.of(LongIterator.of(new long[0])).cycled(3).iterator();
        assertFalse(emptyIter.hasNext());
    }

    @Test
    public void testSetOpsCloseStreamOnFailingCollection() {
        final RuntimeException boom = new RuntimeException("collection boom");
        final java.util.Collection<Long> failing = new java.util.AbstractCollection<>() {
            @Override
            public java.util.Iterator<Long> iterator() {
                throw boom;
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final java.util.concurrent.atomic.AtomicBoolean closed1 = new java.util.concurrent.atomic.AtomicBoolean();
        final LongStream s1 = createLongStream(10L, 20L).onClose(() -> closed1.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s1.intersection(failing)));
        assertTrue(closed1.get());
        assertTrue(s1.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean closed2 = new java.util.concurrent.atomic.AtomicBoolean();
        final LongStream s2 = createLongStream(10L, 20L).onClose(() -> closed2.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s2.difference(failing)));
        assertTrue(closed2.get());
        assertTrue(s2.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean closed3 = new java.util.concurrent.atomic.AtomicBoolean();
        final LongStream s3 = createLongStream(10L, 20L).onClose(() -> closed3.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s3.symmetricDifference(failing)));
        assertTrue(closed3.get());
        assertTrue(s3.isClosed());
    }

    @Test
    public void testWave6DelayZeroRotatedZeroSymmetricDifferenceAndMapMultiMidIterationClose() {
        try (LongStream s = createLongStream(1L, 2L, 3L)) {
            org.junit.jupiter.api.Assertions.assertSame(s, s.delay(java.time.Duration.ZERO));
            org.junit.jupiter.api.Assertions.assertSame(s, s.rotated(0));
        }

        final List<Long> right = Arrays.asList(2L, null, 4L);
        final java.util.concurrent.atomic.AtomicBoolean parentClosed = new java.util.concurrent.atomic.AtomicBoolean(false);
        try (LongStream sym = createLongStream(1L, 2L, 0L).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final LongIteratorEx it = sym.iteratorEx();
            assertEquals(1L, it.nextLong());
            assertEquals(0L, it.nextLong());
            assertFalse(parentClosed.get());
            assertEquals(0L, it.nextLong());
            assertEquals(4L, it.nextLong());
            assertFalse(it.hasNext());
        }
        assertTrue(parentClosed.get());

        // mapMulti mid-iteration close clears buffered elements and halts upstream pulls
        final java.util.concurrent.atomic.AtomicInteger upstreamPulls = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicBoolean mapMultiParentClosed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final LongStream upstream = LongStream.of(new com.landawn.abacus.util.LongIterator() {
            @Override
            public boolean hasNext() {
                return upstreamPulls.get() < 5;
            }

            @Override
            public long nextLong() {
                return upstreamPulls.incrementAndGet();
            }
        }).onClose(() -> mapMultiParentClosed.set(true));

        final LongStream mapped = upstream.mapMulti((v, c) -> {
            c.accept(v);
            c.accept(v + 10L);
            c.accept(v + 20L);
        });
        final LongIteratorEx iter = mapped.iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(1L, iter.nextLong());
        assertEquals(1, upstreamPulls.get());

        mapped.close();
        assertTrue(mapMultiParentClosed.get());
        assertFalse(iter.hasNext());
        assertThrows(java.util.NoSuchElementException.class, iter::nextLong);
        assertEquals(1, upstreamPulls.get());
    }

    @Test
    public void testEmptyVarargsPrependAppendAndLongCountMapSetOps() {
        final LongStream sorted = createLongStream(1L, 2L, 3L).sorted();
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.prepend());
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.prepend((long[]) null));
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.append());
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.append((long[]) null));
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.appendIfEmpty());
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.appendIfEmpty((long[]) null));
        org.junit.jupiter.api.Assertions.assertSame(sorted, sorted.sorted());
        assertArrayEquals(new long[] { 1L, 2L, 3L }, sorted.toArray());

        try (LongStream par = createLongStream(1L, 2L).parallel(2)) {
            org.junit.jupiter.api.Assertions.assertSame(par, par.prepend());
            org.junit.jupiter.api.Assertions.assertSame(par, par.append());
            org.junit.jupiter.api.Assertions.assertSame(par, par.appendIfEmpty());
            assertTrue(par.isParallel());
        }

        final LongStream closed = createLongStream(1L);
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.prepend());
        assertThrows(IllegalStateException.class, () -> closed.append());
        assertThrows(IllegalStateException.class, () -> closed.appendIfEmpty());

        final LongStream diffSorted = createLongStream(1L, 2L, 3L).sorted().difference(Arrays.asList(null, "str", 1, 1.0));
        org.junit.jupiter.api.Assertions.assertSame(diffSorted, diffSorted.sorted());
        assertArrayEquals(new long[] { 1L, 2L, 3L }, diffSorted.toArray());

        final java.util.concurrent.atomic.AtomicInteger drained = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(0, createLongStream(1L, 2L).peek(v -> drained.incrementAndGet()).intersection(Arrays.asList(null, "str", 1, 1.0)).toArray().length);
        assertEquals(2, drained.get());

        final com.landawn.abacus.util.Multiset<Long> ms = new com.landawn.abacus.util.Multiset<>(LinkedHashMap.class);
        ms.add(0L, 2);
        ms.add(Long.MIN_VALUE, 1);
        ms.add(null, 1);
        for (int i = 1; i <= 400; i++) {
            ms.add(i * 1_000_000_007L, 1);
        }

        assertArrayEquals(new long[] { 0L, Long.MIN_VALUE, 0L, 200L * 1_000_000_007L },
                createLongStream(0L, 7L, Long.MIN_VALUE, 0L, 0L, 200L * 1_000_000_007L).intersection(ms).toArray());
        assertArrayEquals(new long[] { 7L, 0L }, createLongStream(0L, 7L, Long.MIN_VALUE, 0L, 0L, 200L * 1_000_000_007L).difference(ms).toArray());

        final com.landawn.abacus.util.Multiset<Long> symMs = new com.landawn.abacus.util.Multiset<>(LinkedHashMap.class);
        symMs.add(0L, 2);
        symMs.add(null, 1);
        symMs.add(Long.MAX_VALUE, 1);
        assertArrayEquals(new long[] { -5L, 0L, 0L, Long.MAX_VALUE }, createLongStream(0L, -5L).symmetricDifference(symMs).toArray());
    }
}
