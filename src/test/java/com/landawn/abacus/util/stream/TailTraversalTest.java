package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.InternalUtil;

@Tag("unit")
class TailTraversalTest {
    private static Stream<Integer> select(final String operation, final Stream<Integer> stream) {
        return switch (operation) {
            case "skip" -> stream.skipLast(2);
            case "take" -> stream.takeLast(2);
            case "top" -> stream.top(2);
            default -> throw new AssertionError(operation);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = { "skip", "take", "top" })
    void aFailedSourceProbeCanRetryWithTheBufferedPrefixIntact(final String operation) {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final Iterator<Integer> source = new Iterator<>() {
            private final List<Integer> input = Arrays.asList(null, 7, 2, 1, 5);
            private boolean attempted;
            private int index;

            @Override
            public boolean hasNext() {
                if (index == 2 && !attempted) {
                    attempted = true;
                    active.get().next();
                }
                return index < input.size();
            }

            @Override
            public Integer next() {
                return input.get(index++);
            }
        };

        try (Stream<Integer> result = select(operation, Stream.of(source))) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            assertThrows(IllegalStateException.class, cursor::hasNext);
            final List<Integer> tail = new ArrayList<>(cursor.toList());
            if (operation.equals("top")) {
                tail.sort(Comparator.naturalOrder());
                assertEquals(List.of(5, 7), tail);
            } else {
                assertEquals(operation.equals("take") ? List.of(1, 5) : Arrays.asList(null, 7, 2), tail);
            }
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void sourceAndComparatorCallbacksCannotRestartSelection() {
        checkSelection(probe -> Stream.of(1, 5, 4, 2).top(2, (a, b) -> {
            probe.run();
            return Integer.compare(a, b);
        }));
        checkSelection(probe -> Stream.of(List.of(1, 5, 4, 2).iterator()).top(2, (a, b) -> {
            probe.run();
            return Integer.compare(a, b);
        }));
        checkSelection(probe -> IntStream.of(1, 5, 4, 2).top(2, (a, b) -> {
            probe.run();
            return Integer.compare(a, b);
        }));
        checkSelection(probe -> LongStream.of(1, 5, 4, 2).onEach(x -> probe.run()).top(2, Long::compare));
        checkSelection(probe -> ShortStream.of((short) 1, (short) 5, (short) 4, (short) 2).onEach(x -> probe.run()).top(2));
        checkSelection(probe -> FloatStream.of(1, 5, 4, 2).onEach(x -> probe.run()).top(2));
        checkSelection(probe -> DoubleStream.of(1, 5, 4, 2).onEach(x -> probe.run()).top(2));
        checkSelection(probe -> IntStream.rangeClosed(1, 5).onEach(x -> probe.run()).top(2));
    }

    private static void checkSelection(final Function<Runnable, ? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory) {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Runnable probe = () -> {
            if (calls.getAndIncrement() == 0) {
                final IteratorEx<?> cursor = active.get();
                cursor.advance(0);
                assertThrows(IllegalStateException.class, cursor::hasNext);
                assertThrows(IllegalStateException.class, cursor::next);
                assertThrows(IllegalStateException.class, cursor::count);
                assertThrows(IllegalStateException.class, () -> cursor.advance(1));
            }
        };
        try (var result = factory.apply(probe)) {
            assertEquals(0, calls.get());
            final IteratorEx<?> cursor = (IteratorEx<?>) result.iterator();
            active.set(cursor);
            final List<Integer> values = new ArrayList<>();
            while (cursor.hasNext()) {
                values.add(((Number) cursor.next()).intValue());
            }
            values.sort(Comparator.naturalOrder());
            assertEquals(List.of(4, 5), values);
            assertTrue(calls.get() > 0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "skip", "take", "top" })
    void closingInHasNextStopsTheReadEvenForATerminalCount(final String operation) {
        for (final boolean count : new boolean[] { false, true }) {
            final AtomicReference<Stream<Integer>> active = new AtomicReference<>();
            final Iterator<Integer> source = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    active.get().close();
                    return true;
                }

                @Override
                public Integer next() {
                    throw new AssertionError("Read after close");
                }
            };
            try (Stream<Integer> result = select(operation, Stream.of(source))) {
                active.set(result);
                if (count) {
                    assertEquals(0, result.count());
                } else {
                    final ObjIteratorEx<Integer> cursor = result.iteratorEx();
                    assertFalse(cursor.hasNext());
                    assertThrows(NoSuchElementException.class, cursor::next);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "natural", "custom", "sorted" })
    void primitiveHeapsAndSortedWindowsStopAfterTheClosingProbe(final String path) {
        final AtomicReference<IntStream> active = new AtomicReference<>();
        final IntIterator source = new IntIterator() {
            @Override
            public boolean hasNext() {
                active.get().close();
                return true;
            }

            @Override
            public int nextInt() {
                throw new AssertionError("Read after close");
            }
        };

        final IntStream input = new IteratorIntStream(source, path.equals("sorted"), null);
        try (IntStream result = path.equals("custom") ? input.top(2, Integer::compare) : input.top(2)) {
            active.set(result);
            final IntIteratorEx cursor = result.iteratorEx();
            assertFalse(cursor.hasNext());
            assertThrows(NoSuchElementException.class, cursor::nextInt);
        }
    }

    @Test
    void kthLargestHandlesNullCandidatesOversizedRanksAndComparatorFailures() {
        final List<Integer> input = Arrays.asList(null, 4, 1, 3, 1);
        assertEquals(4, Stream.of(input.iterator()).kthLargest(2, Comparator.nullsLast(Integer::compareTo)).get());
        assertThrows(NullPointerException.class, () -> Stream.of(input.iterator()).kthLargest(1, Comparator.nullsLast(Integer::compareTo)));
        assertTrue(Stream.of(input.iterator()).kthLargest(Integer.MAX_VALUE, Comparator.nullsLast(Integer::compareTo)).isEmpty());

        final AtomicInteger closes = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("comparison");
        final Stream<Integer> result = Stream.of(input.iterator()).onClose(closes::incrementAndGet);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> result.kthLargest(2, (a, b) -> {
            throw failure;
        })));
        result.close();
        assertEquals(1, closes.get());
    }

    @Test
    void aFailedComparisonCannotEvictAnEarlierCandidate() {
        // The third comparison places 1 after a hypothetical removal of the old minimum.
        // On retry the source has delivered 1, but both earlier candidates must still be present.
        final IllegalArgumentException failure = new IllegalArgumentException("comparison");
        final AtomicInteger calls = new AtomicInteger();
        final Comparator<Integer> comparator = (x, y) -> {
            if (calls.incrementAndGet() == 3) {
                throw failure;
            }
            return Comparator.nullsFirst(Integer::compareTo).compare(x, y);
        };

        try (Stream<Integer> result = Stream.of(Arrays.asList(null, 2, 1).iterator()).top(2, comparator)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
            assertEquals(Arrays.asList(null, 2), cursor.toList());
        }

        calls.set(0);
        try (IntStream result = IntStream.of(IntIterator.of(0, 2, 1)).top(2, comparator)) {
            final IntIteratorEx cursor = result.iteratorEx();
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::nextInt));
            assertArrayEquals(new int[] { 0, 2 }, cursor.toArray());
        }
    }

    @Test
    void closingInAComparisonPreventsTheNextCallback() {
        final AtomicReference<IntStream> active = new AtomicReference<>();
        final AtomicInteger comparisons = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();

        try (IntStream result = IntStream.of(1, 4, 2, 6, 3, 5).onEach(x -> reads.incrementAndGet()).top(3, (a, b) -> {
            if (comparisons.incrementAndGet() == 3) {
                active.get().close();
            }
            return Integer.compare(a, b);
        })) {
            active.set(result);
            assertFalse(result.iteratorEx().hasNext());
            assertEquals(3, comparisons.get());
            assertEquals(4, reads.get());
        }
    }

    @Test
    void aPlainListCursorReadsItsOwnStorageEvenOnASubclass() {
        final List<Integer> values = new ArrayList<>(List.of(3, 4, 5)) {
            @Override
            public int size() {
                throw new AssertionError("Unexpected call to size");
            }

            @Override
            public Integer get(final int index) {
                throw new AssertionError("Unexpected call to get");
            }
        };
        final Iterator<Integer> input = values.iterator();
        assertTrue(InternalUtil.isPlainListIterator(input));
        assertEquals(2, Stream.of(input).takeLast(2).count());
        assertFalse(input.hasNext());
        assertFalse(InternalUtil.isPlainListIterator(java.util.Collections.unmodifiableList(values).iterator()));
    }

    @Test
    void anAcceptedPrimitiveUsesTheSameBoxAcrossHeapComparisons() {
        final List<Integer> compared = new ArrayList<>();
        try (IntStream result = IntStream.of(IntIterator.of(1_000, 3_000, 2_000)).top(2, (x, y) -> {
            if (x == 2_000) {
                compared.add(x);
            }
            return Integer.compare(x, y);
        })) {
            assertArrayEquals(new int[] { 2_000, 3_000 }, result.iteratorEx().toArray());
        }
        assertEquals(2, compared.size());
        assertSame(compared.get(0), compared.get(1));
    }

    @Test
    void aCountCanStopAtTheFirstClosingTransformation() {
        final AtomicReference<Stream<Integer>> active = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        try (Stream<Integer> result = Stream.of(List.of(1, 2, 3).iterator()).onEach(x -> {
            reads.incrementAndGet();
            active.get().close();
        }).takeLast(2)) {
            active.set(result);
            assertEquals(0, result.count());
            assertEquals(1, reads.get());
        }
    }

    @Test
    void skipLastCanFinishAnAlreadyPromisedRead() {
        final AtomicReference<Stream<Integer>> active = new AtomicReference<>();
        final AtomicReference<ObjIteratorEx<Integer>> reading = new AtomicReference<>();
        try (Stream<Integer> result = Stream.of(1, 2, 3, 4).onEach(x -> {
            if (x == 3) {
                active.get().close();
                assertFalse(reading.get().hasNext());
                assertThrows(NoSuchElementException.class, reading.get()::next);
            }
        }).skipLast(2)) {
            active.set(result);
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            reading.set(cursor);
            assertTrue(cursor.hasNext());
            assertEquals(1, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "take", "top" })
    void sourceCleanupCanObserveTheCompletedSelection(final String operation) {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> source = Stream.of(List.of(1, 2, 3).iterator()).onClose(() -> {
            closes.incrementAndGet();
            assertTrue(active.get().hasNext());
        });
        try (Stream<Integer> result = select(operation, source)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            assertTrue(cursor.hasNext());
            assertEquals(1, closes.get());
            assertEquals(2, cursor.count());
        }
        assertEquals(1, closes.get());
    }

    @Test
    void directTailsCanExposeASmallSliceOfTheEntireLongDomain() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final int length = Integer.MAX_VALUE;
            final long max = Long.MAX_VALUE;
            final long min = Long.MIN_VALUE;
            assertEquals(max - length + 1, LongStream.rangeClosed(min, max).boxed().takeLast(length).first().get());
            assertEquals(min + length - 1, LongStream.rangeClosed(min, max).boxed().reversed().takeLast(length).first().get());
            assertEquals(List.of(max - 8, max - 7), LongStream.rangeClosed(min, max).boxed().rotated(7).takeLast(length).skip(length - 2L).toList());
            assertEquals(max - length + 1, LongStream.rangeClosed(min, max).boxed().top(length).first().get());
            assertEquals(List.of(5L, 5L), LongStream.repeat(5, max).boxed().rotated(4).top(length).limit(2).toList());
            assertEquals(Arrays.asList(null, null), Stream.repeat(null, max).top(2).toList());
            assertThrows(IllegalStateException.class, () -> Stream.repeat("x", max).takeLast(length).toCollection(ArrayList::new));
        });
    }

    @Test
    void detachedTailKeepsPartialRotationsAndCanRetryAnIncompatibleArray() {
        final Stream<Integer> input = IntStream.range(0, 100).boxed().rotated(10);
        final ObjIteratorEx<Integer> cursor = input.iteratorEx();
        cursor.advance(4);
        final Stream<Integer> reordered = input.rotated(-6).reversed();
        final ObjIteratorEx<Integer> before = reordered.iteratorEx();
        try (Stream<Integer> tail = reordered.takeLast(16)) {
            final ObjIteratorEx<Integer> result = tail.iteratorEx();
            assertTrue(result.hasNext());
            assertFalse(cursor.hasNext());
            assertFalse(before.hasNext());
            assertThrows(ArrayStoreException.class, () -> result.toArray(new String[0]));
            assertEquals(15, result.next());
            result.advance(11);
            assertArrayEquals(new Integer[] { 3, 2, 1, 0, null }, result.toArray(new Integer[5]));
            assertFalse(result.hasNext());
        }
    }

    @Test
    void advancingPastALastMapperRefillsItsSharedInput() {
        final Stream<Long> input = LongStream.range(0, 6).boxed();
        final ObjIteratorEx<Long> source = input.iteratorEx();
        final Stream<Long> filtered = input.dropWhile(value -> false);
        final ObjIteratorEx<Long> peer = filtered.iteratorEx();
        final List<Long> seen = new ArrayList<>();

        try (Stream<Long> output = filtered.onLast(seen::add).intersperse(-1L)) {
            final ObjIteratorEx<Long> cursor = output.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(0L, peer.next());
            cursor.advance(1);

            // Reading 1 must leave 2 in the filter's lookahead even when a peer took 0.
            assertEquals(3L, source.next());
            assertEquals(List.of(-1L, 2L, -1L, 4L, -1L, 5L), cursor.toList());
            assertEquals(List.of(5L), seen);
        }
    }

    @Test
    void advancingNestedLookaheadsLeavesBothFinalCallbacksForDelivery() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final List<Long> seen = new ArrayList<>();
            final long max = Long.MAX_VALUE;
            final Stream<Long> input = LongStream.rangeClosed(Long.MIN_VALUE, max).boxed().onLast(seen::add);
            try (Stream<Long> output = input.skipLast(2).skipLast(3).onLast(seen::add)) {
                final ObjIteratorEx<Long> cursor = output.iteratorEx();
                cursor.advance(max);
                assertEquals(-1L, cursor.next());
                cursor.advance(max - 5);
                assertTrue(seen.isEmpty());
                assertEquals(max - 5, cursor.next());
                assertFalse(cursor.hasNext());
                assertEquals(List.of(max, max - 5), seen);
            }
        });
    }

    @Test
    void sharedLookaheadRetainsOnlyThePositionsObservedByThisIterator() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final long start = Long.MIN_VALUE;
            final int width = Integer.MAX_VALUE;
            final Stream<Long> source = LongStream.rangeClosed(start, Long.MAX_VALUE).boxed();
            final ObjIteratorEx<Long> alias = source.iteratorEx();
            try (Stream<Long> output = source.skipLast(width)) {
                final ObjIteratorEx<Long> cursor = output.iteratorEx();
                assertTrue(cursor.hasNext());
                assertEquals(start + width, alias.next());
                assertEquals(start, cursor.next());
                assertEquals(start + width + 2, alias.next());

                // Both alias reads left holes in the series. The queued prefix spans the first hole.
                cursor.advance(width - 1L);
                assertEquals(start + width + 1, cursor.next());
                assertEquals(start + width + 3, cursor.next());
                assertEquals(Long.MAX_VALUE - width, output.last().get());
                assertFalse(alias.hasNext());
            }
        });
    }

    @Test
    void largeLookaheadSupportsRotationsRepetitionsAndOverflowRetries() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final long min = Long.MIN_VALUE;
            final long max = Long.MAX_VALUE;
            final int width = Integer.MAX_VALUE;
            assertEquals(max - width - 7, LongStream.rangeClosed(min, max).boxed().rotated(7).skipLast(width).last().get());
            assertEquals(max, LongStream.rangeClosed(min, max).boxed().takeLast(width).last().get());
            assertEquals(Arrays.asList(null, null), Stream.repeat(null, max).skipLast(width).limit(2).toList());
            assertThrows(IllegalStateException.class, () -> Stream.repeat(1, max).skipLast(width).toList());

            try (Stream<Long> output = LongStream.rangeClosed(min, max).boxed().skipLast(width)) {
                final ObjIteratorEx<Long> cursor = output.iteratorEx();
                assertThrows(ArithmeticException.class, cursor::count);
                assertEquals(min, cursor.next());
                cursor.advance(max);
                assertEquals(0L, cursor.next());
                assertEquals(max - width, cursor.count());
            }
        });
    }

    @Test
    void aCloseHandlerCanConsumeAPublishedTopCandidateEvenWhenCounting() {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> source = Stream.repeat(10, 100).onClose(() -> {
            closes.incrementAndGet();
            assertEquals(64, active.get().remainingForCount());
            assertEquals(10, active.get().next());
        });
        try (Stream<Integer> top = source.top(64)) {
            active.set(top.iteratorEx());
            assertEquals(63, top.count());
        }
        assertEquals(1, closes.get());
    }
}
