package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Review 2026-11-26 nit I4b: the object {@link ParallelArrayStream} got the primitive parallel streams' lock-free
 * {@code AtomicLong} ITERATOR-split cursors, the flatMap {@code isClosed()} early exit and adopt-failure state clearing,
 * and the toMap/groupTo/flatGroupTo merge guards ({@link ParallelIteratorStream}: adopt-failure ordering and merge guards).
 * None of them may change a result: every parallel operation here is compared with the sequential result over many runs,
 * thread counts, both split strategies, sizes 0, 1, 2, small and large, and sub-ranges at both ends of the array.
 */
public class ReviewFixes20261126fParallelTest extends TestBase {

    private static final int[] SIZES = { 0, 1, 2, 3, 7, 64, 1000 };
    private static final int[] THREADS = { 2, 3, 8 };
    private static final SplitStrategy[] SPLITS = { SplitStrategy.ARRAY, SplitStrategy.ITERATOR };
    private static final Comparator<Integer> NULLS_FIRST = Comparator.nullsFirst(Comparator.naturalOrder());

    /** Integer array 0..n-1 with a null at every 13th position when {@code withNulls}. */
    private static Integer[] data(final int n, final boolean withNulls) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = withNulls && i % 13 == 5 ? null : i;
        }

        return a;
    }

    private static Stream<Integer> par(final Integer[] a, final int from, final int to, final int threads, final SplitStrategy split) {
        return Stream.of(a, from, to).parallel(new ParallelSettings(threads, split, null));
    }

    private static List<Integer> range(final Integer[] a, final int from, final int to) {
        return new ArrayList<>(Arrays.asList(a).subList(from, to));
    }

    private static <T> List<T> sorted(final Collection<T> c, final Comparator<? super T> cmp) {
        final List<T> list = new ArrayList<>(c);
        list.sort(cmp);
        return list;
    }

    /** Runs {@code check} for every (size, sub-range, thread count, split) combination, {@code reps} times each. */
    private interface Check {
        void run(Integer[] a, int from, int to, int threads, SplitStrategy split);
    }

    private static void forAll(final int reps, final boolean withNulls, final Check check) {
        for (final int n : SIZES) {
            final Integer[] a = data(n, withNulls);
            // Whole array, and a sub-range that is off both ends of the backing array (exercises the cursor bounds).
            final int[][] ranges = n >= 3 ? new int[][] { { 0, n }, { 1, n - 1 } } : new int[][] { { 0, n } };

            for (final int[] r : ranges) {
                for (final int threads : THREADS) {
                    for (final SplitStrategy split : SPLITS) {
                        for (int rep = 0; rep < reps; rep++) {
                            check.run(a, r[0], r[1], threads, split);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testParallelArrayStreamIsUsed() {
        final Integer[] a = data(10, false);

        try (Stream<Integer> s = par(a, 0, 10, 4, SplitStrategy.ITERATOR)) {
            assertTrue(s instanceof ParallelArrayStream, s.getClass().getName());
        }
    }

    @Test
    public void testIntermediateOpsMatchSequential() {
        forAll(5, true, (a, from, to, threads, split) -> {
            final List<Integer> expected = sorted(range(a, from, to), NULLS_FIRST);
            final String ctx = Arrays.asList(a.length, from, to, threads, split).toString();

            assertEquals(sorted(par(a, from, to, threads, split).filter(x -> x == null || x % 3 != 0).toList(), NULLS_FIRST),
                    sorted(expected.stream().filter(x -> x == null || x % 3 != 0).collect(Collectors.toList()), NULLS_FIRST), ctx);
            assertEquals(sorted(par(a, from, to, threads, split).map(x -> x == null ? -1 : x * 2).toList(), NULLS_FIRST),
                    sorted(expected.stream().map(x -> x == null ? -1 : x * 2).collect(Collectors.toList()), NULLS_FIRST), ctx);

            final int last = to - 1;
            final List<Integer> mle = par(a, from, to, threads, split).mapLastOrElse(x -> -1000, x -> x).toList();
            final List<Integer> mleExpected = new ArrayList<>();

            for (int i = from; i < to; i++) {
                mleExpected.add(i == last ? Integer.valueOf(-1000) : a[i]);
            }

            assertEquals(sorted(mleExpected, NULLS_FIRST), sorted(mle, NULLS_FIRST), ctx);

            final List<Integer> nonNull = range(a, from, to).stream().filter(Objects::nonNull).collect(Collectors.toList());
            final int[] expectedInts = nonNull.stream().mapToInt(x -> x).sorted().toArray();
            final Integer[] nn = nonNull.toArray(new Integer[0]);

            assertEquals(Arrays.toString(expectedInts), Arrays.toString(par(nn, 0, nn.length, threads, split).mapToInt(x -> x).sorted().toArray()), ctx);
            assertEquals(Arrays.toString(nonNull.stream().mapToLong(x -> x * 3L).sorted().toArray()),
                    Arrays.toString(par(nn, 0, nn.length, threads, split).mapToLong(x -> x * 3L).sorted().toArray()), ctx);
            assertEquals(Arrays.toString(nonNull.stream().mapToDouble(x -> x / 2.0).sorted().toArray()),
                    Arrays.toString(par(nn, 0, nn.length, threads, split).mapToDouble(x -> x / 2.0).sorted().toArray()), ctx);
            assertEquals(nonNull.size(), par(nn, 0, nn.length, threads, split).mapToChar(x -> (char) ('a' + x % 26)).count(), ctx);

            final List<Integer> seen = Collections.synchronizedList(new ArrayList<>()); // null elements: no ConcurrentLinkedQueue
            assertEquals(expected, sorted(par(a, from, to, threads, split).onEach(seen::add).toList(), NULLS_FIRST), ctx);
            assertEquals(expected, sorted(seen, NULLS_FIRST), ctx);
        });
    }

    @Test
    public void testFlatMapsMatchSequential() {
        forAll(5, true, (a, from, to, threads, split) -> {
            final String ctx = Arrays.asList(a.length, from, to, threads, split).toString();
            final List<Integer> src = range(a, from, to);
            final List<Integer> expected = new ArrayList<>();

            for (final Integer x : src) {
                expected.add(x);
                expected.add(x == null ? null : -x);
            }

            expected.sort(NULLS_FIRST);

            final AtomicInteger opened = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();

            assertEquals(expected, sorted(par(a, from, to, threads, split).flatMap(x -> {
                opened.incrementAndGet();
                return Stream.of(x, x == null ? null : -x).onClose(closed::incrementAndGet);
            }).toList(), NULLS_FIRST), ctx);
            assertEquals(src.size(), opened.get(), ctx);
            assertEquals(opened.get(), closed.get(), ctx);

            assertEquals(expected, sorted(par(a, from, to, threads, split).flatmap(x -> Arrays.asList(x, x == null ? null : -x)).toList(), NULLS_FIRST), ctx);
            assertEquals(expected, sorted(par(a, from, to, threads, split).flatMapArray(x -> new Integer[] { x, x == null ? null : -x }).toList(), NULLS_FIRST),
                    ctx);
            // A null mapped array / stream contributes nothing.
            assertEquals(0, par(a, from, to, threads, split).flatMapArray(x -> (Integer[]) null).count(), ctx);
            assertEquals(0, par(a, from, to, threads, split).flatMap(x -> (Stream<Integer>) null).count(), ctx);

            final int[] expectedInts = src.stream().filter(Objects::nonNull).flatMapToInt(x -> java.util.stream.IntStream.of(x, -x)).sorted().toArray();
            assertEquals(Arrays.toString(expectedInts),
                    Arrays.toString(par(a, from, to, threads, split).filter(Objects::nonNull).flatMapToInt(x -> IntStream.of(x, -x)).sorted().toArray()), ctx);
            assertEquals(Arrays.toString(expectedInts),
                    Arrays.toString(par(a, from, to, threads, split).flatMapToInt(x -> x == null ? IntStream.empty() : IntStream.of(x, -x)).sorted().toArray()),
                    ctx);
            assertEquals(expectedInts.length,
                    par(a, from, to, threads, split).flatMapToLong(x -> x == null ? LongStream.empty() : LongStream.of(x, -x)).count(), ctx);
            assertEquals(expectedInts.length,
                    par(a, from, to, threads, split).flatMapToDouble(x -> x == null ? DoubleStream.empty() : DoubleStream.of(x, -x)).count(), ctx);
            assertEquals(expectedInts.length,
                    par(a, from, to, threads, split).flatMapToChar(x -> x == null ? CharStream.empty() : CharStream.of('a', 'b')).count(), ctx);
            assertEquals(expectedInts.length,
                    par(a, from, to, threads, split).flatMapToByte(x -> x == null ? ByteStream.empty() : ByteStream.of((byte) 1, (byte) 2)).count(), ctx);
            assertEquals(expectedInts.length,
                    par(a, from, to, threads, split).flatMapToShort(x -> x == null ? ShortStream.empty() : ShortStream.of((short) 1, (short) 2)).count(), ctx);
            assertEquals(expectedInts.length,
                    par(a, from, to, threads, split).flatMapToFloat(x -> x == null ? FloatStream.empty() : FloatStream.of(1f, 2f)).count(), ctx);
        });
    }

    @Test
    public void testTerminalOpsMatchSequential() {
        forAll(5, false, (a, from, to, threads, split) -> {
            final String ctx = Arrays.asList(a.length, from, to, threads, split).toString();
            final List<Integer> src = range(a, from, to);

            // forEach
            final AtomicLong sum = new AtomicLong();
            par(a, from, to, threads, split).forEach(sum::addAndGet);
            assertEquals(src.stream().mapToLong(x -> x).sum(), sum.get(), ctx);

            final ConcurrentLinkedQueue<String> pairs = new ConcurrentLinkedQueue<>();
            par(a, from, to, threads, split).forEach(x -> Arrays.asList(x, x + 1), (x, u) -> pairs.add(x + ":" + u));
            final List<String> expectedPairs = new ArrayList<>();
            src.forEach(x -> {
                expectedPairs.add(x + ":" + x);
                expectedPairs.add(x + ":" + (x + 1));
            });
            assertEquals(sorted(expectedPairs, Comparator.naturalOrder()), sorted(pairs, Comparator.naturalOrder()), ctx);

            final AtomicInteger triples = new AtomicInteger();
            par(a, from, to, threads, split).forEach(x -> Arrays.asList(x, x), y -> Arrays.asList(y, y, y), (x, y, z) -> triples.incrementAndGet());
            assertEquals(src.size() * 6, triples.get(), ctx);

            // toMap / groupTo / flatGroupTo / toMultimap
            final Map<Integer, Integer> expectedToMap = new HashMap<>();
            src.forEach(x -> expectedToMap.merge(x % 10, x, Integer::sum));
            assertEquals(expectedToMap, par(a, from, to, threads, split).toMap(x -> x % 10, x -> x, Integer::sum), ctx);

            // ARRAY split merges slices in order, so a LinkedHashMap keeps the sequential key order.
            final Map<Integer, Integer> seqLinked = Stream.of(a, from, to).toMap(x -> x % 7, x -> x, Integer::sum, LinkedHashMap::new);
            final Map<Integer, Integer> parLinked = par(a, from, to, threads, split).toMap(x -> x % 7, x -> x, Integer::sum, LinkedHashMap::new);
            assertEquals(seqLinked, parLinked, ctx);

            if (split == SplitStrategy.ARRAY) {
                assertEquals(new ArrayList<>(seqLinked.keySet()), new ArrayList<>(parLinked.keySet()), ctx);
            }

            final Map<Integer, Long> expectedCounts = src.stream().collect(Collectors.groupingBy(x -> x % 4, Collectors.counting()));
            assertEquals(expectedCounts, par(a, from, to, threads, split).groupTo(x -> x % 4, Collectors.counting()), ctx);

            final Map<Integer, List<Integer>> grouped = par(a, from, to, threads, split).groupTo(x -> x % 5);
            final Map<Integer, List<Integer>> expectedGrouped = src.stream().collect(Collectors.groupingBy(x -> x % 5));
            assertEquals(expectedGrouped.keySet(), grouped.keySet(), ctx);
            expectedGrouped.forEach((k, v) -> assertEquals(v, sorted(grouped.get(k), NULLS_FIRST), ctx));

            final Map<Integer, Long> expectedFlat = new HashMap<>();
            src.forEach(x -> {
                expectedFlat.merge(x % 3, 1L, Long::sum);
                expectedFlat.merge(100 + x % 5, 1L, Long::sum);
            });
            assertEquals(expectedFlat, par(a, from, to, threads, split).flatGroupTo(x -> Arrays.asList(x % 3, 100 + x % 5), Collectors.counting()), ctx);

            final ListMultimap<Integer, Integer> mm = par(a, from, to, threads, split).toMultimap(x -> x % 6);
            final Map<Integer, List<Integer>> expectedMm = src.stream().collect(Collectors.groupingBy(x -> x % 6));
            assertEquals(expectedMm.keySet(), mm.keySet(), ctx);
            expectedMm.forEach((k, v) -> assertEquals(v, sorted(mm.get(k), NULLS_FIRST), ctx));

            // reduce / collect
            final Optional<Integer> red = par(a, from, to, threads, split).reduce(Integer::sum).toJdkOptional();
            assertEquals(src.stream().reduce(Integer::sum), red, ctx);
            assertEquals(src.stream().mapToInt(x -> x).sum(), (int) par(a, from, to, threads, split).reduce(0, Integer::sum, Integer::sum), ctx);
            assertEquals(src.size(), par(a, from, to, threads, split).collect(ArrayList::new, ArrayList::add, ArrayList::addAll).size(), ctx);
            assertEquals(src, sorted(par(a, from, to, threads, split).collect(Collectors.toList()), NULLS_FIRST), ctx);

            // matches
            for (final int target : new int[] { -1, from, (from + to) / 2, to - 1 }) {
                final boolean present = src.contains(target);
                assertEquals(present, par(a, from, to, threads, split).anyMatch(x -> x == target), ctx);
                assertEquals(!present, par(a, from, to, threads, split).noneMatch(x -> x == target), ctx);
                assertEquals(src.stream().allMatch(x -> x != target), par(a, from, to, threads, split).allMatch(x -> x != target), ctx);
            }

            final long evens = src.stream().filter(x -> x % 2 == 0).count();
            assertEquals(true, par(a, from, to, threads, split).hasMatchCountBetween(evens, evens, x -> x % 2 == 0), ctx);
            assertEquals(evens > 0, par(a, from, to, threads, split).hasMatchCountBetween(1, Long.MAX_VALUE, x -> x % 2 == 0), ctx);
            assertEquals(false, par(a, from, to, threads, split).hasMatchCountBetween(evens + 1, evens + 1, x -> x % 2 == 0), ctx);

            // findFirst / findAny / findLast
            assertFinds(a, from, to, threads, split, ctx);
        });
    }

    private static void assertFinds(final Integer[] a, final int from, final int to, final int threads, final SplitStrategy split, final String ctx) {
        final List<Integer> src = range(a, from, to);

        for (final int mod : new int[] { 1, 2, 7, 100, 100000 }) {
            final Optional<Integer> first = src.stream().filter(x -> x != null && x % mod == mod - 1).findFirst();
            Integer last = null;

            for (final Integer x : src) {
                if (x != null && x % mod == mod - 1) {
                    last = x;
                }
            }

            assertEquals(first, par(a, from, to, threads, split).findFirst(x -> x != null && x % mod == mod - 1).toJdkOptional(), ctx + mod);
            assertEquals(Optional.ofNullable(last), par(a, from, to, threads, split).findLast(x -> x != null && x % mod == mod - 1).toJdkOptional(), ctx + mod);

            final Optional<Integer> any = par(a, from, to, threads, split).findAny(x -> x != null && x % mod == mod - 1).toJdkOptional();
            assertEquals(first.isPresent(), any.isPresent(), ctx + mod);

            if (any.isPresent()) {
                assertEquals(mod - 1, any.get() % mod, ctx + mod);
                assertTrue(src.contains(any.get()), ctx + mod);
            }
        }

        // Tail/head elements of the sub-range: findLast must never look below fromIndex, findFirst never at or past toIndex.
        if (to > from) {
            final Integer head = a[from];
            final Integer tail = a[to - 1];
            assertEquals(Optional.of(head), par(a, from, to, threads, split).findFirst(x -> true).toJdkOptional(), ctx);
            assertEquals(Optional.of(tail), par(a, from, to, threads, split).findLast(x -> true).toJdkOptional(), ctx);

            if (from > 0) {
                assertEquals(Optional.empty(), par(a, from, to, threads, split).findLast(x -> Objects.equals(x, a[from - 1])).toJdkOptional(), ctx);
            }

            if (to < a.length) {
                assertEquals(Optional.empty(), par(a, from, to, threads, split).findFirst(x -> Objects.equals(x, a[to])).toJdkOptional(), ctx);
            }
        }
    }

    /** Many repetitions of the order-sensitive and claiming-sensitive operations (findFirst/findLast/anyMatch/toMap/groupTo/flatMap). */
    @Test
    @Tag("slow-test")
    public void testManyRunsMatchSequential() {
        final int reps = 300;

        for (final int n : new int[] { 0, 1, 2, 5, 100, 1000 }) {
            final Integer[] a = data(n, false);
            final List<Integer> src = Arrays.asList(a);
            final Integer expectedLast = n == 0 ? null : n - 1;
            final Map<Integer, Integer> expectedToMap = new HashMap<>();
            src.forEach(x -> expectedToMap.merge(x % 10, x, Integer::sum));
            final Map<Integer, Long> expectedCounts = src.stream().collect(Collectors.groupingBy(x -> x % 4, Collectors.counting()));
            final List<Integer> expectedFlat = new ArrayList<>();
            src.forEach(x -> {
                expectedFlat.add(x);
                expectedFlat.add(-x - 1);
            });
            expectedFlat.sort(NULLS_FIRST);

            for (final int threads : new int[] { 2, 4, 8, 16 }) {
                for (final SplitStrategy split : SPLITS) {
                    final String ctx = n + "/" + threads + "/" + split;

                    for (int rep = 0; rep < reps; rep++) {
                        assertEquals(Optional.ofNullable(expectedLast), par(a, 0, n, threads, split).findLast(x -> true).toJdkOptional(), ctx);
                        assertEquals(n > 3 ? Optional.of(3) : Optional.empty(), par(a, 0, n, threads, split).findFirst(x -> x >= 3).toJdkOptional(), ctx);
                        assertEquals(n == 0 ? Optional.empty() : Optional.of((n - 1) % 2 == 0 ? n - 1 : n - 2),
                                par(a, 0, n, threads, split).findLast(x -> x % 2 == 0).toJdkOptional(), ctx);
                        assertEquals(n > 0, par(a, 0, n, threads, split).anyMatch(x -> x == n - 1), ctx);
                        assertEquals(expectedToMap, par(a, 0, n, threads, split).toMap(x -> x % 10, x -> x, Integer::sum), ctx);
                        assertEquals(expectedCounts, par(a, 0, n, threads, split).groupTo(x -> x % 4, Collectors.counting()), ctx);
                        assertEquals(expectedFlat, sorted(par(a, 0, n, threads, split).flatMap(x -> Stream.of(x, -x - 1)).toList(), NULLS_FIRST), ctx);
                    }
                }
            }
        }
    }

    @Test
    public void testExceptionsPropagateAsBefore() {
        final Integer[] a = data(500, false);
        final int boom = 377;

        for (final int threads : THREADS) {
            for (final SplitStrategy split : SPLITS) {
                for (int rep = 0; rep < 20; rep++) {
                    // No element matches, so the throwing element is always tested: the failure must surface.
                    final Supplier<Stream<Integer>> s = () -> par(a, 0, a.length, threads, split);
                    assertBoom(() -> s.get().findFirst(x -> check(x, boom)));
                    assertBoom(() -> s.get().findLast(x -> check(x, boom)));
                    assertBoom(() -> s.get().findAny(x -> check(x, boom)));
                    assertBoom(() -> s.get().anyMatch(x -> check(x, boom)));
                    assertBoom(() -> s.get().hasMatchCountBetween(1, 1, x -> check(x, boom)));
                    assertBoom(() -> s.get().toMap(x -> check(x, boom) ? x : x, x -> x));
                    assertBoom(() -> s.get().groupTo(x -> check(x, boom) ? x % 3 : x % 3, Collectors.counting()));
                    assertBoom(() -> s.get().flatGroupTo(x -> check(x, boom) ? Arrays.asList(x) : Arrays.asList(x), Collectors.counting()));
                    // Both arguments: under the ITERATOR split the throwing element can be a worker's starting value,
                    // which then reaches the accumulator as x (or in the final combine), never as y (review 2026-11-27).
                    assertBoom(() -> s.get().reduce((x, y) -> check(x, boom) || check(y, boom) ? x : x + y));
                    assertBoom(() -> s.get().reduce(0, (x, y) -> check(y, boom) ? x : x + y, Integer::sum));
                    assertBoom(() -> s.get().filter(x -> check(x, boom)).toList());
                    assertBoom(() -> s.get().map(x -> check(x, boom) ? x : x).toList());
                    assertBoom(() -> s.get().flatMap(x -> check(x, boom) ? Stream.of(x) : Stream.of(x)).toList());
                    assertBoom(() -> s.get().forEach(x -> check(x, boom)));

                    // Duplicate key with the default (throwing) merger: same exception type as the sequential stream.
                    final Class<? extends Throwable> dupType = assertThrows(RuntimeException.class, () -> Stream.of(a).toMap(x -> x % 2, x -> x)).getClass();
                    assertEquals(dupType, assertThrows(RuntimeException.class, () -> s.get().toMap(x -> x % 2, x -> x)).getClass());
                }
            }
        }
    }

    /** A selected null element still fails with NullPointerException (Optional.of), as before. */
    @Test
    public void testNullSelectedElementStillThrowsNpe() {
        final Integer[] a = { 1, null, 3, null, 5 };

        for (final int threads : THREADS) {
            for (final SplitStrategy split : SPLITS) {
                assertThrows(NullPointerException.class, () -> par(a, 0, a.length, threads, split).findFirst(Objects::isNull));
                assertThrows(NullPointerException.class, () -> par(a, 0, a.length, threads, split).findLast(Objects::isNull));
                assertThrows(NullPointerException.class, () -> par(a, 0, a.length, threads, split).findAny(Objects::isNull));
            }
        }
    }

    /** Every sub-stream a parallel flatMap opens is closed, also when a short-circuiting terminal closes the pipeline early. */
    @Test
    public void testFlatMapClosesEveryOpenedSubStreamOnEarlyClose() throws Exception {
        final Integer[] a = data(2000, false);

        for (final int threads : THREADS) {
            for (final SplitStrategy split : SPLITS) {
                for (int rep = 0; rep < 20; rep++) {
                    final AtomicInteger opened = new AtomicInteger();
                    final AtomicInteger closed = new AtomicInteger();

                    final List<Integer> head = par(a, 0, a.length, threads, split).flatMap(x -> {
                        opened.incrementAndGet();
                        return Stream.of(x, x).onClose(closed::incrementAndGet);
                    }).limit(5).toList();

                    assertEquals(5, head.size());

                    // Workers may still be finishing their current element after the terminal returned: a worker that passed its
                    // closed check just before close() can still call the mapper afterwards and then closes that sub-stream itself.
                    // Compare one snapshot (opened read before closed; closed never exceeds opened) instead of re-reading both
                    // counters for the assertion after the loop saw them equal (deep review 2026-11-27 G15).
                    final long deadline = System.currentTimeMillis() + 20_000;
                    int o = opened.get();
                    int c = closed.get();

                    while (o != c && System.currentTimeMillis() < deadline) {
                        Thread.sleep(5);
                        o = opened.get();
                        c = closed.get();
                    }

                    assertEquals(o, c, threads + "/" + split);
                    assertTrue(opened.get() < a.length, "mapper kept running over the whole source: " + opened.get());
                }
            }
        }
    }

    private static boolean check(final Integer x, final int boom) {
        if (x == boom) {
            throw new IllegalStateException("boom-I4b");
        }

        return false;
    }

    private static void assertBoom(final org.junit.jupiter.api.function.Executable e) {
        final IllegalStateException ex = assertThrows(IllegalStateException.class, e);
        assertEquals("boom-I4b", ex.getMessage());
    }

    // ------------------------------------------------------------------------------------------------------------------
    // A/B timing (perf, not part of the unit suite): run against the old and the new build and compare the printed times.
    // ------------------------------------------------------------------------------------------------------------------

    private static long time(final int warmup, final int runs, final Runnable r) {
        for (int i = 0; i < warmup; i++) {
            r.run();
        }

        long best = Long.MAX_VALUE;

        for (int i = 0; i < runs; i++) {
            final long t0 = System.nanoTime();
            r.run();
            best = Math.min(best, System.nanoTime() - t0);
        }

        return best;
    }

    @Test
    @Tag("slow-test")
    public void benchmarkFindLastAndIteratorSplit() {
        final int n = 2_000_000;
        final Integer[] a = data(n, false);
        final int threads = 8;
        final List<String> lines = new ArrayList<>();
        final long[] sink = new long[1];

        for (int round = 0; round < 2; round++) {
            lines.clear();
            // findLast, match only in the top slice: lower slices can skip their scan once the match is known.
            lines.add("findLast ARRAY top-match      : "
                    + time(5, 20, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ARRAY).findLast(x -> x == n - 1000 || slowFalse(x)).orElse(0)) / 1000
                    + " us");
            lines.add("findLast ARRAY no-match       : "
                    + time(5, 20, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ARRAY).findLast(x -> x < 0).orElse(0)) / 1000 + " us");
            lines.add("findLast ITERATOR top-match   : "
                    + time(5, 20, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ITERATOR).findLast(x -> x == n - 1000).orElse(0)) / 1000 + " us");
            lines.add("findLast ITERATOR no-match    : "
                    + time(5, 20, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ITERATOR).findLast(x -> x < 0).orElse(0)) / 1000 + " us");
            lines.add("anyMatch ITERATOR no-match    : "
                    + time(5, 20, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ITERATOR).anyMatch(x -> x < 0) ? 1 : 0) / 1000 + " us");
            lines.add("forEach ITERATOR              : " + time(5, 20, () -> {
                final AtomicLong s = new AtomicLong();
                par(a, 0, n, threads, SplitStrategy.ITERATOR).forEach(x -> {
                    if (x < 0) {
                        s.incrementAndGet();
                    }
                });
                sink[0] += s.get();
            }) / 1000 + " us");
            lines.add("reduce ITERATOR               : "
                    + time(5, 20, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ITERATOR).reduce(0, (x, y) -> x + y, Integer::sum)) / 1000 + " us");
            lines.add("toMap ITERATOR (100 keys)     : "
                    + time(3, 10, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ITERATOR).toMap(x -> x % 100, x -> 1, Integer::sum).size()) / 1000
                    + " us");
            lines.add("filter.count ITERATOR         : "
                    + time(3, 10, () -> sink[0] += par(a, 0, n, threads, SplitStrategy.ITERATOR).filter(x -> x % 1000 == 0).count()) / 1000 + " us");
            lines.add("map.count ITERATOR            : "
                    + time(3, 10, () -> sink[0] += par(a, 0, n / 4, threads, SplitStrategy.ITERATOR).map(x -> x + 1).count()) / 1000 + " us");
        }

        lines.forEach(System.out::println);
        System.out.println("sink " + sink[0]);

        if (sink[0] == 42) {
            fail();
        }
    }

    private static boolean slowFalse(final Integer x) {
        // A little per-element work so a scan that could have been skipped is visible.
        return Integer.toString(x).length() > 20;
    }
}
