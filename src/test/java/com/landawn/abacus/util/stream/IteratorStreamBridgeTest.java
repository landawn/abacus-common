package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Iterators;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ObjListIterator;

@Tag("unit")
class IteratorStreamBridgeTest {
    private static final long MAX = Long.MAX_VALUE;

    @Test
    void countsSubtractThePrefixBeforeCheckingForOverflow() {
        final List<Supplier<ObjIterator<Integer>>> factories = List.of(() -> Iterators.concat(Iterators.repeat(3, MAX), ObjIterator.just(4)),
                () -> Iterators.repeatElements(List.of(3, 4), MAX / 2 + 1), () -> Iterators.cycle(List.of(3, 4), MAX / 2 + 1),
                () -> Iterators.cycle(new ArrayList<>(List.of(3, 4)), MAX / 2 + 1), () -> Iterators.cycle(() -> List.of(3, 4).iterator(), MAX / 2 + 1));

        for (final Supplier<ObjIterator<Integer>> source : factories) {
            assertThrows(ArithmeticException.class, () -> source.get().stream().count());
            assertEquals(MAX, source.get().stream().skip(1).count());
            assertEquals(1, ObjIterator.of(source.get()).stream().skip(MAX).count());
            assertEquals(MAX - 1, ObjIterator.defer(source).stream().skip(2).count());
            assertEquals(2, Iterators.concat(ObjIterator.just(8), source.get()).stream().skip(MAX).count());
        }
    }

    @Test
    void countsPreserveSharedCursorsAndPartlyConsumedRuns() {
        final ObjIterator<Integer> shared = Iterators.repeat(3, MAX);
        final ObjIterator<Integer> joined = Iterators.concat(shared, ObjIterator.just(7), shared);
        assertEquals(1, joined.stream().skip(MAX).count());
        assertFalse(shared.hasNext());

        final ObjIterator<Integer> runs = Iterators.repeatElements(List.of(3, 4), MAX);
        assertEquals(3, runs.next());
        assertEquals(MAX - 1, runs.stream().skip(MAX).count());
        assertFalse(runs.hasNext());

        final ObjIterator<Integer> cycle = Iterators.cycle(() -> List.of(3, 4).iterator(), MAX);
        assertEquals(3, cycle.next());
        assertEquals(MAX - 1, cycle.stream().skip(MAX).count());
        assertFalse(cycle.hasNext());

        assertEquals(5, Iterators.cycle(List.of(3, 4, 5), MAX).stream().skip(1).takeLast(5).count());
        assertEquals(5, Iterators.repeatElements(List.of(3, 4, 5), MAX).stream().skip(1).takeLast(5).count());
        assertEquals(5, Iterators.concat(Iterators.repeat(3, MAX), Iterators.repeat(4, MAX)).stream().skip(1).takeLast(5).count());

        final AtomicInteger closes = new AtomicInteger();
        assertThrows(ArithmeticException.class, () -> Iterators.cycle(List.of(3, 4, 5), MAX).stream().skip(MAX).onClose(closes::incrementAndGet).count());
        assertEquals(1, closes.get());
    }

    @Test
    void reportingCapsDrainEveryRoundButLimitsLeaveTheTail() {
        final AtomicInteger opened = new AtomicInteger();
        final AbstractCollection<Integer> rounds = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                opened.incrementAndGet();
                return Iterators.repeat(1, MAX);
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertEquals(2, Iterators.cycle(rounds, 4).stream().skip(1).takeLast(2).count());
        assertEquals(4, opened.get());

        final ObjIterator<Integer> iterator = Iterators.cycle(rounds, 4);
        assertEquals(2, iterator.stream().skip(1).limit(2).count());
        assertEquals(5, opened.get());
        assertEquals(1, iterator.next());
        assertEquals(5, opened.get());
    }

    @Test
    void countsFollowDeepDeferredAndAliasedCursorsWithoutReplayingThem() {
        ObjIterator<Integer> deferred = Iterators.repeat(1, MAX);
        ObjIterator<Integer> aliased = Iterators.repeat(1, MAX);
        ObjIterator<Integer> skipped = Iterators.repeat(1, MAX);
        for (int i = 0; i < 16_000; i++) {
            final ObjIterator<Integer> previous = deferred;
            deferred = ObjIterator.defer(() -> previous);
            aliased = Iterators.concat(aliased, aliased);
            if (i < 256) {
                final ObjIterator<Integer> prior = skipped;
                skipped = ObjIterator.defer(() -> prior).skip(1);
            }
        }

        assertEquals(MAX - 1, deferred.stream().skip(1).count());
        assertEquals(MAX - 1, aliased.stream().skip(1).count());
        assertEquals(MAX - 257, skipped.stream().skip(1).count());
    }

    @Test
    void fixedSourcesAdvanceWithTheirOriginalPositions() {
        final ObjListIterator<Integer> list = ObjListIterator.of(3, 5, 7, 11);
        final ObjIteratorEx<Integer> cursor = ObjIteratorEx.of(list);
        assertEquals(4, cursor.remainingForCount());
        assertTrue(cursor.supportsFailureAtomicAdvance());
        assertEquals(2, cursor.stream().skip(1).limit(2).count());
        assertEquals(3, list.nextIndex());
        assertEquals(7, list.previous());

        final ObjIterator<Integer> repeated = Iterators.repeat(17, MAX);
        final ObjIteratorEx<Integer> wrapped = ObjIteratorEx.of(repeated);
        assertEquals(MAX, wrapped.remainingForCount());
        assertTrue(wrapped.supportsFailureAtomicAdvance());
        assertFalse(wrapped.advancesByWalking());
        wrapped.advance(MAX - 2);
        assertEquals(2, repeated.count());
    }

    @Test
    void advancingStreamSeriesHandlesUnsignedRangesAndRetainsTheTail() {
        try (LongStream range = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE)) {
            final LongIteratorEx it = range.iteratorEx();
            assertEquals(MAX, ObjIteratorEx.tryAdvanceSeries(it, MAX));
            assertEquals(-1, it.nextLong());
            assertEquals(7, Iterators.advance(it, 7));
            assertEquals(MAX - 7, ObjIteratorEx.tryAdvanceSeries(it, MAX - 7));
            assertEquals(MAX, it.nextLong());
            assertFalse(it.hasNext());
        }

        try (Stream<Integer> repeats = Stream.repeat(42, 7)) {
            final ObjIteratorEx<Integer> it = repeats.iteratorEx();
            assertEquals(4, it.skip(2).limit(4).count());
            assertEquals(42, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void userCallbacksAndFailedSkipsKeepTheirOriginalOrder() {
        final List<Integer> calls = new ArrayList<>();
        final RuntimeException failure = new IllegalStateException();
        final AtomicInteger closes = new AtomicInteger();
        final ObjIterator<Integer> source = ObjIterator.of(1, 2, 3, 4, 5).map(value -> {
            calls.add(value);
            if (value == 2) {
                throw failure;
            }
            return value;
        });

        try (Stream<Integer> result = source.stream().skip(2).onClose(closes::incrementAndGet)) {
            final ObjIteratorEx<Integer> it = result.iteratorEx();
            assertTrue(calls.isEmpty());
            assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext));
            assertEquals(List.of(1, 2), calls);
            assertEquals(List.of(4, 5), it.toList());
            assertEquals(List.of(1, 2, 3, 4, 5), calls);
        }

        assertEquals(1, closes.get());
    }
}
