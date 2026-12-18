package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.util.N;

@Tag("unit")
class ReorderTraversalTest {
    @Test
    void selectionsOnARotatedRangeRespectTheGapLeftByEarlierReads() {
        final Stream<Integer> ordered = IntStream.rangeClosed(10, 70, 10).boxed().rotated(3);
        // The first value, 50, is gone. The remaining sorted values are 10, 20, 30, 40, 60, 70.
        assertEquals(50, ordered.iteratorEx().next());
        assertEquals(N.percentilesOfSorted(new Integer[] { 10, 20, 30, 40, 60, 70 }), ordered.percentiles().get());

        final Stream<Long> full = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().parallel(2).rotated(2);
        assertEquals(Long.MAX_VALUE - 1, full.iteratorEx().next());
        assertEquals(Long.MAX_VALUE - 2, full.kthLargest(2, Comparator.naturalOrder()).get());

        final Stream<Integer> shifted = IntStream.rangeClosed(10, 70, 10).boxed().rotated(3);
        shifted.iteratorEx().advance(4);
        assertEquals(20, shifted.min(Comparator.naturalOrder()).get());
        assertEquals(Long.MIN_VALUE, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().reversed().last().get());
        assertEquals(Long.MAX_VALUE, LongStream.rangeClosed(Long.MAX_VALUE, Long.MIN_VALUE, -1).boxed().sorted().last().get());
    }

    @Test
    void nestedReordersKeepUnsignedPositionsAndSkippedIntervals() {
        final Stream<Long> rotated = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().rotated(4);
        final ObjIteratorEx<Long> prefix = rotated.iteratorEx();
        final Stream<Long> ordered = rotated.reversed().rotated(2).sorted(Comparator.reverseOrder());

        // The next stage sees only the unread values. The first two are gone
        // from the middle of the sorted range, even though its size exceeds a long.
        assertEquals(Long.MAX_VALUE - 3, prefix.next());
        assertEquals(Long.MAX_VALUE - 2, prefix.next());
        assertEquals(List.of(Long.MAX_VALUE, Long.MAX_VALUE - 1, Long.MAX_VALUE - 4, Long.MAX_VALUE - 5), ordered.limit(4).toList());
        assertFalse(prefix.hasNext());

        assertEquals(Integer.MIN_VALUE + 1,
                IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).boxed().rotated(Integer.MIN_VALUE).rotated(Integer.MAX_VALUE).first().get());
        assertEquals(7, Stream.repeat(7, Long.MAX_VALUE).rotated(3).reversed().sorted().skip(Long.MAX_VALUE - 1).first().get());
    }

    @Test
    void nestedReordersReplayTheSameObjectsAcrossAGap() {
        final long length = (1L << 32) + 17;
        final Stream<Long> rotated = LongStream.range(0, length).boxed().rotated(4);
        rotated.iteratorEx().advance(2);
        try (Stream<Long> cycle = rotated.reversed().rotated(2).cycled(2)) {
            final ObjIteratorEx<Long> cursor = cycle.iteratorEx();
            final Long first = cursor.next();
            final Long second = cursor.next();
            assertEquals(length - 1, first);
            assertEquals(length - 2, second);
            assertEquals(length - 5, cursor.next());
            cursor.advance(length - 5);
            assertSame(first, cursor.next());
            assertSame(second, cursor.next());
            assertEquals(length - 5, cursor.next());
            assertEquals(length - 5, cursor.count());
        }
    }

    @Test
    void anIntermediateReadCannotHideTheComparatorOfARepeatedValue() {
        final Stream<Object> first = Stream.repeat(new Object(), 4).rotated(2);
        final Stream<Object> next = first.reversed();
        first.iteratorEx().next();
        final RuntimeException failure = new IllegalArgumentException("custom comparison");
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> next.sorted((a, b) -> {
            throw failure;
        }).first()));
    }

    @Test
    void directReordersCanSelectPositionsBeyondTheArrayLimit() {
        assertEquals(Long.MAX_VALUE, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().reversed().first().get());
        assertEquals(List.of(Long.MAX_VALUE - 1, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE + 1),
                LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().rotated(2).limit(4).toList());
        assertEquals(0, IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).boxed().rotated(Integer.MIN_VALUE).first().get());
        assertEquals(Long.MIN_VALUE, LongStream.rangeClosed(Long.MAX_VALUE, Long.MIN_VALUE, -1).boxed().parallel(2).sorted().first().get());
        assertEquals(Long.MAX_VALUE, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().reverseSorted().first().get());
        assertEquals(2, LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().reversed().skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).count());
        assertThrows(ArithmeticException.class, () -> LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().rotated(-7).count());
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Long.MAX_VALUE).rotated(1).toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).boxed().reversed().toList());
    }

    @Test
    void repeatedReordersRetainReferencesAndDoNotSkipUserComparisons() {
        final String value = new String("copy");
        assertSame(value, Stream.repeat(value, Long.MAX_VALUE).reversed().first().get());
        assertSame(value, Stream.repeat(value, Long.MAX_VALUE).rotated(Integer.MIN_VALUE).skip(Long.MAX_VALUE - 1).first().get());
        assertSame(value, Stream.repeat(value, Long.MAX_VALUE).sorted().first().get());
        assertSame(value, Stream.repeat(value, Long.MAX_VALUE).reverseSorted().first().get());
        assertNull(Stream.repeat(null, Long.MAX_VALUE).sorted().limit(1).toList().get(0));
        assertThrows(NullPointerException.class, () -> Stream.<String> repeat(null, 2).sorted(Comparator.naturalOrder()).first());

        final RuntimeException failure = new IllegalArgumentException("custom order");
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> Stream.repeat(value, 10).sorted((a, b) -> {
            throw failure;
        }).first()));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void directReorderClaimsOnlyTheUnreadSuffixOnFirstDemand(final boolean reverse) {
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<ObjIteratorEx<Long>> active = new AtomicReference<>();
        final Stream<Long> source = LongStream.rangeClosed(10, 18, 2).boxed().onClose(() -> {
            closes.incrementAndGet();
            assertThrows(IllegalStateException.class, active.get()::hasNext);
            assertThrows(IllegalStateException.class, active.get()::count);
        });
        final ObjIteratorEx<Long> alias = source.iteratorEx();
        try (Stream<Long> result = reverse ? source.reversed() : source.rotated(-1)) {
            final ObjIteratorEx<Long> cursor = result.iteratorEx();
            active.set(cursor);
            cursor.advance(0);
            assertEquals(0, closes.get());
            alias.advance(2);
            assertTrue(cursor.hasNext());
            assertEquals(1, closes.get());
            assertFalse(alias.hasNext());
            assertThrows(ArrayStoreException.class, () -> cursor.toArray(new String[0]));
            assertEquals(reverse ? List.of(18L, 16L, 14L) : List.of(16L, 18L, 14L), cursor.toList());
            assertEquals(0, cursor.count());
            assertThrows(NoSuchElementException.class, cursor::next);
        }
        assertEquals(1, closes.get());
    }

    @Test
    void generatedArraysObserveTheExhaustedReorderAndKeepTheUnusedSuffix() {
        final List<String> events = new ArrayList<>();
        final Stream<Long> ordered = LongStream.range(10, 16).boxed().onClose(() -> events.add("source")).rotated(2).onClose(() -> events.add("output"));
        final ObjIteratorEx<Long> cursor = ordered.iteratorEx();
        assertEquals(14, cursor.next());
        final Long[] target = { 0L, 0L, 0L, 0L, 0L, -1L };
        assertSame(target, ordered.toArray(length -> {
            events.add("generator");
            assertEquals(5, length);
            assertFalse(cursor.hasNext());
            return target;
        }));
        assertEquals(List.of(15L, 10L, 11L, 12L, 13L, -1L), List.of(target));
        assertEquals(List.of("source", "generator", "output"), events);

        final Object marker = new Object();
        final Object[] copies = Stream.repeat(marker, 513).reversed().toArray(n -> new Object[0]);
        assertEquals(513, copies.length);
        for (final Object copy : copies) {
            assertSame(marker, copy);
        }
    }

    @Test
    void generatedReorderFailuresConsumeTheCursorAndKeepCloseFailuresSuppressed() {
        final RuntimeException failure = new IllegalStateException("close");
        final Stream<Long> ordered = LongStream.range(0, 4).boxed().reversed().onClose(() -> {
            throw failure;
        });
        final ObjIteratorEx<Long> cursor = ordered.iteratorEx();
        final ArrayStoreException store = assertThrows(ArrayStoreException.class, () -> ordered.toArray(String[]::new));
        assertFalse(cursor.hasNext());
        assertEquals(List.of(failure), List.of(store.getSuppressed()));

        final AtomicInteger calls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> Stream.repeat(1, Long.MAX_VALUE).rotated(3).toArray(size -> {
            calls.incrementAndGet();
            return new Integer[size];
        }));
        assertEquals(0, calls.get());
    }

    @Test
    void concurrentSortProbesWaitForTheSameInitialization() throws Exception {
        final CountDownLatch closing = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch probing = new CountDownLatch(1);
        final Stream<Integer> source = IntStream.range(0, 8).boxed().onClose(() -> {
            closing.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        });

        try (Stream<Integer> sorted = source.rotated(2).sorted()) {
            final ObjIteratorEx<Integer> it = sorted.iteratorEx();
            final FutureTask<Boolean> first = new FutureTask<>(it::hasNext);
            final FutureTask<Boolean> second = new FutureTask<>(() -> {
                probing.countDown();
                return it.hasNext();
            });
            Thread.ofPlatform().daemon().start(first);
            try {
                assertTrue(closing.await(5, TimeUnit.SECONDS));
                Thread.ofPlatform().daemon().start(second);
                assertTrue(probing.await(5, TimeUnit.SECONDS));
                // Only a probe from the thread running the close callback is recursive.
                assertThrows(TimeoutException.class, () -> second.get(50, TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
            assertTrue(first.get(5, TimeUnit.SECONDS));
            assertTrue(second.get(5, TimeUnit.SECONDS));
            assertEquals(0, it.next());
        }
    }

    @Test
    void directSortKeepsTheDeferredFailureAndRejectsReentry() {
        final AtomicReference<ObjIteratorEx<Long>> active = new AtomicReference<>();
        final AtomicReference<IllegalStateException> failure = new AtomicReference<>();
        final Stream<Long> source = LongStream.rangeClosed(8, 0, -2)
                .boxed()
                .onClose(() -> failure.set(assertThrows(IllegalStateException.class, active.get()::hasNext)));
        try (Stream<Long> result = source.sorted()) {
            final ObjIteratorEx<Long> cursor = result.iteratorEx();
            active.set(cursor);
            assertSame(assertThrows(IllegalStateException.class, cursor::next), failure.get());
            assertSame(failure.get(), assertThrows(IllegalStateException.class, cursor::hasNext));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aCallbackCannotStartAnotherLoadOfTheSameCursor(final boolean reverse) {
        checkLoad(reverse, check -> Stream.of(1, 2, 3, 4).onEach(x -> check.run()));
        checkLoad(reverse, check -> ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4).onEach(x -> check.run()));
        checkLoad(reverse, check -> CharStream.of((char) 1, (char) 2, (char) 3, (char) 4).onEach(x -> check.run()));
        checkLoad(reverse, check -> ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4).onEach(x -> check.run()));
        checkLoad(reverse, check -> IntStream.of(1, 2, 3, 4).onEach(x -> check.run()));
        checkLoad(reverse, check -> LongStream.of(1, 2, 3, 4).onEach(x -> check.run()));
        checkLoad(reverse, check -> FloatStream.of(1, 2, 3, 4).onEach(x -> check.run()));
        checkLoad(reverse, check -> DoubleStream.of(1, 2, 3, 4).onEach(x -> check.run()));
    }

    private static void checkLoad(final boolean reverse, final Function<Runnable, ? extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> input) {
        final AtomicReference<IteratorEx<?>> active = new AtomicReference<>();
        final AtomicInteger callbacks = new AtomicInteger();
        final Runnable check = () -> {
            if (callbacks.incrementAndGet() == 2) {
                final IteratorEx<?> cursor = active.get();
                cursor.advance(0);
                assertThrows(IllegalStateException.class, cursor::hasNext);
                assertThrows(IllegalStateException.class, cursor::next);
                assertThrows(IllegalStateException.class, cursor::count);
                assertThrows(IllegalStateException.class, () -> cursor.advance(1));
            }
        };

        final var source = input.apply(check);
        try (var result = reverse ? source.reversed() : source.rotated(-1)) {
            final IteratorEx<?> cursor = (IteratorEx<?>) result.iterator();
            active.set(cursor);
            assertEquals(0, callbacks.get());
            final List<Integer> values = new ArrayList<>();
            while (cursor.hasNext()) {
                final Object value = cursor.next();
                values.add(value instanceof Character c ? (int) c : ((Number) value).intValue());
            }

            assertEquals(reverse ? List.of(4, 3, 2, 1) : List.of(2, 3, 4, 1), values);
            assertEquals(4, callbacks.get());
            assertFalse(cursor.hasNext());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void countingAPreviouslyBufferedSourceAlsoGuardsItsCloseCallback(final boolean reverse) {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> source = Stream.of(new ArrayList<>(List.of(1, 2, 3))).onClose(() -> {
            closes.incrementAndGet();
            assertThrows(IllegalStateException.class, active.get()::hasNext);
            assertThrows(IllegalStateException.class, active.get()::count);
        });
        try (Stream<Integer> result = reverse ? source.reversed() : source.rotated(1)) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            assertEquals(3, cursor.count());
            assertFalse(cursor.hasNext());
            assertEquals(0, cursor.count());
        }
        assertEquals(1, closes.get());
    }

    @Test
    void downstreamCallbacksMayConsumeTheCompletedResult() {
        try (Stream<Integer> result = Stream.of(1, 2, 3).reversed()) {
            final Iterator<Integer> cursor = result.iterator();
            assertTrue(cursor.hasNext());
            final List<Integer> values = new ArrayList<>();
            cursor.forEachRemaining(x -> {
                values.add(x);
                if (x == 3) {
                    values.add(cursor.next());
                }
            });
            assertEquals(List.of(3, 2, 1), values);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void aDeferredSortOrShuffleRemembersAnInitializationFailure(final boolean sort) {
        final AtomicReference<ObjIteratorEx<Integer>> active = new AtomicReference<>();
        final AtomicReference<IllegalStateException> failure = new AtomicReference<>();
        final Stream<Integer> source = Stream.of(2, 1, 3).onEach(x -> {
            if (x == 1) {
                failure.set(assertThrows(IllegalStateException.class, active.get()::hasNext));
            }
        });

        try (Stream<Integer> result = sort ? source.sorted() : source.shuffled(new Random(61))) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            final IllegalStateException initial = assertThrows(IllegalStateException.class, cursor::hasNext);
            assertSame(failure.get(), initial);
            assertSame(initial, assertThrows(IllegalStateException.class, cursor::next));
        }
    }
}
