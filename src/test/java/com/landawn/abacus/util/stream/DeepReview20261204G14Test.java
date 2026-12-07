package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-12-04, group G14: {@code ArrayStream}.
 */
public class DeepReview20261204G14Test extends TestBase {

    /** The range [2, 12) of this array is {@code [1, 2, .., 10]}; the sentinels outside it must never show up. */
    private static Stream<Integer> oneToTen() {
        return Stream.of(new Integer[] { -1, -2, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, -3, -4 }, 2, 12);
    }

    /** A list whose add(..) throws once, the first time it is asked to add {@code failOn}. */
    private static final class FailingOnceList extends ArrayList<Integer> {
        private static final long serialVersionUID = 1L;

        private final AtomicInteger failures;
        private final int failOn;

        FailingOnceList(final AtomicInteger failures, final int failOn) {
            this.failures = failures;
            this.failOn = failOn;
        }

        @Override
        public boolean add(final Integer e) {
            if (e == failOn && failures.getAndIncrement() == 0) {
                throw new IllegalStateException("add fails once on " + failOn);
            }

            return super.add(e);
        }
    }

    /** Iterates with a retry after every failure; a failed call is recorded as {@code "FAIL"}. */
    private static List<Object> drainWithRetry(final Iterator<?> iter) {
        final List<Object> result = new ArrayList<>();

        while (iter.hasNext()) {
            try {
                result.add(iter.next());
            } catch (final IllegalStateException e) {
                result.add("FAIL");
            }
        }

        return result;
    }

    // ---------------------------------------------------------------- split(int, ..): a retried next() builds the same chunk (BUG)

    @Test
    public void testSplitByChunkSizeWithSupplierRetriesTheSameChunkAfterAFailingAdd() {
        for (final int failOn : new int[] { 1, 4, 5, 6, 10 }) {
            final AtomicInteger failures = new AtomicInteger();
            final IntFunction<List<Integer>> supplier = n -> new FailingOnceList(failures, failOn);

            final List<Object> chunks = drainWithRetry(oneToTen().split(3, supplier).iterator());

            assertEquals(Arrays.asList("FAIL", Arrays.asList(1, 2, 3), Arrays.asList(4, 5, 6), Arrays.asList(7, 8, 9), Arrays.asList(10)).toString(),
                    withFailFirst(chunks).toString(), "failOn=" + failOn);
            assertEquals(1 + 4, chunks.size(), "failOn=" + failOn);
        }
    }

    @Test
    public void testSplitByChunkSizeWithCollectorRetriesTheSameChunkAfterAFailingAccumulator() {
        for (final int failOn : new int[] { 1, 4, 5, 6, 10 }) {
            final List<Object> chunks = drainWithRetry(oneToTen().split(3, failingAccumulator(failOn)).iterator());

            assertEquals(Arrays.asList("FAIL", Arrays.asList(1, 2, 3), Arrays.asList(4, 5, 6), Arrays.asList(7, 8, 9), Arrays.asList(10)).toString(),
                    withFailFirst(chunks).toString(), "failOn=" + failOn);
            assertEquals(1 + 4, chunks.size(), "failOn=" + failOn);
        }
    }

    private static Collector<Integer, List<Integer>, List<Integer>> failingAccumulator(final int failOn) {
        final AtomicInteger failures = new AtomicInteger();
        return Collector.of(ArrayList::new, (list, e) -> {
            list.add(e);
            if (e == failOn && failures.getAndIncrement() == 0) {
                throw new IllegalStateException("accumulator fails once on " + failOn);
            }
        }, (a, b) -> {
            a.addAll(b);
            return a;
        });
    }

    @Test
    public void testIteratorSplitStartsAfterTheElementPassedToAFailingAccumulator() {
        final Stream<Integer> source = Stream.of(oneToTen().toList().iterator());
        try (var chunks = source.split(3, failingAccumulator(5))) {
            assertEquals(List.of(List.of(1, 2, 3), "FAIL", List.of(6, 7, 8), List.of(9, 10)), drainWithRetry(chunks.iterator()));
        }
    }

    /** Moves the single "FAIL" entry to the front, so that the chunks can be compared regardless of where it failed. */
    private static List<Object> withFailFirst(final List<Object> chunks) {
        final List<Object> result = new ArrayList<>();

        for (final Object chunk : chunks) {
            if ("FAIL".equals(chunk)) {
                result.add(0, chunk);
            } else {
                result.add(chunk);
            }
        }

        return result;
    }

    @Test
    public void testSplitByChunkSizeWithAFailingSupplierOrFinisherConsumesNothingOrTheChunk() {
        final AtomicInteger calls = new AtomicInteger();
        final IntFunction<List<Integer>> failingSecondSupplier = n -> {
            if (calls.incrementAndGet() == 2) {
                throw new IllegalStateException("supplier fails once");
            }

            return new ArrayList<>(n);
        };

        // A failing supplier consumes nothing: the retry returns the same chunk.
        assertEquals("[[1, 2, 3], FAIL, [4, 5, 6], [7, 8, 9], [10]]", drainWithRetry(oneToTen().split(3, failingSecondSupplier).iterator()).toString());

        // A failing finisher runs after the chunk was read: that chunk is gone, the next call returns the following one
        // (unchanged).
        for (final Stream<Integer> source : List.of(oneToTen(), Stream.of(oneToTen().toList().iterator()))) {
            final AtomicInteger finisherCalls = new AtomicInteger();
            final Collector<Integer, ?, List<Integer>> failingSecondFinisher = java.util.stream.Collectors
                    .collectingAndThen(java.util.stream.Collectors.toList(), list -> {
                        if (finisherCalls.incrementAndGet() == 2) {
                            throw new IllegalStateException("finisher fails once");
                        }

                        return list;
                    });

            try (var chunks = source.split(3, failingSecondFinisher)) {
                assertEquals(List.of(List.of(1, 2, 3), "FAIL", List.of(7, 8, 9), List.of(10)), drainWithRetry(chunks.iterator()));
            }
        }
    }

    @Test
    public void testSplitByChunkSizeUnchangedWithoutFailure() {
        for (int len = 0; len <= 9; len++) {
            final Integer[] a = new Integer[len + 2];
            a[0] = -1;
            a[len + 1] = -2;

            final List<Integer> expectedAll = new ArrayList<>();

            for (int i = 0; i < len; i++) {
                a[i + 1] = i;
                expectedAll.add(i);
            }

            for (int chunkSize = 1; chunkSize <= 4; chunkSize++) {
                final List<List<Integer>> expected = new ArrayList<>();

                for (int from = 0; from < len; from += chunkSize) {
                    expected.add(expectedAll.subList(from, Math.min(len, from + chunkSize)));
                }

                assertEquals(expected, Stream.of(a, 1, len + 1).split(chunkSize, ArrayList::new).toList(), "len=" + len + ", chunkSize=" + chunkSize);
                assertEquals(expected, Stream.of(a, 1, len + 1).split(chunkSize, java.util.stream.Collectors.toList()).toList(),
                        "len=" + len + ", chunkSize=" + chunkSize);
                assertEquals(expected.size(), Stream.of(a, 1, len + 1).split(chunkSize, ArrayList::new).count());
                assertEquals(expected.isEmpty() ? expected : expected.subList(1, expected.size()),
                        Stream.of(a, 1, len + 1).split(chunkSize, java.util.stream.Collectors.toList()).skip(1).toList());

                // The supplier is asked for a collection of the exact chunk length.
                final List<Integer> sizes = new ArrayList<>();
                Stream.of(a, 1, len + 1).split(chunkSize, n -> {
                    sizes.add(n);
                    return new ArrayList<>(n);
                }).forEach(c -> {
                });

                final List<Integer> expectedSizes = new ArrayList<>();
                expected.forEach(c -> expectedSizes.add(c.size()));
                assertEquals(expectedSizes, sizes);
            }
        }
    }

    @Test
    public void testSplitByChunkSizeRetryAtTheEndOfTheSource() {
        final AtomicInteger failures = new AtomicInteger();
        final IntFunction<List<Integer>> supplier = n -> new FailingOnceList(failures, 10);
        final Iterator<List<Integer>> iter = oneToTen().split(4, supplier).iterator();

        assertEquals(Arrays.asList(1, 2, 3, 4), iter.next());
        assertEquals(Arrays.asList(5, 6, 7, 8), iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals(Arrays.asList(9, 10), iter.next());
        assertFalse(iter.hasNext());
    }
}
