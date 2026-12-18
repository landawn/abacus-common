package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collector;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StreamConsecutiveGroupTest {
    // Bounded so that a missing cancellation check fails deterministically without leaving a spinning thread.
    private static final class Source implements Iterator<Integer> {
        private int reads;
        private boolean ended;
        private Runnable onProbe;
        private Runnable onRead;

        @Override
        public boolean hasNext() {
            if (onProbe != null) {
                final Runnable probe = onProbe;
                onProbe = null;
                probe.run();
            }
            assertFalse(ended, "source was polled after its end");
            ended = reads == 5000;
            return !ended;
        }

        @Override
        public Integer next() {
            if (reads == 5000) {
                throw new NoSuchElementException();
            }
            if (++reads == 16 && onRead != null) {
                onRead.run();
            }
            return 1;
        }
    }

    private static void verifyGroup(final Function<Stream<Integer>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> operation) throws ReflectiveOperationException {
        final Source source = new Source();
        try (var stream = operation.apply(Stream.of(source))) {
            source.onRead = stream::close;
            final Iterator<?> iter = stream.iterator();
            assertTrue(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next, "a partial group must not be published");
            assertTrue(source.reads <= 16 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL);
            assertFalse(iter.hasNext());
        }

        final Source finite = new Source();
        try (var stream = operation.apply(Stream.of(finite))) {
            final IteratorEx<?> iter = (IteratorEx<?>) stream.iterator();
            finite.onProbe = () -> assertGuarded(iter);
            finite.onRead = () -> assertGuarded(iter);
            assertTrue(iter.hasNext());
            iter.next();
            assertEquals(5000, finite.reads);
            // A consumer can keep this iterator without ever asking for another group.
            assertGroupReleased(iter, finite);
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void objectGroupsStopOnCloseAndRememberSourceExhaustion() throws ReflectiveOperationException {
        verifyGroup(s -> s.rangeMap((a, b) -> true, Integer::sum));
        verifyGroup(s -> s.collapse((a, b) -> true));
        verifyGroup(s -> s.collapse((a, b) -> true, Integer::sum));
        verifyGroup(s -> s.collapse((a, b) -> true, 0, Integer::sum));
        verifyGroup(s -> s.collapse((a, b) -> true, Collectors.counting()));
        verifyGroup(s -> s.collapse((a, b, c) -> true));
        verifyGroup(s -> s.collapse((a, b, c) -> true, Integer::sum));
        verifyGroup(s -> s.collapse((a, b, c) -> true, 0, Integer::sum));
        verifyGroup(s -> s.collapse((a, b, c) -> true, Collectors.counting()));
    }

    @Test
    void primitiveGroupsStopOnCloseAndRememberSourceExhaustion() throws ReflectiveOperationException {
        verifyGroup(s -> s.mapToByte(i -> 1).rangeMap((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToByte(i -> 1).rangeMapToObj((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToByte(i -> 1).collapse((a, b) -> true));
        verifyGroup(s -> s.mapToByte(i -> 1).collapse((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToByte(i -> 1).collapse((a, b, c) -> true, (a, b) -> a));

        verifyGroup(s -> s.mapToChar(i -> 1).rangeMap((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToChar(i -> 1).rangeMapToObj((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToChar(i -> 1).collapse((a, b) -> true));
        verifyGroup(s -> s.mapToChar(i -> 1).collapse((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToChar(i -> 1).collapse((a, b, c) -> true, (a, b) -> a));

        verifyGroup(s -> s.mapToShort(i -> 1).rangeMap((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToShort(i -> 1).rangeMapToObj((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToShort(i -> 1).collapse((a, b) -> true));
        verifyGroup(s -> s.mapToShort(i -> 1).collapse((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToShort(i -> 1).collapse((a, b, c) -> true, (a, b) -> a));

        verifyGroup(s -> s.mapToInt(i -> 1).rangeMap((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToInt(i -> 1).rangeMapToObj((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToInt(i -> 1).collapse((a, b) -> true));
        verifyGroup(s -> s.mapToInt(i -> 1).collapse((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToInt(i -> 1).collapse((a, b, c) -> true, (a, b) -> a));

        verifyGroup(s -> s.mapToLong(i -> 1).rangeMap((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToLong(i -> 1).rangeMapToObj((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToLong(i -> 1).collapse((a, b) -> true));
        verifyGroup(s -> s.mapToLong(i -> 1).collapse((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToLong(i -> 1).collapse((a, b, c) -> true, (a, b) -> a));

        verifyGroup(s -> s.mapToFloat(i -> 1).rangeMap((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToFloat(i -> 1).rangeMapToObj((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToFloat(i -> 1).collapse((a, b) -> true));
        verifyGroup(s -> s.mapToFloat(i -> 1).collapse((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToFloat(i -> 1).collapse((a, b, c) -> true, (a, b) -> a));

        verifyGroup(s -> s.mapToDouble(i -> 1).rangeMap((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToDouble(i -> 1).rangeMapToObj((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToDouble(i -> 1).collapse((a, b) -> true));
        verifyGroup(s -> s.mapToDouble(i -> 1).collapse((a, b) -> true, (a, b) -> a));
        verifyGroup(s -> s.mapToDouble(i -> 1).collapse((a, b, c) -> true, (a, b) -> a));
    }

    @Test
    void rangeJoinStopsScanningTheRightSideOnClose() {
        final Source right = new Source();
        try (var joined = Stream.of(1).joinByRange(right, (a, b) -> true)) {
            right.onRead = joined::close;
            assertThrows(NoSuchElementException.class, joined.iteratorEx()::next);
            assertTrue(right.reads <= 16 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL);
        }
    }

    @Test
    void aRangeJoinProtectsBothInputsThroughLaterMaps() {
        final Source left = new Source();
        final Source right = new Source();
        try (var joined = Stream.of(left)
                .map(value -> value)
                .joinByRange(right, (a, b) -> true, Collectors.counting(), (a, n) -> n)
                .map(x -> x)
                .onEach(x -> assertTrue(x >= 0))
                .map(x -> x)) {
            final var cursor = joined.iteratorEx();
            left.onProbe = () -> assertGuarded(cursor);
            left.onRead = () -> assertGuarded(cursor);
            right.onProbe = () -> assertGuarded(cursor);
            right.onRead = () -> assertGuarded(cursor);
            assertTrue(cursor.hasNext());
            assertEquals(5000L, cursor.next());
            assertEquals(4999L, cursor.count());
            assertEquals(5000, left.reads);
            assertEquals(5000, right.reads);
        }
    }

    @Test
    void aRangeJoinAllowsNestedReadsOnlyAfterFinishingTheGroup() {
        final AtomicReference<IteratorEx<Integer>> active = new AtomicReference<>();
        final Collector<Integer, int[], Integer> sums = Collector.of(() -> {
            assertGuarded(active.get());
            return new int[1];
        }, (sum, value) -> {
            assertGuarded(active.get());
            sum[0] += value;
        }, (a, b) -> a, sum -> {
            if (sum[0] == 1) {
                assertEquals(22, active.get().next());
            }
            return sum[0];
        });

        try (var joined = Stream.of(1, 2, 3).joinByRange(Stream.of(1, 2, 3, 4), (a, b) -> {
            assertGuarded(active.get());
            return a.equals(b);
        }, sums, (a, sum) -> {
            if (a == 1) {
                assertEquals(33, active.get().next());
            }
            return 10 * a + sum;
        }, rest -> Stream.of(rest).map(value -> -value))) {
            final var cursor = joined.iteratorEx();
            active.set(cursor);
            assertEquals(11, cursor.next());
            assertEquals(-4, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void aRangeJoinRetriesThePendingRightRowAfterAnInterruptedAccumulation() {
        final AtomicReference<IteratorEx<Integer>> active = new AtomicReference<>();
        final Collector<Integer, int[], Integer> sums = Collector.of(() -> new int[1], (sum, value) -> {
            final var cursor = active.getAndSet(null);
            if (cursor != null) {
                cursor.next();
            }
            sum[0] += value;
        }, (a, b) -> a, sum -> sum[0]);

        try (var joined = Stream.of(1, 2, 3).joinByRange(List.of(1, 2, 3).iterator(), (a, b) -> a >= b, sums, (a, sum) -> 10 * a + sum)) {
            final var cursor = joined.iteratorEx();
            active.set(cursor);
            assertThrows(IllegalStateException.class, cursor::next);
            assertEquals(23, cursor.next());
            assertEquals(33, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void arrayRangeJoinReusesTheDestinationWhenTheCallbackConsumesAnotherRow() {
        final AtomicReference<IteratorEx<Integer>> active = new AtomicReference<>();
        try (var joined = Stream.of(1, 2, 3, 4).joinByRange(List.of(1, 2, 3, 4).iterator(), Integer::equals, Collectors.counting(), (a, n) -> {
            if (a == 1) {
                assertEquals(2, active.get().next());
            }
            return a;
        })) {
            final var cursor = joined.iteratorEx();
            active.set(cursor);
            final Integer[] destination = new Integer[3];
            assertSame(destination, cursor.toArray(destination));
            assertArrayEquals(new Integer[] { 1, 3, 4 }, destination);
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void aCompletedRangeCanReadItsOwnCursorWhileTheFollowingJoinWaits() {
        final AtomicReference<IteratorEx<Integer>> first = new AtomicReference<>();
        final AtomicReference<IteratorEx<String>> last = new AtomicReference<>();
        final IllegalArgumentException failure = new IllegalArgumentException("interrupted conversion");

        final Stream<Integer> input = Stream.of(1, 2, 3, 4)
                .joinByRange(List.of(1, 2, 3, 4).iterator(), Integer::equals, Collectors.counting(), (value, count) -> {
                    if (value == 1) {
                        assertGuarded(last.get());
                        assertEquals(2, first.get().next());
                    }
                    return value;
                });
        first.set(input.iteratorEx());
        try (var joined = input.map(value -> {
            assertGuarded(last.get());
            if (value == 3) {
                throw failure;
            }
            return value.toString();
        }).joinByRange(List.of("1", "4").iterator(), String::equals, Collectors.counting(), (value, count) -> value + "=" + count)) {
            final var cursor = joined.iteratorEx();
            last.set(cursor);
            assertEquals("1=1", cursor.next());
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::next));
            assertEquals("4=1", cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void deepRangeJoinsAndMapsShareThePendingReadCheck() {
        final int depth = 4096;
        final AtomicReference<IteratorEx<Integer>> active = new AtomicReference<>();
        Stream<Integer> result = Stream.of(0);
        for (int i = 0; i < depth; i++) {
            result = result.joinByRange(List.of(i).iterator(), (a, b) -> {
                if (b == depth / 2) {
                    assertGuarded(active.get());
                }
                return a.equals(b);
            }, Collectors.counting(), (a, count) -> a + count.intValue()).map(value -> value);
        }

        try (var joined = result) {
            final var cursor = joined.iteratorEx();
            active.set(cursor);
            assertEquals(depth, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void rangeMapDoesNotPollAnExhaustedSourceAfterTheLastGroup() {
        final Source source = new Source();
        assertEquals(List.of(2), Stream.of(source).rangeMap((a, b) -> true, Integer::sum).toList());
    }

    @Test
    void finishedGroupReleasesItsSourceAndLookahead() throws ReflectiveOperationException {
        final Object first = new Object();
        final Object last = new Object();
        final Stream<Object> source = Stream.of(List.of(first, last).iterator());
        final ObjIteratorEx<Object> input = source.iteratorEx();
        try (Stream<Integer> stream = source.rangeMap((a, b) -> true, (a, b) -> 1)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertEquals(1, iter.next());
            assertGroupReleased(iter, first, last, source, input);
        }
    }

    private static void assertGroupReleased(final Iterator<?> iter, final Object... references) throws ReflectiveOperationException {
        boolean foundScan = false;
        for (final Field field : iter.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            final Object value = field.get(iter);
            // Include compiler-generated references to an enclosing primitive or object stream.
            assertFalse(value instanceof BaseStream<?, ?, ?, ?, ?, ?, ?, ?>, field::toString);
            for (final Object reference : references) {
                assertFalse(value == reference, field::toString);
            }
            if (value instanceof StreamBase.GroupScan<?> scan) {
                foundScan = true;
                for (final String name : List.of("owner", "input")) {
                    final Field retained = StreamBase.GroupScan.class.getDeclaredField(name);
                    retained.setAccessible(true);
                    assertNull(retained.get(scan), retained::toString);
                }
            }
        }
        assertTrue(foundScan, iter.getClass()::getName);
    }

    private static void assertGuarded(final IteratorEx<?> result) {
        assertThrows(IllegalStateException.class, result::hasNext);
        assertThrows(IllegalStateException.class, result::next);
        assertThrows(IllegalStateException.class, () -> result.advance(1));
        assertThrows(IllegalStateException.class, result::count);
    }

    @Test
    void aRangeMapperCanReadAnotherCompleteGroup() {
        final AtomicReference<IteratorEx<Integer>> active = new AtomicReference<>();
        try (Stream<Integer> result = Stream.of(1, 2, 4, 5).rangeMap((first, next) -> {
            assertGuarded(active.get());
            return next - first < 2;
        }, (first, last) -> {
            if (first == 1) {
                assertEquals(45, active.get().next());
            }
            return 10 * first + last;
        })) {
            final IteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            assertEquals(12, cursor.next());
            assertFalse(cursor.hasNext());
        }

        try (IntStream result = IntStream.of(1, 2, 4, 5).rangeMap((first, next) -> {
            assertGuarded(active.get());
            return next - first < 2;
        }, (first, last) -> {
            if (first == 1) {
                assertEquals(45, active.get().next());
            }
            return 10 * first + last;
        })) {
            final IntIteratorEx cursor = result.iteratorEx();
            active.set(cursor);
            assertEquals(12, cursor.nextInt());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void aCollectorCanReadTheNextGroupOnlyFromItsFinisher() {
        final AtomicReference<IteratorEx<Integer>> active = new AtomicReference<>();
        final Collector<Integer, int[], Integer> collector = Collector.of(() -> {
            assertGuarded(active.get());
            return new int[1];
        }, (sum, x) -> {
            assertGuarded(active.get());
            sum[0] += x;
        }, (a, b) -> {
            a[0] += b[0];
            return a;
        }, sum -> {
            if (sum[0] == 3) {
                assertEquals(9, active.get().next());
            }
            return sum[0];
        });

        try (Stream<Integer> result = Stream.of(1, 2, 4, 5).collapse((a, b) -> b == a + 1, collector)) {
            final IteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            assertEquals(3, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void anUncaughtRecursiveReadLeavesTheCurrentCandidateForRetry() {
        final AtomicReference<IteratorEx<Integer>> active = new AtomicReference<>();
        try (Stream<Integer> result = Stream.of(1, 2, 3).collapse((a, b) -> a != 1 || active.get().hasNext(), Integer::sum)) {
            final IteratorEx<Integer> cursor = result.iteratorEx();
            active.set(cursor);
            assertThrows(IllegalStateException.class, cursor::next);
            assertEquals(5, cursor.next());
            assertFalse(cursor.hasNext());
        }

        try (IntStream result = IntStream.of(1, 2, 3).collapse((a, b) -> true, (a, b) -> a == 1 ? active.get().next() : a + b)) {
            final IntIteratorEx cursor = result.iteratorEx();
            active.set(cursor);
            assertThrows(IllegalStateException.class, cursor::nextInt);
            assertEquals(5, cursor.nextInt());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void groupBoundarySurvivesAnAccumulatorFailure() {
        final List<Integer> values = List.of(1, 2, 3);
        try (Stream<Integer> stream = Stream.of(values).collapse((a, b) -> true, (a, b) -> {
            if (a == 1) {
                throw new IllegalStateException("interrupted group");
            }
            return a + b;
        })) {
            final Iterator<Integer> iter = stream.iteratorEx();
            assertThrows(IllegalStateException.class, iter::next);
            assertEquals(5, iter.next());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void consumedPrimitiveIntersectionStopsAtTheFirstEndSignal() {
        assertEquals(0, Stream.of(new Source()).mapToByte(i -> 1).intersection(List.of()).count());
        assertEquals(0, Stream.of(new Source()).mapToChar(i -> 1).intersection(List.of()).count());
        assertEquals(0, Stream.of(new Source()).mapToShort(i -> 1).intersection(List.of()).count());
        assertEquals(1, Stream.of(new Source()).mapToInt(i -> i).intersection(List.of(1)).count());
        assertEquals(0, Stream.of(new Source()).mapToLong(i -> i).intersection(List.of()).count());
        assertEquals(0, Stream.of(new Source()).mapToFloat(i -> i).intersection(List.of()).count());
        assertEquals(0, Stream.of(new Source()).mapToDouble(i -> i).intersection(List.of()).count());
    }

    @Test
    void intersectionDrainKeepsBoxedNullsSkippable() {
        final Iterator<Integer> values = java.util.Arrays.asList(1, null, null).iterator();
        assertEquals(1, IntStream.of(IntIteratorEx.from(values)).intersection(List.of(1)).count());
        assertFalse(values.hasNext());
    }

    @Test
    void closeFromConsumerStopsAnInFlightGroup() throws Exception {
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final Source source = new Source();
        source.onRead = () -> {
            reading.countDown();
            try {
                assertTrue(closed.await(15, TimeUnit.SECONDS));
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        };
        try (var executor = Executors.newSingleThreadExecutor();
             Stream<Integer> stream = Stream.of(source).collapse((a, b) -> true, Integer::sum)) {
            final Iterator<Integer> iter = stream.iteratorEx();
            final var result = executor.submit(() -> assertThrows(NoSuchElementException.class, iter::next));
            try {
                assertTrue(reading.await(15, TimeUnit.SECONDS));
                stream.close();
            } finally {
                closed.countDown();
            }
            result.get(15, TimeUnit.SECONDS);
            assertTrue(source.reads <= 16 + StreamBase.SCAN_CLOSED_CHECK_INTERVAL);
        }
    }
}
