package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.LongBinaryOperator;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.ObjLongConsumer;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30 (round 2, chunked claims): under the default {@code SplitStrategy.ITERATOR} the terminal
 * operations of ParallelArrayIntStream, ParallelArrayLongStream and ParallelArrayDoubleStream claim a run of consecutive
 * indices per step from the shared cursor instead of one index. These tests pin that every index is still processed
 * exactly once, that the results equal the sequential ones, that findFirst / findLast still return the lowest / highest
 * match, that failures still arrive, and that a short range is still claimed element by element.
 *
 * <p>The element at index {@code FROM + i} of every source array holds the value {@code i}, so a callback knows which
 * index it was given; the elements outside {@code [FROM, FROM + n)} hold a negative value that no callback may see.
 */
public class DeepReview20261130ChunkedClaimsIntLongDoubleTest extends TestBase {

    private static final int FROM = 3;
    private static final int TAIL = 4;
    private static final int OUTSIDE = -7;

    private static final int LARGE = 200_000;

    /**
     * {n, threads}: sizes below, at and above the chunk thresholds (the chunk is n / threads / 128, at most 1024):
     * 512 / 768 / 2048 elements are where 2 / 3 / 8 threads start to claim 2 indices per step; 300_000 with 2 threads
     * reaches the cap of 1024.
     */
    private static final int[][] CASES;

    static {
        final int[] sizes = { 2, 7, 255, 256, 511, 512, 513, 2 * 128 * 3 + 5, 2047, 2048, 8 * 128 * 4 + 1, LARGE };
        final int[] threads = { 2, 3, 8 };
        final int[][] cases = new int[sizes.length * threads.length + 1][];
        int idx = 0;

        for (final int n : sizes) {
            for (final int t : threads) {
                cases[idx++] = new int[] { n, t };
            }
        }

        cases[idx] = new int[] { 300_000, 2 };

        CASES = cases;
    }

    private static final class ExpectedFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ExpectedFailure(final String message) {
            super(message);
        }
    }

    /** Counts how often each index of a range was handed to a callback. */
    private static final class Visits {
        private final AtomicIntegerArray counts;
        private final AtomicInteger outside = new AtomicInteger();

        Visits(final int n) {
            counts = new AtomicIntegerArray(n);
        }

        void record(final long value) {
            if (value < 0 || value >= counts.length()) {
                outside.incrementAndGet();
            } else {
                counts.incrementAndGet((int) value);
            }
        }

        void assertEachOnce(final String what) {
            assertEquals(0, outside.get(), what + ": elements outside the range were processed");

            for (int i = 0, len = counts.length(); i < len; i++) {
                if (counts.get(i) != 1) {
                    assertEquals(1, counts.get(i), what + ": visits of index " + i);
                }
            }
        }
    }

    /** The operations under test over {@code long} values, so that the tests are written once for the three types. */
    private abstract static class Kit {
        final String name;
        final Class<?> parallelClass;

        Kit(final String name, final Class<?> parallelClass) {
            this.name = name;
            this.parallelClass = parallelClass;
        }

        /** {@code threads == 0}: the sequential array stream. */
        abstract BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream(int n, int threads);

        abstract void forEach(int n, int threads, LongConsumer action);

        abstract <K, V> Map<K, V> toMap(int n, int threads, LongFunction<K> keyMapper, LongFunction<V> valueMapper, BinaryOperator<V> mergeFunction);

        abstract <K> Map<K, Long> groupToCount(int n, int threads, LongFunction<K> keyMapper);

        abstract long reduce(int n, int threads, long identity, LongBinaryOperator accumulator);

        abstract long reduce(int n, int threads, LongBinaryOperator accumulator);

        abstract <R> R collect(int n, int threads, Supplier<R> supplier, ObjLongConsumer<R> accumulator, BiConsumer<R, R> combiner);

        abstract boolean anyMatch(int n, int threads, LongPredicate predicate);

        abstract boolean allMatch(int n, int threads, LongPredicate predicate);

        abstract boolean noneMatch(int n, int threads, LongPredicate predicate);

        /** -1 when nothing matches. */
        abstract long findFirst(int n, int threads, LongPredicate predicate);

        abstract long findAny(int n, int threads, LongPredicate predicate);

        abstract long findLast(int n, int threads, LongPredicate predicate);

        @Override
        public String toString() {
            return name;
        }
    }

    private static final Map<Integer, int[]> INTS = new ConcurrentHashMap<>();
    private static final Map<Integer, long[]> LONGS = new ConcurrentHashMap<>();
    private static final Map<Integer, double[]> DOUBLES = new ConcurrentHashMap<>();

    private static int[] ints(final int n) {
        return INTS.computeIfAbsent(n, k -> {
            final int[] a = new int[FROM + n + TAIL];

            for (int i = 0; i < a.length; i++) {
                a[i] = i >= FROM && i < FROM + n ? i - FROM : OUTSIDE;
            }

            return a;
        });
    }

    private static long[] longs(final int n) {
        return LONGS.computeIfAbsent(n, k -> {
            final long[] a = new long[FROM + n + TAIL];

            for (int i = 0; i < a.length; i++) {
                a[i] = i >= FROM && i < FROM + n ? i - FROM : OUTSIDE;
            }

            return a;
        });
    }

    private static double[] doubles(final int n) {
        return DOUBLES.computeIfAbsent(n, k -> {
            final double[] a = new double[FROM + n + TAIL];

            for (int i = 0; i < a.length; i++) {
                a[i] = i >= FROM && i < FROM + n ? i - FROM : OUTSIDE;
            }

            return a;
        });
    }

    private static final Collector<Object, ?, Long> COUNTING = Collectors.counting();

    private static final Kit INT = new Kit("Int", ParallelArrayIntStream.class) {
        @Override
        IntStream stream(final int n, final int threads) {
            final IntStream s = IntStream.of(ints(n), FROM, FROM + n);
            return threads == 0 ? s : s.parallel(threads);
        }

        @Override
        void forEach(final int n, final int threads, final LongConsumer action) {
            stream(n, threads).forEach(v -> action.accept(v));
        }

        @Override
        <K, V> Map<K, V> toMap(final int n, final int threads, final LongFunction<K> keyMapper, final LongFunction<V> valueMapper,
                final BinaryOperator<V> mergeFunction) {
            final Supplier<Map<K, V>> mapFactory = HashMap::new;
            return stream(n, threads).toMap(v -> keyMapper.apply(v), v -> valueMapper.apply(v), mergeFunction, mapFactory);
        }

        @Override
        <K> Map<K, Long> groupToCount(final int n, final int threads, final LongFunction<K> keyMapper) {
            final Supplier<Map<K, Long>> mapFactory = HashMap::new;
            return stream(n, threads).groupTo(v -> keyMapper.apply(v), COUNTING, mapFactory);
        }

        @Override
        long reduce(final int n, final int threads, final long identity, final LongBinaryOperator accumulator) {
            return stream(n, threads).reduce((int) identity, (a, b) -> (int) accumulator.applyAsLong(a, b));
        }

        @Override
        long reduce(final int n, final int threads, final LongBinaryOperator accumulator) {
            return stream(n, threads).reduce((a, b) -> (int) accumulator.applyAsLong(a, b)).get();
        }

        @Override
        <R> R collect(final int n, final int threads, final Supplier<R> supplier, final ObjLongConsumer<R> accumulator, final BiConsumer<R, R> combiner) {
            return stream(n, threads).collect(supplier, (r, v) -> accumulator.accept(r, v), combiner);
        }

        @Override
        boolean anyMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).anyMatch(v -> predicate.test(v));
        }

        @Override
        boolean allMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).allMatch(v -> predicate.test(v));
        }

        @Override
        boolean noneMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).noneMatch(v -> predicate.test(v));
        }

        @Override
        long findFirst(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).findFirst(v -> predicate.test(v)).orElse(-1);
        }

        @Override
        long findAny(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).findAny(v -> predicate.test(v)).orElse(-1);
        }

        @Override
        long findLast(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).findLast(v -> predicate.test(v)).orElse(-1);
        }
    };

    private static final Kit LONG = new Kit("Long", ParallelArrayLongStream.class) {
        @Override
        LongStream stream(final int n, final int threads) {
            final LongStream s = LongStream.of(longs(n), FROM, FROM + n);
            return threads == 0 ? s : s.parallel(threads);
        }

        @Override
        void forEach(final int n, final int threads, final LongConsumer action) {
            stream(n, threads).forEach(v -> action.accept(v));
        }

        @Override
        <K, V> Map<K, V> toMap(final int n, final int threads, final LongFunction<K> keyMapper, final LongFunction<V> valueMapper,
                final BinaryOperator<V> mergeFunction) {
            final Supplier<Map<K, V>> mapFactory = HashMap::new;
            return stream(n, threads).toMap(v -> keyMapper.apply(v), v -> valueMapper.apply(v), mergeFunction, mapFactory);
        }

        @Override
        <K> Map<K, Long> groupToCount(final int n, final int threads, final LongFunction<K> keyMapper) {
            final Supplier<Map<K, Long>> mapFactory = HashMap::new;
            return stream(n, threads).groupTo(v -> keyMapper.apply(v), COUNTING, mapFactory);
        }

        @Override
        long reduce(final int n, final int threads, final long identity, final LongBinaryOperator accumulator) {
            return stream(n, threads).reduce(identity, (a, b) -> accumulator.applyAsLong(a, b));
        }

        @Override
        long reduce(final int n, final int threads, final LongBinaryOperator accumulator) {
            return stream(n, threads).reduce((a, b) -> accumulator.applyAsLong(a, b)).get();
        }

        @Override
        <R> R collect(final int n, final int threads, final Supplier<R> supplier, final ObjLongConsumer<R> accumulator, final BiConsumer<R, R> combiner) {
            return stream(n, threads).collect(supplier, (r, v) -> accumulator.accept(r, v), combiner);
        }

        @Override
        boolean anyMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).anyMatch(v -> predicate.test(v));
        }

        @Override
        boolean allMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).allMatch(v -> predicate.test(v));
        }

        @Override
        boolean noneMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).noneMatch(v -> predicate.test(v));
        }

        @Override
        long findFirst(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).findFirst(v -> predicate.test(v)).orElse(-1);
        }

        @Override
        long findAny(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).findAny(v -> predicate.test(v)).orElse(-1);
        }

        @Override
        long findLast(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).findLast(v -> predicate.test(v)).orElse(-1);
        }
    };

    // The double values are small whole numbers, so every sum below is exact and the conversions are lossless.
    private static final Kit DOUBLE = new Kit("Double", ParallelArrayDoubleStream.class) {
        @Override
        DoubleStream stream(final int n, final int threads) {
            final DoubleStream s = DoubleStream.of(doubles(n), FROM, FROM + n);
            return threads == 0 ? s : s.parallel(threads);
        }

        @Override
        void forEach(final int n, final int threads, final LongConsumer action) {
            stream(n, threads).forEach(v -> action.accept((long) v));
        }

        @Override
        <K, V> Map<K, V> toMap(final int n, final int threads, final LongFunction<K> keyMapper, final LongFunction<V> valueMapper,
                final BinaryOperator<V> mergeFunction) {
            final Supplier<Map<K, V>> mapFactory = HashMap::new;
            return stream(n, threads).toMap(v -> keyMapper.apply((long) v), v -> valueMapper.apply((long) v), mergeFunction, mapFactory);
        }

        @Override
        <K> Map<K, Long> groupToCount(final int n, final int threads, final LongFunction<K> keyMapper) {
            final Supplier<Map<K, Long>> mapFactory = HashMap::new;
            return stream(n, threads).groupTo(v -> keyMapper.apply((long) v), COUNTING, mapFactory);
        }

        @Override
        long reduce(final int n, final int threads, final long identity, final LongBinaryOperator accumulator) {
            return (long) stream(n, threads).reduce(identity, (a, b) -> accumulator.applyAsLong((long) a, (long) b));
        }

        @Override
        long reduce(final int n, final int threads, final LongBinaryOperator accumulator) {
            return (long) stream(n, threads).reduce((a, b) -> accumulator.applyAsLong((long) a, (long) b)).get();
        }

        @Override
        <R> R collect(final int n, final int threads, final Supplier<R> supplier, final ObjLongConsumer<R> accumulator, final BiConsumer<R, R> combiner) {
            return stream(n, threads).collect(supplier, (r, v) -> accumulator.accept(r, (long) v), combiner);
        }

        @Override
        boolean anyMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).anyMatch(v -> predicate.test((long) v));
        }

        @Override
        boolean allMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).allMatch(v -> predicate.test((long) v));
        }

        @Override
        boolean noneMatch(final int n, final int threads, final LongPredicate predicate) {
            return stream(n, threads).noneMatch(v -> predicate.test((long) v));
        }

        @Override
        long findFirst(final int n, final int threads, final LongPredicate predicate) {
            return (long) stream(n, threads).findFirst(v -> predicate.test((long) v)).orElse(-1);
        }

        @Override
        long findAny(final int n, final int threads, final LongPredicate predicate) {
            return (long) stream(n, threads).findAny(v -> predicate.test((long) v)).orElse(-1);
        }

        @Override
        long findLast(final int n, final int threads, final LongPredicate predicate) {
            return (long) stream(n, threads).findLast(v -> predicate.test((long) v)).orElse(-1);
        }
    };

    private static final Kit[] KITS = { INT, LONG, DOUBLE };

    private static String label(final Kit kit, final int n, final int threads) {
        return kit.name + " n=" + n + " threads=" + threads;
    }

    @Test
    public void testParallelWithThreadCountIsTheArrayStreamWithIteratorSplit() {
        for (final Kit kit : KITS) {
            for (final int n : new int[] { 2, 2048, LARGE }) {
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = kit.stream(n, 8);

                assertSame(kit.parallelClass, s.getClass(), kit.name);
                assertSame(SplitStrategy.ITERATOR, ((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) s).splitStrategy(), kit.name);
                s.close();
            }
        }
    }

    @Test
    public void testForEachProcessesEveryIndexOnce() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final Visits visits = new Visits(n);

                kit.forEach(n, c[1], visits::record);

                visits.assertEachOnce(label(kit, n, c[1]) + " forEach");
            }
        }
    }

    @Test
    public void testToMapEqualsSequentialAndMapsEveryIndexOnce() {
        final BinaryOperator<Long> sum = Long::sum;

        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final String what = label(kit, n, c[1]) + " toMap";

                // distinct keys: the merge function is never needed
                final Visits keyVisits = new Visits(n);
                final Visits valueVisits = new Visits(n);
                final Map<Long, Long> distinct = kit.toMap(n, c[1], v -> {
                    keyVisits.record(v);
                    return v;
                }, v -> {
                    valueVisits.record(v);
                    return v * 2;
                }, sum);

                keyVisits.assertEachOnce(what + " keyMapper");
                valueVisits.assertEachOnce(what + " valueMapper");
                assertEquals(n, distinct.size(), what);
                assertEquals(kit.toMap(n, 0, v -> v, v -> v * 2, sum), distinct, what);

                // colliding keys, merged with a commutative and associative function
                final Map<Long, Long> merged = kit.toMap(n, c[1], v -> v % 97, v -> v, sum);

                assertEquals(kit.toMap(n, 0, v -> v % 97, v -> v, sum), merged, what + " (colliding keys)");
            }
        }
    }

    @Test
    public void testGroupToEqualsSequentialAndClassifiesEveryIndexOnce() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final String what = label(kit, n, c[1]) + " groupTo";
                final Visits visits = new Visits(n);

                final Map<Long, Long> grouped = kit.groupToCount(n, c[1], v -> {
                    visits.record(v);
                    return v % 13;
                });

                visits.assertEachOnce(what);
                assertEquals(kit.groupToCount(n, 0, v -> v % 13), grouped, what);

                long total = 0;

                for (final Long count : grouped.values()) {
                    total += count;
                }

                assertEquals(n, total, what);
            }
        }
    }

    @Test
    public void testReduceWithIdentityEqualsSequential() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final String what = label(kit, n, c[1]) + " reduce(identity, accumulator)";
                final AtomicInteger calls = new AtomicInteger();

                final long sum = kit.reduce(n, c[1], 0, (a, b) -> {
                    calls.incrementAndGet();
                    return a + b;
                });

                assertEquals(kit.reduce(n, 0, 0, (a, b) -> a + b), sum, what + " sum");
                // n accumulations of an element, then one per additional worker that received elements
                assertTrue(calls.get() >= n && calls.get() < n + c[1], what + " accumulator calls: " + calls.get());

                assertEquals(kit.reduce(n, 0, 0, (a, b) -> a ^ b), kit.reduce(n, c[1], 0, (a, b) -> a ^ b), what + " xor");
                assertEquals(n - 1, kit.reduce(n, c[1], -1, Math::max), what + " max");
            }
        }
    }

    @Test
    public void testReduceWithoutIdentityEqualsSequential() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final String what = label(kit, n, c[1]) + " reduce(accumulator)";
                final AtomicInteger calls = new AtomicInteger();

                final long sum = kit.reduce(n, c[1], (a, b) -> {
                    calls.incrementAndGet();
                    return a + b;
                });

                assertEquals(kit.reduce(n, 0, (a, b) -> a + b), sum, what + " sum");
                // every worker seeds its partial result with its first element: n elements need exactly n - 1 combinations
                assertEquals(n - 1, calls.get(), what + " accumulator calls");

                assertEquals(kit.reduce(n, 0, (a, b) -> a ^ b), kit.reduce(n, c[1], (a, b) -> a ^ b), what + " xor");
                assertEquals(n - 1, kit.reduce(n, c[1], Math::max), what + " max");
                assertEquals(0, kit.reduce(n, c[1], Math::min), what + " min");
            }
        }
    }

    @Test
    public void testCollectEqualsSequentialAndAccumulatesEveryIndexOnce() {
        final Supplier<long[]> supplier = () -> new long[3];
        final BiConsumer<long[], long[]> combiner = (x, y) -> {
            x[0] += y[0];
            x[1] += y[1];
            x[2] ^= y[2];
        };

        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final String what = label(kit, n, c[1]) + " collect";
                final Visits visits = new Visits(n);

                final long[] result = kit.collect(n, c[1], supplier, (r, v) -> {
                    visits.record(v);
                    r[0]++;
                    r[1] += v;
                    r[2] ^= v;
                }, combiner);

                final long[] expected = kit.collect(n, 0, supplier, (r, v) -> {
                    r[0]++;
                    r[1] += v;
                    r[2] ^= v;
                }, combiner);

                visits.assertEachOnce(what);
                assertEquals(n, result[0], what + " count");
                assertEquals(expected[1], result[1], what + " sum");
                assertEquals(expected[2], result[2], what + " xor");
            }
        }
    }

    @Test
    public void testMatchersWithoutAMatchTestEveryIndexOnce() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final String what = label(kit, n, c[1]);

                final Visits any = new Visits(n);
                assertFalse(kit.anyMatch(n, c[1], v -> {
                    any.record(v);
                    return false;
                }), what + " anyMatch");
                any.assertEachOnce(what + " anyMatch");

                final Visits all = new Visits(n);
                assertTrue(kit.allMatch(n, c[1], v -> {
                    all.record(v);
                    return true;
                }), what + " allMatch");
                all.assertEachOnce(what + " allMatch");

                final Visits none = new Visits(n);
                assertTrue(kit.noneMatch(n, c[1], v -> {
                    none.record(v);
                    return false;
                }), what + " noneMatch");
                none.assertEachOnce(what + " noneMatch");

                final Visits first = new Visits(n);
                assertEquals(-1, kit.findFirst(n, c[1], v -> {
                    first.record(v);
                    return false;
                }), what + " findFirst");
                first.assertEachOnce(what + " findFirst");

                final Visits anyFound = new Visits(n);
                assertEquals(-1, kit.findAny(n, c[1], v -> {
                    anyFound.record(v);
                    return false;
                }), what + " findAny");
                anyFound.assertEachOnce(what + " findAny");

                final Visits last = new Visits(n);
                assertEquals(-1, kit.findLast(n, c[1], v -> {
                    last.record(v);
                    return false;
                }), what + " findLast");
                last.assertEachOnce(what + " findLast");
            }
        }
    }

    @Test
    public void testMatchersWithASingleMatchAtTheStartInTheMiddleAndAtTheEnd() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];

                for (final long pos : new long[] { 0, n / 2, n - 1 }) {
                    final String what = label(kit, n, c[1]) + " match at " + pos;

                    assertTrue(kit.anyMatch(n, c[1], v -> v == pos), what + " anyMatch");
                    assertFalse(kit.allMatch(n, c[1], v -> v != pos), what + " allMatch");
                    assertFalse(kit.noneMatch(n, c[1], v -> v == pos), what + " noneMatch");
                    assertEquals(pos, kit.findAny(n, c[1], v -> v == pos), what + " findAny");
                    assertEquals(pos, kit.findFirst(n, c[1], v -> v == pos), what + " findFirst");
                    assertEquals(pos, kit.findLast(n, c[1], v -> v == pos), what + " findLast");
                }
            }
        }
    }

    @Test
    public void testFindAnyReturnsAMatchingElement() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final long found = kit.findAny(n, c[1], v -> v % 5 == 1);

                assertTrue(found >= 0 && found < n && found % 5 == 1, label(kit, n, c[1]) + " findAny: " + found);
            }
        }
    }

    @Test
    public void testFindFirstAndFindLastWithManyMatches() {
        for (final Kit kit : KITS) {
            for (final int[] c : CASES) {
                final int n = c[0];
                final String what = label(kit, n, c[1]);

                // every element matches
                assertEquals(0, kit.findFirst(n, c[1], v -> true), what + " findFirst(all)");
                assertEquals(n - 1, kit.findLast(n, c[1], v -> true), what + " findLast(all)");

                // every fifth element matches
                final long lowest = n > 3 ? 3 : -1;
                final long highest = n > 3 ? (n - 1) - ((n - 1) - 3) % 5 : -1;

                assertEquals(lowest, kit.findFirst(n, c[1], v -> v % 5 == 3), what + " findFirst(v % 5 == 3)");
                assertEquals(highest, kit.findLast(n, c[1], v -> v % 5 == 3), what + " findLast(v % 5 == 3)");

                // everything from / up to the middle matches
                final long mid = n / 2;

                assertEquals(mid, kit.findFirst(n, c[1], v -> v >= mid), what + " findFirst(v >= mid)");
                assertEquals(mid, kit.findLast(n, c[1], v -> v <= mid), what + " findLast(v <= mid)");
            }
        }
    }

    // The matches are spread over many claimed runs and the predicate is slow on the lowest (highest) one, so that
    // workers holding later (earlier) runs record their matches first: the worker that holds the run with the lowest
    // (highest) match must still test it.
    @Test
    public void testFindFirstReturnsTheLowestAndFindLastTheHighestMatchRepeatedly() {
        final int n = LARGE;
        final long lowest = 777;
        final long highest = n - 1 - 777;

        for (final Kit kit : KITS) {
            for (final int threads : new int[] { 2, 3, 8 }) {
                for (int run = 0; run < 50; run++) {
                    final String what = label(kit, n, threads) + " run " + run;

                    assertEquals(lowest, kit.findFirst(n, threads, v -> {
                        if (v == lowest) {
                            LockSupport.parkNanos(300_000);
                            return true;
                        }

                        return v % 1000 == 777;
                    }), what + " findFirst");

                    assertEquals(highest, kit.findLast(n, threads, v -> {
                        if (v == highest) {
                            LockSupport.parkNanos(300_000);
                            return true;
                        }

                        return (n - 1 - v) % 1000 == 777;
                    }), what + " findLast");
                }
            }
        }
    }

    @Test
    public void testFindFirstAndFindLastWhenOnlyTheFirstOrTheLastElementMatchesRepeatedly() {
        final int n = LARGE;

        for (final Kit kit : KITS) {
            for (final int threads : new int[] { 2, 3, 8 }) {
                for (int run = 0; run < 50; run++) {
                    final String what = label(kit, n, threads) + " run " + run;

                    assertEquals(0, kit.findFirst(n, threads, v -> v == 0), what + " findFirst(first)");
                    assertEquals(n - 1, kit.findFirst(n, threads, v -> v == n - 1), what + " findFirst(last)");
                    assertEquals(0, kit.findLast(n, threads, v -> v == 0), what + " findLast(first)");
                    assertEquals(n - 1, kit.findLast(n, threads, v -> v == n - 1), what + " findLast(last)");
                }
            }
        }
    }

    private interface Operation {
        void run(Kit kit, int n, int threads, LongConsumer callback);
    }

    private static final Map<String, Operation> OPERATIONS = new java.util.LinkedHashMap<>();

    static {
        OPERATIONS.put("forEach", (kit, n, threads, callback) -> kit.forEach(n, threads, callback));
        OPERATIONS.put("toMap", (kit, n, threads, callback) -> kit.toMap(n, threads, v -> {
            callback.accept(v);
            return v % 97;
        }, v -> v, Long::sum));
        OPERATIONS.put("groupTo", (kit, n, threads, callback) -> kit.groupToCount(n, threads, v -> {
            callback.accept(v);
            return v % 13;
        }));
        OPERATIONS.put("reduce(identity, accumulator)", (kit, n, threads, callback) -> kit.reduce(n, threads, 0, (a, b) -> {
            callback.accept(b);
            return Math.max(a, b);
        }));
        OPERATIONS.put("reduce(accumulator)", (kit, n, threads, callback) -> kit.reduce(n, threads, (a, b) -> {
            // a worker's first element arrives as `a`: the largest value passes the callback whichever worker gets it
            callback.accept(Math.max(a, b));
            return Math.max(a, b);
        }));
        OPERATIONS.put("collect", (kit, n, threads, callback) -> kit.collect(n, threads, () -> new long[1], (r, v) -> {
            callback.accept(v);
            r[0] += v;
        }, (x, y) -> x[0] += y[0]));
        OPERATIONS.put("anyMatch", (kit, n, threads, callback) -> kit.anyMatch(n, threads, v -> {
            callback.accept(v);
            return false;
        }));
        OPERATIONS.put("allMatch", (kit, n, threads, callback) -> kit.allMatch(n, threads, v -> {
            callback.accept(v);
            return true;
        }));
        OPERATIONS.put("noneMatch", (kit, n, threads, callback) -> kit.noneMatch(n, threads, v -> {
            callback.accept(v);
            return false;
        }));
        OPERATIONS.put("findFirst", (kit, n, threads, callback) -> kit.findFirst(n, threads, v -> {
            callback.accept(v);
            return false;
        }));
        OPERATIONS.put("findAny", (kit, n, threads, callback) -> kit.findAny(n, threads, v -> {
            callback.accept(v);
            return false;
        }));
        OPERATIONS.put("findLast", (kit, n, threads, callback) -> kit.findLast(n, threads, v -> {
            callback.accept(v);
            return false;
        }));
    }

    @Test
    public void testACallbackFailureInTheMiddleOfALargeArrayArrives() {
        final int n = LARGE;

        for (final Kit kit : KITS) {
            for (final Map.Entry<String, Operation> op : OPERATIONS.entrySet()) {
                for (final int threads : new int[] { 3, 8 }) {
                    // reduce(accumulator) reports max(a, b): the largest element is the one that surely passes the callback
                    final long failAt = op.getKey().equals("reduce(accumulator)") ? n - 1 : n / 2;
                    final String what = label(kit, n, threads) + " " + op.getKey();

                    final ExpectedFailure e = assertTimeoutPreemptively(Duration.ofSeconds(60),
                            () -> assertThrows(ExpectedFailure.class, () -> op.getValue().run(kit, n, threads, v -> {
                                if (v == failAt) {
                                    throw new ExpectedFailure(what);
                                }
                            }), what), what);

                    assertEquals(what, e.getMessage());
                }
            }
        }
    }

    @Test
    public void testAFailingCallbackOnEveryElementArrivesOnce() {
        for (final Kit kit : KITS) {
            for (final Map.Entry<String, Operation> op : OPERATIONS.entrySet()) {
                for (final int n : new int[] { 7, 4097 }) {
                    final String what = label(kit, n, 8) + " " + op.getKey();

                    assertTimeoutPreemptively(Duration.ofSeconds(60), () -> assertThrows(ExpectedFailure.class, () -> op.getValue().run(kit, n, 8, v -> {
                        throw new ExpectedFailure(what);
                    }), what), what);
                }
            }
        }
    }

    // With fewer than threads * 128 elements the claims are still one index per step: the worker that takes the first
    // element blocks until every other element has been processed by the other workers. A worker that had claimed a
    // run of several indices would keep the rest of its run to itself and the latch would time out.
    @Test
    public void testAShortRangeIsStillClaimedElementByElement() {
        final int[][] shortCases = { { 8, 2 }, { 8, 8 }, { 255, 2 }, { 3 * 128 - 1, 3 }, { 8 * 128 - 1, 8 } };

        for (final Kit kit : KITS) {
            for (final int[] c : shortCases) {
                final int n = c[0];
                final String what = label(kit, n, c[1]);

                for (final String opName : new String[] { "forEach", "collect", "anyMatch", "findFirst", "findLast" }) {
                    final CountDownLatch others = new CountDownLatch(n - 1);
                    final AtomicBoolean firstTaken = new AtomicBoolean();
                    final AtomicBoolean released = new AtomicBoolean();
                    final Visits visits = new Visits(n);

                    assertTimeoutPreemptively(Duration.ofSeconds(60), () -> OPERATIONS.get(opName).run(kit, n, c[1], v -> {
                        visits.record(v);

                        if (firstTaken.compareAndSet(false, true)) {
                            try {
                                released.set(others.await(30, TimeUnit.SECONDS));
                            } catch (final InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        } else {
                            others.countDown();
                        }
                    }), what + " " + opName);

                    assertTrue(released.get(), what + " " + opName + ": the other workers did not process the remaining elements");
                    visits.assertEachOnce(what + " " + opName);
                }
            }
        }
    }
}
