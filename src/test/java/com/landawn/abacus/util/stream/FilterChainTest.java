package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FilterChainTest {
    private static final List<IntFunction<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> SOURCES = List.of(size -> Stream.of(ObjIteratorEx.of(new Integer[size])),
            size -> ByteStream.of(ByteIteratorEx.of(new byte[size])), size -> CharStream.of(CharIteratorEx.of(new char[size])),
            size -> ShortStream.of(ShortIteratorEx.of(new short[size])), size -> IntStream.of(IntIteratorEx.of(new int[size])),
            size -> LongStream.of(LongIteratorEx.of(new long[size])), size -> FloatStream.of(FloatIteratorEx.of(new float[size])),
            size -> DoubleStream.of(DoubleIteratorEx.of(new double[size])));

    private static BaseStream<?, ?, ?, ?, ?, ?, ?, ?> select(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> input, final boolean take,
            final BooleanSupplier predicate) {
        return switch (input) {
            case Stream<?> s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            case ByteStream s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            case CharStream s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            case ShortStream s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            case IntStream s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            case LongStream s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            case FloatStream s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            case DoubleStream s -> take ? s.takeWhile(v -> predicate.getAsBoolean()) : s.filter(v -> predicate.getAsBoolean());
            default -> throw new AssertionError(input.getClass());
        };
    }

    @Test
    void countingHonorsCloseAfterConsecutiveRejections() {
        for (final var factory : SOURCES) {
            for (final int depth : new int[] { 1, 7 }) {
                var input = factory.apply(3000);
                for (int i = 1; i < depth; i++) {
                    input = select(input, i % 2 == 0, () -> true);
                }

                final AtomicReference<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> pipeline = new AtomicReference<>();
                final AtomicInteger calls = new AtomicInteger();
                try (var output = select(input, false, () -> {
                    final int index = calls.incrementAndGet();
                    if (index == 1025) {
                        pipeline.get().close();
                    }
                    return index == 1024;
                })) {
                    pipeline.set(output);
                    assertEquals(1, output.count());
                    // The match restarted the current filter's run of rejected values.
                    assertEquals(2048, calls.get());
                }
            }
        }
    }

    @Test
    void aBufferedMatchSurvivesCloseButDoesNotDisableTheRejectionLimit() {
        for (final int depth : new int[] { 1, 9 }) {
            final AtomicInteger calls = new AtomicInteger();
            var input = IntStream.of(IntIteratorEx.of(new int[3000]));
            for (int i = 1; i < depth; i++) {
                input = input.filter(v -> true);
            }

            final var output = input.filter(v -> calls.incrementAndGet() == 1);
            final var cursor = output.iteratorEx();
            assertTrue(cursor.hasNext());
            output.close();
            assertEquals(1, cursor.count());
            assertEquals(1025, calls.get());
            assertEquals(0, cursor.count());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void eachPredicateCountsOnlyTheCandidatesItReceives() {
        // The second run crosses both signed and unsigned 16-bit boundaries.
        for (final int rejectedBeforeClose : new int[] { 0, 65_536 }) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicReference<IntStream> pipeline = new AtomicReference<>();
            final var input = IntStream.generate(reads::incrementAndGet).limit(140_000).filter(v -> true).takeWhile(v -> true).filter(v -> v % 2 == 0);
            try (var output = input.takeWhile(v -> true).filter(v -> true).filter(v -> {
                if (v == 2 * (rejectedBeforeClose + 1)) {
                    pipeline.get().close();
                }
                return false;
            }).takeWhile(v -> true)) {
                pipeline.set(output);
                assertEquals(0, output.count());
                assertEquals(2 * (rejectedBeforeClose + 1024), reads.get());
            }
        }
    }

    @Test
    void mixedPredicateChainsStayLazyAndCloseOnce() {
        final int depth = 8192;
        for (final var factory : SOURCES) {
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            BaseStream<?, ?, ?, ?, ?, ?, ?, ?> input = factory.apply(2).onClose(closes::incrementAndGet);
            final BooleanSupplier predicate = () -> calls.incrementAndGet() > 0;
            for (int i = 0; i < depth; i++) {
                input = select(input, i % 2 == 0, predicate);
            }

            assertEquals(0, calls.get());
            assertEquals(2, input.count());
            assertEquals(2 * depth, calls.get());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void failedSelectionConsumesOnlyItsCandidateAndStillStopsAtTheFirstMismatch() {
        final AtomicReference<ObjIteratorEx<Integer>> current = new AtomicReference<>();
        final IllegalArgumentException failure = new IllegalArgumentException("test");
        final var source = Arrays.asList(null, 1, 2, 2, 3, 4, 5, 6).iterator();
        final var input = Stream.of(source).distinct().filter(v -> true).takeWhile(v -> true).filter(v -> true);
        try (var stream = input.filter(v -> true).takeWhile(v -> v == null || v < 5).filter(v -> {
            if (Integer.valueOf(2).equals(v)) {
                assertThrows(IllegalStateException.class, current.get()::hasNext);
                assertThrows(IllegalStateException.class, current.get()::next);
                assertThrows(IllegalStateException.class, current.get()::count);
                throw failure;
            }
            return v == null || v % 2 == 1;
        }).takeWhile(v -> true)) {
            final var cursor = stream.iteratorEx();
            current.set(cursor);
            assertTrue(cursor.hasNext());
            assertNull(cursor.next());
            assertEquals(1, cursor.next());
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
            assertEquals(List.of(3), cursor.toList());
            assertFalse(cursor.hasNext());
            assertThrows(NoSuchElementException.class, cursor::next);
            assertEquals(6, source.next());
        }
    }

    @Test
    void aBorrowedCursorKeepsItsLookaheadWhenMoreFiltersAreAdded() {
        final var source = IntStream.of(IntIteratorEx.of(1, 2, 3, 4, 5, 6)).filter(v -> true).filter(v -> true).filter(v -> true);
        try (var input = source.filter(v -> v > 1).takeWhile(v -> v < 6).filter(v -> v > 0)) {
            final var cursor = input.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(2, IntStream.of(cursor).filter(v -> true).takeWhile(v -> true).filter(v -> true).limit(1).sum());
            assertEquals(3, cursor.nextInt());
            assertEquals(2, cursor.count());
        }
    }
}
