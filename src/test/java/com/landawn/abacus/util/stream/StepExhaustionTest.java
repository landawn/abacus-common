package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.IntIterator;

@Tag("unit")
class StepExhaustionTest {
    // A resource-backed source can release its cursor on the first false response.
    private static Iterator<Integer> source(final int size) {
        return new Iterator<>() {
            private int cursor;
            private boolean closed;

            @Override
            public boolean hasNext() {
                if (closed) {
                    throw new AssertionError("source probed after exhaustion");
                }

                closed = cursor == size;
                return !closed;
            }

            @Override
            public Integer next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }

                return ++cursor;
            }
        };
    }

    @Test
    void stepStopsInsideAGapAndAtAnExactBoundary() {
        for (final long step : new long[] { 2, 3, 5, Long.MAX_VALUE }) {
            for (int size = 0; size <= 8; size++) {
                final int n = size;
                final List<Integer> expected = java.util.stream.IntStream.rangeClosed(1, n).filter(i -> (i - 1) % step == 0).boxed().toList();

                assertEquals(expected, Stream.of(source(n)).step(step).toList());
                assertEquals(expected, Stream.of(source(n)).map(i -> i).step(step).toList());
                assertEquals(expected, Stream.defer(() -> Stream.of(source(n))).limit(20).step(step).toList());
                assertEquals(expected, IntStream.of(IntIteratorEx.from(source(n))).step(step).boxed().toList());

                try (Stream<Integer> stream = Stream.of(source(n)).step(step)) {
                    final Iterator<Integer> it = stream.iterator();
                    expected.forEach(value -> assertEquals(value, it.next()));
                    assertFalse(it.hasNext());
                    assertFalse(it.hasNext());
                    assertThrows(NoSuchElementException.class, it::next);
                }
            }
        }
    }

    @Test
    void primitiveStepsRememberExhaustionThroughALimit() {
        for (final long step : new long[] { 2, 5, Long.MAX_VALUE }) {
            assertEquals(1, Stream.of(source(1)).mapToByte(Integer::byteValue).limit(10).step(step).count());
            assertEquals(1, Stream.of(source(1)).mapToChar(i -> (char) i.intValue()).limit(10).step(step).count());
            assertEquals(1, Stream.of(source(1)).mapToShort(Integer::shortValue).limit(10).step(step).count());
            assertEquals(1, Stream.of(source(1)).mapToInt(Integer::intValue).limit(10).step(step).count());
            assertEquals(1, Stream.of(source(1)).mapToLong(Integer::longValue).limit(10).step(step).count());
            assertEquals(1, Stream.of(source(1)).mapToFloat(Integer::floatValue).limit(10).step(step).count());
            assertEquals(1, Stream.of(source(1)).mapToDouble(Integer::doubleValue).limit(10).step(step).count());
        }
    }

    @Test
    void primitiveStepStopsInsideALongGap() {
        final IntIterator input = new IntIterator() {
            private final Iterator<Integer> source = source(1027);

            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public int nextInt() {
                return source.next();
            }
        };

        assertEquals(1, IntStream.of(input).step(4097).count());
        assertEquals(1, Stream.of(source(1027)).mapToInt(i -> i).step(4097).count());
    }

    private static Stream<Integer> countedSeries(final AtomicInteger reads) {
        return Stream.of(new ObjIteratorEx<Integer>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                return cursor < 8192;
            }

            @Override
            public Integer next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                reads.incrementAndGet();
                return ++cursor;
            }

            @Override
            long remainingForCount() {
                return 8192 - cursor;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n > 0) {
                    cursor += (int) Math.min(n, remainingForCount());
                }
            }
        });
    }

    @Test
    void steppingOverASeekableSeriesKeepsTheLastGapLazy() {
        for (final boolean probe : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final Stream<Integer> source = countedSeries(reads);
            final ObjIteratorEx<Integer> raw = source.iteratorEx();
            try (Stream<Integer> stepped = source.step(3)) {
                final ObjIteratorEx<Integer> cursor = stepped.iteratorEx();
                assertEquals(1, cursor.next());
                if (probe) {
                    assertTrue(cursor.hasNext());
                }
                cursor.advance(2_000);
                // The 2,001st selected value was 6,001. The two unselected values
                // after it must remain visible through an earlier source alias.
                assertEquals(6_002, raw.next());
                assertEquals(6_005, cursor.next());
                assertTrue(reads.get() < 8, "skipping selected values walked the source");
            }
        }
    }

    @Test
    void countingAStepRechecksTheSizeAfterPendingCallbacksAndSkips() {
        for (int mode = 0; mode < 4; mode++) {
            final AtomicInteger reads = new AtomicInteger();
            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> source = countedSeries(reads);
            final ObjIteratorEx<Integer> raw = source.iteratorEx();
            final Stream<Integer> input = source.skip(3).onFirst(seen::add).onLast(seen::add);
            try (Stream<Integer> stepped = input.step(3)) {
                final ObjIteratorEx<Integer> cursor = stepped.iteratorEx();
                if (mode >= 2) {
                    assertEquals(4, cursor.next());
                }
                assertEquals(mode < 2 ? 2_730 : 2_729, (mode & 1) == 0 ? stepped.count() : cursor.count());
                assertFalse(cursor.hasNext());
                assertFalse(raw.hasNext());
                assertEquals(List.of(4, 8192), seen);
                assertTrue(reads.get() < 16, "the step walked " + reads + " elements in mode " + mode);
            }
        }
    }

    @Test
    void skippingSteppedValuesLeavesTheFinalInputForItsCallback() {
        for (final boolean nested : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> source = countedSeries(reads).onLast(seen::add);
            try (Stream<Integer> stepped = nested ? source.step(2).step(3) : source.step(6)) {
                final ObjIteratorEx<Integer> cursor = stepped.iteratorEx();
                cursor.advance(1_365);
                assertTrue(seen.isEmpty());
                assertEquals(8_191, cursor.next());
                assertTrue(seen.isEmpty(), "the last value falls in the trailing gap");
                assertFalse(cursor.hasNext());
                assertEquals(List.of(8_192), seen);
                assertTrue(reads.get() < 8, "skipping an interior run read " + reads + " elements");
            }
        }
    }

    @Test
    void countingStepsOverGroupsOrTailsAvoidsReadingEveryValue() {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicInteger reads = new AtomicInteger();
            final Stream<Integer> source = countedSeries(reads);
            final ObjIteratorEx<Integer> cursor = source.iteratorEx();
            final Stream<?> groups = switch (mode) {
                case 0 -> source.split(3);
                case 1 -> source.sliding(4, 3);
                default -> source.skipLast(2);
            };
            assertEquals(mode < 2 ? 1_366 : 4_095, groups.step(2).count());
            assertFalse(cursor.hasNext());
            assertTrue(reads.get() < 16, "count walked " + reads + " inputs in mode " + mode);
        }
    }

    @Test
    void skippingAHiddenPartialGroupConsumesTheTrailingStepGap() {
        for (final int length : new int[] { 14, 16, 18 }) {
            final Stream<Integer> source = Stream.range(0, length);
            final ObjIteratorEx<Integer> raw = source.iteratorEx();
            try (Stream<List<Integer>> groups = source.step(2).split(3).step(2)) {
                final ObjIteratorEx<List<Integer>> cursor = groups.iteratorEx();
                cursor.advance(2);
                // A partial third group has read through EOF. A full one has only read up to its last selected value.
                if (length == 18) {
                    assertEquals(17, raw.next());
                }
                assertFalse(raw.hasNext(), "length " + length);
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void skippingThroughTwoDeferredTailsPreservesTheLookaheadAndFirstHook() {
        final AtomicInteger reads = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();
        final Stream<Integer> source = countedSeries(reads);
        final ObjIteratorEx<Integer> raw = source.iteratorEx();
        final Stream<Integer> firstTail = source.skipLast(2);
        final ObjIteratorEx<Integer> first = firstTail.iteratorEx();
        final Stream<Integer> nested = Stream.defer(() -> Stream.defer(() -> firstTail.skipLast(2)));
        try (Stream<Integer> result = nested.skip(5_120).onFirst(seen::add).step(5)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            assertEquals(5_121, cursor.next());
            assertEquals(List.of(5_121), seen);
            assertEquals(5_126, raw.next());
            assertEquals(5_124, first.next());
            assertEquals(5_128, cursor.next());
            assertTrue(reads.get() < 32, "the skip walked " + reads + " values");
        }
    }

    @Test
    void skippingBeforeALastHookRetainsTheProbeForTheFollowingValue() {
        for (final boolean filtered : new boolean[] { false, true }) {
            final Stream<Integer> source = Stream.range(0, 12);
            final ObjIteratorEx<Integer> raw = source.iteratorEx();
            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> input = filtered ? source.dropWhile(x -> x < 0) : source.step(3);
            try (Stream<Integer> result = input.onLast(seen::add)) {
                final ObjIteratorEx<Integer> cursor = result.iteratorEx();
                cursor.advance(2);
                assertTrue(seen.isEmpty());
                // The dropWhile probe buffers a value. The step probe crosses the gap but leaves the value unread.
                assertEquals(filtered ? 3 : 6, raw.next());
                assertEquals(filtered ? 2 : 7, cursor.next());
                cursor.count();
                assertEquals(filtered ? List.of(11) : List.of(10), seen);
            }
        }
    }

    @Test
    void materializingAShortTailSeeksOnlyPastValuesThatCannotBeReturned() {
        for (final boolean limited : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> source = countedSeries(reads);
            final ObjIteratorEx<Integer> raw = source.iteratorEx();
            final Stream<Integer> selected = source.skip(3).onFirst(seen::add).onLast(seen::add).step(3);
            final Stream<Integer> input = limited ? selected.limit(2_000) : selected;
            final List<Integer> tail = input.skipLast(2).takeLast(4).toList();
            if (limited) {
                assertEquals(List.of(5_986, 5_989, 5_992, 5_995), tail);
                assertEquals(List.of(4), seen);
                assertEquals(6_002, raw.next());
            } else {
                assertEquals(List.of(8_176, 8_179, 8_182, 8_185), tail);
                assertEquals(List.of(4, 8_192), seen);
                assertFalse(raw.hasNext());
            }
            assertTrue(reads.get() < 32, "the tail walked " + reads + " values");
        }
    }

    @Test
    void aStrideAcrossALastHookRetainsItsInnerProbe() {
        final List<Integer> seen = new ArrayList<>();
        final Stream<Integer> source = Stream.range(0, 20);
        final ObjIteratorEx<Integer> raw = source.iteratorEx();
        try (Stream<Integer> result = source.step(2).onLast(seen::add).step(3)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            cursor.advance(2);
            assertTrue(seen.isEmpty());
            assertEquals(8, raw.next(), "the inner probe after six has crossed seven");
            assertEquals(13, cursor.next());
            cursor.count();
            assertEquals(List.of(19), seen);
        }
    }

    @Test
    void advancingToTheStartOfASkippedRangeLeavesTheDropPending() {
        final Stream<Integer> source = Stream.range(0, 10);
        final ObjIteratorEx<Integer> raw = source.iteratorEx();
        try (Stream<Integer> result = source.skipRange(2, 5)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            cursor.advance(2);
            assertEquals(2, raw.next());
            assertEquals(6, cursor.next());
        }
    }

    @Test
    void materializingATailCanSkipLargeRunsWithoutSkippingTheirCloseHandlers() {
        final AtomicInteger reads = new AtomicInteger();
        final List<Integer> closed = new ArrayList<>();
        final Stream<Integer> first = countedSeries(reads).onClose(() -> closed.add(1));
        final Stream<Integer> second = countedSeries(reads).onClose(() -> closed.add(2));
        final Stream<Integer> last = Stream.of(9).onClose(() -> closed.add(3));
        assertEquals(List.of(8_189, 8_190, 8_191, 8_192), Stream.concat(first, second, last).skipLast(1).takeLast(4).toList());
        assertEquals(List.of(1, 2, 3), closed);
        assertTrue(reads.get() < 32, "the tail read " + reads + " values from the two long inputs");
    }

    @Test
    void aDelimiterProbePaysThePrecedingStepGap() {
        final Stream<Integer> source = Stream.range(0, 10);
        final ObjIteratorEx<Integer> raw = source.iteratorEx();
        try (Stream<Integer> values = source.step(2).intersperse(-1)) {
            final ObjIteratorEx<Integer> cursor = values.iteratorEx();
            cursor.advance(2); // zero and the delimiter before two
            assertEquals(2, raw.next(), "the delimiter has already confirmed the next selected value");
            assertEquals(3, cursor.next());
        }
    }

    @Test
    void interspersedPositionsDoNotConsumeTheValueAfterADelimiter() {
        for (final boolean consumeFirst : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final Stream<Integer> source = countedSeries(reads);
            final ObjIteratorEx<Integer> raw = source.iteratorEx();
            try (Stream<Integer> result = source.intersperse(0)) {
                final ObjIteratorEx<Integer> cursor = result.iteratorEx();
                if (consumeFirst) {
                    assertEquals(1, cursor.next());
                }
                cursor.advance(8_000);
                assertEquals(consumeFirst ? 4_002 : 4_001, raw.next());
                assertEquals(consumeFirst ? 0 : 4_002, cursor.next());
                assertEquals(consumeFirst ? 8_379 : 8_380, cursor.count());
                assertFalse(cursor.hasNext());
                assertFalse(raw.hasNext());
                assertTrue(reads.get() < 8, "interspersed skip and count walked " + reads + " values");
            }
        }
    }

    @Test
    void deepDelimiterChainsReleaseGuardsAfterFailedProbesAndReads() {
        final int depth = 16_384;
        final AtomicInteger probes = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicReference<ObjIteratorEx<Integer>> outer = new AtomicReference<>();
        final IllegalArgumentException failure = new IllegalArgumentException();
        Stream<Integer> stream = Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 3) {
                    assertThrows(IllegalStateException.class, outer.get()::next);
                    throw failure;
                }
                return true;
            }

            @Override
            public Integer next() {
                if (reads.getAndIncrement() == 0) {
                    throw failure;
                }
                return 11;
            }
        });
        for (int i = 1; i <= depth; i++) {
            stream = stream.intersperse(-i);
        }

        try (Stream<Integer> result = stream) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            outer.set(cursor);
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::next));
            assertEquals(0, reads.get());
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::next));
            assertEquals(11, cursor.next());
            assertEquals(-depth, cursor.next());
            assertEquals(1 - depth, cursor.next());
            assertEquals(2, reads.get());
            // Each attempted source read probes all stages. The two delimiters probe one and two.
            assertEquals(3 + 2 * depth + 1 + 2, probes.get());
        }
    }

    @Test
    void aTailSeekCarriesPendingDelimitersAcrossLongBoundaries() {
        final int depth = 258;
        Stream<Integer> stream = Stream.of(1, 2, 3);
        for (int i = 1; i <= depth; i++) {
            stream = stream.intersperse(-i);
        }

        try (Stream<Integer> result = stream) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            assertEquals(1, cursor.next());
            cursor.advance(Long.MAX_VALUE);
            assertEquals(List.of(2 - depth, -depth, 1 - depth, -depth, 3), result.takeLast(5).toList());
        }
    }

    @Test
    void deepStepsCheckSizesBeforeConsumingAKnownInput() {
        final long max = Long.MAX_VALUE;
        try (Stream<Long> selected = alternatingSelections(LongStream.rangeClosed(Long.MIN_VALUE, max).boxed(), 0L)) {
            final ObjIteratorEx<Long> cursor = selected.iteratorEx();
            assertThrows(ArithmeticException.class, cursor::count);
            assertThrows(IllegalStateException.class, cursor::toList);
            assertThrows(IllegalStateException.class, cursor::toArray);
            assertEquals(Long.MIN_VALUE, cursor.next());
            assertEquals(Long.MIN_VALUE + 1, cursor.next());
        }
        try (Stream<Integer> result = alternatingSelections(Stream.repeat(7, max), 0).intersperse(3)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            assertThrows(ArithmeticException.class, cursor::count);
            assertEquals(7, cursor.next());
            assertEquals(3, cursor.next());
        }
    }

    @Test
    void selectedListCountsHonorTheLimitAfterAnInitialSkip() {
        final var raw = new ArrayList<>(List.of(1, 2, 3, 4, 5)).iterator();
        Stream<Integer> values = Stream.of(raw).skip(1).limit(3);
        final List<Integer> mutable = new ArrayList<>(List.of(1, 2, 3, 4));
        Stream<Integer> bounded = Stream.of(mutable.iterator()).skip(1).limit(3);
        for (int i = 0; i < 63; i++) {
            values = values.intersperse(0);
            bounded = bounded.intersperse(0);
        }
        assertEquals(3, values.step(Long.MAX_VALUE).count());
        assertEquals(5, raw.next());

        try (var selected = bounded.step(Long.MAX_VALUE)) {
            final var cursor = selected.iteratorEx();
            assertEquals(2, cursor.next());
            mutable.add(5);
            assertThrows(ConcurrentModificationException.class, cursor::count);
        }
    }

    @Test
    void skippingPendingSeparatorsLeavesCallbacksOnTheActualValues() {
        final List<Integer> seen = new ArrayList<>();
        Stream<Integer> mapped = Stream.of(1, 2, 3).onLast(seen::add);
        Stream<Integer> observed = Stream.of(List.of(4, 5, 6).iterator()).peek(seen::add);
        for (int i = 0; i < 63; i++) {
            mapped = mapped.intersperse(0);
            observed = observed.intersperse(0);
        }
        assertEquals(3, mapped.step(Long.MAX_VALUE).count());
        assertEquals(List.of(3), seen);
        assertEquals(Long.MAX_VALUE, observed.limit(Long.MAX_VALUE).count());
        assertEquals(List.of(3, 4), seen);
    }

    @Test
    void anArrayIsSeekableAfterTheFirstMapperAndAnOuterLimitRetainsTheListTail() {
        final List<Integer> seen = new ArrayList<>();
        final var raw = List.of(1, 2, 3, 4).iterator();
        Stream<Integer> mapped = Stream.of(1, 2, 3, 4).onFirst(seen::add);
        Stream<Integer> skipped = Stream.of(raw).skip(1);
        for (int i = 0; i < 63; i++) {
            mapped = mapped.intersperse(0);
            skipped = skipped.intersperse(0);
        }
        assertEquals(4, mapped.step(Long.MAX_VALUE).count());
        assertEquals(List.of(1), seen);
        // The limit stops within the first run of delimiters after 2.
        assertEquals(Long.MAX_VALUE, skipped.limit(Long.MAX_VALUE).count());
        assertEquals(3, raw.next());
    }

    @Test
    void deepListStepsSkipPendingDelimitersWithoutReadingPastTheLimit() {
        final var raw = new ArrayList<>(List.of(1, 2, 3)).iterator();
        Stream<Integer> values = Stream.of(raw);
        Stream<Integer> tail = Stream.of(List.of(1, 2, 3).iterator());
        for (int i = 0; i < 128; i++) {
            values = values.intersperse(0);
            tail = tail.intersperse(0);
        }
        assertEquals(Long.MAX_VALUE, alternatingSelections(values, -1).limit(Long.MAX_VALUE).count());
        assertEquals(2, raw.next());
        assertEquals(3, alternatingSelections(tail, -1).last().get());
    }

    private static <T> Stream<T> alternatingSelections(Stream<T> values, final T delimiter) {
        for (int i = 0; i < 8_192; i++) {
            values = values.intersperse(delimiter).step(2);
        }
        return values;
    }

    @Test
    void deepAlternatingStepsPreserveTheArrayAndListElements() {
        assertEquals(0, alternatingSelections(Stream.empty(), 0).count());
        final List<Integer> expected = List.of(1, 2, 3, 4, 5);
        assertEquals(5, alternatingSelections(Stream.of(1, 2, 3, 4, 5), -1).count());
        assertEquals(expected, alternatingSelections(Stream.of(new ArrayList<>(expected)), null).toList());
        assertEquals(1, alternatingSelections(Stream.of(expected.iterator()), -1).first().get());
        assertEquals(5, alternatingSelections(Stream.of(expected), -1).last().get());
        assertEquals(expected, alternatingSelections(Stream.of(1, 2, 3, 4, 5), -1).toList());

        final var delimited = Stream.of(1, 2, 3, 4, 5).intersperse(0);
        final var inner = delimited.iteratorEx();
        try (var result = alternatingSelections(delimited.step(2), -1)) {
            assertEquals(1, result.iteratorEx().next());
            assertEquals(0, inner.next());
            assertEquals(List.of(0, 0, 0), result.toList());
        }

        final List<Integer> mutable = new ArrayList<>(expected);
        try (Stream<Integer> result = alternatingSelections(Stream.of(mutable.iterator()), -1)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            assertTrue(cursor.hasNext());
            mutable.add(6);
            assertThrows(ConcurrentModificationException.class, cursor::next);
        }
    }

    @Test
    void aRetainedDelimiterCursorCanChangeWhichPositionsSurviveTheStep() {
        final ObjIteratorEx<Integer> raw = ObjIteratorEx.of(1, 2, 3, 4, 5);
        final Stream<Integer> base = Stream.of(raw);
        final Stream<Integer> delimited = base.intersperse(0);
        final ObjIteratorEx<Integer> inner = delimited.iteratorEx();
        try (Stream<Integer> result = alternatingSelections(delimited.step(2), -1)) {
            final ObjIteratorEx<Integer> outer = result.iteratorEx();
            assertEquals(1, outer.next());
            assertEquals(0, inner.next());
            // Taking the pending delimiter changes the parity of the inner step.
            assertEquals(0, outer.next());
            assertEquals(3, raw.next());
            assertEquals(0, outer.next());
            assertEquals(5, raw.next());
            assertFalse(outer.hasNext());
            assertThrows(NoSuchElementException.class, outer::next);
        }
    }

    @Test
    void deepSelectionsKeepExactCountsAndPositionsUntilTheFinalStride() {
        final long max = Long.MAX_VALUE;
        assertEquals(6_148_914_691_236_517_206L, alternatingSelections(LongStream.rangeClosed(Long.MIN_VALUE, max).boxed(), 0L).step(3).count());
        assertThrows(ArithmeticException.class, () -> alternatingSelections(LongStream.rangeClosed(Long.MIN_VALUE, max).boxed(), 0L).step(2).count());
        assertEquals(max, alternatingSelections(LongStream.rangeClosed(Long.MIN_VALUE, max).boxed(), 0L).step(3).last().get());
        assertEquals(max - 1, alternatingSelections(LongStream.rangeClosed(Long.MIN_VALUE, max).boxed(), 0L).step(2).skip(max).first().get());

        // The stride product (2^63 - 1)^2 exceeds long, but fits twice in 2^127 gaps.
        Stream<Integer> expanded = Stream.of(-1, -2, -3);
        for (int i = 1; i <= 126; i++) {
            expanded = expanded.intersperse(i);
        }
        assertEquals(List.of(-1, 126, 125), expanded.step(max).step(max).toList());
    }

    @Test
    void deepStridesStopAtTheEndOfTheActualSource() {
        final ObjIteratorEx<Integer> raw = ObjIteratorEx.of(1, 2, 3);
        Stream<Integer> values = Stream.of(raw);
        Stream<Integer> stridedArray = Stream.of(1, 2, 3);
        for (int i = 0; i < 8_192; i++) {
            values = values.step(Long.MAX_VALUE);
            stridedArray = stridedArray.step(2);
        }

        assertEquals(List.of(1), stridedArray.toList());
        try (Stream<Integer> result = values) {
            final ObjIteratorEx<Integer> outer = result.iteratorEx();
            assertEquals(1, outer.next());
            assertTrue(raw.hasNext());
            assertFalse(outer.hasNext());
            assertFalse(raw.hasNext());
        }
    }

    @Test
    void lastRechecksTheCurrentRunAfterConcatenationAndPreservesTheLastHook() {
        final AtomicInteger reads = new AtomicInteger();
        final List<Integer> seen = new ArrayList<>();
        final Stream<Integer> stream = Stream.concat(Stream.of(-2, -1), countedSeries(reads)).skipRange(1, 3);
        assertEquals(8_192, stream.intersperse(0).intersperse(1).onLast(seen::add).last().get());
        assertEquals(List.of(8_192), seen);
        assertTrue(reads.get() < 32, "last walked " + reads + " source values");

        final List<Integer> items = new ArrayList<>(List.of(1, 2, 3));
        try (Stream<Integer> values = Stream.of(items.iterator()).intersperse(4).intersperse(5)) {
            assertEquals(1, values.iteratorEx().next());
            items.add(7);
            assertThrows(ConcurrentModificationException.class, values::last);
        }
    }

    @Test
    void seekingToTheLastSlidingWindowRetainsOverlapAndAnyFinalGap() {
        for (final int width : new int[] { 3, 6 }) {
            for (final int increment : new int[] { 1, 2, 3, 7, 11 }) {
                final AtomicInteger reads = new AtomicInteger();
                final List<Integer> seen = new ArrayList<>();
                final Stream<Integer> source = countedSeries(reads).onLast(seen::add);
                final int n = 8_192;
                int start = 0;
                while (start + Math.max(width, increment) < n) {
                    start += increment;
                }
                final List<Integer> expected = java.util.stream.IntStream.rangeClosed(start + 1, Math.min(start + width, n)).boxed().toList();
                assertEquals(expected, source.sliding(width, increment).last().get());
                assertEquals(List.of(n), seen);
                assertTrue(reads.get() < 48, "last window walked " + reads + " values");
            }
        }
    }

    @Test
    void aWindowJumpLeavesTheSharedCursorAtTheEndOfTheDiscardedWindow() {
        final Stream<Integer> source = Stream.range(0, 12);
        final ObjIteratorEx<Integer> raw = source.iteratorEx();
        try (Stream<List<Integer>> windows = source.sliding(5, 2)) {
            final ObjIteratorEx<List<Integer>> cursor = windows.iteratorEx();
            assertEquals(List.of(0, 1, 2, 3, 4), cursor.next());
            assertTrue(cursor.hasNext());
            assertEquals(2, cursor.skipBeforeLast(2));
            assertEquals(9, raw.next());
            assertEquals(List.of(6, 7, 8, 10, 11), cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void lastOfASteppedRangeKeepsThePendingGapAndConsumesTheFinalPartialStride() {
        final Stream<Integer> range = Stream.range(1, 13);
        final ObjIteratorEx<Integer> raw = range.iteratorEx();
        try (Stream<Integer> stepped = range.step(4)) {
            assertEquals(1, stepped.iteratorEx().next());
            assertEquals(2, raw.next());
            // The gap is still three values. The remaining selections are 6 and 10.
            assertEquals(10, stepped.last().get());
            assertFalse(raw.hasNext());
        }

        assertEquals(Long.MAX_VALUE - 1, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().step(2).last().get());
        assertEquals(Long.MAX_VALUE, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().step(3).last().get());
    }

    @Test
    void lastOfALimitedArrayCycleUsesOnlyTheRemainingBudget() {
        final Stream<Integer> cycle = Stream.of(10, 20, 30, 40, 50).cycled();
        final ObjIteratorEx<Integer> raw = cycle.iteratorEx();
        try (Stream<Integer> limited = cycle.limit(Long.MAX_VALUE)) {
            assertEquals(10, limited.iteratorEx().next());
            assertEquals(20, raw.next());
            assertEquals(30, limited.last().get());
            assertEquals(40, raw.next());
        }

        // Building the first round of a cached cycle must still invoke its callbacks.
        final List<Integer> seen = new ArrayList<>();
        assertEquals(20, Stream.of(10, 20, 30).peek(seen::add).cycled().limit(2).last().get());
        assertEquals(List.of(10, 20), seen);
    }

    @Test
    void aShortInnerStepConsumesItsTrailingGapWhenTheOuterStepChecksForMore() {
        final Stream<Integer> source = Stream.range(0, 11);
        final ObjIteratorEx<Integer> raw = source.iteratorEx();
        try (Stream<Integer> stepped = source.step(3).step(4_096)) {
            final ObjIteratorEx<Integer> cursor = stepped.iteratorEx();
            assertEquals(0, cursor.next());
            assertFalse(cursor.hasNext());
            assertFalse(raw.hasNext(), "the final partial gap still belongs to the completed scan");
        }
    }

    @Test
    void aSteppedCycleCanCrossMoreThanLongMaxSourceElements() throws Exception {
        CompletableFuture.runAsync(() -> {
            for (final boolean array : new boolean[] { true, false }) {
                final Stream<Integer> source = array ? Stream.of(0, 1, 2, 3, 4) : Stream.of(List.of(0, 1, 2, 3, 4).iterator());
                try (Stream<Integer> stepped = source.cycled(Long.MAX_VALUE).step(3)) {
                    final ObjIteratorEx<Integer> it = stepped.iteratorEx();
                    it.advance(Long.MAX_VALUE);
                    // The next selected position is 3 * Long.MAX_VALUE, congruent to 1 modulo 5.
                    assertEquals(1, it.next());
                    assertEquals(4, it.next());
                }
            }

            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> stepped = Stream.of(0, 1, 2, 3, 4).cycled(Long.MAX_VALUE).step(2).step(3);
            assertEquals(2, stepped.mapLast(n -> {
                seen.add(n);
                return n;
            }).splitAt(1).count());
            assertEquals(List.of(0), seen);
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void materializingATailKeepsValuesInOrderAcrossWidePeriodsAndBoundaries() throws Exception {
        CompletableFuture.runAsync(() -> {
            final List<Integer> repeated = Collections.nCopies(Integer.MAX_VALUE, 42);
            final Stream<Integer> copies = Stream.concatIterables(Collections.nCopies(Integer.MAX_VALUE, repeated));
            assertEquals(List.of(42, 42, 42, 42), copies.skipLast(1).takeLast(4).toList());

            final Stream<Integer> cycle = Stream.of(List.of(1, 2, 3).iterator()).cycled(Long.MAX_VALUE);
            assertEquals(List.of(2, 3, 1, 2), cycle.skipLast(1).takeLast(4).toList());

            final Stream<Integer> input = Stream.repeat(7, Long.MAX_VALUE).cycled(Long.MAX_VALUE);
            final Stream<Integer> suffix = input.splitAt(value -> true).skip(1).first().get();
            assertEquals(List.of(7, 7, 7, 8), suffix.mapLast(x -> x + 1).takeLast(4).toList());
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void cachedStepsAndBoundariesCanCountCompactTailsWithoutReplayingEveryValue() throws Exception {
        CompletableFuture.runAsync(() -> {
            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> cycle = Stream.of(List.of(0, 1, 2, 3, 4).iterator()).cycled(Long.MAX_VALUE);
            cycle.iteratorEx().advance(2);
            assertEquals(2, cycle.step(5).onLast(seen::add).splitAt(3).count());
            assertEquals(List.of(2), seen);

            seen.clear();
            assertEquals(4, Stream.repeat(7, Long.MAX_VALUE).cycled(Long.MAX_VALUE).onLast(seen::add).skipRange(1, 4).takeLast(4).count());
            assertEquals(List.of(7), seen);

            seen.clear();
            assertEquals(4, Stream.repeat(9, Long.MAX_VALUE).onFirst(seen::add).onLast(seen::add).skipLast(1).takeLast(4).count());
            assertEquals(List.of(9, 9), seen);

            final List<Integer> repeated = Collections.nCopies(Integer.MAX_VALUE, 42);
            assertEquals(4, Stream.concatIterables(Collections.nCopies(Integer.MAX_VALUE, repeated)).skipLast(1).takeLast(4).count());
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void countingSteppedTailsPreservesBothBoundariesAndDrainsTheFinalGap() {
        for (int mode = 0; mode < 4; mode++) {
            final AtomicInteger reads = new AtomicInteger();
            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> source = countedSeries(reads);
            final ObjIteratorEx<Integer> raw = source.iteratorEx();
            final Stream<Integer> first = source.onFirst(seen::add);
            final Stream<Integer> stepped = (mode & 1) == 0 ? first.step(3).onLast(seen::add) : first.onLast(seen::add).step(3);
            final Stream<Integer> result = mode < 2 ? stepped : stepped.skipLast(2);

            assertEquals(4, result.takeLast(4).count());
            assertFalse(raw.hasNext());
            assertEquals(List.of(1, (mode & 1) == 0 ? 8191 : 8192), seen);
            assertTrue(reads.get() < 16, "the tail walked " + reads + " elements in mode " + mode);
        }
    }

    @Test
    void aStepWithALastMapperReadsTheFinalSelectedValue() {
        for (final boolean mapFirst : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final List<Integer> calls = new ArrayList<>();
            final Stream<Integer> source = countedSeries(reads);
            final Stream<Integer> input = mapFirst ? source.mapFirst(x -> {
                calls.add(x);
                return -x;
            }) : source;

            assertEquals(2, input.step(3).mapLast(x -> {
                calls.add(x);
                return x;
            }).splitAt(1).count());
            assertEquals(mapFirst ? List.of(1, 8191) : List.of(8191), calls);
            assertTrue(reads.get() < 8, "a count over a seekable step walked the source");
        }
    }

    @Test
    void aLastMapperCanSkipAnInteriorRunAfterTheSourceHasBeenSelected() {
        for (int mode = 0; mode < 5; mode++) {
            final AtomicInteger reads = new AtomicInteger();
            final Stream<Integer> source = countedSeries(reads);
            final List<Integer> events = new ArrayList<>();
            final Stream<Integer> selected = switch (mode) {
                case 0 -> source.mapFirst(n -> {
                    events.add(n);
                    return n;
                });
                case 1 -> source.skipRange(3, 7);
                case 2 -> source.mapLast(n -> n + 1);
                case 3 -> source.dropWhile(n -> n < 4);
                default -> source.skip(3).mapFirst(n -> n - 1).skipRange(2, 4);
            };
            final Stream<Integer> mapped = selected.mapLast(n -> {
                events.add(n);
                return n;
            });

            assertEquals(2, mapped.splitAt(1).count());
            assertEquals(mode == 0 ? List.of(1, 8192) : List.of(mode == 2 ? 8193 : 8192), events);
            assertTrue(reads.get() < 16, "interior values read in mode " + mode + " = " + reads);
        }
    }

    @Test
    void aWideCycleStillInvokesTheLastMapperOnItsFinalValueExactlyOnce() {
        for (int mode = 0; mode < 3; mode++) {
            final Stream<Long> cycle = switch (mode) {
                case 0 -> Stream.of(1L, 2L, 3L).cycled(Long.MAX_VALUE);
                case 1 -> Stream.of(List.of(1L, 2L, 3L).iterator()).cycled(Long.MAX_VALUE);
                default -> LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().cycled(3);
            };
            final List<Long> seen = new ArrayList<>();
            final Stream<Long> mapped = cycle.mapLast(x -> {
                seen.add(x);
                return x;
            });
            assertEquals(2, mapped.splitAt(1).count());
            assertEquals(List.of(mode == 2 ? Long.MAX_VALUE : 3L), seen);
        }
    }

    @Test
    void countChecksOverflowAfterApplyingTheStrideOrThePrefix() throws Exception {
        CompletableFuture.runAsync(() -> {
            final long max = Long.MAX_VALUE;
            assertEquals(max, Stream.of(1, 2).cycled(max).skip(1).step(2).count());
            assertEquals(max - 1, Stream.of(1, 2).cycled(max).skipLast(2).step(2).count());
            assertEquals(max - 1, Stream.repeat(7, max).intersperse(0).skip(max).count());
            assertEquals(max, Stream.repeat(7, max).intersperse(0).step(2).count());

            try (Stream<Integer> interspersed = Stream.repeat(7, max).intersperse(0)) {
                final ObjIteratorEx<Integer> cursor = interspersed.iteratorEx();
                assertThrows(ArithmeticException.class, cursor::count);
                assertEquals(7, cursor.next(), "overflow must not consume a direct source");
                cursor.advance(max);
                assertEquals(7, cursor.next());
            }

            final List<Integer> seen = new ArrayList<>();
            final Stream<Integer> stepped = Stream.repeat(7, max).onLast(seen::add).intersperse(0).step(3);
            assertFalse(stepped.skip(max).first().isPresent());
            assertEquals(List.of(7), seen);
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void countIncludesTheBufferedValueAfterADropAndADelimiter() throws Exception {
        CompletableFuture.runAsync(() -> {
            final Stream<Integer> values = Stream.of(List.of(1, 2, 3).iterator()).cycled(Long.MAX_VALUE).dropWhile(x -> false);
            try (Stream<Integer> result = values.intersperse(0)) {
                final ObjIteratorEx<Integer> cursor = result.iteratorEx();
                assertEquals(1, cursor.next());
                assertTrue(cursor.hasNext());
                assertEquals(5, cursor.countForTerminal(Long.MAX_VALUE, 5));
                assertFalse(cursor.hasNext());
            }
        }).get(10, TimeUnit.SECONDS);
    }
}
