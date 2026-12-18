package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntSupplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Seq;

@Tag("unit")
@SuppressWarnings("deprecation") // Exercise the public manual traversal contract.
class LimitedIteratorReentryTest {
    private interface Source {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> limit(IntSupplier next, long size);
    }

    private static final Source SEQUENCE = (next, size) -> Seq.of(ObjIterator.generate(next::getAsInt)).limit(size).stream();

    private static final List<Source> SOURCES = List.of(SEQUENCE, (next, size) -> Stream.generate(next::getAsInt).limit(size),
            (next, size) -> ByteStream.generate(() -> (byte) next.getAsInt()).limit(size),
            (next, size) -> CharStream.generate(() -> (char) next.getAsInt()).limit(size),
            (next, size) -> ShortStream.generate(() -> (short) next.getAsInt()).limit(size), (next, size) -> IntStream.generate(next::getAsInt).limit(size),
            (next, size) -> LongStream.generate(next::getAsInt).limit(size), (next, size) -> FloatStream.generate(next::getAsInt).limit(size),
            (next, size) -> DoubleStream.generate(next::getAsInt).limit(size));

    @Test
    void inFlightReadsReserveTheirPositionDuringNextAndCount() {
        for (final Source input : SOURCES) {
            for (final boolean count : List.of(false, true)) {
                final AtomicReference<Iterator<?>> cursor = new AtomicReference<>();
                final AtomicInteger calls = new AtomicInteger();
                try (var stream = input.limit(() -> {
                    calls.incrementAndGet();
                    assertFalse(cursor.get().hasNext());
                    assertThrows(NoSuchElementException.class, cursor.get()::next);
                    return 1;
                }, 1)) {
                    final IteratorEx<?> iterator = (IteratorEx<?>) stream.iterator();
                    cursor.set(iterator);
                    if (count) {
                        assertEquals(1, iterator.count());
                    } else {
                        iterator.next();
                    }
                    assertEquals(1, calls.get());
                    assertFalse(iterator.hasNext());
                }
            }
        }
    }

    @Test
    void failedOuterReadReleasesOnlyItsOwnPosition() {
        final IllegalStateException failure = new IllegalStateException("outer read");
        for (final Source input : SOURCES) {
            final AtomicReference<Iterator<?>> cursor = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            try (var stream = input.limit(() -> {
                if (calls.incrementAndGet() == 1) {
                    cursor.get().next();
                    assertFalse(cursor.get().hasNext());
                    throw failure;
                }
                return calls.get();
            }, 2)) {
                final Iterator<?> iterator = stream.iterator();
                cursor.set(iterator);
                assertSame(failure, assertThrows(IllegalStateException.class, iterator::next));
                assertTrue(iterator.hasNext());
                iterator.next();
                assertFalse(iterator.hasNext());
                assertEquals(3, calls.get());
            }
        }
    }

    @Test
    void aChildCloseHandlerCanConsumeTheLastPositionDuringHasNext() {
        final List<Function<Runnable, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> inputs = List.of(
                close -> Seq.concat(Seq.<Integer, RuntimeException> empty().onClose(close), Seq.of(1, 2)).limit(1).stream(),
                close -> Stream.concat(Stream.<Integer> empty().onClose(close), Stream.of(1, 2)).limit(1),
                close -> IntStream.concat(IntStream.empty().onClose(close), IntStream.of(1, 2)).limit(1));

        for (final var input : inputs) {
            for (final boolean count : List.of(false, true)) {
                final AtomicReference<Iterator<?>> cursor = new AtomicReference<>();
                final AtomicReference<Object> first = new AtomicReference<>();
                try (var stream = input.apply(() -> first.set(cursor.get().next()))) {
                    final IteratorEx<?> iterator = (IteratorEx<?>) stream.iterator();
                    cursor.set(iterator);
                    if (count) {
                        assertEquals(1, iterator.count());
                    } else {
                        assertFalse(iterator.hasNext());
                    }
                    assertEquals(1, first.get());
                    assertThrows(NoSuchElementException.class, iterator::next);
                }
            }
        }
    }

    @Test
    void failureAtomicBulkAdvanceRestoresItsReservationOnFailure() {
        final AtomicReference<ObjIteratorEx<Integer>> cursor = new AtomicReference<>();
        final IllegalStateException failure = new IllegalStateException("seek");
        final ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return 1;
            }

            @Override
            protected boolean canSeekWithoutTraversal() {
                return true;
            }

            @Override
            public void advance(final long n) {
                assertEquals(Long.MAX_VALUE - 1, n);
                assertFalse(cursor.get().hasNext());
                throw failure;
            }
        };

        try (var stream = Stream.of(source).limit(Long.MAX_VALUE)) {
            final ObjIteratorEx<Integer> iterator = stream.iteratorEx();
            cursor.set(iterator);
            assertEquals(1, iterator.next());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> iterator.advance(Long.MAX_VALUE)));
            assertTrue(iterator.hasNext());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> iterator.advanceReportingEnd(Long.MAX_VALUE)));
            assertTrue(iterator.hasNext());
        }
    }

    @Test
    void recursiveReadsDuringSkipCannotConsumeAnotherPrefix() {
        final List<Function<IntSupplier, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> inputs = List.of(
                next -> Seq.of(ObjIterator.generate(next::getAsInt)).skip(1).skip(2).stream(), next -> Stream.generate(next::getAsInt).skip(1).skip(2),
                next -> ByteStream.generate(() -> (byte) next.getAsInt()).skip(1).skip(2),
                next -> CharStream.generate(() -> (char) next.getAsInt()).skip(1).skip(2),
                next -> ShortStream.generate(() -> (short) next.getAsInt()).skip(1).skip(2), next -> IntStream.generate(next::getAsInt).skip(1).skip(2),
                next -> LongStream.generate(next::getAsInt).skip(1).skip(2), next -> FloatStream.generate(next::getAsInt).skip(1).skip(2),
                next -> DoubleStream.generate(next::getAsInt).skip(1).skip(2));

        for (final var input : inputs) {
            final AtomicInteger calls = new AtomicInteger();
            final AtomicReference<Iterator<?>> cursor = new AtomicReference<>();
            final IllegalArgumentException failure = new IllegalArgumentException("second read");
            try (var stream = input.apply(() -> {
                final int call = calls.incrementAndGet();
                if (call == 2 || call == 3) {
                    assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                    assertThrows(IllegalStateException.class, cursor.get()::next);
                    if (call == 2) {
                        throw failure;
                    }
                }
                return call;
            })) {
                final Iterator<?> iterator = stream.iterator();
                cursor.set(iterator);
                assertSame(failure, assertThrows(IllegalArgumentException.class, iterator::hasNext));
                assertTrue(iterator.hasNext());
                iterator.next();
                // Three successful discards, the failed read and the first returned value.
                assertEquals(5, calls.get());
            }
        }
    }

    @Test
    void aSupplierCannotResolveAPendingSkipDuringACapabilityCheck() {
        for (final boolean limited : List.of(false, true)) {
            final AtomicReference<Iterator<?>> cursor = new AtomicReference<>();
            try (var skipped = Stream.<Integer> empty().appendIfEmpty(() -> {
                assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                return Stream.of(1, 2, 3, 4, 5);
            }).skip(1)) {
                cursor.set(skipped.iterator());
                assertEquals(limited ? 4 : 3, limited ? skipped.limit(1025).count() : skipped.skipLast(1).count());
            }

            try (var skipped = IntStream.defer(() -> {
                assertThrows(IllegalStateException.class, cursor.get()::next);
                return IntStream.range(1, 6);
            }).skip(1)) {
                cursor.set(skipped.iterator());
                assertEquals(limited ? 2 : 3, limited ? skipped.limit(3).skip(1).count() : skipped.boxed().skipLast(1).count());
            }
        }
    }

    @Test
    void cycleCountsKeepTheSkipPendingWhileReadingTheSource() {
        for (final Source input : SOURCES) {
            for (final boolean limited : List.of(false, true)) {
                final AtomicReference<IteratorEx<?>> cursor = new AtomicReference<>();
                final AtomicInteger reads = new AtomicInteger();
                try (var skipped = input.limit(() -> {
                    if (reads.incrementAndGet() == 1) {
                        assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                        assertThrows(IllegalStateException.class, cursor.get()::next);
                        assertThrows(IllegalStateException.class, () -> cursor.get().advance(1));
                    }
                    return reads.get();
                }, 3).cycled(2).skip(1)) {
                    cursor.set((IteratorEx<?>) skipped.iterator());
                    assertEquals(limited ? 2 : 5, limited ? skipped.limit(2).count() : skipped.count());
                    assertEquals(3, reads.get());
                }
            }
        }
    }

    @Test
    void aFirstHookCannotReadThroughASkipDelegatedToACount() {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicReference<Iterator<Integer>> cursor = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            try (Stream<Integer> skipped = Stream.of(List.of(1, 2, 3, 4)).onFirst(value -> {
                calls.incrementAndGet();
                assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                assertThrows(IllegalStateException.class, cursor.get()::next);
            }).skip(1)) {
                cursor.set(skipped.iterator());
                switch (mode) {
                    case 0 -> assertEquals(3, skipped.count());
                    case 1 -> assertEquals(2, skipped.skipLast(1).count());
                    default -> assertEquals(1, skipped.takeLast(1).count());
                }
                assertEquals(1, calls.get());
            }
        }
    }

    @Test
    void aTailCountProbeCannotCollectAnUnresolvedFallback() {
        for (final boolean take : List.of(false, true)) {
            final AtomicReference<Iterator<Integer>> cursor = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> input = Stream.<Integer> empty().appendIfEmpty(() -> {
                calls.incrementAndGet();
                assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                assertThrows(IllegalStateException.class, cursor.get()::next);
                return Stream.of(1, 2, 3, 4, 5);
            });

            try (var tail = take ? input.takeLast(2) : input.skipLast(2)) {
                cursor.set(tail.iterator());
                assertEquals(take ? 1 : 3, take ? tail.skipLast(1).count() : tail.limit(1025).count());
                assertEquals(1, calls.get());
            }
        }
    }

    @Test
    void originalIteratorKeepsItsPositionWhenUsedAsAnotherStreamsSource() {
        try (var source = Stream.of(List.of(0, 1, 2, 3, 4).iterator()).skip(1)) {
            final Iterator<Integer> view = source.iterator();
            assertEquals(List.of(2), Stream.of(view).skip(1).limit(1).toList());
            assertEquals(3, view.next());
        }

        try (var source = IntStream.of(IntIteratorEx.of(0, 1, 2)).limit(2)) {
            final var view = source.iterator();
            assertArrayEquals(new int[] { 0 }, IntStream.of(view).limit(1).toArray());
            assertEquals(1, view.nextInt());
            assertFalse(view.hasNext());
        }
    }

    @Test
    void adjacentBoundsAvoidRecursiveTraversalAndKeepSourceClosure() {
        final int depth = 15_000;
        final AtomicInteger closes = new AtomicInteger();
        final List<Integer> values = java.util.stream.IntStream.range(0, depth + 7).boxed().toList();
        Stream<Integer> objects = Stream.of(values.iterator()).onClose(closes::incrementAndGet);
        IntStream ints = IntStream.of(IntIteratorEx.from(values.iterator())).onClose(closes::incrementAndGet);
        Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(values.iterator()).onClose(closes::incrementAndGet);
        for (int i = 0; i < depth; i++) {
            objects = objects.skip(1);
            ints = ints.skip(1);
            seq = seq.skip(1);
        }
        for (int i = 0; i < depth; i++) {
            final int bound = 2 + i % 5;
            objects = objects.limit(bound);
            ints = ints.limit(bound);
            seq = seq.limit(bound);
        }

        assertEquals(0, closes.get());
        assertEquals(List.of(depth, depth + 1), objects.toList());
        assertEquals(2 * depth + 1, ints.sum());
        assertEquals(2, seq.count());
        assertEquals(3, closes.get());
    }

    @Test
    void alternatingBoundsKeepTheirPositionsAndCloseOnce() {
        final int depth = 10_000;
        final AtomicInteger closes = new AtomicInteger();
        final int[] values = java.util.stream.IntStream.range(0, 2 * depth + 7).toArray();
        Stream<Integer> objects = Stream.of(Arrays.stream(values).boxed().iterator()).onClose(closes::incrementAndGet);
        IntStream ints = IntStream.of(IntIteratorEx.of(values)).onClose(closes::incrementAndGet);
        for (int i = 0; i < depth; i++) {
            // Each cap is tighter than the previous one, even after the skip.
            objects = objects.limit(2L * (depth - i) + 2).skip(1);
            ints = ints.skip(1).skip(1).limit(2L * depth + 2).limit(2L * (depth - i) + 2);
        }

        assertEquals(0, closes.get());
        assertEquals(List.of(depth, depth + 1, depth + 2), objects.toList());
        assertArrayEquals(new int[] { 2 * depth, 2 * depth + 1, 2 * depth + 2, 2 * depth + 3 }, ints.toArray());
        assertEquals(2, closes.get());
    }

    @Test
    void alternatingBoundsResumeAfterTheLastSuccessfulSeek() {
        final IllegalStateException failure = new IllegalStateException("second seek");
        final List<Long> seeks = new ArrayList<>();
        final ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
            private int position;

            @Override
            protected boolean canSeekWithoutTraversal() {
                return true;
            }

            @Override
            public void advance(final long n) {
                seeks.add(n);
                if (seeks.size() == 2) {
                    throw failure;
                }
                position += Math.toIntExact(n);
            }

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return position++;
            }
        };

        try (var stream = Stream.of(source).skip(2).limit(8).skip(3).limit(4).skip(1).limit(3)) {
            final var iterator = stream.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertEquals(List.of(6, 7, 8), iterator.toList());
            assertEquals(List.of(2L, 3L, 3L, 1L), seeks);
        }
    }

    @Test
    void alternatingBoundsCheckCloseWithinTheOriginalPrefix() {
        for (final Source input : SOURCES) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicReference<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> pipeline = new AtomicReference<>();
            try (var stream = input.limit(() -> {
                if (reads.incrementAndGet() == 1) {
                    pipeline.get().close();
                }
                return 1;
            }, 4096).skip(1).limit(4095).skip(2048).limit(4095).skip(3).limit(4)) {
                pipeline.set(stream);
                assertFalse(stream.iterator().hasNext());
                // The sequence adapter stops at the next probe. Direct streams discard one value,
                // then reach the first 1,024-element close check inside skip(2048).
                assertEquals(input == SEQUENCE ? 1 : 1025, reads.get());
            }
        }
    }

    @Test
    void alternatingBoundsLeaveASeparatelyWrappedCursorAtTheFirstUnreadValue() {
        try (var upstream = Stream.of(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8).iterator()).limit(8).skip(1)) {
            final Iterator<Integer> shared = upstream.iterator();
            assertEquals(List.of(4, 5), Stream.of(shared).limit(6).skip(1).limit(5).skip(2).limit(2).toList());
            assertEquals(6, shared.next());
            assertEquals(7, shared.next());
            assertFalse(shared.hasNext());
        }
    }
}
