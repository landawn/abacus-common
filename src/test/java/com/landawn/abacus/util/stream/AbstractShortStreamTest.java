package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.IndexedShort;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.RateLimiter;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.ShortSummaryStatistics;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalShort;

public class AbstractShortStreamTest extends TestBase {

    @Test
    public void testScanInitializesOnlyAfterSuccessfulSourceRead() {
        final IllegalStateException failure = new IllegalStateException("first read failed");
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger accumulatorCalls = new java.util.concurrent.atomic.AtomicInteger();

        try (ShortStream stream = ShortStream.of(new short[] { 1, 2, 3 }).map(value -> {
            if (attempts.getAndIncrement() == 0) {
                throw failure;
            }
            return value;
        }).scan((left, right) -> {
            accumulatorCalls.incrementAndGet();
            return (short) (left + right);
        })) {
            final com.landawn.abacus.util.ShortIterator iter = stream.iterator();
            org.junit.jupiter.api.Assertions.assertSame(failure, org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, iter::nextShort));
            org.junit.jupiter.api.Assertions.assertEquals((short) 2, iter.nextShort());
            org.junit.jupiter.api.Assertions.assertEquals(0, accumulatorCalls.get());
            org.junit.jupiter.api.Assertions.assertEquals((short) 5, iter.nextShort());
            org.junit.jupiter.api.Assertions.assertEquals(1, accumulatorCalls.get());
            org.junit.jupiter.api.Assertions.assertFalse(iter.hasNext());
        }
    }

    private ShortStream stream;
    private ShortStream stream2;

    @BeforeEach
    public void setUp() {
        stream = createShortStream(new short[] { 1, 2, 3, 4, 5 });
        stream2 = createShortStream(new short[] { 1, 2, 3, 4, 5 });
    }

    protected ShortStream createShortStream(short... elements) {
        return ShortStream.of(elements).map(e -> (short) (e + 0));
    }

    @Test
    public void testRateLimited() {
        RateLimiter rateLimiter = RateLimiter.create(10.0);
        ShortStream limitedStream = stream.rateLimited(rateLimiter);
        assertNotNull(limitedStream);

        assertThrows(IllegalArgumentException.class, () -> stream.rateLimited(null));
    }

    @Test
    public void testDelay() {
        Duration delay = Duration.ofMillis(10);
        ShortStream delayedStream = stream.delay(delay);
        assertNotNull(delayedStream);

        long startTime = System.currentTimeMillis();
        delayedStream.forEach(v -> {
        });
        long endTime = System.currentTimeMillis();
        assertTrue(endTime - startTime >= 40);

        assertThrows(IllegalArgumentException.class, () -> stream2.delay((Duration) null));
    }

    @Test
    public void testSkipUntil() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).skipUntil(v -> v > 3);
        assertArrayEquals(new short[] { 4, 5 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).skipUntil(v -> v > 10);
        assertArrayEquals(new short[] {}, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).skipUntil(v -> v >= 1);
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());
    }

    @Test
    public void testDistinct() {
        ShortStream result = createShortStream(new short[] { 1, 2, 2, 3, 3, 3, 4 }).distinct();
        assertArrayEquals(new short[] { 1, 2, 3, 4 }, result.toArray());

        result = createShortStream(new short[] {}).distinct();
        assertArrayEquals(new short[] {}, result.toArray());

        result = createShortStream(new short[] { 5 }).distinct();
        assertArrayEquals(new short[] { 5 }, result.toArray());
    }

    @Test
    public void testFlatmap() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).flatMapArray(v -> new short[] { v, (short) (v * 10) });
        assertArrayEquals(new short[] { 1, 10, 2, 20, 3, 30 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).flatMapArray(v -> new short[] {});
        assertArrayEquals(new short[] {}, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).flatMapArray(v -> v == 2 ? new short[] {} : new short[] { v });
        assertArrayEquals(new short[] { 1, 3 }, result.toArray());
    }

    @Test
    public void testFlatmapToObj() {
        Stream<String> result = createShortStream(new short[] { 1, 2, 3 }).flatmapToObj(v -> Arrays.asList(String.valueOf(v), String.valueOf(v * 10)));
        assertArrayEquals(new String[] { "1", "10", "2", "20", "3", "30" }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).flatmapToObj(v -> Collections.emptyList());
        assertArrayEquals(new String[] {}, result.toArray());
    }

    @Test
    public void testFlattMapToObj() {
        Stream<String> result = createShortStream(new short[] { 1, 2, 3 }).flatMapArrayToObj(v -> new String[] { String.valueOf(v), String.valueOf(v * 10) });
        assertArrayEquals(new String[] { "1", "10", "2", "20", "3", "30" }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).flatMapArrayToObj(v -> new String[] {});
        assertArrayEquals(new String[] {}, result.toArray());
    }

    @Test
    public void testMapPartial() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 })
                .mapPartial(v -> v % 2 == 0 ? OptionalShort.of((short) (v * 2)) : OptionalShort.empty());
        assertArrayEquals(new short[] { 4, 8 }, result.toArray());

        result = createShortStream(new short[] { 1, 3, 5 }).mapPartial(v -> OptionalShort.empty());
        assertArrayEquals(new short[] {}, result.toArray());

        result = createShortStream(new short[] { 2, 4, 6 }).mapPartial(v -> OptionalShort.of(v));
        assertArrayEquals(new short[] { 2, 4, 6 }, result.toArray());
    }

    @Test
    public void testRangeMap() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 10, 11, 20 }).rangeMap((a, b) -> Math.abs(b - a) <= 1,
                (first, last) -> (short) (first + last));
        assertArrayEquals(new short[] { 3, 6, 21, 40 }, result.toArray());

        result = createShortStream(new short[] { 1, 5, 10 }).rangeMap((a, b) -> false, (first, last) -> (short) (first * 2));
        assertArrayEquals(new short[] { 2, 10, 20 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3, 4 }).rangeMap((a, b) -> true, (first, last) -> last);
        assertArrayEquals(new short[] { 4 }, result.toArray());
    }

    @Test
    public void testRangeMapToObj() {
        Stream<String> result = createShortStream(new short[] { 1, 2, 3, 10, 11, 20 }).rangeMapToObj((a, b) -> Math.abs(b - a) <= 1,
                (first, last) -> first + "-" + last);
        assertArrayEquals(new String[] { "1-2", "3-3", "10-11", "20-20" }, result.toArray());

        result = createShortStream(new short[] {}).rangeMapToObj((a, b) -> true, (first, last) -> first + "-" + last);
        assertArrayEquals(new String[] {}, result.toArray());
    }

    @Test
    public void testCollapseBiPredicate() {
        Stream<ShortList> result = createShortStream(new short[] { 1, 2, 2, 3, 3, 3, 4 }).collapse((a, b) -> a == b);
        ShortList[] lists = result.toArray(ShortList[]::new);
        assertEquals(4, lists.length);
        assertArrayEquals(new short[] { 1 }, lists[0].toArray());
        assertArrayEquals(new short[] { 2, 2 }, lists[1].toArray());
        assertArrayEquals(new short[] { 3, 3, 3 }, lists[2].toArray());
        assertArrayEquals(new short[] { 4 }, lists[3].toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).collapse((a, b) -> false);
        lists = result.toArray(ShortList[]::new);
        assertEquals(3, lists.length);
        for (ShortList list : lists) {
            assertEquals(1, list.size());
        }
    }

    @Test
    public void testCollapseBiPredicateWithMerge() {
        ShortStream result = createShortStream(new short[] { 1, 2, 5, 6, 10 }).collapse((a, b) -> Math.abs(b - a) <= 1, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 3, 11, 10 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3, 4 }).collapse((a, b) -> true, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 10 }, result.toArray());
    }

    @Test
    public void testCollapseTriPredicate() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 10, 11, 12 }).collapse((first, last, next) -> next - first <= 3,
                (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 6, 33 }, result.toArray());

        result = createShortStream(new short[] { 1, 5, 10 }).collapse((first, last, next) -> false, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 1, 5, 10 }, result.toArray());
    }

    @Test
    public void testSkipWithAction() {
        List<Short> skipped = new ArrayList<>();
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).skip(3, v -> skipped.add(v));

        assertArrayEquals(new short[] { 4, 5 }, result.toArray());
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), skipped);

        skipped.clear();
        result = createShortStream(new short[] { 1, 2, 3 }).skip(0, v -> skipped.add(v));
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());
        assertTrue(skipped.isEmpty());

        skipped.clear();
        result = createShortStream(new short[] { 1, 2, 3 }).skip(5, v -> skipped.add(v));
        assertArrayEquals(new short[] {}, result.toArray());
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), skipped);
    }

    @Test
    public void testFilterWithAction() {
        List<Short> dropped = new ArrayList<>();
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).filter(v -> v % 2 == 0, v -> dropped.add(v));

        assertArrayEquals(new short[] { 2, 4 }, result.toArray());
        assertEquals(Arrays.asList((short) 1, (short) 3, (short) 5), dropped);

        dropped.clear();
        result = createShortStream(new short[] { 1, 3, 5 }).filter(v -> v % 2 == 0, v -> dropped.add(v));
        assertArrayEquals(new short[] {}, result.toArray());
        assertEquals(Arrays.asList((short) 1, (short) 3, (short) 5), dropped);
    }

    @Test
    public void testDropWhileWithAction() {
        List<Short> dropped = new ArrayList<>();
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).dropWhile(v -> v < 3, v -> dropped.add(v));

        assertArrayEquals(new short[] { 3, 4, 5 }, result.toArray());
        assertEquals(Arrays.asList((short) 1, (short) 2), dropped);

        dropped.clear();
        result = createShortStream(new short[] { 3, 4, 5 }).dropWhile(v -> v < 1, v -> dropped.add(v));
        assertArrayEquals(new short[] { 3, 4, 5 }, result.toArray());
        assertTrue(dropped.isEmpty());

        dropped.clear();
        result = createShortStream(new short[] { 1, 2, 3 }).dropWhile(v -> v < 10, v -> dropped.add(v));
        assertArrayEquals(new short[] {}, result.toArray());
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), dropped);
    }

    @Test
    public void testStep() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).step(1);
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3, 4, 5, 6 }).step(2);
        assertArrayEquals(new short[] { 1, 3, 5 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3, 4, 5, 6, 7 }).step(3);
        assertArrayEquals(new short[] { 1, 4, 7 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).step(5);
        assertArrayEquals(new short[] { 1 }, result.toArray());

        result = createShortStream(new short[] {}).step(2);
        assertArrayEquals(new short[] {}, result.toArray());

        assertThrows(IllegalArgumentException.class, () -> createShortStream(new short[] { 1, 2, 3 }).step(0));
        assertThrows(IllegalArgumentException.class, () -> createShortStream(new short[] { 1, 2, 3 }).step(-1));
    }

    @Test
    public void testArrayStepIteratorCountConsumes() {
        ShortIterator iter = ShortStream.of(new short[] { 1, 2, 3, 4, 5, 6 }).step(2).iterator();
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testScan() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4 }).scan((a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 1, 3, 6, 10 }, result.toArray());

        result = createShortStream(new short[] { 5 }).scan((a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 5 }, result.toArray());

        result = createShortStream(new short[] {}).scan((a, b) -> (short) (a + b));
        assertArrayEquals(new short[] {}, result.toArray());
    }

    @Test
    public void testScanWithInit() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4 }).scan((short) 10, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 11, 13, 16, 20 }, result.toArray());

        result = createShortStream(new short[] {}).scan((short) 10, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] {}, result.toArray());
    }

    @Test
    public void testScanWithInitIncluded() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).scan((short) 10, true, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 10, 11, 13, 16 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).scan((short) 10, false, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 11, 13, 16 }, result.toArray());

        result = createShortStream(new short[] {}).scan((short) 10, true, (a, b) -> (short) (a + b));
        assertArrayEquals(new short[] { 10 }, result.toArray());
    }

    @Test
    public void testTop() {
        ShortStream result = createShortStream(new short[] { 3, 1, 4, 1, 5, 9, 2, 6 }).top(3);
        short[] topElements = result.toArray();
        Arrays.sort(topElements);
        assertArrayEquals(new short[] { 5, 6, 9 }, topElements);

        result = createShortStream(new short[] { 1, 2, 3 }).top(5);
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());

        assertArrayEquals(new short[] {}, createShortStream(new short[] { 1, 2, 3 }).top(0).toArray());
    }

    @Test
    public void testIntersection() {
        Collection<Short> collection = Arrays.asList((short) 2, (short) 3, (short) 4, (short) 5, (short) 3);
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 2, 3 }).intersection(collection);
        assertArrayEquals(new short[] { 2, 3, 3 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).intersection(Collections.emptyList());
        assertArrayEquals(new short[] {}, result.toArray());

        collection = Arrays.asList((short) 6, (short) 7);
        result = createShortStream(new short[] { 1, 2, 3 }).intersection(collection);
        assertArrayEquals(new short[] {}, result.toArray());
    }

    @Test
    public void testDifference() {
        Collection<Short> collection = Arrays.asList((short) 2, (short) 3);
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 2 }).difference(collection);
        assertArrayEquals(new short[] { 1, 4, 2 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).difference(Collections.emptyList());
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());

        collection = Arrays.asList((short) 1, (short) 2, (short) 3, (short) 4, (short) 5);
        result = createShortStream(new short[] { 1, 2, 3 }).difference(collection);
        assertArrayEquals(new short[] {}, result.toArray());
    }

    @Test
    public void testSymmetricDifference() {
        Collection<Short> collection = Arrays.asList((short) 3, (short) 4, (short) 5);
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).symmetricDifference(collection);
        short[] resultArray = result.toArray();
        Arrays.sort(resultArray);
        assertArrayEquals(new short[] { 1, 2, 4, 5 }, resultArray);

        result = createShortStream(new short[] { 1, 2, 3 }).symmetricDifference(Collections.emptyList());
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());

        collection = Arrays.asList((short) 1, (short) 2, (short) 3);
        result = createShortStream(new short[] { 1, 2, 3 }).symmetricDifference(collection);
        assertArrayEquals(new short[] {}, result.toArray());
    }

    @Test
    public void testReversed() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).reversed();
        assertArrayEquals(new short[] { 5, 4, 3, 2, 1 }, result.toArray());

        result = createShortStream(new short[] {}).reversed();
        assertArrayEquals(new short[] {}, result.toArray());

        result = createShortStream(new short[] { 42 }).reversed();
        assertArrayEquals(new short[] { 42 }, result.toArray());
    }

    @Test
    public void testRotated() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).rotated(2);
        assertArrayEquals(new short[] { 4, 5, 1, 2, 3 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).rotated(-2);
        assertArrayEquals(new short[] { 3, 4, 5, 1, 2 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).rotated(5);
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).rotated(7);
        assertArrayEquals(new short[] { 3, 1, 2 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).rotated(0);
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());
    }

    @Test
    public void testShuffled() {
        Random rnd = new Random(42);
        short[] original = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        ShortStream result = createShortStream(original).shuffled(rnd);
        short[] shuffled = result.toArray();

        assertEquals(original.length, shuffled.length);
        Arrays.sort(shuffled);
        assertArrayEquals(original, shuffled);

        assertThrows(IllegalArgumentException.class, () -> createShortStream(new short[] { 1, 2, 3 }).shuffled(null));
    }

    @Test
    public void testSorted() {
        ShortStream result = createShortStream(new short[] { 3, 1, 4, 1, 5, 9, 2, 6 }).sorted();
        assertArrayEquals(new short[] { 1, 1, 2, 3, 4, 5, 6, 9 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).sorted();
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result.toArray());

        result = createShortStream(new short[] {}).sorted();
        assertArrayEquals(new short[] {}, result.toArray());
    }

    @Test
    public void testReverseSorted() {
        ShortStream result = createShortStream(new short[] { 3, 1, 4, 1, 5, 9, 2, 6 }).reverseSorted();
        assertArrayEquals(new short[] { 9, 6, 5, 4, 3, 2, 1, 1 }, result.toArray());

        result = createShortStream(new short[] { 5, 4, 3, 2, 1 }).reverseSorted();
        assertArrayEquals(new short[] { 5, 4, 3, 2, 1 }, result.toArray());

        result = createShortStream(new short[] { 42 }).reverseSorted();
        assertArrayEquals(new short[] { 42 }, result.toArray());
    }

    @Test
    public void testCycled() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).cycled().limit(10);
        assertArrayEquals(new short[] { 1, 2, 3, 1, 2, 3, 1, 2, 3, 1 }, result.toArray());

        result = createShortStream(new short[] {}).cycled().limit(5);
        assertArrayEquals(new short[] {}, result.toArray());
    }

    @Test
    public void testCycled_long() {
        ShortStream stream = ShortStream.of((short) 1, (short) 2);
        List<Short> result = stream.cycled(3).collect(ArrayList::new, (list, value) -> list.add(value));
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 1, (short) 2, (short) 1, (short) 2), result);
    }

    @Test
    public void testCycledWithRounds() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).cycled(0);
        assertArrayEquals(new short[] {}, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).cycled(1);
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).cycled(3);
        assertArrayEquals(new short[] { 1, 2, 3, 1, 2, 3, 1, 2, 3 }, result.toArray());

        result = createShortStream(new short[] {}).cycled(5);
        assertArrayEquals(new short[] {}, result.toArray());

        assertThrows(IllegalArgumentException.class, () -> createShortStream(new short[] { 1, 2, 3 }).cycled(-1));
    }

    @Test
    public void testIndexed() {
        Stream<IndexedShort> result = createShortStream(new short[] { 10, 20, 30 }).indexed();
        IndexedShort[] indexed = result.toArray(IndexedShort[]::new);

        assertEquals(3, indexed.length);
        assertEquals(10, indexed[0].value());
        assertEquals(0, indexed[0].index());
        assertEquals(20, indexed[1].value());
        assertEquals(1, indexed[1].index());
        assertEquals(30, indexed[2].value());
        assertEquals(2, indexed[2].index());

        result = createShortStream(new short[] {}).indexed();
        assertEquals(0, result.count());
    }

    @Test
    public void testBoxed() {
        Stream<Short> result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).boxed();
        Short[] boxed = result.toArray(Short[]::new);
        assertArrayEquals(new Short[] { 1, 2, 3, 4, 5 }, boxed);

        result = createShortStream(new short[] {}).boxed();
        assertEquals(0, result.count());
    }

    @Test
    public void testPrependAppend_Stream_Parallel() {
        short[] result = createShortStream((short) 3, (short) 4).parallel()
                .prepend(ShortStream.of((short) 1, (short) 2))
                .append(ShortStream.of((short) 5))
                .toArray();
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result);
    }

    @Test
    public void testPrepend() {
        ShortStream result = createShortStream(new short[] { 3, 4, 5 }).prepend((short) 1, (short) 2);
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).prepend(new short[] {});
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());

        result = createShortStream(new short[] {}).prepend((short) 1, (short) 2);
        assertArrayEquals(new short[] { 1, 2 }, result.toArray());
    }

    @Test
    public void testPrependStream() {
        ShortStream toAdd = createShortStream(new short[] { 1, 2 });
        ShortStream result = createShortStream(new short[] { 3, 4, 5 }).prepend(toAdd);
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result.toArray());
    }

    @Test
    public void testPrependOptional() {
        OptionalShort op = OptionalShort.of((short) 1);
        ShortStream result = createShortStream(new short[] { 2, 3, 4 }).prepend(op);
        assertArrayEquals(new short[] { 1, 2, 3, 4 }, result.toArray());

        op = OptionalShort.empty();
        result = createShortStream(new short[] { 2, 3, 4 }).prepend(op);
        assertArrayEquals(new short[] { 2, 3, 4 }, result.toArray());
    }

    @Test
    public void testAppend() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).append((short) 4, (short) 5);
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result.toArray());

        result = createShortStream(new short[] { 1, 2, 3 }).append(new short[] {});
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());

        result = createShortStream(new short[] {}).append((short) 1, (short) 2);
        assertArrayEquals(new short[] { 1, 2 }, result.toArray());
    }

    @Test
    public void testAppendStream() {
        ShortStream toAdd = createShortStream(new short[] { 4, 5 });
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).append(toAdd);
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5 }, result.toArray());
    }

    @Test
    public void testAppendOptional() {
        OptionalShort op = OptionalShort.of((short) 4);
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).append(op);
        assertArrayEquals(new short[] { 1, 2, 3, 4 }, result.toArray());

        op = OptionalShort.empty();
        result = createShortStream(new short[] { 1, 2, 3 }).append(op);
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());
    }

    @Test
    public void testAppendIfEmpty() {
        ShortStream result = createShortStream(new short[] { 1, 2, 3 }).appendIfEmpty((short) 4, (short) 5);
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());

        result = createShortStream(new short[] {}).appendIfEmpty((short) 4, (short) 5);
        assertArrayEquals(new short[] { 4, 5 }, result.toArray());
    }

    @Test
    public void testMergeWith() {
        ShortStream a = createShortStream(new short[] { 1, 3, 5 });
        ShortStream b = createShortStream(new short[] { 2, 4, 6 });
        ShortStream result = a.mergeWith(b, (x, y) -> x < y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
        assertArrayEquals(new short[] { 1, 2, 3, 4, 5, 6 }, result.toArray());

        a = createShortStream(new short[] {});
        b = createShortStream(new short[] { 1, 2, 3 });
        result = a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST);
        assertArrayEquals(new short[] { 1, 2, 3 }, result.toArray());
    }

    @Test
    public void testZipWith() {
        ShortStream a = createShortStream(new short[] { 1, 2, 3 });
        ShortStream b = createShortStream(new short[] { 4, 5, 6 });
        ShortStream result = a.zipWith(b, (x, y) -> (short) (x + y));
        assertArrayEquals(new short[] { 5, 7, 9 }, result.toArray());

        a = createShortStream(new short[] { 1, 2, 3, 4 });
        b = createShortStream(new short[] { 5, 6 });
        result = a.zipWith(b, (x, y) -> (short) (x + y));
        assertArrayEquals(new short[] { 6, 8 }, result.toArray());
    }

    @Test
    public void testZipWithThree() {
        ShortStream a = createShortStream(new short[] { 1, 2, 3 });
        ShortStream b = createShortStream(new short[] { 4, 5, 6 });
        ShortStream c = createShortStream(new short[] { 7, 8, 9 });
        ShortStream result = a.zipWith(b, c, (x, y, z) -> (short) (x + y + z));
        assertArrayEquals(new short[] { 12, 15, 18 }, result.toArray());

        a = createShortStream(new short[] { 1, 2 });
        b = createShortStream(new short[] { 3, 4, 5 });
        c = createShortStream(new short[] { 6 });
        result = a.zipWith(b, c, (x, y, z) -> (short) (x + y + z));
        assertArrayEquals(new short[] { 10 }, result.toArray());
    }

    @Test
    public void testZipWithDefaults() {
        ShortStream a = createShortStream(new short[] { 1, 2 });
        ShortStream b = createShortStream(new short[] { 3, 4, 5, 6 });
        ShortStream result = a.zipWith(b, (short) 10, (short) 20, (x, y) -> (short) (x + y));
        assertArrayEquals(new short[] { 4, 6, 15, 16 }, result.toArray());
    }

    @Test
    public void testZipWithThreeDefaults() {
        ShortStream a = createShortStream(new short[] { 1 });
        ShortStream b = createShortStream(new short[] { 2, 3 });
        ShortStream c = createShortStream(new short[] { 4, 5, 6 });
        ShortStream result = a.zipWith(b, c, (short) 10, (short) 20, (short) 30, (x, y, z) -> (short) (x + y + z));
        assertArrayEquals(new short[] { 7, 18, 36 }, result.toArray());
    }

    @Test
    public void testToMapWithSupplier() {
        Map<String, Integer> map = createShortStream(new short[] { 1, 2, 3 }).toMap(v -> "key" + v, v -> (int) v, Suppliers.ofLinkedHashMap());

        assertEquals(3, map.size());
        assertEquals(LinkedHashMap.class, map.getClass());
        assertEquals(1, map.get("key1"));
        assertEquals(2, map.get("key2"));
        assertEquals(3, map.get("key3"));
    }

    @Test
    public void testToMapWithMergeFunction() {
        Map<String, Integer> map = createShortStream(new short[] { 1, 2, 1, 3, 2 }).toMap(v -> "key" + v, v -> 1, Integer::sum);

        assertEquals(3, map.size());
        assertEquals(2, map.get("key1"));
        assertEquals(2, map.get("key2"));
        assertEquals(1, map.get("key3"));
    }

    @Test
    public void testToMapWithMergeFunctionAndSupplier() {
        TreeMap<String, Integer> map = createShortStream(new short[] { 1, 2, 1, 3, 2 }).toMap(v -> "key" + v, v -> 1, Integer::sum, TreeMap::new);

        assertEquals(3, map.size());
        assertEquals(TreeMap.class, map.getClass());
        assertEquals(2, map.get("key1"));
        assertEquals(2, map.get("key2"));
        assertEquals(1, map.get("key3"));
    }

    @Test
    public void testToMap() {
        Map<String, Integer> map = createShortStream(new short[] { 1, 2, 3 }).toMap(v -> "key" + v, v -> (int) v);

        assertEquals(3, map.size());
        assertEquals(1, map.get("key1"));
        assertEquals(2, map.get("key2"));
        assertEquals(3, map.get("key3"));

        assertThrows(IllegalStateException.class, () -> createShortStream(new short[] { 1, 2, 1 }).toMap(v -> "key" + v, v -> (int) v));
    }

    @Test
    public void testGroupTo() {
        Map<Boolean, List<Short>> map = createShortStream(new short[] { 1, 2, 3, 4, 5, 6 }).groupTo(v -> v % 2 == 0, Collectors.toList());

        assertEquals(2, map.size());
        assertEquals(Arrays.asList((short) 2, (short) 4, (short) 6), map.get(true));
        assertEquals(Arrays.asList((short) 1, (short) 3, (short) 5), map.get(false));
    }

    @Test
    public void testGroupToWithSupplier() {
        TreeMap<Boolean, Long> map = createShortStream(new short[] { 1, 2, 3, 4, 5, 6 }).groupTo(v -> v % 2 == 0, Collectors.counting(), TreeMap::new);

        assertEquals(2, map.size());
        assertEquals(TreeMap.class, map.getClass());
        assertEquals(3L, map.get(true));
        assertEquals(3L, map.get(false));
    }

    @Test
    public void testForEachIndexed() {
        List<String> result = new ArrayList<>();
        createShortStream(new short[] { 10, 20, 30 }).forEachIndexed((idx, value) -> result.add(idx + ":" + value));

        assertEquals(Arrays.asList("0:10", "1:20", "2:30"), result);

        result.clear();
        createShortStream(new short[] {}).forEachIndexed((idx, value) -> result.add(idx + ":" + value));
        assertTrue(result.isEmpty());
    }

    @Test
    public void testFirst_MultipleElements() {
        ShortStream stream = ShortStream.of((short) 1, (short) 2, (short) 3);
        OptionalShort result = stream.first();
        assertTrue(result.isPresent());
        assertEquals((short) 1, result.getAsShort());
    }

    @Test
    public void testFirst() {
        OptionalShort result = createShortStream(new short[] { 1, 2, 3 }).first();
        assertTrue(result.isPresent());
        assertEquals(1, result.orElseThrow());

        result = createShortStream(new short[] {}).first();
        assertFalse(result.isPresent());
    }

    @Test
    public void testLast() {
        OptionalShort result = createShortStream(new short[] { 1, 2, 3 }).last();
        assertTrue(result.isPresent());
        assertEquals(3, result.orElseThrow());

        result = createShortStream(new short[] {}).last();
        assertFalse(result.isPresent());

        result = createShortStream(new short[] { 42 }).last();
        assertTrue(result.isPresent());
        assertEquals(42, result.orElseThrow());
    }

    @Test
    public void testOnlyOne() {
        OptionalShort result = createShortStream(new short[] { 42 }).onlyOne();
        assertTrue(result.isPresent());
        assertEquals(42, result.orElseThrow());

        result = createShortStream(new short[] {}).onlyOne();
        assertFalse(result.isPresent());

        assertThrows(TooManyElementsException.class, () -> createShortStream(new short[] { 1, 2 }).onlyOne());
    }

    @Test
    public void testFindAny() {
        OptionalShort result = createShortStream(new short[] { 1, 2, 3, 4, 5 }).findAny(v -> v > 3);
        assertTrue(result.isPresent());
        assertEquals(4, result.orElseThrow());

        result = createShortStream(new short[] { 1, 2, 3 }).findAny(v -> v > 10);
        assertFalse(result.isPresent());

        result = createShortStream(new short[] {}).findAny(v -> true);
        assertFalse(result.isPresent());
    }

    @Test
    public void testPercentiles() {
        Optional<Map<Percentage, Short>> result = createShortStream(new short[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 }).percentiles();

        assertTrue(result.isPresent());
        Map<Percentage, Short> percentiles = result.get();
        assertNotNull(percentiles);

        result = createShortStream(new short[] {}).percentiles();
        assertFalse(result.isPresent());
    }

    @Test
    public void testsummaryStatisticsAndPercentiles() {
        Pair<ShortSummaryStatistics, Optional<Map<Percentage, Short>>> result = createShortStream(new short[] { 1, 2, 3, 4, 5 })
                .summaryStatisticsAndPercentiles();

        assertNotNull(result);
        ShortSummaryStatistics stats = result.left();
        assertEquals(5, stats.getCount());
        assertEquals(1, stats.getMin());
        assertEquals(5, stats.getMax());
        assertEquals(15, stats.getSum());

        assertTrue(result.right().isPresent());

        result = createShortStream(new short[] {}).summaryStatisticsAndPercentiles();
        assertEquals(0, result.left().getCount());
        assertFalse(result.right().isPresent());
    }

    @Test
    public void testJoin() {
        String result = createShortStream(new short[] { 1, 2, 3 }).join(", ", "[", "]");
        assertEquals("[1, 2, 3]", result);

        result = createShortStream(new short[] {}).join(", ", "[", "]");
        assertEquals("[]", result);

        result = createShortStream(new short[] { 42 }).join(", ", "[", "]");
        assertEquals("[42]", result);

        result = createShortStream(new short[] { 1, 2, 3 }).join(" - ", "", "");
        assertEquals("1 - 2 - 3", result);
    }

    @Test
    public void testJoinTo() {
        Joiner joiner = Joiner.with(", ", "(", ")");
        Joiner result = createShortStream(new short[] { 1, 2, 3 }).joinTo(joiner);

        assertSame(joiner, result);
        assertEquals("(1, 2, 3)", joiner.toString());

        joiner = Joiner.with("|");
        joiner.append("start");
        createShortStream(new short[] { 4, 5, 6 }).joinTo(joiner);
        assertEquals("start|4|5|6", joiner.toString());
    }

    @Test
    public void testJoinToRejectsNullForEmptyStream() {
        assertThrows(IllegalArgumentException.class, () -> createShortStream(new short[0]).joinTo(null));
    }

    @Test
    public void testCollectWithSupplierAndAccumulator() {
        List<Short> list = createShortStream(new short[] { 1, 2, 3 }).collect(ArrayList::new, (l, v) -> l.add(v));
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), list);

        StringBuilder sb = createShortStream(new short[] { 1, 2, 3 }).collect(StringBuilder::new, (builder, v) -> builder.append(v).append(" "));
        assertEquals("1 2 3 ", sb.toString());

        list = createShortStream(new short[] {}).collect(ArrayList::new, (l, v) -> l.add(v));
        assertTrue(list.isEmpty());
    }

    @Test
    public void testIterator() {
        ShortIterator iter = createShortStream(new short[] { 1, 2, 3 }).iterator();

        assertTrue(iter.hasNext());
        assertEquals(1, iter.nextShort());
        assertTrue(iter.hasNext());
        assertEquals(2, iter.nextShort());
        assertTrue(iter.hasNext());
        assertEquals(3, iter.nextShort());
        assertFalse(iter.hasNext());

        iter = createShortStream(new short[] {}).iterator();
        assertFalse(iter.hasNext());
    }

    @Test
    public void testReversedRotatedReverseSorted_CountExhaustsIterator() {
        // reversed(): count() must consume all remaining elements
        ShortIteratorEx revIter = createShortStream(new short[] { 1, 2, 3, 4, 5 }).reversed().iteratorEx();
        assertEquals(5L, revIter.count());
        assertFalse(revIter.hasNext());

        // rotated(): count() must consume all remaining elements
        ShortIteratorEx rotIter = createShortStream(new short[] { 1, 2, 3, 4, 5 }).rotated(2).iteratorEx();
        assertEquals(5L, rotIter.count());
        assertFalse(rotIter.hasNext());

        // reverseSorted(): count() must consume all remaining elements
        ShortIteratorEx rsIter = createShortStream(new short[] { 3, 1, 4, 1, 5 }).reverseSorted().iteratorEx();
        assertEquals(5L, rsIter.count());
        assertFalse(rsIter.hasNext());

        // After consuming a few elements first, count() returns the remaining count and exhausts the iterator
        ShortIteratorEx revIter2 = createShortStream(new short[] { 1, 2, 3, 4, 5 }).reversed().iteratorEx();
        revIter2.nextShort();
        revIter2.nextShort();
        assertEquals(3L, revIter2.count());
        assertFalse(revIter2.hasNext());
    }

    @Test
    public void testReversedRotatedReverseSorted_ToArrayExhaustsIterator() {
        ShortIteratorEx reversed = createShortStream(new short[] { 1, 2, 3, 4, 5 }).reversed().iteratorEx();
        assertEquals(5, reversed.toArray().length);
        assertFalse(reversed.hasNext());
        assertEquals(0, reversed.toArray().length);

        ShortIteratorEx rotated = createShortStream(new short[] { 1, 2, 3, 4, 5 }).rotated(2).iteratorEx();
        rotated.nextShort();
        assertEquals(4, rotated.toArray().length);
        assertFalse(rotated.hasNext());
        assertEquals(0, rotated.toArray().length);

        ShortIteratorEx reverseSorted = createShortStream(new short[] { 3, 1, 4, 1, 5 }).reverseSorted().iteratorEx();
        reverseSorted.nextShort();
        reverseSorted.nextShort();
        assertEquals(3, reverseSorted.toArray().length);
        assertFalse(reverseSorted.hasNext());
        assertEquals(0, reverseSorted.toArray().length);
    }

    @Test
    public void testDebounce_emptyEmitsNothing() {
        org.junit.jupiter.api.Assertions.assertEquals(0,
                createShortStream(new short[] {}).debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray().length);
    }

    @Test
    public void testDebounce_singleElementSurvives() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new short[] { (short) 42 },
                createShortStream(new short[] { 42 }).debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray());
    }

    @Test
    public void testDebounce_coldStreamEmitsOnlyLastElement() {
        // A cold in-memory stream yields all elements with ~0 inter-arrival gap, so every element
        // except the last is superseded within the quiet window; only the final element survives.
        org.junit.jupiter.api.Assertions.assertArrayEquals(new short[] { (short) 5 },
                createShortStream(new short[] { 1, 2, 3, 4, 5 }).debounce(com.landawn.abacus.util.Duration.ofSeconds(1)).toArray());
    }

    @Test
    public void testDebounce_slowSourceAllSurviveWhenGapAtLeastDuration() {
        // delay() makes each element arrive >= 60ms after the previous; with a 20ms quiet window
        // every element clears the window and survives.
        org.junit.jupiter.api.Assertions.assertArrayEquals(new short[] { (short) 1, (short) 2, (short) 3 },
                createShortStream(new short[] { 1, 2, 3 }).delay(com.landawn.abacus.util.Duration.ofMillis(60))
                        .debounce(com.landawn.abacus.util.Duration.ofMillis(20))
                        .toArray());
    }

    @Test
    public void testDebounce_invalidDurationThrows() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createShortStream(new short[] { 1, 2, 3 }).debounce((com.landawn.abacus.util.Duration) null).toArray());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createShortStream(new short[] { 1, 2, 3 }).debounce(com.landawn.abacus.util.Duration.ofMillis(0)).toArray());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> createShortStream(new short[] { 1, 2, 3 }).debounce(com.landawn.abacus.util.Duration.ofMillis(-100)).toArray());
    }

    // ---- perf review 2026-09-26 G086 begin ----
    // G086-02: rotated() nextShort()/toArray() replaced the per-element modulo with a conditional subtraction and two bulk copies.
    @Test
    public void testRotated_nextAndToArrayMatchModuloOracle() {
        final int[] distances = { 0, 1, 2, 3, 5, 7, 8, 13, -1, -2, -3, -7, -8, -13, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE + 1 };

        for (int len = 0; len <= 8; len++) {
            final int from = 2;
            final short[] backing = new short[len + 5];

            for (int i = 0; i < backing.length; i++) {
                backing[i] = (short) (i * 10 - 7);
            }

            for (final int distance : distances) {
                final short[] expected = new short[len];

                for (int i = 0; i < len; i++) {
                    expected[i] = backing[from + (int) Math.floorMod((long) i - distance, (long) len)];
                }

                for (int source = 0; source < 2; source++) {
                    final String msg = "len=" + len + ", distance=" + distance + ", source=" + source;
                    final short[] copy = Arrays.copyOfRange(backing, from, from + len);

                    // full toArray()
                    assertArrayEquals(expected,
                            (source == 0 ? ShortStream.of(backing, from, from + len) : ShortStream.of(ShortIterator.of(copy))).rotated(distance).toArray(),
                            msg);

                    // nextShort() for the first k elements, then toArray(); advance(k), then toArray()
                    for (int k = 0; k <= len + 1; k++) {
                        final ShortIteratorEx byNext = (source == 0 ? ShortStream.of(backing, from, from + len) : ShortStream.of(ShortIterator.of(copy)))
                                .rotated(distance)
                                .iteratorEx();

                        for (int j = 0; j < Math.min(k, len); j++) {
                            assertEquals(expected[j], byNext.nextShort(), msg + ", k=" + k + ", j=" + j);
                        }

                        assertArrayEquals(Arrays.copyOfRange(expected, Math.min(k, len), len), byNext.toArray(), msg + ", k=" + k);
                        assertFalse(byNext.hasNext(), msg);

                        final ShortIteratorEx byAdvance = (source == 0 ? ShortStream.of(backing, from, from + len) : ShortStream.of(ShortIterator.of(copy)))
                                .rotated(distance)
                                .iteratorEx();
                        byAdvance.advance(k);
                        assertArrayEquals(Arrays.copyOfRange(expected, Math.min(k, len), len), byAdvance.toArray(), msg + ", advance=" + k);
                    }
                }
            }
        }
    }
    // ---- perf review 2026-09-26 G086 end ----

    // ---- deep review 2026-11-02b G091 begin ----
    private static ShortList drainG091(final ShortIterator iter) {
        final ShortList result = new ShortList();

        while (iter.hasNext()) {
            result.add(iter.nextShort());
        }

        return result;
    }

    private static String outcomeG091(final java.util.function.Supplier<ShortList> action) {
        try {
            return "OK " + action.get();
        } catch (final RuntimeException e) {
            return "EX " + e.getClass().getName();
        }
    }

    private static ShortIterator brokenSourceOpG091(final int op) {
        final ShortIterator failingSource = new ShortIterator() {
            private short cnt = 0;

            @Override
            public boolean hasNext() {
                if (cnt >= 2) {
                    throw new IllegalStateException("source failure");
                }

                return true;
            }

            @Override
            public short nextShort() {
                return cnt++;
            }
        };

        final ShortStream stream = ShortStream.of(failingSource);

        return (op == 0 ? stream.reversed() : op == 1 ? stream.reverseSorted() : stream.rotated(1)).iteratorEx();
    }

    // G091-03: reversed()/rotated()/reverseSorted() iterators build toList() (used by toShortList()) from an exactly sized
    // copy; pin it against the element-by-element walk for empty/single/partially consumed/sub-range/iterator/parallel sources.
    @Test
    public void testReversedRotatedReverseSorted_toShortList_r116() {
        assertEquals(ShortList.of((short) 5, (short) 4, (short) 3, (short) 2, (short) 1),
                ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).reversed().toShortList());
        assertEquals(ShortList.of((short) 4, (short) 5, (short) 1, (short) 2, (short) 3),
                ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).rotated(2).toShortList());
        assertEquals(ShortList.of((short) 2, (short) 3, (short) 4, (short) 5, (short) 1),
                ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).rotated(-1).toShortList());
        assertEquals(ShortList.of((short) 3, (short) 2, (short) 1), ShortStream.of((short) 3, (short) 1, (short) 2).reverseSorted().toShortList());
        assertTrue(ShortStream.empty().reversed().toShortList().isEmpty());
        assertTrue(ShortStream.empty().rotated(3).toShortList().isEmpty());
        assertTrue(ShortStream.empty().reverseSorted().toShortList().isEmpty());

        final short[] source = { 3, 1, 2 };
        final ShortList reversed = ShortStream.of(source).reversed().toShortList();
        reversed.set(0, (short) 100);
        reversed.add((short) 7);
        final ShortList rotated = ShortStream.of(source).rotated(1).toShortList();
        rotated.set(0, (short) 100);
        final ShortList reverseSorted = ShortStream.of(source).reverseSorted().toShortList();
        reverseSorted.set(0, (short) 100);
        assertArrayEquals(new short[] { 3, 1, 2 }, source);
        assertEquals(ShortList.of((short) 100, (short) 1, (short) 3, (short) 7), reversed);

        final int[] distances = { Integer.MIN_VALUE, -7, -1, 0, 1, 2, 6, Integer.MAX_VALUE };
        final List<java.util.function.UnaryOperator<ShortStream>> ops = new ArrayList<>();
        ops.add(ShortStream::reversed);
        ops.add(ShortStream::reverseSorted);

        for (final int distance : distances) {
            ops.add(s -> s.rotated(distance));
        }

        for (int len = 0; len <= 6; len++) {
            final int n = len;
            final short[] padded = new short[n + 2];

            for (int i = 0; i < padded.length; i++) {
                padded[i] = (short) ((i * 5) % 7 - 3);
            }

            final short[] a = Arrays.copyOfRange(padded, 1, 1 + n);
            final List<java.util.function.Supplier<ShortStream>> sources = List.of(() -> ShortStream.of(a.clone()), () -> ShortStream.of(padded, 1, 1 + n),
                    () -> ShortStream.of(ShortList.of(a.clone()).iterator()), () -> ShortStream.of(a.clone()).parallel(2));

            for (final java.util.function.Supplier<ShortStream> src : sources) {
                for (final java.util.function.UnaryOperator<ShortStream> op : ops) {
                    assertEquals(drainG091(op.apply(src.get()).iteratorEx()), op.apply(src.get()).toShortList());

                    for (int consumed = 0; consumed <= n + 1; consumed++) {
                        final ShortIterator expectedIter = op.apply(src.get()).iteratorEx();
                        final ShortIterator iter = op.apply(src.get()).iteratorEx();

                        for (int i = 0; i < consumed && iter.hasNext(); i++) {
                            assertEquals(expectedIter.nextShort(), iter.nextShort());
                        }

                        final ShortList rest = iter.toList();
                        assertEquals(drainG091(expectedIter), rest);
                        assertFalse(iter.hasNext());
                        assertTrue(iter.toList().isEmpty());
                        rest.add((short) 42);
                        assertEquals((short) 42, rest.get(rest.size() - 1));
                    }
                }
            }
        }
    }

    // G091-03: after a failed materialization, toList() must keep behaving like the element-by-element walk on every retry.
    @Test
    public void testReversedRotatedReverseSorted_toListRetryAfterFailure_r116() {
        for (int op = 0; op < 3; op++) {
            final ShortIterator viaToList = brokenSourceOpG091(op);
            final ShortIterator viaWalk = brokenSourceOpG091(op);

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
        final short[][] inputs = { {}, { 7 }, { 3, -1, 2, -1, 9, 0 }, { 5, 4, 3, 2, 1, 0, -1, -2, -3, -4, -5, 12, Short.MIN_VALUE, Short.MAX_VALUE } };

        for (final short[] a : inputs) {
            final short[] expected = a.clone();
            Arrays.sort(expected);
            final short[] descending = new short[expected.length];

            for (int i = 0; i < expected.length; i++) {
                descending[i] = expected[expected.length - 1 - i];
            }

            final int k = Math.min(2, a.length);
            final short[] original = a.clone();

            assertArrayEquals(expected, ShortStream.of(a).sorted().toArray());
            assertArrayEquals(original, a);
            assertArrayEquals(expected, ShortStream.of(ShortIterator.of(a.clone())).sorted().toArray());
            assertArrayEquals(expected, ShortStream.of(a.clone()).map(x -> x).sorted().toArray());
            assertArrayEquals(expected, ShortStream.of(a.clone()).parallel(2).sorted().toArray());
            assertArrayEquals(descending, ShortStream.of(a.clone()).map(x -> x).sorted().reversed().toArray());
            assertEquals(ShortList.of(descending), ShortStream.of(a.clone()).map(x -> x).sorted().reversed().toShortList());
            assertArrayEquals(Arrays.copyOfRange(expected, k, expected.length), ShortStream.of(a.clone()).sorted().skip(2).toArray());
            assertArrayEquals(Arrays.copyOf(expected, k), ShortStream.of(a.clone()).sorted().limit(2).toArray());

            final short[] shuffledExpected = a.clone();
            com.landawn.abacus.util.N.shuffle(shuffledExpected, new Random(42));
            assertArrayEquals(shuffledExpected, ShortStream.of(a.clone()).shuffled(new Random(42)).toArray());
            assertArrayEquals(shuffledExpected, ShortStream.of(ShortIterator.of(a.clone())).shuffled(new Random(42)).toArray());
        }
    }

    // G091-04 (perf pin): toArray() on a partially consumed sorted() iterator returns exactly the remaining elements and
    // exhausts the iterator; an exhausted or empty one returns an empty array.
    @Test
    public void testSortedIterator_toArrayAfterPartialConsumption_g091b() {
        final ShortIterator iter = ShortStream.of(new short[] { 5, 3, 9, 1, 7 }).map(x -> x).sorted().iteratorEx();
        assertEquals((short) 1, iter.nextShort());
        assertTrue(iter.hasNext());
        assertEquals((short) 3, iter.nextShort());
        assertArrayEquals(new short[] { 5, 7, 9 }, iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toArray().length);
        assertThrows(java.util.NoSuchElementException.class, iter::nextShort);

        final ShortIterator emptyIter = ShortStream.of(ShortIterator.of(new short[0])).sorted().iteratorEx();
        assertEquals(0, emptyIter.toArray().length);
        assertFalse(emptyIter.hasNext());
    }

    // G091-04 (perf pin): sorted() stays lazy, and a failure while loading its snapshot is rethrown as the same instance by
    // every later access (toArray() included) without reading the source again.
    @Test
    public void testSortedIterator_loadFailureRethrownByEveryAccess_g091b() {
        final int[] calls = { 0 };
        final ShortIterator iter = ShortStream.of(new short[] { 1, 2, 3 }).map(x -> {
            calls[0]++;

            if (x == 2) {
                throw new IllegalStateException("load failed");
            }

            return x;
        }).sorted().iteratorEx();

        assertEquals(0, calls[0]);

        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals("load failed", first.getMessage());
        assertSame(first, assertThrows(IllegalStateException.class, iter::toArray));
        assertSame(first, assertThrows(IllegalStateException.class, iter::hasNext));
        assertSame(first, assertThrows(IllegalStateException.class, iter::nextShort));
        assertEquals(2, calls[0]);
    }

    // G091-04 (perf pin): the snapshot is loaded once on the terminal toArray() and the source's close handler runs once.
    @Test
    public void testSortedToArray_loadsOnceAndClosesSourceOnce_g091b() {
        final int[] closed = { 0 };
        final int[] calls = { 0 };
        final ShortStream sorted = ShortStream.of(new short[] { 3, 1, 2 }).map(x -> {
            calls[0]++;
            return x;
        }).onClose(() -> closed[0]++).sorted();

        assertEquals(0, calls[0]);
        assertArrayEquals(new short[] { 1, 2, 3 }, sorted.toArray());
        assertEquals(3, calls[0]);
        assertEquals(1, closed[0]);
    }
    // ---- deep review 2026-11-02b G091 end ----

    private static short[] arr(final int... values) {
        final short[] a = new short[values.length];
        for (int i = 0; i < values.length; i++) {
            a[i] = (short) values[i];
        }
        return a;
    }

    @Test
    public void testRateLimitedAndDelayParallel() {
        final short[] r1 = ShortStream.of(arr(1, 2, 3)).parallel(2).rateLimited(RateLimiter.create(10000)).sorted().toArray();
        assertArrayEquals(arr(1, 2, 3), r1);

        final short[] r2 = ShortStream.of(arr(3, 1)).parallel(2).delay(com.landawn.abacus.util.Duration.ofMillis(1)).sorted().toArray();
        assertArrayEquals(arr(1, 3), r2);
    }

    @Test
    public void testDebounceNextExhausted() {
        final com.landawn.abacus.util.ShortIterator it = ShortStream.of(arr(1, 2))
                .map(x -> x)
                .debounce(com.landawn.abacus.util.Duration.ofSeconds(10))
                .iterator();
        assertEquals((short) 2, it.nextShort());
        assertThrows(NoSuchElementException.class, it::nextShort);
    }

    @Test
    public void testMergeWithParallel() {
        final short[] merged = ShortStream.of(arr(1, 3))
                .parallel(2)
                .mergeWith(ShortStream.of(arr(2, 4)), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                .sorted()
                .toArray();
        assertArrayEquals(arr(1, 2, 3, 4), merged);
    }

    @Test
    public void testPercentilesParallelUnsorted() {
        final Optional<Map<Percentage, Short>> p = ShortStream.of(arr(5, 1, 4, 2, 3)).parallel(2).percentiles();
        assertTrue(p.isPresent());
        assertEquals(N.percentilesOfSorted(arr(1, 2, 3, 4, 5)), p.get());

        final Pair<ShortSummaryStatistics, Optional<Map<Percentage, Short>>> sp = ShortStream.of(arr(5, 1, 4, 2, 3))
                .parallel(2)
                .summaryStatisticsAndPercentiles();
        assertEquals(5, sp.left().getCount());
        assertEquals(N.percentilesOfSorted(arr(1, 2, 3, 4, 5)), sp.right().get());
    }

    @Test
    public void testCycledRoundsEndsOnFinalElement() {
        final ShortIterator iter = ShortStream.of(ShortIterator.of((short) 1, (short) 2)).cycled(2).iterator();

        assertEquals((short) 1, iter.nextShort());
        assertEquals((short) 2, iter.nextShort());
        assertEquals((short) 1, iter.nextShort());
        assertEquals((short) 2, iter.nextShort());

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextShort);

        final ShortIterator emptyIter = ShortStream.of(ShortIterator.of(new short[0])).cycled(3).iterator();
        assertFalse(emptyIter.hasNext());
    }

    @Test
    public void testSetOpsCloseStreamOnFailingCollection() {
        final RuntimeException boom = new RuntimeException("collection boom");
        final Collection<Short> failing = new java.util.AbstractCollection<>() {
            @Override
            public java.util.Iterator<Short> iterator() {
                throw boom;
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final java.util.concurrent.atomic.AtomicBoolean closed1 = new java.util.concurrent.atomic.AtomicBoolean();
        final ShortStream s1 = createShortStream((short) 1, (short) 2).onClose(() -> closed1.set(true));
        assertSame(boom, assertThrows(RuntimeException.class, () -> s1.intersection(failing)));
        assertTrue(closed1.get());
        assertTrue(s1.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean closed2 = new java.util.concurrent.atomic.AtomicBoolean();
        final ShortStream s2 = createShortStream((short) 1, (short) 2).onClose(() -> closed2.set(true));
        assertSame(boom, assertThrows(RuntimeException.class, () -> s2.difference(failing)));
        assertTrue(closed2.get());
        assertTrue(s2.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean closed3 = new java.util.concurrent.atomic.AtomicBoolean();
        final ShortStream s3 = createShortStream((short) 1, (short) 2).onClose(() -> closed3.set(true));
        assertSame(boom, assertThrows(RuntimeException.class, () -> s3.symmetricDifference(failing)));
        assertTrue(closed3.get());
        assertTrue(s3.isClosed());
    }

    @Test
    public void testWave6DelayZeroRotatedZeroAndSymmetricDifferenceNullUnboxing() {
        try (ShortStream s = createShortStream((short) 1, (short) 2, (short) 3)) {
            assertSame(s, s.delay(java.time.Duration.ZERO));
            assertSame(s, s.rotated(0));
        }

        final List<Short> right = Arrays.asList((short) 2, null, (short) 4);
        final java.util.concurrent.atomic.AtomicBoolean parentClosed = new java.util.concurrent.atomic.AtomicBoolean(false);
        try (ShortStream sym = createShortStream((short) 1, (short) 2, (short) 0).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final ShortIteratorEx it = sym.iteratorEx();
            assertEquals((short) 1, it.nextShort());
            assertEquals((short) 0, it.nextShort());
            assertFalse(parentClosed.get());
            assertEquals((short) 0, it.nextShort());
            assertEquals((short) 4, it.nextShort());
            assertFalse(it.hasNext());
        }
        assertTrue(parentClosed.get());
    }

    @Test
    public void testEmptyVarargsPrependAppendAndUnboxedShortSetOps() {
        final ShortStream sorted = createShortStream((short) 1, (short) 2, (short) 3).sorted();
        assertSame(sorted, sorted.prepend());
        assertSame(sorted, sorted.prepend((short[]) null));
        assertSame(sorted, sorted.append());
        assertSame(sorted, sorted.append((short[]) null));
        assertSame(sorted, sorted.appendIfEmpty());
        assertSame(sorted, sorted.appendIfEmpty((short[]) null));
        assertSame(sorted, sorted.sorted());
        assertArrayEquals(new short[] { 1, 2, 3 }, sorted.toArray());

        try (ShortStream par = createShortStream((short) 1, (short) 2).parallel(2)) {
            assertSame(par, par.prepend());
            assertSame(par, par.append());
            assertSame(par, par.appendIfEmpty());
            assertTrue(par.isParallel());
        }

        final ShortStream closed = createShortStream((short) 1);
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.prepend());
        assertThrows(IllegalStateException.class, () -> closed.append());
        assertThrows(IllegalStateException.class, () -> closed.appendIfEmpty());

        final ShortStream diffSorted = createShortStream((short) 1, (short) 2, (short) 3).sorted().difference(Arrays.asList(null, "str", 1, 1L));
        assertSame(diffSorted, diffSorted.sorted());
        assertArrayEquals(new short[] { 1, 2, 3 }, diffSorted.toArray());

        final java.util.concurrent.atomic.AtomicInteger drained = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(0,
                createShortStream((short) 1, (short) 2).sorted()
                        .peek(v -> drained.incrementAndGet())
                        .intersection(Arrays.asList(null, "str", 1, 1L))
                        .toArray().length);
        assertEquals(2, drained.get());

        final com.landawn.abacus.util.Multiset<Short> ms = new com.landawn.abacus.util.Multiset<>(LinkedHashMap.class);
        ms.add(Short.MIN_VALUE, 2);
        ms.add((short) -1, 1);
        ms.add(null, 2);
        ms.add(Short.MAX_VALUE, 1);

        assertArrayEquals(new short[] { Short.MIN_VALUE, (short) -1, Short.MIN_VALUE },
                createShortStream(Short.MIN_VALUE, (short) 0, (short) -1, Short.MIN_VALUE, Short.MIN_VALUE).intersection(ms).toArray());
        assertArrayEquals(new short[] { (short) 0, Short.MIN_VALUE },
                createShortStream(Short.MIN_VALUE, (short) 0, (short) -1, Short.MIN_VALUE, Short.MIN_VALUE).difference(ms).toArray());
        assertArrayEquals(new short[] { (short) 256, (short) 0, (short) 0, Short.MAX_VALUE },
                createShortStream(Short.MIN_VALUE, (short) -1, Short.MIN_VALUE, (short) 256).symmetricDifference(ms).toArray());
    }
}
