package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.Multiset;

@Tag("unit")
class RepeatedPrimitiveSetTest {
    @Test
    void distinctRepeatsConsumeOneValueBeforeDiscardingTheDuplicateSuffix() {
        checkDistinctRepeat(Byte.MIN_VALUE, n -> ByteStream.repeat(Byte.MIN_VALUE, n));
        checkDistinctRepeat(Character.MAX_VALUE, n -> CharStream.repeat(Character.MAX_VALUE, n));
        checkDistinctRepeat(Short.MIN_VALUE, n -> ShortStream.repeat(Short.MIN_VALUE, n));
        checkDistinctRepeat(Integer.MAX_VALUE, n -> IntStream.repeat(Integer.MAX_VALUE, n));
        checkDistinctRepeat(Long.MIN_VALUE, n -> LongStream.repeat(Long.MIN_VALUE, n));
        checkDistinctRepeat(Float.NaN, n -> FloatStream.repeat(Float.NaN, n));
        checkDistinctRepeat(-0d, n -> DoubleStream.repeat(-0d, n));

        final AtomicInteger visits = new AtomicInteger();
        assertEquals(1, IntStream.repeat(42, 9000).onEach(v -> visits.incrementAndGet()).distinct().count());
        assertEquals(9000, visits.get());
    }

    @SuppressWarnings("deprecation")
    private static <T> void checkDistinctRepeat(final T value, final LongFunction<? extends BaseStream<T, ?, ?, ?, ?, ?, ?, ?>> repeat) {
        final BaseStream<T, ?, ?, ?, ?, ?, ?, ?> source = repeat.apply(Long.MAX_VALUE);
        final Iterator<T> alias = source.iterator();

        try (var distinct = source.distinct()) {
            final Iterator<T> values = distinct.iterator();
            assertEquals(value, values.next());
            assertEquals(Long.MAX_VALUE - 1, ObjIteratorEx.wrappedSize(alias));
            assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> assertFalse(values.hasNext()));
            assertFalse(alias.hasNext());
        }
    }

    @Test
    @Timeout(10)
    void repeatedSourcesProduceOneMutableValueRegardlessOfSize() {
        for (final long n : new long[] { 1, 9, 10, Long.MAX_VALUE }) {
            assertEquals(Set.of(Byte.MIN_VALUE), ByteStream.repeat(Byte.MIN_VALUE, n).toSet());
            assertEquals(Set.of(Character.MAX_VALUE), CharStream.repeat(Character.MAX_VALUE, n).toSet());
            assertEquals(Set.of(Short.MIN_VALUE), ShortStream.repeat(Short.MIN_VALUE, n).toSet());
            assertEquals(Set.of(Integer.MAX_VALUE), IntStream.repeat(Integer.MAX_VALUE, n).toSet());
            assertEquals(Set.of(Long.MIN_VALUE), LongStream.repeat(Long.MIN_VALUE, n).toSet());
            assertEquals(Set.of(1.5f), FloatStream.repeat(1.5f, n).toSet());
            assertEquals(Set.of(-1.5), DoubleStream.repeat(-1.5, n).toSet());
        }

        assertTrue(ByteStream.repeat((byte) 1, 0).toSet().isEmpty());
        assertTrue(CharStream.repeat('a', 0).toSet().isEmpty());
        final Set<Integer> mutable = IntStream.repeat(1, 10).toSet();
        assertTrue(mutable.add(2));
        assertEquals(Set.of(1, 2), mutable);
    }

    @Test
    void reorderedRepeatsKeepTheirLazyFirstValueAndCompactCounts() {
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            checkOrderedRepeat(Byte.MIN_VALUE, n -> ByteStream.repeat(Byte.MIN_VALUE, n).rotated(3));
            checkOrderedRepeat(Character.MAX_VALUE, n -> CharStream.repeat(Character.MAX_VALUE, n).reversed());
            checkOrderedRepeat(Short.MIN_VALUE, n -> ShortStream.repeat(Short.MIN_VALUE, n).rotated(-1));
            checkOrderedRepeat(Integer.MAX_VALUE, n -> IntStream.repeat(Integer.MAX_VALUE, n).reversed());
            checkOrderedRepeat(Long.MIN_VALUE, n -> LongStream.repeat(Long.MIN_VALUE, n).rotated(Integer.MIN_VALUE));
            checkOrderedRepeat(Float.NaN, n -> FloatStream.repeat(Float.NaN, n).reversed());
            checkOrderedRepeat(-0d, n -> DoubleStream.repeat(-0d, n).rotated(Integer.MAX_VALUE));
        });
    }

    private static <T> void checkOrderedRepeat(final T value, final LongFunction<? extends BaseStream<T, ?, ?, ?, ?, ?, ?, ?>> repeat) {
        checkDistinctRepeat(value, repeat);
        checkMultisetOverflow(value, repeat);
        final Set<T> values = repeat.apply(Long.MAX_VALUE).toSet();
        assertEquals(Set.of(value), values);
        assertTrue(values.remove(value));
    }

    @Test
    void aReorderedEmptySourceAndCloseFailureStillReachTheTerminal() {
        final IntStream input = IntStream.repeat(7, 32);
        final IntIteratorEx cursor = input.iteratorEx();
        final IntStream reversed = input.reversed();
        cursor.advance(32);
        assertTrue(reversed.toSet().isEmpty());

        final IllegalStateException failure = new IllegalStateException("detach");
        final AtomicInteger closes = new AtomicInteger();
        final IntStream result = IntStream.repeat(9, 32).onClose(() -> {
            throw failure;
        }).rotated(-3).onClose(closes::incrementAndGet);
        assertSame(failure, assertThrows(IllegalStateException.class, result::toMultiset));
        assertEquals(1, closes.get());

        final LongStream original = LongStream.repeat(2, 25);
        final LongIteratorEx unread = original.iteratorEx();
        final LongStream pending = original.reversed();
        final Multiset<Long> nonempty = new Multiset<>();
        nonempty.add(1L);
        assertThrows(IllegalArgumentException.class, () -> pending.toMultiset(() -> nonempty));
        assertEquals(25, unread.count(), "an invalid destination must be rejected before detaching the source");
    }

    @Test
    void naturalTopKeepsHeapOrderWhenOnlyTheFirstCandidatesCanWin() {
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            final long max = Long.MAX_VALUE;
            final long min = Long.MIN_VALUE;
            assertEquals(List.of(max - 2, max, max - 1), LongStream.rangeClosed(min, max).reversed().top(3).toList());
            assertEquals(List.of(max - 2, max, max - 1), LongStream.rangeClosed(max, min, -1).top(3).toList());
            assertEquals(List.of(max - 2, max - 1, max), LongStream.rangeClosed(max, min, -1).sorted().top(3).toList());
            assertEquals(List.of(max), LongStream.rangeClosed(min, max).rotated(-1).top(1).toList());
            assertEquals(List.of(Integer.MAX_VALUE - 1, Integer.MAX_VALUE),
                    IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).reversed().top(2).toList());
            assertEquals(List.of((short) 7, (short) 7), ShortStream.repeat((short) 7, max).reversed().top(2).toList());
            assertEquals(List.of(Float.NaN, Float.NaN), FloatStream.repeat(Float.NaN, max).rotated(3).top(2).toList());
            assertEquals(List.of(-0d, -0d), DoubleStream.repeat(-0d, max).reversed().top(2).toList());
        });

        final AtomicInteger comparisons = new AtomicInteger();
        assertEquals(List.of(4L, 4L), LongStream.repeat(4, 40).reversed().top(2, (a, b) -> {
            comparisons.incrementAndGet();
            return Long.compare(a, b);
        }).toList());
        assertEquals(39, comparisons.get());
    }

    @Test
    void rotatedRangesRetainTheExactHeapOrderAcrossTheWholeLongDomain() {
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            final long max = Long.MAX_VALUE;
            final long min = Long.MIN_VALUE;
            assertEquals(List.of(max - 2, max - 1, max), LongStream.rangeClosed(min, max).rotated(3).top(3).toList());
            assertEquals(List.of(max - 2, max, max - 1), LongStream.rangeClosed(max, min, -1).rotated(3).top(3).toList());
            assertEquals(List.of(max - 3, max - 1, max - 2, max), LongStream.rangeClosed(min, max).rotated(-5).top(4).toList());

            // With one leading winner the eight-slot queue cycles through ten layouts
            // after its first replacement. 2^64 - 8 replacements end on layout eight.
            assertEquals(List.of(max - 7, max - 4, max - 6, max - 3, max - 2, max, max - 5, max - 1),
                    LongStream.rangeClosed(min, max).rotated(1).top(8).toList());
            assertEquals(List.of(Integer.MAX_VALUE - 2, Integer.MAX_VALUE, Integer.MAX_VALUE - 1),
                    IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).rotated(1).top(3).toList());
            assertEquals(List.of((short) 32765, (short) 32767, (short) 32766),
                    ShortStream.rangeClosed(Short.MIN_VALUE, Short.MAX_VALUE).rotated(1).top(3).toList());
        });
    }

    @Test
    void topMatchesPriorityQueueAfterOmittingPositionsAndRotatingTheSuffix() {
        for (final int n : new int[] { 2, 5, 8, 17, 65 }) {
            for (final int rotation : new int[] { 1, n - 1, n, n + 1, 500, -23 }) {
                for (final boolean descending : new boolean[] { false, true }) {
                    final List<Long> expected = new ArrayList<>();
                    for (long i = 0; i < 4096; i++) {
                        expected.add(descending ? 4095 - i : i);
                    }
                    Collections.rotate(expected, 31);
                    expected.subList(0, 17).clear();
                    Collections.rotate(expected, rotation - 14);

                    final PriorityQueue<Long> winners = new PriorityQueue<>();
                    for (final long value : expected) {
                        if (winners.size() < n) {
                            winners.offer(value);
                        } else if (value > winners.element()) {
                            winners.remove();
                            winners.offer(value);
                        }
                    }

                    final LongStream range = descending ? LongStream.rangeClosed(4095, 0, -1) : LongStream.range(0, 4096);
                    final LongStream first = range.rotated(31);
                    first.iteratorEx().advance(17);
                    final LongStream suffix = first.rotated(rotation - 14);
                    final LongIteratorEx alias = suffix.iteratorEx();
                    assertEquals(new ArrayList<>(winners), suffix.top(n).toList());
                    assertFalse(alias.hasNext(), "a successful selection must exhaust the input");
                }
            }
        }

        final AtomicInteger calls = new AtomicInteger();
        assertEquals(5, LongStream.range(0, 4096).rotated(2).top(5, (a, b) -> {
            calls.incrementAndGet();
            return Long.compare(a, b);
        }).count());
        assertTrue(calls.get() >= 4096 - 5, "a user comparator must still see the full scan");
    }

    @Test
    void closingTopDuringSortLeavesTheFirstSortedPositionUntouched() {
        final AtomicReference<LongStream> result = new AtomicReference<>();
        final LongStream sorted = LongStream.range(32, 0, -1).onClose(() -> result.get().close()).sorted();
        final LongIteratorEx cursor = sorted.iteratorEx();
        try (LongStream top = sorted.top(3)) {
            result.set(top);
            assertFalse(top.iteratorEx().hasNext());
            assertEquals(1, cursor.nextLong());
        }
    }

    @Test
    void theFirstFloatingPointRepresentativeKeepsItsRawBits() {
        for (final float value : new float[] { -0f, Float.intBitsToFloat(0xffc01234) }) {
            final Set<Float> values = FloatStream.repeat(value, 257).toSet();
            assertEquals(1, values.size());
            assertEquals(Float.floatToRawIntBits(value), Float.floatToRawIntBits(values.iterator().next()));
            final Set<Float> ordered = FloatStream.repeat(value, 257).reversed().toSet();
            assertEquals(Float.floatToRawIntBits(value), Float.floatToRawIntBits(ordered.iterator().next()));
            final Multiset<Float> counts = FloatStream.repeat(value, 257).toMultiset();
            assertEquals(257, counts.getCount(value));
            assertEquals(Float.floatToRawIntBits(value), Float.floatToRawIntBits(counts.elementSet().iterator().next()));
        }

        for (final double value : new double[] { -0d, Double.longBitsToDouble(0x7ff8000000004321L) }) {
            final Set<Double> values = DoubleStream.repeat(value, 257).toSet();
            assertEquals(1, values.size());
            assertEquals(Double.doubleToRawLongBits(value), Double.doubleToRawLongBits(values.iterator().next()));
            final Set<Double> ordered = DoubleStream.repeat(value, 257).rotated(3).toSet();
            assertEquals(Double.doubleToRawLongBits(value), Double.doubleToRawLongBits(ordered.iterator().next()));
            final Multiset<Double> counts = DoubleStream.repeat(value, 257).toMultiset();
            assertEquals(257, counts.getCount(value));
            assertEquals(Double.doubleToRawLongBits(value), Double.doubleToRawLongBits(counts.elementSet().iterator().next()));
        }
    }

    @Test
    void theRemainingInputIsConsumedBeforeClosingEvenWhenCleanupFails() {
        final LongStream source = LongStream.repeat(3, 45);
        final LongIteratorEx cursor = source.iteratorEx();
        cursor.advance(21);
        final AtomicInteger closes = new AtomicInteger();
        final IllegalArgumentException failure = new IllegalArgumentException("close");
        final LongStream result = source.onClose(() -> {
            closes.incrementAndGet();
            assertFalse(cursor.hasNext());
            throw failure;
        });
        assertSame(failure, assertThrows(IllegalArgumentException.class, result::toSet));
        result.close();
        assertEquals(1, closes.get());

        final IntStream exhausted = IntStream.repeat(-3, 20);
        final IntIteratorEx alias = exhausted.iteratorEx();
        alias.advance(20);
        assertTrue(exhausted.toSet().isEmpty());
        assertFalse(alias.hasNext());
    }

    @Test
    @Timeout(10)
    void multisetOverflowLeavesTheUnreadSuffixAcrossPrimitiveTypes() {
        checkRepeatedMultiset(Byte.MIN_VALUE, n -> ByteStream.repeat(Byte.MIN_VALUE, n));
        checkRepeatedMultiset(Character.MAX_VALUE, n -> CharStream.repeat(Character.MAX_VALUE, n));
        checkRepeatedMultiset(Short.MIN_VALUE, n -> ShortStream.repeat(Short.MIN_VALUE, n));
        checkRepeatedMultiset(Integer.MAX_VALUE, n -> IntStream.repeat(Integer.MAX_VALUE, n));
        checkRepeatedMultiset(Long.MIN_VALUE, n -> LongStream.repeat(Long.MIN_VALUE, n));
        checkRepeatedMultiset(Float.NaN, n -> FloatStream.repeat(Float.NaN, n));
        checkRepeatedMultiset(-0d, n -> DoubleStream.repeat(-0d, n));
    }

    private static <T> void checkRepeatedMultiset(final T value, final LongFunction<? extends BaseStream<T, ?, ?, ?, ?, ?, ?, ?>> repeat) {
        checkMultisetOverflow(value, repeat);

        final Multiset<T> destination = new Multiset<>();
        assertSame(destination, repeat.apply(12).toMultiset(() -> destination));
        assertEquals(12, destination.getCount(value));

        final BaseStream<T, ?, ?, ?, ?, ?, ?, ?> invalid = repeat.apply(12);
        final Iterator<T> remaining = invalid.iterator();
        assertThrows(IllegalArgumentException.class, () -> invalid.toMultiset(() -> destination));
        assertEquals(12, destination.getCount(value));
        for (int i = 0; i < 12; i++) {
            assertEquals(value, remaining.next());
        }
        assertFalse(remaining.hasNext());
    }

    private static <T> void checkMultisetOverflow(final T value, final LongFunction<? extends BaseStream<T, ?, ?, ?, ?, ?, ?, ?>> repeat) {
        final Multiset<T> full = repeat.apply(Integer.MAX_VALUE).toMultiset();
        assertEquals(1, full.elementSet().size());
        assertEquals(Integer.MAX_VALUE, full.getCount(value));
        final IllegalArgumentException expected = assertThrows(IllegalArgumentException.class, () -> full.add(value));

        final BaseStream<T, ?, ?, ?, ?, ?, ?, ?> source = repeat.apply(Integer.MAX_VALUE + 4L);
        final Iterator<T> alias = source.iterator();
        final IllegalArgumentException actual = assertThrows(IllegalArgumentException.class, source::toMultiset);
        assertEquals(expected.getMessage(), actual.getMessage());
        assertEquals(value, alias.next());
        assertEquals(value, alias.next());
        assertEquals(value, alias.next());
        assertFalse(alias.hasNext());
    }

    @Test
    @Timeout(10)
    void multisetOverflowKeepsPriorityOverCloseFailure() {
        final LongStream source = LongStream.repeat(9, Long.MAX_VALUE);
        final LongIteratorEx alias = source.iteratorEx();
        alias.advance(5);
        final IllegalStateException failure = new IllegalStateException("close");
        final LongStream stream = source.onClose(() -> {
            throw failure;
        });

        final IllegalArgumentException overflow = assertThrows(IllegalArgumentException.class, stream::toMultiset);
        assertEquals(1, overflow.getSuppressed().length);
        assertSame(failure, overflow.getSuppressed()[0]);
        assertEquals(Long.MAX_VALUE - 5 - Integer.MAX_VALUE - 1, alias.count());
    }

    @Test
    void aSuppliedMultisetStillReceivesEachOccurrence() {
        final IntStream source = IntStream.repeat(4, 12);
        final IntIteratorEx alias = source.iteratorEx();
        final IllegalStateException failure = new IllegalStateException("fifth insertion");
        final AtomicInteger lookups = new AtomicInteger();
        final Multiset<Integer> target = new Multiset<>(() -> new HashMap<Integer, Object>() {
            @Override
            public Object get(final Object key) {
                if (lookups.incrementAndGet() == 5) {
                    throw failure;
                }

                return super.get(key);
            }
        });

        assertSame(failure, assertThrows(IllegalStateException.class, () -> source.toMultiset(() -> target)));
        assertEquals(4, target.getCount(4));
        assertEquals(7, alias.count());
    }

    @Test
    void rangesAndUserActionsStillVisitEveryElement() {
        assertEquals(Set.of(1, 2, 3), IntStream.range(1, 4).toSet());
        assertEquals(Set.of(-1L, 0L, 1L), LongStream.range(-1, 2).toSet());

        final AtomicInteger mapped = new AtomicInteger();
        assertEquals(Set.of(5, 6), ShortStream.repeat((short) 5, 12).mapToInt(v -> v + (mapped.getAndIncrement() & 1)).toSet());
        assertEquals(12, mapped.get());

        final AtomicInteger added = new AtomicInteger();
        final Set<Integer> target = new HashSet<>() {
            @Override
            public boolean add(final Integer value) {
                added.incrementAndGet();
                return super.add(value);
            }
        };
        assertSame(target, IntStream.repeat(4, 12).toCollection(() -> target));
        assertEquals(12, added.get());
    }
}
