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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;

/**
 * Tests for the deep review of 2026-11-30, group G27 (AbstractLongStream, IteratorLongStream).
 */
public class DeepReview20261130G27Test extends TestBase {

    /**
     * A source whose hasNext() runs {@code onReach} once, when the cursor is at {@code triggerAt}, and then answers
     * normally. It counts the elements that are read after the trigger ran.
     */
    private static final class TriggerSource extends LongIterator {
        private final long[] values;
        private final int triggerAt;
        private Runnable onReach;
        private int cursor = 0;
        private boolean triggered = false;
        private int readsAfterTrigger = 0;

        TriggerSource(final int triggerAt, final long... values) {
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
        public long nextLong() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            if (triggered) {
                readsAfterTrigger++;
            }

            return values[cursor++];
        }
    }

    /** An endless source of the same value that reports (through {@code started}) when it has been read 1000 times. */
    private static final class EndlessSource extends LongIterator {
        private final CountDownLatch started = new CountDownLatch(1);
        private long pulls = 0;

        @Override
        public boolean hasNext() {
            return true;
        }

        @Override
        public long nextLong() {
            if (++pulls == 1000) {
                started.countDown();
            }

            return 7L;
        }
    }

    private static long[] drain(final LongIterator iter) {
        final List<Long> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.nextLong());
        }

        return result.stream().mapToLong(Long::longValue).toArray();
    }

    // ---- G27-1: nothing is read from the source after an upstream hasNext() closed the stream -------------------

    @Test
    public void testFlatMapArray_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final LongStream stream = LongStream.of(source).flatMapArray(value -> {
            mapperCalls.incrementAndGet();
            return new long[] { value, -value };
        });
        source.onReach = stream::close;

        assertArrayEquals(new long[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    @Test
    public void testFlatmap_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final LongStream stream = LongStream.of(source).flatmap(value -> Arrays.asList(value, -value));
        source.onReach = stream::close;

        assertArrayEquals(new long[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatmapToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final Stream<String> stream = LongStream.of(source).flatmapToObj(value -> Arrays.asList("a" + value, "b" + value));
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), result);
        assertEquals(0, source.readsAfterTrigger);
    }

    @Test
    public void testFlatMapArrayToObj_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final Stream<String> stream = LongStream.of(source).flatMapArrayToObj(value -> {
            mapperCalls.incrementAndGet();
            return new String[] { "a" + value, "b" + value };
        });
        source.onReach = stream::close;

        final List<String> result = new ArrayList<>();
        final Iterator<String> iter = stream.iteratorEx();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList("a1", "b1", "a2", "b2"), result);
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    @Test
    public void testMapMulti_readsNoElementAfterUpstreamHasNextClosedTheStream() {
        final TriggerSource source = new TriggerSource(2, 1, 2, 3, 4);
        final AtomicInteger mapperCalls = new AtomicInteger();
        final LongStream stream = LongStream.of(source).mapMulti((value, consumer) -> {
            mapperCalls.incrementAndGet();
            consumer.accept(value);
            consumer.accept(-value);
        });
        source.onReach = stream::close;

        assertArrayEquals(new long[] { 1, -1, 2, -2 }, drain(stream.iteratorEx()));
        assertEquals(0, source.readsAfterTrigger);
        assertEquals(2, mapperCalls.get());
    }

    // ---- G27-2: the mapped collection's isEmpty() / iterator() may close the stream -----------------------------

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
        final TriggerList<Long> mapped = new TriggerList<>(5L, false);
        final LongStream stream = LongStream.of(LongIterator.of(1L, 2L, 3L)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new long[0], drain(stream.iteratorEx()));
        assertEquals(0, mapped.iteratorCalls); // the iterator of the collection is not obtained after the close
    }

    @Test
    public void testFlatmap_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<Long> mapped = new TriggerList<>(5L, true);
        final LongStream stream = LongStream.of(LongIterator.of(1L, 2L, 3L)).flatmap(value -> mapped);
        mapped.action = stream::close;

        assertArrayEquals(new long[0], drain(stream.iteratorEx()));
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls); // the iterator obtained while closing is not polled
    }

    @Test
    public void testFlatmapToObj_isEmptyOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", false);
        final Stream<String> stream = LongStream.of(LongIterator.of(1L, 2L, 3L)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);
    }

    @Test
    public void testFlatmapToObj_iteratorOfMappedCollectionClosesTheStream() {
        final TriggerList<String> mapped = new TriggerList<>("x", true);
        final Stream<String> stream = LongStream.of(LongIterator.of(1L, 2L, 3L)).flatmapToObj(value -> mapped);
        mapped.action = stream::close;

        assertFalse(stream.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);
    }

    // ---- G27-3: appendIfEmpty -------------------------------------------------------------------------------------

    @Test
    public void testAppendIfEmpty_supplierNotInvokedWhenTheEmptinessProbeClosedTheStream() {
        final TriggerSource source = new TriggerSource(0);
        final AtomicInteger supplierCalls = new AtomicInteger();
        final LongStream stream = LongStream.of(source).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return LongStream.of(9L);
        });
        source.onReach = stream::close;

        final LongIteratorEx iter = stream.iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(0, supplierCalls.get());
        assertThrows(NoSuchElementException.class, iter::nextLong);
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void testAppendIfEmpty_upstreamCallbackReentersDuringTheEmptinessProbe() {
        final AtomicReference<LongIterator> downstream = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbackCloses = new AtomicInteger();
        final AtomicBoolean reentered = new AtomicBoolean();

        final LongIterator source = new LongIterator() {
            @Override
            public boolean hasNext() {
                if (reentered.compareAndSet(false, true)) {
                    assertTrue(downstream.get().hasNext()); // re-enters the iterator of the appendIfEmpty stream
                }

                return false;
            }

            @Override
            public long nextLong() {
                throw new NoSuchElementException();
            }
        };

        final LongStream stream = LongStream.of(source).appendIfEmpty(() -> {
            final int call = supplierCalls.incrementAndGet();
            return LongStream.of(100L + call).onClose(fallbackCloses::incrementAndGet);
        });

        downstream.set(stream.iteratorEx());

        assertArrayEquals(new long[] { 101L }, drain(downstream.get()));
        assertEquals(1, supplierCalls.get());

        stream.close();

        assertEquals(1, fallbackCloses.get()); // every supplied fallback is closed
    }

    @Test
    public void testAppendIfEmpty_regularPaths() {
        final AtomicInteger supplierCalls = new AtomicInteger();

        assertArrayEquals(new long[] { 1, 2 }, LongStream.of(LongIterator.of(1L, 2L)).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return LongStream.of(9L);
        }).toArray());
        assertEquals(0, supplierCalls.get());

        final AtomicInteger fallbackCloses = new AtomicInteger();

        assertArrayEquals(new long[] { 9 }, LongStream.of(LongIterator.empty()).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return LongStream.of(9L).onClose(fallbackCloses::incrementAndGet);
        }).toArray());
        assertEquals(1, supplierCalls.get());
        assertEquals(1, fallbackCloses.get());

        assertEquals(0, LongStream.of(LongIterator.empty()).appendIfEmpty(() -> null).count());
        assertEquals(3, LongStream.of(LongIterator.empty()).appendIfEmpty(() -> LongStream.of(4L, 5L, 6L)).skip(0).count());
        assertArrayEquals(new long[] { 6 }, LongStream.of(LongIterator.empty()).appendIfEmpty(() -> LongStream.of(4L, 5L, 6L)).skip(2).toArray());

        // the supplier's failure is cached and rethrown; the supplier runs once
        final AtomicInteger failingCalls = new AtomicInteger();
        final LongStream failing = LongStream.of(LongIterator.empty()).appendIfEmpty(() -> {
            failingCalls.incrementAndGet();
            throw new IllegalArgumentException("boom");
        });
        final LongIteratorEx iter = failing.iteratorEx();

        assertSame(assertThrows(IllegalArgumentException.class, iter::hasNext), assertThrows(IllegalArgumentException.class, iter::hasNext));
        assertEquals(1, failingCalls.get());
        failing.close();

        // closed before the first traversal call: neither the source nor the supplier is asked
        final TriggerSource untouched = new TriggerSource(0, 1, 2);
        untouched.onReach = () -> {
            throw new AssertionError("source polled after close");
        };
        final LongStream closedEarly = LongStream.of(untouched).appendIfEmpty(() -> {
            throw new AssertionError("supplier asked after close");
        });
        final LongIteratorEx closedIter = closedEarly.iteratorEx();
        closedEarly.close();

        assertFalse(closedIter.hasNext());
    }

    // ---- G27-4: a close from another thread stops a flatmap-family / mapMulti scan that emits nothing -------------
    // deep review 2026-11-30 G27 (stop-flag standard): flatmap, flatmapToObj and mapMulti (and distinct() / top(..), see
    // below) read a volatile stop flag in their scans; flatMapArray and flatMapArrayToObj deliberately keep the plain flag
    // only (every form of the check slowed their emitting path). Their two tests below still hold in this set-up, where
    // the source's own call keeps the plain flag from being hoisted out of the scan loop.

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void assertScanStopsOnCloseFromAnotherThread(final Function<LongStream, S> stage,
            final Function<S, Iterator<?>> iteratorOf) throws InterruptedException {
        final EndlessSource source = new EndlessSource();
        final S stream = stage.apply(LongStream.of(source));
        final Iterator<?> iter = iteratorOf.apply(stream);
        final AtomicReference<Object> outcome = new AtomicReference<>();

        final Thread producer = new Thread(() -> {
            try {
                // every mapped result is empty, so the first hasNext() scans the endless source without emitting
                while (iter.hasNext()) {
                    iter.next();
                }

                outcome.set(Boolean.TRUE);
            } catch (final Throwable e) {
                outcome.set(e);
            }
        }, "G27-scan");

        producer.setDaemon(true);
        producer.start();

        assertTrue(source.started.await(20, TimeUnit.SECONDS), "the scan did not start");

        stream.close();
        producer.join(TimeUnit.SECONDS.toMillis(20));

        assertFalse(producer.isAlive(), "the scan did not notice the close");
        assertEquals(Boolean.TRUE, outcome.get());
    }

    @Test
    public void testFlatmap_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.flatmap(value -> Collections.<Long> emptyList()), LongStream::iteratorEx);
    }

    @Test
    public void testFlatMapArray_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        final long[] empty = {};

        assertScanStopsOnCloseFromAnotherThread(s -> s.flatMapArray(value -> empty), LongStream::iteratorEx);
    }

    @Test
    public void testFlatmapToObj_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.flatmapToObj(value -> Collections.<String> emptyList()), Stream::iteratorEx);
    }

    @Test
    public void testFlatMapArrayToObj_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        final String[] empty = {};

        assertScanStopsOnCloseFromAnotherThread(s -> s.flatMapArrayToObj(value -> empty), Stream::iteratorEx);
    }

    @Test
    public void testMapMulti_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertScanStopsOnCloseFromAnotherThread(s -> s.mapMulti((value, consumer) -> {
            // emits nothing
        }), LongStream::iteratorEx);
    }

    // ---- the scans keep their results across the points where they look for a close request (flatmap / flatmapToObj:
    // every 1024 elements; mapMulti: every 4096, see testMapMulti_longFruitlessScansAcrossCheckBatches) ----

    /** {@code runLength} copies of 1, then (when {@code tail}) one 2 and {@code runLength} copies of 2 and one 3. */
    private static long[] runs(final int runLength, final boolean tail) {
        final long[] a = new long[tail ? 2 * runLength + 2 : runLength];
        Arrays.fill(a, 0, runLength, 1L);

        if (tail) {
            Arrays.fill(a, runLength, 2 * runLength + 1, 2L);
            a[2 * runLength + 1] = 3L;
        }

        return a;
    }

    @Test
    public void testFlatMapFamily_longRunsOfEmptyResultsAcrossScanChecks() {
        for (final int runLength : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final long[] source = runs(runLength, true); // only the single 3 at the end is mapped to something
            final String message = "run " + runLength;

            assertArrayEquals(new long[] { 3, 3 },
                    LongStream.of(LongIterator.of(source)).flatmap(value -> value == 3 ? Arrays.asList(3L, 3L) : Collections.<Long> emptyList()).toArray(),
                    message);
            assertArrayEquals(new long[] { 3, 3 },
                    LongStream.of(LongIterator.of(source)).flatMapArray(value -> value == 3 ? new long[] { 3, 3 } : null).toArray(), message);
            assertEquals(Arrays.asList("x", "y"),
                    LongStream.of(LongIterator.of(source))
                            .flatmapToObj(value -> value == 3 ? Arrays.asList("x", "y") : Collections.<String> emptyList())
                            .toList(),
                    message);
            assertEquals(Arrays.asList("x", "y"),
                    LongStream.of(LongIterator.of(source)).flatMapArrayToObj(value -> value == 3 ? new String[] { "x", "y" } : new String[0]).toList(),
                    message);
            assertArrayEquals(new long[] { 3, 4 }, LongStream.of(LongIterator.of(source)).mapMulti((value, consumer) -> {
                if (value == 3) {
                    consumer.accept(3);
                    consumer.accept(4);
                }
            }).toArray(), message);

            // nothing is emitted at all: the scan ends with the source
            assertEquals(0, LongStream.of(LongIterator.of(source)).flatMapArray(value -> null).count(), message);
            assertEquals(0, LongStream.of(LongIterator.of(source)).mapMulti((value, consumer) -> {
            }).count(), message);
        }
    }

    // ---- deep review 2026-11-30 G27 (stop-flag standard): distinct() and top(..) read a stop flag that the scanning thread
    // sees (ported from g22, IteratorIntStream); mapMulti looks for it once per 4096 fruitless pulls (as g31) ----------

    /**
     * Yields 7 {@code limit} times. Deliberately free of calls, locks and volatile accesses: any of them inside the scan
     * loop of the stage under test would keep the JIT from hoisting the stage's plain stop-flag read, which is the very
     * condition the cross-thread tests below are about.
     */
    private static final class PlainSevens extends LongIteratorEx {
        private final long limit;
        private long pulled = 0;

        PlainSevens(final long limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            return pulled < limit;
        }

        @Override
        public long nextLong() {
            pulled++;
            return 7L;
        }
    }

    /**
     * Runs {@code hasNext()} of the stage on a second thread over an endless source that never lets the stage emit (again),
     * closes the stream from this thread once the scan is under way, and requires the scan to stop.
     *
     * @param firstEmits whether the stage emits the very first source element (distinct) before it starts scanning
     */
    private static void assertCompiledScanStopsOnCloseFromAnotherThread(final String stage, final Function<LongIteratorEx, LongStream> op,
            final boolean firstEmits) throws InterruptedException {
        // The same source class and the same stage code first run over finite sources, so the scan loop is compiled (and
        // its call sites are monomorphic) before the endless run: that is the state in which a plain flag is not re-read.
        for (int i = 0; i < 300; i++) {
            try (LongStream warm = op.apply(new PlainSevens(20_000))) {
                final LongIteratorEx it = warm.iteratorEx();

                while (it.hasNext()) {
                    it.nextLong();
                }
            }
        }

        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Object> outcome = new AtomicReference<>();
        final LongStream stream = op.apply(new PlainSevens(Long.MAX_VALUE));
        final LongIteratorEx iter = stream.iteratorEx();

        if (firstEmits) {
            assertEquals(7L, iter.nextLong(), stage);
        }

        final Thread scanner = new Thread(() -> {
            started.countDown();

            try {
                outcome.set(iter.hasNext());
            } catch (final Throwable e) {
                outcome.set(e);
            } finally {
                done.countDown();
            }
        }, "G27-scanner-" + stage);
        scanner.setDaemon(true);
        scanner.start();

        try {
            assertTrue(started.await(60, TimeUnit.SECONDS), stage + ": the scanner thread never started");
            // Lets the scanner get into its loop before the close. The source cannot signal that itself (see PlainSevens);
            // this pause only makes the old defect reproducible - the assertions below hold for any timing.
            Thread.sleep(300);

            stream.close();

            assertTrue(done.await(20, TimeUnit.SECONDS), stage + ": the scan kept pulling the source after close() from another thread");
            assertEquals(Boolean.FALSE, outcome.get(), stage + ": a closed stage reports no further element");
        } finally {
            stream.close();
        }
    }

    @Test
    public void testDistinct_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        // The first 7 is emitted; every later element is a duplicate that is skipped without emitting.
        assertCompiledScanStopsOnCloseFromAnotherThread("distinct", source -> new IteratorLongStream(source).distinct(), true);
    }

    @Test
    public void testSortedDistinct_scanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertCompiledScanStopsOnCloseFromAnotherThread("distinct(sorted)", source -> new IteratorLongStream(source, true, null).distinct(), true);
    }

    // top(..) reads the whole source before it emits anything: natural-order heap, comparator heap, sorted tail.

    @Test
    public void testTop_loadStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertCompiledScanStopsOnCloseFromAnotherThread("top", source -> new IteratorLongStream(source).top(3), false);
    }

    @Test
    public void testTopByComparator_loadStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertCompiledScanStopsOnCloseFromAnotherThread("top(comparator)", source -> new IteratorLongStream(source).top(3, Comparator.reverseOrder()), false);
    }

    @Test
    public void testSortedTop_loadStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertCompiledScanStopsOnCloseFromAnotherThread("top(sorted)", source -> new IteratorLongStream(source, true, null).top(3), false);
    }

    @Test
    public void testMapMulti_compiledScanStopsWhenClosedFromAnotherThread() throws InterruptedException {
        assertCompiledScanStopsOnCloseFromAnotherThread("mapMulti", source -> new IteratorLongStream(source).mapMulti((value, consumer) -> {
            // emits nothing
        }), false);
    }

    @Test
    public void testDistinctAndTop_closedInTheSameThread() {
        // close() between two elements: the stage reports the end and reads nothing more from the source
        final AtomicInteger pulls = new AtomicInteger();
        final LongStream distinct = LongStream.of(LongIterator.of(1L, 2L, 3L, 4L, 5L)).onEach(value -> pulls.incrementAndGet()).map(value -> 7L).distinct();
        final LongIteratorEx distinctIter = distinct.iteratorEx();
        assertTrue(distinctIter.hasNext());
        assertEquals(7, distinctIter.nextLong());
        assertEquals(1, pulls.get());
        distinct.close();
        assertFalse(distinctIter.hasNext());
        assertThrows(NoSuchElementException.class, distinctIter::nextLong);
        assertEquals(1, pulls.get());

        final LongStream sortedDistinct = new IteratorLongStream(LongIterator.of(1L, 1L, 2L, 3L), true, null).distinct();
        final LongIteratorEx sortedDistinctIter = sortedDistinct.iteratorEx();
        assertEquals(1, sortedDistinctIter.nextLong());
        sortedDistinct.close();
        assertFalse(sortedDistinctIter.hasNext());
        assertThrows(NoSuchElementException.class, sortedDistinctIter::nextLong);

        final List<Function<LongStream, LongStream>> tops = new ArrayList<>();
        tops.add(s -> s.top(2));
        tops.add(s -> s.top(2, Comparator.reverseOrder()));
        tops.add(s -> new IteratorLongStream(s.iteratorEx(), true, null).top(2));

        for (int i = 0; i < tops.size(); i++) {
            final LongStream top = tops.get(i).apply(LongStream.of(LongIterator.of(2L, 5L, 8L)));
            final LongIteratorEx topIter = top.iteratorEx();
            assertTrue(topIter.hasNext(), "top " + i);
            top.close();
            assertFalse(topIter.hasNext(), "top " + i);
            assertThrows(NoSuchElementException.class, topIter::nextLong, "top " + i);
            assertEquals(0, topIter.count(), "top " + i);

            // closed by an upstream callback while top(..) is still loading the source: nothing is emitted
            final LongStream[] holder = new LongStream[1];
            holder[0] = tops.get(i).apply(LongStream.of(LongIterator.of(repeat(1L, 3000))).onEach(value -> {
                if (pulls.incrementAndGet() == 1500) {
                    holder[0].close();
                }
            }));
            pulls.set(0);
            assertFalse(holder[0].iteratorEx().hasNext(), "top " + i);
            assertTrue(pulls.get() >= 1500 && pulls.get() <= 1500 + 1024, "top " + i + " pulled " + pulls.get());
        }
    }

    @Test
    public void testDistinctAndTop_resultsUnchanged() {
        assertArrayEquals(new long[] { 3, 1, 2 }, LongStream.of(LongIterator.of(3L, 1L, 3L, 2L, 1L, 2L, 3L)).distinct().toArray());
        assertArrayEquals(new long[] { 1, 2, 3 }, LongStream.of(LongIterator.of(3L, 1L, 3L, 2L, 1L, 2L, 3L)).sorted().distinct().toArray());
        assertArrayEquals(new long[] { 7, 8, 9 }, LongStream.of(LongIterator.of(5L, 2L, 8L, 1L, 9L, 3L, 7L)).top(3).sorted().toArray());
        assertArrayEquals(new long[] { 1, 2, 3 },
                LongStream.of(LongIterator.of(5L, 2L, 8L, 1L, 9L, 3L, 7L)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(new long[] { 7, 8, 9 }, LongStream.of(LongIterator.of(5L, 2L, 8L, 1L, 9L, 3L, 7L)).sorted().top(3).toArray());
    }

    /** n copies of value. */
    private static long[] repeat(final long value, final int n) {
        final long[] a = new long[n];
        Arrays.fill(a, value);
        return a;
    }

    @Test
    public void testDistinct_longFruitlessScansAcrossCheckBatches() {
        // The close check runs once per 1024 consecutive pulls that emit nothing: cover scans that end before, exactly at
        // and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final long[] source = N.concat(new long[] { 1 }, repeat(1, run), new long[] { 2 }, repeat(2, run), new long[] { 3 }, repeat(1, run));

            assertArrayEquals(new long[] { 1, 2, 3 }, LongStream.of(LongIterator.of(source)).distinct().toArray(), "distinct, run " + run);
            assertArrayEquals(new long[] { 1, 2, 3 }, new IteratorLongStream(LongIterator.of(source), false, null).map(x -> x).distinct().toArray(),
                    "distinct after map, run " + run);

            final long[] sorted = N.concat(repeat(1, run + 1), repeat(2, run + 1), new long[] { 3 });
            assertArrayEquals(new long[] { 1, 2, 3 }, new IteratorLongStream(LongIterator.of(sorted), true, null).distinct().toArray(),
                    "sorted distinct, run " + run);
            assertEquals(3, LongStream.of(LongIterator.of(source)).distinct().count(), "distinct count, run " + run);
        }
    }

    @Test
    public void testDistinct_sourceEndsExactlyAtACheckBatch() {
        for (final int duplicates : new int[] { 1023, 1024, 1025, 2048 }) {
            final LongIteratorEx iter = LongStream.of(LongIterator.of(repeat(7, duplicates + 1))).distinct().iteratorEx();

            assertTrue(iter.hasNext());
            assertEquals(7, iter.nextLong());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextLong);

            final LongIteratorEx sortedIter = new IteratorLongStream(LongIterator.of(repeat(7, duplicates + 1)), true, null).distinct().iteratorEx();

            assertTrue(sortedIter.hasNext());
            assertEquals(7, sortedIter.nextLong());
            assertFalse(sortedIter.hasNext());
            assertFalse(sortedIter.hasNext());
            assertThrows(NoSuchElementException.class, sortedIter::nextLong);
        }
    }

    @Test
    public void testTop_moreElementsThanACheckBatch() {
        final int n = 5000;
        final long[] values = new long[n];

        for (int i = 0; i < n; i++) {
            values[i] = (i * 7919) % n; // a permutation of 0 .. n - 1 (7919 is prime and does not divide n)
        }

        assertArrayEquals(new long[] { n - 3, n - 2, n - 1 }, LongStream.of(LongIterator.of(values)).top(3).sorted().toArray());
        assertArrayEquals(new long[] { 0, 1, 2 }, LongStream.of(LongIterator.of(values)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(new long[] { n - 3, n - 2, n - 1 }, LongStream.of(LongIterator.of(values)).sorted().top(3).toArray());
        assertEquals(n, LongStream.of(LongIterator.of(values)).top(n + 10).count());
    }

    @Test
    public void testMapMulti_longFruitlessScansAcrossCheckBatches() {
        // The close request is looked for once per 4096 consecutive pulls that emit nothing: cover scans that end before,
        // exactly at and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 4094, 4095, 4096, 4097, 8191, 8192, 8193, 20000 }) {
            final long[] sparse = N.concat(repeat(1, run), new long[] { 2 }, repeat(1, run), new long[] { 3 }, repeat(1, run));
            final AtomicInteger mapperCalls = new AtomicInteger();

            assertArrayEquals(new long[] { 2, -2, 3, -3 }, LongStream.of(LongIterator.of(sparse)).mapMulti((x, consumer) -> {
                mapperCalls.incrementAndGet();

                if (x != 1) {
                    consumer.accept(x);
                    consumer.accept(-x);
                }
            }).toArray(), "mapMulti, run " + run);
            assertEquals(sparse.length, mapperCalls.get(), "mapMulti mapper calls, run " + run);

            // nothing to emit at all: the scan runs to the end of the source and reports it once
            final LongIteratorEx iter = LongStream.of(LongIterator.of(repeat(1, run))).mapMulti((x, consumer) -> {
                // emits nothing
            }).iteratorEx();

            assertFalse(iter.hasNext(), "mapMulti without output, run " + run);
            assertFalse(iter.hasNext(), "mapMulti without output, run " + run);
            assertThrows(NoSuchElementException.class, iter::nextLong);
        }

        // a mapper that closes the stream in the middle of a fruitless scan: no further element is pulled
        final AtomicInteger scanned = new AtomicInteger();
        final LongStream[] holder = new LongStream[1];
        holder[0] = LongStream.of(LongIterator.of(repeat(1, 10_000))).mapMulti((x, consumer) -> {
            if (scanned.incrementAndGet() == 5000) {
                holder[0].close();
            }
        });

        assertFalse(holder[0].iteratorEx().hasNext());
        assertEquals(5000, scanned.get());
    }

    // ---- regular behaviour of the touched stages ------------------------------------------------------------------

    @Test
    public void testTouchedStages_regularResults() {
        final long[] source = { 3, 1, 3, 2, 1, 0 };

        assertArrayEquals(new long[] { 3, 3, 3, 3, 2, 2 },
                LongStream.of(LongIterator.of(source))
                        .flatmap(value -> value >= 2 ? Arrays.asList(value, value) : (value == 1 ? null : new ArrayList<>()))
                        .toArray());
        assertArrayEquals(new long[] { 3, 3, 3, 3, 2, 2 },
                LongStream.of(LongIterator.of(source))
                        .flatMapArray(value -> value >= 2 ? new long[] { value, value } : (value == 1 ? null : new long[0]))
                        .toArray());
        assertEquals(Arrays.asList("3", "3", "2"),
                LongStream.of(LongIterator.of(source)).flatmapToObj(value -> value >= 2 ? Arrays.asList(String.valueOf(value)) : null).toList());
        assertEquals(Arrays.asList("3", "3", "2"),
                LongStream.of(LongIterator.of(source)).flatMapArrayToObj(value -> value >= 2 ? new String[] { String.valueOf(value) } : null).toList());
        assertArrayEquals(new long[] { 3, 4, 3, 4, 2, 3 }, LongStream.of(LongIterator.of(source)).mapMulti((value, consumer) -> {
            if (value >= 2) {
                consumer.accept(value);
                consumer.accept(value + 1);
            }
        }).toArray());
    }

    @Test
    public void testTouchedStages_closedInTheSameThread() {
        // an iterator obtained before close() reports no further elements, as before
        final LongStream flatMapArray = LongStream.of(LongIterator.of(1L, 2L)).flatMapArray(value -> new long[] { value, value });
        final LongIteratorEx flatMapArrayIter = flatMapArray.iteratorEx();
        assertEquals(1, flatMapArrayIter.nextLong());
        flatMapArray.close();
        assertFalse(flatMapArrayIter.hasNext());
        assertThrows(NoSuchElementException.class, flatMapArrayIter::nextLong);

        final LongStream flatmap = LongStream.of(LongIterator.of(1L, 2L)).flatmap(value -> Arrays.asList(value, value));
        final LongIteratorEx flatmapIter = flatmap.iteratorEx();
        assertEquals(1, flatmapIter.nextLong());
        flatmap.close();
        assertFalse(flatmapIter.hasNext());
        assertThrows(NoSuchElementException.class, flatmapIter::nextLong);

        final LongStream mapMulti = LongStream.of(LongIterator.of(1L, 2L)).mapMulti((value, consumer) -> {
            consumer.accept(value);
            consumer.accept(value);
        });
        final LongIteratorEx mapMultiIter = mapMulti.iteratorEx();
        assertEquals(1, mapMultiIter.nextLong());
        mapMulti.close();
        assertFalse(mapMultiIter.hasNext());
        assertThrows(NoSuchElementException.class, mapMultiIter::nextLong);

        final Stream<String> toObj = LongStream.of(LongIterator.of(1L, 2L)).flatMapArrayToObj(value -> new String[] { "a", "b" });
        final Iterator<String> toObjIter = toObj.iteratorEx();
        assertEquals("a", toObjIter.next());
        toObj.close();
        assertFalse(toObjIter.hasNext());
        assertThrows(NoSuchElementException.class, toObjIter::next);
    }

    // ---- hint S20: cycled(rounds) after a failed bulk drain of the first round -------------------------------------

    /** 0 .. n-1; nextLong() throws once, when the cursor first reaches {@code failAt}. */
    private static LongIterator failingOnce(final int n, final int failAt) {
        return new LongIterator() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < n;
            }

            @Override
            public long nextLong() {
                if (cursor >= n) {
                    throw new NoSuchElementException();
                }

                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failed at " + cursor);
                }

                return cursor++;
            }
        };
    }

    @Test
    public void testCycledRounds_retryAfterFailedBulkDrainKeepsTheFirstRound() {
        final long[] expected = { 0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1, 2, 3, 4 };

        final LongIteratorEx forToArray = LongStream.of(failingOnce(5, 2)).cycled(3).iteratorEx();
        assertThrows(IllegalStateException.class, forToArray::toArray);
        assertArrayEquals(expected, forToArray.toArray());
        assertFalse(forToArray.hasNext());

        final LongIteratorEx forCount = LongStream.of(failingOnce(5, 2)).cycled(3).iteratorEx();
        assertThrows(IllegalStateException.class, forCount::count);
        assertEquals(15, forCount.count());

        final LongIteratorEx forToList = LongStream.of(failingOnce(5, 2)).cycled(3).iteratorEx();
        assertThrows(IllegalStateException.class, forToList::toList);
        assertArrayEquals(expected, forToList.toList().toArray());

        // the failure hits the very first element: nothing was cached
        final LongIteratorEx failsAtOnce = LongStream.of(failingOnce(5, 0)).cycled(3).iteratorEx();
        assertThrows(IllegalStateException.class, failsAtOnce::count);
        assertEquals(15, failsAtOnce.count());
    }

    @Test
    public void testCycledRounds_iterationAfterFailedBulkDrainContinuesWithTheNextElement() {
        final LongIteratorEx iter = LongStream.of(failingOnce(5, 3)).cycled(2).iteratorEx();

        assertEquals(0, iter.nextLong());
        assertThrows(IllegalStateException.class, iter::count); // drained 1 and 2 into the cache before failing at 3
        assertArrayEquals(new long[] { 1, 2, 3, 4, 0, 1, 2, 3, 4 }, drain(iter));

        // skip() after the failed drain, then the bulk terminal again
        final LongIteratorEx skipped = LongStream.of(failingOnce(6, 4)).cycled(2).iteratorEx();
        assertEquals(0, skipped.nextLong());
        assertThrows(IllegalStateException.class, skipped::toArray);
        skipped.advance(2);
        assertArrayEquals(new long[] { 3, 4, 5, 0, 1, 2, 3, 4, 5 }, skipped.toArray());
    }

    // ---- hint S19: intersection consumes the rest of the source in bulk once nothing can match --------------------

    /** An array source with a bulk advance() that counts the elements read one by one. */
    private static final class CountingSource extends LongIteratorEx {
        private final long[] values;
        private int cursor = 0;
        private int reads = 0;

        CountingSource(final long... values) {
            this.values = values;
        }

        @Override
        public boolean hasNext() {
            return cursor < values.length;
        }

        @Override
        public long nextLong() {
            if (cursor >= values.length) {
                throw new NoSuchElementException();
            }

            reads++;
            return values[cursor++];
        }

        @Override
        public void advance(final long n) {
            if (n > 0) {
                cursor = n < values.length - cursor ? cursor + (int) n : values.length;
            }
        }
    }

    @Test
    public void testIntersection_restOfTheSourceIsSkippedInBulkAfterTheLastPossibleMatch() {
        final CountingSource source = new CountingSource(5, 1, 5, 2, 3, 4, 5, 6, 7, 8);

        assertArrayEquals(new long[] { 5, 5 }, new IteratorLongStream(source).intersection(Arrays.asList(5L, 5L)).toArray());
        assertEquals(3, source.reads); // 5, 1, 5; the remaining seven are advanced over
        assertFalse(source.hasNext()); // the source is still consumed to its end

        final CountingSource nothingToMatch = new CountingSource(1, 2, 3);
        assertEquals(0, new IteratorLongStream(nothingToMatch).intersection(new ArrayList<Long>()).count());
        assertEquals(0, nothingToMatch.reads);
        assertFalse(nothingToMatch.hasNext());

        final CountingSource noLongInCollection = new CountingSource(1, 2, 3);
        assertEquals(0, new IteratorLongStream(noLongInCollection).intersection(Arrays.asList(1, 2, "3")).count());
        assertFalse(noLongInCollection.hasNext());
    }

    @Test
    public void testIntersection_resultsAndUpstreamCallbacksAreUnchanged() {
        final long[] source = { 5, 1, 5, 2, 5, 3, 2, 9 };
        final AtomicInteger seen = new AtomicInteger();

        // a stage without a bulk advance() still reads (and reports) every element
        assertArrayEquals(new long[] { 5, 5, 2 },
                LongStream.of(LongIterator.of(source)).onEach(value -> seen.incrementAndGet()).intersection(Arrays.asList(2L, 5L, 5L, 7L)).toArray());
        assertEquals(source.length, seen.get());

        assertArrayEquals(new long[] { 5, 5, 2 }, LongStream.of(source).intersection(Arrays.asList(2L, 5L, 5L, 7L)).toArray());
        assertArrayEquals(new long[] { 5, 1, 5, 2, 5, 3, 2, 9 },
                LongStream.of(LongIterator.of(source)).intersection(Arrays.asList(5L, 1L, 5L, 2L, 5L, 3L, 2L, 9L, 9L)).toArray());
        assertEquals(0, LongStream.of(LongIterator.of(source)).intersection(null).count());

        final LongIteratorEx iter = LongStream.of(LongIterator.of(source)).intersection(Arrays.asList(1L)).iteratorEx();
        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(1, iter.nextLong());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextLong);
    }

    // ---- hint S15: asDoubleStream() bulk toArray()/toList() --------------------------------------------------------

    @Test
    public void testAsDoubleStream_bulkToArrayAndToListEqualElementWiseConversion() {
        final long[] source = { 0, -1, 1, Long.MAX_VALUE, Long.MIN_VALUE, (1L << 53) + 1, 123456789012345678L, 7 };
        final double[] expected = new double[source.length];

        for (int i = 0; i < source.length; i++) {
            expected[i] = source[i];
        }

        // exactly sized source (array iterator), growing source (plain iterator), source behind a callback stage
        assertArrayEquals(expected, new IteratorLongStream(LongIteratorEx.of(source)).asDoubleStream().toArray());
        assertArrayEquals(expected, LongStream.of(plain(source)).asDoubleStream().toArray());
        assertArrayEquals(expected, LongStream.of(plain(source)).asDoubleStream().toDoubleList().toArray());
        assertArrayEquals(expected, new IteratorLongStream(LongIteratorEx.of(source)).asDoubleStream().toDoubleList().toArray());
        assertArrayEquals(new double[0], LongStream.of(plain(new long[0])).asDoubleStream().toArray());
        assertEquals(0, LongStream.of(plain(new long[0])).asDoubleStream().toDoubleList().size());

        final List<Long> order = new ArrayList<>();
        assertArrayEquals(expected, LongStream.of(plain(source)).onEach(order::add).asDoubleStream().toArray());
        assertEquals(source.length, order.size());
        assertEquals(Long.valueOf(0), order.get(0));
        assertEquals(Long.valueOf(7), order.get(order.size() - 1));

        // after partial iteration, and after skip()
        final DoubleIteratorEx iter = LongStream.of(plain(source)).asDoubleStream().iteratorEx();
        assertEquals(0d, iter.nextDouble());
        assertTrue(iter.hasNext());
        assertEquals(-1d, iter.nextDouble());
        assertArrayEquals(Arrays.copyOfRange(expected, 2, expected.length), iter.toArray());
        assertFalse(iter.hasNext());
        assertArrayEquals(new double[0], iter.toArray());

        assertArrayEquals(Arrays.copyOfRange(expected, 3, expected.length), LongStream.of(plain(source)).asDoubleStream().skip(3).toArray());
        assertArrayEquals(new double[] { -5, 1, 3 }, LongStream.of(plain(new long[] { 3, -5, 1 })).sorted().asDoubleStream().toArray());

        // asFloatStream() keeps its results too
        final float[] expectedFloats = new float[source.length];

        for (int i = 0; i < source.length; i++) {
            expectedFloats[i] = source[i];
        }

        assertArrayEquals(expectedFloats, LongStream.of(plain(source)).asFloatStream().toArray());
        assertArrayEquals(expectedFloats, new IteratorLongStream(LongIteratorEx.of(source)).asFloatStream().toFloatList().toArray());
    }

    private static LongIterator plain(final long[] values) {
        return new TriggerSource(-1, values);
    }

    // ---- hint S18: filter / takeWhile bulk count() and toList() -----------------------------------------------------

    @Test
    public void testFilterAndTakeWhile_bulkTerminalsEqualElementWiseTraversal() {
        final long[] source = { 4, 7, 2, 2, 9, 10, 1, 8, 6, 3 };

        assertEquals(6, LongStream.of(plain(source)).filter(value -> value % 2 == 0).count());
        assertArrayEquals(new long[] { 4, 2, 2, 10, 8, 6 }, LongStream.of(plain(source)).filter(value -> value % 2 == 0).toArray());
        assertArrayEquals(new long[] { 4, 2, 2, 10, 8, 6 }, LongStream.of(plain(source)).filter(value -> value % 2 == 0).toLongList().toArray());
        assertEquals(0, LongStream.of(plain(source)).filter(value -> value > 100).count());
        assertEquals(0, LongStream.of(plain(new long[0])).filter(value -> true).toLongList().size());

        assertEquals(4, LongStream.of(plain(source)).takeWhile(value -> value < 9).count());
        assertArrayEquals(new long[] { 4, 7, 2, 2 }, LongStream.of(plain(source)).takeWhile(value -> value < 9).toArray());
        assertArrayEquals(new long[] { 4, 7, 2, 2 }, LongStream.of(plain(source)).takeWhile(value -> value < 9).toLongList().toArray());
        assertEquals(source.length, LongStream.of(plain(source)).takeWhile(value -> true).count());
        assertEquals(0, LongStream.of(plain(source)).takeWhile(value -> false).toLongList().size());

        // an element already buffered by hasNext() is counted / collected once
        final LongIteratorEx filtered = LongStream.of(plain(source)).filter(value -> value % 2 == 0).iteratorEx();
        assertEquals(4, filtered.nextLong());
        assertTrue(filtered.hasNext()); // buffers 2
        assertEquals(5, filtered.count());
        assertFalse(filtered.hasNext());
        assertEquals(0, filtered.count());

        final LongIteratorEx filteredList = LongStream.of(plain(source)).filter(value -> value % 2 == 0).iteratorEx();
        assertTrue(filteredList.hasNext()); // buffers 4
        assertArrayEquals(new long[] { 4, 2, 2, 10, 8, 6 }, filteredList.toList().toArray());
        assertEquals(0, filteredList.toList().size());

        final LongIteratorEx taken = LongStream.of(plain(source)).takeWhile(value -> value < 9).iteratorEx();
        assertTrue(taken.hasNext()); // buffers 4
        assertEquals(4, taken.count());
        assertFalse(taken.hasNext());
        assertEquals(0, taken.count());

        final LongIteratorEx takenList = LongStream.of(plain(source)).takeWhile(value -> value < 9).iteratorEx();
        assertEquals(4, takenList.nextLong());
        assertTrue(takenList.hasNext()); // buffers 7
        assertArrayEquals(new long[] { 7, 2, 2 }, takenList.toList().toArray());
        assertEquals(0, takenList.toList().size());
    }

    @Test
    public void testFilterAndTakeWhile_bulkTerminalsReadTheSourceAsElementWiseTraversalDoes() {
        final long[] values = { 4, 7, 2, 2, 9, 10, 1 };

        // takeWhile stops reading at the first element that fails the predicate (which is consumed), also in bulk
        final CountingSource forCount = new CountingSource(values);
        assertEquals(4, new IteratorLongStream(forCount).takeWhile(value -> value < 9).count());
        assertEquals(5, forCount.reads);

        final CountingSource forList = new CountingSource(values);
        assertEquals(4, new IteratorLongStream(forList).takeWhile(value -> value < 9).toLongList().size());
        assertEquals(5, forList.reads);

        // a predicate that throws consumes only the failing element; the traversal can go on after it
        final AtomicBoolean thrown = new AtomicBoolean();
        final CountingSource failing = new CountingSource(values);
        final LongIteratorEx filtered = new IteratorLongStream(failing).filter(value -> {
            if (value == 9 && thrown.compareAndSet(false, true)) {
                throw new IllegalStateException("predicate failed");
            }

            return value % 2 == 0;
        }).iteratorEx();

        assertThrows(IllegalStateException.class, filtered::count);
        assertEquals(5, failing.reads);
        assertArrayEquals(new long[] { 10 }, filtered.toList().toArray());

        final AtomicBoolean thrownAgain = new AtomicBoolean();
        final CountingSource failingTake = new CountingSource(values);
        final LongIteratorEx taken = new IteratorLongStream(failingTake).takeWhile(value -> {
            if (value == 2 && thrownAgain.compareAndSet(false, true)) {
                throw new IllegalStateException("predicate failed");
            }

            return value < 9;
        }).iteratorEx();

        assertThrows(IllegalStateException.class, taken::toList);
        assertEquals(3, failingTake.reads);
        assertArrayEquals(new long[] { 2 }, taken.toList().toArray());
        assertEquals(5, failingTake.reads);
    }
}
