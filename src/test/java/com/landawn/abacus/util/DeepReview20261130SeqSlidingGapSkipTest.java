package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 4 of the deep review 2026-11-30: {@code Seq.sliding(windowSize, increment, ..)} with
 * {@code increment > windowSize} skips the gap between two windows in chunks and reads its closed flag once per 1024
 * skipped elements.
 */
public class DeepReview20261130SeqSlidingGapSkipTest extends TestBase {

    private static final int CHECK_INTERVAL = 1024;

    /**
     * A source of {@code 0 .. n - 1} that counts its reads and runs {@code onRead} before it delivers each element.
     */
    private static Iterator<Integer> source(final int n, final AtomicInteger reads, final java.util.function.IntConsumer onRead) {
        return new Iterator<>() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                return next < n;
            }

            @Override
            public Integer next() {
                if (onRead != null) {
                    onRead.accept(next);
                }

                reads.incrementAndGet();
                return next++;
            }
        };
    }

    private static List<List<Integer>> expectedWindows(final int n, final int windowSize, final int increment) {
        final List<List<Integer>> result = new ArrayList<>();

        for (int from = 0; from < n; from += increment) {
            final List<Integer> window = new ArrayList<>();

            for (int i = from; i < Math.min(n, from + windowSize); i++) {
                window.add(i);
            }

            result.add(window);
        }

        return result;
    }

    @Test
    public void testResultsAreUnchangedForGapsAroundTheCheckInterval() {
        final int[][] shapes = { { 2, 3 }, { 2, 5 }, { 1, 2 }, { 3, 3 + CHECK_INTERVAL - 1 }, { 3, 3 + CHECK_INTERVAL }, { 3, 3 + CHECK_INTERVAL + 1 },
                { 2, 2 + 2 * CHECK_INTERVAL }, { 2, 2 + 2 * CHECK_INTERVAL + 1 }, { 1, 5000 } };
        final int[] lengths = { 0, 1, 2, 3, 1025, 1026, 1027, 1028, 2050, 2051, 2052, 4099, 10_001, 10_007 };

        for (final int[] shape : shapes) {
            for (final int n : lengths) {
                final List<List<Integer>> expected = expectedWindows(n, shape[0], shape[1]);
                final String message = "window " + shape[0] + ", increment " + shape[1] + ", length " + n;

                assertEquals(expected, Seq.<Integer, RuntimeException> of(source(n, new AtomicInteger(), null)).sliding(shape[0], shape[1]).toList(), message);
                assertEquals(expected,
                        Seq.<Integer, RuntimeException> of(source(n, new AtomicInteger(), null)).sliding(shape[0], shape[1], ArrayList::new).toList(), message);
                assertEquals(expected,
                        Seq.<Integer, RuntimeException> of(source(n, new AtomicInteger(), null)).sliding(shape[0], shape[1], Collectors.toList()).toList(),
                        message);
                assertEquals(expected.size(), Seq.<Integer, RuntimeException> of(source(n, new AtomicInteger(), null)).sliding(shape[0], shape[1]).count(),
                        message);
            }
        }
    }

    @Test
    public void testTheWholeGapIsSkippedAndEverySourceElementIsReadOnce() {
        final AtomicInteger reads = new AtomicInteger();
        final List<List<Integer>> windows = Seq.<Integer, RuntimeException> of(source(10_000, reads, null)).sliding(2, 3000).toList();

        assertEquals(Arrays.asList(Arrays.asList(0, 1), Arrays.asList(3000, 3001), Arrays.asList(6000, 6001), Arrays.asList(9000, 9001)), windows);
        assertEquals(10_000, reads.get());
    }

    @Test
    public void testCloseBeforeTheGapIsSkippedReadsNothingMore() {
        for (final boolean collector : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final Seq<List<Integer>, RuntimeException> seq = collector
                    ? Seq.<Integer, RuntimeException> of(source(100_000, reads, null)).sliding(2, 5000, Collectors.toList())
                    : Seq.<Integer, RuntimeException> of(source(100_000, reads, null)).sliding(2, 5000);
            final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

            assertEquals(Arrays.asList(0, 1), iter.next());
            assertEquals(2, reads.get());

            seq.close();

            assertFalse(iter.hasNext());
            assertEquals(0, iter.count());
            assertEquals(2, reads.get());
        }
    }

    @Test
    public void testCloseDuringALongGapIsSeenWithinOneCheckInterval() {
        for (final boolean collector : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final int closeAt = 300; // inside the gap that follows the first window
            final Iterator<Integer> source = source(1_000_000, reads, i -> {
                if (i == closeAt) {
                    holder[0].close();
                }
            });
            final Seq<List<Integer>, RuntimeException> seq = collector ? Seq.<Integer, RuntimeException> of(source).sliding(2, 500_000, Collectors.toList())
                    : Seq.<Integer, RuntimeException> of(source).sliding(2, 500_000);
            holder[0] = seq;
            final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

            assertEquals(Arrays.asList(0, 1), iter.next());
            assertFalse(iter.hasNext());

            // The close happened while element 300 was read; the skip stops at the next check, not at the end of the gap.
            assertTrue(reads.get() > closeAt, "reads: " + reads.get());
            assertTrue(reads.get() <= 2 + CHECK_INTERVAL, "reads: " + reads.get());

            final int readsAfterClose = reads.get();

            assertFalse(iter.hasNext());
            assertEquals(readsAfterClose, reads.get());
        }
    }

    @Test
    public void testASourceFailureInTheGapLeavesTheRestOfTheGapForTheRetry() {
        for (final int failAt : new int[] { 2, 700, 1023, 1024, 1025, 2500, 2999 }) {
            final AtomicInteger reads = new AtomicInteger();
            final boolean[] failed = { false };
            final Iterator<Integer> source = source(7000, reads, i -> {
                if (i == failAt && !failed[0]) {
                    failed[0] = true;
                    throw new IllegalStateException("source failure at " + i);
                }
            });
            final Throwables.Iterator<List<Integer>, RuntimeException> iter = Seq.<Integer, RuntimeException> of(source).sliding(2, 3000).iteratorEx();

            assertEquals(Arrays.asList(0, 1), iter.next());
            assertThrows(IllegalStateException.class, iter::hasNext);
            // The retry skips the rest of the same gap: the next window starts at 3000 exactly.
            assertTrue(iter.hasNext(), "failAt " + failAt);
            assertEquals(Arrays.asList(3000, 3001), iter.next(), "failAt " + failAt);
            assertEquals(Arrays.asList(6000, 6001), iter.next(), "failAt " + failAt);
            assertFalse(iter.hasNext());
            assertEquals(7000, reads.get());
        }
    }

    @Test
    public void testTheSourceEndingInsideAGapEndsTheIteration() {
        for (final int n : new int[] { 3, 500, 1025, 1026, 1027, 2999 }) {
            final AtomicInteger reads = new AtomicInteger();
            final Throwables.Iterator<List<Integer>, RuntimeException> iter = Seq.<Integer, RuntimeException> of(source(n, reads, null))
                    .sliding(2, 3000)
                    .iteratorEx();

            assertEquals(Arrays.asList(0, 1), iter.next());
            assertFalse(iter.hasNext(), "length " + n);
            assertEquals(n, reads.get());
        }
    }
}
