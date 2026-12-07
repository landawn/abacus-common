package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;

/**
 * Tests for the deep review of 2026-11-30, group G22 (AbstractIntStream, IteratorIntStream).
 */
public class DeepReview20261130G22Test extends TestBase {

    /**
     * An iterator over 0, 1, ..., size - 1 whose nextInt() fails once, the first time it is asked for the
     * element {@code failAt}, without consuming it.
     */
    private static IntIterator failingOnce(final int size, final int failAt) {
        return new IntIterator() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public int nextInt() {
                if (cursor >= size) {
                    throw new NoSuchElementException();
                }

                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return cursor++;
            }
        };
    }

    // G22-1: a failed bulk drain of the first round of cycled(rounds) must not lose the elements it had read but not emitted.

    @Test
    public void testCycledRounds_toArrayRetryAfterFailedDrainKeepsFirstRound() {
        try (IntStream stream = IntStream.of(failingOnce(5, 2)).cycled(3)) {
            final IntIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);

            assertArrayEquals(new int[] { 0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1, 2, 3, 4 }, iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_countRetryAfterFailedDrainAndPartialConsumption() {
        try (IntStream stream = IntStream.of(failingOnce(5, 3)).cycled(3)) {
            final IntIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextInt());
            assertThrows(IllegalStateException.class, iter::count);

            // 1 of the 15 elements has been taken; the failed count() had read 1 and 2 without emitting them.
            assertEquals(14, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_elementWiseTraversalAfterFailedDrain() {
        try (IntStream stream = IntStream.of(failingOnce(4, 2)).cycled(2)) {
            final IntIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextInt());
            assertThrows(IllegalStateException.class, iter::toList);

            // The element 1 was read by the failed toList(): it must still be the next element of the first round.
            final int[] rest = new int[7];
            int n = 0;

            while (iter.hasNext()) {
                rest[n++] = iter.nextInt();
            }

            assertEquals(7, n);
            assertArrayEquals(new int[] { 1, 2, 3, 0, 1, 2, 3 }, rest);
        }
    }

    @Test
    public void testCycledRounds_advanceAndBulkAfterFailedDrain() {
        try (IntStream stream = IntStream.of(failingOnce(4, 3)).cycled(3)) {
            final IntIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::count);

            iter.advance(2);
            assertTrue(iter.hasNext());
            assertArrayEquals(new int[] { 2, 3, 0, 1, 2, 3, 0, 1, 2, 3 }, iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_twoFailedDrainsInARow() {
        final IntIterator source = new IntIterator() {
            private int cursor = 0;
            private int failures = 0;

            @Override
            public boolean hasNext() {
                return cursor < 6;
            }

            @Override
            public int nextInt() {
                // Fails once before the element 2 and once before the element 4.
                if ((cursor == 2 && failures == 0) || (cursor == 4 && failures == 1)) {
                    failures++;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return cursor++;
            }
        };

        try (IntStream stream = IntStream.of(source).cycled(2)) {
            final IntIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);
            assertThrows(IllegalStateException.class, iter::toArray);
            assertArrayEquals(new int[] { 0, 1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5 }, iter.toArray());
        }
    }

    @Test
    public void testCycledRounds_bulkOperationsWithoutFailure() {
        assertArrayEquals(new int[] { 1, 2, 3, 1, 2, 3 }, IntStream.of(IntIterator.of(1, 2, 3)).cycled(2).toArray());
        assertEquals(9, IntStream.of(IntIterator.of(1, 2, 3)).cycled(3).count());
        assertArrayEquals(new int[] { 3, 1, 2, 3 }, IntStream.of(IntIterator.of(1, 2, 3)).cycled(2).skip(2).toArray());
        assertEquals(0, IntStream.of(IntIterator.of(new int[0])).cycled(4).count());
    }

    // G22-2: the scan loops of flatmap/flatmapToObj/distinct/top read a stop flag that is visible to the scanning thread
    // when the stream is closed from another thread.

    /**
     * An endless source of the value 1. It counts its pulls, signals once a scan is well under way, and can be
     * ended by the test's cleanup so that a scan which missed the close does not spin forever.
     */
    private static final class EndlessOnes extends IntIterator {
        private final AtomicLong pulls = new AtomicLong();
        private final CountDownLatch scanning = new CountDownLatch(1);
        private volatile boolean ended = false;

        @Override
        public boolean hasNext() {
            return !ended;
        }

        @Override
        public int nextInt() {
            if (pulls.incrementAndGet() == 1000) {
                scanning.countDown();
            }

            return 1;
        }
    }

    private static void assertScanStopsOnCloseFromAnotherThread(final Function<EndlessOnes, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> pipeline,
            final int elementsToTakeFirst) throws InterruptedException {
        final EndlessOnes source = new EndlessOnes();
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = pipeline.apply(source);

        try {
            final Iterator<?> iter = (Iterator<?>) stream.iterator();

            for (int i = 0; i < elementsToTakeFirst; i++) {
                assertTrue(iter.hasNext());
                iter.next();
            }

            final AtomicReference<Object> outcome = new AtomicReference<>();
            final Thread scanner = new Thread(() -> {
                try {
                    outcome.set(iter.hasNext()); // scans the endless source without finding anything to emit
                } catch (final Throwable e) {
                    outcome.set(e);
                }
            });
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(source.scanning.await(30, TimeUnit.SECONDS), "the scan did not start");

            stream.close();
            scanner.join(30_000);

            assertFalse(scanner.isAlive(), "the scanning hasNext() did not notice the close");
            assertEquals(Boolean.FALSE, outcome.get());

            final long pullsWhenStopped = source.pulls.get();
            assertFalse(iter.hasNext());
            assertEquals(pullsWhenStopped, source.pulls.get(), "the source was read again after the close");
        } finally {
            source.ended = true;
            stream.close();
        }
    }

    @Test
    public void testFlatmap_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(source -> IntStream.of(source).flatmap(x -> Collections.<Integer> emptyList()), 0);
    }

    @Test
    public void testFlatmapToObj_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(source -> IntStream.of(source).flatmapToObj(x -> Collections.<String> emptyList()), 0);
    }

    @Test
    public void testDistinct_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        // The first 1 is emitted; every later element is a duplicate that is skipped without emitting.
        assertScanStopsOnCloseFromAnotherThread(source -> IntStream.of(source).distinct(), 1);
        assertScanStopsOnCloseFromAnotherThread(source -> new IteratorIntStream(source, true, null).distinct(), 1);
    }

    @Test
    public void testTop_loadStopsOnCloseFromAnotherThread() throws InterruptedException {
        // top(..) reads the whole source before it emits anything: natural-order heap, comparator heap, sorted tail.
        assertScanStopsOnCloseFromAnotherThread(source -> IntStream.of(source).top(3), 0);
        assertScanStopsOnCloseFromAnotherThread(source -> IntStream.of(source).top(3, Comparator.reverseOrder()), 0);
        assertScanStopsOnCloseFromAnotherThread(source -> new IteratorIntStream(source, true, null).top(3), 0);
    }

    @Test
    public void testScanStages_closeOnTheSameThreadStillStopsThem() {
        final List<Function<IntStream, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> stages = new ArrayList<>();
        stages.add(s -> s.flatmap(x -> x == 1 ? Collections.singletonList(x) : Collections.<Integer> emptyList()));
        stages.add(s -> s.flatMapArray(x -> x == 1 ? new int[] { x } : N.EMPTY_INT_ARRAY));
        stages.add(s -> s.flatmapToObj(x -> x == 1 ? Collections.singletonList("a") : Collections.<String> emptyList()));
        stages.add(s -> s.flatMapArrayToObj(x -> x == 1 ? new String[] { "a" } : N.EMPTY_STRING_ARRAY));
        stages.add(s -> s.mapMulti((x, consumer) -> {
            if (x == 1) {
                consumer.accept(x);
            }
        }));
        stages.add(s -> s.map(x -> 7).distinct());

        for (int i = 0; i < stages.size(); i++) {
            final AtomicInteger pulls = new AtomicInteger();
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = stages.get(i).apply(IntStream.of(1, 2, 3, 4, 5).onEach(x -> pulls.incrementAndGet()));
            final Iterator<?> iter = (Iterator<?>) stream.iterator();

            assertTrue(iter.hasNext(), "stage " + i);
            iter.next();
            assertEquals(1, pulls.get(), "stage " + i);

            stream.close();

            assertFalse(iter.hasNext(), "stage " + i);
            assertEquals(1, pulls.get(), "stage " + i);
        }
    }

    @Test
    public void testScanStages_resultsUnchanged() {
        assertArrayEquals(new int[] { 2, -2, 5, -5 },
                IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).flatmap(x -> x % 3 == 2 ? Arrays.asList(x, -x) : null).toArray());
        assertArrayEquals(new int[] { 2, -2, 5, -5 },
                IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).flatMapArray(x -> x % 3 == 2 ? new int[] { x, -x } : N.EMPTY_INT_ARRAY).toArray());
        assertEquals(Arrays.asList("2", "5"),
                IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).flatmapToObj(x -> x % 3 == 2 ? Arrays.asList(String.valueOf(x)) : null).toList());
        assertEquals(Arrays.asList("2", "5"),
                IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).flatMapArrayToObj(x -> x % 3 == 2 ? new String[] { String.valueOf(x) } : null).toList());
        assertArrayEquals(new int[] { 2, 2, 4, 4 }, IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).mapMulti((x, consumer) -> {
            if ((x & 1) == 0) {
                consumer.accept(x);
                consumer.accept(x);
            }
        }).toArray());
        assertArrayEquals(new int[] { 3, 1, 2 }, IntStream.of(IntIterator.of(3, 1, 3, 2, 1, 2, 3)).distinct().toArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.of(IntIterator.of(3, 1, 3, 2, 1, 2, 3)).sorted().distinct().toArray());
        assertArrayEquals(new int[] { 7, 8, 9 }, IntStream.of(IntIterator.of(5, 2, 8, 1, 9, 3, 7)).top(3).sorted().toArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.of(IntIterator.of(5, 2, 8, 1, 9, 3, 7)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(new int[] { 7, 8, 9 }, IntStream.of(IntIterator.of(5, 2, 8, 1, 9, 3, 7)).sorted().top(3).toArray());
    }

    /** n copies of value. */
    private static int[] repeat(final int value, final int n) {
        final int[] a = new int[n];
        Arrays.fill(a, value);
        return a;
    }

    @Test
    public void testScanStages_longFruitlessScansAcrossCheckBatches() {
        // The close check runs once per 1024 consecutive pulls that emit nothing: cover scans that end before, exactly at
        // and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final int[] source = N.concat(new int[] { 1 }, repeat(1, run), new int[] { 2 }, repeat(2, run), new int[] { 3 }, repeat(1, run));

            assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.of(IntIterator.of(source)).distinct().toArray(), "distinct, run " + run);
            assertArrayEquals(new int[] { 1, 2, 3 }, new IteratorIntStream(IntIterator.of(source), false, null).map(x -> x).distinct().toArray(),
                    "distinct after map, run " + run);

            final int[] sorted = N.concat(repeat(1, run + 1), repeat(2, run + 1), new int[] { 3 });
            assertArrayEquals(new int[] { 1, 2, 3 }, new IteratorIntStream(IntIterator.of(sorted), true, null).distinct().toArray(),
                    "sorted distinct, run " + run);

            // only the elements 2 and 3 map to something
            final int[] sparse = N.concat(repeat(1, run), new int[] { 2 }, repeat(1, run), new int[] { 3 }, repeat(1, run));
            assertArrayEquals(new int[] { 2, -2, 3, -3 },
                    IntStream.of(IntIterator.of(sparse))
                            .flatmap(x -> x == 1 ? (run % 2 == 0 ? null : Collections.<Integer> emptyList()) : Arrays.asList(x, -x))
                            .toArray(),
                    "flatmap, run " + run);
            assertEquals(Arrays.asList("2", "3"),
                    IntStream.of(IntIterator.of(sparse))
                            .flatmapToObj(x -> x == 1 ? Collections.<String> emptyList() : Arrays.asList(String.valueOf(x)))
                            .toList(),
                    "flatmapToObj, run " + run);
            assertEquals(3, IntStream.of(IntIterator.of(source)).distinct().count(), "distinct count, run " + run);
        }
    }

    @Test
    public void testDistinct_sourceEndsExactlyAtACheckBatch() {
        for (final int duplicates : new int[] { 1023, 1024, 1025, 2048 }) {
            final IntIteratorEx iter = IntStream.of(IntIterator.of(repeat(7, duplicates + 1))).distinct().iteratorEx();

            assertTrue(iter.hasNext());
            assertEquals(7, iter.nextInt());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }
    }

    @Test
    public void testTop_moreElementsThanACheckBatch() {
        final int n = 5000;
        final int[] values = new int[n];

        for (int i = 0; i < n; i++) {
            values[i] = (i * 7919) % n; // a permutation of 0 .. n - 1 (7919 is prime and does not divide n)
        }

        assertArrayEquals(new int[] { n - 3, n - 2, n - 1 }, IntStream.of(IntIterator.of(values)).top(3).sorted().toArray());
        assertArrayEquals(new int[] { 0, 1, 2 }, IntStream.of(IntIterator.of(values)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(new int[] { n - 3, n - 2, n - 1 }, IntStream.of(IntIterator.of(values)).sorted().top(3).toArray());
        assertEquals(n, IntStream.of(IntIterator.of(values)).top(n + 10).count());
    }

    // ---- deep review 2026-11-30 G22 (stop-flag standard): mapMulti (ported from g31, AbstractDoubleStream.mapMulti) ----

    /**
     * Yields 1 {@code limit} times. Deliberately free of calls, locks and volatile accesses: any of them inside the scan
     * loop of the stage under test would keep the JIT from hoisting the stage's plain stop-flag read, which is the very
     * condition the cross-thread mapMulti test is about.
     */
    private static final class PlainOnes extends IntIteratorEx {
        private final long limit;
        private long pulled = 0;

        PlainOnes(final long limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            return pulled < limit;
        }

        @Override
        public int nextInt() {
            pulled++;
            return 1;
        }
    }

    @Test
    public void testMapMulti_scanStopsOnCloseFromAnotherThread() throws InterruptedException {
        final Function<IntIteratorEx, IntStream> stage = source -> new IteratorIntStream(source).mapMulti((x, consumer) -> {
            // emits nothing
        });

        // The same source class and the same stage code first run over finite sources, so the scan loop is compiled (and
        // its call sites are monomorphic) before the endless run: that is the state in which the base lost the close.
        for (int i = 0; i < 300; i++) {
            try (IntStream warm = stage.apply(new PlainOnes(20_000))) {
                assertFalse(warm.iteratorEx().hasNext());
            }
        }

        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Object> outcome = new AtomicReference<>();
        final IntStream stream = stage.apply(new PlainOnes(Long.MAX_VALUE));
        final IntIteratorEx iter = stream.iteratorEx();

        final Thread scanner = new Thread(() -> {
            started.countDown();

            try {
                outcome.set(iter.hasNext());
            } catch (final Throwable e) {
                outcome.set(e);
            } finally {
                done.countDown();
            }
        }, "G22-mapMulti-scanner");
        scanner.setDaemon(true);
        scanner.start();

        try {
            assertTrue(started.await(60, TimeUnit.SECONDS), "the scanner thread never started");
            // Lets the scanner get into its loop before the close. The source cannot signal that itself (see PlainOnes);
            // this pause only makes the old defect reproducible - the assertions below hold for any timing.
            Thread.sleep(300);

            stream.close();

            assertTrue(done.await(20, TimeUnit.SECONDS), "the scan kept pulling the source after close() from another thread");
            assertEquals(Boolean.FALSE, outcome.get(), "a closed stage reports no further element");
        } finally {
            stream.close();
        }
    }

    @Test
    public void testMapMulti_longFruitlessScansAcrossCheckBatches() {
        // The close request is looked for once per 4096 consecutive pulls that emit nothing: cover scans that end before,
        // exactly at and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 4094, 4095, 4096, 4097, 8191, 8192, 8193, 20000 }) {
            final int[] sparse = N.concat(repeat(1, run), new int[] { 2 }, repeat(1, run), new int[] { 3 }, repeat(1, run));
            final AtomicInteger mapperCalls = new AtomicInteger();

            assertArrayEquals(new int[] { 2, -2, 3, -3 }, IntStream.of(IntIterator.of(sparse)).mapMulti((x, consumer) -> {
                mapperCalls.incrementAndGet();

                if (x != 1) {
                    consumer.accept(x);
                    consumer.accept(-x);
                }
            }).toArray(), "mapMulti, run " + run);
            assertEquals(sparse.length, mapperCalls.get(), "mapMulti mapper calls, run " + run);

            // nothing to emit at all: the scan runs to the end of the source and reports it once
            final IntIteratorEx iter = IntStream.of(IntIterator.of(repeat(1, run))).mapMulti((x, consumer) -> {
                // emits nothing
            }).iteratorEx();

            assertFalse(iter.hasNext(), "mapMulti without output, run " + run);
            assertFalse(iter.hasNext(), "mapMulti without output, run " + run);
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }
    }

    @Test
    public void testMapMulti_closeOnTheSameThreadAndFromTheMapperStopsTheScan() {
        // close() between two elements: the stage reports the end and reads nothing more from the source
        final AtomicInteger pulls = new AtomicInteger();
        final IntStream multi = IntStream.of(IntIterator.of(3, 1, 3, 2)).onEach(x -> pulls.incrementAndGet()).mapMulti((x, consumer) -> {
            consumer.accept(x);
            consumer.accept(x);
        });
        final IntIteratorEx multiIter = multi.iteratorEx();

        assertEquals(3, multiIter.nextInt());
        multi.close();
        assertFalse(multiIter.hasNext());
        assertThrows(NoSuchElementException.class, multiIter::nextInt);
        assertEquals(1, pulls.get());

        // a mapper that closes the stream in the middle of a fruitless scan: no further element is pulled
        final AtomicInteger scanned = new AtomicInteger();
        final IntStream[] holder = new IntStream[1];
        holder[0] = IntStream.of(IntIterator.of(repeat(1, 10_000))).mapMulti((x, consumer) -> {
            if (scanned.incrementAndGet() == 5000) {
                holder[0].close();
            }
        });

        assertFalse(holder[0].iteratorEx().hasNext());
        assertEquals(5000, scanned.get());
    }

    // ---- Sibling hints S13 / S14 (ported from g27, IteratorLongStream / AbstractLongStream) ---------------------------

    /**
     * A source whose hasNext() runs {@code onReach} once, when the cursor is at {@code triggerAt}, and then answers
     * normally. It counts the elements that are read after the trigger ran.
     */
    private static final class TriggerSource extends IntIterator {
        private final int[] values;
        private final int triggerAt;
        private Runnable onReach;
        private int cursor = 0;
        private boolean triggered = false;
        private int readsAfterTrigger = 0;

        TriggerSource(final int triggerAt, final int... values) {
            this.values = values;
            this.triggerAt = triggerAt;
        }

        @Override
        public boolean hasNext() {
            if (cursor == triggerAt && !triggered) {
                triggered = true;
                onReach.run();
            }

            return cursor < values.length;
        }

        @Override
        public int nextInt() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            if (triggered) {
                readsAfterTrigger++;
            }

            return values[cursor++];
        }
    }

    private static int[] drain(final IntIterator iter) {
        final List<Integer> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.nextInt());
        }

        return result.stream().mapToInt(Integer::intValue).toArray();
    }

    private static <T> List<T> drainAll(final Iterator<T> iter) {
        final List<T> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        return result;
    }

    // S14(a): nothing is read from the source after an upstream hasNext() closed the stream

    @Test
    public void testFlatMapArray_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final IntStream stream = IntStream.of(source).flatMapArray(value -> {
            mapperCalls.incrementAndGet();
            return new int[] { value, -value };
        });
        source.onReach = stream::close;

        assertArrayEquals(new int[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    @Test
    public void testFlatmap_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final IntStream stream = IntStream.of(source).flatmap(value -> Arrays.asList(value, -value));
        source.onReach = stream::close;

        assertArrayEquals(new int[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatmapToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final Stream<String> stream = IntStream.of(source).flatmapToObj(value -> Arrays.asList("a" + value, "b" + value));
        source.onReach = stream::close;

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), drainAll(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatMapArrayToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final Stream<String> stream = IntStream.of(source).flatMapArrayToObj(value -> {
            mapperCalls.incrementAndGet();
            return new String[] { "a" + value, "b" + value };
        });
        source.onReach = stream::close;

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), drainAll(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    @Test
    public void testMapMulti_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final IntStream stream = IntStream.of(source).mapMulti((value, consumer) -> {
            mapperCalls.incrementAndGet();
            consumer.accept(value);
            consumer.accept(-value);
        });
        source.onReach = stream::close;

        assertArrayEquals(new int[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    // S14(b): the mapped collection's isEmpty() / iterator() may close the stream

    /** A two-element list whose isEmpty() (or iterator(), when {@code closeInIterator}) runs {@code action} first. */
    private static final class TriggerList<T> extends AbstractList<T> {
        private final T element;
        private final boolean closeInIterator;
        private Runnable action;
        private int iteratorCalls = 0;
        private int hasNextCalls = 0;

        TriggerList(final T element, final boolean closeInIterator) {
            this.element = element;
            this.closeInIterator = closeInIterator;
        }

        @Override
        public boolean isEmpty() {
            if (!closeInIterator) {
                action.run();
            }

            return false;
        }

        @Override
        public Iterator<T> iterator() {
            iteratorCalls++;

            if (closeInIterator) {
                action.run();
            }

            final Iterator<T> iter = super.iterator();

            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    hasNextCalls++;
                    return iter.hasNext();
                }

                @Override
                public T next() {
                    return iter.next();
                }
            };
        }

        @Override
        public T get(final int index) {
            return element;
        }

        @Override
        public int size() {
            return 2;
        }
    }

    @Test
    public void testFlatmap_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<Integer> mapped = new TriggerList<>(5, false);
        final IntStream stream = IntStream.of(IntIterator.of(1, 2, 3)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new int[0], drain(stream.iteratorEx()));
        assertEquals(0, mapped.iteratorCalls); // the iterator of the collection is not obtained after the close
    }

    @Test
    public void testFlatmap_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<Integer> mapped = new TriggerList<>(5, true);
        final IntStream stream = IntStream.of(IntIterator.of(1, 2, 3)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new int[0], drain(stream.iteratorEx()));
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls); // the iterator obtained while closing is not polled
    }

    @Test
    public void testFlatmapToObj_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", false);
        final Stream<String> stream = IntStream.of(IntIterator.of(1, 2, 3)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);
    }

    @Test
    public void testFlatmapToObj_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", true);
        final Stream<String> stream = IntStream.of(IntIterator.of(1, 2, 3)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);
    }

    // S13: appendIfEmpty

    @Test
    public void testAppendIfEmpty_supplierNotInvokedWhenTheEmptinessProbeClosedTheStream() {
        final TriggerSource source = new TriggerSource(0);
        final AtomicInteger supplierCalls = new AtomicInteger();
        final IntStream stream = IntStream.of(source).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return IntStream.of(9);
        });
        source.onReach = stream::close;

        final IntIteratorEx iter = stream.iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(0, supplierCalls.get());
        assertThrows(NoSuchElementException.class, iter::nextInt);
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testAppendIfEmpty_upstreamCallbackReentersDuringTheEmptinessProbe() {
        final AtomicReference<IntIterator> downstream = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbackCloses = new AtomicInteger();
        final AtomicBoolean reentered = new AtomicBoolean();

        final IntIterator source = new IntIterator() {
            @Override
            public boolean hasNext() {
                if (reentered.compareAndSet(false, true)) {
                    assertTrue(downstream.get().hasNext()); // re-enters the iterator of the appendIfEmpty stream
                }

                return false;
            }

            @Override
            public int nextInt() {
                throw new NoSuchElementException();
            }
        };

        final IntStream stream = IntStream.of(source).appendIfEmpty(() -> {
            final int call = supplierCalls.incrementAndGet();
            return IntStream.of(100 + call).onClose(fallbackCloses::incrementAndGet);
        });

        downstream.set(stream.iteratorEx());

        assertArrayEquals(new int[] { 101 }, drain(downstream.get()));
        assertEquals(1, supplierCalls.get());

        stream.close();

        assertEquals(1, fallbackCloses.get()); // every supplied fallback is closed
    }

    @Test
    public void testAppendIfEmpty_regularPaths() {
        final AtomicInteger supplierCalls = new AtomicInteger();

        assertArrayEquals(new int[] { 1, 2 }, IntStream.of(IntIterator.of(1, 2)).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return IntStream.of(9);
        }).toArray());
        assertEquals(0, supplierCalls.get());

        final AtomicInteger fallbackCloses = new AtomicInteger();

        assertArrayEquals(new int[] { 9 }, IntStream.of(IntIterator.empty()).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return IntStream.of(9).onClose(fallbackCloses::incrementAndGet);
        }).toArray());
        assertEquals(1, supplierCalls.get());
        assertEquals(1, fallbackCloses.get());

        assertEquals(0, IntStream.of(IntIterator.empty()).appendIfEmpty(() -> null).count());
        assertEquals(3, IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.of(4, 5, 6)).skip(0).count());
        assertArrayEquals(new int[] { 6 }, IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.of(4, 5, 6)).skip(2).toArray());

        // the supplier's failure is cached and rethrown; the supplier runs once
        final AtomicInteger failingCalls = new AtomicInteger();
        final IntStream failing = IntStream.of(IntIterator.empty()).appendIfEmpty(() -> {
            failingCalls.incrementAndGet();
            throw new IllegalArgumentException("boom");
        });
        final IntIteratorEx iter = failing.iteratorEx();

        assertSame(assertThrows(IllegalArgumentException.class, iter::hasNext), assertThrows(IllegalArgumentException.class, iter::hasNext));
        assertEquals(1, failingCalls.get());
        failing.close();

        // closed before the first traversal call: neither the source nor the supplier is asked
        final TriggerSource untouched = new TriggerSource(0, 1, 2);
        untouched.onReach = () -> {
            throw new AssertionError("source polled after close");
        };
        final IntStream closedEarly = IntStream.of(untouched).appendIfEmpty(() -> {
            throw new AssertionError("supplier asked after close");
        });
        final IntIteratorEx closedIter = closedEarly.iteratorEx();
        closedEarly.close();

        assertFalse(closedIter.hasNext());
    }

    // ---- Sibling hint S19 (ported from g35, AbstractFloatStream): intersection ----------------------------------------

    /** An array source with a bulk advance() that counts element reads and advance calls. */
    private static final class CountingSource extends IntIteratorEx {
        private final int[] a;
        private int cursor = 0;
        private int nextCalls = 0;
        private int advanceCalls = 0;

        CountingSource(final int[] a) {
            this.a = a;
        }

        @Override
        public boolean hasNext() {
            return cursor < a.length;
        }

        @Override
        public int nextInt() {
            if (cursor >= a.length) {
                throw new NoSuchElementException();
            }

            nextCalls++;
            return a[cursor++];
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n <= 0) {
                return;
            }

            advanceCalls++;
            cursor = n < a.length - cursor ? cursor + (int) n : a.length;
        }
    }

    private static int[] oneTo(final int n) {
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = i + 1;
        }

        return a;
    }

    @Test
    public void testIntersection_restOfSourceIsSkippedInBulkAfterLastMatch() {
        final CountingSource source = new CountingSource(oneTo(1000));

        assertArrayEquals(new int[] { 2, 5 }, IntStream.of(source).intersection(Arrays.asList(5, 2)).toArray());
        assertEquals(5, source.nextCalls); // 1..5 are read one by one, the other 995 elements are not
        assertEquals(1, source.advanceCalls);
        assertFalse(source.hasNext()); // the source is still consumed completely
    }

    @Test
    public void testIntersection_nothingToMatch_sourceIsSkippedInBulk() {
        for (final List<?> c : Arrays.asList(Collections.emptyList(), Arrays.asList("a", 1L, 2d, null))) {
            final CountingSource source = new CountingSource(oneTo(1000));

            assertEquals(0, IntStream.of(source).intersection(c).count());
            assertEquals(0, source.nextCalls);
            assertEquals(1, source.advanceCalls);
            assertFalse(source.hasNext());
        }

        final CountingSource source = new CountingSource(oneTo(1000));
        assertArrayEquals(new int[0], IntStream.of(source).intersection(null).toArray());
        assertEquals(0, source.nextCalls);
        assertFalse(source.hasNext());
    }

    @Test
    public void testIntersection_upstreamCallbacksStillRunForRestOfSource() {
        final IntList seenByArrayStream = new IntList();
        assertArrayEquals(new int[] { 1, 2 }, IntStream.of(1, 2, 3, 4, 5).onEach(seenByArrayStream::add).intersection(Arrays.asList(2, 1)).toArray());
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, seenByArrayStream.toArray());

        final IntList seenByIteratorStream = new IntList();
        final AtomicInteger mapped = new AtomicInteger();
        final int[] fromIterator = IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).onEach(seenByIteratorStream::add).map(x -> {
            mapped.incrementAndGet();
            return x;
        }).skip(1).intersection(Arrays.asList(2)).toArray();

        assertArrayEquals(new int[] { 2 }, fromIterator);
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, seenByIteratorStream.toArray());
        assertEquals(5, mapped.get());

        final IntList seenWithEmptyCollection = new IntList();
        assertEquals(0, IntStream.of(1, 2, 3).onEach(seenWithEmptyCollection::add).intersection(new ArrayList<>()).count());
        assertArrayEquals(new int[] { 1, 2, 3 }, seenWithEmptyCollection.toArray());
    }

    @Test
    public void testIntersection_staysLazyAfterLastMatch() {
        final IntList seen = new IntList();

        try (IntStream stream = IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).onEach(seen::add).intersection(Arrays.asList(2))) {
            final IntIteratorEx iter = stream.iteratorEx();

            assertTrue(iter.hasNext());
            assertTrue(iter.hasNext());
            assertEquals(2, iter.nextInt());
            assertArrayEquals(new int[] { 1, 2 }, seen.toArray());

            assertFalse(iter.hasNext());
            assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, seen.toArray());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }

        final IntList seenBeforeLimit = new IntList();
        assertArrayEquals(new int[] { 1 }, IntStream.of(1, 2, 3, 4, 5).onEach(seenBeforeLimit::add).intersection(Arrays.asList(1)).limit(1).toArray());
        assertArrayEquals(new int[] { 1 }, seenBeforeLimit.toArray());
    }

    @Test
    public void testIntersection_results() {
        final int[] a = { 3, 0, 1, 0, -4, 3, 1, 3, -4, 7 };
        final List<Integer> list = Arrays.asList(3, 3, 0, -4, 9, null, 1);
        final int[] expected = { 3, 0, 1, -4, 3 };

        assertArrayEquals(expected, IntStream.of(a).intersection(list).toArray());
        assertArrayEquals(expected, IntStream.of(IntIterator.of(a)).intersection(list).toArray());
        assertArrayEquals(expected, IntStream.of(a).filter(x -> true).intersection(new Multiset<>(Arrays.asList(3, 3, 0, -4, 9, 1))).toArray());
        assertEquals(expected.length, IntStream.of(a).intersection(list).count());
        assertArrayEquals(new int[] { -4, 3 }, IntStream.of(a).intersection(list).skip(3).toArray());
        assertArrayEquals(new int[] { -4, 0, 1, 3, 3 }, IntStream.of(a).sorted().intersection(list).toArray());
        assertArrayEquals(new int[] { 7 }, IntStream.of(a).intersection(Arrays.asList(7)).toArray()); // the last element is the last match
        assertArrayEquals(new int[] { 7 }, IntStream.of(IntIterator.of(a)).intersection(Arrays.asList(7, 7, 7)).toArray());
    }

    // ---- Sibling hint S18 (ported from g35, IteratorFloatStream): bulk count()/toList() of filter and takeWhile -------

    @Test
    public void testFilter_bulkTerminalsMatchElementWiseTraversal() {
        final int[] a = { 5, 1, 7, 2, -3, 9, 0, 4, 8, 0 };
        final int[] expected = { 5, 7, 9, 4, 8 };

        assertEquals(5, IntStream.of(IntIterator.of(a)).filter(x -> x > 3).count());
        assertArrayEquals(expected, IntStream.of(IntIterator.of(a)).filter(x -> x > 3).toArray());
        assertArrayEquals(expected, IntStream.of(a).map(x -> x).filter(x -> x > 3).toIntList().toArray());
        assertEquals(Arrays.asList(5, 7, 9, 4, 8), IntStream.of(a).onEach(x -> {
        }).filter(x -> x > 3).toList());
        assertEquals(0, IntStream.of(IntIterator.of(a)).filter(x -> x > 100).count());
        assertArrayEquals(new int[0], IntStream.of(IntIterator.of(a)).filter(x -> x > 100).toArray());
        assertEquals(0, IntStream.of(IntIterator.empty()).filter(x -> true).count());
        assertArrayEquals(new int[] { 4, 5, 7, 8, 9 }, IntStream.of(a).sorted().filter(x -> x > 3 && x < 100).toArray());
        assertArrayEquals(new int[] { 9, 4 }, IntStream.of(IntIterator.of(a)).filter(x -> x > 3).skip(2).limit(2).toArray());

        for (int mode = 0; mode < 3; mode++) {
            try (IntStream stream = IntStream.of(IntIterator.of(a)).filter(x -> x > 3)) {
                final IntIteratorEx iter = stream.iteratorEx();

                assertEquals(5, iter.nextInt());
                assertTrue(iter.hasNext()); // 7 is buffered now

                if (mode == 0) {
                    assertEquals(4, iter.count());
                    assertEquals(0, iter.count());
                } else if (mode == 1) {
                    assertArrayEquals(new int[] { 7, 9, 4, 8 }, iter.toArray());
                    assertArrayEquals(new int[0], iter.toArray());
                } else {
                    assertArrayEquals(new int[] { 7, 9, 4, 8 }, iter.toList().toArray());
                    assertEquals(0, iter.toList().size());
                }

                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextInt);
            }
        }
    }

    @Test
    public void testFilter_bulkTerminals_predicateFailureConsumesOnlyTheFailingElement() {
        final int[] a = { 5, 1, 7, 2, 9, 4, 8 };

        for (int mode = 0; mode < 2; mode++) {
            final AtomicInteger failures = new AtomicInteger();
            final IntList tested = new IntList();

            try (IntStream stream = IntStream.of(IntIterator.of(a)).filter(x -> {
                tested.add(x);

                if (x == 2 && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed");
                }

                return x > 3;
            })) {
                final IntIteratorEx iter = stream.iteratorEx();

                if (mode == 0) {
                    assertThrows(IllegalStateException.class, iter::count);
                } else {
                    assertThrows(IllegalStateException.class, iter::toArray);
                }

                assertArrayEquals(new int[] { 5, 1, 7, 2 }, tested.toArray());
                assertArrayEquals(new int[] { 9, 4, 8 }, iter.toArray());
                assertArrayEquals(new int[] { 5, 1, 7, 2, 9, 4, 8 }, tested.toArray());
            }
        }

        final AtomicInteger closed = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> IntStream.of(IntIterator.of(a)).onClose(closed::incrementAndGet).filter(x -> {
            throw new IllegalStateException("predicate failed");
        }).count());
        assertEquals(1, closed.get());
    }

    @Test
    public void testTakeWhile_bulkTerminalsMatchElementWiseTraversal() {
        final int[] a = { 1, 2, 3, 9, 4, 5 };
        final int[] expected = { 1, 2, 3 };

        assertEquals(3, IntStream.of(IntIterator.of(a)).takeWhile(x -> x < 9).count());
        assertArrayEquals(expected, IntStream.of(IntIterator.of(a)).takeWhile(x -> x < 9).toArray());
        assertArrayEquals(expected, IntStream.of(a).map(x -> x).takeWhile(x -> x < 9).toIntList().toArray());
        assertEquals(6, IntStream.of(IntIterator.of(a)).takeWhile(x -> true).count());
        assertArrayEquals(a, IntStream.of(IntIterator.of(a)).takeWhile(x -> true).toArray());
        assertEquals(0, IntStream.of(IntIterator.of(a)).takeWhile(x -> false).count());
        assertArrayEquals(new int[0], IntStream.of(IntIterator.of(a)).takeWhile(x -> false).toArray());
        assertEquals(0, IntStream.of(IntIterator.empty()).takeWhile(x -> true).count());
        assertArrayEquals(new int[] { 3 }, IntStream.of(IntIterator.of(a)).takeWhile(x -> x < 9).skip(2).toArray());

        for (int mode = 0; mode < 3; mode++) {
            final IntList read = new IntList();
            final IntList tested = new IntList();

            try (IntStream stream = IntStream.of(IntIterator.of(a)).onEach(read::add).takeWhile(x -> {
                tested.add(x);
                return x < 9;
            })) {
                final IntIteratorEx iter = stream.iteratorEx();

                assertEquals(1, iter.nextInt());
                assertTrue(iter.hasNext()); // 2 is buffered now

                if (mode == 0) {
                    assertEquals(2, iter.count());
                    assertEquals(0, iter.count());
                } else if (mode == 1) {
                    assertArrayEquals(new int[] { 2, 3 }, iter.toArray());
                    assertArrayEquals(new int[0], iter.toArray());
                } else {
                    assertArrayEquals(new int[] { 2, 3 }, iter.toList().toArray());
                    assertEquals(0, iter.toList().size());
                }

                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextInt);
                // 9 ended the stage; 4 and 5 are never read or tested
                assertArrayEquals(new int[] { 1, 2, 3, 9 }, read.toArray());
                assertArrayEquals(new int[] { 1, 2, 3, 9 }, tested.toArray());
            }
        }
    }

    @Test
    public void testTakeWhile_bulkTerminals_predicateFailureConsumesOnlyTheFailingElement() {
        final int[] a = { 1, 2, 3, 4, 9, 5 };

        for (int mode = 0; mode < 2; mode++) {
            final AtomicInteger failures = new AtomicInteger();
            final IntList tested = new IntList();

            try (IntStream stream = IntStream.of(IntIterator.of(a)).takeWhile(x -> {
                tested.add(x);

                if (x == 2 && failures.getAndIncrement() == 0) {
                    throw new IllegalStateException("predicate failed");
                }

                return x < 9;
            })) {
                final IntIteratorEx iter = stream.iteratorEx();

                if (mode == 0) {
                    assertThrows(IllegalStateException.class, iter::count);
                } else {
                    assertThrows(IllegalStateException.class, iter::toArray);
                }

                assertArrayEquals(new int[] { 1, 2 }, tested.toArray());
                assertArrayEquals(new int[] { 3, 4 }, iter.toArray());
                assertArrayEquals(new int[] { 1, 2, 3, 4, 9 }, tested.toArray());
            }
        }
    }

    // ---- Sibling hint S15 (ported from g39, IteratorShortStream.asIntStream): bulk toArray()/toList() of the widening stages

    @Test
    public void testAsLongFloatDoubleStream_bulkResultsMatchTheElements() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 200; round++) {
            final int[] a = new int[rnd.nextInt(40) == 0 ? 0 : rnd.nextInt(round % 20 == 0 ? 70000 : 40)];

            for (int i = 0; i < a.length; i++) {
                a[i] = rnd.nextInt();
            }

            final long[] asLong = new long[a.length];
            final float[] asFloat = new float[a.length];
            final double[] asDouble = new double[a.length];

            for (int i = 0; i < a.length; i++) {
                asLong[i] = a[i];
                asFloat[i] = a[i];
                asDouble[i] = a[i];
            }

            // iterator source with a bulk toArray(), and a stage without one
            assertArrayEquals(asLong, new IteratorIntStream(IntIterator.of(a)).asLongStream().toArray());
            assertEquals(LongList.of(asLong.clone()), new IteratorIntStream(IntIterator.of(a)).asLongStream().toLongList());
            assertEquals(a.length, new IteratorIntStream(IntIterator.of(a)).asLongStream().count());
            assertArrayEquals(asLong, IntStream.of(a).map(x -> x).asLongStream().toArray());

            assertArrayEquals(asFloat, new IteratorIntStream(IntIterator.of(a)).asFloatStream().toArray());
            assertEquals(FloatList.of(asFloat.clone()), IntStream.of(a).filter(x -> true).asFloatStream().toFloatList());

            assertArrayEquals(asDouble, new IteratorIntStream(IntIterator.of(a)).asDoubleStream().toArray());
            assertEquals(DoubleList.of(asDouble.clone()), IntStream.of(a).onEach(x -> {
            }).asDoubleStream().toDoubleList());

            final long[] sorted = asLong.clone();
            Arrays.sort(sorted);
            assertArrayEquals(sorted, IntStream.of(IntIterator.of(a)).sorted().asLongStream().toArray());
        }
    }

    @Test
    public void testAsLongFloatDoubleStream_bulkAfterPartialIterationAndFailure() {
        final int[] a = { 5, -6, 7, Integer.MIN_VALUE, Integer.MAX_VALUE, 0 };

        final LongIteratorEx longs = new IteratorIntStream(IntIterator.of(a)).asLongStream().iteratorEx();
        assertTrue(longs.hasNext());
        assertEquals(5L, longs.nextLong());
        assertEquals(-6L, longs.nextLong()); // without hasNext()
        assertArrayEquals(new long[] { 7, Integer.MIN_VALUE, Integer.MAX_VALUE, 0 }, longs.toArray());
        assertFalse(longs.hasNext());
        assertEquals(0, longs.toArray().length);
        assertTrue(longs.toList().isEmpty());
        assertEquals(0, longs.count());
        assertThrows(NoSuchElementException.class, longs::nextLong);

        final DoubleIteratorEx doubles = IntStream.of(a).filter(v -> v != 7).asDoubleStream().iteratorEx();
        doubles.advance(2);
        assertEquals(DoubleList.of((double) Integer.MIN_VALUE, (double) Integer.MAX_VALUE, 0d), doubles.toList());
        assertFalse(doubles.hasNext());

        final FloatIteratorEx floats = IntStream.of(a).map(v -> v).asFloatStream().iteratorEx();
        assertEquals(5f, floats.nextFloat(), 0f);
        assertEquals(5, floats.count());
        assertEquals(0, floats.toArray().length);

        assertEquals(0, new IteratorIntStream(IntIterator.empty()).asDoubleStream().toArray().length);
        assertTrue(IntStream.of(1, 2).filter(v -> v > 5).asLongStream().toLongList().isEmpty());

        // sorted flag, upstream side effects and close handlers are as before
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger seen = new AtomicInteger();
        final LongStream sortedStream = IntStream.of(IntIterator.of(3, 1, 2)).sorted().asLongStream();
        assertTrue(sortedStream.isSorted());
        assertArrayEquals(new long[] { 1, 2, 3 }, sortedStream.toArray());
        assertArrayEquals(new long[] { 1, 2, 3 },
                IntStream.of(IntIterator.of(1, 2, 3)).onEach(v -> seen.incrementAndGet()).onClose(closed::incrementAndGet).asLongStream().toArray());
        assertEquals(3, seen.get());
        assertEquals(1, closed.get());

        final AtomicInteger closedOnFailure = new AtomicInteger();
        final IntStream failing = IntStream.of(IntIterator.of(1, 2, 3)).onEach(v -> {
            if (v == 2) {
                throw new IllegalStateException("boom");
            }
        }).onClose(closedOnFailure::incrementAndGet);

        assertEquals("boom", assertThrows(IllegalStateException.class, () -> failing.asDoubleStream().toArray()).getMessage());
        assertEquals(1, closedOnFailure.get());
    }
}
