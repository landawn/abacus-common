package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-30, group G31 (AbstractDoubleStream, IteratorDoubleStream).
 *
 * <p>G31-1: the sequential stages that scan the source without emitting (flatmap / flatmapToObj over empty mapped
 * collections, mapMulti over mappers that emit nothing, top(..) while it loads the source) read their stop flag through a
 * plain field. Once the scan loop was JIT-compiled the read was hoisted out of the loop, so
 * a close() issued by another thread (the consumer of a downstream {@code buffered()} stage or of a parallel stage) was
 * never seen: the scanning thread kept pulling the source for good. Each scan now re-reads a volatile flag once per
 * 1024 fruitless pulls (flatmap, flatmapToObj, top(..)) or between two batches of
 * {@code SCAN_CLOSE_CHECK_INTERVAL} pulls (mapMulti), as in the other primitive families (stop-flag standard); the
 * per-element paths are unchanged. distinct() is deliberately not hardened for double (the check measured 10-20% slower
 * on duplicate-heavy input): it has result and same-thread close tests only.</p>
 */
public class DeepReview20261130G31Test extends TestBase {

    private static final long WARM_UP_ELEMENTS = 20_000;
    private static final int WARM_UP_RUNS = 300;

    /**
     * Yields 1.0 {@code limit} times. Deliberately free of calls, locks and volatile accesses: any of them inside the
     * scan loop of the stage under test would keep the JIT from hoisting the stage's plain stop-flag read, which is the
     * very condition these tests are about.
     */
    private static final class Ones extends DoubleIteratorEx {
        private final long limit;
        private long pulled = 0;

        Ones(final long limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            return pulled < limit;
        }

        @Override
        public double nextDouble() {
            pulled++;
            return 1.0;
        }
    }

    /**
     * Runs {@code hasNext()} of the stage on a second thread over an endless source that never lets the stage emit, closes
     * the stream from this thread once the scan is under way, and requires the scan to stop.
     *
     * @param firstEmits whether the stage emits the very first source element (distinct) before it starts scanning
     */
    private static void assertScanStopsAfterCloseFromAnotherThread(final String stage, final Function<DoubleStream, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> op,
            final Function<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>, Iterator<?>> iteratorOf, final boolean firstEmits) throws InterruptedException {
        // The same source class and the same stage code first run over finite sources, so the scan loop is compiled (and its
        // call sites are monomorphic) before the endless run: that is the state in which the base lost the close.
        for (int i = 0; i < WARM_UP_RUNS; i++) {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> warm = op.apply(new IteratorDoubleStream(new Ones(WARM_UP_ELEMENTS)));
            final Iterator<?> it = iteratorOf.apply(warm);

            while (it.hasNext()) {
                it.next();
            }

            warm.close();
        }

        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<Object> outcome = new AtomicReference<>();
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = op.apply(new IteratorDoubleStream(new Ones(Long.MAX_VALUE)));
        final Iterator<?> iter = iteratorOf.apply(stream);

        if (firstEmits) {
            assertEquals(1.0, ((Number) iter.next()).doubleValue(), stage);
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
        }, "G31-scanner-" + stage);
        scanner.setDaemon(true);
        scanner.start();

        try {
            assertTrue(started.await(60, TimeUnit.SECONDS), stage + ": the scanner thread never started");
            // Lets the scanner get into its loop before the close. The source cannot signal that itself (see Ones); this
            // pause only makes the old defect reproducible - the assertions below hold for any timing.
            Thread.sleep(300);

            stream.close();

            assertTrue(done.await(20, TimeUnit.SECONDS), stage + ": the scan kept pulling the source after close() from another thread");
            assertEquals(Boolean.FALSE, outcome.get(), stage + ": a closed stage reports no further element");
        } finally {
            stream.close();
        }
    }

    private static Iterator<?> doubleIterator(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
        return ((DoubleStream) s).iteratorEx();
    }

    private static Iterator<?> objIterator(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
        return ((Stream<?>) s).iteratorEx();
    }

    @Test
    public void g31_1_flatmapScanStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread("flatmap", s -> s.flatmap(d -> Collections.<Double> emptyList()), DeepReview20261130G31Test::doubleIterator,
                false);
    }

    @Test
    public void g31_1_flatmapToObjScanStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread("flatmapToObj", s -> s.flatmapToObj(d -> Collections.<String> emptyList()),
                DeepReview20261130G31Test::objIterator, false);
    }

    @Test
    public void g31_1_mapMultiScanStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread("mapMulti", s -> s.mapMulti((d, consumer) -> {
            // emits nothing
        }), DeepReview20261130G31Test::doubleIterator, false);
    }

    /** A scan that is longer than a check interval (one batch) still continues to the next element and to the end. */
    @Test
    public void g31_1_scansLongerThanTheCheckIntervalFindTheNextElement() {
        final int interval = AbstractDoubleStream.SCAN_CLOSE_CHECK_INTERVAL;
        final double[] source = new double[5 * interval];
        Arrays.fill(source, 0, interval + 300, 1);
        Arrays.fill(source, interval + 300, interval + 301, 2);
        Arrays.fill(source, interval + 301, 3 * interval + 7, 1);
        Arrays.fill(source, 3 * interval + 7, 3 * interval + 8, 3);
        Arrays.fill(source, 3 * interval + 8, 5 * interval, 2);

        assertArrayEquals(new double[] { 1, 2, 3 }, new IteratorDoubleStream(DoubleIteratorEx.of(source)).distinct().toArray());

        final double[] sorted = source.clone();
        Arrays.sort(sorted);
        assertArrayEquals(new double[] { 1, 2, 3 }, new IteratorDoubleStream(DoubleIteratorEx.of(sorted), true, null).distinct().toArray());

        assertArrayEquals(new double[] { 3, 3 },
                new IteratorDoubleStream(DoubleIteratorEx.of(source)).flatMapArray(d -> d == 3 ? new double[] { d, d } : (d == 2 ? null : N.EMPTY_DOUBLE_ARRAY))
                        .toArray());
        assertArrayEquals(new double[] { 3, 3 },
                new IteratorDoubleStream(DoubleIteratorEx.of(source))
                        .flatmap(d -> d == 3 ? Arrays.asList(d, d) : (d == 2 ? null : Collections.<Double> emptyList()))
                        .toArray());
        assertEquals(Arrays.asList(3d, 3d),
                new IteratorDoubleStream(DoubleIteratorEx.of(source))
                        .flatmapToObj(d -> d == 3 ? Arrays.asList(d, d) : (d == 2 ? null : Collections.<Double> emptyList()))
                        .toList());
        assertEquals(Arrays.asList(3d, 3d),
                new IteratorDoubleStream(DoubleIteratorEx.of(source)).flatMapArrayToObj(d -> d == 3 ? new Double[] { d, d } : (d == 2 ? null : new Double[0]))
                        .toList());
        assertArrayEquals(new double[] { 3, 3 }, new IteratorDoubleStream(DoubleIteratorEx.of(source)).mapMulti((d, consumer) -> {
            if (d == 3) {
                consumer.accept(d);
                consumer.accept(d);
            }
        }).toArray());

        // nothing to emit at all: the scan runs to the end of the source and reports it once
        assertEquals(0, new IteratorDoubleStream(DoubleIteratorEx.of(source)).flatMapArray(d -> N.EMPTY_DOUBLE_ARRAY).count());
        assertEquals(1, new IteratorDoubleStream(DoubleIteratorEx.of(new double[2 * interval + 1])).distinct().count());
        assertEquals(0, new IteratorDoubleStream(DoubleIteratorEx.of(new double[2 * interval])).flatmap(d -> null).count());
        assertEquals(0, new IteratorDoubleStream(DoubleIteratorEx.of(new double[2 * interval])).mapMulti((d, consumer) -> {
            // emits nothing
        }).count());
    }

    /** The touched stages still deliver the same elements, and a close() on the consuming thread still stops them. */
    @Test
    public void g31_1_scanStagesKeepTheirResultsAndStopAfterCloseOnTheSameThread() {
        final double[] source = { 3, 1, 3, 2, 1, 4, 4, 5 };

        assertArrayEquals(new double[] { 3, 1, 2, 4, 5 }, new IteratorDoubleStream(DoubleIteratorEx.of(source)).distinct().toArray());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5 },
                new IteratorDoubleStream(DoubleIteratorEx.of(1, 1, 2, 3, 3, 3, 4, 5, 5), true, null).distinct().toArray());
        assertArrayEquals(new double[] { 3, 3, 4, 4, 4, 4, 5, 5 },
                new IteratorDoubleStream(DoubleIteratorEx.of(source)).flatMapArray(d -> d == 3 ? new double[] { d } : (d > 3 ? new double[] { d, d } : null))
                        .toArray());
        assertArrayEquals(new double[] { 3, 0, 3, 0, 2, 0 },
                new IteratorDoubleStream(DoubleIteratorEx.of(source)).flatmap(d -> d == 1 || d > 3 ? null : Arrays.asList(d, null)).toArray());
        assertEquals(Arrays.asList("3.0", "3.0", "2.0"),
                new IteratorDoubleStream(DoubleIteratorEx.of(source)).flatmapToObj(d -> d == 1 || d > 3 ? null : Arrays.asList(String.valueOf(d))).toList());
        assertEquals(Arrays.asList("4.0", "4.0", "5.0"),
                new IteratorDoubleStream(DoubleIteratorEx.of(source)).flatMapArrayToObj(d -> d > 3 ? new String[] { String.valueOf(d) } : new String[0])
                        .toList());
        assertArrayEquals(new double[] { 4, -4, 4, -4, 5, -5 }, new IteratorDoubleStream(DoubleIteratorEx.of(source)).mapMulti((d, consumer) -> {
            if (d > 3) {
                consumer.accept(d);
                consumer.accept(-d);
            }
        }).toArray());

        // close() between two elements: every stage reports the end and reads nothing more from the source
        final int[] pulls = { 0 };
        final Function<DoubleStream, DoubleStream> counted = s -> s.onEach(d -> pulls[0]++);

        final DoubleStream distinct = counted.apply(new IteratorDoubleStream(DoubleIteratorEx.of(source))).distinct();
        final DoubleIteratorEx distinctIter = distinct.iteratorEx();
        assertEquals(3, distinctIter.nextDouble());
        distinct.close();
        assertFalse(distinctIter.hasNext());
        assertThrows(NoSuchElementException.class, distinctIter::nextDouble);
        assertEquals(1, pulls[0]);

        pulls[0] = 0;
        final DoubleStream flat = counted.apply(new IteratorDoubleStream(DoubleIteratorEx.of(source))).flatMapArray(d -> new double[] { d, d });
        final DoubleIteratorEx flatIter = flat.iteratorEx();
        assertEquals(3, flatIter.nextDouble());
        flat.close();
        assertFalse(flatIter.hasNext());
        assertEquals(1, pulls[0]);

        pulls[0] = 0;
        final DoubleStream flatColl = counted.apply(new IteratorDoubleStream(DoubleIteratorEx.of(source))).flatmap(d -> Arrays.asList(d, d));
        final DoubleIteratorEx flatCollIter = flatColl.iteratorEx();
        assertEquals(3, flatCollIter.nextDouble());
        flatColl.close();
        assertFalse(flatCollIter.hasNext());
        assertEquals(1, pulls[0]);

        pulls[0] = 0;
        final Stream<Double> flatObj = counted.apply(new IteratorDoubleStream(DoubleIteratorEx.of(source))).flatmapToObj(d -> Arrays.asList(d, d));
        final Iterator<Double> flatObjIter = flatObj.iteratorEx();
        assertEquals(3d, flatObjIter.next());
        flatObj.close();
        assertFalse(flatObjIter.hasNext());
        assertEquals(1, pulls[0]);

        pulls[0] = 0;
        final Stream<Double> flatArrayObj = counted.apply(new IteratorDoubleStream(DoubleIteratorEx.of(source))).flatMapArrayToObj(d -> new Double[] { d, d });
        final Iterator<Double> flatArrayObjIter = flatArrayObj.iteratorEx();
        assertEquals(3d, flatArrayObjIter.next());
        flatArrayObj.close();
        assertFalse(flatArrayObjIter.hasNext());
        assertEquals(1, pulls[0]);

        pulls[0] = 0;
        final DoubleStream multi = counted.apply(new IteratorDoubleStream(DoubleIteratorEx.of(source))).mapMulti((d, consumer) -> {
            consumer.accept(d);
            consumer.accept(d);
        });
        final DoubleIteratorEx multiIter = multi.iteratorEx();
        assertEquals(3, multiIter.nextDouble());
        multi.close();
        assertFalse(multiIter.hasNext());
        assertEquals(1, pulls[0]);
    }

    // ---- deep review 2026-11-30 G31 (stop-flag standard): top(..) reads a stop flag that the scanning thread sees, and
    // flatmap / flatmapToObj look for it once per 1024 fruitless pulls (ported from g22, IteratorIntStream). distinct() is
    // deliberately not hardened for double (no cross-thread test); its results across long runs of duplicates are covered.

    // top(..) reads the whole source before it emits anything: natural-order heap, comparator heap, sorted tail.

    @Test
    public void g31_u_topLoadStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread("top", s -> s.top(3), DeepReview20261130G31Test::doubleIterator, false);
    }

    @Test
    public void g31_u_topByComparatorLoadStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread("top(comparator)", s -> s.top(3, Comparator.reverseOrder()), DeepReview20261130G31Test::doubleIterator,
                false);
    }

    @Test
    public void g31_u_sortedTopLoadStopsAfterCloseFromAnotherThread() throws InterruptedException {
        assertScanStopsAfterCloseFromAnotherThread("top(sorted)", s -> new IteratorDoubleStream(s.iteratorEx(), true, null).top(3),
                DeepReview20261130G31Test::doubleIterator, false);
    }

    /** n copies of value. */
    private static double[] repeat(final double value, final int n) {
        final double[] a = new double[n];
        Arrays.fill(a, value);
        return a;
    }

    @Test
    public void g31_u_longFruitlessScansAcrossCheckBatches() {
        // The close check runs once per 1024 consecutive pulls that emit nothing: cover scans that end before, exactly at
        // and after that boundary, and several batches in a row.
        for (final int run : new int[] { 1, 1022, 1023, 1024, 1025, 2047, 2048, 2049, 5000 }) {
            final double[] source = N.concat(new double[] { 1 }, repeat(1, run), new double[] { 2 }, repeat(2, run), new double[] { 3 }, repeat(1, run));

            assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.of(DoubleIterator.of(source)).distinct().toArray(), "distinct, run " + run);
            assertArrayEquals(new double[] { 1, 2, 3 }, new IteratorDoubleStream(DoubleIterator.of(source), false, null).map(x -> x).distinct().toArray(),
                    "distinct after map, run " + run);

            final double[] sorted = N.concat(repeat(1, run + 1), repeat(2, run + 1), new double[] { 3 });
            assertArrayEquals(new double[] { 1, 2, 3 }, new IteratorDoubleStream(DoubleIterator.of(sorted), true, null).distinct().toArray(),
                    "sorted distinct, run " + run);

            // only the elements 2 and 3 map to something
            final double[] sparse = N.concat(repeat(1, run), new double[] { 2 }, repeat(1, run), new double[] { 3 }, repeat(1, run));
            assertArrayEquals(new double[] { 2, -2, 3, -3 },
                    DoubleStream.of(DoubleIterator.of(sparse))
                            .flatmap(x -> x == 1 ? (run % 2 == 0 ? null : Collections.<Double> emptyList()) : Arrays.asList(x, -x))
                            .toArray(),
                    "flatmap, run " + run);
            assertEquals(Arrays.asList("2.0", "3.0"),
                    DoubleStream.of(DoubleIterator.of(sparse))
                            .flatmapToObj(x -> x == 1 ? Collections.<String> emptyList() : Arrays.asList(String.valueOf(x)))
                            .toList(),
                    "flatmapToObj, run " + run);
            assertEquals(3, DoubleStream.of(DoubleIterator.of(source)).distinct().count(), "distinct count, run " + run);
        }
    }

    @Test
    public void g31_u_distinctSourceEndsExactlyAtACheckBatch() {
        for (final int duplicates : new int[] { 1023, 1024, 1025, 2048 }) {
            final DoubleIteratorEx iter = DoubleStream.of(DoubleIterator.of(repeat(7, duplicates + 1))).distinct().iteratorEx();

            assertTrue(iter.hasNext());
            assertEquals(7, iter.nextDouble());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextDouble);

            final DoubleIteratorEx sortedIter = new IteratorDoubleStream(DoubleIterator.of(repeat(7, duplicates + 1)), true, null).distinct().iteratorEx();

            assertTrue(sortedIter.hasNext());
            assertEquals(7, sortedIter.nextDouble());
            assertFalse(sortedIter.hasNext());
            assertFalse(sortedIter.hasNext());
            assertThrows(NoSuchElementException.class, sortedIter::nextDouble);
        }

        // NaN and the two zeros across a check batch: all NaNs are one value, -0.0 and 0.0 are two
        final double[] special = N.concat(new double[] { Double.NaN, -0.0 }, repeat(Double.NaN, 1500), new double[] { 0.0 }, repeat(-0.0, 1500),
                new double[] { 1 });
        assertArrayEquals(new double[] { Double.NaN, -0.0, 0.0, 1 }, DoubleStream.of(DoubleIterator.of(special)).distinct().toArray());
    }

    @Test
    public void g31_u_topResultsAndMoreElementsThanACheckBatch() {
        assertArrayEquals(new double[] { 7, 8, 9 }, DoubleStream.of(DoubleIterator.of(5, 2, 8, 1, 9, 3, 7)).top(3).sorted().toArray());
        assertArrayEquals(new double[] { 1, 2, 3 },
                DoubleStream.of(DoubleIterator.of(5, 2, 8, 1, 9, 3, 7)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(new double[] { 7, 8, 9 }, DoubleStream.of(DoubleIterator.of(5, 2, 8, 1, 9, 3, 7)).sorted().top(3).toArray());

        final int n = 5000;
        final double[] values = new double[n];

        for (int i = 0; i < n; i++) {
            values[i] = (i * 7919) % n; // a permutation of 0 .. n - 1 (7919 is prime and does not divide n)
        }

        assertArrayEquals(new double[] { n - 3, n - 2, n - 1 }, DoubleStream.of(DoubleIterator.of(values)).top(3).sorted().toArray());
        assertArrayEquals(new double[] { 0, 1, 2 }, DoubleStream.of(DoubleIterator.of(values)).top(3, Comparator.reverseOrder()).sorted().toArray());
        assertArrayEquals(new double[] { n - 3, n - 2, n - 1 }, DoubleStream.of(DoubleIterator.of(values)).sorted().top(3).toArray());
        assertEquals(n, DoubleStream.of(DoubleIterator.of(values)).top(n + 10).count());
    }

    @Test
    public void g31_u_topStopsAfterCloseOnTheSameThread() {
        final List<Function<DoubleStream, DoubleStream>> tops = new ArrayList<>();
        tops.add(s -> s.top(2));
        tops.add(s -> s.top(2, Comparator.reverseOrder()));
        tops.add(s -> new IteratorDoubleStream(s.iteratorEx(), true, null).top(2));

        for (int i = 0; i < tops.size(); i++) {
            final DoubleStream top = tops.get(i).apply(DoubleStream.of(DoubleIterator.of(2, 5, 8)));
            final DoubleIteratorEx topIter = top.iteratorEx();
            assertTrue(topIter.hasNext(), "top " + i);
            top.close();
            assertFalse(topIter.hasNext(), "top " + i);
            assertThrows(NoSuchElementException.class, topIter::nextDouble, "top " + i);
            assertEquals(0, topIter.count(), "top " + i);

            // closed by an upstream callback while top(..) is still loading the source: nothing is emitted
            final int[] pulls = { 0 };
            final DoubleStream[] holder = new DoubleStream[1];
            holder[0] = tops.get(i).apply(DoubleStream.of(DoubleIterator.of(repeat(1, 3000))).onEach(value -> {
                if (++pulls[0] == 1500) {
                    holder[0].close();
                }
            }));
            assertFalse(holder[0].iteratorEx().hasNext(), "top " + i);
            assertTrue(pulls[0] >= 1500 && pulls[0] <= 1500 + 1024, "top " + i + " pulled " + pulls[0]);
        }
    }

    // ---- hint S20: cycled(rounds), bulk operation retried after the source failed during the first-round drain ----------

    /** 0, 1, .. n - 1; the pull of the element {@code failAt} throws once. */
    private static DoubleIterator failingOnce(final int n, final int failAt) {
        return new DoubleIterator() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < n;
            }

            @Override
            public double nextDouble() {
                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return cursor++;
            }
        };
    }

    @Test
    public void s20_cycledRounds_toArrayRetryAfterFailedDrainKeepsFirstRound() {
        try (DoubleStream stream = DoubleStream.of(failingOnce(5, 2)).cycled(3)) {
            final DoubleIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);

            assertArrayEquals(new double[] { 0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1, 2, 3, 4 }, iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void s20_cycledRounds_countRetryAfterFailedDrainAndPartialConsumption() {
        try (DoubleStream stream = DoubleStream.of(failingOnce(5, 3)).cycled(3)) {
            final DoubleIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextDouble());
            assertThrows(IllegalStateException.class, iter::count);

            // 1 of the 15 elements has been taken; the failed count() had read 1 and 2 without emitting them.
            assertEquals(14, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void s20_cycledRounds_elementWiseTraversalAndAdvanceAfterFailedDrain() {
        try (DoubleStream stream = DoubleStream.of(failingOnce(4, 2)).cycled(2)) {
            final DoubleIteratorEx iter = stream.iteratorEx();

            assertEquals(0, iter.nextDouble());
            assertThrows(IllegalStateException.class, iter::toList);

            // The element 1 was read by the failed toList(): it must still be the next element of the first round.
            final double[] rest = new double[7];
            int n = 0;

            while (iter.hasNext()) {
                rest[n++] = iter.nextDouble();
            }

            assertEquals(7, n);
            assertArrayEquals(new double[] { 1, 2, 3, 0, 1, 2, 3 }, rest);
        }

        try (DoubleStream stream = DoubleStream.of(failingOnce(4, 3)).cycled(3)) {
            final DoubleIteratorEx iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::count);

            iter.advance(2);
            assertTrue(iter.hasNext());
            assertArrayEquals(new double[] { 2, 3, 0, 1, 2, 3, 0, 1, 2, 3 }, iter.toArray());
        }

        // no failure: the bulk operations are as before
        assertArrayEquals(new double[] { 1, 2, 3, 1, 2, 3 }, DoubleStream.of(DoubleIterator.of(1, 2, 3)).cycled(2).toArray());
        assertEquals(9, DoubleStream.of(DoubleIterator.of(1, 2, 3)).cycled(3).count());
        assertArrayEquals(new double[] { 3, 1, 2, 3 }, DoubleStream.of(DoubleIterator.of(1, 2, 3)).cycled(2).skip(2).toArray());
        assertEquals(0, DoubleStream.of(DoubleIterator.of(new double[0])).cycled(4).count());
    }

    // ---- hint S13: appendIfEmpty(Supplier) ------------------------------------------------------------------------------

    @Test
    public void s13_appendIfEmpty_supplierNotInvokedWhenTheEmptinessProbeClosedTheStream() {
        final AtomicReference<Runnable> onProbe = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final DoubleIterator source = new DoubleIterator() {
            @Override
            public boolean hasNext() {
                onProbe.get().run();
                return false;
            }

            @Override
            public double nextDouble() {
                throw new NoSuchElementException();
            }
        };
        final DoubleStream stream = DoubleStream.of(source).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return DoubleStream.of(9d);
        });
        onProbe.set(stream::close);

        final DoubleIteratorEx iter = stream.iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(0, supplierCalls.get());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
        assertEquals(0, supplierCalls.get());
    }

    @Test
    public void s13_appendIfEmpty_upstreamCallbackReentersDuringTheEmptinessProbe() {
        final AtomicReference<DoubleIterator> downstream = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbackCloses = new AtomicInteger();
        final AtomicBoolean reentered = new AtomicBoolean();

        final DoubleIterator source = new DoubleIterator() {
            @Override
            public boolean hasNext() {
                if (reentered.compareAndSet(false, true)) {
                    assertTrue(downstream.get().hasNext()); // re-enters the iterator of the appendIfEmpty stream
                }

                return false;
            }

            @Override
            public double nextDouble() {
                throw new NoSuchElementException();
            }
        };

        final DoubleStream stream = DoubleStream.of(source).appendIfEmpty(() -> {
            final int call = supplierCalls.incrementAndGet();
            return DoubleStream.of(100d + call).onClose(fallbackCloses::incrementAndGet);
        });

        downstream.set(stream.iteratorEx());

        assertArrayEquals(new double[] { 101 }, downstream.get().toArray());
        assertEquals(1, supplierCalls.get());

        stream.close();

        assertEquals(1, fallbackCloses.get()); // every supplied fallback is closed

        // the regular paths are as before
        final AtomicInteger calls = new AtomicInteger();
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.of(DoubleIterator.of(1, 2)).appendIfEmpty(() -> {
            calls.incrementAndGet();
            return DoubleStream.of(9d);
        }).toArray());
        assertEquals(0, calls.get());
        assertArrayEquals(new double[] { 9 }, DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(() -> {
            calls.incrementAndGet();
            return DoubleStream.of(9d);
        }).toArray());
        assertEquals(1, calls.get());
        assertEquals(0, DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(() -> null).count());
        assertArrayEquals(new double[] { 6 }, DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(() -> DoubleStream.of(4d, 5d, 6d)).skip(2).toArray());
    }

    // ---- hint S14 (a), (b): flat-family stages and a close from user code they call ------------------------------------

    /** 1, 2, 3; the first hasNext() runs {@code onFirstProbe} and still answers true. */
    private static final class ClosingProbeSource extends DoubleIterator {
        Runnable onFirstProbe;
        int pulls = 0;
        private boolean probed = false;

        @Override
        public boolean hasNext() {
            if (!probed) {
                probed = true;
                onFirstProbe.run();
            }

            return pulls < 3;
        }

        @Override
        public double nextDouble() {
            return ++pulls;
        }
    }

    private static void assertNoElementIsReadAfterTheProbeClosedTheStream(final String stage,
            final Function<DoubleStream, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> op, final Function<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>, Iterator<?>> iteratorOf) {
        final ClosingProbeSource source = new ClosingProbeSource();
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = op.apply(DoubleStream.of(source));
        source.onFirstProbe = stream::close;

        assertFalse(iteratorOf.apply(stream).hasNext(), stage);
        assertEquals(0, source.pulls, stage + ": no element is read after hasNext() of the source closed the stream");
    }

    @Test
    public void s14a_noElementIsReadAfterTheSourceProbeClosedTheStream() {
        assertNoElementIsReadAfterTheProbeClosedTheStream("flatmap", s -> s.flatmap(d -> Arrays.asList(d, d)), DeepReview20261130G31Test::doubleIterator);
        assertNoElementIsReadAfterTheProbeClosedTheStream("flatMapArray", s -> s.flatMapArray(d -> new double[] { d, d }),
                DeepReview20261130G31Test::doubleIterator);
        assertNoElementIsReadAfterTheProbeClosedTheStream("flatmapToObj", s -> s.flatmapToObj(d -> Arrays.asList(d, d)),
                DeepReview20261130G31Test::objIterator);
        assertNoElementIsReadAfterTheProbeClosedTheStream("flatMapArrayToObj", s -> s.flatMapArrayToObj(d -> new Double[] { d, d }),
                DeepReview20261130G31Test::objIterator);
        assertNoElementIsReadAfterTheProbeClosedTheStream("mapMulti", s -> s.mapMulti((d, consumer) -> consumer.accept(d)),
                DeepReview20261130G31Test::doubleIterator);
    }

    /** A one-element collection that can run an action from isEmpty() or iterator() and counts what is asked of it. */
    private static final class ClosingCollection extends AbstractCollection<Double> {
        Runnable onIsEmpty;
        Runnable onIterator;
        int iteratorCalls = 0;
        int hasNextCalls = 0;

        @Override
        public boolean isEmpty() {
            if (onIsEmpty != null) {
                onIsEmpty.run();
            }

            return false;
        }

        @Override
        public int size() {
            return 1;
        }

        @Override
        public Iterator<Double> iterator() {
            iteratorCalls++;

            if (onIterator != null) {
                onIterator.run();
            }

            return new Iterator<>() {
                private boolean done = false;

                @Override
                public boolean hasNext() {
                    hasNextCalls++;
                    return !done;
                }

                @Override
                public Double next() {
                    done = true;
                    return 7d;
                }
            };
        }
    }

    @Test
    public void s14b_mappedCollectionThatClosesTheStreamIsNotAskedAnyFurther() {
        // isEmpty() closes: the iterator is not even obtained
        ClosingCollection mapped = new ClosingCollection();
        final ClosingCollection c1 = mapped;
        final DoubleStream s1 = DoubleStream.of(DoubleIterator.of(1, 2, 3)).flatmap(d -> c1);
        mapped.onIsEmpty = s1::close;
        assertFalse(s1.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);

        mapped = new ClosingCollection();
        final ClosingCollection c2 = mapped;
        final Stream<Double> s2 = DoubleStream.of(DoubleIterator.of(1, 2, 3)).flatmapToObj(d -> (Collection<Double>) c2);
        mapped.onIsEmpty = s2::close;
        assertFalse(s2.iteratorEx().hasNext());
        assertEquals(0, mapped.iteratorCalls);

        // iterator() closes: the iterator is not polled
        mapped = new ClosingCollection();
        final ClosingCollection c3 = mapped;
        final DoubleStream s3 = DoubleStream.of(DoubleIterator.of(1, 2, 3)).flatmap(d -> c3);
        mapped.onIterator = s3::close;
        assertFalse(s3.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);

        mapped = new ClosingCollection();
        final ClosingCollection c4 = mapped;
        final Stream<Double> s4 = DoubleStream.of(DoubleIterator.of(1, 2, 3)).flatmapToObj(d -> (Collection<Double>) c4);
        mapped.onIterator = s4::close;
        assertFalse(s4.iteratorEx().hasNext());
        assertEquals(1, mapped.iteratorCalls);
        assertEquals(0, mapped.hasNextCalls);

        // a collection that closes nothing is flattened as before
        assertArrayEquals(new double[] { 7, 7 }, DoubleStream.of(DoubleIterator.of(1, 2)).flatmap(d -> new ClosingCollection()).toArray());
    }

    // ---- hint S19: intersection drains the rest of the source in bulk once nothing can match any more -----------------

    @Test
    public void s19_intersectionAfterTheLastPossibleMatch() {
        final AtomicInteger seenUpstream = new AtomicInteger();

        // a stage without a bulk advance() still sees every element, as before
        assertArrayEquals(new double[] { 2 },
                DoubleStream.of(DoubleIterator.of(1, 2, 3, 4, 5, 2, 6)).onEach(d -> seenUpstream.incrementAndGet()).intersection(Arrays.asList(2d)).toArray());
        assertEquals(7, seenUpstream.get());

        assertArrayEquals(new double[] { 2, 2 }, DoubleStream.of(1, 2, 3, 4, 5, 2, 6).intersection(Arrays.asList(2d, 2d, 9d)).toArray());
        assertArrayEquals(new double[] { 2 }, DoubleStream.of(1, 2, 3, 4, 5, 2, 6).intersection(Arrays.asList(2d)).toArray());
        assertEquals(0, DoubleStream.of(1, 2, 3).intersection(Collections.emptyList()).count());
        assertEquals(0, DoubleStream.of(1, 2, 3).intersection(Arrays.asList("a", 1)).count());
        assertEquals(0, DoubleStream.of(DoubleIterator.of(1, 2, 3)).intersection(null).count());

        // element-wise traversal: the end is reported once the source is used up, and stays reported
        final DoubleIteratorEx iter = DoubleStream.of(DoubleIterator.of(5, 1, 5, 5)).intersection(Arrays.asList(5d)).iteratorEx();
        assertEquals(5, iter.nextDouble());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextDouble);
    }

    // ---- hint S18: bulk count()/toList()/toArray() of the filter and takeWhile stages ---------------------------------

    @Test
    public void s18_filterAndTakeWhileBulkOperations() {
        final double[] source = { 5, 1, 6, 2, 7, 3, 8, 4 };

        assertEquals(4, new IteratorDoubleStream(DoubleIterator.of(source)).filter(d -> d > 4).count());
        assertArrayEquals(new double[] { 5, 6, 7, 8 }, new IteratorDoubleStream(DoubleIterator.of(source)).filter(d -> d > 4).toArray());
        assertEquals("[5.0, 6.0, 7.0, 8.0]", new IteratorDoubleStream(DoubleIterator.of(source)).filter(d -> d > 4).toDoubleList().toString());
        assertEquals(0, new IteratorDoubleStream(DoubleIterator.of(source)).filter(d -> d > 9).count());
        assertEquals(0, new IteratorDoubleStream(DoubleIterator.of(source)).filter(d -> d > 9).toArray().length);

        assertEquals(1, new IteratorDoubleStream(DoubleIterator.of(source)).takeWhile(d -> d > 4).count());
        assertArrayEquals(new double[] { 1, 2 }, new IteratorDoubleStream(DoubleIterator.of(1, 2, 9, 1)).takeWhile(d -> d < 3).toArray());
        assertEquals("[1.0, 2.0]", new IteratorDoubleStream(DoubleIterator.of(1, 2, 9, 1)).takeWhile(d -> d < 3).toDoubleList().toString());
        assertEquals(4, new IteratorDoubleStream(DoubleIterator.of(1, 2, 2, 1)).takeWhile(d -> d < 3).count());
        assertEquals(0, new IteratorDoubleStream(DoubleIterator.of(9, 1)).takeWhile(d -> d < 3).toArray().length);

        // after partial iteration, with an element buffered by hasNext()
        DoubleIteratorEx iter = new IteratorDoubleStream(DoubleIterator.of(source)).filter(d -> d > 4).iteratorEx();
        assertEquals(5, iter.nextDouble());
        assertTrue(iter.hasNext());
        assertArrayEquals(new double[] { 6, 7, 8 }, iter.toArray());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());

        iter = new IteratorDoubleStream(DoubleIterator.of(source)).filter(d -> d > 4).iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(4, iter.count());
        assertFalse(iter.hasNext());

        iter = new IteratorDoubleStream(DoubleIterator.of(1, 2, 2, 9, 1)).takeWhile(d -> d < 3).iteratorEx();
        assertEquals(1, iter.nextDouble());
        assertTrue(iter.hasNext());
        assertEquals(2, iter.count());
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toArray().length);

        // the element that ends takeWhile is consumed, the one after it is not (as with element-wise traversal)
        final DoubleIterator src = DoubleIterator.of(1, 2, 9, 4);
        assertEquals(2, new IteratorDoubleStream(src).takeWhile(d -> d < 3).iteratorEx().count());
        assertEquals(4, src.nextDouble());

        // a failing predicate consumes only the failing element; the stage can be used again afterwards
        final AtomicBoolean fail = new AtomicBoolean(true);
        final DoubleIterator src2 = DoubleIterator.of(5, 6, 0, 7, 8);
        final DoubleIteratorEx filtered = new IteratorDoubleStream(src2).filter(d -> {
            if (d == 0 && fail.getAndSet(false)) {
                throw new IllegalStateException("predicate");
            }

            return d > 4;
        }).iteratorEx();
        assertThrows(IllegalStateException.class, filtered::count);
        assertArrayEquals(new double[] { 7, 8 }, filtered.toArray());

        fail.set(true);
        final DoubleIterator src3 = DoubleIterator.of(1, 2, 0, 1, 9);
        final DoubleIteratorEx taken = new IteratorDoubleStream(src3).takeWhile(d -> {
            if (d == 0 && fail.getAndSet(false)) {
                throw new IllegalStateException("predicate");
            }

            return d < 3;
        }).iteratorEx();
        assertThrows(IllegalStateException.class, taken::toList);
        assertEquals(1, taken.count());
        assertEquals(false, src3.hasNext());
    }
}
