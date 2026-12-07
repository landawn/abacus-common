package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.function.ByteBinaryOperator;
import com.landawn.abacus.util.function.ByteTernaryOperator;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharTernaryOperator;
import com.landawn.abacus.util.function.DoubleBinaryOperator;
import com.landawn.abacus.util.function.DoubleTernaryOperator;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatTernaryOperator;
import com.landawn.abacus.util.function.LongBinaryOperator;
import com.landawn.abacus.util.function.LongTernaryOperator;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortTernaryOperator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Ports the Int-only wave-7 regression tests ({@code ParallelArrayIntStreamTest} and {@code ParallelIteratorIntStreamTest}
 * {@code testWave7Fixes_*}) to the Long, Float, Double, Short, Char and Byte parallel array and parallel iterator streams:
 * dropWhile predicate failure, padded zipWith on an inline executor, groupTo with a null container, findLast slice order
 * in ARRAY mode, all zipWith overloads on an inline executor, and infinite generate(...) workers stopping promptly.
 * Every scenario that could hang runs under {@code assertTimeoutPreemptively}, so a regression fails instead of hanging.
 */
public class ReviewFixes20261126ParallelSiblingTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    // ---------------------------------------------------------------------------------------------------------------
    // Long: ParallelArrayLongStream / ParallelIteratorLongStream
    // ---------------------------------------------------------------------------------------------------------------

    // Pins ParallelArrayLongStream.dropWhile: a throwing predicate ends the shared cursor, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelArrayLongDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final LongStream s = LongStream.of(longRange(1, 9)).parallel(4, pool);
                    assertTrue(s instanceof ParallelArrayLongStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelIteratorLongStream.dropWhile: a throwing predicate stops the shared source, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelIteratorLongDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final LongStream s = LongStream.of(LongIterator.of(longRange(1, 9))).parallel(4, pool);
                    assertTrue(s instanceof ParallelIteratorLongStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelArrayLongStream padded zipWith (2-/3-way): completes on an inline executor with > 200 elements, also from 1 element.
    @Test
    public void testParallelArrayLongPaddedZipWithInlineExecutorAndSingleElementSource() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final LongBinaryOperator op2 = Long::sum;
            final LongTernaryOperator op3 = (a, b, c) -> a + b + c;
            final long none = 0L;
            final long[] big = longRange(0, 250);
            final long[] one = { 10L };

            final LongStream single = LongStream.of(one).parallel(2, Runnable::run);
            assertTrue(single instanceof ParallelArrayLongStream, single.getClass().getName());
            final long[] zippedInline = single.zipWith(LongStream.of(big), none, none, op2).sorted().toArray();
            assertEquals(250, zippedInline.length);
            assertArrayEquals(LongStream.of(one).zipWith(LongStream.of(big), none, none, op2).sorted().toArray(), zippedInline);

            final long[] zippedBigInline = LongStream.of(big).parallel(2, Runnable::run).zipWith(LongStream.of(one), none, none, op2).sorted().toArray();
            assertEquals(250, zippedBigInline.length);
            assertArrayEquals(LongStream.of(big).zipWith(LongStream.of(one), none, none, op2).sorted().toArray(), zippedBigInline);

            final long[] zipped3Inline = LongStream.of(big)
                    .parallel(2, Runnable::run)
                    .zipWith(LongStream.of(big), LongStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3Inline.length);
            assertArrayEquals(LongStream.of(big).zipWith(LongStream.of(big), LongStream.of(big), none, none, none, op3).sorted().toArray(), zipped3Inline);

            final long[] zipped3SingleInline = LongStream.of(one)
                    .parallel(2, Runnable::run)
                    .zipWith(LongStream.of(big), LongStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3SingleInline.length);
            assertArrayEquals(LongStream.of(one).zipWith(LongStream.of(big), LongStream.of(big), none, none, none, op3).sorted().toArray(),
                    zipped3SingleInline);
        });
    }

    // Pins ParallelArrayLongStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelArrayLongGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final LongStream s = LongStream.of(longRange(1, 9)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build());
        assertTrue(s instanceof ParallelArrayLongStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Long, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelIteratorLongStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelIteratorLongGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final LongStream s = LongStream.of(LongIterator.of(longRange(1, 9))).parallel(2);
        assertTrue(s instanceof ParallelIteratorLongStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Long, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelArrayLongStream.findLast ARRAY mode: slices go last-to-first, so an inline executor never scans the first slice.
    @Test
    public void testParallelArrayLongFindLastArrayModeInlineExecutorScansLastSliceFirst() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final LongStream s = LongStream.of(longRange(0, 250))
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).executor((Executor) Runnable::run).build());
            assertTrue(s instanceof ParallelArrayLongStream, s.getClass().getName());
            assertEquals(249L, s.findLast(x -> {
                if (x == 0) {
                    throw new IllegalStateException("findLast scanned the first slice");
                }
                return x >= 200;
            }).get());
        });
    }

    // Pins ParallelIteratorLongStream zipWith: all four overloads complete on an inline executor with more elements than the buffer holds.
    @Test
    public void testParallelIteratorLongZipWithAllOverloadsInlineExecutor() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final LongBinaryOperator op2 = Long::sum;
            final LongTernaryOperator op3 = (a, b, c) -> a + b + c;
            final long none = 0L;
            final int n = 250;
            final long[] data = longRange(0, n);
            final long[] one = { 1L };
            final long[] two = { 2L, 3L };

            final LongStream source = LongStream.of(LongIterator.of(data)).parallel(2, Runnable::run);
            assertTrue(source instanceof ParallelIteratorLongStream, source.getClass().getName());
            final long[] zipped = source.zipWith(LongStream.of(LongIterator.of(data)), op2).sorted().toArray();
            assertEquals(n, zipped.length);
            assertArrayEquals(LongStream.of(data).zipWith(LongStream.of(data), op2).sorted().toArray(), zipped);

            final long[] zipped3 = LongStream.of(LongIterator.of(data))
                    .parallel(2, Runnable::run)
                    .zipWith(LongStream.of(LongIterator.of(data)), LongStream.of(LongIterator.of(data)), op3)
                    .sorted()
                    .toArray();
            assertEquals(n, zipped3.length);
            assertArrayEquals(LongStream.of(data).zipWith(LongStream.of(data), LongStream.of(data), op3).sorted().toArray(), zipped3);

            final long[] padded = LongStream.of(LongIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(LongStream.of(LongIterator.of(data)), none, none, op2)
                    .sorted()
                    .toArray();
            assertEquals(n, padded.length);
            assertArrayEquals(LongStream.of(one).zipWith(LongStream.of(data), none, none, op2).sorted().toArray(), padded);

            final long[] padded3 = LongStream.of(LongIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(LongStream.of(LongIterator.of(two)), LongStream.of(LongIterator.of(data)), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(n, padded3.length);
            assertArrayEquals(LongStream.of(one).zipWith(LongStream.of(two), LongStream.of(data), none, none, none, op3).sorted().toArray(), padded3);
        });
    }

    // Pins ParallelIteratorLongStream filter/flatMapArray/flatMap: workers on an infinite generate(...) stop on first() and on failure.
    @Test
    public void testParallelIteratorLongInfiniteWorkersStopOnFirstAndFailure() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final AtomicBoolean once = new AtomicBoolean(true);
                final LongStream generated = LongStream.generate(() -> once.compareAndSet(true, false) ? 1L : 0L).parallel(2, pool);
                assertTrue(generated instanceof ParallelIteratorLongStream, generated.getClass().getName());
                assertEquals(1L, generated.filter(v -> v == 1).first().get());

                final AtomicBoolean onceArr = new AtomicBoolean(true);
                assertEquals(7L,
                        LongStream.generate(() -> onceArr.compareAndSet(true, false) ? 7L : 0L)
                                .parallel(2, pool)
                                .flatMapArray(v -> v == 7 ? new long[] { 7L } : N.EMPTY_LONG_ARRAY)
                                .first()
                                .get());

                final AtomicBoolean onceFail = new AtomicBoolean(true);
                final LongStream failingFlatMap = LongStream.generate(() -> 1L).parallel(2, pool).flatMap(v -> {
                    if (onceFail.compareAndSet(true, false)) {
                        throw new RuntimeException("worker boom");
                    }
                    return LongStream.empty();
                });
                assertThrows(RuntimeException.class, () -> failingFlatMap.iterator().hasNext());

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers on infinite parallel iterator stages must stop promptly on close/failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Float: ParallelArrayFloatStream / ParallelIteratorFloatStream
    // ---------------------------------------------------------------------------------------------------------------

    // Pins ParallelArrayFloatStream.dropWhile: a throwing predicate ends the shared cursor, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelArrayFloatDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final FloatStream s = FloatStream.of(floatRange(1, 9)).parallel(4, pool);
                    assertTrue(s instanceof ParallelArrayFloatStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelIteratorFloatStream.dropWhile: a throwing predicate stops the shared source, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelIteratorFloatDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final FloatStream s = FloatStream.of(FloatIterator.of(floatRange(1, 9))).parallel(4, pool);
                    assertTrue(s instanceof ParallelIteratorFloatStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelArrayFloatStream padded zipWith (2-/3-way): completes on an inline executor with > 200 elements, also from 1 element.
    @Test
    public void testParallelArrayFloatPaddedZipWithInlineExecutorAndSingleElementSource() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final FloatBinaryOperator op2 = Float::sum;
            final FloatTernaryOperator op3 = (a, b, c) -> a + b + c;
            final float none = 0f;
            final float[] big = floatRange(0, 250);
            final float[] one = { 10f };

            final FloatStream single = FloatStream.of(one).parallel(2, Runnable::run);
            assertTrue(single instanceof ParallelArrayFloatStream, single.getClass().getName());
            final float[] zippedInline = single.zipWith(FloatStream.of(big), none, none, op2).sorted().toArray();
            assertEquals(250, zippedInline.length);
            assertArrayEquals(FloatStream.of(one).zipWith(FloatStream.of(big), none, none, op2).sorted().toArray(), zippedInline);

            final float[] zippedBigInline = FloatStream.of(big).parallel(2, Runnable::run).zipWith(FloatStream.of(one), none, none, op2).sorted().toArray();
            assertEquals(250, zippedBigInline.length);
            assertArrayEquals(FloatStream.of(big).zipWith(FloatStream.of(one), none, none, op2).sorted().toArray(), zippedBigInline);

            final float[] zipped3Inline = FloatStream.of(big)
                    .parallel(2, Runnable::run)
                    .zipWith(FloatStream.of(big), FloatStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3Inline.length);
            assertArrayEquals(FloatStream.of(big).zipWith(FloatStream.of(big), FloatStream.of(big), none, none, none, op3).sorted().toArray(), zipped3Inline);

            final float[] zipped3SingleInline = FloatStream.of(one)
                    .parallel(2, Runnable::run)
                    .zipWith(FloatStream.of(big), FloatStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3SingleInline.length);
            assertArrayEquals(FloatStream.of(one).zipWith(FloatStream.of(big), FloatStream.of(big), none, none, none, op3).sorted().toArray(),
                    zipped3SingleInline);
        });
    }

    // Pins ParallelArrayFloatStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelArrayFloatGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final FloatStream s = FloatStream.of(floatRange(1, 9)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build());
        assertTrue(s instanceof ParallelArrayFloatStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Float, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelIteratorFloatStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelIteratorFloatGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final FloatStream s = FloatStream.of(FloatIterator.of(floatRange(1, 9))).parallel(2);
        assertTrue(s instanceof ParallelIteratorFloatStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Float, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelArrayFloatStream.findLast ARRAY mode: slices go last-to-first, so an inline executor never scans the first slice.
    @Test
    public void testParallelArrayFloatFindLastArrayModeInlineExecutorScansLastSliceFirst() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final FloatStream s = FloatStream.of(floatRange(0, 250))
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).executor((Executor) Runnable::run).build());
            assertTrue(s instanceof ParallelArrayFloatStream, s.getClass().getName());
            assertEquals(249f, s.findLast(x -> {
                if (x == 0) {
                    throw new IllegalStateException("findLast scanned the first slice");
                }
                return x >= 200;
            }).get());
        });
    }

    // Pins ParallelIteratorFloatStream zipWith: all four overloads complete on an inline executor with more elements than the buffer holds.
    @Test
    public void testParallelIteratorFloatZipWithAllOverloadsInlineExecutor() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final FloatBinaryOperator op2 = Float::sum;
            final FloatTernaryOperator op3 = (a, b, c) -> a + b + c;
            final float none = 0f;
            final int n = 250;
            final float[] data = floatRange(0, n);
            final float[] one = { 1f };
            final float[] two = { 2f, 3f };

            final FloatStream source = FloatStream.of(FloatIterator.of(data)).parallel(2, Runnable::run);
            assertTrue(source instanceof ParallelIteratorFloatStream, source.getClass().getName());
            final float[] zipped = source.zipWith(FloatStream.of(FloatIterator.of(data)), op2).sorted().toArray();
            assertEquals(n, zipped.length);
            assertArrayEquals(FloatStream.of(data).zipWith(FloatStream.of(data), op2).sorted().toArray(), zipped);

            final float[] zipped3 = FloatStream.of(FloatIterator.of(data))
                    .parallel(2, Runnable::run)
                    .zipWith(FloatStream.of(FloatIterator.of(data)), FloatStream.of(FloatIterator.of(data)), op3)
                    .sorted()
                    .toArray();
            assertEquals(n, zipped3.length);
            assertArrayEquals(FloatStream.of(data).zipWith(FloatStream.of(data), FloatStream.of(data), op3).sorted().toArray(), zipped3);

            final float[] padded = FloatStream.of(FloatIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(FloatStream.of(FloatIterator.of(data)), none, none, op2)
                    .sorted()
                    .toArray();
            assertEquals(n, padded.length);
            assertArrayEquals(FloatStream.of(one).zipWith(FloatStream.of(data), none, none, op2).sorted().toArray(), padded);

            final float[] padded3 = FloatStream.of(FloatIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(FloatStream.of(FloatIterator.of(two)), FloatStream.of(FloatIterator.of(data)), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(n, padded3.length);
            assertArrayEquals(FloatStream.of(one).zipWith(FloatStream.of(two), FloatStream.of(data), none, none, none, op3).sorted().toArray(), padded3);
        });
    }

    // Pins ParallelIteratorFloatStream filter/flatMapArray/flatMap: workers on an infinite generate(...) stop on first() and on failure.
    @Test
    public void testParallelIteratorFloatInfiniteWorkersStopOnFirstAndFailure() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final AtomicBoolean once = new AtomicBoolean(true);
                final FloatStream generated = FloatStream.generate(() -> once.compareAndSet(true, false) ? 1f : 0f).parallel(2, pool);
                assertTrue(generated instanceof ParallelIteratorFloatStream, generated.getClass().getName());
                assertEquals(1f, generated.filter(v -> v == 1).first().get());

                final AtomicBoolean onceArr = new AtomicBoolean(true);
                assertEquals(7f,
                        FloatStream.generate(() -> onceArr.compareAndSet(true, false) ? 7f : 0f)
                                .parallel(2, pool)
                                .flatMapArray(v -> v == 7 ? new float[] { 7f } : N.EMPTY_FLOAT_ARRAY)
                                .first()
                                .get());

                final AtomicBoolean onceFail = new AtomicBoolean(true);
                final FloatStream failingFlatMap = FloatStream.generate(() -> 1f).parallel(2, pool).flatMap(v -> {
                    if (onceFail.compareAndSet(true, false)) {
                        throw new RuntimeException("worker boom");
                    }
                    return FloatStream.empty();
                });
                assertThrows(RuntimeException.class, () -> failingFlatMap.iterator().hasNext());

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers on infinite parallel iterator stages must stop promptly on close/failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Double: ParallelArrayDoubleStream / ParallelIteratorDoubleStream
    // ---------------------------------------------------------------------------------------------------------------

    // Pins ParallelArrayDoubleStream.dropWhile: a throwing predicate ends the shared cursor, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelArrayDoubleDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final DoubleStream s = DoubleStream.of(doubleRange(1, 9)).parallel(4, pool);
                    assertTrue(s instanceof ParallelArrayDoubleStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelIteratorDoubleStream.dropWhile: a throwing predicate stops the shared source, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelIteratorDoubleDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final DoubleStream s = DoubleStream.of(DoubleIterator.of(doubleRange(1, 9))).parallel(4, pool);
                    assertTrue(s instanceof ParallelIteratorDoubleStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelArrayDoubleStream padded zipWith (2-/3-way): completes on an inline executor with > 200 elements, also from 1 element.
    @Test
    public void testParallelArrayDoublePaddedZipWithInlineExecutorAndSingleElementSource() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final DoubleBinaryOperator op2 = Double::sum;
            final DoubleTernaryOperator op3 = (a, b, c) -> a + b + c;
            final double none = 0d;
            final double[] big = doubleRange(0, 250);
            final double[] one = { 10d };

            final DoubleStream single = DoubleStream.of(one).parallel(2, Runnable::run);
            assertTrue(single instanceof ParallelArrayDoubleStream, single.getClass().getName());
            final double[] zippedInline = single.zipWith(DoubleStream.of(big), none, none, op2).sorted().toArray();
            assertEquals(250, zippedInline.length);
            assertArrayEquals(DoubleStream.of(one).zipWith(DoubleStream.of(big), none, none, op2).sorted().toArray(), zippedInline);

            final double[] zippedBigInline = DoubleStream.of(big).parallel(2, Runnable::run).zipWith(DoubleStream.of(one), none, none, op2).sorted().toArray();
            assertEquals(250, zippedBigInline.length);
            assertArrayEquals(DoubleStream.of(big).zipWith(DoubleStream.of(one), none, none, op2).sorted().toArray(), zippedBigInline);

            final double[] zipped3Inline = DoubleStream.of(big)
                    .parallel(2, Runnable::run)
                    .zipWith(DoubleStream.of(big), DoubleStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3Inline.length);
            assertArrayEquals(DoubleStream.of(big).zipWith(DoubleStream.of(big), DoubleStream.of(big), none, none, none, op3).sorted().toArray(),
                    zipped3Inline);

            final double[] zipped3SingleInline = DoubleStream.of(one)
                    .parallel(2, Runnable::run)
                    .zipWith(DoubleStream.of(big), DoubleStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3SingleInline.length);
            assertArrayEquals(DoubleStream.of(one).zipWith(DoubleStream.of(big), DoubleStream.of(big), none, none, none, op3).sorted().toArray(),
                    zipped3SingleInline);
        });
    }

    // Pins ParallelArrayDoubleStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelArrayDoubleGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final DoubleStream s = DoubleStream.of(doubleRange(1, 9))
                .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build());
        assertTrue(s instanceof ParallelArrayDoubleStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Double, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelIteratorDoubleStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelIteratorDoubleGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final DoubleStream s = DoubleStream.of(DoubleIterator.of(doubleRange(1, 9))).parallel(2);
        assertTrue(s instanceof ParallelIteratorDoubleStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Double, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelArrayDoubleStream.findLast ARRAY mode: slices go last-to-first, so an inline executor never scans the first slice.
    @Test
    public void testParallelArrayDoubleFindLastArrayModeInlineExecutorScansLastSliceFirst() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final DoubleStream s = DoubleStream.of(doubleRange(0, 250))
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).executor((Executor) Runnable::run).build());
            assertTrue(s instanceof ParallelArrayDoubleStream, s.getClass().getName());
            assertEquals(249d, s.findLast(x -> {
                if (x == 0) {
                    throw new IllegalStateException("findLast scanned the first slice");
                }
                return x >= 200;
            }).get());
        });
    }

    // Pins ParallelIteratorDoubleStream zipWith: all four overloads complete on an inline executor with more elements than the buffer holds.
    @Test
    public void testParallelIteratorDoubleZipWithAllOverloadsInlineExecutor() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final DoubleBinaryOperator op2 = Double::sum;
            final DoubleTernaryOperator op3 = (a, b, c) -> a + b + c;
            final double none = 0d;
            final int n = 250;
            final double[] data = doubleRange(0, n);
            final double[] one = { 1d };
            final double[] two = { 2d, 3d };

            final DoubleStream source = DoubleStream.of(DoubleIterator.of(data)).parallel(2, Runnable::run);
            assertTrue(source instanceof ParallelIteratorDoubleStream, source.getClass().getName());
            final double[] zipped = source.zipWith(DoubleStream.of(DoubleIterator.of(data)), op2).sorted().toArray();
            assertEquals(n, zipped.length);
            assertArrayEquals(DoubleStream.of(data).zipWith(DoubleStream.of(data), op2).sorted().toArray(), zipped);

            final double[] zipped3 = DoubleStream.of(DoubleIterator.of(data))
                    .parallel(2, Runnable::run)
                    .zipWith(DoubleStream.of(DoubleIterator.of(data)), DoubleStream.of(DoubleIterator.of(data)), op3)
                    .sorted()
                    .toArray();
            assertEquals(n, zipped3.length);
            assertArrayEquals(DoubleStream.of(data).zipWith(DoubleStream.of(data), DoubleStream.of(data), op3).sorted().toArray(), zipped3);

            final double[] padded = DoubleStream.of(DoubleIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(DoubleStream.of(DoubleIterator.of(data)), none, none, op2)
                    .sorted()
                    .toArray();
            assertEquals(n, padded.length);
            assertArrayEquals(DoubleStream.of(one).zipWith(DoubleStream.of(data), none, none, op2).sorted().toArray(), padded);

            final double[] padded3 = DoubleStream.of(DoubleIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(DoubleStream.of(DoubleIterator.of(two)), DoubleStream.of(DoubleIterator.of(data)), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(n, padded3.length);
            assertArrayEquals(DoubleStream.of(one).zipWith(DoubleStream.of(two), DoubleStream.of(data), none, none, none, op3).sorted().toArray(), padded3);
        });
    }

    // Pins ParallelIteratorDoubleStream filter/flatMapArray/flatMap: workers on an infinite generate(...) stop on first() and on failure.
    @Test
    public void testParallelIteratorDoubleInfiniteWorkersStopOnFirstAndFailure() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final AtomicBoolean once = new AtomicBoolean(true);
                final DoubleStream generated = DoubleStream.generate(() -> once.compareAndSet(true, false) ? 1d : 0d).parallel(2, pool);
                assertTrue(generated instanceof ParallelIteratorDoubleStream, generated.getClass().getName());
                assertEquals(1d, generated.filter(v -> v == 1).first().get());

                final AtomicBoolean onceArr = new AtomicBoolean(true);
                assertEquals(7d,
                        DoubleStream.generate(() -> onceArr.compareAndSet(true, false) ? 7d : 0d)
                                .parallel(2, pool)
                                .flatMapArray(v -> v == 7 ? new double[] { 7d } : N.EMPTY_DOUBLE_ARRAY)
                                .first()
                                .get());

                final AtomicBoolean onceFail = new AtomicBoolean(true);
                final DoubleStream failingFlatMap = DoubleStream.generate(() -> 1d).parallel(2, pool).flatMap(v -> {
                    if (onceFail.compareAndSet(true, false)) {
                        throw new RuntimeException("worker boom");
                    }
                    return DoubleStream.empty();
                });
                assertThrows(RuntimeException.class, () -> failingFlatMap.iterator().hasNext());

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers on infinite parallel iterator stages must stop promptly on close/failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Short: ParallelArrayShortStream / ParallelIteratorShortStream
    // ---------------------------------------------------------------------------------------------------------------

    // Pins ParallelArrayShortStream.dropWhile: a throwing predicate ends the shared cursor, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelArrayShortDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final ShortStream s = ShortStream.of(shortRange(1, 9)).parallel(4, pool);
                    assertTrue(s instanceof ParallelArrayShortStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelIteratorShortStream.dropWhile: a throwing predicate stops the shared source, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelIteratorShortDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final ShortStream s = ShortStream.of(ShortIterator.of(shortRange(1, 9))).parallel(4, pool);
                    assertTrue(s instanceof ParallelIteratorShortStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelArrayShortStream padded zipWith (2-/3-way): completes on an inline executor with > 200 elements, also from 1 element.
    @Test
    public void testParallelArrayShortPaddedZipWithInlineExecutorAndSingleElementSource() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final ShortBinaryOperator op2 = (a, b) -> (short) (a + b);
            final ShortTernaryOperator op3 = (a, b, c) -> (short) (a + b + c);
            final short none = (short) 0;
            final short[] big = shortRange(0, 250);
            final short[] one = { (short) 10 };

            final ShortStream single = ShortStream.of(one).parallel(2, Runnable::run);
            assertTrue(single instanceof ParallelArrayShortStream, single.getClass().getName());
            final short[] zippedInline = single.zipWith(ShortStream.of(big), none, none, op2).sorted().toArray();
            assertEquals(250, zippedInline.length);
            assertArrayEquals(ShortStream.of(one).zipWith(ShortStream.of(big), none, none, op2).sorted().toArray(), zippedInline);

            final short[] zippedBigInline = ShortStream.of(big).parallel(2, Runnable::run).zipWith(ShortStream.of(one), none, none, op2).sorted().toArray();
            assertEquals(250, zippedBigInline.length);
            assertArrayEquals(ShortStream.of(big).zipWith(ShortStream.of(one), none, none, op2).sorted().toArray(), zippedBigInline);

            final short[] zipped3Inline = ShortStream.of(big)
                    .parallel(2, Runnable::run)
                    .zipWith(ShortStream.of(big), ShortStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3Inline.length);
            assertArrayEquals(ShortStream.of(big).zipWith(ShortStream.of(big), ShortStream.of(big), none, none, none, op3).sorted().toArray(), zipped3Inline);

            final short[] zipped3SingleInline = ShortStream.of(one)
                    .parallel(2, Runnable::run)
                    .zipWith(ShortStream.of(big), ShortStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3SingleInline.length);
            assertArrayEquals(ShortStream.of(one).zipWith(ShortStream.of(big), ShortStream.of(big), none, none, none, op3).sorted().toArray(),
                    zipped3SingleInline);
        });
    }

    // Pins ParallelArrayShortStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelArrayShortGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ShortStream s = ShortStream.of(shortRange(1, 9)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build());
        assertTrue(s instanceof ParallelArrayShortStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Short, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelIteratorShortStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelIteratorShortGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ShortStream s = ShortStream.of(ShortIterator.of(shortRange(1, 9))).parallel(2);
        assertTrue(s instanceof ParallelIteratorShortStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Short, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelArrayShortStream.findLast ARRAY mode: slices go last-to-first, so an inline executor never scans the first slice.
    @Test
    public void testParallelArrayShortFindLastArrayModeInlineExecutorScansLastSliceFirst() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final ShortStream s = ShortStream.of(shortRange(0, 250))
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).executor((Executor) Runnable::run).build());
            assertTrue(s instanceof ParallelArrayShortStream, s.getClass().getName());
            assertEquals((short) 249, s.findLast(x -> {
                if (x == 0) {
                    throw new IllegalStateException("findLast scanned the first slice");
                }
                return x >= 200;
            }).get());
        });
    }

    // Pins ParallelIteratorShortStream zipWith: all four overloads complete on an inline executor with more elements than the buffer holds.
    @Test
    public void testParallelIteratorShortZipWithAllOverloadsInlineExecutor() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final ShortBinaryOperator op2 = (a, b) -> (short) (a + b);
            final ShortTernaryOperator op3 = (a, b, c) -> (short) (a + b + c);
            final short none = (short) 0;
            final int n = 250;
            final short[] data = shortRange(0, n);
            final short[] one = { (short) 1 };
            final short[] two = { (short) 2, (short) 3 };

            final ShortStream source = ShortStream.of(ShortIterator.of(data)).parallel(2, Runnable::run);
            assertTrue(source instanceof ParallelIteratorShortStream, source.getClass().getName());
            final short[] zipped = source.zipWith(ShortStream.of(ShortIterator.of(data)), op2).sorted().toArray();
            assertEquals(n, zipped.length);
            assertArrayEquals(ShortStream.of(data).zipWith(ShortStream.of(data), op2).sorted().toArray(), zipped);

            final short[] zipped3 = ShortStream.of(ShortIterator.of(data))
                    .parallel(2, Runnable::run)
                    .zipWith(ShortStream.of(ShortIterator.of(data)), ShortStream.of(ShortIterator.of(data)), op3)
                    .sorted()
                    .toArray();
            assertEquals(n, zipped3.length);
            assertArrayEquals(ShortStream.of(data).zipWith(ShortStream.of(data), ShortStream.of(data), op3).sorted().toArray(), zipped3);

            final short[] padded = ShortStream.of(ShortIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(ShortStream.of(ShortIterator.of(data)), none, none, op2)
                    .sorted()
                    .toArray();
            assertEquals(n, padded.length);
            assertArrayEquals(ShortStream.of(one).zipWith(ShortStream.of(data), none, none, op2).sorted().toArray(), padded);

            final short[] padded3 = ShortStream.of(ShortIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(ShortStream.of(ShortIterator.of(two)), ShortStream.of(ShortIterator.of(data)), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(n, padded3.length);
            assertArrayEquals(ShortStream.of(one).zipWith(ShortStream.of(two), ShortStream.of(data), none, none, none, op3).sorted().toArray(), padded3);
        });
    }

    // Pins ParallelIteratorShortStream filter/flatMapArray/flatMap: workers on an infinite generate(...) stop on first() and on failure.
    @Test
    public void testParallelIteratorShortInfiniteWorkersStopOnFirstAndFailure() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final AtomicBoolean once = new AtomicBoolean(true);
                final ShortStream generated = ShortStream.generate(() -> once.compareAndSet(true, false) ? (short) 1 : (short) 0).parallel(2, pool);
                assertTrue(generated instanceof ParallelIteratorShortStream, generated.getClass().getName());
                assertEquals((short) 1, generated.filter(v -> v == 1).first().get());

                final AtomicBoolean onceArr = new AtomicBoolean(true);
                assertEquals((short) 7,
                        ShortStream.generate(() -> onceArr.compareAndSet(true, false) ? (short) 7 : (short) 0)
                                .parallel(2, pool)
                                .flatMapArray(v -> v == 7 ? new short[] { (short) 7 } : N.EMPTY_SHORT_ARRAY)
                                .first()
                                .get());

                final AtomicBoolean onceFail = new AtomicBoolean(true);
                final ShortStream failingFlatMap = ShortStream.generate(() -> (short) 1).parallel(2, pool).flatMap(v -> {
                    if (onceFail.compareAndSet(true, false)) {
                        throw new RuntimeException("worker boom");
                    }
                    return ShortStream.empty();
                });
                assertThrows(RuntimeException.class, () -> failingFlatMap.iterator().hasNext());

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers on infinite parallel iterator stages must stop promptly on close/failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Char: ParallelArrayCharStream / ParallelIteratorCharStream
    // ---------------------------------------------------------------------------------------------------------------

    // Pins ParallelArrayCharStream.dropWhile: a throwing predicate ends the shared cursor, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelArrayCharDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final CharStream s = CharStream.of(charRange(1, 9)).parallel(4, pool);
                    assertTrue(s instanceof ParallelArrayCharStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelIteratorCharStream.dropWhile: a throwing predicate stops the shared source, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelIteratorCharDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final CharStream s = CharStream.of(CharIterator.of(charRange(1, 9))).parallel(4, pool);
                    assertTrue(s instanceof ParallelIteratorCharStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelArrayCharStream padded zipWith (2-/3-way): completes on an inline executor with > 200 elements, also from 1 element.
    @Test
    public void testParallelArrayCharPaddedZipWithInlineExecutorAndSingleElementSource() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final CharBinaryOperator op2 = (a, b) -> (char) (a + b);
            final CharTernaryOperator op3 = (a, b, c) -> (char) (a + b + c);
            final char none = (char) 0;
            final char[] big = charRange(0, 250);
            final char[] one = { (char) 10 };

            final CharStream single = CharStream.of(one).parallel(2, Runnable::run);
            assertTrue(single instanceof ParallelArrayCharStream, single.getClass().getName());
            final char[] zippedInline = single.zipWith(CharStream.of(big), none, none, op2).sorted().toArray();
            assertEquals(250, zippedInline.length);
            assertArrayEquals(CharStream.of(one).zipWith(CharStream.of(big), none, none, op2).sorted().toArray(), zippedInline);

            final char[] zippedBigInline = CharStream.of(big).parallel(2, Runnable::run).zipWith(CharStream.of(one), none, none, op2).sorted().toArray();
            assertEquals(250, zippedBigInline.length);
            assertArrayEquals(CharStream.of(big).zipWith(CharStream.of(one), none, none, op2).sorted().toArray(), zippedBigInline);

            final char[] zipped3Inline = CharStream.of(big)
                    .parallel(2, Runnable::run)
                    .zipWith(CharStream.of(big), CharStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3Inline.length);
            assertArrayEquals(CharStream.of(big).zipWith(CharStream.of(big), CharStream.of(big), none, none, none, op3).sorted().toArray(), zipped3Inline);

            final char[] zipped3SingleInline = CharStream.of(one)
                    .parallel(2, Runnable::run)
                    .zipWith(CharStream.of(big), CharStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3SingleInline.length);
            assertArrayEquals(CharStream.of(one).zipWith(CharStream.of(big), CharStream.of(big), none, none, none, op3).sorted().toArray(),
                    zipped3SingleInline);
        });
    }

    // Pins ParallelArrayCharStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelArrayCharGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final CharStream s = CharStream.of(charRange(1, 9)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build());
        assertTrue(s instanceof ParallelArrayCharStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Character, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelIteratorCharStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelIteratorCharGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final CharStream s = CharStream.of(CharIterator.of(charRange(1, 9))).parallel(2);
        assertTrue(s instanceof ParallelIteratorCharStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Character, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelArrayCharStream.findLast ARRAY mode: slices go last-to-first, so an inline executor never scans the first slice.
    @Test
    public void testParallelArrayCharFindLastArrayModeInlineExecutorScansLastSliceFirst() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final CharStream s = CharStream.of(charRange(0, 250))
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).executor((Executor) Runnable::run).build());
            assertTrue(s instanceof ParallelArrayCharStream, s.getClass().getName());
            assertEquals((char) 249, s.findLast(x -> {
                if (x == 0) {
                    throw new IllegalStateException("findLast scanned the first slice");
                }
                return x >= 200;
            }).get());
        });
    }

    // Pins ParallelIteratorCharStream zipWith: all four overloads complete on an inline executor with more elements than the buffer holds.
    @Test
    public void testParallelIteratorCharZipWithAllOverloadsInlineExecutor() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final CharBinaryOperator op2 = (a, b) -> (char) (a + b);
            final CharTernaryOperator op3 = (a, b, c) -> (char) (a + b + c);
            final char none = (char) 0;
            final int n = 250;
            final char[] data = charRange(0, n);
            final char[] one = { (char) 1 };
            final char[] two = { (char) 2, (char) 3 };

            final CharStream source = CharStream.of(CharIterator.of(data)).parallel(2, Runnable::run);
            assertTrue(source instanceof ParallelIteratorCharStream, source.getClass().getName());
            final char[] zipped = source.zipWith(CharStream.of(CharIterator.of(data)), op2).sorted().toArray();
            assertEquals(n, zipped.length);
            assertArrayEquals(CharStream.of(data).zipWith(CharStream.of(data), op2).sorted().toArray(), zipped);

            final char[] zipped3 = CharStream.of(CharIterator.of(data))
                    .parallel(2, Runnable::run)
                    .zipWith(CharStream.of(CharIterator.of(data)), CharStream.of(CharIterator.of(data)), op3)
                    .sorted()
                    .toArray();
            assertEquals(n, zipped3.length);
            assertArrayEquals(CharStream.of(data).zipWith(CharStream.of(data), CharStream.of(data), op3).sorted().toArray(), zipped3);

            final char[] padded = CharStream.of(CharIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(CharStream.of(CharIterator.of(data)), none, none, op2)
                    .sorted()
                    .toArray();
            assertEquals(n, padded.length);
            assertArrayEquals(CharStream.of(one).zipWith(CharStream.of(data), none, none, op2).sorted().toArray(), padded);

            final char[] padded3 = CharStream.of(CharIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(CharStream.of(CharIterator.of(two)), CharStream.of(CharIterator.of(data)), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(n, padded3.length);
            assertArrayEquals(CharStream.of(one).zipWith(CharStream.of(two), CharStream.of(data), none, none, none, op3).sorted().toArray(), padded3);
        });
    }

    // Pins ParallelIteratorCharStream filter/flatMapArray/flatMap: workers on an infinite generate(...) stop on first() and on failure.
    @Test
    public void testParallelIteratorCharInfiniteWorkersStopOnFirstAndFailure() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final AtomicBoolean once = new AtomicBoolean(true);
                final CharStream generated = CharStream.generate(() -> once.compareAndSet(true, false) ? (char) 1 : (char) 0).parallel(2, pool);
                assertTrue(generated instanceof ParallelIteratorCharStream, generated.getClass().getName());
                assertEquals((char) 1, generated.filter(v -> v == 1).first().get());

                final AtomicBoolean onceArr = new AtomicBoolean(true);
                assertEquals((char) 7,
                        CharStream.generate(() -> onceArr.compareAndSet(true, false) ? (char) 7 : (char) 0)
                                .parallel(2, pool)
                                .flatMapArray(v -> v == 7 ? new char[] { (char) 7 } : N.EMPTY_CHAR_ARRAY)
                                .first()
                                .get());

                final AtomicBoolean onceFail = new AtomicBoolean(true);
                final CharStream failingFlatMap = CharStream.generate(() -> (char) 1).parallel(2, pool).flatMap(v -> {
                    if (onceFail.compareAndSet(true, false)) {
                        throw new RuntimeException("worker boom");
                    }
                    return CharStream.empty();
                });
                assertThrows(RuntimeException.class, () -> failingFlatMap.iterator().hasNext());

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers on infinite parallel iterator stages must stop promptly on close/failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Byte: ParallelArrayByteStream / ParallelIteratorByteStream
    // ---------------------------------------------------------------------------------------------------------------

    // Pins ParallelArrayByteStream.dropWhile: a throwing predicate ends the shared cursor, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelArrayByteDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final ByteStream s = ByteStream.of(byteRange(1, 9)).parallel(4, pool);
                    assertTrue(s instanceof ParallelArrayByteStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelIteratorByteStream.dropWhile: a throwing predicate stops the shared source, so first() rethrows and no sibling tests a later element.
    @Test
    public void testParallelIteratorByteDropWhilePredicateFailureStopsSiblingWorkersOnFirst() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 100; round++) {
                    final ByteStream s = ByteStream.of(ByteIterator.of(byteRange(1, 9))).parallel(4, pool);
                    assertTrue(s instanceof ParallelIteratorByteStream, s.getClass().getName());
                    assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new RuntimeException("prefix boom");
                        }
                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first());
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // Pins ParallelArrayByteStream padded zipWith (2-/3-way): completes on an inline executor with > 200 elements, also from 1 element.
    @Test
    public void testParallelArrayBytePaddedZipWithInlineExecutorAndSingleElementSource() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final ByteBinaryOperator op2 = (a, b) -> (byte) (a + b);
            final ByteTernaryOperator op3 = (a, b, c) -> (byte) (a + b + c);
            final byte none = (byte) 0;
            final byte[] big = byteRange(-125, -125 + 250);
            final byte[] one = { (byte) 10 };

            final ByteStream single = ByteStream.of(one).parallel(2, Runnable::run);
            assertTrue(single instanceof ParallelArrayByteStream, single.getClass().getName());
            final byte[] zippedInline = single.zipWith(ByteStream.of(big), none, none, op2).sorted().toArray();
            assertEquals(250, zippedInline.length);
            assertArrayEquals(ByteStream.of(one).zipWith(ByteStream.of(big), none, none, op2).sorted().toArray(), zippedInline);

            final byte[] zippedBigInline = ByteStream.of(big).parallel(2, Runnable::run).zipWith(ByteStream.of(one), none, none, op2).sorted().toArray();
            assertEquals(250, zippedBigInline.length);
            assertArrayEquals(ByteStream.of(big).zipWith(ByteStream.of(one), none, none, op2).sorted().toArray(), zippedBigInline);

            final byte[] zipped3Inline = ByteStream.of(big)
                    .parallel(2, Runnable::run)
                    .zipWith(ByteStream.of(big), ByteStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3Inline.length);
            assertArrayEquals(ByteStream.of(big).zipWith(ByteStream.of(big), ByteStream.of(big), none, none, none, op3).sorted().toArray(), zipped3Inline);

            final byte[] zipped3SingleInline = ByteStream.of(one)
                    .parallel(2, Runnable::run)
                    .zipWith(ByteStream.of(big), ByteStream.of(big), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(250, zipped3SingleInline.length);
            assertArrayEquals(ByteStream.of(one).zipWith(ByteStream.of(big), ByteStream.of(big), none, none, none, op3).sorted().toArray(),
                    zipped3SingleInline);
        });
    }

    // Pins ParallelArrayByteStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelArrayByteGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ByteStream s = ByteStream.of(byteRange(1, 9)).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(2).build());
        assertTrue(s instanceof ParallelArrayByteStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Byte, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelIteratorByteStream.groupTo: a collector supplier returning null is called again for every element (as JDK groupingBy).
    @Test
    public void testParallelIteratorByteGroupToNullContainerCallsSupplierPerElement() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ByteStream s = ByteStream.of(ByteIterator.of(byteRange(1, 9))).parallel(2);
        assertTrue(s instanceof ParallelIteratorByteStream, s.getClass().getName());
        final Map<Integer, String> grouped = s.groupTo(v -> 0, Collector.<Byte, Object, String> of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "ok"), HashMap::new);
        assertEquals("ok", grouped.get(0));
        assertEquals(8, supplierCalls.get());
    }

    // Pins ParallelArrayByteStream.findLast ARRAY mode: slices go last-to-first, so an inline executor never scans the first slice.
    @Test
    public void testParallelArrayByteFindLastArrayModeInlineExecutorScansLastSliceFirst() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final ByteStream s = ByteStream.of(byteRange(-125, -125 + 250))
                    .parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(8).executor((Executor) Runnable::run).build());
            assertTrue(s instanceof ParallelArrayByteStream, s.getClass().getName());
            assertEquals((byte) 124, s.findLast(x -> {
                if (x == -125) {
                    throw new IllegalStateException("findLast scanned the first slice");
                }
                return x >= 75;
            }).get());
        });
    }

    // Pins ParallelIteratorByteStream zipWith: all four overloads complete on an inline executor with more elements than the buffer holds.
    @Test
    public void testParallelIteratorByteZipWithAllOverloadsInlineExecutor() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final ByteBinaryOperator op2 = (a, b) -> (byte) (a + b);
            final ByteTernaryOperator op3 = (a, b, c) -> (byte) (a + b + c);
            final byte none = (byte) 0;
            final int n = 250;
            final byte[] data = byteRange(-125, -125 + n);
            final byte[] one = { (byte) 1 };
            final byte[] two = { (byte) 2, (byte) 3 };

            final ByteStream source = ByteStream.of(ByteIterator.of(data)).parallel(2, Runnable::run);
            assertTrue(source instanceof ParallelIteratorByteStream, source.getClass().getName());
            final byte[] zipped = source.zipWith(ByteStream.of(ByteIterator.of(data)), op2).sorted().toArray();
            assertEquals(n, zipped.length);
            assertArrayEquals(ByteStream.of(data).zipWith(ByteStream.of(data), op2).sorted().toArray(), zipped);

            final byte[] zipped3 = ByteStream.of(ByteIterator.of(data))
                    .parallel(2, Runnable::run)
                    .zipWith(ByteStream.of(ByteIterator.of(data)), ByteStream.of(ByteIterator.of(data)), op3)
                    .sorted()
                    .toArray();
            assertEquals(n, zipped3.length);
            assertArrayEquals(ByteStream.of(data).zipWith(ByteStream.of(data), ByteStream.of(data), op3).sorted().toArray(), zipped3);

            final byte[] padded = ByteStream.of(ByteIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(ByteStream.of(ByteIterator.of(data)), none, none, op2)
                    .sorted()
                    .toArray();
            assertEquals(n, padded.length);
            assertArrayEquals(ByteStream.of(one).zipWith(ByteStream.of(data), none, none, op2).sorted().toArray(), padded);

            final byte[] padded3 = ByteStream.of(ByteIterator.of(one))
                    .parallel(2, Runnable::run)
                    .zipWith(ByteStream.of(ByteIterator.of(two)), ByteStream.of(ByteIterator.of(data)), none, none, none, op3)
                    .sorted()
                    .toArray();
            assertEquals(n, padded3.length);
            assertArrayEquals(ByteStream.of(one).zipWith(ByteStream.of(two), ByteStream.of(data), none, none, none, op3).sorted().toArray(), padded3);
        });
    }

    // Pins ParallelIteratorByteStream filter/flatMapArray/flatMap: workers on an infinite generate(...) stop on first() and on failure.
    @Test
    public void testParallelIteratorByteInfiniteWorkersStopOnFirstAndFailure() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final AtomicBoolean once = new AtomicBoolean(true);
                final ByteStream generated = ByteStream.generate(() -> once.compareAndSet(true, false) ? (byte) 1 : (byte) 0).parallel(2, pool);
                assertTrue(generated instanceof ParallelIteratorByteStream, generated.getClass().getName());
                assertEquals((byte) 1, generated.filter(v -> v == 1).first().get());

                final AtomicBoolean onceArr = new AtomicBoolean(true);
                assertEquals((byte) 7,
                        ByteStream.generate(() -> onceArr.compareAndSet(true, false) ? (byte) 7 : (byte) 0)
                                .parallel(2, pool)
                                .flatMapArray(v -> v == 7 ? new byte[] { (byte) 7 } : N.EMPTY_BYTE_ARRAY)
                                .first()
                                .get());

                final AtomicBoolean onceFail = new AtomicBoolean(true);
                final ByteStream failingFlatMap = ByteStream.generate(() -> (byte) 1).parallel(2, pool).flatMap(v -> {
                    if (onceFail.compareAndSet(true, false)) {
                        throw new RuntimeException("worker boom");
                    }
                    return ByteStream.empty();
                });
                assertThrows(RuntimeException.class, () -> failingFlatMap.iterator().hasNext());

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers on infinite parallel iterator stages must stop promptly on close/failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    private static long[] longRange(final int fromInclusive, final int toExclusive) {
        final long[] a = new long[toExclusive - fromInclusive];

        for (int i = 0; i < a.length; i++) {
            a[i] = (long) (fromInclusive + i);
        }

        return a;
    }

    private static float[] floatRange(final int fromInclusive, final int toExclusive) {
        final float[] a = new float[toExclusive - fromInclusive];

        for (int i = 0; i < a.length; i++) {
            a[i] = (float) (fromInclusive + i);
        }

        return a;
    }

    private static double[] doubleRange(final int fromInclusive, final int toExclusive) {
        final double[] a = new double[toExclusive - fromInclusive];

        for (int i = 0; i < a.length; i++) {
            a[i] = (double) (fromInclusive + i);
        }

        return a;
    }

    private static short[] shortRange(final int fromInclusive, final int toExclusive) {
        final short[] a = new short[toExclusive - fromInclusive];

        for (int i = 0; i < a.length; i++) {
            a[i] = (short) (fromInclusive + i);
        }

        return a;
    }

    private static char[] charRange(final int fromInclusive, final int toExclusive) {
        final char[] a = new char[toExclusive - fromInclusive];

        for (int i = 0; i < a.length; i++) {
            a[i] = (char) (fromInclusive + i);
        }

        return a;
    }

    private static byte[] byteRange(final int fromInclusive, final int toExclusive) {
        final byte[] a = new byte[toExclusive - fromInclusive];

        for (int i = 0; i < a.length; i++) {
            a[i] = (byte) (fromInclusive + i);
        }

        return a;
    }

    @Test
    public void testParallelArrayNonPaddedAndEmptyPaddedZipWithInlineExecutorAndClosedSiblingCleanup() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            final int n = 250;

            // Byte non-padded 2-way & 3-way (>200 elements on Runnable::run) + closed sibling cleanup + 0-element padded
            final byte[] bData = byteRange(0, n);
            assertArrayEquals(ByteStream.of(bData).zipWith(ByteStream.of(bData), (a, b) -> (byte) (a + b)).sorted().toArray(),
                    ByteStream.of(bData)
                            .parallel(2, Runnable::run)
                            .zipWith(ByteStream.of(ByteIterator.of(bData)), (a, b) -> (byte) (a + b))
                            .sorted()
                            .toArray());
            assertArrayEquals(ByteStream.of(bData).zipWith(ByteStream.of(bData), ByteStream.of(bData), (a, b, c) -> (byte) (a + b + c)).sorted().toArray(),
                    ByteStream.of(bData)
                            .parallel(2, Runnable::run)
                            .zipWith(ByteStream.of(ByteIterator.of(bData)), ByteStream.of(ByteIterator.of(bData)), (a, b, c) -> (byte) (a + b + c))
                            .sorted()
                            .toArray());
            final AtomicBoolean byteSelfClosed = new AtomicBoolean();
            final ByteStream closedByteSibling = ByteStream.of((byte) 1);
            closedByteSibling.close();
            assertThrows(IllegalStateException.class,
                    () -> ByteStream.of(bData).onClose(() -> byteSelfClosed.set(true)).parallel(2, Runnable::run).zipWith(closedByteSibling, (a, b) -> a));
            assertTrue(byteSelfClosed.get());
            assertEquals(n,
                    ByteStream.of(N.EMPTY_BYTE_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(ByteStream.of(ByteIterator.of(bData)), (byte) 0, (byte) 0, (a, b) -> (byte) (a + b))
                            .count());
            assertEquals(n,
                    ByteStream.of(N.EMPTY_BYTE_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(ByteStream.of(ByteIterator.of(bData)), ByteStream.of(ByteIterator.of(bData)), (byte) 0, (byte) 0, (byte) 0,
                                    (a, b, c) -> (byte) (a + b + c))
                            .count());

            // Char non-padded 2-way & 3-way + 0-element padded
            final char[] cData = charRange(0, n);
            assertArrayEquals(CharStream.of(cData).zipWith(CharStream.of(cData), (a, b) -> (char) (a + b)).sorted().toArray(),
                    CharStream.of(cData)
                            .parallel(2, Runnable::run)
                            .zipWith(CharStream.of(CharIterator.of(cData)), (a, b) -> (char) (a + b))
                            .sorted()
                            .toArray());
            assertEquals(n,
                    CharStream.of(N.EMPTY_CHAR_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(CharStream.of(CharIterator.of(cData)), (char) 0, (char) 0, (a, b) -> (char) (a + b))
                            .count());
            assertEquals(n,
                    CharStream.of(N.EMPTY_CHAR_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(CharStream.of(CharIterator.of(cData)), CharStream.of(CharIterator.of(cData)), (char) 0, (char) 0, (char) 0,
                                    (a, b, c) -> (char) (a + b + c))
                            .count());

            // Short non-padded 2-way & 3-way + 0-element padded
            final short[] sData = shortRange(0, n);
            assertArrayEquals(ShortStream.of(sData).zipWith(ShortStream.of(sData), (a, b) -> (short) (a + b)).sorted().toArray(),
                    ShortStream.of(sData)
                            .parallel(2, Runnable::run)
                            .zipWith(ShortStream.of(ShortIterator.of(sData)), (a, b) -> (short) (a + b))
                            .sorted()
                            .toArray());
            assertEquals(n,
                    ShortStream.of(N.EMPTY_SHORT_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(ShortStream.of(ShortIterator.of(sData)), (short) 0, (short) 0, (a, b) -> (short) (a + b))
                            .count());
            assertEquals(n,
                    ShortStream.of(N.EMPTY_SHORT_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(ShortStream.of(ShortIterator.of(sData)), ShortStream.of(ShortIterator.of(sData)), (short) 0, (short) 0, (short) 0,
                                    (a, b, c) -> (short) (a + b + c))
                            .count());

            // Float non-padded 2-way & 3-way + 0-element padded
            final float[] fData = floatRange(0, n);
            assertArrayEquals(FloatStream.of(fData).zipWith(FloatStream.of(fData), Float::sum).sorted().toArray(),
                    FloatStream.of(fData).parallel(2, Runnable::run).zipWith(FloatStream.of(FloatIterator.of(fData)), Float::sum).sorted().toArray());
            assertArrayEquals(FloatStream.of(fData).zipWith(FloatStream.of(fData), FloatStream.of(fData), (a, b, c) -> a + b + c).sorted().toArray(),
                    FloatStream.of(fData)
                            .parallel(2, Runnable::run)
                            .zipWith(FloatStream.of(FloatIterator.of(fData)), FloatStream.of(FloatIterator.of(fData)), (a, b, c) -> a + b + c)
                            .sorted()
                            .toArray());
            assertEquals(n,
                    FloatStream.of(N.EMPTY_FLOAT_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(FloatStream.of(FloatIterator.of(fData)), 0f, 0f, Float::sum)
                            .count());
            assertEquals(n,
                    FloatStream.of(N.EMPTY_FLOAT_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(FloatStream.of(FloatIterator.of(fData)), FloatStream.of(FloatIterator.of(fData)), 0f, 0f, 0f, (a, b, c) -> a + b + c)
                            .count());

            // Double non-padded 2-way & 3-way + 0-element padded
            final double[] dData = doubleRange(0, n);
            assertArrayEquals(DoubleStream.of(dData).zipWith(DoubleStream.of(dData), Double::sum).sorted().toArray(),
                    DoubleStream.of(dData).parallel(2, Runnable::run).zipWith(DoubleStream.of(DoubleIterator.of(dData)), Double::sum).sorted().toArray());
            assertArrayEquals(DoubleStream.of(dData).zipWith(DoubleStream.of(dData), DoubleStream.of(dData), (a, b, c) -> a + b + c).sorted().toArray(),
                    DoubleStream.of(dData)
                            .parallel(2, Runnable::run)
                            .zipWith(DoubleStream.of(DoubleIterator.of(dData)), DoubleStream.of(DoubleIterator.of(dData)), (a, b, c) -> a + b + c)
                            .sorted()
                            .toArray());
            assertEquals(n,
                    DoubleStream.of(N.EMPTY_DOUBLE_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(DoubleStream.of(DoubleIterator.of(dData)), 0d, 0d, Double::sum)
                            .count());
            assertEquals(n,
                    DoubleStream.of(N.EMPTY_DOUBLE_ARRAY)
                            .parallel(2, Runnable::run)
                            .zipWith(DoubleStream.of(DoubleIterator.of(dData)), DoubleStream.of(DoubleIterator.of(dData)), 0d, 0d, 0d, (a, b, c) -> a + b + c)
                            .count());
        });
    }

    @Test
    public void testParallelArrayFlatMapPostCloseMapperStopAndRejectedAdoptThrowingClose() {
        for (final SplitStrategy strategy : new SplitStrategy[] { SplitStrategy.ARRAY, SplitStrategy.ITERATOR }) {
            final ParallelSettings ps = ParallelSettings.builder().splitStrategy(strategy).maxThreadNum(1).executor((Executor) Runnable::run).build();

            // IntStream: post-close stops mapper calls; rejected adopt when mapped.close() throws leaves worker iterator exhausted
            final AtomicInteger intMapperCalls = new AtomicInteger();
            final IntStream intFlat = IntStream.of(1, 2, 3, 4).parallel(ps).flatMap(v -> {
                intMapperCalls.incrementAndGet();
                return IntStream.of(v);
            });
            final IntIteratorEx intIt = intFlat.iteratorEx();
            assertEquals(1, intIt.nextInt());
            assertEquals(1, intMapperCalls.get());
            intFlat.close();
            org.junit.jupiter.api.Assertions.assertFalse(intIt.hasNext());
            assertEquals(1, intMapperCalls.get());

            final java.util.concurrent.atomic.AtomicReference<IntStream> intOuter = new java.util.concurrent.atomic.AtomicReference<>();
            final IllegalStateException intCloseBoom = new IllegalStateException("int close boom");
            final IntStream intRejected = IntStream.of(1, 2, 3).parallel(ps).flatMap(v -> {
                intOuter.get().close();
                return IntStream.of(v).onClose(() -> {
                    throw intCloseBoom;
                });
            });
            intOuter.set(intRejected);
            final IntIteratorEx intRejIt = intRejected.iteratorEx();
            org.junit.jupiter.api.Assertions.assertSame(intCloseBoom, assertThrows(IllegalStateException.class, intRejIt::hasNext));
            org.junit.jupiter.api.Assertions.assertFalse(intRejIt.hasNext());

            // ByteStream & DoubleStream: rejected adopt throwing close + post-close mapper stop
            final AtomicInteger byteMapperCalls = new AtomicInteger();
            final ByteStream byteFlat = ByteStream.of((byte) 1, (byte) 2, (byte) 3).parallel(ps).flatMap(v -> {
                byteMapperCalls.incrementAndGet();
                return ByteStream.of(v);
            });
            final ByteIteratorEx byteIt = byteFlat.iteratorEx();
            assertEquals((byte) 1, byteIt.nextByte());
            byteFlat.close();
            org.junit.jupiter.api.Assertions.assertFalse(byteIt.hasNext());
            assertEquals(1, byteMapperCalls.get());

            final java.util.concurrent.atomic.AtomicReference<DoubleStream> dblOuter = new java.util.concurrent.atomic.AtomicReference<>();
            final IllegalStateException dblCloseBoom = new IllegalStateException("dbl close boom");
            final DoubleStream dblRejected = DoubleStream.of(1.0, 2.0, 3.0).parallel(ps).flatMap(v -> {
                dblOuter.get().close();
                return DoubleStream.of(v).onClose(() -> {
                    throw dblCloseBoom;
                });
            });
            dblOuter.set(dblRejected);
            final DoubleIteratorEx dblRejIt = dblRejected.iteratorEx();
            org.junit.jupiter.api.Assertions.assertSame(dblCloseBoom, assertThrows(IllegalStateException.class, dblRejIt::hasNext));
            org.junit.jupiter.api.Assertions.assertFalse(dblRejIt.hasNext());

            // FloatStream & LongStream post-close mapper stop
            final AtomicInteger floatMapperCalls = new AtomicInteger();
            final FloatStream floatFlat = FloatStream.of(1f, 2f, 3f).parallel(ps).flatMap(v -> {
                floatMapperCalls.incrementAndGet();
                return FloatStream.of(v);
            });
            final FloatIteratorEx floatIt = floatFlat.iteratorEx();
            assertEquals(1f, floatIt.nextFloat());
            floatFlat.close();
            org.junit.jupiter.api.Assertions.assertFalse(floatIt.hasNext());
            assertEquals(1, floatMapperCalls.get());

            final AtomicInteger longMapperCalls = new AtomicInteger();
            final LongStream longFlat = LongStream.of(1L, 2L, 3L).parallel(ps).flatMap(v -> {
                longMapperCalls.incrementAndGet();
                return LongStream.of(v);
            });
            final LongIteratorEx longIt = longFlat.iteratorEx();
            assertEquals(1L, longIt.nextLong());
            longFlat.close();
            org.junit.jupiter.api.Assertions.assertFalse(longIt.hasNext());
            assertEquals(1, longMapperCalls.get());
        }
    }

    @Test
    public void testParallelIteratorLongFloatDoubleFlatmapAndCrossTypeFlatMapInfiniteStop() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                // Long: flatmap & flatmapToObj first() + cur.next() failure + cross-type flatMapToInt exhausted close failure
                final AtomicBoolean longOnce = new AtomicBoolean(true);
                assertEquals(9L,
                        LongStream.generate(() -> longOnce.compareAndSet(true, false) ? 9L : 0L)
                                .parallel(2, pool)
                                .flatmap(v -> v == 9L ? java.util.List.of(9L) : java.util.Collections.emptyList())
                                .first()
                                .get());

                final AtomicBoolean longObjOnce = new AtomicBoolean(true);
                assertEquals("hit",
                        LongStream.generate(() -> longObjOnce.compareAndSet(true, false) ? 9L : 0L)
                                .parallel(2, pool)
                                .flatmapToObj(v -> v == 9L ? java.util.List.of("hit") : java.util.Collections.emptyList())
                                .first()
                                .get());

                final AtomicBoolean longCloseFail = new AtomicBoolean(true);
                assertThrows(IllegalStateException.class, () -> LongStream.generate(() -> 1L).parallel(2, pool).flatMapToInt(v -> {
                    if (longCloseFail.compareAndSet(true, false)) {
                        return IntStream.of(1).onClose(() -> {
                            throw new IllegalStateException("long->int close boom");
                        });
                    }
                    return IntStream.empty();
                }).toArray());

                // Float: flatmap first() + cross-type flatMapToDouble first()
                final AtomicBoolean floatOnce = new AtomicBoolean(true);
                assertEquals(5f,
                        FloatStream.generate(() -> floatOnce.compareAndSet(true, false) ? 5f : 0f)
                                .parallel(2, pool)
                                .flatmap(v -> v == 5f ? java.util.List.of(5f) : java.util.Collections.emptyList())
                                .first()
                                .get());

                final AtomicBoolean floatCrossOnce = new AtomicBoolean(true);
                assertEquals(5.0,
                        FloatStream.generate(() -> floatCrossOnce.compareAndSet(true, false) ? 5f : 0f)
                                .parallel(2, pool)
                                .flatMapToDouble(v -> v == 5f ? DoubleStream.of(5.0) : DoubleStream.empty())
                                .first()
                                .get());

                // Double: flatmap cur.next() failure + cross-type flatMapToLong exhausted close failure
                final AtomicBoolean dblCollFail = new AtomicBoolean(true);
                assertThrows(IllegalStateException.class, () -> DoubleStream.generate(() -> 1.0).parallel(2, pool).flatmap(v -> {
                    if (dblCollFail.compareAndSet(true, false)) {
                        return new java.util.AbstractCollection<Double>() {
                            @Override
                            public int size() {
                                return 1;
                            }

                            @Override
                            public java.util.Iterator<Double> iterator() {
                                return new java.util.Iterator<Double>() {
                                    @Override
                                    public boolean hasNext() {
                                        return true;
                                    }

                                    @Override
                                    public Double next() {
                                        throw new IllegalStateException("dbl coll boom");
                                    }
                                };
                            }
                        };
                    }
                    return java.util.Collections.<Double> emptyList();
                }).iterator().hasNext());

                final AtomicBoolean dblCloseFail = new AtomicBoolean(true);
                assertThrows(IllegalStateException.class, () -> DoubleStream.generate(() -> 1.0).parallel(2, pool).flatMapToLong(v -> {
                    if (dblCloseFail.compareAndSet(true, false)) {
                        return LongStream.of(1L).onClose(() -> {
                            throw new IllegalStateException("dbl->long close boom");
                        });
                    }
                    return LongStream.empty();
                }).toArray());

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
            });
        } finally {
            pool.shutdownNow();
        }
    }
}
