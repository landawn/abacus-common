package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;

/**
 * Deep review 2026-12-04, group G25 (ParallelIteratorIntStream): tests that pin the behaviour the reviewed Javadoc
 * documents.
 */
public class DeepReview20261204G25Test extends TestBase {

    private static IntStream parallelOf(final int maxThreadNum, final int... values) {
        final IntStream result = IntStream.of(IntIterator.of(values)).parallel(maxThreadNum);
        assertTrue(result instanceof ParallelIteratorIntStream, result.getClass().getName());
        return result;
    }

    private static int[] range(final int fromInclusive, final int toExclusive) {
        final int[] a = new int[toExclusive - fromInclusive];

        for (int i = 0; i < a.length; i++) {
            a[i] = fromInclusive + i;
        }

        return a;
    }

    /**
     * The workers take the elements in encounter order, and an element that a worker has taken is still tested (and
     * retained when it matches) after another worker has found the first non-matching element: so every element before
     * the first non-matching one is in the result, whatever the scheduling.
     */
    @Test
    public void testParallelTakeWhileRetainsEveryElementBeforeTheFirstNonMatch() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            for (int round = 0; round < 20; round++) {
                final int[] result = IntStream.of(IntIterator.of(range(1, 400))).parallel(4, pool).takeWhile(x -> {
                    if (x % 7 == 0) {
                        Thread.yield();
                    }

                    return x < 300;
                }).sorted().toArray();

                assertTrue(result.length >= 299, "round " + round + ": " + result.length);
                assertArrayEquals(range(1, 300), Arrays.copyOf(result, 299), "round " + round);

                for (final int v : result) {
                    assertTrue(v < 300, "round " + round + ": a non-matching element was returned: " + v);
                }
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    /**
     * With a single thread the overridden intermediate operations use the sequential implementation: the encounter
     * order is kept ("not guaranteed when worker threads are used") and the result is still a parallel stream.
     */
    @Test
    public void testSingleThreadIntermediateOperationsKeepEncounterOrder() {
        final int[] a = { 5, 3, 9, 1, 7, 2, 8 };

        assertArrayEquals(new int[] { 9, 1, 7 }, parallelOf(1, a).filter(x -> x % 2 == 1 && x != 5 && x != 3).toArray());
        assertArrayEquals(new int[] { 50, 30, 90, 10, 70, 20, 80 }, parallelOf(1, a).map(x -> x * 10).toArray());
        assertArrayEquals(new int[] { 5, 5, 3, 3, 9, 9 }, parallelOf(1, 5, 3, 9).flatMapArray(x -> new int[] { x, x }).toArray());
        assertArrayEquals(new int[] { 5, 0, 3, 0 }, parallelOf(1, 5, 3).flatmap(x -> Arrays.asList(x, null)).toArray());
        assertArrayEquals(new int[] { 5, 6, 3, 4 }, parallelOf(1, 5, 3).flatMap(x -> IntStream.of(x, x + 1)).toArray());
        assertArrayEquals(new int[] { 9, 1, 7, 2, 8 }, parallelOf(1, a).dropWhile(x -> x != 9).toArray());

        final List<Integer> seen = new ArrayList<>();
        assertArrayEquals(a, parallelOf(1, a).onEach(seen::add).toArray());
        assertEquals(Arrays.asList(5, 3, 9, 1, 7, 2, 8), seen);

        final IntStream single = parallelOf(1, a).filter(x -> x > 0);
        assertTrue(single.isParallel());
        single.close();
    }

    /**
     * flatMapArrayToObj on a single thread reads each mapped array in place: a {@code null} or empty array contributes
     * no elements, the encounter order is kept, the result is a parallel stream, and closing it closes this stream.
     */
    @Test
    public void testSingleThreadFlatMapArrayToObjSkipsNullAndEmptyArraysInOrder() {
        final AtomicBoolean closed = new AtomicBoolean();
        final Stream<String> mapped = IntStream.of(IntIterator.of(1, 2, 3, 4))
                .onClose(() -> closed.set(true))
                .parallel(1)
                .flatMapArrayToObj(v -> v == 2 ? null : (v == 3 ? new String[0] : new String[] { "a" + v, "b" + v }));

        assertTrue(mapped.isParallel());
        assertEquals(Arrays.asList("a1", "b1", "a4", "b4"), mapped.toList());
        assertTrue(closed.get());
    }
}
