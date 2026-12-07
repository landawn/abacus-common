package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Tests added by the deep review of 2026-11-30 (group G33: ParallelArrayDoubleStream, ParallelIteratorDoubleStream).
 */
public class DeepReview20261130G33Test extends TestBase {

    private static double[] range(final int n) {
        final double[] a = new double[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static double[] sorted(final double[] a) {
        final double[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    private static DoubleStream parallelArray(final double[] a, final int fromIndex, final int toIndex, final int maxThreadNum,
            final SplitStrategy splitStrategy) {
        return new ParallelArrayDoubleStream(a, fromIndex, toIndex, false, maxThreadNum, splitStrategy, null, false, null);
    }

    // ---- ParallelArrayDoubleStream.dropWhile: pins of the prefix handling (hold for the r169 code and for open/lockfree-dropWhile.patch) ----

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testParallelArrayDropWhile_sameElementsAsSequential() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final int n : new int[] { 2, 3, 7, 64, 1000 }) {
                final double[] base = range(n + 4);

                for (final int threads : new int[] { 2, 3, 8 }) {
                    for (final int boundary : new int[] { -1, 0, 1, n / 2, n - 1, n, n + 10 }) {
                        // The stream covers base[2 .. n + 2), i.e. the values 2 .. n + 1.
                        final double limit = boundary + 2;
                        final double[] expected = DoubleStream.of(base, 2, n + 2).dropWhile(d -> d < limit).toArray();
                        final double[] actual = parallelArray(base, 2, n + 2, threads, strategy).dropWhile(d -> d < limit).toArray();

                        assertArrayEquals(expected, sorted(actual), strategy + " n=" + n + " threads=" + threads + " boundary=" + boundary);
                    }
                }
            }
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testParallelArrayDropWhile_prefixIsTestedOnceInEncounterOrder() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final double[] a = range(5000);
            final List<Double> tested = Collections.synchronizedList(new ArrayList<>());

            final double[] actual = parallelArray(a, 0, a.length, 8, strategy).dropWhile(d -> {
                tested.add(d);
                return d < 3000;
            }).toArray();

            // The leading run and the first retained element are tested by one worker at a time, in encounter order;
            // nothing after the boundary element is tested.
            assertEquals(3001, tested.size(), strategy.toString());

            for (int i = 0; i <= 3000; i++) {
                assertEquals(i, tested.get(i).doubleValue(), 0d, strategy.toString());
            }

            assertArrayEquals(Arrays.copyOfRange(a, 3000, 5000), sorted(actual), 0d, strategy.toString());
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testParallelArrayDropWhile_failureInPrefixStopsAllWorkers() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final double[] a = range(10_000);
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException("prefix");

            final DoubleStream stream = parallelArray(a, 0, a.length, 4, strategy).onClose(closed::incrementAndGet).dropWhile(d -> {
                calls.incrementAndGet();

                if (d == 50) {
                    throw failure;
                }

                return true;
            });

            assertSame(failure, assertThrows(IllegalStateException.class, stream::toArray), strategy.toString());
            // Elements 0..50 were tested; no worker tests (or emits) anything after the failing element.
            assertEquals(51, calls.get(), strategy.toString());
            assertEquals(1, closed.get(), strategy.toString());
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testParallelArrayDropWhile_errorIsNotWrapped() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final double[] a = range(1000);
            final AssertionError failure = new AssertionError("fatal");

            final DoubleStream stream = parallelArray(a, 0, a.length, 4, strategy).dropWhile(d -> {
                if (d == 10) {
                    throw failure;
                }

                return true;
            });

            assertSame(failure, assertThrows(AssertionError.class, stream::sum), strategy.toString());
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testParallelArrayDropWhile_closeWhileDroppingStopsThePredicate() throws Exception {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final double[] a = range(1_000_000);
            final AtomicInteger calls = new AtomicInteger();
            final CountDownLatch reached = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);

            // Every element matches, so the worker that owns the prefix keeps dropping until the stream is closed.
            final DoubleStream stream = parallelArray(a, 0, a.length, 4, strategy).dropWhile(d -> {
                if (calls.incrementAndGet() == 100) {
                    reached.countDown();

                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                return true;
            });

            final DoubleIterator iter = stream.iterator();
            final Thread consumer = new Thread(() -> {
                try {
                    iter.hasNext();
                } catch (final RuntimeException e) {
                    // closed underneath the consumer: either outcome is fine for this test
                }
            });
            consumer.setDaemon(true);
            consumer.start();

            assertTrue(reached.await(30, TimeUnit.SECONDS), strategy.toString());
            stream.close();
            release.countDown();
            consumer.join(30_000);
            assertFalse(consumer.isAlive(), strategy.toString());

            // The worker blocked in call #100 sees the stop flag before it claims another element; nothing else is tested.
            assertEquals(100, calls.get(), strategy.toString());
        }
    }

    // ---- ParallelArrayDoubleStream.zipWith: the worker count is derived from the array lengths and can be 0 ----

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testParallelArrayZipWith_emptyArrayPartnerNeedsNoWorker() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final double[] a = range(100);
            final double[] none = new double[0];
            final AtomicInteger closed = new AtomicInteger();

            // min(maxThreadNum, pairs) == 0 workers: the result is empty and both sources are closed.
            assertEquals(0,
                    parallelArray(a, 0, a.length, 4, strategy).onClose(closed::incrementAndGet)
                            .zipWith(DoubleStream.of(none).onClose(closed::incrementAndGet), (x, y) -> x + y)
                            .count(),
                    strategy.toString());
            assertEquals(2, closed.get(), strategy.toString());

            assertEquals(0, parallelArray(a, 0, a.length, 4, strategy).zipWith(DoubleStream.of(a), DoubleStream.of(none), (x, y, z) -> x + y + z).count(),
                    strategy.toString());

            // Padded zips: only when every array is empty is there nothing to zip.
            assertEquals(0, parallelArray(none, 0, 0, 4, strategy).zipWith(DoubleStream.of(none), -1, -2, (x, y) -> x + y).count(), strategy.toString());
            assertEquals(0,
                    parallelArray(none, 0, 0, 4, strategy).zipWith(DoubleStream.of(none), DoubleStream.of(none), -1, -2, -3, (x, y, z) -> x + y + z).count(),
                    strategy.toString());

            final double[] padded = parallelArray(a, 0, a.length, 4, strategy).zipWith(DoubleStream.of(none), -1, 1000, (x, y) -> x + y).toArray();
            final double[] expected = range(100);

            for (int i = 0; i < expected.length; i++) {
                expected[i] += 1000;
            }

            assertArrayEquals(expected, sorted(padded), 0d, strategy.toString());

            final double[] paddedLeft = parallelArray(none, 0, 0, 4, strategy).zipWith(DoubleStream.of(a), 1000, -1, (x, y) -> x + y).toArray();
            assertArrayEquals(expected, sorted(paddedLeft), 0d, strategy.toString());
        }
    }

    // The non-padded zipWith overloads now document it too: pairs are formed in encounter order, results are published
    // concurrently. The zip function of the first pair is held back until the consumer has received another result.
    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    public void testParallelArrayZipWith_outputOrderIsNotTheEncounterOrder() throws Exception {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            for (final boolean threeWay : new boolean[] { false, true }) {
                final double[] a = range(200);
                final CountDownLatch otherResultConsumed = new CountDownLatch(1);
                final DoubleStream receiver = parallelArray(a, 0, a.length, 4, strategy);

                try (DoubleStream zipped = threeWay ? receiver.zipWith(DoubleStream.of(a), DoubleStream.of(a), (x, y, z) -> {
                    if (x == 0) {
                        awaitQuietly(otherResultConsumed);
                    }

                    return x + y + z;
                }) : receiver.zipWith(DoubleStream.of(a), (x, y) -> {
                    if (x == 0) {
                        awaitQuietly(otherResultConsumed);
                    }

                    return x + y + x;
                })) {
                    final DoubleIterator iter = zipped.iterator();
                    final double[] actual = new double[a.length];
                    int count = 0;

                    while (iter.hasNext()) {
                        actual[count++] = iter.nextDouble();
                        otherResultConsumed.countDown();
                    }

                    final String msg = strategy + " threeWay=" + threeWay;
                    assertEquals(a.length, count, msg);
                    // The result of the first pair (0) was still being computed when another result arrived.
                    assertTrue(actual[0] != 0, msg);

                    final double[] expected = new double[a.length];

                    for (int i = 0; i < expected.length; i++) {
                        expected[i] = 3d * i;
                    }

                    assertArrayEquals(expected, sorted(actual), 0d, msg);
                }
            }
        }
    }

    private static void awaitQuietly(final CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testParallelArrayDropWhile_nothingRetainedAndEverythingRetained() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final double[] a = range(257);

            assertEquals(0, parallelArray(a, 0, a.length, 4, strategy).dropWhile(d -> true).count(), strategy.toString());
            assertArrayEquals(a, sorted(parallelArray(a, 0, a.length, 4, strategy).dropWhile(d -> false).toArray()), 0d, strategy.toString());
            // A slice of the array: elements outside [fromIndex, toIndex) are neither tested nor emitted.
            assertArrayEquals(new double[] { 12, 13, 14 }, sorted(parallelArray(a, 10, 15, 3, strategy).dropWhile(d -> {
                assertTrue(d >= 10 && d < 15);
                return d < 12;
            }).toArray()), 0d, strategy.toString());
        }
    }
}
