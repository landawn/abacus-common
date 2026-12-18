package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PrimitiveStepTraversalTest {
    private static final long MAX = Long.MAX_VALUE;

    private static IteratorEx<?> cursorOf(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
        return switch (stream) {
            case ByteStream s -> s.iteratorEx();
            case CharStream s -> s.iteratorEx();
            case ShortStream s -> s.iteratorEx();
            case IntStream s -> s.iteratorEx();
            case LongStream s -> s.iteratorEx();
            case FloatStream s -> s.iteratorEx();
            case DoubleStream s -> s.iteratorEx();
            default -> throw new AssertionError(stream.getClass());
        };
    }

    @Test
    void everyPrimitiveFamilyCanSeekThroughARepeat() {
        final List<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> streams = List.of(ByteStream.repeat((byte) 7, MAX).step(3), CharStream.repeat('x', MAX).step(3),
                ShortStream.repeat((short) 7, MAX).step(3), IntStream.repeat(7, MAX).step(3), LongStream.repeat(7, MAX).step(3),
                FloatStream.repeat(7, MAX).step(3), DoubleStream.repeat(7, MAX).step(3));

        for (final var stream : streams) {
            try (stream) {
                final IteratorEx<?> cursor = cursorOf(stream);
                final long total = MAX / 3 + 1;
                assertEquals(total, ObjIteratorEx.wrappedSize(cursor));
                cursor.advance(total - 2);
                assertTrue(cursor.hasNext());
                assertEquals(2, ObjIteratorEx.wrappedSize(cursor));
                cursor.next();
                assertEquals(1, cursor.count());
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void aPartialFirstPeriodKeepsItsExactLengthAcrossLongStrides() {
        for (final boolean position : List.of(false, true)) {
            final List<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> inputs = List.of(ByteStream.repeat((byte) 2, MAX), CharStream.repeat('a', MAX),
                    ShortStream.repeat((short) -5, MAX), IntStream.repeat(7, MAX), LongStream.repeat(9, MAX), FloatStream.repeat(1.25f, MAX),
                    DoubleStream.repeat(-0d, MAX));
            for (final var input : inputs) {
                try (var cycle = input.cycled(3)) {
                    final IteratorEx<?> source = cursorOf(cycle);
                    final Object first = source.next();
                    final BigInteger remaining = BigInteger.valueOf(MAX).multiply(BigInteger.valueOf(3)).subtract(BigInteger.ONE);
                    assertEquals(remaining, StreamBase.primitiveWideCount(source));
                    if (position) {
                        // Open the replay before moving by more than a signed long in one advance.
                        source.advance(2_048);
                        final IteratorEx<?> selected = cursorOf(cycle.step(MAX));
                        selected.advance(2);
                        assertEquals(remaining.subtract(BigInteger.valueOf(MAX)).subtract(BigInteger.valueOf(2_049)), StreamBase.primitiveWideCount(source));
                        assertEquals(first, selected.next());
                        assertFalse(selected.hasNext());
                    } else {
                        assertEquals(3, cycle.step(MAX).count());
                    }
                    assertFalse(source.hasNext());
                }
            }
        }
    }

    private static List<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> tenElementsPerFamily() {
        return List.of(ByteStream.range((byte) 0, (byte) 10), CharStream.range('a', 'k'), ShortStream.range((short) 0, (short) 10), IntStream.range(0, 10),
                LongStream.range(0, 10), FloatStream.repeat(9, 10), DoubleStream.repeat(9, 10));
    }

    @Test
    void countingPastTheLastSelectedValueConsumesTheFinalGapInEveryPrimitiveFamily() {
        for (final int limit : new int[] { 5, 6 }) {
            for (final boolean terminal : List.of(false, true)) {
                for (final var source : tenElementsPerFamily()) {
                    final IteratorEx<?> raw = cursorOf(source);
                    try (var selected = source.step(2).limit(limit)) {
                        assertEquals(5, terminal ? selected.count() : cursorOf(selected).count());
                        // The fifth result is at index 8. Only a probe for a sixth needs to visit index 9.
                        assertEquals(limit == 5 ? 1 : 0, raw.count());
                    }
                }
            }
        }
    }

    @Test
    void countingBeyondBothRoundsUsesOnlyTheRemainderOfTheFirstSource() {
        for (final var source : tenElementsPerFamily()) {
            final IteratorEx<?> raw = cursorOf(source);
            try (var selected = source.step(2).cycled(2).limit(11)) {
                raw.advance(2); // Both rounds now have four values, even though the limit was set before the advance.
                final IteratorEx<?> cursor = cursorOf(selected);
                assertEquals(8, cursor.count());
                assertFalse(cursor.hasNext());
                assertFalse(raw.hasNext());
            }
        }
    }

    @Test
    void countingASteppedCycleConsumesTheTrailingGapUnlessItsOwnLimitCameFirst() {
        for (final int limit : new int[] { 0, 5, 6 }) {
            for (final int prefix : new int[] { 0, 2, 5 }) {
                final LongStream source = LongStream.range(0, 10);
                final LongIteratorEx raw = source.iteratorEx();
                final LongStream stepped = source.step(2);
                final LongStream period = limit == 0 ? stepped : stepped.limit(limit);

                try (LongStream cycle = period.cycled(2)) {
                    final LongIteratorEx cursor = cycle.iteratorEx();
                    cursor.advance(prefix);
                    assertEquals(10 - prefix, cursor.count());
                    if (limit == 5) {
                        assertEquals(9, raw.nextLong());
                    } else {
                        assertFalse(raw.hasNext());
                    }
                }
            }
        }
    }

    @Test
    void aSteppedFirstPeriodPreservesRawAliasesEvenWhenTheLimitHidesTheirReads() {
        final long length = 1L << 28;
        for (final boolean infinite : new boolean[] { false, true }) {
            final LongStream source = LongStream.range(0, 2 * length + 10);
            final LongIteratorEx raw = source.iteratorEx();
            final LongStream period = source.step(2).limit(length);

            try (LongStream cycle = infinite ? period.cycled() : period.cycled(2)) {
                final LongIteratorEx cursor = cycle.iteratorEx();
                cursor.advance(2048);
                assertTrue(cursor.supportsFailureAtomicAdvance());
                assertEquals(4095, raw.nextLong());

                // The period's size did not change, but its next value is no longer 4096.
                assertEquals(4097, cursor.nextLong());
                assertTrue(cursor.hasNext());
                assertTrue(cursor.hasNext());
                assertEquals(4099, raw.nextLong());
                assertEquals(4100, cursor.nextLong());

                cursor.advance(length - 2050);
                assertEquals(2 * length + 1, raw.nextLong(), "an exact prefix must leave the following gap unpaid");
                assertEquals(0, cursor.nextLong());
                cursor.advance(2047);
                assertEquals(4097, cursor.nextLong());
                assertEquals(4100, cursor.nextLong());
                assertEquals(4102, cursor.nextLong());
            }
        }
    }

    @Test
    void aFullWidthSteppedCyclePaysTheLastGapOnlyWhenProbingBeyondThePeriod() {
        for (final boolean probe : new boolean[] { false, true }) {
            final LongStream raw = LongStream.rangeClosed(Long.MIN_VALUE, MAX);
            final LongIteratorEx alias = raw.iteratorEx();

            try (LongStream cycle = raw.step(2).cycled(3)) {
                final LongIteratorEx cursor = cycle.iteratorEx();
                assertTrue(cursor.supportsFailureAtomicAdvance());
                cursor.advance(MAX);
                assertEquals(MAX - 1, cursor.nextLong());
                if (probe) {
                    assertTrue(cursor.hasNext());
                    assertFalse(alias.hasNext());
                } else {
                    assertEquals(MAX, alias.nextLong());
                }
                assertEquals(Long.MIN_VALUE, cursor.nextLong());
                assertEquals(Long.MIN_VALUE + 2, cursor.nextLong());
            }
        }

        try (LongStream cycle = LongStream.rangeClosed(Long.MIN_VALUE, MAX).rotated(7).step(2).cycled()) {
            final LongIteratorEx cursor = cycle.iteratorEx();
            cursor.advance(2048);
            assertTrue(cursor.supportsFailureAtomicAdvance());
            cursor.advance(MAX - 2048);
            for (final long value : new long[] { MAX - 8, MAX - 6, MAX - 4, MAX - 2, MAX, Long.MIN_VALUE + 1 }) {
                assertEquals(value, cursor.nextLong());
            }
        }
    }

    @Test
    void lazyBoundedAndWidenedPeriodsOpenOnceWithoutBufferingTheirSelections() {
        final AtomicInteger opens = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final int length = 1 << 27;
        final LongStream period = LongStream.defer(() -> {
            opens.incrementAndGet();
            return IntStream.range(0, 2 * length).asLongStream().onClose(closes::incrementAndGet);
        }).limit(2 * length - 2).step(2);

        try (LongStream cycle = period.cycled(3)) {
            final LongIteratorEx cursor = cycle.iteratorEx();
            assertEquals(-1, cursor.remainingForCount());
            assertEquals(0, opens.get());
            cursor.advance(2048);
            assertTrue(cursor.supportsFailureAtomicAdvance());
            cursor.advance(length - 2050);
            assertEquals(2 * length - 4, cursor.nextLong());
            assertEquals(0, cursor.nextLong());
            assertEquals(2, cursor.nextLong());
            assertEquals(1, opens.get());
        }
        assertEquals(1, closes.get());

        for (final boolean infinite : new boolean[] { false, true }) {
            final LongStream skipped = LongStream.defer(() -> LongStream.range(0, 2 * length)).step(2).skip(1);
            try (LongStream cycle = infinite ? skipped.cycled() : skipped.cycled(2)) {
                final LongIteratorEx cursor = cycle.iteratorEx();
                cursor.advance(2048);
                assertTrue(cursor.supportsFailureAtomicAdvance());
                cursor.advance(length - 2050);
                assertEquals(2 * length - 2, cursor.nextLong());
                assertEquals(2, cursor.nextLong());
            }
        }

        final AtomicInteger checks = new AtomicInteger();
        try (ShortStream cycle = ShortStream.repeat((short) 9, MAX).skip(1).ifEmpty(checks::incrementAndGet).limit(MAX - 2).cycled()) {
            final ShortIteratorEx cursor = cycle.iteratorEx();
            cursor.advance(2048);
            assertTrue(cursor.supportsFailureAtomicAdvance());
            cursor.advance(MAX);
            assertEquals(9, cursor.nextShort());
        }
        assertEquals(0, checks.get());

        final AtomicInteger visits = new AtomicInteger();
        assertEquals(List.of(4096L, 4098L, 4100L),
                LongStream.range(0, MAX).onEach(v -> visits.incrementAndGet()).step(2).cycled(2).skip(2048).limit(3).toList());
        assertEquals(4101, visits.get());

        // Beyond 2^53 an exact integral stride need not have a constant double representation.
        final long first = 1L << 54;
        assertEquals((double) (first + 4102), LongStream.range(first, first + length).asDoubleStream().step(2).cycled(2).skip(2051).first().get());
    }

    @Test
    void aFailedCountLeavesFreshOrderedSelectionsAtTheFirstPosition() throws Exception {
        CompletableFuture.runAsync(() -> {
            final long min = Long.MIN_VALUE;

            for (final LongStream selected : List.of(LongStream.rangeClosed(min, MAX).rotated(3).step(2),
                    LongStream.rangeClosed(min, MAX).rotated(3).cycled(2).step(2), LongStream.rangeClosed(min, MAX).rotated(3).cycled(2).step(2).step(2),
                    LongStream.defer(() -> LongStream.rangeClosed(min, MAX).rotated(3)).step(2).cycled(2).step(2),
                    LongStream.defer(() -> LongStream.rangeClosed(min, MAX).rotated(3)).limit(MAX).cycled(3).step(2))) {
                try (selected) {
                    final LongIteratorEx input = selected.iteratorEx();
                    assertThrows(ArithmeticException.class, input::count);
                    assertEquals(MAX - 2, input.nextLong());
                }
            }
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void lazyOrderedPeriodsOpenOnlyOnDemandAndAvoidAReplayBuffer() throws Exception {
        CompletableFuture.runAsync(() -> {
            final long size = 1L << 33;
            final AtomicInteger opens = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Supplier<LongStream> period = () -> {
                opens.incrementAndGet();
                return LongStream.range(0, size).rotated(5).onClose(closes::incrementAndGet);
            };

            assertEquals(0, LongStream.defer(period).cycled(2).limit(0).count());
            assertEquals(0, LongStream.defer(period).limit(0).cycled(2).count());
            assertEquals(0, opens.get());

            for (final LongStream stream : List.of(LongStream.defer(period), LongStream.empty().appendIfEmpty(period))) {
                final int before = opens.get();
                try (LongStream cycle = stream.cycled(2)) {
                    final LongIteratorEx input = cycle.iteratorEx();
                    assertTrue(input.coversPrefixForCount(0));
                    assertEquals(-1, input.remainingForCount());
                    assertEquals(before, opens.get());
                    assertTrue(input.coversPrefixForCount(size + 1));
                    assertEquals(before + 1, opens.get());
                    assertThrows(IllegalStateException.class, input::toArray);
                    assertEquals(size - 5, input.nextLong());
                    assertEquals(2 * size - 1, input.count());
                    assertFalse(input.hasNext());
                }
                assertEquals(before + 1, closes.get());
            }
            assertEquals(2 * size, LongStream.defer(period).cycled(2).count());
            assertEquals(size, LongStream.defer(period).step(2).cycled(2).count());
            try (DoubleStream widened = LongStream.defer(period).asDoubleStream().cycled(2)) {
                assertEquals(2 * size, widened.iteratorEx().count());
            }
            assertEquals(5, opens.get());
            assertEquals(5, closes.get());
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void aBoundedCountLeavesTheGapAfterItsLastSelectionUntouched() {
        for (final boolean manual : new boolean[] { false, true }) {
            for (int limit = 1; limit <= 3; limit++) {
                final IntStream range = IntStream.range(0, 11);
                final IntIteratorEx alias = range.iteratorEx();

                try (IntStream result = range.step(3).step(2).limit(limit)) {
                    assertEquals(Math.min(limit, 2), manual ? result.iteratorEx().count() : result.count());

                    if (limit == 3) {
                        assertFalse(alias.hasNext(), "the final unsuccessful probe must consume the partial gap");
                    } else {
                        assertEquals((limit - 1) * 6 + 1, alias.nextInt());
                    }
                }
            }
        }

        final AtomicInteger reads = new AtomicInteger();
        assertEquals(3, IntStream.generate(reads::incrementAndGet).step(5).skip(200).limit(3).count());
        assertEquals(1_011, reads.get());
    }

    @Test
    void failedAtomicSeekRestoresTheUnpaidGapAndKeepsAliasesInSync() {
        final IllegalStateException failure = new IllegalStateException("seek");
        final AtomicReference<IntIteratorEx> result = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final IntIteratorEx input = new IntIteratorEx() {
            private int position;
            private boolean fail = true;

            @Override
            public boolean hasNext() {
                return position < 8_192;
            }

            @Override
            public int nextInt() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                reads.incrementAndGet();
                return position++;
            }

            @Override
            long remainingForCount() {
                return 8_192 - position;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (fail) {
                    fail = false;
                    assertThrows(IllegalStateException.class, result.get()::count);
                    throw failure;
                }
                position += (int) Math.min(n, remainingForCount());
            }
        };

        try (IntStream values = IntStream.of(input).step(3)) {
            final IntIteratorEx cursor = values.iteratorEx();
            result.set(cursor);
            assertEquals(0, cursor.nextInt());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> cursor.advance(2_000)));
            cursor.advance(2_000);
            assertEquals(6_001, input.nextInt());
            assertEquals(6_004, cursor.nextInt());
            assertEquals(3, reads.get());
        }
    }

    @Test
    void strideAndOffsetReduceTheExactCountBeforeCheckingForOverflow() throws Exception {
        CompletableFuture.runAsync(() -> {
            try (LongStream selected = LongStream.rangeClosed(Long.MIN_VALUE, MAX).step(2)) {
                final LongIteratorEx cursor = selected.iteratorEx();
                assertEquals(MAX, cursor.remainingForCount());
                assertThrows(ArithmeticException.class, cursor::count);
                assertEquals(Long.MIN_VALUE, cursor.nextLong(), "overflow must not consume the first selection");
                assertEquals(MAX, cursor.count());
                assertFalse(cursor.hasNext());
            }

            assertEquals(MAX, LongStream.rangeClosed(Long.MIN_VALUE, MAX).step(2).skip(1).count());
            assertEquals(MAX, LongStream.rangeClosed(Long.MIN_VALUE, MAX).step(2).limit(MAX).count());
            assertEquals(6_148_914_691_236_517_206L, LongStream.rangeClosed(Long.MIN_VALUE, MAX).step(3).count());
            assertEquals(Long.divideUnsigned(-1, 6) + 1, LongStream.rangeClosed(Long.MIN_VALUE, MAX).step(2).step(3).count());
            assertEquals(MAX - 1, IntStream.repeat(7, MAX).cycled(MAX).step(MAX).boxed().skipLast(1).count());
            assertEquals(2, IntStream.repeat(7, MAX).cycled(MAX).step(2).asDoubleStream().boxed().splitAt(3).count());
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void evenAnInfiniteCycleCanSeekPastLongMaxInputValues() throws Exception {
        CompletableFuture.runAsync(() -> {
            // MAX squared and cubed leave offsets 4 and 3 in this five-element period.
            final byte[] bytes = { 2, 3, 4, 5, 6 };
            final char[] chars = { 2, 3, 4, 5, 6 };
            final short[] shorts = { 2, 3, 4, 5, 6 };
            final int[] ints = { 2, 3, 4, 5, 6 };
            final long[] longs = { 2, 3, 4, 5, 6 };
            final float[] floats = { 2, 3, 4, 5, 6 };
            final double[] doubles = { 2, 3, 4, 5, 6 };

            for (final boolean array : new boolean[] { false, true }) {
                assertEquals(6, (array ? ByteStream.of(bytes) : ByteStream.of(ByteIteratorEx.of(bytes))).cycled().step(MAX).skip(MAX).first().get());
                assertEquals((char) 6, (array ? CharStream.of(chars) : CharStream.of(CharIteratorEx.of(chars))).cycled().step(MAX).skip(MAX).first().get());
                assertEquals(6, (array ? ShortStream.of(shorts) : ShortStream.of(ShortIteratorEx.of(shorts))).cycled().step(MAX).skip(MAX).first().get());
                assertEquals(6, (array ? IntStream.of(ints) : IntStream.of(IntIteratorEx.of(ints))).cycled().step(MAX).skip(MAX).first().get());
                assertEquals(6, (array ? LongStream.of(longs) : LongStream.of(LongIteratorEx.of(longs))).cycled().step(MAX).skip(MAX).first().get());
                assertEquals(6f, (array ? FloatStream.of(floats) : FloatStream.of(FloatIteratorEx.of(floats))).cycled().step(MAX).skip(MAX).first().get());
                assertEquals(6d, (array ? DoubleStream.of(doubles) : DoubleStream.of(DoubleIteratorEx.of(doubles))).cycled().step(MAX).skip(MAX).first().get());
            }

            assertEquals(5, IntStream.range(2, 7).cycled().step(MAX).step(MAX).skip(MAX).first().get());
            assertEquals(MAX, IntStream.of(2, 3, 4).cycled().step(MAX).limit(MAX).count());
            assertEquals(Long.MIN_VALUE + 1, LongStream.rangeClosed(Long.MIN_VALUE, MAX).cycled().step(MAX).skip(MAX).first().get());
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void theFirstInfiniteSeekCanExceedLongMaxBeforeTheCacheExists() throws Exception {
        CompletableFuture.runAsync(() -> {
            final long min = Long.MIN_VALUE;
            try (LongStream stream = LongStream.rangeClosed(min, MAX).cycled()) {
                final LongIteratorEx cursor = stream.iteratorEx();
                assertTrue(cursor.supportsFailureAtomicAdvance());
                assertEquals(StreamBase.UNBOUNDED_SIZE, cursor.remainingForCount());
                ((StreamBase.UnboundedCycle) cursor).advanceWide(BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(7)));
                assertEquals(min + 7, cursor.nextLong());
            }

            final LongStream cycled = LongStream.rangeClosed(min, MAX).cycled();
            final LongIteratorEx alias = cycled.iteratorEx();
            assertEquals(MAX, cycled.step(2).limit(MAX).count());
            assertEquals(MAX - 2, alias.nextLong(), "a bounded count must not pay the final gap");
            assertEquals(72, LongStream.rangeClosed(min, MAX).cycled().step(2).skip(MAX).limit(72).count());
            assertEquals(List.of(MAX - 1, min, min + 2, min + 4), LongStream.rangeClosed(min, MAX).cycled().step(2).skip(MAX).limit(4).toList());
            assertEquals(List.of(MAX - 4, MAX - 2, MAX, min + 1), LongStream.rangeClosed(min, MAX).rotated(3).cycled().step(2).skip(MAX).limit(4).toList());
            assertEquals(List.of(-21L, 0L, 21L), LongStream.rangeClosed(min, MAX).cycled().step(3).step(7).skip(MAX).limit(3).toList());
            assertEquals(MAX, LongStream.rangeClosed(min, MAX).reversed().cycled().step(2).limit(MAX).count());
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void everyPrimitiveCycleCanSeekAcrossACompactRepetitionWithSmallStrides() {
        assertEquals(42, ByteStream.repeat((byte) 42, MAX).cycled().step(2).skip(MAX).first().get());
        assertEquals('a', CharStream.repeat('a', MAX).cycled().step(2).skip(MAX).first().get());
        assertEquals(7, ShortStream.repeat((short) 7, MAX).cycled().step(2).skip(MAX).first().get());
        assertEquals(9, IntStream.repeat(9, MAX).cycled().step(2).skip(MAX).first().get());
        assertEquals(12L, LongStream.repeat(12L, MAX).cycled().step(2).skip(MAX).first().get());
        assertEquals(1.25f, FloatStream.repeat(1.25f, MAX).cycled().step(2).skip(MAX).first().get());
        assertEquals(-0.0, DoubleStream.repeat(-0.0, MAX).cycled().step(2).skip(MAX).first().get());
    }

    @Test
    void openingInfiniteOrdersPreservesTheFirstReadAndClosureCallbacks() {
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<LongIteratorEx> holder = new AtomicReference<>();
        final LongStream range = LongStream.rangeClosed(Long.MIN_VALUE, MAX).onClose(() -> {
            closes.incrementAndGet();
            assertThrows(IllegalStateException.class, holder.get()::nextLong);
        });
        try (LongStream target = range.rotated(3).cycled()) {
            final LongIteratorEx cycle = target.iteratorEx();
            holder.set(cycle);
            assertFalse(cycle.supportsFailureAtomicAdvance());
            assertEquals(-1, cycle.remainingForCount());
            assertEquals(0, closes.get());
            assertEquals(MAX - 2, cycle.nextLong());
            assertEquals(1, closes.get());
            assertTrue(cycle.supportsFailureAtomicAdvance());
            assertEquals(StreamBase.UNBOUNDED_SIZE, cycle.remainingForCount());
        }
        assertEquals(1, closes.get());

        final AtomicInteger visits = new AtomicInteger();
        final LongStream mapped = LongStream.rangeClosed(Long.MIN_VALUE, MAX).map(value -> {
            visits.incrementAndGet();
            return value;
        }).onClose(closes::incrementAndGet);
        assertEquals(4, mapped.cycled().step(2).limit(4).count());
        assertEquals(7, visits.get());
        assertEquals(2, closes.get());

        final LongStream unused = LongStream.rangeClosed(Long.MIN_VALUE, MAX).onClose(closes::incrementAndGet);
        final LongIteratorEx cursor = unused.iteratorEx();
        assertEquals(0, unused.cycled().step(2).limit(0).count());
        assertEquals(Long.MIN_VALUE, cursor.nextLong());
        assertEquals(3, closes.get());
    }

    @Test
    @SuppressWarnings("deprecation")
    void closingAnIndependentBoxedViewStopsAFirstPeriodWalk() {
        for (final boolean split : new boolean[] { false, true }) {
            for (int warmup = 0; warmup < 3; warmup++) {
                final AtomicReference<Stream<?>> view = new AtomicReference<>();
                final AtomicInteger reads = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final IntStream period = IntStream.generate(() -> {
                    final int n = reads.incrementAndGet();

                    if (view.get() != null) {
                        view.get().close();
                    }
                    // A split polls after a batch of at most 1,024 selected values.
                    if (n > 2_049) {
                        throw new AssertionError("continued scanning after the independent view was closed");
                    }
                    return n;
                }).onClose(closes::incrementAndGet).cycled(2);

                if (warmup == 1) {
                    period.iteratorEx().nextInt();
                }

                try (IntStream stepped = period.step(2)) {
                    if (warmup == 2) {
                        stepped.iteratorEx().nextInt();
                    }

                    final Stream<Integer> boxed = Stream.of(stepped.iterator());
                    view.set(split ? boxed.splitAt(2) : boxed.skipLast(1));
                    view.get().count();
                    assertTrue(reads.get() > (warmup == 0 ? 0 : 1));
                    assertEquals(0, closes.get(), "the independent view does not own the source");
                }

                assertEquals(1, closes.get());
            }
        }
    }
}
