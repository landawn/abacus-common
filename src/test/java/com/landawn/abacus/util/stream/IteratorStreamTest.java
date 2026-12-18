package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.If;
import com.landawn.abacus.util.IntFunctions;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.u.Optional;

public class IteratorStreamTest extends TestBase {

    @Test
    public void conditionalStagesReportSizesOnlyAfterRunningTheirCallbacks() {
        final List<Integer> calls = new ArrayList<>();
        try (Stream<Integer> stream = IntStream.range(1, 7).boxed().mapFirst(i -> {
            calls.add(-i);
            return i;
        }).dropWhile(i -> {
            calls.add(i);
            return i < 3;
        }).ifEmpty(() -> calls.add(0))) {
            final ObjIteratorEx<Integer> iterator = stream.iteratorEx();
            assertEquals(-1, iterator.remainingForCount());
            assertTrue(calls.isEmpty());
            assertTrue(iterator.hasNext());
            assertEquals(4, iterator.remainingForCount());
            iterator.advance(2);
            assertEquals(2, iterator.remainingForCount());
            assertEquals(List.of(5, 6), iterator.toList());
            assertEquals(List.of(-1, 1, 2, 3), calls);
        }
        assertEquals(0, Stream.of(ObjIteratorEx.<Integer> empty()).ifEmpty(() -> calls.add(0)).skip(1).count());
        assertEquals(List.of(-1, 1, 2, 3, 0), calls);
    }

    @Test
    public void ifEmptyForwardsPrefixBeforeCountingAnOversizedCycle() {
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(Long.MAX_VALUE, Stream.of(1, 2).cycled(Long.MAX_VALUE).ifEmpty(calls::incrementAndGet).skip(Long.MAX_VALUE).count());
        assertThrows(ArithmeticException.class, () -> Stream.of(1, 2).cycled(Long.MAX_VALUE).ifEmpty(calls::incrementAndGet).count());
        assertEquals(0, calls.get());
    }

    @Test
    public void dropWhileKeepsBufferedValueWhenBulkAdvanceFails() {
        final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
            private int cursor;
            private boolean failed;

            @Override
            public boolean hasNext() {
                return cursor < 8;
            }

            @Override
            public Integer next() {
                return cursor++;
            }

            @Override
            public void advance(final long n) {
                if (!failed) {
                    failed = true;
                    throw new IllegalStateException("seek failed");
                }
                cursor += (int) Math.min(n, 8 - cursor);
            }

            @Override
            long remainingForCount() {
                return 8 - cursor;
            }

            @Override
            protected boolean canSeekWithoutTraversal() {
                return true;
            }
        };
        try (Stream<Integer> stream = Stream.of(input).dropWhile(i -> i < 2)) {
            final ObjIteratorEx<Integer> iterator = stream.iteratorEx();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, () -> iterator.advance(3));
            assertEquals(6, iterator.remainingForCount());
            assertEquals(2, iterator.next());
            iterator.advance(3);
            assertEquals(List.of(6, 7), iterator.toList());
        }
    }

    @Test
    public void dropWhilePreservesUnknownSourceCallbacksOnCount() {
        final List<Integer> seen = new ArrayList<>();
        final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                return cursor < 7;
            }

            @Override
            public Integer next() {
                seen.add(cursor);
                return cursor++;
            }

            @Override
            public long count() {
                throw new AssertionError("custom count omits callbacks");
            }
        };
        assertEquals(3, Stream.of(input).dropWhile(i -> i < 2).skip(2).count());
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6), seen);
    }

    @Test
    public void kthLargestUsesTheFirstProbeForBothSortedAndUnsortedInput() {
        for (boolean sorted : new boolean[] { false, true }) {
            final AtomicInteger probes = new AtomicInteger();
            final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
                private int cursor;

                @Override
                public boolean hasNext() {
                    probes.incrementAndGet();
                    return cursor < 5;
                }

                @Override
                public Integer next() {
                    return ++cursor;
                }
            };
            assertEquals(4, new IteratorStream<>(input, sorted, Comparator.naturalOrder(), null).kthLargest(2, Comparator.naturalOrder()).get());
            assertEquals(6, probes.get());
        }
    }

    @Test
    public void boxedRanksRespectRangeDirectionPartialConsumptionAndComparatorCallbacks() {
        for (int step : new int[] { 3, -3 }) {
            final long first = step > 0 ? -7 : 7;
            for (final Comparator<Long> comparator : List.of(Comparator.<Long> naturalOrder(), Comparator.<Long> reverseOrder())) {
                final List<Long> sorted = new ArrayList<>(LongStream.rangeClosed(first, -first, step).boxed().toList());
                sorted.remove(0);
                sorted.sort(comparator);
                for (int k = 1; k <= sorted.size() + 1; k++) {
                    final Stream<Long> range = LongStream.rangeClosed(first, -first, step).boxed();
                    final ObjIteratorEx<Long> alias = range.iteratorEx();
                    assertEquals(first, alias.next());
                    final Optional<Long> result = range.kthLargest(k, comparator);
                    assertEquals(k > sorted.size() ? Optional.empty() : Optional.of(sorted.get(sorted.size() - k)), result);
                    assertFalse(alias.hasNext());
                }
                assertEquals(comparator.compare(-7L, 7L) < 0 ? -7 : 7, LongStream.rangeClosed(first, -first, step > 0 ? 2 : -2).boxed().min(comparator).get());
                assertEquals(comparator.compare(-7L, 7L) < 0 ? 7 : -7, LongStream.rangeClosed(first, -first, step > 0 ? 2 : -2).boxed().max(comparator).get());
            }
        }
        assertEquals(15, IntStream.range(1, 16).boxed().max(Comparator.naturalOrder()).get());
        assertEquals(7, IntStream.repeat(7, 30).boxed().kthLargest(30, Comparator.naturalOrder()).get());
        assertTrue(IntStream.repeat(7, 30).boxed().kthLargest(31, Comparator.reverseOrder()).isEmpty());
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(0, IntStream.range(0, 8).boxed().max((a, b) -> {
            calls.incrementAndGet();
            return Integer.compare(b, a);
        }).get());
        assertEquals(7, calls.get());
        calls.set(0);
        assertEquals(6, IntStream.range(0, 8).boxed().onEach(x -> calls.incrementAndGet()).kthLargest(2, Comparator.naturalOrder()).get());
        assertEquals(8, calls.get());
    }

    @Test
    public void tailAndTopSupportBulkReadsAcrossWrappedAndPartiallyReadBuffers() {
        final List<Integer> values = Arrays.asList(1, 2, 3, 4, 5, 6, 7);
        final Comparator<Integer> order = Comparator.naturalOrder();
        for (int stage = 0; stage < 3; stage++) {
            final boolean sorted = stage == 1;
            final int mode = stage;
            final java.util.function.Supplier<Stream<Integer>> stream = () -> {
                final Stream<Integer> source = new IteratorStream<>(values.iterator(), sorted, order, null);
                return mode == 0 ? source.takeLast(4) : source.top(4, order);
            };
            final List<Integer> expected = stream.get().toList();
            assertEquals(List.of(4, 5, 6, 7), expected.stream().sorted().toList());
            for (int prefix = 0; prefix <= expected.size(); prefix++) {
                final List<Integer> rest = expected.subList(prefix, expected.size());
                try (Stream<Integer> output = stream.get()) {
                    final ObjIteratorEx<Integer> it = output.iteratorEx();
                    assertEquals(-1, it.remainingForCount());
                    assertTrue(it.hasNext());
                    assertEquals(4, it.remainingForCount());
                    it.advance(prefix);
                    assertEquals(rest.size(), it.remainingForCount());
                    if (!rest.isEmpty()) {
                        assertThrows(ArrayStoreException.class, () -> it.toArray(new String[0]));
                        assertEquals(rest.size(), it.remainingForCount());
                    }
                    final Integer[] target = new Integer[rest.size() + 2];
                    Arrays.fill(target, -1);
                    assertSame(target, it.toArray(target));
                    assertEquals(rest, Arrays.asList(target).subList(0, rest.size()));
                    assertNull(target[rest.size()]);
                    assertEquals(-1, target[rest.size() + 1]);
                    assertFalse(it.hasNext());
                    assertEquals(0, it.count());
                }
                try (Stream<Integer> output = stream.get()) {
                    final ObjIteratorEx<Integer> it = output.iteratorEx();
                    it.advance(prefix);
                    final List<Integer> copy = it.toList();
                    assertEquals(rest, copy);
                    copy.add(-1);
                    assertFalse(it.hasNext());
                }
                try (Stream<Integer> output = stream.get()) {
                    final ObjIteratorEx<Integer> it = output.iteratorEx();
                    it.advance(prefix);
                    final Object[] copy = it.toArray();
                    assertEquals(Object[].class, copy.getClass());
                    assertArrayEquals(rest.toArray(), copy);
                    assertFalse(it.hasNext());
                }
            }
        }
    }

    @Test
    public void sortedTopStillObservesSourceReadsWhenCounting() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIteratorEx<Integer> input = new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return calls.get() < 8;
            }

            @Override
            public Integer next() {
                return calls.incrementAndGet();
            }

            @Override
            public long count() {
                throw new AssertionError("read through next()");
            }
        };
        final Comparator<Integer> order = Comparator.naturalOrder();
        assertEquals(3, new IteratorStream<>(input, true, order, null).top(3, order).count());
        assertEquals(8, calls.get());
    }

    @Test
    public void boxedSeriesSkipsUnneededPrefixForRankAndTail() {
        final class Range extends IntIteratorEx implements StreamBase.PrimitiveSeries<Integer> {
            private final IntStream.RangeIterator source = (IntStream.RangeIterator) IntStream.range(1, 101).iteratorEx();
            private int reads;

            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public int nextInt() {
                reads++;
                return source.nextInt();
            }

            @Override
            public void advance(final long n) {
                source.advance(n);
            }

            @Override
            long remainingForCount() {
                return source.remainingForCount();
            }

            @Override
            public long count() {
                return source.count();
            }

            @Override
            public void retainRank(final int rank, final boolean fromEnd) {
                source.retainRank(rank, fromEnd);
            }

            @Override
            public Integer boxedAt(final long index) {
                return source.boxedAt(index);
            }

            @Override
            public StreamBase.PrimitiveSeries<Integer> detachForLookup() {
                return source.detachForLookup();
            }

            Stream<Integer> boxedStream() {
                return new IteratorStream<>(new Stream.BoxedSeries<>(this), true, Comparator.naturalOrder(), null);
            }
        }
        final Range tail = new Range();
        assertEquals(List.of(98, 99, 100), tail.boxedStream().takeLast(3).toList());
        assertEquals(3, tail.reads);
        final Range top = new Range();
        assertEquals(List.of(98, 99, 100), top.boxedStream().top(3, Comparator.naturalOrder()).toList());
        assertEquals(3, top.reads);
        final Range rank = new Range();
        assertEquals(80, rank.boxedStream().kthLargest(21, Comparator.naturalOrder()).get());
        assertEquals(1, rank.reads);
        final Range max = new Range();
        assertEquals(100, max.boxedStream().max(Comparator.naturalOrder()).get());
        assertEquals(1, max.reads);
        final Range parallelMax = new Range();
        assertEquals(100, parallelMax.boxedStream().parallel(3, Runnable::run).max(Comparator.naturalOrder()).get());
        assertEquals(1, parallelMax.reads);
        final Range parallelMin = new Range();
        assertEquals(100, parallelMin.boxedStream().parallel(3, Runnable::run).min(Comparator.reverseOrder()).get());
        assertEquals(1, parallelMin.reads);
        assertEquals(Long.MAX_VALUE, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().parallel(2).max(Comparator.naturalOrder()).get());
        final Range stepped = new Range();
        assertEquals(15, stepped.boxedStream().step(7).count());
        assertEquals(0, stepped.reads);
        final Range chunks = new Range();
        assertEquals(8, chunks.boxedStream().step(7).split(2).count());
        assertEquals(0, chunks.reads);
        final Range chained = new Range();
        assertEquals(9, chained.boxedStream().step(3).step(4).count());
        assertEquals(0, chained.reads);

        final long quarter = 1L << 62;
        assertEquals(quarter, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().step(2).split(2).count());
        assertEquals(quarter, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().step(2).step(2).count());
    }

    @Test
    public void nestedWindowsNarrowTheFinalCountOnly() {
        final long quarter = 1L << 62;
        assertEquals(quarter, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().split(2).split(2).count());
        assertEquals(quarter, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().sliding(2, 1).split(4).count());
        assertEquals(Long.MAX_VALUE, Stream.of(0, 1, 2, 3).cycled(Long.MAX_VALUE).split(2, Collectors.toList()).split(2).count());

        try (Stream<List<Integer>> windows = Stream.of(0, 1, 2, 3).cycled(Long.MAX_VALUE).sliding(3, 2)) {
            assertEquals(List.of(0, 1, 2), windows.iteratorEx().next());
            assertEquals(Long.MAX_VALUE, windows.split(2).count());
        }

        try (Stream<List<List<Integer>>> windows = Stream.of(0, 1, 2, 3).cycled(Long.MAX_VALUE).split(1).split(2)) {
            final ObjIteratorEx<List<List<Integer>>> cursor = windows.iteratorEx();
            assertThrows(ArithmeticException.class, cursor::count);
            assertEquals(List.of(List.of(0), List.of(1)), cursor.next());
        }
    }

    @Test
    public void windowCountsReduceWideSizesBeforeCheckingForOverflow() {
        final long rounds = Long.MAX_VALUE;
        assertEquals(rounds, Stream.of(1, 2).cycled(rounds).split(2).count());
        assertEquals(rounds, Stream.of(1, 2).cycled(rounds).split(2, Collectors.toList()).count());
        assertEquals(rounds - 1, Stream.of(1, 2).cycled(rounds).sliding(4, 2).count());
        assertEquals(rounds - 1, Stream.of(1, 2).cycled(rounds).sliding(2, 1).skip(rounds).count());
        assertEquals(5, Stream.of(1, 2).cycled(rounds).split(1).takeLast(5).count());
        assertEquals(1L << 62, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().split(4).count());
        assertEquals(rounds, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().sliding(4, 2).count());
        assertEquals(rounds, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().split(2).skip(1).count());
        assertThrows(ArithmeticException.class, () -> LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().split(2).count());
        final List<Integer> calls = new ArrayList<>();
        assertEquals(rounds, Stream.of(1, 2).onEach(calls::add).cycled(rounds).split(2).count());
        assertEquals(List.of(1, 2), calls);
    }

    @Test
    public void wideWindowCountsPassThroughConditionalAndLazyCursors() {
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(Long.MAX_VALUE, Stream.of(1, 2).cycled(Long.MAX_VALUE).ifEmpty(calls::incrementAndGet).split(2).count());
        assertEquals(0, calls.get());
        assertEquals(Long.MAX_VALUE, Stream.of(1, 2).cycled(Long.MAX_VALUE).mapFirst(i -> {
            calls.incrementAndGet();
            return i;
        }).split(2).count());
        assertEquals(1, calls.get());
        assertEquals(Long.MAX_VALUE - 1, Stream.of(1, 2).cycled(Long.MAX_VALUE).skip(2).split(2).count());
        assertEquals(Long.MAX_VALUE, Stream.of(ObjIteratorEx.of(1, 2)).cycled(Long.MAX_VALUE).split(2).count());
        assertEquals(Long.MAX_VALUE,
                Stream.of(ObjIteratorEx.<Long> empty()).appendIfEmpty(() -> LongStream.rangeClosed(0, Long.MAX_VALUE).boxed()).skip(1).count());
        assertEquals(1L << 62,
                Stream.of(ObjIteratorEx.<Long> empty()).appendIfEmpty(() -> LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed()).split(4).count());
        try (LongStream range = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE)) {
            assertEquals(1L << 62, Stream.of(range.iteratorEx()).split(4).count());
        }
    }

    @Test
    public void jdkFlatMapAliasValidatesAndClosesItsSourceExactlyOnce() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> input = Stream.of(1, 2).onClose(closes::incrementAndGet);
        assertThrows(IllegalArgumentException.class, () -> input.flatMapJdkStream(null));
        assertEquals(1, closes.get());
        assertThrows(IllegalStateException.class, () -> input.flatMapJdkStream(java.util.stream.Stream::of));
        assertEquals(1, closes.get());
    }

    @Test
    public void wideWindowCountsRetainCursorAndBufferedOverlap() {
        try (Stream<List<Integer>> windows = Stream.of(1, 2).cycled(Long.MAX_VALUE).sliding(4, 2)) {
            final ObjIteratorEx<List<Integer>> it = windows.iteratorEx();
            assertEquals(List.of(1, 2, 1, 2), it.next());
            assertEquals(Long.MAX_VALUE - 2, it.count());
            assertFalse(it.hasNext());
        }
        try (Stream<List<Integer>> windows = Stream.of(1, 2).cycled(Long.MAX_VALUE).sliding(2, 1)) {
            final ObjIteratorEx<List<Integer>> it = windows.iteratorEx();
            assertThrows(ArithmeticException.class, it::count);
            assertEquals(List.of(1, 2), it.next());
            assertEquals(List.of(2, 1), it.next());
        }
        try (Stream<Long> stepped = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().step(Long.MAX_VALUE)) {
            assertEquals(Long.MIN_VALUE, stepped.iteratorEx().next());
            assertEquals(2, stepped.count());
        }
    }

    @Test
    public void aWindowCountObservesCloseDuringAnUpstreamCallback() {
        final AtomicInteger calls = new AtomicInteger();
        final java.util.concurrent.atomic.AtomicReference<Stream<?>> output = new java.util.concurrent.atomic.AtomicReference<>();
        final Stream<List<Integer>> windows = Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).onEach(value -> {
            if (calls.incrementAndGet() == 2) {
                output.get().close();
            }
        }).sliding(3, 2);
        output.set(windows);
        assertEquals(0, windows.count());
        assertEquals(2, calls.get());
    }

    @Test
    public void windowSizeHintsKeepCustomFactoriesAndOverlapObservable() {
        try (Stream<List<Integer>> windows = IntStream.range(1, 9).boxed().sliding(4, 2)) {
            final ObjIteratorEx<List<Integer>> it = windows.iteratorEx();
            assertEquals(3, it.remainingForCount());
            assertEquals(List.of(1, 2, 3, 4), it.next());
            assertEquals(2, it.remainingForCount());
            it.advance(2);
            assertEquals(0, it.remainingForCount());
            assertFalse(it.hasNext());
        }
        final List<Integer> sizes = new ArrayList<>();
        assertEquals(3, Stream.just(1).flatMap(ignored -> IntStream.range(1, 9).boxed().sliding(4, 2, size -> {
            sizes.add(size);
            return new ArrayList<>(size);
        })).count());
        assertEquals(List.of(4, 4, 4), sizes);
        final AtomicInteger reads = new AtomicInteger();
        assertEquals(3, Stream.just(1).flatMap(ignored -> IntStream.range(1, 9).boxed().onEach(value -> reads.incrementAndGet()).sliding(4, 2)).count());
        assertEquals(8, reads.get());
    }

    @Test
    public void longWindowGapsSeekWithoutReadingSkippedElements() {
        final class Source extends ObjIteratorEx<Integer> {
            private int cursor;
            private int reads;

            @Override
            public boolean hasNext() {
                return cursor < 4099;
            }

            @Override
            public Integer next() {
                reads++;
                return cursor++;
            }

            @Override
            public void advance(final long n) {
                cursor += (int) Math.min(n, remainingForCount());
            }

            @Override
            long remainingForCount() {
                return 4099 - cursor;
            }

            @Override
            protected boolean canSeekWithoutTraversal() {
                return true;
            }
        }
        final Source windows = new Source();
        assertEquals(List.of(List.of(0, 1), List.of(4096, 4097)), Stream.of(windows).sliding(2, 4096).toList());
        assertEquals(4, windows.reads);
        final Source pairs = new Source();
        assertEquals(List.of(1, 8193), Stream.of(pairs).slidingMap(4096, Integer::sum).toList());
        assertEquals(4, pairs.reads);
        final Source triples = new Source();
        assertEquals(List.of(3, 12291), Stream.of(triples).slidingMap(4096, (a, b, c) -> a + b + c).toList());
        assertEquals(6, triples.reads);
    }

    @Test
    public void testSplitAdvanceDoesNotTruncateOverflowingSourceDistance() {
        for (boolean collector : new boolean[] { false, true }) {
            for (boolean consumeFirst : new boolean[] { false, true }) {
                try (Stream<Long> source = Stream.of(fullLongRangeIterator());
                     Stream<List<Long>> chunks = collector ? source.split(2, Collectors.toList()) : source.split(2)) {
                    ObjIteratorEx<List<Long>> iterator = chunks.iteratorEx();
                    if (consumeFirst) {
                        assertEquals(Arrays.asList(Long.MIN_VALUE, Long.MIN_VALUE + 1), iterator.next());
                    }
                    iterator.advance(Long.MAX_VALUE - (consumeFirst ? 1 : 0));
                    assertEquals(Arrays.asList(Long.MAX_VALUE - 1, Long.MAX_VALUE), iterator.next());
                    assertFalse(iterator.hasNext());
                }
            }
        }
    }

    @Test
    public void testSlidingAdvanceDoesNotTruncateOverflowingSourceDistance() {
        for (boolean collector : new boolean[] { false, true }) {
            for (int windowSize : new int[] { 1, 2, 3, 4 }) {
                for (boolean consumeFirst : new boolean[] { false, true }) {
                    try (Stream<Long> source = Stream.of(fullLongRangeIterator());
                         Stream<List<Long>> windows = collector ? source.sliding(windowSize, 2, Collectors.toList()) : source.sliding(windowSize, 2)) {
                        ObjIteratorEx<List<Long>> iterator = windows.iteratorEx();
                        if (consumeFirst) {
                            iterator.next();
                        }
                        iterator.advance(Long.MAX_VALUE - (consumeFirst ? 1 : 0));
                        if (windowSize < 4) {
                            assertEquals(windowSize == 1 ? Collections.singletonList(Long.MAX_VALUE - 1) : Arrays.asList(Long.MAX_VALUE - 1, Long.MAX_VALUE),
                                    iterator.next());
                        }
                        assertFalse(iterator.hasNext());
                    }
                }
            }
        }
    }

    @Test
    public void testOverflowingGroupAdvanceStopsAtSourceExhaustion() {
        for (boolean collector : new boolean[] { false, true }) {
            AtomicInteger advances = new AtomicInteger();
            ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
                private boolean remaining = true;

                @Override
                public boolean hasNext() {
                    return remaining;
                }

                @Override
                public Integer next() {
                    throw new AssertionError("The source supports bulk advancement");
                }

                @Override
                public void advance(long n) {
                    assertTrue(n > 0);
                    advances.incrementAndGet();
                    remaining = false;
                }
            };
            try (Stream<Integer> stream = Stream.of(source);
                 Stream<List<Integer>> chunks = collector ? stream.split(Integer.MAX_VALUE, Collectors.toList()) : stream.split(Integer.MAX_VALUE)) {
                ObjIteratorEx<List<Integer>> iterator = chunks.iteratorEx();
                iterator.advance(Long.MAX_VALUE);
                assertFalse(iterator.hasNext());
                assertEquals(1, advances.get());
            }
        }
    }

    private static ObjIteratorEx<Long> fullLongRangeIterator() {
        final LongIteratorEx source = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).iteratorEx();
        return new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public Long next() {
                return source.nextLong();
            }

            @Override
            public void advance(long n) {
                source.advance(n);
            }
        };
    }

    @Test
    public void testSkipLastResumesPartiallyFilledBufferAfterSourceFailure() {
        for (boolean failHasNext : new boolean[] { false, true }) {
            for (int size : new int[] { 2, 4 }) {
                for (boolean nextFirst : new boolean[] { false, true }) {
                    Iterator<Integer> source = new Iterator<>() {
                        private int next = 1;
                        private boolean failed;

                        private void failOnce() {
                            if (next == 2 && !failed) {
                                failed = true;
                                throw new IllegalStateException("source failed while filling the trailing buffer");
                            }
                        }

                        @Override
                        public boolean hasNext() {
                            if (failHasNext) {
                                failOnce();
                            }
                            return next <= size;
                        }

                        @Override
                        public Integer next() {
                            if (!failHasNext) {
                                failOnce();
                            }
                            if (!hasNext()) {
                                throw new java.util.NoSuchElementException();
                            }
                            return next++ == 1 ? null : next - 1;
                        }
                    };
                    try (Stream<Integer> stream = Stream.of(source).skipLast(2)) {
                        ObjIteratorEx<Integer> iterator = stream.iteratorEx();
                        if (nextFirst) {
                            assertThrows(IllegalStateException.class, iterator::next);
                        } else {
                            assertThrows(IllegalStateException.class, iterator::hasNext);
                        }
                        assertEquals(size == 2 ? Collections.emptyList() : Arrays.asList(null, 2), iterator.toList());
                        assertThrows(java.util.NoSuchElementException.class, iterator::next);
                    }
                }
            }
        }
    }

    @Test
    public void testFirstMappingWaitsForSuccessfulSourceRead() {
        for (boolean mapElse : new boolean[] { false, true }) {
            AtomicInteger attempts = new AtomicInteger();
            AtomicInteger delivered = new AtomicInteger();
            IllegalStateException failure = new IllegalStateException("source failed");
            Stream<Integer> source = Stream.generate(() -> {
                if (attempts.getAndIncrement() == 0) {
                    throw failure;
                }
                return delivered.incrementAndGet();
            }).limit(2);

            try (Stream<Integer> mapped = mapElse ? source.mapFirstOrElse(value -> value * 10, value -> value * 100) : source.mapFirst(value -> value * 10)) {
                ObjIteratorEx<Integer> iterator = mapped.iteratorEx();
                org.junit.jupiter.api.Assertions.assertSame(failure, assertThrows(IllegalStateException.class, iterator::next));
                assertEquals(10, iterator.next());
                assertEquals(mapElse ? 200 : 2, iterator.next());
                assertFalse(iterator.hasNext());
            }
        }
    }

    @Test
    public void testDropWhileContinuesAfterUpstreamFailure() {
        for (boolean failureInHasNext : new boolean[] { false, true }) {
            IllegalStateException failure = new IllegalStateException("source failed");
            Iterator<Integer> source = new Iterator<>() {
                private int next = 1;
                private boolean failed;

                private void failOnce() {
                    if (next == 2 && !failed) {
                        failed = true;
                        throw failure;
                    }
                }

                @Override
                public boolean hasNext() {
                    if (failureInHasNext) {
                        failOnce();
                    }
                    return next <= 4;
                }

                @Override
                public Integer next() {
                    if (!failureInHasNext) {
                        failOnce();
                    }
                    return next++;
                }
            };

            try (Stream<Integer> stream = Stream.of(source).dropWhile(value -> value < 3)) {
                ObjIteratorEx<Integer> iterator = stream.iteratorEx();
                org.junit.jupiter.api.Assertions.assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
                assertEquals(Arrays.asList(3, 4), iterator.toList());
            }
        }
    }

    @Test
    public void testDeferredSkipAndLimitPreserveZeroConsumptionLaziness() {
        for (final boolean deferredStream : new boolean[] { false, true }) {
            for (final int operation : new int[] { 0, 1, 2, 3, 4, 5 }) {
                final AtomicInteger initialized = new AtomicInteger();
                final Stream<Integer> source = deferredStream ? Stream.defer(() -> {
                    initialized.incrementAndGet();
                    return Stream.repeat(7, Long.MAX_VALUE);
                }) : Stream.of(ObjIteratorEx.defer(() -> {
                    initialized.incrementAndGet();
                    return Stream.repeat(7, Long.MAX_VALUE).iteratorEx();
                }));

                try (source) {
                    switch (operation) {
                        case 0 -> source.skip(0);
                        case 1 -> source.iteratorEx().advance(0);
                        case 2 -> source.limit(0).iteratorEx().advance(1);
                        case 3 -> assertFalse(source.limit(0).skip(1).iteratorEx().hasNext());
                        case 4 -> source.limit(0).limit(5).iteratorEx().advance(1);
                        case 5 -> assertFalse(source.limit(0).limit(5).skip(1).iteratorEx().hasNext());
                        default -> throw new AssertionError();
                    }
                    assertEquals(0, initialized.get());
                }
                // deep review 2026-11-30 (round 5, S-11): Stream.defer no longer calls its supplier when it is closed before
                // any traversal (it used to, to close the supplied stream: 1 here); iterator defer stays uninitialized.
                assertEquals(0, initialized.get());
            }
        }
    }

    @Test
    public void testSkipRecoversWhenEmptySourceAppendsFailingCollectionIterator() {
        final java.util.Collection<Integer> values = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                final AtomicInteger attempts = new AtomicInteger();
                final AtomicInteger delivered = new AtomicInteger();
                return ObjIterator.generate(() -> {
                    if (attempts.getAndIncrement() == 1) {
                        throw new IllegalStateException("second attempt");
                    }
                    return delivered.getAndIncrement();
                }).limit(4);
            }

            @Override
            public int size() {
                return 4;
            }
        };

        try (final Stream<Integer> stream = Stream.of(ObjIteratorEx.<Integer> empty()).appendIfEmpty(values).skip(2)) {
            final ObjIterator<Integer> iterator = stream.iterator();
            assertThrows(IllegalStateException.class, iterator::hasNext);
            assertEquals(2, iterator.next());
            assertEquals(3, iterator.next());
            assertFalse(iterator.hasNext());
        }
    }

    @Test
    public void testSkipRetriesFailureAtomicBulkAdvanceWithoutLosingProgress() {
        final ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
            private final ObjIteratorEx<Integer> delegate = ObjIteratorEx.of(0, 1, 2);
            private boolean failed;

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public boolean hasNext() {
                return delegate.hasNext();
            }

            @Override
            public Integer next() {
                return delegate.next();
            }

            @Override
            public void advance(final long n) {
                if (!failed) {
                    failed = true;
                    throw new IllegalStateException("first advance");
                }
                delegate.advance(n);
            }
        };

        try (final Stream<Integer> stream = Stream.of(source).skip(2)) {
            final ObjIterator<Integer> iterator = stream.iterator();
            assertThrows(IllegalStateException.class, iterator::hasNext);
            assertEquals(2, iterator.next());
            assertFalse(iterator.hasNext());
        }
    }

    @Test
    public void testSkipPreservesProgressWhenSupplierFailsBeforeProducingValue() {
        for (final int entryPoint : new int[] { 0, 1, 2, 3, 4 }) {
            final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
            final java.util.concurrent.atomic.AtomicInteger delivered = new java.util.concurrent.atomic.AtomicInteger();
            try (final Stream<Integer> stream = Stream.generate(() -> {
                if (attempts.getAndIncrement() == 1) {
                    throw new IllegalStateException("second attempt");
                }
                return delivered.getAndIncrement();
            }).limit(4).skip(2)) {
                final ObjIteratorEx<Integer> iterator = stream.iteratorEx();
                assertThrows(IllegalStateException.class, () -> {
                    switch (entryPoint) {
                        case 0 -> iterator.hasNext();
                        case 1 -> iterator.next();
                        case 2 -> iterator.count();
                        case 3 -> iterator.advance(1);
                        case 4 -> iterator.toArray(new Integer[0]);
                        default -> throw new AssertionError();
                    }
                });
                assertTrue(iterator.hasNext());
                assertEquals(2, iterator.next());
                assertEquals(3, iterator.next());
                assertFalse(iterator.hasNext());
                assertEquals(5, attempts.get());
                assertEquals(4, delivered.get());
            }
        }
    }

    @Test
    public void testLimitAdvancePreservesQuotaAfterSourceFailure() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger delivered = new java.util.concurrent.atomic.AtomicInteger();
        try (final Stream<Integer> stream = Stream.generate(() -> {
            if (attempts.getAndIncrement() == 1) {
                throw new IllegalStateException("second attempt");
            }
            return delivered.getAndIncrement();
        }).limit(2)) {
            final ObjIteratorEx<Integer> iterator = stream.iteratorEx();
            assertThrows(IllegalStateException.class, () -> iterator.advance(2));
            assertTrue(iterator.hasNext());
            assertEquals(1, iterator.next());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::next);
            assertEquals(3, attempts.get());
            assertEquals(2, delivered.get());
        }
    }

    @Test
    public void testSkipPreservesFastBulkAdvanceForHugeSources() {
        for (final int deferredMode : new int[] { 0, 1, 2 }) {
            final long size = Long.MAX_VALUE;
            final Integer expected = 7;
            try (final Stream<Integer> source = Stream.repeat(7, size)) {
                final ObjIteratorEx<Integer> delegate = source.iteratorEx();
                final long[] advanced = { 0 };
                final ObjIteratorEx<Integer> guard = new ObjIteratorEx<>() {
                    @Override
                    boolean supportsFailureAtomicAdvance() {
                        return delegate.supportsFailureAtomicAdvance();
                    }

                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public Integer next() {
                        // Fail immediately if a regression tries to traverse the huge skipped prefix.
                        assertEquals(size - 1, advanced[0]);
                        return delegate.next();
                    }

                    @Override
                    public void advance(final long n) {
                        delegate.advance(n);
                        advanced[0] += n;
                    }
                };

                final Stream<Integer> deferred = switch (deferredMode) {
                    case 0 -> Stream.of(guard);
                    case 1 -> Stream.of(ObjIteratorEx.defer(() -> guard));
                    case 2 -> Stream.defer(() -> Stream.of(guard));
                    default -> throw new AssertionError();
                };

                try (final Stream<Integer> result = deferred.limit(size).skip(1).skip(size - 2)) {
                    final ObjIteratorEx<Integer> iterator = result.iteratorEx();
                    assertTrue(iterator.hasNext());
                    assertEquals(expected, iterator.next());
                    assertFalse(iterator.hasNext());
                    assertEquals(size - 1, advanced[0]);
                }
            }
        }
    }

    @Test
    public void testLimitPreservesQuotaWhenSupplierFailsBeforeProducingValue() {
        final java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try (final Stream<Integer> stream = Stream.of(ObjIterator.generate(() -> {
            if (attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("first attempt");
            }
            return 7;
        })).limit(1)) {
            final ObjIterator<Integer> iterator = stream.iterator();
            assertTrue(iterator.hasNext());
            assertThrows(IllegalStateException.class, iterator::next);
            assertTrue(iterator.hasNext());
            assertEquals(7, iterator.next());
            assertFalse(iterator.hasNext());
            assertThrows(java.util.NoSuchElementException.class, iterator::next);
            assertEquals(2, attempts.get());
        }
    }

    @Test
    public void testToJdkStreamCloseRunsSourceHandlersOnce() {
        final AtomicInteger closeCount = new AtomicInteger();
        final Stream<Integer> source = Stream.of(Arrays.asList(1, 2, 3).iterator()).onClose(closeCount::incrementAndGet);

        source.toJdkStream().close();
        source.close();

        assertEquals(1, closeCount.get());
    }

    private Stream<Integer> emptyStream;
    private Stream<Integer> singleElementStream;
    private Stream<Integer> multiElementStream;
    private Stream<String> stringStream;

    private static final class DistinctItem implements Comparable<DistinctItem> {
        private final int id;
        private final int rank;

        private DistinctItem(final int id, final int rank) {
            this.id = id;
            this.rank = rank;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof DistinctItem && id == ((DistinctItem) obj).id;
        }

        @Override
        public int hashCode() {
            return id;
        }

        @Override
        public int compareTo(final DistinctItem other) {
            return Integer.compare(rank, other.rank);
        }
    }

    @BeforeEach
    public void setUp() {
        emptyStream = createStream(Collections.emptyList());
        singleElementStream = createStream(Arrays.asList(1));
        multiElementStream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        stringStream = createStream(Arrays.asList("a", "b", "c", "d", "e"));
    }

    private <T> Stream<T> createStream(Iterable<? extends T> iter) {
        return Stream.of(iter);
    }

    @Test
    public void testFilter() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Integer> result = stream.filter(x -> x % 2 == 0).toList();
        assertEquals(Arrays.asList(2, 4), result);

        assertTrue(emptyStream.filter(x -> true).toList().isEmpty());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 3, 5));
        assertTrue(stream2.filter(x -> x % 2 == 0).toList().isEmpty());
    }

    @Test
    public void testTakeWhile() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Integer> result = stream.takeWhile(x -> x < 4).toList();
        assertEquals(Arrays.asList(1, 2, 3), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertTrue(stream2.takeWhile(x -> x < 0).toList().isEmpty());

        Stream<Integer> stream3 = createStream(Arrays.asList(1, 2, 3));
        assertEquals(Arrays.asList(1, 2, 3), stream3.takeWhile(x -> x < 10).toList());
    }

    @Test
    public void testDropWhile() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Integer> result = stream.dropWhile(x -> x < 3).toList();
        assertEquals(Arrays.asList(3, 4, 5), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertTrue(stream2.dropWhile(x -> x < 10).toList().isEmpty());

        Stream<Integer> stream3 = createStream(Arrays.asList(1, 2, 3));
        assertEquals(Arrays.asList(1, 2, 3), stream3.dropWhile(x -> x < 0).toList());
    }

    @Test
    public void testMap() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.map(x -> x * 2).toList();
        assertEquals(Arrays.asList(2, 4, 6), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        List<String> stringResult = stream2.map(x -> "value" + x).toList();
        assertEquals(Arrays.asList("value1", "value2", "value3"), stringResult);

        assertTrue(emptyStream.map(x -> x * 2).toList().isEmpty());
    }

    @Test
    public void incompleteWindowsCannotBeReenteredFromTheInput() {
        final List<List<Integer>> pairs = List.of(List.of(0, 1), List.of(1, 2), List.of(2, 3), List.of(3, 4), List.of(4, 5));
        for (final boolean completeOnly : new boolean[] { false, true }) {
            checkWindowInput(source -> source.slidingMap(1, completeOnly, (a, b) -> List.of(a, b)), pairs);
            checkWindowInput(source -> source.slidingMap(1, completeOnly, (a, b, c) -> a + b + c), List.of(3, 6, 9, 12));
        }
        checkWindowInput(source -> source.sliding(2, 1), pairs);
        checkWindowInput(source -> source.sliding(2, 1, Collectors.toList()), pairs);
        checkWindowInput(source -> source.split(2), List.of(List.of(0, 1), List.of(2, 3), List.of(4, 5)));
        checkWindowInput(source -> source.split(x -> x < 3), List.of(List.of(0, 1, 2), List.of(3, 4, 5)));
        checkWindowInput(source -> source.step(2), List.of(0, 2, 4));
    }

    private static void checkWindowInput(final Function<Stream<Integer>, Stream<?>> window, final List<?> expected) {
        final class Input implements Iterator<Integer> {
            private ObjIteratorEx<?> output;
            private int position;
            private boolean nested;

            private void probe() {
                if (!nested && position <= 2) {
                    nested = true;
                    try {
                        assertThrows(IllegalStateException.class, output::hasNext);
                        assertThrows(IllegalStateException.class, output::next);
                        assertThrows(IllegalStateException.class, () -> output.advance(1));
                        assertThrows(IllegalStateException.class, output::count);
                    } finally {
                        nested = false;
                    }
                }
            }

            @Override
            public boolean hasNext() {
                probe();
                return position < 6;
            }

            @Override
            public Integer next() {
                final int value = position++;
                probe();
                return value;
            }
        }

        final Input input = new Input();
        try (Stream<?> result = window.apply(Stream.of(input))) {
            input.output = result.iteratorEx();
            assertEquals(expected, input.output.toList());
        }
    }

    @Test
    public void completedWindowsCanReadTheNextWindowWithoutSharingScratchSpace() {
        final class Factory implements IntFunction<ArrayList<Integer>> {
            private Iterator<ArrayList<Integer>> output;
            private List<Integer> nested;
            private int calls;

            @Override
            public ArrayList<Integer> apply(final int size) {
                if (++calls == 2) {
                    nested = output.next();
                }
                return new ArrayList<>(size);
            }
        }

        final Factory factory = new Factory();
        try (Stream<ArrayList<Integer>> chunks = Stream.of(List.of(0, 1, 2, 3, 4, 5).iterator()).split(2, factory)) {
            factory.output = chunks.iteratorEx();
            assertEquals(List.of(0, 1), factory.output.next());
            assertEquals(List.of(2, 3), factory.output.next());
            assertEquals(List.of(4, 5), factory.nested);
            assertFalse(factory.output.hasNext());
        }
    }

    @Test
    public void completedMappersAndFinishersCanReadTheNextWindow() {
        final AtomicReference<Iterator<Integer>> next = new AtomicReference<>();
        try (Stream<Integer> pairs = Stream.of(List.of(0, 1, 2, 3).iterator()).slidingMap((a, b) -> a == 0 ? next.get().next() : b)) {
            next.set(pairs.iteratorEx());
            assertEquals(List.of(2, 3), pairs.toList());
        }
        try (Stream<Integer> groups = Stream.of(List.of(0, 1, 2, 3).iterator())
                .split(x -> x < 2, Collectors.collectingAndThen(Collectors.toList(), values -> values.get(0) == 0 ? next.get().next() : values.get(1)))) {
            next.set(groups.iteratorEx());
            assertEquals(List.of(3), groups.toList());
        }
    }

    @Test
    public void testSlidingMap() {
        {
            Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result = stream.slidingMap(1, false, (a, b) -> a + (b == null ? 0 : b)).toList();
            assertEquals(Arrays.asList(3, 5, 7, 9), result);

            Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result2 = stream2.slidingMap(2, false, (a, b) -> a + (b == null ? 0 : b)).toList();
            assertEquals(Arrays.asList(3, 7, 5), result2);

            Stream<Integer> stream3 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result3 = stream3.slidingMap(1, false, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 9, 12), result3);

            Stream<Integer> stream4 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result4 = stream4.slidingMap(2, false, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 12), result4);

            Stream<Integer> stream5 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result5 = stream5.slidingMap(3, false, (a, b, c) -> a + b + (c == null ? 0 : c)).toList();
            assertEquals(Arrays.asList(6, 9), result5);
        }

        {
            Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result = stream.slidingMap(1, true, (a, b) -> a + b).toList();
            assertEquals(Arrays.asList(3, 5, 7, 9), result);

            Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result2 = stream2.slidingMap(2, true, (a, b) -> a + (b == null ? 0 : b)).toList();
            assertEquals(Arrays.asList(3, 7), result2);

            Stream<Integer> stream3 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result3 = stream3.slidingMap(1, true, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 9, 12), result3);

            Stream<Integer> stream4 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result4 = stream4.slidingMap(2, true, (a, b, c) -> a + b + c).toList();
            assertEquals(Arrays.asList(6, 12), result4);

            Stream<Integer> stream5 = createStream(Arrays.asList(1, 2, 3, 4, 5));
            List<Integer> result5 = stream5.slidingMap(3, true, (a, b, c) -> a + b + (c == null ? 0 : c)).toList();
            assertEquals(Arrays.asList(6), result5);
        }
    }

    @Test
    public void testMapFirst() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.mapFirst(x -> x * 10).toList();
        assertEquals(Arrays.asList(10, 2, 3), result);

        assertEquals(Arrays.asList(10), singleElementStream.mapFirst(x -> x * 10).toList());

        assertTrue(emptyStream.mapFirst(x -> x * 10).toList().isEmpty());
    }

    @Test
    public void testMapFirstOrElse() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<String> result = stream.mapFirstOrElse(x -> "first:" + x, x -> "other:" + x).toList();
        assertEquals(Arrays.asList("first:1", "other:2", "other:3"), result);
    }

    @Test
    public void testMapLast() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.mapLast(x -> x * 10).toList();
        assertEquals(Arrays.asList(1, 2, 30), result);

        assertEquals(Arrays.asList(10), singleElementStream.mapLast(x -> x * 10).toList());
    }

    @Test
    public void testMapLastOrElse() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<String> result = stream.mapLastOrElse(x -> "last:" + x, x -> "other:" + x).toList();
        assertEquals(Arrays.asList("other:1", "other:2", "last:3"), result);
    }

    @Test
    public void firstAndLastMappingsProtectOnlyTheUnfinishedSourceRead() {
        for (final boolean first : new boolean[] { false, true }) {
            for (final boolean mapOthers : new boolean[] { false, true }) {
                final class Input implements Iterator<Integer> {
                    private Iterator<Integer> output;
                    private int position;
                    private boolean checked;

                    private void tryRecursiveRead() {
                        if (!checked) {
                            checked = true;
                            assertThrows(IllegalStateException.class, output::next);
                        }
                    }

                    @Override
                    public boolean hasNext() {
                        if (!first && position == 1) {
                            tryRecursiveRead();
                        }
                        return position < 3;
                    }

                    @Override
                    public Integer next() {
                        if (first) {
                            tryRecursiveRead();
                        }
                        return ++position;
                    }
                }

                final Input input = new Input();
                final Stream<Integer> source = Stream.of(input);
                final Stream<Integer> mapped;
                if (first) {
                    mapped = mapOthers ? source.mapFirstOrElse(n -> 10 * n, n -> -n) : source.mapFirst(n -> 10 * n);
                } else {
                    mapped = mapOthers ? source.mapLastOrElse(n -> 10 * n, n -> -n) : source.mapLast(n -> 10 * n);
                }

                try (mapped) {
                    input.output = mapped.iteratorEx();
                    final int sign = mapOthers ? -1 : 1;
                    assertEquals(first ? List.of(10, 2 * sign, 3 * sign) : List.of(sign, 2 * sign, 30), mapped.toList());
                    assertTrue(input.checked);
                }
            }
        }

        // Once the source read is committed, the mapper can take the next element.
        final var owner = new java.util.concurrent.atomic.AtomicReference<Iterator<Integer>>();
        try (Stream<Integer> mapped = Stream.of(List.of(1, 2, 3).iterator()).mapFirst(n -> n + owner.get().next())) {
            owner.set(mapped.iteratorEx());
            assertEquals(List.of(3, 3), mapped.toList());
        }
        try (Stream<Integer> mapped = Stream.of(List.of(1, 2).iterator()).mapLastOrElse(n -> -n, n -> n + owner.get().next())) {
            owner.set(mapped.iteratorEx());
            assertEquals(List.of(-1), mapped.toList());
        }
    }

    @Test
    public void lastMappingRechecksAListConsumedAfterLookahead() {
        for (final boolean mapOthers : new boolean[] { false, true }) {
            final Iterator<Integer> input = new ArrayList<>(List.of(1, 2, 3)).iterator();
            final Stream<Integer> source = Stream.of(input);
            try (var mapped = mapOthers ? source.mapLastOrElse(n -> 10 * n, n -> -n) : source.mapLast(n -> 10 * n)) {
                final Iterator<Integer> output = mapped.iteratorEx();
                assertEquals(mapOthers ? -1 : 1, output.next());
                assertEquals(2, input.next());
                assertTrue(output.hasNext());
                assertEquals(3, input.next());
                assertFalse(output.hasNext());
                assertThrows(NoSuchElementException.class, output::next);
            }
        }
    }

    @Test
    public void anOverlappingWindowCannotStartOnAnExhaustedLookahead() {
        final Stream<Integer> input = IntStream.range(0, 3).boxed();
        final Iterator<Integer> shared = input.iteratorEx();
        final List<Integer> seen = new ArrayList<>();

        try (var windows = input.onLast(seen::add).sliding(2, 1).dropWhile(window -> false)) {
            final var output = windows.iteratorEx();
            assertEquals(List.of(0, 1), output.next());
            assertEquals(2, shared.next());
            // Only the overlap remains. It cannot start another window or trigger the callback.
            assertFalse(output.hasNext());
            assertThrows(NoSuchElementException.class, output::next);
            assertTrue(seen.isEmpty());
        }
    }

    @Test
    public void lastMappingSeeksOnlyTheUnmappedPrefix() {
        final class Sized extends ObjIteratorEx<Long> {
            private long position;
            private int reads;

            @Override
            public boolean hasNext() {
                return position < Long.MAX_VALUE;
            }

            @Override
            public Long next() {
                // Stream.skip rechecks buffered prefixes every 1024 reads. Fail fast on a scalar walk.
                assertTrue(++reads <= 1026, "The non-final prefix should be skipped in bulk");
                return ++position;
            }

            @Override
            long remainingForCount() {
                return Long.MAX_VALUE - position;
            }

            @Override
            protected boolean canSeekWithoutTraversal() {
                return true;
            }

            @Override
            public void advance(final long n) {
                assertTrue(n > 0 && n < remainingForCount(), "The final element must be mapped");
                position += n;
            }
        }

        final List<Long> seen = new ArrayList<>();
        final Sized counted = new Sized();
        assertEquals(5, Stream.of(counted).onLast(seen::add).skip(Long.MAX_VALUE - 5).count());
        assertEquals(1, counted.reads);
        assertEquals(List.of(Long.MAX_VALUE), seen);
        assertEquals(List.of(Long.MAX_VALUE - 1, -Long.MAX_VALUE), Stream.of(new Sized()).mapLast(n -> -n).skip(Long.MAX_VALUE - 2).toList());
        final Sized advanced = new Sized();
        try (Stream<Long> mapped = Stream.of(advanced).mapLast(n -> -n)) {
            final ObjIteratorEx<Long> it = mapped.iteratorEx();
            it.advance(Long.MAX_VALUE - 1);
            assertEquals(0, advanced.reads);
            assertEquals(-Long.MAX_VALUE, it.next());
            assertFalse(it.hasNext());
        }
        assertEquals(3, Stream.of(List.of(1, 2, 3).iterator()).mapLastOrElse(n -> n, n -> {
            seen.add(n.longValue());
            return n;
        }).count());
        assertEquals(List.of(Long.MAX_VALUE, 1L, 2L), seen);
    }

    @Test
    public void testMapToCharFromIterator() {
        Stream<Integer> stream = createStream(Arrays.asList(65, 66, 67));
        char[] result = stream.mapToChar(x -> (char) x.intValue()).toArray();
        assertArrayEquals(new char[] { 'A', 'B', 'C' }, result);
    }

    @Test
    public void testMapToByte() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        byte[] result = stream.mapToByte(x -> x.byteValue()).toArray();
        assertArrayEquals(new byte[] { 1, 2, 3 }, result);
    }

    @Test
    public void testMapToShort() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        short[] result = stream.mapToShort(x -> x.shortValue()).toArray();
        assertArrayEquals(new short[] { 1, 2, 3 }, result);
    }

    @Test
    public void testMapToInt() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        int[] result = stream.mapToInt(x -> x * 2).toArray();
        assertArrayEquals(new int[] { 2, 4, 6 }, result);
    }

    @Test
    public void testMapToLong() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        long[] result = stream.mapToLong(x -> x.longValue() * 1000L).toArray();
        assertArrayEquals(new long[] { 1000L, 2000L, 3000L }, result);
    }

    @Test
    public void testMapToFloat() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        float[] result = stream.mapToFloat(x -> x.floatValue() / 2).toArray();
        assertArrayEquals(new float[] { 0.5f, 1.0f, 1.5f }, result, 0.001f);
    }

    @Test
    public void testMapToDouble() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        double[] result = stream.mapToDouble(x -> x.doubleValue() / 2).toArray();
        assertArrayEquals(new double[] { 0.5, 1.0, 1.5 }, result, 0.001);
    }

    @Test
    public void testFlatmap() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.flatmap(x -> Arrays.asList(x, x * 10)).toList();
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), result);
    }

    @Test
    public void testFlatMap() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.flatMap(x -> Stream.of(x, x * 10)).toList();
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result2 = stream2.flatMap(x -> x % 2 == 0 ? Stream.of(x) : Stream.empty()).toList();
        assertEquals(Arrays.asList(2), result2);
    }

    @Test
    public void testFlattMap() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.flatMapArray(x -> new Integer[] { x, x * 10 }).toList();
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), result);
    }

    @Test
    public void testFlatMapToChar() {
        Stream<String> stream = createStream(Arrays.asList("ab", "cd"));
        char[] result = stream.flatMapToChar(s -> CharStream.of(s.toCharArray())).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd' }, result);
    }

    @Test
    public void testFlatmapToChar() {
        Stream<String> stream = createStream(Arrays.asList("ab", "cd"));
        char[] result = stream.flatMapArrayToChar(String::toCharArray).toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c', 'd' }, result);
    }

    @Test
    public void testFlatmapToChar_nonParallel() {
        Stream<String> stream = createStream(Arrays.asList("ab", "cd"));
        char[] result = stream.flatMapArrayToChar(s -> s.toCharArray()).toArray();
        assertEquals(4, result.length);
    }

    @Test
    public void testFlatMapToByte() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        byte[] result = stream.flatMapToByte(x -> ByteStream.of((byte) x.intValue(), (byte) (x * 10))).toArray();
        assertArrayEquals(new byte[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatmapToByte() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        byte[] result = stream.flatMapArrayToByte(x -> new byte[] { x.byteValue(), (byte) (x * 10) }).toArray();
        assertArrayEquals(new byte[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatMapToShort() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        short[] result = stream.flatMapToShort(x -> ShortStream.of(x.shortValue(), (short) (x * 10))).toArray();
        assertArrayEquals(new short[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatmapToShort() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        short[] result = stream.flatMapArrayToShort(x -> new short[] { x.shortValue(), (short) (x * 10) }).toArray();
        assertArrayEquals(new short[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatmapToShort_nonParallel() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        short[] result = stream.flatMapArrayToShort(x -> new short[] { x.shortValue(), (short) (x * 2) }).toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testFlatMapToInt() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        int[] result = stream.flatMapToInt(x -> IntStream.of(x, x * 10)).toArray();
        assertArrayEquals(new int[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatmapToInt() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        int[] result = stream.flatMapArrayToInt(x -> new int[] { x, x * 10 }).toArray();
        assertArrayEquals(new int[] { 1, 10, 2, 20 }, result);
    }

    @Test
    public void testFlatmapToInt_nonParallel() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        int[] result = stream.flatMapArrayToInt(x -> new int[] { x, x * 10 }).toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testFlatMapToLong() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        long[] result = stream.flatMapToLong(x -> LongStream.of(x, x * 10L)).toArray();
        assertArrayEquals(new long[] { 1L, 10L, 2L, 20L }, result);
    }

    @Test
    public void testFlatmapToLong() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        long[] result = stream.flatMapArrayToLong(x -> new long[] { x, x * 10L }).toArray();
        assertArrayEquals(new long[] { 1L, 10L, 2L, 20L }, result);
    }

    @Test
    public void testFlatmapToLong_nonParallel() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        long[] result = stream.flatMapArrayToLong(x -> new long[] { x, (long) x * 100 }).toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testFlatMapToFloat() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        float[] result = stream.flatMapToFloat(x -> FloatStream.of(x, x * 10f)).toArray();
        assertArrayEquals(new float[] { 1f, 10f, 2f, 20f }, result, 0.001f);
    }

    @Test
    public void testFlatmapToFloat() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        float[] result = stream.flatMapArrayToFloat(x -> new float[] { x, x * 10f }).toArray();
        assertArrayEquals(new float[] { 1f, 10f, 2f, 20f }, result, 0.001f);
    }

    @Test
    public void testFlatmapToFloat_nonParallel() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        float[] result = stream.flatMapArrayToFloat(x -> new float[] { x, x * 1.5f }).toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testFlatMapToDouble() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        double[] result = stream.flatMapToDouble(x -> DoubleStream.of(x, x * 10.0)).toArray();
        assertArrayEquals(new double[] { 1.0, 10.0, 2.0, 20.0 }, result, 0.001);
    }

    @Test
    public void testFlatmapToDouble() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        double[] result = stream.flatMapArrayToDouble(x -> new double[] { x, x * 10.0 }).toArray();
        assertArrayEquals(new double[] { 1.0, 10.0, 2.0, 20.0 }, result, 0.001);
    }

    @Test
    public void testFlatmapToDouble_nonParallel() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        double[] result = stream.flatMapArrayToDouble(x -> new double[] { x, x * 2.5 }).toArray();
        assertEquals(6, result.length);
    }

    @Test
    public void testSplitWithChunkSize() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<List<Integer>> result = stream.split(2).toList();
        assertEquals(3, result.size());
        assertEquals(Arrays.asList(1, 2), result.get(0));
        assertEquals(Arrays.asList(3, 4), result.get(1));
        assertEquals(Arrays.asList(5), result.get(2));

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4));
        List<List<Integer>> result2 = stream2.split(2).toList();
        assertEquals(2, result2.size());
        assertEquals(Arrays.asList(1, 2), result2.get(0));
        assertEquals(Arrays.asList(3, 4), result2.get(1));
    }

    @Test
    public void testSplitByPredicate() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<List<Integer>> result = stream.split(x -> x % 2 == 0).toList();
        assertTrue(result.size() > 1);
    }

    @Test
    public void testSplitWithCollectionSupplier() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<LinkedList<Integer>> result = stream.split(2, IntFunctions.ofLinkedList()).toList();
        assertEquals(3, result.size());
        assertTrue(result.get(0) instanceof LinkedList);
    }

    @Test
    public void testSplitWithNullCollectionSupplier() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertThrows(IllegalArgumentException.class, () -> stream.split(2, (IntFunction<List<Integer>>) null).first());
    }

    @Test
    public void testSplit_Count_ConsumesIterator() {
        // count() consumes the iterator: hasNext() must return false afterwards.
        ObjIterator<List<Integer>> iter = createStream(Arrays.asList(1, 2, 3, 4, 5)).split(2, IntFunctions.ofList()).iterator();
        assertEquals(3, iter.count());
        assertFalse(iter.hasNext());

        ObjIterator<List<Integer>> iter2 = createStream(Arrays.asList(1, 2, 3, 4, 5)).split(2, IntFunctions.ofList()).iterator();
        assertEquals(Arrays.asList(1, 2), iter2.next());
        assertEquals(2, iter2.count());
        assertFalse(iter2.hasNext());
    }

    @Test
    public void testSplit_AdvanceWithNonPositiveDistanceDoesNotConsumeSource() {
        ObjIteratorEx<List<Integer>> collectionIter = createStream(Arrays.asList(1, 2, 3, 4)).split(2, IntFunctions.ofList()).iteratorEx();
        collectionIter.advance(-Long.MAX_VALUE); // Multiplying by chunkSize used to overflow to a positive distance.
        assertEquals(Arrays.asList(1, 2), collectionIter.next());

        ObjIteratorEx<Integer> collectorIter = createStream(Arrays.asList(1, 2, 3, 4)).split(2, Collectors.summingInt(Integer::intValue)).iteratorEx();
        collectorIter.advance(-Long.MAX_VALUE);
        assertEquals(3, collectorIter.next());
    }

    @Test
    public void testSplitWithChunkSizeAndCollector() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Integer> result = stream.split(2, Collectors.summingInt(Integer::intValue)).toList();
        assertEquals(Arrays.asList(3, 7, 5), result);
    }

    @Test
    public void testSplitAt() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Stream<Integer>> splits = stream.splitAt(3).toList();
        assertEquals(2, splits.size());
        assertEquals(Arrays.asList(1, 2, 3), splits.get(0).toList());
        assertEquals(Arrays.asList(4, 5), splits.get(1).toList());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        List<Stream<Integer>> splits2 = stream2.splitAt(0).toList();
        assertTrue(splits2.get(0).toList().isEmpty());
        assertEquals(Arrays.asList(1, 2, 3), splits2.get(1).toList());
    }

    @Test
    public void testSplitAtWithCollector() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Integer> result = stream.splitAt(3, Collectors.summingInt(Integer::intValue)).toList();
        assertEquals(Arrays.asList(6, 9), result);
    }

    @Test
    public void testSplit_withPredicateAndCollector() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 4, 3, 5));
        List<List<Integer>> result = stream.split(x -> x % 2 == 0, Collectors.toList()).toList();
        assertFalse(result.isEmpty());
    }

    @Test
    public void testsliding() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<List<Integer>> result = stream.sliding(3, 1).toList();
        assertEquals(3, result.size());
        assertEquals(Arrays.asList(1, 2, 3), result.get(0));
        assertEquals(Arrays.asList(2, 3, 4), result.get(1));
        assertEquals(Arrays.asList(3, 4, 5), result.get(2));

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        List<List<Integer>> result2 = stream2.sliding(2, 3).toList();
        assertEquals(2, result2.size());
        assertEquals(Arrays.asList(1, 2), result2.get(0));
        assertEquals(Arrays.asList(4, 5), result2.get(1));
    }

    @Test
    public void testSlidingWithCollector() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Integer> result = stream.sliding(3, 1, Collectors.summingInt(Integer::intValue)).toList();
        assertEquals(Arrays.asList(6, 9, 12), result);
    }

    @Test
    public void testSliding_withCollector_incrementGreaterThanWindowSize() {
        // increment > windowSize triggers toSkip branch
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        List<Integer> result = stream.sliding(2, 3, Collectors.summingInt(Integer::intValue)).toList();
        assertFalse(result.isEmpty());
        assertEquals(3, (int) result.get(0)); // 1+2
    }

    @Test
    public void testSliding_withCollectionSupplier_incrementGreaterThanWindowSize() {
        // increment > windowSize triggers toSkip branch in the IntFunction version
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        List<ArrayList<Integer>> result = stream.sliding(2, 3, ArrayList::new).toList();
        assertFalse(result.isEmpty());
        assertEquals(2, result.get(0).size());
    }

    @Test
    public void testSlidingCountAfterNextConsumesPendingGap() {
        final List<List<Integer>> sources = Arrays.asList(Arrays.asList(1), Arrays.asList(1, 2), Arrays.asList(1, 2, 3), Arrays.asList(1, 2, 3, 4, 5, 6));
        final long[] expectedRemainingCounts = { 0, 0, 0, 1 };

        for (int i = 0; i < sources.size(); i++) {
            final List<Integer> source = sources.get(i);
            final long expectedRemainingCount = expectedRemainingCounts[i];

            assertSlidingRemainingCount(createStream(source).sliding(2, 3, ArrayList::new), source, expectedRemainingCount);
            assertSlidingRemainingCount(createStream(source).sliding(2, 3, Collectors.toList()), source, expectedRemainingCount);
        }
    }

    @Test
    public void testSlidingCountPreservesExactCountWhenPrefixPlusRemainingExceedsLongMaxValue() {
        for (final int[] settings : new int[][] { { 2, 1 }, { 3, 1 }, { 3, 2 }, { 5, 3 } }) {
            final int windowSize = settings[0];
            final int increment = settings[1];
            final long expected = java.math.BigInteger.valueOf(Long.MAX_VALUE)
                    .add(java.math.BigInteger.valueOf(increment - 1))
                    .divide(java.math.BigInteger.valueOf(increment))
                    .longValueExact();

            assertHugeSlidingCount(createVirtuallyHugeIteratorStream(windowSize).sliding(windowSize, increment, ArrayList::new), windowSize, expected);
            assertHugeSlidingCount(createVirtuallyHugeIteratorStream(windowSize).sliding(windowSize, increment, Collectors.toList()), windowSize, expected);
        }
    }

    private static Stream<Integer> createVirtuallyHugeIteratorStream(final int initialWindowSize) {
        return Stream.of(new ObjIteratorEx<>() {
            private int cursor;
            private java.math.BigInteger remaining = java.math.BigInteger.valueOf(Long.MAX_VALUE).add(java.math.BigInteger.valueOf(initialWindowSize));

            @Override
            public boolean hasNext() {
                return remaining.signum() > 0;
            }

            @Override
            public Integer next() {
                if (!hasNext()) {
                    throw new java.util.NoSuchElementException();
                }

                remaining = remaining.subtract(java.math.BigInteger.ONE);
                return ++cursor;
            }

            @Override
            public long count() {
                final long result = remaining.longValueExact();
                remaining = java.math.BigInteger.ZERO;
                return result;
            }
        });
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static void assertHugeSlidingCount(final Stream<? extends List<Integer>> stream, final int windowSize, final long expectedCount) {
        try {
            final ObjIteratorEx<? extends List<Integer>> iter = stream.iteratorEx();

            assertEquals(windowSize, iter.next().size());
            assertEquals(expectedCount, iter.count());
            assertFalse(iter.hasNext());
            assertEquals(0, iter.count());
        } finally {
            stream.close();
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static void assertSlidingRemainingCount(final Stream<? extends List<Integer>> stream, final List<Integer> source,
            final long expectedRemainingCount) {
        try {
            final ObjIteratorEx<? extends List<Integer>> iter = stream.iteratorEx();

            assertEquals(source.subList(0, Math.min(2, source.size())), iter.next());
            assertEquals(expectedRemainingCount, iter.count());
            assertFalse(iter.hasNext());
        } finally {
            stream.close();
        }
    }

    @Test
    public void test_distinct_sort() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 2, 3, 3, 4, 5));
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), stream.sorted().distinct().toList());
    }

    @Test
    public void testDistinctAfterNaturalSortUsesEqualityForNonAdjacentDuplicates() {
        DistinctItem first = new DistinctItem(1, 1);
        DistinctItem second = new DistinctItem(2, 2);
        DistinctItem duplicateOfFirst = new DistinctItem(1, 3);

        Stream<DistinctItem> naturallySorted = new IteratorStream<>(Arrays.asList(first, second, duplicateOfFirst).iterator(), true, null, null);
        List<DistinctItem> result = naturallySorted.distinct().toList();

        assertEquals(Arrays.asList(first, second), result);
    }

    @Test
    public void testDistinctByKey() {
        Stream<String> stream = createStream(Arrays.asList("apple", "avocado", "banana", "blueberry"));
        List<String> result = stream.distinctBy(s -> s.charAt(0)).toList();
        assertEquals(2, result.size());
    }

    @Test
    public void testDistinct_isSortedBranch() {
        // sorted() triggers isSorted distinct path
        Stream<Integer> stream = createStream(Arrays.asList(1, 1, 2, 2, 3)).sorted();
        List<Integer> result = stream.distinct().toList();
        assertEquals(3, result.size());
        assertTrue(result.contains(1));
        assertTrue(result.contains(2));
        assertTrue(result.contains(3));
    }

    @Test
    public void testDistinct() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 2, 3, 3, 3, 1));
        List<Integer> result = stream.distinct().toList();
        assertEquals(Arrays.asList(1, 2, 3), result);

        assertTrue(emptyStream.distinct().toList().isEmpty());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertEquals(Arrays.asList(1, 2, 3), stream2.distinct().toList());
    }

    @Test
    public void testLimit() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertEquals(Arrays.asList(1, 2, 3), stream.limit(3).toList());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertTrue(stream2.limit(0).toList().isEmpty());

        Stream<Integer> stream3 = createStream(Arrays.asList(1, 2));
        assertEquals(Arrays.asList(1, 2), stream3.limit(10).toList());
    }

    @Test
    public void testSkip() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertEquals(Arrays.asList(3, 4, 5), stream.skip(2).toList());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertEquals(Arrays.asList(1, 2, 3), stream2.skip(0).toList());

        Stream<Integer> stream3 = createStream(Arrays.asList(1, 2, 3));
        assertTrue(stream3.skip(10).toList().isEmpty());
    }

    @Test
    public void testSkipAdvanceWithNonPositiveDistanceDoesNotConsumeSource() {
        final AtomicInteger consumed = new AtomicInteger();
        final ObjIteratorEx<Integer> iter = createStream(Arrays.asList(1, 2, 3, 4)).onEach(e -> consumed.incrementAndGet()).skip(2).iteratorEx();

        iter.advance(-1);
        assertEquals(0, consumed.get());
        assertEquals(3, iter.next());
        assertEquals(3, consumed.get());
    }

    @Test
    public void testTop() {
        {
            Stream<Integer> stream = createStream(Arrays.asList(5, 2, 8, 1, 9, 3));
            List<Integer> result = stream.top(3, Comparator.naturalOrder()).toList();
            assertEquals(3, result.size());
            assertTrue(result.containsAll(Arrays.asList(9, 8, 5)));

            Stream<Integer> stream2 = createStream(Arrays.asList(5, 2, 8, 1, 9, 3));
            List<Integer> result2 = stream2.top(3, Comparator.reverseOrder()).toList();
            assertEquals(3, result2.size());
            assertTrue(result2.containsAll(Arrays.asList(1, 2, 3)));
        }
        {
            Stream<Integer> stream = createStream(Arrays.asList(5, 2, 8, 1, 9, 3));
            Integer[] result = stream.top(3, Comparator.naturalOrder()).toArray(Integer[]::new);
            assertEquals(3, result.length);
            assertArrayEquals(new Integer[] { 5, 8, 9 }, result);

            Stream<Integer> stream2 = createStream(Arrays.asList(5, 2, 8, 1, 9, 3));
            Integer[] result2 = stream2.top(3, Comparator.reverseOrder()).toArray(Integer[]::new);
            assertEquals(3, result.length);
            assertArrayEquals(new Integer[] { 3, 1, 2 }, result2);
        }

    }

    @Test
    public void testTop_emptyResult() {
        // top(0) should return empty stream
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.top(0, Comparator.naturalOrder()).toList();
        assertEquals(0, result.size());
    }

    @Test
    public void testTopHugeLimitDoesNotPreallocateFromLimit() {
        List<Integer> result = createStream(Arrays.asList(3, 1, 2)).top(Integer.MAX_VALUE, Comparator.naturalOrder()).toList();
        assertEquals(3, result.size());
        assertTrue(result.containsAll(Arrays.asList(1, 2, 3)));
    }

    @Test
    public void testTopSupportsNullWhenComparatorDoes() {
        List<Integer> result = createStream(Arrays.asList(1, null, 2)).top(2, Comparator.nullsLast(Comparator.naturalOrder())).toList();

        assertEquals(2, result.size());
        assertTrue(result.contains(2));
        assertTrue(result.contains(null));
    }

    @Test
    public void testOnEach() {
        List<Integer> sideEffect = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.peek(sideEffect::add).toList();
        assertEquals(Arrays.asList(1, 2, 3), result);
        assertEquals(Arrays.asList(1, 2, 3), sideEffect);
    }

    @Test
    public void testOnEachFromIterator() {
        List<Integer> sideEffect = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = stream.onEach(sideEffect::add).toList();
        assertEquals(Arrays.asList(1, 2, 3), result);
        assertEquals(Arrays.asList(1, 2, 3), sideEffect);
    }

    @Test
    public void testForEach() {
        List<Integer> result = new ArrayList<>();
        multiElementStream.forEach(result::add);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testForEachWithOnComplete() {
        List<Integer> result = new ArrayList<>();
        AtomicInteger completed = new AtomicInteger(0);
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        stream.forEach(result::add, () -> completed.incrementAndGet());
        assertEquals(Arrays.asList(1, 2, 3), result);
        assertEquals(1, completed.get());
    }

    @Test
    public void testForEachWithFlatMapper() {
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        stream.forEach(x -> Arrays.asList("a" + x, "b" + x), (x, s) -> result.add(s));
        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), result);
    }

    @Test
    public void testForEachWithDoubleFlatMapper() {
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        stream.forEach(x -> Arrays.asList("a" + x, "b" + x), s -> Arrays.asList(s + "1", s + "2"), (x, s, t) -> result.add(t));
        assertEquals(Arrays.asList("a11", "a12", "b11", "b12", "a21", "a22", "b21", "b22"), result);
    }

    @Test
    public void testAcceptIfNotEmpty() {
        AtomicInteger sum = new AtomicInteger(0);
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        If.OrElse result = stream.acceptIfNotEmpty(s -> s.forEach(sum::addAndGet));
        assertTrue(result == If.OrElse.TRUE);
        assertEquals(6, sum.get());

        sum.set(0);
        If.OrElse emptyResult = emptyStream.acceptIfNotEmpty(s -> s.forEach(sum::addAndGet));
        assertTrue(emptyResult == If.OrElse.FALSE);
        assertEquals(0, sum.get());
    }

    @Test
    public void testForEach_withFlatMapper_nullCollection() {
        // flatMapper returns null -> action should not be called for that element
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        stream.forEach(x -> x == 2 ? null : Arrays.asList("val" + x), (x, s) -> result.add(s));
        assertEquals(2, result.size());
    }

    @Test
    public void testForEach_withDoubleFlatMapper_nullCollection() {
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        stream.forEach(x -> x == 2 ? null : Arrays.asList("a" + x), s -> Arrays.asList(s + "1"), (x, s, t) -> result.add(t));
        assertEquals(1, result.size());
    }

    @Test
    public void testForEachPairIncrement2() {
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        stream.forEachPair(2, (a, b) -> result.add(a + "," + b));
        assertEquals(Arrays.asList("1,2", "3,4", "5,6"), result);
    }

    @Test
    public void testForEachPair() {
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        stream.forEachPair(1, (a, b) -> result.add(a + "," + b));
        assertEquals(Arrays.asList("1,2", "2,3", "3,4"), result);

        List<String> result2 = new ArrayList<>();
        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4, 5));
        stream2.forEachPair(2, (a, b) -> result2.add(a + "," + b));
        assertEquals(Arrays.asList("1,2", "3,4", "5,null"), result2);
    }

    @Test
    public void testForEachPair_incrementGreaterThanWindowSize() {
        List<String> result = new ArrayList<>();
        // increment=3 > windowSize=2, so skip 1 element between pairs
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6, 7));
        stream.forEachPair(3, (a, b) -> result.add(a + "," + b));
        assertFalse(result.isEmpty());
    }

    @Test
    public void testForEachTripleIncrement3() {
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        stream.forEachTriple(3, (a, b, c) -> result.add(a + "," + b + "," + c));
        assertEquals(Arrays.asList("1,2,3", "4,5,6"), result);
    }

    @Test
    public void testForEachTriple() {
        List<String> result = new ArrayList<>();
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        stream.forEachTriple(1, (a, b, c) -> result.add(a + "," + b + "," + c));
        assertEquals(Arrays.asList("1,2,3", "2,3,4", "3,4,5"), result);

        List<String> result2 = new ArrayList<>();
        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        stream2.forEachTriple(2, (a, b, c) -> result2.add(a + "," + b + "," + c));
        assertEquals(Arrays.asList("1,2,3", "3,4,5", "5,6,null"), result2);
    }

    @Test
    public void testForEachTriple_increment2Branch() {
        List<String> result = new ArrayList<>();
        // increment=2 takes increment==2 branch
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        stream.forEachTriple(2, (a, b, c) -> result.add(a + "," + b + "," + c));
        assertFalse(result.isEmpty());
        assertTrue(result.get(0).contains(","));
    }

    @Test
    public void testForEachTriple_incrementGreaterThan3() {
        List<String> result = new ArrayList<>();
        // increment=4 > windowSize=3
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10));
        stream.forEachTriple(4, (a, b, c) -> result.add(a + "," + b + "," + c));
        assertFalse(result.isEmpty());
    }

    @Test
    public void testToArrayWithGenerator() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        Integer[] result = stream.toArray(Integer[]::new);
        assertArrayEquals(new Integer[] { 1, 2, 3 }, result);
    }

    @Test
    public void testToArray_closeStream() {
        // toArray(boolean) is protected; covered via public toArray()
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        Object[] arr = stream.toArray();
        assertEquals(3, arr.length);
    }

    @Test
    public void testToArray() {
        Object[] array = multiElementStream.toArray();
        assertArrayEquals(new Object[] { 1, 2, 3, 4, 5 }, array);

        assertEquals(0, emptyStream.toArray().length);
    }

    @Test
    public void testOnClose() {
        AtomicInteger closeCalls = new AtomicInteger(0);
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        stream.onClose(() -> closeCalls.incrementAndGet()).toList();
        assertEquals(1, closeCalls.get());

        closeCalls.set(0);
        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        stream2.onClose(() -> closeCalls.incrementAndGet()).onClose(() -> closeCalls.incrementAndGet()).toList();
        assertEquals(2, closeCalls.get());
    }

    @Test
    public void testStep() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10));
        List<Integer> result = stream.step(3).toList();
        assertEquals(Arrays.asList(1, 4, 7, 10), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertEquals(Arrays.asList(1), stream2.step(5).toList());
    }

    @Test
    public void testBuffered() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        List<Integer> result = stream.buffered().toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testToList() {
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), multiElementStream.toList());
        assertTrue(emptyStream.toList().isEmpty());
    }

    @Test
    public void testSorted() {
        Stream<Integer> stream = createStream(Arrays.asList(5, 3, 1, 4, 2));
        List<Integer> result = stream.sorted().toList();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(5, 3, 1, 4, 2));
        result = stream2.sorted(Comparator.reverseOrder()).toList();
        assertEquals(Arrays.asList(5, 4, 3, 2, 1), result);

        assertTrue(createStream(Collections.emptyList()).sorted().toList().isEmpty());
    }

    @Test
    public void testCycled() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2));
        List<Integer> result = stream.cycled(3).toList();
        assertEquals(Arrays.asList(1, 2, 1, 2, 1, 2), result);

        assertTrue(createStream(Collections.emptyList()).cycled(3).toList().isEmpty());
    }

    @Test
    public void testToSet() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 2, 3, 3, 3));
        Set<Integer> result = stream.toSet();
        assertEquals(3, result.size());
        assertTrue(result.containsAll(Arrays.asList(1, 2, 3)));
    }

    @Test
    public void testToCollection() {
        LinkedList<Integer> result = multiElementStream.toCollection(LinkedList::new);
        assertTrue(result instanceof LinkedList);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testToMultiset() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 2, 3, 3, 3));
        Multiset<Integer> result = stream.toMultiset();
        assertEquals(1, result.getCount(1));
        assertEquals(2, result.getCount(2));
        assertEquals(3, result.getCount(3));
    }

    @Test
    public void testToMultisetWithSupplier() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 2, 3, 3, 3));
        Multiset<Integer> result = stream.toMultiset(Multiset::new);
        assertEquals(1, result.getCount(1));
        assertEquals(2, result.getCount(2));
        assertEquals(3, result.getCount(3));
    }

    @Test
    public void testToMap() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        Map<Integer, String> result = stream.toMap(x -> x, x -> "value" + x);
        assertEquals(3, result.size());
        assertEquals("value1", result.get(1));
        assertEquals("value2", result.get(2));
        assertEquals("value3", result.get(3));
    }

    @Test
    public void testToMapWithMergeFunction() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 1, 3, 2));
        Map<Integer, Integer> result = stream.toMap(x -> x % 2, x -> x, (a, b) -> a + b);
        assertEquals(2, result.size());
        assertEquals(Integer.valueOf(5), result.get(1));
        assertEquals(Integer.valueOf(4), result.get(0));
    }

    @Test
    public void testToMapWithMapFactory() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        Map<Integer, String> result = stream.toMap(x -> x, x -> "v" + x, (a, b) -> a, java.util.LinkedHashMap::new);
        assertEquals(3, result.size());
        assertTrue(result instanceof java.util.LinkedHashMap);
    }

    @Test
    public void testToMultimap() {
        Stream<String> stream = createStream(Arrays.asList("a1", "a2", "b1", "b2"));
        Multimap<Character, String, List<String>> result = stream.toMultimap(s -> s.charAt(0), s -> s);
        assertEquals(Arrays.asList("a1", "a2"), result.get('a'));
        assertEquals(Arrays.asList("b1", "b2"), result.get('b'));
    }

    @Test
    public void testToMultimapWithSupplier() {
        Stream<String> stream = createStream(Arrays.asList("a1", "a2", "b1"));
        ListMultimap<Character, String> result = stream.toMultimap(s -> s.charAt(0), s -> s);
        assertEquals(2, result.get('a').size());
        assertEquals(1, result.get('b').size());
    }

    @Test
    public void testFoldLeft() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        Optional<Integer> result = stream.foldLeft((a, b) -> a + b);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(10), result.get());

        assertFalse(emptyStream.foldLeft((a, b) -> a + b).isPresent());
    }

    @Test
    public void testFoldLeftWithIdentity() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        Integer result = stream.foldLeft(0, (a, b) -> a + b);
        assertEquals(Integer.valueOf(10), result);

        assertEquals(Integer.valueOf(100), emptyStream.foldLeft(100, (a, b) -> a + b));
    }

    @Test
    public void testFoldRight() {
        Stream<String> stream = createStream(Arrays.asList("a", "b", "c"));
        Optional<String> result = stream.foldRight((a, b) -> a + b);
        assertTrue(result.isPresent());
        assertEquals("cba", result.get());
    }

    @Test
    public void testFoldRightWithIdentity() {
        Stream<String> stream = createStream(Arrays.asList("a", "b", "c"));
        String result = stream.foldRight("", (a, b) -> a + b);
        assertEquals("cba", result);
    }

    @Test
    public void testReduce() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        Optional<Integer> result = stream.reduce((a, b) -> a * b);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(24), result.get());
    }

    @Test
    public void testReduceWithIdentityAndCombiner() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        Integer result = stream.reduce(1, (a, b) -> a * b, (a, b) -> a * b);
        assertEquals(Integer.valueOf(24), result);
    }

    @Test
    public void testApplyIfNotEmpty() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        Optional<Integer> result = stream.applyIfNotEmpty(s -> s.reduce(0, Integer::sum));
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(6), result.get());

        Optional<Integer> emptyResult = emptyStream.applyIfNotEmpty(s -> s.reduce(0, Integer::sum));
        assertFalse(emptyResult.isPresent());
    }

    @Test
    public void testReduceWithIdentity() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        Integer result = stream.reduce(0, Integer::sum);
        assertEquals(Integer.valueOf(10), result);

        assertEquals(Integer.valueOf(100), createStream(Collections.<Integer> emptyList()).reduce(100, Integer::sum));
    }

    @Test
    public void testCollectWithSupplierAccumulatorCombiner() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        List<Integer> result = stream.collect(ArrayList::new, List::add, List::addAll);
        assertEquals(Arrays.asList(1, 2, 3, 4), result);
    }

    @Test
    public void testCollectWithJoining() {
        Stream<String> stream = createStream(Arrays.asList("a", "b", "c"));
        String result = stream.collect(Collectors.joining(", "));
        assertEquals("a, b, c", result);
    }

    @Test
    public void testCollectWithCollector() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4));
        List<Integer> result = stream.collect(Collectors.toList());
        assertEquals(Arrays.asList(1, 2, 3, 4), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4));
        Integer sum = stream2.collect(Collectors.summingInt(Integer::intValue));
        assertEquals(Integer.valueOf(10), sum);
    }

    @Test
    public void testTakeLast() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertEquals(Arrays.asList(3, 4, 5), stream.takeLast(3).toList());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertTrue(stream2.takeLast(0).toList().isEmpty());

        Stream<Integer> stream3 = createStream(Arrays.asList(1, 2));
        assertEquals(Arrays.asList(1, 2), stream3.takeLast(10).toList());
    }

    @Test
    public void testSkipLast() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertEquals(Arrays.asList(1, 2), stream.skipLast(3).toList());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertEquals(Arrays.asList(1, 2, 3), stream2.skipLast(0).toList());

        Stream<Integer> stream3 = createStream(Arrays.asList(1, 2));
        assertTrue(stream3.skipLast(10).toList().isEmpty());
    }

    @Test
    public void testSkipLastRejectsNegativeCount() {
        assertThrows(IllegalArgumentException.class, () -> createStream(Arrays.asList(1, 2, 3)).skipLast(-1));
    }

    @Test
    public void testMin() {
        Stream<Integer> stream = createStream(Arrays.asList(3, 1, 4, 1, 5));
        Optional<Integer> min = stream.min(Comparator.naturalOrder());
        assertTrue(min.isPresent());
        assertEquals(Integer.valueOf(1), min.get());

        assertFalse(emptyStream.min(Comparator.naturalOrder()).isPresent());
    }

    @Test
    public void testMin_isSortedBranch() {
        // sorted() triggers isSorted branch in min
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5)).sorted();
        Optional<Integer> min = stream.min(Comparator.naturalOrder());
        assertTrue(min.isPresent());
        assertEquals(Integer.valueOf(1), min.get());
    }

    @Test
    public void testMinMaxKthLargest_RejectNullComparator() {
        List<Integer> values = Arrays.asList(null, 2, null, 1);

        assertThrows(IllegalArgumentException.class, () -> createStream(values).min(null));
        assertThrows(IllegalArgumentException.class, () -> createStream(values).max(null));
        assertThrows(IllegalArgumentException.class, () -> createStream(Arrays.asList(3, 2, 1)).kthLargest(2, null));
    }

    @Test
    public void testMax() {
        Stream<Integer> stream = createStream(Arrays.asList(3, 1, 4, 1, 5));
        Optional<Integer> max = stream.max(Comparator.naturalOrder());
        assertTrue(max.isPresent());
        assertEquals(Integer.valueOf(5), max.get());

        assertFalse(emptyStream.max(Comparator.naturalOrder()).isPresent());
    }

    @Test
    public void testMaxAll() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 5, 3, 5, 2));
        List<Integer> result = stream.maxAll(Comparator.naturalOrder());
        assertEquals(Arrays.asList(5, 5), result);
    }

    @Test
    public void testMax_isSortedBranch() {
        // sorted() triggers isSorted branch in max
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5)).sorted();
        Optional<Integer> max = stream.max(Comparator.naturalOrder());
        assertTrue(max.isPresent());
        assertEquals(Integer.valueOf(5), max.get());
    }

    @Test
    public void testKthLargest() {
        Stream<Integer> stream = createStream(Arrays.asList(3, 1, 4, 1, 5, 9, 2));
        Optional<Integer> kth = stream.kthLargest(3, Comparator.naturalOrder());
        assertTrue(kth.isPresent());
        assertEquals(Integer.valueOf(4), kth.get());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2));
        assertFalse(stream2.kthLargest(3, Comparator.naturalOrder()).isPresent());
    }

    @Test
    public void testKthLargestHugeRankDoesNotPreallocateFromRank() {
        assertFalse(createStream(Arrays.asList(3, 1, 2)).kthLargest(Integer.MAX_VALUE, Comparator.naturalOrder()).isPresent());
    }

    @Test
    public void testKthLargestSupportsNonSelectedNull() {
        Optional<Integer> result = createStream(Arrays.asList(1, null, 3, 2)).kthLargest(2, Comparator.nullsFirst(Comparator.naturalOrder()));

        assertEquals(Integer.valueOf(2), result.get());
    }

    @Test
    public void testDistinctAfterCustomSortUsesEqualityForNonAdjacentDuplicates() {
        DistinctItem first = new DistinctItem(1, 1);
        DistinctItem second = new DistinctItem(2, 2);
        DistinctItem duplicateOfFirst = new DistinctItem(1, 3);

        List<DistinctItem> result = createStream(Arrays.asList(first, second, duplicateOfFirst)).sorted(Comparator.comparingInt(item -> item.rank))
                .distinct()
                .toList();

        assertEquals(Arrays.asList(first, second), result);
    }

    @Test
    public void testKthLargest_isSortedBranch() {
        // sorted() triggers isSorted branch in kthLargest
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5)).sorted();
        Optional<Integer> kth = stream.kthLargest(2, Comparator.naturalOrder());
        assertTrue(kth.isPresent());

        // empty sorted stream
        Stream<Integer> empty = createStream(Collections.<Integer> emptyList()).sorted();
        assertFalse(empty.kthLargest(1, Comparator.naturalOrder()).isPresent());

        // k > size returns empty
        Stream<Integer> small = createStream(Arrays.asList(1, 2)).sorted();
        assertFalse(small.kthLargest(5, Comparator.naturalOrder()).isPresent());
    }

    @Test
    public void testCount() {
        assertEquals(5, multiElementStream.count());
        assertEquals(0, emptyStream.count());
        assertEquals(1, singleElementStream.count());
    }

    @Test
    public void testAnyMatch() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertTrue(stream.anyMatch(x -> x > 3));

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertFalse(stream2.anyMatch(x -> x > 10));

        assertFalse(emptyStream.anyMatch(x -> true));
    }

    @Test
    public void testAllMatch() {
        Stream<Integer> stream = createStream(Arrays.asList(2, 4, 6));
        assertTrue(stream.allMatch(x -> x % 2 == 0));

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertFalse(stream2.allMatch(x -> x % 2 == 0));

        assertTrue(emptyStream.allMatch(x -> false));
    }

    @Test
    public void testNoneMatch() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 3, 5));
        assertTrue(stream.noneMatch(x -> x % 2 == 0));

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertFalse(stream2.noneMatch(x -> x % 2 == 0));

        assertTrue(emptyStream.noneMatch(x -> true));
    }

    @Test
    public void testHasMatchCountBetween_countExceedsAtMost() {
        // More matches than atMost -> returns false
        Stream<Integer> stream = createStream(Arrays.asList(2, 4, 6, 8, 10));
        assertFalse(stream.hasMatchCountBetween(1L, 3L, x -> x % 2 == 0));
    }

    @Test
    public void testNMatch() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertTrue(stream.hasMatchCountBetween(2, 3, x -> x % 2 == 0));

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3, 4, 5));
        assertFalse(stream2.hasMatchCountBetween(3, 4, x -> x % 2 == 0));

        assertTrue(emptyStream.hasMatchCountBetween(0, 0, x -> true));
    }

    @Test
    public void testFindFirst() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        Optional<Integer> result = stream.findFirst(x -> x > 3);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(4), result.get());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertFalse(stream2.findFirst(x -> x > 10).isPresent());
    }

    @Test
    public void testFindLast() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        Optional<Integer> result = stream.findLast(x -> x < 4);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(3), result.get());

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        assertFalse(stream2.findLast(x -> x > 10).isPresent());
    }

    @Test
    public void testAppendIfEmpty() {
        Stream<Integer> stream = createStream(Collections.emptyList());
        List<Integer> result = stream.appendIfEmpty(Arrays.asList(10, 20)).toList();
        assertEquals(Arrays.asList(10, 20), result);

        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result2 = stream2.appendIfEmpty(Arrays.asList(10, 20)).toList();
        assertEquals(Arrays.asList(1, 2, 3), result2);
    }

    @Test
    public void testAppendIfEmptyWithSupplier() {
        Stream<Integer> stream = createStream(Collections.emptyList());
        List<Integer> result = stream.appendIfEmpty(() -> Stream.of(10, 20)).toList();
        assertEquals(Arrays.asList(10, 20), result);

        AtomicInteger calls = new AtomicInteger(0);
        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result2 = stream2.appendIfEmpty(() -> {
            calls.incrementAndGet();
            return Stream.of(10, 20);
        }).toList();
        assertEquals(Arrays.asList(1, 2, 3), result2);
        assertEquals(0, calls.get());
    }

    @Test
    public void testAppendIfEmpty_withNonEmptyCollection() {
        Stream<Integer> nonEmpty = createStream(Arrays.asList(1, 2, 3));
        List<Integer> result = nonEmpty.appendIfEmpty(Arrays.asList(10, 20)).toList();
        // stream not empty, appendIfEmpty values not added
        assertEquals(Arrays.asList(1, 2, 3), result);
    }

    @Test
    public void testAppendIfEmpty_withEmptyStreamAndCollection() {
        Stream<Integer> empty = createStream(Collections.<Integer> emptyList());
        List<Integer> result = empty.appendIfEmpty(Arrays.asList(10, 20)).toList();
        assertEquals(Arrays.asList(10, 20), result);
    }

    @Test
    public void testIfEmpty() {
        AtomicInteger calls = new AtomicInteger(0);
        Stream<Integer> stream = createStream(Collections.emptyList());
        stream.ifEmpty(() -> calls.incrementAndGet()).toList();
        assertEquals(1, calls.get());

        calls.set(0);
        Stream<Integer> stream2 = createStream(Arrays.asList(1, 2, 3));
        stream2.ifEmpty(() -> calls.incrementAndGet()).toList();
        assertEquals(0, calls.get());
    }

    @Test
    public void testIteratorEx() {
        Iterator<Integer> iter = multiElementStream.iterator();
        assertTrue(iter.hasNext());
        assertEquals(Integer.valueOf(1), iter.next());
        assertTrue(iter.hasNext());
    }

    @Test
    public void testParallel() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        Stream<Integer> parallelStream = stream.parallel();
        assertTrue(parallelStream.isParallel());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), parallelStream.toList());
    }

    @Test
    public void testToJdkStream() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5));
        java.util.stream.Stream<Integer> jdkStream = stream.toJdkStream();
        List<Integer> result = jdkStream.collect(Collectors.toList());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);
    }

    @Test
    public void testIsEmpty_viaStream() {
        // isEmpty is a protected method called internally; test via indirect path
        // when stream is empty, operations like findFirst return empty
        Stream<Integer> empty = createStream(Collections.<Integer> emptyList());
        assertFalse(empty.findFirst().isPresent());

        Stream<Integer> nonEmpty = createStream(Arrays.asList(1));
        assertTrue(nonEmpty.findFirst().isPresent());
    }

    @Test
    public void testFirst() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        Optional<Integer> first = stream.first();
        assertTrue(first.isPresent());
        assertEquals(Integer.valueOf(1), first.get());

        assertFalse(createStream(Collections.emptyList()).first().isPresent());
    }

    @Test
    public void testLast() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3));
        Optional<Integer> last = stream.last();
        assertTrue(last.isPresent());
        assertEquals(Integer.valueOf(3), last.get());

        assertFalse(createStream(Collections.emptyList()).last().isPresent());
    }

    @Test
    public void testElementAt() {
        Stream<Integer> stream = createStream(Arrays.asList(10, 20, 30, 40));
        Optional<Integer> result = stream.elementAt(2);
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(30), result.get());

        assertFalse(createStream(Collections.emptyList()).elementAt(0).isPresent());
    }

    @Test
    public void testOnlyOne() {
        Stream<Integer> stream = createStream(Arrays.asList(42));
        Optional<Integer> result = stream.onlyOne();
        assertTrue(result.isPresent());
        assertEquals(Integer.valueOf(42), result.get());

        assertFalse(createStream(Collections.emptyList()).onlyOne().isPresent());
    }

    @Test
    public void testGroupTo() {
        Stream<Integer> stream = createStream(Arrays.asList(1, 2, 3, 4, 5, 6));
        Map<Integer, List<Integer>> result = stream.groupTo(x -> x % 2);
        assertEquals(2, result.size());
        assertEquals(3, result.get(0).size());
        assertEquals(3, result.get(1).size());
    }

    @Test
    public void testSlidingResumesOnlyTheUnfinishedGapAfterSourceFailure() {
        for (int shape = 0; shape < 4; shape++) {
            final int windowSize = shape == 1 ? 3 : 2;
            final int increment = windowSize + 3;
            final int size = increment * 2 + windowSize;
            for (boolean failHasNext : new boolean[] { false, true }) {
                for (boolean directNext : new boolean[] { false, true }) {
                    for (boolean countRemainder : new boolean[] { false, true }) {
                        for (boolean ignoreNotPaired : new boolean[] { false, true }) {
                            Iterator<Integer> source = new Iterator<>() {
                                private int index;
                                private boolean failed;

                                private void failOnce() {
                                    if (index == windowSize + 1 && !failed) {
                                        failed = true;
                                        throw new IllegalStateException("source failed partway through a window gap");
                                    }
                                }

                                @Override
                                public boolean hasNext() {
                                    if (failHasNext) {
                                        failOnce();
                                    }
                                    return index < size;
                                }

                                @Override
                                public Integer next() {
                                    if (!failHasNext) {
                                        failOnce();
                                    }
                                    if (index >= size) {
                                        throw new java.util.NoSuchElementException();
                                    }
                                    return index++;
                                }
                            };
                            Stream<List<Integer>> windows = switch (shape) {
                                case 0 -> Stream.of(source).slidingMap(increment, ignoreNotPaired, (a, b) -> Arrays.asList(a, b));
                                case 1 -> Stream.of(source).slidingMap(increment, ignoreNotPaired, (a, b, c) -> Arrays.asList(a, b, c));
                                case 2 -> Stream.of(source).sliding(windowSize, increment, n -> new ArrayList<Integer>(n));
                                default -> Stream.of(source).sliding(windowSize, increment, java.util.stream.Collectors.toList());
                            };
                            try (windows) {
                                ObjIteratorEx<List<Integer>> iterator = windows.iteratorEx();
                                assertEquals(windowSize == 2 ? Arrays.asList(0, 1) : Arrays.asList(0, 1, 2), iterator.next());
                                if (directNext) {
                                    assertThrows(IllegalStateException.class, iterator::next);
                                } else {
                                    assertThrows(IllegalStateException.class, iterator::hasNext);
                                }
                                if (countRemainder) {
                                    assertEquals(2, iterator.count(), "shape=" + shape);
                                } else {
                                    for (int start : new int[] { increment, increment * 2 }) {
                                        assertTrue(iterator.hasNext());
                                        assertTrue(iterator.hasNext());
                                        assertEquals(windowSize == 2 ? Arrays.asList(start, start + 1) : Arrays.asList(start, start + 1, start + 2),
                                                iterator.next(), "shape=" + shape);
                                    }
                                    assertFalse(iterator.hasNext());
                                    assertThrows(java.util.NoSuchElementException.class, iterator::next);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testTakeLastResumesPartialDrainWithoutNpe() {
        final Iterator<Integer> source = new Iterator<>() {
            private int next = 1;
            private boolean failed;

            @Override
            public boolean hasNext() {
                if (next == 3 && !failed) {
                    failed = true;
                    throw new IllegalStateException("drain failed");
                }
                return next <= 4;
            }

            @Override
            public Integer next() {
                return next++;
            }
        };

        final Stream<Integer> last = Stream.of(source).takeLast(2);
        final java.util.Iterator<Integer> iter = last.iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(3, iter.next());
        assertEquals(4, iter.next());
        assertFalse(iter.hasNext());
    }

    // ---- perf review 2026-09-26 G099 begin ----

    private static List<Integer> g099Source(final int size) {
        final List<Integer> list = new ArrayList<>(size);

        for (int i = 0; i < size; i++) {
            list.add(i % 3 == 1 ? null : i);
        }

        return list;
    }

    // G099-01: takeLast ring buffer - every wrap offset, nulls, count() and iterator exhaustion
    @Test
    public void testTakeLast_ringBufferWrapNullsAndCount() {
        for (final int n : new int[] { 1, 2, 3, 5, 16, 17, 33, 100 }) {
            for (int size = 0; size <= 40; size++) {
                final List<Integer> src = g099Source(size);
                final List<Integer> expected = src.subList(Math.max(0, size - n), size);

                assertEquals(expected, Stream.of(src.iterator()).takeLast(n).toList(), "n=" + n + ", size=" + size);
                assertEquals(expected.size(), Stream.of(src.iterator()).takeLast(n).count(), "n=" + n + ", size=" + size);

                final Iterator<Integer> iter = Stream.of(src.iterator()).takeLast(n).iterator();
                for (final Integer e : expected) {
                    assertTrue(iter.hasNext());
                    assertEquals(e, iter.next());
                }
                assertFalse(iter.hasNext());
                assertThrows(java.util.NoSuchElementException.class, iter::next);
            }
        }
    }

    private static Iterator<Integer> g099FailingNext(final int failAtCall, final int endAfterFailure) {
        // Yields 1, 2, 3, ...; the failAtCall-th next() throws once (consuming nothing). After that failure the
        // source ends once 'endAfterFailure' more elements were returned.
        return new Iterator<>() {
            private int value = 1;
            private int calls = 0;
            private int afterFailure = -1;

            @Override
            public boolean hasNext() {
                return afterFailure < 0 || afterFailure < endAfterFailure;
            }

            @Override
            public Integer next() {
                if (++calls == failAtCall) {
                    afterFailure = 0;
                    throw new IllegalStateException("read failed");
                }

                if (afterFailure >= 0) {
                    afterFailure++;
                }

                return value++;
            }
        };
    }

    private static List<Integer> g099Drain(final Iterator<Integer> iter) {
        final List<Integer> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        return result;
    }

    // A failed next() never evicts a successful read. The retry might see EOF immediately.
    @Test
    public void testTakeLast_failedReadWhenFullThenResume() {
        // The fourth read fails. No replacement was accepted, so [2, 3] is still the full tail.
        Iterator<Integer> iter = Stream.of(g099FailingNext(4, 0)).takeLast(2).iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(Arrays.asList(2, 3), g099Drain(iter));

        // same, but the source then yields 4 and 5 -> [4, 5]
        iter = Stream.of(g099FailingNext(4, 2)).takeLast(2).iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(Arrays.asList(4, 5), g099Drain(iter));

        // then yields only 4 -> [3, 4]
        iter = Stream.of(g099FailingNext(4, 1)).takeLast(2).iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(Arrays.asList(3, 4), g099Drain(iter));

        // window not yet full when the read fails (takeLast(5)): nothing is evicted -> [1, 2, 3]
        iter = Stream.of(g099FailingNext(4, 0)).takeLast(5).iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(Arrays.asList(1, 2, 3), g099Drain(iter));

        // wrapped ring (takeLast(3) over 1..7), failure on the 8th read, then 8 and 9 -> [7, 8, 9]
        iter = Stream.of(g099FailingNext(8, 2)).takeLast(3).iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(Arrays.asList(7, 8, 9), g099Drain(iter));

        // wrapped ring, failure on the 8th read, then exhausted -> [5, 6, 7]
        iter = Stream.of(g099FailingNext(8, 0)).takeLast(3).iterator();
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(Arrays.asList(5, 6, 7), g099Drain(iter));
    }

    // G099-02: skipLast ArrayDeque + null sentinel - nulls pass through, sizes around n
    @Test
    public void testSkipLast_nullsAndSizes() {
        for (final int n : new int[] { 1, 2, 3, 7, 17 }) {
            for (int size = 0; size <= 30; size++) {
                final List<Integer> src = g099Source(size);
                final List<Integer> expected = src.subList(0, Math.max(0, size - n));

                assertEquals(expected, Stream.of(src.iterator()).skipLast(n).toList(), "n=" + n + ", size=" + size);
                assertEquals(expected.size(), Stream.of(src.iterator()).skipLast(n).count(), "n=" + n + ", size=" + size);

                final Iterator<Integer> iter = Stream.of(src.iterator()).skipLast(n).iterator();
                for (final Integer e : expected) {
                    assertEquals(e, iter.next());
                }
                assertFalse(iter.hasNext());
                assertThrows(java.util.NoSuchElementException.class, iter::next);
            }
        }

        final List<Integer> allNulls = Arrays.asList(null, null, null, null);
        assertEquals(Arrays.asList(null, null), Stream.of(allNulls.iterator()).skipLast(2).toList());
    }

    // G099-03: sliding queue as ArrayDeque + null sentinel - windows, count, step (bulk advance with a non-empty
    // shared queue), the collector variant and a non-default collection supplier, all with null elements, against
    // the array-backed implementation
    @Test
    public void testSliding_nullsAdvanceCountAndCollector() {
        final IntFunction<LinkedList<Integer>> linkedListSupplier = n -> new LinkedList<>();

        for (int windowSize = 1; windowSize <= 5; windowSize++) {
            for (int increment = 1; increment <= 6; increment++) {
                for (int size = 0; size <= 13; size++) {
                    final List<Integer> src = g099Source(size);
                    final Integer[] array = src.toArray(new Integer[0]);
                    final String msg = "w=" + windowSize + ", i=" + increment + ", size=" + size;

                    final List<List<Integer>> expected = Stream.of(array).sliding(windowSize, increment).toList();

                    assertEquals(expected, Stream.of(src.iterator()).sliding(windowSize, increment).toList(), msg);
                    assertEquals(expected.size(), Stream.of(src.iterator()).sliding(windowSize, increment).count(), msg);
                    assertEquals(expected, Stream.of(src.iterator()).sliding(windowSize, increment, Collectors.toList()).toList(), msg);
                    assertEquals(expected.size(), Stream.of(src.iterator()).sliding(windowSize, increment, Collectors.toList()).count(), msg);
                    assertEquals(expected,
                            Stream.of(src.iterator()).sliding(windowSize, increment, linkedListSupplier).map(c -> (List<Integer>) new ArrayList<>(c)).toList(),
                            msg);

                    for (int step = 1; step <= 4; step++) {
                        final List<List<Integer>> expectedStepped = new ArrayList<>();

                        for (int i = 0; i < expected.size(); i += step) {
                            expectedStepped.add(expected.get(i));
                        }

                        final String msg2 = msg + ", step=" + step;

                        assertEquals(expectedStepped, Stream.of(src.iterator()).sliding(windowSize, increment).step(step).toList(), msg2);
                        assertEquals(expectedStepped, Stream.of(src.iterator()).sliding(windowSize, increment, Collectors.toList()).step(step).toList(), msg2);
                    }
                }
            }
        }
    }

    // G099-04: kthLargest on a sorted stream uses a ring buffer of the last k elements - sizes around k, growth past 16
    @Test
    public void testKthLargest_sortedBranchRingBuffer() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();

        for (final int k : new int[] { 1, 2, 3, 15, 16, 17, 32, 33, 40, 41, Integer.MAX_VALUE }) {
            for (int size = 0; size <= 40; size++) {
                final List<Integer> src = new ArrayList<>();
                for (int i = 0; i < size; i++) {
                    src.add((i * 7) % 11);
                }

                final List<Integer> sorted = new ArrayList<>(src);
                sorted.sort(cmp);

                final Optional<Integer> result = Stream.of(src.iterator()).sorted(cmp).kthLargest(k, cmp);

                if (k > size) {
                    assertFalse(result.isPresent(), "k=" + k + ", size=" + size);
                } else {
                    assertEquals(sorted.get(size - k), result.get(), "k=" + k + ", size=" + size);
                    assertEquals(Stream.of(src.iterator()).kthLargest(k, cmp).get(), result.get(), "k=" + k + ", size=" + size);
                }
            }
        }

        // nulls sorted first: a non-null kth element is found; a null kth element makes Optional.of throw
        final Comparator<Integer> nullsFirst = Comparator.nullsFirst(Comparator.naturalOrder());
        assertEquals(2, Stream.of(Arrays.asList(3, null, 1, 2).iterator()).sorted(nullsFirst).kthLargest(2, nullsFirst).get());
        assertThrows(NullPointerException.class, () -> Stream.of(Arrays.asList(3, null, 1, 2).iterator()).sorted(nullsFirst).kthLargest(4, nullsFirst));
    }

    // ---- perf review 2026-09-26 G099 end ----

    @SafeVarargs
    private static <T> Stream<T> it(final T... a) {
        return new IteratorStream<>(Arrays.asList(a).iterator());
    }

    @SafeVarargs
    private static <T> Stream<T> par(final T... a) {
        return new ParallelIteratorStream<>(Arrays.asList(a).iterator(), false, null, 4, null, null, false, null);
    }

    @Test
    public void testFlatMapArrayToPrimitivesParallel() {
        final char[] c = par("ab", "c").flatMapArrayToChar(String::toCharArray).sorted().toArray();
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, c);

        final byte[] b = par(1, 2).flatMapArrayToByte(x -> new byte[] { (byte) (int) x, (byte) (int) x }).sorted().toArray();
        assertArrayEquals(new byte[] { 1, 1, 2, 2 }, b);

        final short[] s = par(1, 2).flatMapArrayToShort(x -> new short[] { (short) (int) x }).sorted().toArray();
        assertArrayEquals(new short[] { 1, 2 }, s);

        final int[] i = par(1, 2).flatMapArrayToInt(x -> new int[] { x, x * 10 }).sorted().toArray();
        assertArrayEquals(new int[] { 1, 2, 10, 20 }, i);

        final long[] l = par(1, 2).flatMapArrayToLong(x -> new long[] { x }).sorted().toArray();
        assertArrayEquals(new long[] { 1, 2 }, l);

        final float[] f = par(1, 2).flatMapArrayToFloat(x -> new float[] { x }).sorted().toArray();
        assertArrayEquals(new float[] { 1f, 2f }, f);

        final double[] d = par(1, 2).flatMapArrayToDouble(x -> new double[] { x }).sorted().toArray();
        assertArrayEquals(new double[] { 1d, 2d }, d);
    }

    @Test
    public void testTopIteratorToArrayWithLargerArrayNullTerminates() {
        final Integer[] dest = { 9, 9, 9, 9, 9 };
        final Integer[] r = it(5, 1, 4, 2).top(2).iteratorEx().toArray(dest);
        assertSame(dest, r);
        assertEquals(2, new java.util.HashSet<>(Arrays.asList(r[0], r[1])).size());
        assertTrue(Arrays.asList(r[0], r[1]).containsAll(Arrays.asList(4, 5)));
        assertNull(r[2]);
        assertEquals(9, r[3].intValue());
    }

    @Test
    public void testForEachTripleSourceExhaustedDuringSkip() throws Exception {
        final List<String> out = new ArrayList<>();
        it(1, 2, 3, 4).forEachTriple(5, (a, b, c) -> out.add(a + "-" + b + "-" + c));
        assertEquals(Arrays.asList("1-2-3"), out);
    }

    @Test
    public void testMinOnSortedStreamReturnsFirst() {
        final Comparator<Integer> cmp = Comparator.reverseOrder();
        final Stream<Integer> s = new IteratorStream<>(Arrays.asList(3, 2, 1).iterator(), true, cmp, null);
        assertEquals(3, s.min(cmp).get().intValue());
    }

    @Test
    public void testAppendIfEmptyWithEmptyCollection() {
        assertEquals(Arrays.asList(1, 2), it(1, 2).appendIfEmpty(Collections.<Integer> emptyList()).toList());
    }

    @Test
    public void testAppendIfEmptySupplierAdvance() {
        final ObjIteratorEx<Integer> iter = it(1, 2, 3).appendIfEmpty(() -> Stream.of(7, 8)).iteratorEx();
        iter.advance(0);
        iter.advance(2);
        assertEquals(3, iter.next().intValue());
        assertFalse(iter.hasNext());

        final ObjIteratorEx<Integer> iter2 = IteratorStreamTest.<Integer> it().appendIfEmpty(() -> Stream.of(7, 8, 9)).iteratorEx();
        iter2.advance(1);
        assertEquals(8, iter2.next().intValue());
    }

    @Test
    public void testIfEmptyAdvance() {
        final AtomicInteger calls = new AtomicInteger();
        final ObjIteratorEx<Integer> iter = it(1, 2, 3).ifEmpty(calls::incrementAndGet).iteratorEx();
        iter.advance(-1);
        iter.advance(2);
        assertEquals(3, iter.next().intValue());
        assertEquals(0, calls.get());

        final ObjIteratorEx<Integer> iter2 = IteratorStreamTest.<Integer> it().ifEmpty(calls::incrementAndGet).iteratorEx();
        iter2.advance(1);
        assertFalse(iter2.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void testSplitWithCustomSupplierLargeChunkReleasesBuffer() {
        final int n = (1 << 16) + 2;
        final List<Integer> src = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            src.add(i);
        }

        final List<LinkedList<Integer>> chunks = new IteratorStream<>(src.iterator()).split(n - 1, k -> new LinkedList<Integer>()).toList();
        assertEquals(2, chunks.size());
        assertEquals(n - 1, chunks.get(0).size());
        assertEquals(1, chunks.get(1).size());
        assertEquals(n - 1, chunks.get(1).getFirst().intValue());
    }

    @Test
    public void testExhaustedIteratorsThrowNoSuchElement() {
        final CharIterator ci = it("a").flatMapArrayToChar(String::toCharArray).iterator();
        assertEquals('a', ci.nextChar());
        assertThrows(NoSuchElementException.class, ci::nextChar);

        final ByteIterator bi = it(1).flatMapArrayToByte(x -> new byte[] { 1 }).iterator();
        assertEquals(1, bi.nextByte());
        assertThrows(NoSuchElementException.class, bi::nextByte);

        final ShortIterator si = it(1).flatMapArrayToShort(x -> new short[] { 1 }).iterator();
        assertEquals(1, si.nextShort());
        assertThrows(NoSuchElementException.class, si::nextShort);

        final IntIterator ii = it(1).flatMapArrayToInt(x -> new int[] { 1 }).iterator();
        assertEquals(1, ii.nextInt());
        assertThrows(NoSuchElementException.class, ii::nextInt);

        final LongIterator li = it(1).flatMapArrayToLong(x -> new long[] { 1 }).iterator();
        assertEquals(1L, li.nextLong());
        assertThrows(NoSuchElementException.class, li::nextLong);

        final FloatIterator fi = it(1).flatMapArrayToFloat(x -> new float[] { 1 }).iterator();
        assertEquals(1f, fi.nextFloat());
        assertThrows(NoSuchElementException.class, fi::nextFloat);

        final DoubleIterator di = it(1).flatMapArrayToDouble(x -> new double[] { 1 }).iterator();
        assertEquals(1d, di.nextDouble());
        assertThrows(NoSuchElementException.class, di::nextDouble);

        final Iterator<ArrayList<Integer>> sp = it(1, 2).split(x -> x < 2, ArrayList::new).iterator();
        assertEquals(Arrays.asList(1), sp.next());
        assertEquals(Arrays.asList(2), sp.next());
        assertThrows(NoSuchElementException.class, sp::next);

        final Iterator<List<Integer>> sp2 = it(1).split(x -> true, Collectors.toList()).iterator();
        assertEquals(Arrays.asList(1), sp2.next());
        assertThrows(NoSuchElementException.class, sp2::next);
    }

    @Test
    public void testAppendIfEmptyAndIfEmptyNextWithoutHasNext() {
        assertEquals(1, it(1).appendIfEmpty(() -> Stream.of(7)).iteratorEx().next().intValue());
        assertEquals(7, IteratorStreamTest.<Integer> it().appendIfEmpty(() -> Stream.of(7)).iteratorEx().next().intValue());
        assertEquals(1, it(1).ifEmpty(() -> {
        }).iteratorEx().next().intValue());
    }

    @Test
    public void testFlatMapArrayCloseResourceWiredAndSafeMidArray() {
        try (final Stream<String> stream = it("a", "b").flatMapArray(s -> new String[] { s + "1", s + "2", s + "3" })) {
            final ObjIteratorEx<String> iter = stream.iteratorEx();
            assertEquals("a1", iter.next());
            // Closing the stream must run the wired closeResource() and cleanly stop mid-array without NPE.
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        final Integer[] data = new Integer[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        for (int round = 0; round < 10; round++) {
            final List<Integer> res = it(data).flatMapArray(i -> new Integer[] { i, i + 1, i + 2 }).parallel(4).filter(v -> v >= 0).limit(1).toList();
            assertEquals(1, res.size());
        }
    }

    @Test
    public void testDistinctCloseResourceWiredAndParallelSafe() {
        try (final Stream<Integer> stream = it(1, 1, 2, 2, 3, 3).distinct()) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertEquals(Integer.valueOf(1), iter.next());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        final Integer[] data = new Integer[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i % 60;
        }
        for (int round = 0; round < 10; round++) {
            final List<Integer> res = it(data).distinct().parallel(4).filter(v -> v >= 0).limit(1).toList();
            assertEquals(1, res.size());
        }
    }

    @Test
    public void testTopCloseResourceWiredAndParallelSafe() {
        try (final Stream<Integer> stream = it(5, 1, 4, 2, 3).top(3, Comparator.naturalOrder())) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertFalse(iter.supportsFailureAtomicAdvance());
            assertTrue(iter.hasNext());
            assertTrue(iter.supportsFailureAtomicAdvance());
            iter.next();
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
            assertEquals(0L, iter.count());
            assertArrayEquals(new Object[0], iter.toArray());
            final Integer[] target = new Integer[] { 99, 100 };
            assertSame(target, iter.toArray(target));
            assertNull(target[0]);
            assertTrue(iter.supportsFailureAtomicAdvance());
            iter.advance(1);
        }

        final Integer[] data = new Integer[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        for (int round = 0; round < 10; round++) {
            final List<Integer> res = it(data).top(60, Comparator.naturalOrder()).parallel(4).filter(v -> v >= 0).limit(1).toList();
            assertEquals(1, res.size());
        }
    }

    @Test
    public void testTakeLastCloseResourceWiredAndSafeAfterPartialInitFailure() {
        // Trigger a partial init() failure after window reaches size n, then close the stream.
        final ObjIteratorEx<Integer> failingSource = new ObjIteratorEx<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < 4;
            }

            @Override
            public Integer next() {
                if (idx == 2) {
                    idx++;
                    throw new IllegalStateException("source boom");
                }
                return idx++;
            }
        };

        try (final Stream<Integer> stream = new IteratorStream<>(failingSource).takeLast(2)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertThrows(IllegalStateException.class, iter::hasNext);
            // Closing must run the wired closeResource(), which marks the iterator closed so later calls report no elements.
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        // Normal close mid-iteration
        try (final Stream<Integer> stream = it(1, 2, 3, 4, 5).takeLast(3)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertEquals(Integer.valueOf(3), iter.next());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        // Parallel early close
        final Integer[] data = new Integer[120];
        for (int i = 0; i < data.length; i++) {
            data[i] = i;
        }
        for (int round = 0; round < 10; round++) {
            final List<Integer> res = it(data).takeLast(60).parallel(4).filter(v -> v >= 0).limit(1).toList();
            assertEquals(1, res.size());
        }
    }

    @Test
    public void testAppendIfEmptyClosedBeforeInitDoesNotPollUpstream() {
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ObjIteratorEx<Integer> upstream = new ObjIteratorEx<>() {
            private boolean consumed = false;

            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                return !consumed;
            }

            @Override
            public Integer next() {
                consumed = true;
                return 42;
            }
        };

        final Stream<Integer> stream = new IteratorStream<>(upstream).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return Stream.of(99);
        });
        final ObjIteratorEx<Integer> iter = stream.iteratorEx();
        stream.close();

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertTrue(iter.toList().isEmpty());
        assertEquals(0, hasNextCalls.get());
        assertEquals(0, supplierCalls.get());
    }

    /**
     * closeResource() of flatMapArray, distinct, top and takeLast marks the iterator closed: an iterator obtained
     * before close() reports no further elements afterwards.
     */
    @Test
    public void testIteratorsReportNoElementsAfterClose() {
        try (final Stream<String> stream = it("a", "b").flatMapArray(s -> new String[] { s + "1", s + "2" })) {
            final ObjIteratorEx<String> iter = stream.iteratorEx();
            assertEquals("a1", iter.next());
            assertEquals("a2", iter.next());
            assertEquals("b1", iter.next());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        try (final Stream<Integer> stream = it(1, 1, 2, 3).distinct()) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertEquals(Integer.valueOf(1), iter.next());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        try (final Stream<Integer> stream = it(5, 1, 4, 2, 3).top(2, Comparator.naturalOrder())) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            iter.next();
            stream.close();
            assertFalse(iter.hasNext());
            assertEquals(0L, iter.count());
        }

        try (final Stream<Integer> stream = it(1, 2, 3, 4).takeLast(2)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertEquals(Integer.valueOf(3), iter.next());
            stream.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void testSlidingMapExceptionRetryDoesNotCorruptWindowState() {
        final AtomicInteger biCalls = new AtomicInteger(0);
        try (Stream<String> s = Stream.of(Arrays.asList("a", "b", "c", "d").iterator()).slidingMap((x, y) -> {
            if (biCalls.getAndIncrement() == 0) {
                throw new IllegalStateException("bi boom");
            }
            return x + ":" + y;
        })) {
            final Iterator<String> it = s.iterator();
            assertThrows(IllegalStateException.class, it::next);
            assertTrue(it.hasNext());
            assertEquals("b:c", it.next());
            assertEquals("c:d", it.next());
            assertFalse(it.hasNext());
        }

        final AtomicInteger triCalls = new AtomicInteger(0);
        try (Stream<String> s = Stream.of(Arrays.asList("a", "b", "c", "d", "e").iterator()).slidingMap((x, y, z) -> {
            if (triCalls.getAndIncrement() == 0) {
                throw new IllegalStateException("tri boom");
            }
            return x + ":" + y + ":" + z;
        })) {
            final Iterator<String> it = s.iterator();
            assertThrows(IllegalStateException.class, it::next);
            assertTrue(it.hasNext());
            assertEquals("b:c:d", it.next());
            assertEquals("c:d:e", it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    public void testSkipLastCountAndBoundaryAndAppendIfEmptyCloseFailure() {
        final List<Integer> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            twenty.add(i);
        }
        assertEquals(4L, Stream.of(twenty.iterator()).skipLast(16).count());
        assertEquals(Arrays.asList(0, 1, 2, 3), Stream.of(twenty.iterator()).skipLast(16).toList());
        assertEquals(0L, Stream.of(Arrays.asList(1, 2).iterator()).skipLast(5).count());

        final java.util.concurrent.atomic.AtomicBoolean fallbackClosed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final IllegalStateException closeFail = new IllegalStateException("close boom");
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] outerRef = new Stream[1];
        outerRef[0] = Stream.of(Collections.<Integer> emptyIterator()).appendIfEmpty(() -> {
            outerRef[0].close();
            return Stream.of(10, 20).onClose(() -> {
                fallbackClosed.set(true);
                throw closeFail;
            });
        });
        final Iterator<Integer> it = outerRef[0].iterator();
        assertSame(closeFail, assertThrows(IllegalStateException.class, it::hasNext));
        assertTrue(fallbackClosed.get());
        assertFalse(it.hasNext());
    }
}
