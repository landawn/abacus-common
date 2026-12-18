package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Joiner;

@Tag("unit")
class StreamSplitAtSourceTest {
    @Test
    void formattingAndMembershipChecksReleaseThePartsTheyConsume() {
        for (int mode = 0; mode < 8; mode++) {
            for (final boolean reversed : new boolean[] { false, true }) {
                final AtomicInteger closes = new AtomicInteger();
                final AtomicInteger reads = new AtomicInteger();
                final Stream<Integer> source = Stream.of(1, 2, 3, 4).onEach(value -> reads.incrementAndGet()).onClose(closes::incrementAndGet);
                final Stream<Stream<Integer>> split = source.splitAt(2);
                final Stream<Stream<Integer>> parts = reversed ? split.reversed() : split;

                try (parts;
                     Stream<Integer> other = Stream.empty();
                     Stream<Integer> extra = Stream.empty()) {
                    switch (mode) {
                        case 0 -> assertEquals(2, parts.join("|").split("\\|").length);
                        case 1 -> {
                            try (Joiner joiner = Joiner.with("|")) {
                                assertSame(joiner, parts.joinTo(joiner));
                                assertEquals(2, joiner.toString().split("\\|").length);
                            }
                        }
                        case 2 -> parts.println();
                        case 3 -> assertFalse(parts.containsDuplicates());
                        case 4 -> assertFalse(parts.containsAll(other));
                        case 5 -> assertFalse(parts.containsAny(List.of(other)));
                        case 6 -> assertTrue(parts.containsNone(other));
                        default -> assertFalse(parts.containsAll(List.of(other, extra)));
                    }
                }
                assertEquals(1, closes.get(), "mode " + mode);
                assertEquals(2, reads.get(), "discarding the tail must not drain it");
            }
        }
    }

    @Test
    void joiningKeepsUserProvidedAndObservedStreamsOpen() {
        final AtomicInteger closes = new AtomicInteger();
        try (Stream<Integer> userValue = Stream.of(1).onClose(closes::incrementAndGet)) {
            assertEquals(userValue.toString(), Stream.of(userValue).join(","));
            assertEquals(0, closes.get());
        }
        assertEquals(1, closes.get());

        final List<Stream<Integer>> observed = new ArrayList<>();
        Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).onEach(observed::add).join(",");
        assertEquals(1, closes.get());
        assertEquals(List.of(1), observed.get(0).toList());
        assertEquals(List.of(2, 3), observed.get(1).toList());
        assertEquals(2, closes.get());
    }

    @Test
    void failedConversionsAndNaturalSortsReleaseOnlyUndeliveredParts() {
        for (int i = 0; i < 5; i++) {
            final int mode = i;
            final IllegalStateException cleanup = new IllegalStateException("close unclaimed tail");
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(() -> {
                closes.incrementAndGet();
                throw cleanup;
            }).splitAt(1);
            final RuntimeException failure = switch (mode) {
                case 0 -> assertThrows(IllegalArgumentException.class, parts::toDataset);
                case 1 -> assertThrows(IllegalArgumentException.class, () -> parts.reversed().toDataset(List.of("a", "b")));
                case 2 -> assertThrows(ClassCastException.class, parts::percentiles);
                case 3 -> assertThrows(ClassCastException.class, () -> parts.sorted().toList());
                default -> assertThrows(ClassCastException.class, () -> parts.reverseSorted().toList());
            };
            assertEquals(1, closes.get(), "mode " + mode);
            assertEquals(List.of(cleanup), List.of(failure.getSuppressed()), "mode " + mode);
        }
    }

    @Test
    void aDatasetOrSuccessfulNaturalSortHandsTheTailToItsCaller() {
        final AtomicInteger closes = new AtomicInteger();
        final List<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).toDataset(List.of("part")).getColumn("part");
        assertEquals(0, closes.get());
        assertEquals(List.of(1), parts.get(0).toList());
        assertEquals(List.of(2, 3), parts.get(1).toList());
        assertEquals(1, closes.get());

        final Stream<Integer> tail = Stream.of(4, 5, 6).onClose(closes::incrementAndGet).splitAt(1).skip(1).sorted().first().get();
        assertEquals(1, closes.get());
        assertEquals(List.of(5, 6), tail.toList());
        assertEquals(2, closes.get());

        assertEquals(1, Stream.of(7, 8).onClose(closes::incrementAndGet).splitAt(1).skip(1).reverseSorted().count());
        assertEquals(3, closes.get());
    }

    @Test
    void internallyBufferedPartsReleaseUnclaimedTailsAndTransferDeliveredOnes() {
        for (final int capacity : new int[] { 1, 2 }) {
            for (int mode = 0; mode < 6; mode++) {
                final AtomicInteger closes = new AtomicInteger();
                final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).splitAt(i -> i == 3);
                try (Stream<Stream<Integer>> buffered = parts.reversed().buffered(capacity)) {
                    switch (mode) {
                        case 0 -> assertTrue(buffered.iteratorEx().hasNext());
                        case 1 -> buffered.iteratorEx().advance(2);
                        case 2 -> assertEquals(2, buffered.count());
                        case 3 -> assertEquals(List.of(1, 2), buffered.skip(1).first().get().toList());
                        case 4 -> assertEquals(List.of(1, 2), buffered.takeLast(1).onlyOne().get().toList());
                        default -> {
                            final Stream<Integer> tail = buffered.first().get();
                            assertEquals(0, closes.get());
                            assertEquals(List.of(3, 4), tail.toList());
                        }
                    }
                }
                assertEquals(1, closes.get(), "mode " + mode + ", capacity " + capacity);
            }
        }
    }

    @Test
    void nonNullDistinctSplitChildrenKeepTheirOwnerDuringSelection() {
        for (int mode = 0; mode < 4; mode++) {
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Stream<Integer>> split = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
            switch (mode) {
                case 0 -> assertEquals(2, split.distinct().count());
                case 1 -> assertEquals(1, split.skipNulls().skip(1).count());
                case 2 -> assertEquals(List.of(1), split.reversed().distinct().last().get().toList());
                default -> assertEquals(1, split.skip(1).top(2).count());
            }
            assertEquals(1, closes.get(), "mode " + mode);
        }

        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> tail = Stream.of(1, 2).onClose(closes::incrementAndGet).splitAt(1).skipNulls().distinct().last().get();
        assertEquals(0, closes.get());
        assertEquals(List.of(2), tail.toList());
        assertEquals(1, closes.get());
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    void aFailedNaturalComparisonCannotAbandonAnUnpublishedTail() {
        // A raw natural comparator can reach these operations through generic forwarding code.
        for (final Comparator natural : List.of(Comparator.<Integer> naturalOrder(), Comparators.<Integer> nullsLast())) {
            for (int mode = 0; mode < 9; mode++) {
                final AtomicInteger closes = new AtomicInteger();
                final IllegalStateException cleanup = new IllegalStateException("unclaimed");
                final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(() -> {
                    closes.incrementAndGet();
                    throw cleanup;
                }).splitAt(1);
                final int action = mode;
                final ClassCastException failure = assertThrows(ClassCastException.class, () -> {
                    switch (action) {
                        case 0 -> parts.top(1).toList();
                        case 1 -> parts.min(natural);
                        case 2 -> parts.max(natural);
                        case 3 -> parts.kthLargest(1, natural);
                        case 4 -> parts.percentiles(natural);
                        case 5 -> parts.minAll(natural);
                        case 6 -> parts.parallel(2).maxAll(natural);
                        case 7 -> parts.sorted((Comparator) Comparator.reverseOrder()).count();
                        default -> parts.top(1, natural).count();
                    }
                });
                assertEquals(1, closes.get(), "mode " + mode);
                assertEquals(List.of(cleanup), List.of(failure.getSuppressed()), "mode " + mode);
            }
        }
    }

    @Test
    void closingAnInternalBufferCannotWaitForTheSplitOrPublishItsResult() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> input = Stream.of(List.of(1, 2, 3).iterator()).onClose(closes::incrementAndGet);
        final Stream<Stream<Integer>> buffered = input.splitAt(value -> {
            entered.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                finished.countDown();
            }
            return true;
        }).buffered(1);

        final ObjIteratorEx<Stream<Integer>> parts = buffered.iteratorEx();
        // A single common-pool worker may already be waiting for the producer.
        final CompletableFuture<Boolean> reader = CompletableFuture.supplyAsync(parts::hasNext, Thread::startVirtualThread);
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            CompletableFuture.runAsync(buffered::close, Thread::startVirtualThread).get(10, TimeUnit.SECONDS);
            assertEquals(1, closes.get());
        } finally {
            release.countDown();
            buffered.close();
        }
        assertTrue(finished.await(10, TimeUnit.SECONDS));
        assertFalse(reader.get(10, TimeUnit.SECONDS));
        assertFalse(parts.hasNext());
        assertThrows(NoSuchElementException.class, parts::next);
        assertEquals(1, closes.get());
    }

    @Test
    void orderingASinglePartRetainsItUntilItIsDelivered() {
        final Comparator<Stream<Integer>> unexpected = (a, b) -> {
            throw new AssertionError("a lone part cannot need a comparison");
        };
        for (int mode = 0; mode < 7; mode++) {
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Stream<Integer>> single = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).skip(1);
            switch (mode) {
                case 0 -> assertEquals(1, single.sorted(unexpected).count());
                case 1 -> assertEquals(1, single.top(2, unexpected).count());
                case 2 -> assertTrue(single.kthLargest(2, unexpected).isEmpty());
                case 3 -> assertEquals(1, single.sorted(unexpected).reversed().buffered(1).count());
                case 4 -> assertEquals(1, single.sortedBy(x -> 1).join(",").split(",").length);
                default -> {
                    final Stream<Integer> tail = (mode == 5 ? single.sorted(unexpected) : single.top(1, unexpected)).first().get();
                    assertEquals(0, closes.get());
                    assertEquals(List.of(2, 3), tail.toList());
                }
            }
            assertEquals(1, closes.get(), "mode " + mode);
        }
    }

    @Test
    void comparatorArgumentsRemainUsableAfterSubsequentSelectionOrFailure() {
        for (int mode = 0; mode < 7; mode++) {
            final AtomicInteger closes = new AtomicInteger();
            final List<Stream<Integer>> observed = new ArrayList<>();
            final Stream<Stream<Integer>> split = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
            final boolean fail = mode > 4;
            final Comparator<Stream<Integer>> comparator = (b, a) -> {
                observed.add(a);
                observed.add(b);
                if (fail) {
                    throw new IllegalArgumentException("failed comparison");
                }
                return 0;
            };
            switch (mode) {
                case 0 -> assertEquals(2, split.sorted(comparator).count());
                case 1 -> assertEquals(1, split.sorted(comparator).buffered(1).reversed().step(2).count());
                case 2 -> assertEquals(1, split.top(1, comparator).count());
                case 3 -> split.sorted(comparator).takeLast(1).join(",");
                case 4 -> assertThrows(TooManyElementsException.class, () -> split.sorted(comparator).onlyOne());
                case 5 -> assertThrows(IllegalArgumentException.class, () -> split.sorted(comparator).count());
                default -> assertThrows(IllegalArgumentException.class, () -> split.top(1, comparator).count());
            }
            assertEquals(0, closes.get(), "mode " + mode);
            assertEquals(2, observed.size());
            assertEquals(List.of(1), observed.get(0).toList());
            assertEquals(List.of(2, 3), observed.get(1).toList());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void aFailingSortKeyHandsOffOnlyThePartsItActuallyReceived() {
        for (int mode = 0; mode < 8; mode++) {
            final int order = mode;
            for (int failAt = 1; failAt <= 2; failAt++) {
                final int failurePosition = failAt;
                final AtomicInteger closes = new AtomicInteger();
                final List<Stream<Integer>> observed = new ArrayList<>();
                final IllegalArgumentException failure = new IllegalArgumentException("key");
                final ToIntFunction<Stream<Integer>> key = part -> {
                    observed.add(part);
                    if (observed.size() == failurePosition) {
                        throw failure;
                    }
                    return 1;
                };

                // The ordinary comparators and reversed object comparator map the second
                // element first. The reversed primitive comparators map the first one first.
                final boolean prefixFirst = order >= 5;
                final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
                final Stream<Stream<Integer>> sorted = sortParts(prefixFirst ? parts : parts.reversed(), order, key);
                assertSame(failure, assertThrows(IllegalArgumentException.class, sorted::count));
                assertEquals(failAt, observed.size());
                assertEquals(failAt == 1 ? 1 : 0, closes.get(), "order " + order);
                assertEquals(List.of(1), observed.get(0).toList());
                if (failAt == 2) {
                    assertEquals(List.of(2, 3), observed.get(1).toList());
                }
                assertEquals(1, closes.get());
            }
        }
    }

    private static Stream<Stream<Integer>> sortParts(final Stream<Stream<Integer>> parts, final int order, final ToIntFunction<Stream<Integer>> key) {
        return switch (order) {
            case 0 -> parts.sortedBy(key::applyAsInt);
            case 1 -> parts.sortedByInt(key);
            case 2 -> parts.sortedByLong(key::applyAsInt);
            case 3 -> parts.sortedByDouble(key::applyAsInt);
            case 4 -> parts.reverseSortedBy(key::applyAsInt);
            case 5 -> parts.reverseSortedByInt(key);
            case 6 -> parts.reverseSortedByLong(key::applyAsInt);
            default -> parts.reverseSortedByDouble(key::applyAsInt);
        };
    }

    @Test
    void aKeyMapperCanKeepAChildEvenWhenTheSortedStreamDiscardsBothParts() {
        final AtomicInteger closes = new AtomicInteger();
        final List<Stream<Integer>> observed = new ArrayList<>();
        final Stream<Stream<Integer>> split = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
        assertEquals(1, split.sortedByInt(part -> {
            observed.add(part);
            return observed.size();
        }).buffered(1).takeLast(1).count());
        assertEquals(0, closes.get());
        assertEquals(List.of(2, 3), observed.get(0).toList());
        assertEquals(List.of(1), observed.get(1).toList());
        assertEquals(1, closes.get());
    }

    @Test
    void closingInsideTheFirstKeyLookupStopsBeforeTheUnseenChild() {
        for (int order = 0; order < 8; order++) {
            final AtomicInteger closes = new AtomicInteger();
            final List<Stream<Integer>> seen = new ArrayList<>();
            final AtomicReference<Stream<Stream<Integer>>> sorted = new AtomicReference<>();
            final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
            sorted.set(sortParts(order >= 5 ? parts : parts.reversed(), order, part -> {
                seen.add(part);
                sorted.get().close();
                return 0;
            }));
            assertEquals(0, sorted.get().count());
            assertEquals(1, closes.get());
            assertEquals(1, seen.size());
            assertEquals(List.of(1), seen.get(0).toList());
        }
    }

    @Test
    void aKeyFailureKeepsTheUnseenTailsCleanupFailureSuppressed() {
        final IllegalArgumentException failure = new IllegalArgumentException("key");
        final IllegalStateException cleanup = new IllegalStateException("cleanup");
        final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(() -> {
            throw cleanup;
        }).splitAt(1).reversed();
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> parts.sortedByInt(part -> {
            throw failure;
        }).count()));
        assertEquals(List.of(cleanup), List.of(failure.getSuppressed()));
    }

    @Test
    void aNestedPositionalPrefixOwnsTheInnerPartsUntilDelivery() {
        for (int mode = 0; mode < 7; mode++) {
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Stream<Integer>> inner = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
            // The prefix of the second split can contain the first split's source.
            final Stream<Stream<Stream<Integer>>> outer = inner.reversed().splitAt(1);
            switch (mode) {
                case 0 -> assertEquals(2, outer.reversed().count());
                case 1 -> assertEquals(2, outer.buffered(1).count());
                case 2 -> assertEquals(1, outer.first().get().count());
                case 3 -> outer.first().get().close();
                case 4 -> assertEquals(1, outer.reversed().last().get().buffered(1).count());
                default -> {
                    final Stream<Stream<Integer>> prefix = (mode == 5 ? outer : outer.buffered(1)).first().get();
                    assertEquals(0, closes.get());
                    final Stream<Integer> tail = prefix.onlyOne().get();
                    assertEquals(0, closes.get());
                    assertEquals(List.of(2, 3), tail.toList());
                }
            }
            assertEquals(1, closes.get(), "mode " + mode);
        }
    }

    @Test
    void aFailedEndProbeReclaimsTheBufferedPartBeforeItCanEscape() {
        for (int mode = 0; mode < 4; mode++) {
            final IllegalStateException outer = new IllegalStateException("end of buffer");
            final IllegalArgumentException child = new IllegalArgumentException("close child");
            final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(() -> {
                throw child;
            }).splitAt(1).skip(1).onClose(() -> {
                throw outer;
            }).buffered(1);
            final int operation = mode;
            assertSame(outer, assertThrows(IllegalStateException.class, () -> {
                switch (operation) {
                    case 0 -> parts.last();
                    case 1 -> parts.onlyOne();
                    case 2 -> parts.splitAt(2).first();
                    default -> parts.splitAt(2).reversed().toList();
                }
            }));
            assertEquals(List.of(child), List.of(outer.getSuppressed()), "mode " + mode);
            parts.close();
        }
    }

    @Test
    void aBufferedNestedSplitCanRetryOrDiscardItsPartlyReadPrefix() {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicInteger closes = new AtomicInteger();
            final IllegalStateException outer = new IllegalStateException("end of buffer");
            final Stream<Stream<Integer>> parts = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).skip(1).onClose(() -> {
                throw outer;
            }).buffered(1);
            Stream<Integer> delivered = null;
            try (Stream<Stream<Stream<Integer>>> nested = parts.splitAt(2)) {
                final var iter = nested.iteratorEx();
                assertSame(outer, assertThrows(IllegalStateException.class, iter::next));
                assertEquals(0, closes.get());
                if (mode == 0) {
                    delivered = iter.next().onlyOne().get();
                } else if (mode == 1) {
                    iter.advance(1);
                    assertEquals(0, iter.next().count());
                }
            }
            if (mode == 0) {
                assertEquals(0, closes.get());
                assertEquals(List.of(2, 3), delivered.toList());
            }
            assertEquals(1, closes.get(), "mode " + mode);
        }
    }

    @Test
    void aFailedExtremumKeyDoesNotPublishTheFirstPart() {
        for (int mode = 0; mode < 4; mode++) {
            final AtomicInteger closes = new AtomicInteger();
            final List<Stream<Integer>> observed = new ArrayList<>();
            final IllegalArgumentException failure = new IllegalArgumentException("key");
            final Function<Stream<Integer>, Integer> key = part -> {
                observed.add(part);
                throw failure;
            };
            final Stream<Stream<Integer>> input = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).reversed();
            final Stream<Stream<Integer>> parts = mode < 2 ? input : input.parallel(2);
            final boolean maximum = (mode & 1) != 0;
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> {
                if (maximum) {
                    parts.maxBy(key);
                } else {
                    parts.minBy(key);
                }
            }));
            assertEquals(1, closes.get());
            assertEquals(1, observed.size());
            assertEquals(List.of(1), observed.get(0).toList());
        }
    }

    @Test
    void failedOuterCloseReclaimsASingleRankedPart() {
        for (int mode = 0; mode < 18; mode++) {
            final IllegalStateException outer = new IllegalStateException("outer close");
            final IllegalArgumentException child = new IllegalArgumentException("child close");
            final Stream<Stream<Integer>> single = Stream.of(1, 2, 3).onClose(() -> {
                throw child;
            }).splitAt(1).skip(1).onClose(() -> {
                throw outer;
            });
            final Stream<Stream<Integer>> ranked = mode < 9 ? single : single.parallel(2);
            final Comparator<Stream<Integer>> order = (a, b) -> 0;
            final int action = mode % 9;
            final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> {
                switch (action) {
                    case 0 -> ranked.min(order);
                    case 1 -> ranked.max(order);
                    case 2 -> ranked.minAll(order);
                    case 3 -> ranked.maxAll(order);
                    case 4 -> ranked.minBy(part -> 1);
                    case 5 -> ranked.maxBy(part -> 1);
                    case 6 -> ranked.foldLeft((a, b) -> a);
                    case 7 -> ranked.reduce((a, b) -> b);
                    default -> ranked.kthLargest(1, order);
                }
            });
            assertSame(outer, failure);
            assertEquals(List.of(child), List.of(failure.getSuppressed()), "mode " + mode);
            ranked.close();
        }
    }

    @Test
    void callerQueuesAndObserverCallbacksKeepThePartsTheyReceive() throws InterruptedException {
        final AtomicInteger closes = new AtomicInteger();
        final ArrayBlockingQueue<Stream<Integer>> queue = new ArrayBlockingQueue<>(1);
        final Stream<Integer> source = Stream.of(1, 2, 3).onClose(closes::incrementAndGet);
        final Stream<Integer> tail;
        try (Stream<Stream<Integer>> parts = source.splitAt(1).buffered(queue)) {
            assertEquals(List.of(1), parts.iteratorEx().next().toList());
            tail = queue.poll(5, TimeUnit.SECONDS);
        }
        assertEquals(0, closes.get());
        assertNotNull(tail);
        assertEquals(List.of(2, 3), tail.toList());
        assertEquals(1, closes.get());

        final List<Stream<Integer>> observed = new ArrayList<>();
        assertEquals(2, Stream.of(4, 5, 6).onClose(closes::incrementAndGet).splitAt(1).buffered(1).onEach(observed::add).count());
        assertEquals(1, closes.get());
        assertEquals(List.of(4), observed.get(0).toList());
        assertEquals(List.of(5, 6), observed.get(1).toList());
        assertEquals(2, closes.get());
    }

    @Test
    void bufferedCleanupFailureIsReportedOnceAndNeverReplacesAPrimaryFailure() {
        for (final boolean failFirst : new boolean[] { true, false }) {
            final AtomicInteger closes = new AtomicInteger();
            final IllegalStateException cleanup = new IllegalStateException("child close");
            final Stream<Integer> input = Stream.of(1, 2, 3).onClose(() -> {
                closes.incrementAndGet();
                throw cleanup;
            });
            final Stream<Stream<Integer>> parts = input.splitAt(1).reversed().buffered(1);
            if (failFirst) {
                final TooManyElementsException primary = assertThrows(TooManyElementsException.class, parts::onlyOne);
                assertEquals(List.of(cleanup), List.of(primary.getSuppressed()));
            } else {
                assertSame(cleanup, assertThrows(IllegalStateException.class, parts::count));
            }
            parts.close();
            assertEquals(1, closes.get());
        }
    }

    @Test
    void discardedPartsDoNotTakeOwnershipOfTheSource() {
        for (final boolean array : new boolean[] { false, true }) {
            for (final boolean byPosition : new boolean[] { false, true }) {
                for (int action = 0; action < 13; action++) {
                    final AtomicInteger closes = new AtomicInteger();
                    final Stream<Integer> source = (array ? Stream.of(1, 2, 3, 4) : Stream.of(List.of(1, 2, 3, 4).iterator())).onClose(closes::incrementAndGet);
                    final Stream<Stream<Integer>> split = byPosition ? source.splitAt(2) : source.splitAt(x -> x == 3);
                    switch (action) {
                        case 0 -> assertTrue(split.skip(2).toList().isEmpty());
                        case 1 -> assertFalse(split.skip(3).first().isPresent());
                        case 2 -> assertTrue(split.limit(2).skip(2).toList().isEmpty());
                        case 3 -> assertEquals(List.of(List.of(1, 2)), split.skipLast(1).map(Stream::toList).toList());
                        case 4 -> assertEquals(0, split.limit(2).skip(3).count());
                        case 5 -> assertEquals(List.of(List.of(1, 2)), split.skipRange(1, 2).map(Stream::toList).toList());
                        case 6 -> assertFalse(split.skipRange(0, 2).first().isPresent());
                        case 7 -> assertFalse(split.skip(1).skip(1).first().isPresent());
                        case 8 -> assertEquals(0, split.skip(2).limit(1).count());
                        case 9 -> assertFalse(split.skip(1).skipLast(1).first().isPresent());
                        case 10 -> assertTrue(split.limit(2).skipLast(2).toList().isEmpty());
                        case 11 -> assertTrue(split.takeLast(1).skip(1).toList().isEmpty());
                        default -> assertEquals(List.of(1, 2), split.takeLast(2).first().get().toList());
                    }
                    assertEquals(1, closes.get(), "action " + action + ", array " + array + ", positional " + byPosition);
                }
            }
        }
    }

    @Test
    void anEmittedTailStillOwnsItsSourceAfterBoundedSelection() {
        for (final boolean byPosition : new boolean[] { false, true }) {
            for (int action = 0; action < 4; action++) {
                final AtomicInteger closes = new AtomicInteger();
                final AtomicInteger reads = new AtomicInteger();
                final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).peek(x -> reads.incrementAndGet()).onClose(closes::incrementAndGet);
                final Stream<Stream<Integer>> split = byPosition ? source.splitAt(2) : source.splitAt(x -> x == 3);
                final Stream<Stream<Integer>> bounded = switch (action) {
                    case 0 -> split.skip(1);
                    case 1 -> split.limit(2).skip(1);
                    case 2 -> split.takeLast(1);
                    default -> split.skip(1).limit(1).takeLast(2);
                };
                assertEquals(0, reads.get());
                final Stream<Integer> tail = bounded.first().get();
                assertEquals(0, closes.get());
                assertEquals(byPosition ? 2 : 3, reads.get());
                assertEquals(List.of(3, 4), tail.toList());
                assertEquals(1, closes.get());
            }
        }
    }

    @Test
    void takeLastClosesTheOuterSplitBeforeReturningItsFirstPart() {
        for (final int n : new int[] { 1, 2, 3 }) {
            for (int action = 0; action < 3; action++) {
                final AtomicInteger parentCloses = new AtomicInteger();
                final AtomicInteger splitCloses = new AtomicInteger();
                final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).onClose(parentCloses::incrementAndGet);
                final Stream<Stream<Integer>> split = source.splitAt(2).onClose(splitCloses::incrementAndGet);
                Stream<Integer> tail = null;
                try (Stream<Stream<Integer>> result = split.takeLast(n)) {
                    final ObjIteratorEx<Stream<Integer>> parts = result.iteratorEx();
                    assertEquals(0, splitCloses.get());
                    assertTrue(parts.hasNext());
                    assertEquals(1, splitCloses.get());
                    assertEquals(0, parentCloses.get());
                    if (n >= 2) {
                        assertEquals(List.of(1, 2), parts.next().toList());
                    }
                    if (action == 1) {
                        parts.advance(1);
                        assertFalse(parts.hasNext());
                    } else if (action == 2) {
                        tail = parts.next();
                    }
                }
                if (tail != null) {
                    assertEquals(0, parentCloses.get());
                    assertEquals(List.of(3, 4), tail.toList());
                }
                assertEquals(1, parentCloses.get());
                assertEquals(1, splitCloses.get());
            }
        }
    }

    @Test
    void anOuterCloseFailureReleasesTheChildBeforeTheResultCanEscape() {
        for (int operation = 0; operation < 9; operation++) {
            final AtomicInteger closes = new AtomicInteger();
            final IllegalArgumentException outer = new IllegalArgumentException("outer close");
            final IllegalStateException inner = new IllegalStateException("child close");
            final Stream<Stream<Integer>> split = Stream.of(List.of(1, 2, 3).iterator()).onClose(() -> {
                closes.incrementAndGet();
                throw inner;
            }).splitAt(1);
            final Stream<Stream<Integer>> target = (operation == 4 ? split.reversed() : operation == 6 ? split.skip(1) : split).onClose(() -> {
                throw outer;
            });
            final int action = operation;
            assertSame(outer, assertThrows(IllegalArgumentException.class, () -> {
                switch (action) {
                    case 0 -> target.toList();
                    case 1 -> target.toSet();
                    case 2 -> target.toArray();
                    case 3 -> target.toArray(Stream[]::new);
                    case 4 -> target.first();
                    case 5 -> target.last();
                    case 6 -> target.onlyOne();
                    case 7 -> target.elementAt(1);
                    default -> target.toMultiset();
                }
            }));
            assertEquals(1, closes.get(), "operation " + operation);
            assertEquals(List.of(inner), List.of(outer.getSuppressed()));
        }
    }

    @Test
    void aFailedArrayGeneratorOrCopyDoesNotAbandonTheTail() {
        for (final boolean byPosition : new boolean[] { false, true }) {
            for (final boolean generatorFails : new boolean[] { false, true }) {
                final AtomicInteger closes = new AtomicInteger();
                final IllegalStateException closeFailure = new IllegalStateException("child close");
                final Stream<Integer> input = Stream.of(1, 2, 3).onClose(() -> {
                    closes.incrementAndGet();
                    throw closeFailure;
                });
                final Stream<Stream<Integer>> split = byPosition ? input.splitAt(1) : input.splitAt(n -> n == 2);
                final RuntimeException primary;
                if (generatorFails) {
                    final IllegalArgumentException failure = new IllegalArgumentException("generator");
                    primary = assertThrows(IllegalArgumentException.class, () -> split.toArray(size -> {
                        assertEquals(2, size);
                        throw failure;
                    }));
                    assertSame(failure, primary);
                } else {
                    primary = assertThrows(ArrayStoreException.class, () -> split.toArray(String[]::new));
                }
                assertEquals(1, closes.get());
                assertEquals(List.of(closeFailure), List.of(primary.getSuppressed()));
            }
        }
    }

    @Test
    void onlyOneClosesBothUndeliveredPartsAndPreservesTheCardinalityFailure() {
        for (final boolean reversed : new boolean[] { false, true }) {
            final AtomicInteger closes = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException("close source");
            final Stream<Stream<Integer>> split = Stream.of(List.of(1, 2, 3).iterator()).onClose(() -> {
                closes.incrementAndGet();
                throw failure;
            }).splitAt(1);

            final Stream<Stream<Integer>> parts = reversed ? split.reversed() : split;
            final TooManyElementsException primary = assertThrows(TooManyElementsException.class, parts::onlyOne);
            assertEquals(1, closes.get());
            assertEquals(List.of(failure), List.of(primary.getSuppressed()));
        }
    }

    @Test
    void reorderedSplitPartsReleaseOnlyUndeliveredChildren() {
        for (int mode = 0; mode < 5; mode++) {
            for (int action = 0; action < 6; action++) {
                final AtomicInteger closes = new AtomicInteger();
                final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).onClose(closes::incrementAndGet);
                final Stream<Stream<Integer>> split = source.splitAt(n -> n == 3);
                final Stream<Stream<Integer>> parts = switch (mode) {
                    case 0 -> split.reversed();
                    case 1 -> split.rotated(-1);
                    case 2 -> split.shuffled(new Random(4096));
                    case 3 -> split.reversed().limit(2);
                    default -> split.limit(2).reversed().takeLast(2).rotated(2);
                };

                Stream<Integer> delivered = null;
                try (parts) {
                    assertEquals(0, closes.get());
                    switch (action) {
                        case 0 -> assertEquals(2, parts.count());
                        case 1 -> assertEquals(List.of(1, 2), parts.last().get().toList());
                        case 2 -> assertEquals(List.of(1, 2), parts.skip(1).first().get().toList());
                        case 3 -> assertTrue(parts.iteratorEx().hasNext());
                        case 4 -> delivered = parts.first().get();
                        default -> delivered = parts.skipLast(1).first().get();
                    }
                }
                if (delivered != null) {
                    assertEquals(0, closes.get());
                    assertEquals(List.of(3, 4), delivered.toList());
                }
                assertEquals(1, closes.get(), "mode " + mode + ", action " + action);
            }
        }
    }

    @Test
    void failedShuffleReleasesTheSplitTail() {
        final AtomicInteger closes = new AtomicInteger();
        final IllegalArgumentException failure = new IllegalArgumentException("shuffle");
        final Stream<Stream<Integer>> split = Stream.of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
        final Stream<Stream<Integer>> parts = split.shuffled(new Random() {
            private static final long serialVersionUID = 1L;

            @Override
            public int nextInt(final int bound) {
                throw failure;
            }
        });
        assertSame(failure, assertThrows(IllegalArgumentException.class, parts::toList));
        assertEquals(1, closes.get());
    }

    @Test
    void countingAfterTakeLastAndSkipDoesNotBuildTheSplitPrefix() {
        for (final int n : new int[] { 1, 2, 3 }) {
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).peek(x -> reads.incrementAndGet()).onClose(closes::incrementAndGet);
            final Stream<Stream<Integer>> parts = source.splitAt(x -> {
                calls.incrementAndGet();
                return x == 3;
            });

            assertEquals(Math.min(n, 2) - 1, parts.takeLast(n).skip(1).count());
            assertEquals(0, calls.get(), "a count of both parts needs no split point");
            assertEquals(4, reads.get());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void steppingOverATailVisitsTheBoundaryBeforeTheGap() {
        for (final boolean shortCircuit : new boolean[] { false, true }) {
            final List<Integer> events = new ArrayList<>();
            final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).peek(events::add);
            final Stream<Stream<Integer>> parts = source.splitAt(x -> {
                events.add(-x);
                return x == 3;
            }).step(2);

            assertEquals(1, (shortCircuit ? parts.limit(1) : parts).count());
            assertEquals(shortCircuit ? List.of(1, -1, 2, -2, 3, -3) : List.of(1, -1, 2, -2, 3, -3, 4), events);
        }
    }

    @Test
    void excludingTheSecondPartDoesNotReadThroughItsLazyTail() {
        for (final boolean byPosition : new boolean[] { false, true }) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).peek(x -> reads.incrementAndGet()).onClose(closes::incrementAndGet);
            final Stream<Stream<Integer>> parts = byPosition ? source.splitAt(2) : source.splitAt(x -> x == 3);
            assertEquals(List.of(List.of(1, 2)), parts.skipRange(1, 3).map(Stream::toList).toList());
            assertEquals(byPosition ? 2 : 3, reads.get());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void aBufferedSplitReleasesTheDiscardedPrefixBeforeTheTailIsRead() throws Exception {
        try (Stream<Stream<Integer>> parts = Stream.of(List.of(1, 2, 3, 4).iterator()).splitAt(2).takeLast(2)) {
            final ObjIteratorEx<Stream<Integer>> it = parts.iteratorEx();
            assertTrue(it.hasNext());
            it.advance(1);

            final Field storage = it.getClass().getDeclaredField("parts");
            storage.setAccessible(true);
            assertNull(((Object[]) storage.get(it))[0]);
            assertEquals(List.of(3, 4), it.next().toList());
        }
    }

    @Test
    void partSelectionUsesTheLivePositionOfAPreviouslyExposedIterator() {
        for (int action = 0; action < 6; action++) {
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).onClose(closes::incrementAndGet);
            final Stream<Stream<Integer>> split = source.splitAt(2);
            final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
            final Stream<Stream<Integer>> selected = switch (action) {
                case 0 -> split.step(2);
                case 1 -> split.skipRange(1, 2);
                case 2 -> split.skipRange(2, 4).skipLast(1);
                case 3 -> split.limit(2).takeLast(1);
                case 4 -> split.limit(2).skipRange(0, 1);
                default -> split.step(2).skip(1);
            };
            assertEquals(List.of(1, 2), parts.next().toList());
            assertEquals(0, closes.get());
            if (action == 0) {
                assertEquals(1, selected.indexed().count());
            } else if (action == 1 || action == 3) {
                assertEquals(List.of(List.of(3, 4)), selected.map(Stream::toList).toList());
            } else {
                assertTrue(selected.toList().isEmpty());
            }
            assertEquals(1, closes.get(), "action " + action);
        }
    }

    @Test
    void skippingTheFirstPartOfAVirtualSourceDoesNotMaterializeIt() {
        for (final boolean limited : new boolean[] { false, true }) {
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Stream<Integer>> parts = Stream.repeat(42, Long.MAX_VALUE).onClose(closes::incrementAndGet).splitAt(Integer.MAX_VALUE);
            final Stream<Integer> tail = (limited ? parts.limit(2).skip(1) : parts.takeLast(1)).first().get();
            assertEquals(0, closes.get());
            assertEquals(Long.MAX_VALUE - Integer.MAX_VALUE, tail.count());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void anObservedTailCanBeRetainedByAPeekBeforeItIsSkipped() {
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<Stream<Integer>> observed = new AtomicReference<>();
        final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).onClose(closes::incrementAndGet);
        assertTrue(source.splitAt(2).peek(observed::set).skip(2).toList().isEmpty());
        assertEquals(0, closes.get());
        assertEquals(List.of(3, 4), observed.get().toList());
        assertEquals(1, closes.get());
    }

    @Test
    void aSourceCallbackCannotConsumePartsDuringAReadSkipOrCount() {
        for (int mode = 0; mode < 6; mode++) {
            final AtomicReference<ObjIteratorEx<Stream<Integer>>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).onClose(closes::incrementAndGet).peek(value -> {
                if (reads.incrementAndGet() == 1) {
                    final ObjIteratorEx<Stream<Integer>> parts = owner.get();
                    assertThrows(IllegalStateException.class, parts::next);
                    assertThrows(IllegalStateException.class, parts::hasNext);
                    assertThrows(IllegalStateException.class, parts::count);
                    assertThrows(IllegalStateException.class, () -> parts.advance(1));
                    parts.advance(0);
                }
            });
            try (Stream<Stream<Integer>> split = (mode & 1) == 0 ? source.splitAt(2) : source.splitAt(value -> value == 3)) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                owner.set(parts);
                if (mode < 4) {
                    if (mode < 2) {
                        assertEquals(List.of(1, 2), parts.next().toList());
                    } else {
                        parts.advance(1);
                    }
                    assertEquals(List.of(3, 4), parts.next().toList());
                } else {
                    assertEquals(2, parts.count());
                }
                assertFalse(parts.hasNext());
            }
            assertEquals(4, reads.get());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void aRecursiveSplitPredicateLeavesItsCandidateForRetry() {
        for (final boolean array : new boolean[] { true, false }) {
            final AtomicReference<ObjIteratorEx<Stream<Integer>>> owner = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> source = array ? Stream.of(1, 2, 3) : Stream.of(List.of(1, 2, 3).iterator());
            try (Stream<Stream<Integer>> split = source.splitAt(value -> {
                if (calls.incrementAndGet() == 2) {
                    owner.get().next();
                }
                return value == 2;
            })) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                owner.set(parts);
                assertThrows(IllegalStateException.class, parts::next);
                assertEquals(List.of(1), parts.next().toList());
                assertEquals(List.of(2, 3), parts.next().toList());
                assertEquals(3, calls.get());
            }
        }
    }

    @Test
    void aTailBulkReadCannotLoseItsBoundaryToARecursiveRead() {
        for (final boolean count : new boolean[] { true, false }) {
            final AtomicReference<ObjIteratorEx<Integer>> owner = new AtomicReference<>();
            final Stream<Integer> source = Stream.of(List.of(1, 2, 3, 4).iterator()).peek(value -> {
                if (value == 3) {
                    assertThrows(IllegalStateException.class, owner.get()::next);
                }
            });
            final List<Stream<Integer>> parts = source.splitAt(value -> value == 2).toList();
            assertEquals(List.of(1), parts.get(0).toList());
            try (Stream<Integer> tail = parts.get(1)) {
                final ObjIteratorEx<Integer> cursor = tail.iteratorEx();
                owner.set(cursor);
                if (count) {
                    assertEquals(3, cursor.count());
                } else {
                    cursor.advance(2);
                    assertEquals(4, cursor.next());
                }
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void retryingAPartialPrefixSkipResumesAtTheOriginalBoundary() {
        for (final boolean retrySkip : new boolean[] { true, false }) {
            final IllegalStateException failure = new IllegalStateException();
            try (Stream<Stream<Integer>> split = Stream.of(failingRead(1, failure)).splitAt(3)) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                assertSame(failure, assertThrows(IllegalStateException.class, () -> parts.advance(1)));
                if (retrySkip) {
                    parts.advance(1);
                } else {
                    assertEquals(List.of(2, 3), parts.next().toList());
                }
                assertEquals(List.of(4), parts.next().toList());
            }
        }
    }

    @Test
    void retryingAPrefixSkipThroughAnAdapterDoesNotMoveTheSplitPoint() {
        for (int mode = 0; mode < 9; mode++) {
            for (final boolean retrySkip : new boolean[] { false, true }) {
                final IllegalStateException failure = new IllegalStateException();
                final Stream<Integer> source = Stream.of(failingRead(2, failure));
                final Stream<Integer> adapted = switch (mode) {
                    case 0 -> source.limit(4);
                    case 1 -> source.skip(1);
                    case 2 -> source.limit(4).skip(1);
                    case 3 -> source.mapFirst(n -> n);
                    case 4 -> source.dropWhile(n -> false);
                    case 5 -> source.skipRange(5, 6);
                    case 6 -> source.appendIfEmpty(0);
                    case 7 -> source.splitAt(n -> true).skip(1).first().get();
                    default -> source.ifEmpty(() -> {
                        throw new AssertionError("The failure occurs after two elements");
                    });
                };
                try (Stream<Stream<Integer>> split = adapted.splitAt(mode == 1 || mode == 2 ? 2 : 3)) {
                    final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                    assertSame(failure, assertThrows(IllegalStateException.class, () -> parts.advance(1)));
                    if (retrySkip) {
                        parts.advance(1);
                    } else {
                        // Only the predicate split still has the first value buffered after the failed skip.
                        assertEquals(mode == 7 ? List.of(1, 3) : List.of(3), parts.next().toList(), "mode " + mode);
                    }
                    assertEquals(List.of(4), parts.next().toList(), "mode " + mode);
                    assertFalse(parts.hasNext());
                }
            }
        }
    }

    @Test
    void skippingALookaheadPrefixRemembersTheOutputsDiscardedBeforeAFailure() {
        for (final boolean retrySkip : new boolean[] { false, true }) {
            final IllegalStateException failure = new IllegalStateException();
            try (Stream<Stream<Integer>> split = Stream.of(failingRead(2, failure)).skipLast(1).splitAt(2)) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                assertSame(failure, assertThrows(IllegalStateException.class, () -> parts.advance(1)));
                if (retrySkip) {
                    parts.advance(1);
                } else {
                    assertEquals(List.of(2), parts.next().toList());
                }
                assertEquals(List.of(3), parts.next().toList());
            }
        }
    }

    @Test
    void retryingAStepOverALookaheadResumesInsideTheGap() {
        final IllegalStateException failure = new IllegalStateException();
        try (Stream<Integer> values = Stream.of(failingRead(3, failure)).append(Stream.of(5, 6, 7, 8)).skipLast(1).step(3)) {
            final ObjIteratorEx<Integer> cursor = values.iteratorEx();
            assertEquals(1, cursor.next());
            assertSame(failure, assertThrows(IllegalStateException.class, cursor::hasNext));
            assertEquals(List.of(4, 7), cursor.toList());
        }
    }

    @Test
    void cyclesReportHowMuchOfTheFirstRoundWasSkippedBeforeFailure() {
        for (final boolean finite : new boolean[] { true, false }) {
            final IllegalStateException failure = new IllegalStateException();
            final Stream<Integer> source = Stream.of(failingRead(2, failure));
            try (Stream<Stream<Integer>> split = (finite ? source.cycled(2) : source.cycled()).splitAt(3)) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                assertSame(failure, assertThrows(IllegalStateException.class, () -> parts.advance(1)));
                parts.advance(1);
                assertEquals(List.of(4, 1, 2, 3, 4), parts.next().limit(5).toList());
            }
        }
    }

    @Test
    void aFailedPredicateSkipKeepsAnEarlierCollectedPrefix() {
        for (final boolean retrySkip : new boolean[] { true, false }) {
            final AtomicInteger attempts = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException();
            try (Stream<Stream<Integer>> split = Stream.of(1, 2, 3, 4).splitAt(value -> {
                if (value == 3 && attempts.incrementAndGet() <= 2) {
                    throw failure;
                }
                return value == 3;
            })) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                assertSame(failure, assertThrows(IllegalStateException.class, parts::next));
                assertSame(failure, assertThrows(IllegalStateException.class, () -> parts.advance(1)));
                if (retrySkip) {
                    parts.advance(1);
                } else {
                    assertEquals(List.of(1, 2), parts.next().toList());
                }
                assertEquals(List.of(3, 4), parts.next().toList());
            }
        }
    }

    @Test
    void manualSplitCountsAndGroupedTailsCanFitWhenSourceLengthDoesNot() {
        for (final boolean byPosition : new boolean[] { true, false }) {
            final Stream<Long> range = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed();
            try (Stream<Stream<Long>> split = byPosition ? range.splitAt(1) : range.splitAt(value -> true)) {
                final ObjIteratorEx<Stream<Long>> parts = split.iteratorEx();
                assertEquals(2, parts.count());
                assertFalse(parts.hasNext());
            }
            final Stream<Integer> joined = Stream.concat(Stream.repeat(42, Long.MAX_VALUE), Stream.of(0));
            try (Stream<Stream<Integer>> split = byPosition ? joined.splitAt(1) : joined.splitAt(value -> true)) {
                assertEquals(2, split.iteratorEx().count());
            }
        }

        final List<Stream<Long>> parts = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().splitAt(value -> true).toList();
        assertEquals(0, parts.get(0).count());
        assertEquals(1L << 62, parts.get(1).split(4).count());
    }

    @Test
    void closingWhileTheBoundaryIsBeingTestedDoesNotWaitOrPublishATail() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicReference<Stream<Stream<Integer>>> current = new AtomicReference<>();
        final Stream<Integer> source = Stream.of(List.of(1, 2, 3).iterator());
        current.set(source.onClose(closed::incrementAndGet).splitAt(element -> {
            assertDoesNotThrow(() -> CompletableFuture.runAsync(current.get()::close).get(10, TimeUnit.SECONDS));
            return true;
        }));
        final var parts = current.get().iteratorEx();
        assertEquals(List.of(), parts.next().toList());
        assertFalse(parts.hasNext());
        assertEquals(1, closed.get());
    }

    @Test
    void closingFromAnotherThreadAfterHandoffLeavesTheSourceWithTheTail() throws Exception {
        for (final boolean byPosition : new boolean[] { true, false }) {
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer> source = Stream.of(List.of(1, 2, 3).iterator());
            final Stream<Integer> input = source.onClose(closed::incrementAndGet);
            final Stream<Stream<Integer>> split = byPosition ? input.splitAt(1) : input.splitAt(n -> n == 2);
            final var parts = split.iteratorEx();
            assertEquals(List.of(1), parts.next().toList());
            try (var tail = parts.next()) {
                CompletableFuture.runAsync(split::close).get(10, TimeUnit.SECONDS);
                assertEquals(0, closed.get());
                assertEquals(List.of(2, 3), tail.toList());
            } finally {
                split.close();
            }
            assertEquals(1, closed.get());
        }
    }

    private static Iterator<Integer> failingRead(final int after, final IllegalStateException failure) {
        return new Iterator<>() {
            private int consumed;
            private boolean failed;

            @Override
            public boolean hasNext() {
                return consumed < 4;
            }

            @Override
            public Integer next() {
                if (consumed == after && !failed) {
                    failed = true;
                    throw failure;
                }
                return ++consumed;
            }
        };
    }

    @Test
    void aFailedPrefixReadPreservesTheSplitPositionAndCollectedValues() throws Exception {
        for (final boolean byPosition : new boolean[] { true, false }) {
            for (final boolean skipAfterFailure : new boolean[] { true, false }) {
                final IllegalStateException failure = new IllegalStateException();
                final Stream<Integer> input = Stream.of(failingRead(2, failure));
                try (Stream<Stream<Integer>> split = byPosition ? input.splitAt(3) : input.splitAt(n -> n == 4)) {
                    final var parts = split.iteratorEx();
                    assertSame(failure, assertThrows(IllegalStateException.class, parts::next));
                    if (skipAfterFailure) {
                        parts.advance(1);
                    } else {
                        assertEquals(List.of(1, 2, 3), parts.next().toList());
                    }
                    assertEquals(List.of(4), parts.next().toList());
                    assertFalse(parts.hasNext());
                }
            }
        }
    }

    @Test
    void aFailedSplitPredicateRetainsTheCandidateAndEarlierElements() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> input = Stream.of(List.of(1, 2, 3, 4).iterator());
        try (Stream<Stream<Integer>> split = input.splitAt(n -> {
            if (calls.incrementAndGet() == 3) {
                throw failure;
            }
            return n == 3;
        })) {
            final var parts = split.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, parts::next));
            assertEquals(List.of(1, 2), parts.next().toList());
            assertEquals(List.of(3, 4), parts.next().toList());
            assertEquals(4, calls.get());
        }
    }

    @Test
    void aFailedOuterTailSkipRetainsTheBoundaryForRetry() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final Stream<Integer> input = Stream.of(failingRead(1, failure));
        try (Stream<Stream<Integer>> split = input.splitAt(n -> true)) {
            final var parts = split.iteratorEx();
            assertTrue(parts.next().toList().isEmpty());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> parts.advance(1)));
            assertEquals(List.of(1, 2, 3, 4), parts.next().toList());
        }
    }

    @Test
    void anUnclaimedSplitBoundaryIsReleasedOnClose() throws Exception {
        final Object marker = new Object();
        final Stream<Object> input = Stream.of(List.of(marker).iterator());
        final var split = input.splitAt(x -> true);
        final var parts = split.iteratorEx();
        try (split) {
            assertTrue(parts.next().toList().isEmpty());
        }
        for (final Field field : parts.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            final Object value = field.get(parts);
            assertNotSame(marker, value, field::getName);
            if (value instanceof InternalUtil.SplitPrefix<?> state) {
                assertFalse(state.hasBoundary());
                assertNotSame(marker, state.boundary());
            }
        }
        assertFalse(parts.hasNext());
    }

    private static Iterator<Integer> endOnce() {
        return new Iterator<>() {
            private int n;
            private boolean ended;

            @Override
            public boolean hasNext() {
                assertFalse(ended, "source was probed after returning false");
                ended = n == 3;
                return !ended;
            }

            @Override
            public Integer next() {
                if (n == 3) {
                    throw new NoSuchElementException();
                }
                return ++n;
            }
        };
    }

    @Test
    void positionBeyondEndHandsAnEmptyTailTheOriginalCloseHandlers() {
        final AtomicInteger closed = new AtomicInteger();
        final List<Stream<Integer>> parts = Stream.of(endOnce()).onClose(closed::incrementAndGet).splitAt(5).toList();
        assertEquals(List.of(1, 2, 3), parts.get(0).toList());
        assertEquals(0, closed.get());
        assertEquals(List.of(), parts.get(1).toList());
        assertEquals(1, closed.get());
    }

    @Test
    void skippingAPrefixPreservesItsEndSignal() {
        for (final int width : new int[] { 0, 1, 4 }) {
            try (Stream<Stream<Integer>> split = Stream.of(endOnce()).skipLast(width).splitAt(5)) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                parts.advance(1);
                assertEquals(0, parts.next().count());
            }
        }
    }

    @Test
    void outerCountAndAdvanceDoNotReopenAnExhaustedSource() {
        for (int mode = 0; mode < 4; mode++) {
            final Stream<Integer> source = Stream.of(endOnce());
            try (Stream<Stream<Integer>> split = mode < 2 ? source.splitAt(9) : source.splitAt(x -> false)) {
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                assertEquals(3, parts.next().count());

                if ((mode & 1) == 0) {
                    assertEquals(1, parts.count());
                } else {
                    parts.advance(1);
                }
                assertFalse(parts.hasNext());
            }
        }
    }

    @Test
    void drainingBothPartsChecksForAnEndInsideTheAdvance() {
        try (Stream<Stream<Integer>> split = Stream.of(endOnce()).splitAt(1)) {
            split.iteratorEx().advance(2);
        }

        try (Stream<Stream<Integer>> split = Stream.of(endOnce()).splitAt(x -> x == 1)) {
            split.iteratorEx().advance(2);
        }
    }

    @Test
    void countingPartsConsumesTheSourceEvenWhenItsLengthExceedsLongMax() {
        for (final boolean byPosition : new boolean[] { true, false }) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> cycle = Stream.of(List.of(1, 2).iterator())
                    .peek(n -> reads.incrementAndGet())
                    .cycled(Long.MAX_VALUE)
                    .onClose(closes::incrementAndGet);
            assertEquals(2, (byPosition ? cycle.splitAt(1) : cycle.splitAt(n -> n == 2)).count());
            assertEquals(2, reads.get());
            assertEquals(1, closes.get());

            final Stream<Integer> concat = Stream.concat(Stream.repeat(42, Long.MAX_VALUE), Stream.of(7));
            assertEquals(1, (byPosition ? concat.splitAt(1) : concat.splitAt(n -> n == 2)).skip(1).count());
            final Stream<Long> range = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed();
            assertEquals(2, (byPosition ? range.splitAt(1) : range.splitAt(n -> n == 1)).count());
        }
    }

    @Test
    void closingAnOuterCountInterruptsAnElementByElementDrain() {
        for (final boolean byPosition : new boolean[] { true, false }) {
            final AtomicReference<Stream<Stream<Integer>>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final Stream<Integer> input = Stream.of(List.of(1).iterator()).cycled(5000).map(value -> {
                if (reads.incrementAndGet() == 1) {
                    owner.get().close();
                }

                return value;
            });

            final Stream<Stream<Integer>> parts = byPosition ? input.splitAt(1) : input.splitAt(n -> false);
            owner.set(parts);
            parts.count();
            assertTrue(reads.get() <= 1024, "source kept draining after close");
        }
    }

    @Test
    void discardingASplitAfterSkipLastCountsTheSourceWithoutFillingTheTail() throws Exception {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> repeated = Stream.repeat(42, Long.MAX_VALUE);
            final Stream<Integer> source = switch (mode) {
                case 0 -> repeated;
                case 1 -> repeated.cycled(Long.MAX_VALUE);
                default -> repeated.mapLast(x -> {
                    calls.incrementAndGet();
                    return x;
                });
            };
            try (Stream<Stream<Integer>> split = source.skipLast(4).splitAt(1)) {
                final ObjIteratorEx<Stream<Integer>> cursor = split.iteratorEx();
                CompletableFuture.runAsync(() -> cursor.advance(2)).get(10, TimeUnit.SECONDS);
                assertFalse(cursor.hasNext());
                assertEquals(mode == 2 ? 1 : 0, calls.get());
            }
        }
    }

    @Test
    void wrappedCyclesDiscardBothPartsWithoutOverflowOrOneAdvancePerRound() throws Exception {
        for (int mode = 0; mode < 6; mode++) {
            for (final boolean count : new boolean[] { true, false }) {
                final Stream<Integer> cycle = Stream.repeat(42, Long.MAX_VALUE).cycled(Long.MAX_VALUE);
                final AtomicInteger calls = new AtomicInteger();
                final Stream<Integer> source = switch (mode) {
                    case 0 -> cycle.skip(1);
                    case 1 -> cycle.skipRange(3, 7);
                    case 2 -> cycle.appendIfEmpty(5);
                    case 3 -> Stream.defer(() -> cycle);
                    case 4 -> cycle.splitAt(x -> true).skip(1).first().get();
                    default -> cycle.mapFirst(x -> {
                        calls.incrementAndGet();
                        return x + 1;
                    });
                };
                try (Stream<Stream<Integer>> split = source.splitAt(5)) {
                    final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                    if (count) {
                        assertEquals(2, parts.count());
                    } else {
                        CompletableFuture.runAsync(() -> parts.advance(2)).get(10, TimeUnit.SECONDS);
                    }
                    assertFalse(parts.hasNext());
                    assertEquals(mode == 5 ? 1 : 0, calls.get());
                }
            }
        }
    }

    @Test
    void drainingBothPartsPreservesBulkAdvancesAcrossLongMaxBoundaries() {
        for (final boolean byPosition : new boolean[] { true, false }) {
            final AtomicInteger chunks = new AtomicInteger(2);
            final IteratorEx<Integer> source = new IteratorEx<>() {
                @Override
                public boolean hasNext() {
                    return chunks.get() != 0;
                }

                @Override
                public Integer next() {
                    throw new AssertionError("expected bulk traversal");
                }

                @Override
                public void advance(final long n) {
                    assertEquals(Long.MAX_VALUE, n);
                    assertTrue(chunks.decrementAndGet() >= 0);
                }
            };
            try (Stream<Stream<Integer>> split = byPosition ? Stream.of(source).splitAt(1) : Stream.of(source).splitAt(x -> false)) {
                split.iteratorEx().advance(2);
                assertEquals(0, chunks.get());
            }
        }
    }

    @Test
    void firstElementAdaptersReportExhaustionDuringTheInitialBatch() {
        for (final boolean boundary : new boolean[] { false, true }) {
            for (int action = 0; action < 4; action++) {
                final Stream<Integer> source = Stream.of(endOnce());
                final Stream<Integer> input = boundary ? source.splitAt(x -> true).skip(1).first().get() : source.mapFirst(x -> x + 1);
                try (Stream<Stream<Integer>> split = input.splitAt(2_048)) {
                    switch (action) {
                        case 0 -> split.iteratorEx().advance(2);
                        case 1 -> assertEquals(2, split.iteratorEx().count());
                        case 2 -> assertEquals(2, split.count());
                        default -> assertTrue(split.skip(2).toList().isEmpty());
                    }
                }
            }
        }
    }

    @Test
    void primitiveAndLazySourcesReportAnEndInsideTheGap() {
        try (Stream<Stream<Integer>> split = Stream.of(IntIteratorEx.from(endOnce())).splitAt(5)) {
            final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
            parts.advance(1);
            assertEquals(0, parts.next().count());
        }

        try (Stream<Stream<Integer>> split = Stream.of(ObjIteratorEx.defer(() -> IntIteratorEx.from(endOnce()))).splitAt(5)) {
            split.iteratorEx().advance(2);
        }

        final Collection<Integer> collection = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return IntIteratorEx.from(endOnce());
            }

            @Override
            public int size() {
                return 3;
            }
        };
        try (Stream<Stream<Integer>> split = Stream.of(collection).splitAt(5)) {
            split.iteratorEx().advance(2);
        }
    }

    @Test
    void closingDuringAPrefixScanStopsBeforeBuildingAnUnboundedPart() {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicReference<Stream<Stream<Integer>>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final Stream<Integer> source = Stream.of(java.util.stream.IntStream.range(0, 5_000).iterator()).peek(x -> {
                if (reads.incrementAndGet() == 1) {
                    owner.get().close();
                }
            });

            try (Stream<Stream<Integer>> split = mode == 0 ? source.splitAt(5_000) : source.splitAt(x -> false)) {
                owner.set(split);
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                if (mode == 2) {
                    parts.advance(1);
                } else {
                    assertThrows(NoSuchElementException.class, parts::next);
                }
                assertTrue(reads.get() <= 1024, "prefix kept growing after close");
                assertFalse(parts.hasNext());
            }
        }
    }

    @Test
    void advancingSplitPartsChecksForClosureWithinAdaptedSourceWalks() {
        for (int mode = 0; mode < 4; mode++) {
            final AtomicReference<Stream<Stream<Integer>>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final Iterator<Integer> input = java.util.stream.IntStream.range(0, 5_000).peek(x -> {
                if (reads.incrementAndGet() == 1) {
                    owner.get().close();
                }
            }).iterator();
            final Stream<Integer> source = switch (mode) {
                case 0 -> Stream.of(input);
                case 1 -> Stream.of(ObjIteratorEx.defer(() -> input));
                case 2 -> Stream.defer(() -> Stream.of(input));
                default -> Stream.of(new AbstractCollection<Integer>() {
                    @Override
                    public Iterator<Integer> iterator() {
                        return input;
                    }

                    @Override
                    public int size() {
                        return 5_000;
                    }
                });
            };

            try (Stream<Stream<Integer>> split = source.splitAt(5_000)) {
                owner.set(split);
                final ObjIteratorEx<Stream<Integer>> parts = split.iteratorEx();
                parts.advance(1);
                assertTrue(reads.get() <= 1024, "source kept advancing after close in mode " + mode);
                assertFalse(parts.hasNext());
            }
        }
    }

    @Test
    void adaptedSplitDrainsNoticeClosureBetweenBatches() {
        for (final String adapter : List.of("limit", "skip", "limit+skip", "filter", "takeWhile", "dropWhile", "skipRange", "mapFirst", "tail", "fallback",
                "step", "boxed", "boxedLimit", "boxedSkip", "mapLast", "cycle", "cycleLimit", "cycleStep", "cycleLongStep", "filteredTail", "skippedTail")) {
            for (int action = 0; action < 4; action++) {
                final AtomicReference<Stream<Stream<Integer>>> owner = new AtomicReference<>();
                final AtomicInteger reads = new AtomicInteger();
                final Stream<Integer> input = Stream.of(java.util.stream.IntStream.range(0, 5_000).peek(x -> {
                    if (reads.incrementAndGet() == 4) {
                        owner.get().close();
                    }
                }).iterator());
                final Stream<Integer> source = switch (adapter) {
                    case "limit" -> input.limit(5_000);
                    case "skip" -> input.skip(1);
                    case "limit+skip" -> input.limit(5_000).skip(1);
                    case "filter" -> input.filter(x -> true);
                    case "takeWhile" -> input.takeWhile(x -> true);
                    case "dropWhile" -> input.dropWhile(x -> false);
                    case "skipRange" -> input.skipRange(11, 14);
                    case "mapFirst" -> input.mapFirst(x -> x + 1);
                    case "tail" -> input.splitAt(x -> true).skip(1).first().get();
                    case "fallback" -> input.appendIfEmpty(42);
                    case "step" -> input.step(2);
                    case "boxed" -> input.mapToInt(x -> x).boxed();
                    case "boxedLimit" -> input.mapToInt(x -> x).limit(5_000).boxed();
                    case "boxedSkip" -> input.mapToInt(x -> x).skip(1).boxed();
                    case "mapLast" -> input.mapLast(x -> x + 1);
                    case "cycle" -> input.cycled(2);
                    case "cycleLimit" -> input.skip(1).cycled(2).limit(5_000);
                    case "cycleStep" -> input.cycled(3).step(2);
                    case "cycleLongStep" -> input.cycled(2).step(1_000_000);
                    case "filteredTail" -> input.filter(x -> true).takeLast(100);
                    case "skippedTail" -> input.skip(10_000).skipLast(1);
                    default -> throw new AssertionError(adapter);
                };

                try (Stream<Stream<Integer>> split = source.splitAt(5_000)) {
                    owner.set(split);
                    if (action < 2) {
                        split.iteratorEx().advance(action + 1);
                    } else if (action == 2) {
                        split.iteratorEx().count();
                    } else {
                        split.count();
                    }
                    // A batch covers 1024 outputs. Stepping and skipping can read more raw inputs.
                    assertTrue(reads.get() >= 4 && reads.get() <= 2048, adapter + " kept reading after close in action " + action + ", reads = " + reads);
                }
            }
        }
    }

    @Test
    void countingPartsRespectsABoxedIteratorWithACustomCountAndAnOrdinaryAdvance() {
        for (final boolean manual : new boolean[] { false, true }) {
            final AtomicInteger counts = new AtomicInteger();
            final IntIteratorEx input = new IntIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public int nextInt() {
                    throw new AssertionError("custom count was bypassed");
                }

                @Override
                public long count() {
                    counts.incrementAndGet();
                    return 1;
                }
            };
            try (Stream<Stream<Integer>> split = Stream.of(input).splitAt(1)) {
                assertEquals(2, manual ? split.iteratorEx().count() : split.count());
            }
            assertEquals(1, counts.get());
        }
    }

    @Test
    void theTailReleasesItsBoundaryAndPreservesItOnAFailedBulkCount() throws Exception {
        final Object boundary = new Object();
        final ObjIteratorEx<Object> source = new ObjIteratorEx<>() {
            private boolean first = true;

            @Override
            public boolean hasNext() {
                return first;
            }

            @Override
            public Object next() {
                first = false;
                return boundary;
            }

            @Override
            public long count() {
                throw new IllegalStateException();
            }
        };

        final List<Stream<Object>> parts = Stream.of(source).splitAt(x -> true).toList();
        assertEquals(0, parts.get(0).count());
        try (Stream<Object> second = parts.get(1)) {
            final ObjIteratorEx<Object> tail = second.iteratorEx();
            assertThrows(IllegalStateException.class, tail::count);
            assertSame(boundary, tail.next());
            assertFalse(tail.hasNext());
            for (final Field field : tail.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                assertNotSame(boundary, field.get(tail), field::getName);
            }
        }
    }
}
