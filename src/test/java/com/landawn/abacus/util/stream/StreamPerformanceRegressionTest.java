package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Percentage;

@Tag("unit")
class StreamPerformanceRegressionTest extends TestBase {
    @Test
    void spinedBuffersGrowChunksAndKeepSnapshotIterators() throws Exception {
        final SpinedBuffer<Object> objects = new SpinedBuffer<>(1);
        final SpinedBuffer.OfInt ints = new SpinedBuffer.OfInt(1);
        final SpinedBuffer.OfLong longs = new SpinedBuffer.OfLong(1);
        final SpinedBuffer.OfDouble doubles = new SpinedBuffer.OfDouble(1);
        for (int i = 0; i < 100; i++) {
            objects.add(i % 3 == 0 ? null : Integer.valueOf(i));
            ints.add(i);
            longs.add(Long.MIN_VALUE + i);
            doubles.add(Double.longBitsToDouble(0x7ff8000000000000L + i));
        }
        final Iterator<Object> objectSnapshot = objects.iterator();
        final IntIterator intSnapshot = ints.iterator();
        final LongIterator longSnapshot = longs.iterator();
        final DoubleIterator doubleSnapshot = doubles.iterator();
        for (int i = 100; i < 1_000_000; i++) {
            objects.add(null);
            ints.add(i);
            longs.add(i);
            doubles.add(i);
        }
        for (int i = 0; i < 100; i++) {
            assertEquals(i % 3 == 0 ? null : Integer.valueOf(i), objectSnapshot.next());
            assertEquals(i, intSnapshot.nextInt());
            assertEquals(Long.MIN_VALUE + i, longSnapshot.nextLong());
            assertEquals(0x7ff8000000000000L + i, Double.doubleToRawLongBits(doubleSnapshot.nextDouble()));
        }
        assertFalse(objectSnapshot.hasNext());
        assertFalse(intSnapshot.hasNext());
        assertFalse(longSnapshot.hasNext());
        assertFalse(doubleSnapshot.hasNext());
        for (final Object buffer : List.of(objects, ints, longs, doubles)) {
            final Field field = buffer.getClass().getDeclaredField("spine");
            field.setAccessible(true);
            final Object[] chunks = (Object[]) field.get(buffer);
            int allocated = 0;
            for (final Object chunk : chunks) {
                if (chunk != null) {
                    allocated++;
                    assertTrue(Array.getLength(chunk) <= 65_536);
                }
            }
            assertTrue(allocated < 64, "Large emissions should use a bounded number of growing chunks");
        }
        long checksum = 0;
        final IntIterator all = ints.iterator();
        while (all.hasNext()) {
            checksum += all.nextInt();
        }
        assertEquals(499_999_500_000L, checksum);
    }

    @Test
    void primitiveParallelFamiliesFilterAndMapWithoutLosingElements() {
        final int n = 4096;
        final byte[] bytes = new byte[n];
        final char[] chars = new char[n];
        final short[] shorts = new short[n];
        final int[] ints = new int[n];
        final long[] longs = new long[n];
        final float[] floats = new float[n];
        final double[] doubles = new double[n];
        for (int i = 0; i < n; i++) {
            bytes[i] = (byte) (i % 100);
            chars[i] = (char) i;
            shorts[i] = (short) i;
            ints[i] = i;
            longs[i] = i;
            floats[i] = i;
            doubles[i] = i;
        }
        assertArrayEquals(ByteStream.of(bytes).filter(v -> v % 2 == 0).map(v -> (byte) (v + 1)).sorted().toArray(),
                ByteStream.of(bytes).parallel(3).filter(v -> v % 2 == 0).map(v -> (byte) (v + 1)).sorted().toArray());
        assertArrayEquals(CharStream.of(chars).filter(v -> v % 2 == 0).map(v -> (char) (v + 1)).sorted().toArray(),
                CharStream.of(CharIterator.of(chars)).parallel(3).filter(v -> v % 2 == 0).map(v -> (char) (v + 1)).sorted().toArray());
        assertArrayEquals(ShortStream.of(shorts).filter(v -> v % 2 == 0).map(v -> (short) (v + 1)).sorted().toArray(),
                ShortStream.of(shorts).parallel(3).filter(v -> v % 2 == 0).map(v -> (short) (v + 1)).sorted().toArray());
        assertArrayEquals(IntStream.of(ints).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray(),
                IntStream.of(IntIterator.of(ints)).parallel(3).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray());
        assertArrayEquals(LongStream.of(longs).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray(),
                LongStream.of(longs).parallel(3).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray());
        assertArrayEquals(FloatStream.of(floats).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray(),
                FloatStream.of(FloatIterator.of(floats)).parallel(3).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray());
        assertArrayEquals(DoubleStream.of(doubles).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray(),
                DoubleStream.of(DoubleIterator.of(doubles)).parallel(3).filter(v -> v % 2 == 0).map(v -> v + 1).sorted().toArray());
    }

    @Test
    void parallelPrimitiveCallbacksUseConfiguredWorkersAndCloseOnce() {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final var threads = ConcurrentHashMap.<String> newKeySet();
        final CyclicBarrier barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(3, task -> new Thread(task, "primitive-worker-" + calls.get()))) {
            final double[] output = IntStream.range(0, 1024)
                    .mapToDouble(value -> value)
                    .onClose(closes::incrementAndGet)
                    .parallel(BaseStream.ParallelSettings.builder().maxThreadNum(2).executor(executor).build())
                    .map(value -> {
                        threads.add(Thread.currentThread().getName());
                        if (calls.getAndIncrement() < 2) {
                            try {
                                barrier.await(10, TimeUnit.SECONDS);
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        }
                        return value + 1;
                    })
                    .sorted()
                    .toArray();
            assertEquals(1024, output.length);
            assertEquals(1024, calls.get());
            assertEquals(1, closes.get());
            assertTrue(threads.stream().allMatch(name -> name.startsWith("primitive-worker-")));
        }
    }

    @Test
    void primitiveBufferFailureDeliversPriorValuesAndNoSyntheticZero() {
        final IllegalStateException failure = new IllegalStateException("after three values");
        final DoubleIterator iterator = new DoubleIterator() {
            private int next;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public double nextDouble() {
                if (next == 3) {
                    throw failure;
                }
                return ++next;
            }
        };
        try (DoubleStream stream = ParallelPrimitiveBuffer.concatDouble(List.of(iterator), false, null)) {
            final DoubleIterator result = stream.iterator();
            assertEquals(1, result.nextDouble());
            assertEquals(2, result.nextDouble());
            assertEquals(3, result.nextDouble());
            assertSame(failure, assertThrows(IllegalStateException.class, result::hasNext));
        }
    }

    @Test
    void firstPublicationDoesNotWaitForFollowingSourceRead() throws Exception {
        final CountDownLatch firstConsumed = new CountDownLatch(1);
        final DoubleIterator source = new DoubleIterator() {
            private int cursor;

            @Override
            public boolean hasNext() {
                return cursor < 2;
            }

            @Override
            public double nextDouble() {
                if (cursor++ == 0) {
                    return 1;
                }
                try {
                    assertTrue(firstConsumed.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                return 2;
            }
        };
        try (var consumer = Executors.newSingleThreadExecutor()) {
            final var first = consumer.submit(() -> DoubleStream.of(source).parallel(2).map(value -> value).limit(1).toArray());
            try {
                assertArrayEquals(new double[] { 1 }, first.get(5, TimeUnit.SECONDS));
            } finally {
                firstConsumed.countDown();
            }
        }
    }

    @Test
    void primitiveFlatMapClosesEveryAdoptedSourceIncludingShortCircuit() {
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger outerClosed = new AtomicInteger();
        IntStream.range(0, 10000).mapToDouble(value -> value).onClose(outerClosed::incrementAndGet).parallel(3).flatMap(value -> {
            opened.incrementAndGet();
            return DoubleStream.of(value, -value).onClose(closed::incrementAndGet);
        }).limit(10).toArray();
        // Parallel close stops new adoptions; an already-running mapper can finish just after close returns.
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            while (opened.get() != closed.get()) {
                Thread.sleep(1);
            }
        });
        assertEquals(1, outerClosed.get());
    }

    @Test
    void lastCollectorPreservesNullsWraparoundAndHugeRequestedLimit() {
        assertEquals(Arrays.asList(7, null, 9), Stream.of(0, 1, null, 3, 4, 5, 6, 7, null, 9).collect(Collectors.last(3)));
        assertEquals(Arrays.asList(null, 2), Stream.of(null, 2).collect(Collectors.last(Integer.MAX_VALUE)));
        assertEquals(List.of(), Stream.of(1, 2, 3).collect(Collectors.last(0)));
        assertEquals(List.of(3), Stream.of(1, 2, 3).collect(Collectors.last(1)));
        assertThrows(UnsupportedOperationException.class, () -> java.util.stream.IntStream.range(0, 1000).boxed().parallel().collect(Collectors.last(10)));
    }

    @Test
    void percentilesKeepInputAndFloatingPointStatisticsSemantics() {
        final double[] values = { 9, -0.0d, Double.NaN, 1, +0.0d, -3, Double.POSITIVE_INFINITY };
        final double[] snapshot = values.clone();
        final double[] sorted = values.clone();
        Arrays.sort(sorted);
        assertEquals(N.percentilesOfSorted(sorted), DoubleStream.of(values).parallel(3).percentiles().get());
        final var result = DoubleStream.of(DoubleIterator.of(values)).summaryStatisticsAndPercentiles();
        assertEquals(N.percentilesOfSorted(sorted), result.right().get());
        assertEquals(values.length, result.left().getCount());
        assertTrue(Double.isNaN(result.left().getSum()));
        assertArrayEquals(snapshot, values);
        assertFalse(DoubleStream.empty().percentiles().isPresent());
    }

    @Test
    void boxedRangePercentilesUseExactPositionsAndConsumeTheLiveCursor() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Long> values = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().onClose(closes::incrementAndGet);
        final ObjIteratorEx<Long> cursor = values.iteratorEx();
        assertEquals(0L, values.percentiles().get().get(Percentage._50));
        assertFalse(cursor.hasNext());
        assertEquals(1, closes.get());

        assertEquals(-1L,
                LongStream.rangeClosed(Long.MAX_VALUE, Long.MIN_VALUE, -1)
                        .boxed()
                        .parallel(2)
                        .percentiles(Comparator.reverseOrder())
                        .get()
                        .get(Percentage._50));
        final Stream<Integer> descending = IntStream.rangeClosed(40, 10, -5).boxed();
        descending.iteratorEx().advance(2);
        assertEquals(N.percentilesOfSorted(new Integer[] { 10, 15, 20, 25, 30 }), descending.percentiles().get());
        assertTrue(descending.isClosed());
    }

    @Test
    void distinctRangesRetainLookaheadAndCheckCapacityBeforeMaterialization() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final long max = Long.MAX_VALUE;
            final Stream<Long> input = LongStream.rangeClosed(Long.MIN_VALUE, max).boxed().reversed();
            final ObjIteratorEx<Long> alias = input.iteratorEx();
            try (Stream<Long> result = input.distinct()) {
                final ObjIteratorEx<Long> cursor = result.iteratorEx();
                assertTrue(cursor.hasNext());
                assertEquals(max - 1, alias.next());
                assertThrows(ArithmeticException.class, cursor::count);
                assertEquals(max, cursor.next());
                cursor.advance(max);
                assertEquals(max, cursor.count());
            }

            assertEquals(2, LongStream.rangeClosed(Long.MIN_VALUE, max).boxed().reversed().distinct().takeLast(2).count());
            assertEquals(List.of(Long.MIN_VALUE + 1, Long.MIN_VALUE),
                    LongStream.rangeClosed(Long.MIN_VALUE, max).boxed().reversed().distinct().skip(max).skip(max).toList());
            assertEquals(-2L, LongStream.rangeClosed(Long.MIN_VALUE, max).boxed().distinct().limit(max).last().get());
            assertEquals(max - 3, LongStream.rangeClosed(Long.MIN_VALUE, max).boxed().distinct().skipLast(3).last().get());
            assertThrows(IllegalStateException.class, () -> IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).boxed().distinct().toList());
            assertThrows(IllegalStateException.class, () -> LongStream.rangeClosed(Long.MIN_VALUE, max).boxed().distinct().toArray(Long[]::new));
        });
    }

    @Test
    void distinctKeepsCallbacksAndLeavesUnrequestedDuplicatesUnread() {
        final Stream<String> repeated = Stream.repeat("same", Long.MAX_VALUE);
        final ObjIteratorEx<String> input = repeated.iteratorEx();
        assertEquals("same", repeated.distinct().first().get());
        assertEquals(Long.MAX_VALUE - 1, input.remainingForCount());

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertEquals(Collections.singletonList(null), Stream.repeat(null, Long.MAX_VALUE).rotated(7).distinct().toList());
            assertEquals(List.of(-0.0), DoubleStream.repeat(-0.0, Long.MAX_VALUE).boxed().reversed().distinct().toList());
        });

        final AtomicInteger keys = new AtomicInteger();
        assertEquals(List.of(7, 7), Stream.repeat(7, 1024).distinctBy(value -> keys.getAndIncrement() % 2).toList());
        assertEquals(1024, keys.get());

        final AtomicInteger hashes = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                if (hashes.incrementAndGet() == 3) {
                    throw failure;
                }
                return 1;
            }
        };
        final Stream<Object> values = Stream.repeat(key, 4096);
        final ObjIteratorEx<Object> cursor = values.iteratorEx();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> values.distinct().count()));
        assertEquals(4093, cursor.remainingForCount());
    }

    @Test
    void tailsRespectCloseWhileDistinctRangeIsLoading() {
        for (int mode = 0; mode < 4; mode++) {
            final AtomicReference<Stream<Long>> view = new AtomicReference<>();
            final Stream<Long> input = LongStream.range(0, 4096).boxed().onClose(() -> view.get().close()).rotated(7).distinct();
            view.set(input);
            try (Stream<Long> tail = mode < 2 ? input.takeLast(3) : input.skipLast(3)) {
                if (mode % 2 == 0) {
                    assertTrue(tail.first().isEmpty());
                } else {
                    assertEquals(0, tail.count());
                }
            }
        }
    }

    @Test
    void rangeMembershipStopsAtTheCorrectEncounterPosition() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final long min = Long.MIN_VALUE;
            final long max = Long.MAX_VALUE;
            final Stream<Long> ordered = LongStream.rangeClosed(min, max).boxed();
            final ObjIteratorEx<Long> ascending = ordered.iteratorEx();
            assertTrue(ordered.containsAny(max, 0L));
            assertEquals(1L, ascending.next());

            final Stream<Long> reversed = LongStream.rangeClosed(min, max).boxed().reversed();
            final ObjIteratorEx<Long> descending = reversed.iteratorEx();
            assertTrue(reversed.containsAll(List.of(-5L, max, 0L, max)));
            assertEquals(-6L, descending.next());

            final Stream<Long> rotated = LongStream.rangeClosed(min, max).boxed().rotated(7);
            final ObjIteratorEx<Long> remaining = rotated.iteratorEx();
            assertTrue(rotated.containsAll(min, max - 7));
            assertFalse(remaining.hasNext());
            assertTrue(LongStream.rangeClosed(min, max, 2).boxed().containsNone(-1L, max));

            final Stream<Integer> first = IntStream.range(0, 4096).boxed().rotated(500);
            first.iteratorEx().advance(104); // consumed a run in the middle of the original range
            assertFalse(first.rotated(250).reversed().containsAny(3648));
            assertFalse(Stream.repeat(7, max).containsAny(8));
            assertTrue(Stream.repeat(null, max).containsNone(7, 8));
            assertFalse(DoubleStream.repeat(-0.0, max).boxed().containsAll(List.of(-0.0, 0.0)));
            assertTrue(Stream.repeat(7, max).containsAll(Collections.nCopies(Integer.MAX_VALUE, 7)));
        });
    }

    @Test
    void rangeTopRetainsThePriorityQueueOrderAndClosesTheSource() {
        for (final Comparator<Long> cmp : List.of(Comparator.<Long> naturalOrder(), Comparator.<Long> reverseOrder())) {
            final List<Long> input = LongStream.range(0, 4096).boxed().toList();
            Collections.rotate(input, 11);
            final PriorityQueue<Long> heap = new PriorityQueue<>(cmp);
            for (final Long value : input) {
                if (heap.size() < 23) {
                    heap.add(value);
                } else if (cmp.compare(value, heap.element()) > 0) {
                    heap.remove();
                    heap.add(value);
                }
            }

            final AtomicInteger closes = new AtomicInteger();
            final Stream<Long> values = LongStream.range(0, 4096).boxed().rotated(11).onClose(closes::incrementAndGet);
            try (Stream<Long> result = values.top(23, cmp)) {
                assertEquals(0, closes.get());
                assertArrayEquals(heap.toArray(), result.toArray());
                assertEquals(1, closes.get());
            }
            assertEquals(1, closes.get());
        }

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final long min = Long.MIN_VALUE;
            final long max = Long.MAX_VALUE;
            assertEquals(Set.of(max, max - 1, max - 2), LongStream.rangeClosed(min, max).boxed().reversed().top(3).toSet());
            assertEquals(Set.of(min, min + 1, min + 2), LongStream.rangeClosed(min, max).boxed().rotated(-5).top(3, Comparator.reverseOrder()).toSet());
        });
    }

    @Test
    void compactPercentilesPreserveReferencesForEqualAndDistinctRanks() {
        final String element = new String("repeated");
        final var copies = Stream.repeat(element, Long.MAX_VALUE).percentiles().get();
        assertSame(element, copies.get(Percentage._50));
        assertTrue(copies.values().stream().allMatch(value -> value == element));
        assertTrue(Stream.repeat(null, Long.MAX_VALUE).percentiles().get().values().stream().allMatch(value -> value == null));

        final var boxed = DoubleStream.repeat(-0.0, 2).boxed().percentiles().get();
        assertSame(boxed.get(Percentage._1), boxed.get(Percentage._25));
        assertSame(boxed.get(Percentage._50), boxed.get(Percentage._99));
        assertNotSame(boxed.get(Percentage._25), boxed.get(Percentage._50));
        assertEquals(-0.0, boxed.get(Percentage._99));
    }

    @Test
    void repeatedSelectionKeepsUserComparisonsAndNullRejections() {
        final AtomicInteger comparisons = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final Comparator<String> order = (left, right) -> {
            assertEquals(1, closes.get());
            comparisons.incrementAndGet();
            return 0;
        };
        Stream.repeat("x", 5).onClose(closes::incrementAndGet).percentiles(order);
        assertTrue(comparisons.get() > 0);
        assertThrows(NullPointerException.class, () -> Stream.<String> repeat(null, 2).percentiles(Comparator.naturalOrder()));
        assertThrows(NullPointerException.class, () -> Stream.<String> repeat(null, 2).kthLargest(1, Comparator.reverseOrder()));

        final class Value implements Comparable<Value> {
            @Override
            public int compareTo(final Value other) {
                throw new IllegalArgumentException("comparison");
            }
        }
        assertThrows(IllegalArgumentException.class, () -> Stream.repeat(new Value(), 2).min(Comparator.naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> Stream.repeat(new Value(), 2).percentiles());
    }

    @Test
    void scalarRanksCanConsumeMoreThanAnArrayOfRepeatedReferences() {
        final String element = new String("same");
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final Stream<String> values = Stream.repeat(element, Long.MAX_VALUE);
            final ObjIteratorEx<String> cursor = values.iteratorEx();
            assertSame(element, values.kthLargest(Integer.MAX_VALUE, Comparator.naturalOrder()).get());
            assertFalse(cursor.hasNext());
            assertSame(element, Stream.repeat(element, Long.MAX_VALUE).parallel(2).max(Comparator.naturalOrder()).get());
            assertSame(element, Stream.repeat(element, Long.MAX_VALUE).min(Comparator.reverseOrder()).get());
            assertTrue(Stream.repeat(element, 2).kthLargest(3, Comparator.reverseOrder()).isEmpty());
        });
    }

    @Test
    void repeatedCollectorsUseTheUnreadSuffixAndLeaveTheCursorAtOverflow() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final String value = new String("value");
            final Stream<String> source = Stream.repeat(value, Long.MAX_VALUE).reversed().rotated(-4).parallel(2);
            final ObjIteratorEx<String> cursor = source.iteratorEx();
            assertSame(value, source.toSet().iterator().next());
            assertFalse(cursor.hasNext());
            assertEquals(Collections.singleton(null), Stream.repeat(null, Long.MAX_VALUE).toSet());
            assertEquals(Set.of(-0.0), DoubleStream.repeat(-0.0, Long.MAX_VALUE).boxed().toCollection(HashSet::new));
            assertEquals(Integer.MAX_VALUE, Stream.repeat(null, Integer.MAX_VALUE).toMultiset().getCount(null));

            final Stream<Long> repeated = LongStream.repeat(1024, Integer.MAX_VALUE + 8L).boxed();
            final ObjIteratorEx<Long> remaining = repeated.iteratorEx();
            final Multiset<Long> counts = new Multiset<>();
            assertThrows(IllegalArgumentException.class, () -> repeated.toMultiset(() -> {
                remaining.advance(3);
                return counts;
            }));
            assertEquals(Integer.MAX_VALUE, counts.getCount(1024L));
            assertEquals(4, remaining.remainingForCount());
        });
    }

    @Test
    void repeatedCollectionsRetainReferenceAndBoxingSemantics() {
        final Object value = new Object();
        final int length = Integer.MAX_VALUE - 8;
        final var immutable = Stream.of(Collections.nCopies(length, value)).rotated(7).toImmutableList();
        assertEquals(length, immutable.size());
        assertSame(value, immutable.get(length - 1));
        assertThrows(UnsupportedOperationException.class, () -> immutable.set(1, new Object()));
        assertThrows(IllegalStateException.class, () -> Stream.repeat(value, Integer.MAX_VALUE).toImmutableList());

        final ArrayList<Object> target = new ArrayList<>();
        assertSame(target, Stream.repeat(value, 4096).toCollection(() -> target));
        assertSame(value, target.getLast());
        assertEquals(target, Stream.repeat(value, 4096).toCollection(CopyOnWriteArrayList::new));
        assertEquals(1, Stream.repeat(value, 12).toCollection(IdentityHashSet::new).size());
        assertEquals(12, LongStream.repeat(1024, 12).boxed().toCollection(IdentityHashSet::new).size());
        final Multiset<Long> identities = LongStream.repeat(1024, 12).boxed().rotated(3).toMultiset(() -> new Multiset<>(IdentityHashMap.class));
        assertEquals(12, identities.elementSet().size());
        final var boxed = LongStream.repeat(1024, 2).boxed().toImmutableList();
        assertNotSame(boxed.getFirst(), boxed.getLast());
    }

    @Test
    void repeatedCollectorsKeepUserCallbacksAndStopAtTheFailingInsertion() {
        final AtomicInteger hashes = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final RuntimeException failure = new IllegalStateException();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                if (hashes.incrementAndGet() == 3) {
                    throw failure;
                }
                return 1;
            }
        };
        final Stream<Object> source = Stream.repeat(key, 8).onClose(closes::incrementAndGet);
        final ObjIteratorEx<Object> cursor = source.iteratorEx();
        assertSame(failure, assertThrows(IllegalStateException.class, source::toSet));
        assertEquals(5, cursor.remainingForCount());
        assertEquals(1, closes.get());

        final AtomicInteger additions = new AtomicInteger();
        final HashSet<Integer> destination = new HashSet<>() {
            @Override
            public boolean add(final Integer element) {
                additions.incrementAndGet();
                return super.add(element);
            }
        };
        assertSame(destination, Stream.repeat(7, 20).rotated(3).toCollection(() -> destination));
        assertEquals(20, additions.get());
    }
}
