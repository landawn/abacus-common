package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, group G24: ParallelArrayIntStream. The review found no behaviour defect; these tests pin what
 * the review verified by comparing every overridden operation with the sequential ArrayIntStream.
 */
public class DeepReview20261130G24Test extends TestBase {

    private static final int[] SIZES = { 2, 3, 5, 33, 257 };
    private static final int[] THREADS = { 2, 3, 7 };
    private static final int FROM = 3;

    private static int[] source(final int n) {
        final int[] a = new int[n + 5];

        for (int i = 0; i < a.length; i++) {
            a[i] = (i * 31 + 7) % 101 - 20;
        }

        return a;
    }

    private static IntStream parallel(final int[] a, final int from, final int to, final int threads, final SplitStrategy splitStrategy) {
        return new ParallelArrayIntStream(a, from, to, false, threads, splitStrategy, null, false, null);
    }

    private static int[] sorted(final int[] a) {
        final int[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    private static String outcome(final Callable<?> call) {
        try {
            return "OK:" + call.call();
        } catch (final Throwable e) {
            return e.getClass().getName() + ":" + e.getMessage();
        }
    }

    // Every element-producing step returns the same elements as the sequential stream (in any order), for both split
    // strategies, a range inside a larger array, and sizes around the slice boundaries (fewer elements than threads,
    // a rounded-up slice size that leaves trailing slices empty).
    @Test
    public void testIntermediateOpsReturnTheSequentialElements() {
        for (final int n : SIZES) {
            final int[] a = source(n);
            final int to = FROM + n;

            for (final int t : THREADS) {
                for (final SplitStrategy ss : SplitStrategy.values()) {
                    final String cfg = "n=" + n + " t=" + t + " " + ss;
                    final Supplier<IntStream> p = () -> parallel(a, FROM, to, t, ss);
                    final Supplier<IntStream> s = () -> IntStream.of(a, FROM, to);
                    final int pivot = a[FROM + n / 2];

                    assertArrayEquals(sorted(s.get().filter(x -> x % 3 == 0).toArray()), sorted(p.get().filter(x -> x % 3 == 0).toArray()), cfg);
                    assertEquals(0, p.get().filter(x -> x > 1000).count(), cfg);
                    assertArrayEquals(sorted(s.get().toArray()), sorted(p.get().takeWhile(x -> x < 1000).toArray()), cfg);
                    assertEquals(0, p.get().takeWhile(x -> x > 1000).count(), cfg);
                    // dropWhile drops its prefix under one lock, so the retained elements are exactly the sequential ones.
                    assertArrayEquals(sorted(s.get().dropWhile(x -> x != pivot).toArray()), sorted(p.get().dropWhile(x -> x != pivot).toArray()), cfg);
                    assertEquals(0, p.get().dropWhile(x -> x < 1000).count(), cfg);
                    assertArrayEquals(sorted(s.get().map(x -> x * 2).toArray()), sorted(p.get().map(x -> x * 2).toArray()), cfg);
                    assertEquals(s.get().mapToChar(x -> (char) (x + 100)).sorted().toList(), p.get().mapToChar(x -> (char) (x + 100)).sorted().toList(), cfg);
                    assertEquals(s.get().mapToByte(x -> (byte) x).sorted().toList(), p.get().mapToByte(x -> (byte) x).sorted().toList(), cfg);
                    assertEquals(s.get().mapToShort(x -> (short) x).sorted().toList(), p.get().mapToShort(x -> (short) x).sorted().toList(), cfg);
                    assertEquals(s.get().mapToLong(x -> x * 3L).sorted().toList(), p.get().mapToLong(x -> x * 3L).sorted().toList(), cfg);
                    assertEquals(s.get().mapToFloat(x -> x / 2f).sorted().toList(), p.get().mapToFloat(x -> x / 2f).sorted().toList(), cfg);
                    assertEquals(s.get().mapToDouble(x -> x / 2d).sorted().toList(), p.get().mapToDouble(x -> x / 2d).sorted().toList(), cfg);
                    assertEquals(s.get().mapToObj(x -> "v" + x).sorted().toList(), p.get().mapToObj(x -> "v" + x).sorted().toList(), cfg);

                    assertArrayEquals(sorted(s.get().flatMap(x -> x % 2 == 0 ? null : IntStream.of(x, x + 1)).toArray()),
                            sorted(p.get().flatMap(x -> x % 2 == 0 ? null : IntStream.of(x, x + 1)).toArray()), cfg);
                    assertArrayEquals(sorted(s.get().flatmap(x -> x % 2 == 0 ? null : Arrays.asList(x, null, x + 2)).toArray()),
                            sorted(p.get().flatmap(x -> x % 2 == 0 ? null : Arrays.asList(x, null, x + 2)).toArray()), cfg);
                    assertArrayEquals(sorted(s.get().flatMapArray(x -> x % 3 == 0 ? null : x % 3 == 1 ? new int[0] : new int[] { x, -x }).toArray()),
                            sorted(p.get().flatMapArray(x -> x % 3 == 0 ? null : x % 3 == 1 ? new int[0] : new int[] { x, -x }).toArray()), cfg);
                    assertEquals(s.get().flatMapToChar(x -> CharStream.of((char) (x + 50), 'z')).sorted().toList(),
                            p.get().flatMapToChar(x -> CharStream.of((char) (x + 50), 'z')).sorted().toList(), cfg);
                    assertEquals(s.get().flatMapToByte(x -> ByteStream.of((byte) x)).sorted().toList(),
                            p.get().flatMapToByte(x -> ByteStream.of((byte) x)).sorted().toList(), cfg);
                    assertEquals(s.get().flatMapToShort(x -> ShortStream.of((short) x)).sorted().toList(),
                            p.get().flatMapToShort(x -> ShortStream.of((short) x)).sorted().toList(), cfg);
                    assertEquals(s.get().flatMapToLong(x -> LongStream.of(x, 5L)).sorted().toList(),
                            p.get().flatMapToLong(x -> LongStream.of(x, 5L)).sorted().toList(), cfg);
                    assertEquals(s.get().flatMapToFloat(x -> FloatStream.of(x)).sorted().toList(),
                            p.get().flatMapToFloat(x -> FloatStream.of(x)).sorted().toList(), cfg);
                    assertEquals(s.get().flatMapToDouble(x -> DoubleStream.of(x, 0.5)).sorted().toList(),
                            p.get().flatMapToDouble(x -> DoubleStream.of(x, 0.5)).sorted().toList(), cfg);
                    assertEquals(s.get().flatMapToObj(x -> x % 2 == 0 ? null : Stream.of("a" + x, "b" + x)).sorted().toList(),
                            p.get().flatMapToObj(x -> x % 2 == 0 ? null : Stream.of("a" + x, "b" + x)).sorted().toList(), cfg);
                    assertEquals(s.get().flatMapArrayToObj(x -> x % 2 == 0 ? null : new String[] { "a" + x, "b" + x }).sorted().toList(),
                            p.get().flatMapArrayToObj(x -> x % 2 == 0 ? null : new String[] { "a" + x, "b" + x }).sorted().toList(), cfg);
                    assertEquals(s.get().flatmapToObj(x -> x % 2 == 0 ? null : Arrays.asList("a" + x, "b" + x)).sorted().toList(),
                            p.get().flatmapToObj(x -> x % 2 == 0 ? null : Arrays.asList("a" + x, "b" + x)).sorted().toList(), cfg);
                }
            }
        }
    }

    // The elements a parallel takeWhile returns always include the sequential prefix (an index, once claimed, is tested
    // even after a sibling has seen the first non-matching element) and never an element that fails the predicate.
    @Test
    public void testTakeWhileContainsTheSequentialPrefix() {
        for (final int n : SIZES) {
            final int[] a = new int[n];

            for (int i = 0; i < n; i++) {
                a[i] = i;
            }

            final int stopAt = n / 2;

            for (final int t : THREADS) {
                for (final SplitStrategy ss : SplitStrategy.values()) {
                    for (int round = 0; round < 5; round++) {
                        final int[] result = sorted(parallel(a, 0, n, t, ss).takeWhile(x -> x != stopAt).toArray());

                        assertTrue(result.length >= stopAt, "n=" + n + " t=" + t + " " + ss + ": " + Arrays.toString(result));

                        for (int i = 0; i < stopAt; i++) {
                            assertEquals(i, result[i]);
                        }

                        assertTrue(Arrays.binarySearch(result, stopAt) < 0);
                    }
                }
            }
        }
    }

    @Test
    public void testTerminalOpsMatchTheSequentialStream() throws Exception {
        for (final int n : SIZES) {
            final int[] a = source(n);
            final int to = FROM + n;

            for (final int t : THREADS) {
                for (final SplitStrategy ss : SplitStrategy.values()) {
                    final String cfg = "n=" + n + " t=" + t + " " + ss;
                    final Supplier<IntStream> p = () -> parallel(a, FROM, to, t, ss);
                    final Supplier<IntStream> s = () -> IntStream.of(a, FROM, to);

                    final ConcurrentLinkedQueue<Integer> seen = new ConcurrentLinkedQueue<>();
                    p.get().forEach(seen::add);
                    final List<Integer> seenSorted = new ArrayList<>(seen);
                    Collections.sort(seenSorted);
                    assertEquals(s.get().sorted().boxed().toList(), seenSorted, cfg);

                    assertEquals(s.get().toMap(x -> x % 10, x -> x, Integer::sum, () -> new TreeMap<Integer, Integer>()),
                            p.get().toMap(x -> x % 10, x -> x, Integer::sum, () -> new TreeMap<Integer, Integer>()), cfg);
                    assertEquals(s.get().groupTo(x -> x % 10, java.util.stream.Collectors.counting(), () -> new TreeMap<Integer, Long>()),
                            p.get().groupTo(x -> x % 10, java.util.stream.Collectors.counting(), () -> new TreeMap<Integer, Long>()), cfg);
                    assertEquals(s.get().reduce(0, Integer::sum), p.get().reduce(0, Integer::sum), cfg);
                    assertEquals(s.get().reduce(Math::min), p.get().reduce(Math::min), cfg);
                    assertEquals(s.get().reduce(Integer::sum), p.get().reduce(Integer::sum), cfg);

                    final IntList collected = p.get().collect(IntList::new, IntList::add, IntList::addAll);
                    collected.sort();
                    assertEquals(s.get().sorted().toIntList(), collected, cfg);

                    if (ss == SplitStrategy.ARRAY) {
                        // ARRAY: the partial results are combined in slice order, so encounter order is preserved.
                        assertEquals(s.get().toIntList(), p.get().collect(IntList::new, IntList::add, IntList::addAll), cfg);
                        assertEquals(s.get().toMap(x -> x % 10, x -> "" + x, (x, y) -> x + "," + y, () -> new LinkedHashMap<Integer, String>()).toString(),
                                p.get().toMap(x -> x % 10, x -> "" + x, (x, y) -> x + "," + y, () -> new LinkedHashMap<Integer, String>()).toString(), cfg);
                        assertEquals(
                                s.get()
                                        .groupTo(x -> x % 10, java.util.stream.Collectors.toList(), () -> new LinkedHashMap<Integer, List<Integer>>())
                                        .toString(),
                                p.get()
                                        .groupTo(x -> x % 10, java.util.stream.Collectors.toList(), () -> new LinkedHashMap<Integer, List<Integer>>())
                                        .toString(),
                                cfg);
                    }

                    for (final int value : new int[] { a[FROM], a[to - 1], a[FROM + n / 2], 9999 }) {
                        assertEquals(s.get().anyMatch(x -> x == value), p.get().anyMatch(x -> x == value), cfg);
                        assertEquals(s.get().allMatch(x -> x != value), p.get().allMatch(x -> x != value), cfg);
                        assertEquals(s.get().noneMatch(x -> x == value), p.get().noneMatch(x -> x == value), cfg);
                        assertEquals(s.get().findAny(x -> x == value), p.get().findAny(x -> x == value), cfg);
                    }

                    for (int m = 2; m < 9; m++) {
                        final int mod = m;
                        assertEquals(s.get().findFirst(x -> Math.floorMod(x, mod) == 1), p.get().findFirst(x -> Math.floorMod(x, mod) == 1), cfg + " %" + m);
                        assertEquals(s.get().findLast(x -> Math.floorMod(x, mod) == 1), p.get().findLast(x -> Math.floorMod(x, mod) == 1), cfg + " %" + m);
                    }

                    assertFalse(p.get().findFirst(x -> x > 1000).isPresent(), cfg);
                    assertFalse(p.get().findLast(x -> x > 1000).isPresent(), cfg);
                }
            }
        }
    }

    // zipWith: the tuples are formed in encounter order whatever the number of workers (only the output order is not
    // guaranteed), also when the partner is shorter, longer, empty, or not array-backed.
    @Test
    public void testZipWithFormsTuplesInEncounterOrder() {
        final int n = 257;
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        for (final SplitStrategy ss : SplitStrategy.values()) {
            for (final int bn : new int[] { 0, 1, n - 1, n, n + 9 }) {
                final int[] b = new int[bn];

                for (int i = 0; i < bn; i++) {
                    b[i] = i;
                }

                for (int kind = 0; kind < 2; kind++) {
                    final boolean arrayBacked = kind == 0;
                    final Supplier<IntStream> bs = () -> arrayBacked ? IntStream.of(b) : IntStream.of(b).map(x -> x);
                    final String cfg = ss + " bn=" + bn + " arrayBacked=" + arrayBacked;
                    final int min = Math.min(n, bn);
                    final int max = Math.max(n, bn);

                    final int[] zipped = sorted(parallel(a, 0, n, 4, ss).zipWith(bs.get(), (x, y) -> x == y ? x : -1).toArray());
                    assertEquals(min, zipped.length, cfg);

                    for (int i = 0; i < min; i++) {
                        assertEquals(i, zipped[i], cfg);
                    }

                    final int[] zipped3 = sorted(parallel(a, 0, n, 4, ss).zipWith(bs.get(), bs.get(), (x, y, z) -> x == y && y == z ? x : -1).toArray());
                    assertEquals(min, zipped3.length, cfg);

                    for (int i = 0; i < min; i++) {
                        assertEquals(i, zipped3[i], cfg);
                    }

                    // Padded: the index is on whichever side still has elements; the other side is the padding value.
                    final int[] padded = sorted(
                            parallel(a, 0, n, 4, ss).zipWith(bs.get(), -7, -9, (x, y) -> x == y ? x : x == -7 ? y : y == -9 ? x : -1).toArray());
                    assertEquals(max, padded.length, cfg);

                    for (int i = 0; i < max; i++) {
                        assertEquals(i, padded[i], cfg);
                    }

                    final int[] padded3 = sorted(parallel(a, 0, n, 4, ss)
                            .zipWith(bs.get(), bs.get(), -7, -9, -9, (x, y, z) -> y != z ? -1 : x == y ? x : x == -7 ? y : y == -9 ? x : -1)
                            .toArray());
                    assertEquals(max, padded3.length, cfg);

                    for (int i = 0; i < max; i++) {
                        assertEquals(i, padded3[i], cfg);
                    }
                }
            }
        }
    }

    // A padded zip of an empty or one-element receiver runs on workers too (the zipped length is that of the longest input).
    @Test
    public void testPaddedZipWithOfEmptyOrSingleReceiver() {
        for (final int n : new int[] { 0, 1 }) {
            final int[] a = new int[n];

            for (final int bn : new int[] { 0, 1, 5 }) {
                final int[] b = new int[bn];
                Arrays.fill(b, 3);
                final String cfg = "n=" + n + " bn=" + bn;

                assertArrayEquals(sorted(IntStream.of(a).zipWith(IntStream.of(b), -7, -9, (x, y) -> x + y).toArray()),
                        sorted(parallel(a, 0, n, 4, SplitStrategy.ARRAY).zipWith(IntStream.of(b), -7, -9, (x, y) -> x + y).toArray()), cfg);
                assertArrayEquals(sorted(IntStream.of(a).zipWith(IntStream.of(b), IntStream.of(b), -7, -9, -11, (x, y, z) -> x + y + z).toArray()), sorted(
                        parallel(a, 0, n, 4, SplitStrategy.ARRAY).zipWith(IntStream.of(b), IntStream.of(b), -7, -9, -11, (x, y, z) -> x + y + z).toArray()),
                        cfg);
                assertArrayEquals(sorted(IntStream.of(a).zipWith(IntStream.of(b), (x, y) -> x + y).toArray()),
                        sorted(parallel(a, 0, n, 4, SplitStrategy.ARRAY).zipWith(IntStream.of(b), (x, y) -> x + y).toArray()), cfg);
            }
        }
    }

    // zipWith closes both streams exactly once when the zipped stream is closed, also when an empty array-backed
    // partner leaves the zip without any worker.
    @Test
    public void testZipWithClosesBothStreamsOnce() {
        final int[] a = { 1, 2, 3, 4, 5, 6 };

        for (final int bn : new int[] { 0, 3, 6 }) {
            final AtomicInteger closedA = new AtomicInteger();
            final AtomicInteger closedB = new AtomicInteger();

            final int[] result = parallel(a, 0, a.length, 4, SplitStrategy.ARRAY).onClose(closedA::incrementAndGet)
                    .zipWith(IntStream.of(new int[bn]).onClose(closedB::incrementAndGet), Integer::sum)
                    .toArray();

            assertEquals(bn, result.length);
            assertEquals(1, closedA.get());
            assertEquals(1, closedB.get());
        }
    }

    // onEach on worker threads: on a full traversal the action sees every element exactly once.
    @Test
    public void testOnEachSeesEveryElementOnce() {
        final int[] a = source(257);

        for (final SplitStrategy ss : SplitStrategy.values()) {
            final ConcurrentLinkedQueue<Integer> seen = new ConcurrentLinkedQueue<>();
            final int[] result = parallel(a, FROM, FROM + 257, 4, ss).onEach(seen::add).toArray();
            final int[] expected = sorted(IntStream.of(a, FROM, FROM + 257).toArray());

            assertArrayEquals(expected, sorted(result));
            assertArrayEquals(expected, sorted(seen.stream().mapToInt(Integer::intValue).toArray()));
        }
    }

    // A fully traversed flatMap closes every mapped stream (each by the worker that exhausted it) and the source once.
    @Test
    public void testFlatMapClosesEveryMappedStream() {
        final int n = 257;
        final int[] a = source(n);

        for (final SplitStrategy ss : SplitStrategy.values()) {
            final AtomicInteger created = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final AtomicInteger sourceClosed = new AtomicInteger();

            final long count = parallel(a, FROM, FROM + n, 4, ss).onClose(sourceClosed::incrementAndGet).flatMap(x -> {
                created.incrementAndGet();
                return IntStream.of(x, x + 1).onClose(closed::incrementAndGet);
            }).count();

            assertEquals(2L * n, count);
            assertEquals(n, created.get());
            assertEquals(n, closed.get());
            assertEquals(1, sourceClosed.get());

            created.set(0);
            closed.set(0);

            final long objCount = parallel(a, FROM, FROM + n, 4, ss).flatMapToObj(x -> {
                created.incrementAndGet();
                return Stream.of("a", "b", "c").onClose(closed::incrementAndGet);
            }).count();

            assertEquals(3L * n, objCount);
            assertEquals(n, created.get());
            assertEquals(n, closed.get());
        }
    }

    // A failing callback surfaces as the same exception (an Error as itself, never wrapped) as on the sequential stream,
    // and the stream is closed exactly once - on the shared pool, an inline executor and a one-thread executor.
    @Test
    public void testCallbackFailuresMatchTheSequentialStream() {
        // With four equal slices, the second starts at 17. Iterator splitting
        // can also give that value to a worker as its first element.
        final int[] a = new int[68];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        final RuntimeException boom = new IllegalStateException("boom");
        final Error error = new AssertionError("error");
        final java.util.concurrent.ExecutorService single = java.util.concurrent.Executors.newFixedThreadPool(1);

        try {
            for (final Throwable failure : new Throwable[] { boom, error }) {
                final Runnable thrower = () -> {
                    if (failure instanceof RuntimeException runtimeException) {
                        throw runtimeException;
                    }

                    throw (Error) failure;
                };
                final java.util.function.IntPredicate failing = x -> {
                    if (x == 17) {
                        thrower.run();
                    }

                    return true;
                };

                final List<Function<IntStream, Object>> ops = new ArrayList<>();
                ops.add(st -> st.filter(failing).toArray());
                ops.add(st -> st.takeWhile(failing).toArray());
                ops.add(st -> st.dropWhile(failing).toArray());
                ops.add(st -> st.map(x -> failing.test(x) ? x : 0).toArray());
                ops.add(st -> st.mapToLong(x -> failing.test(x) ? x : 0).toArray());
                ops.add(st -> st.mapToObj(x -> failing.test(x) ? "x" : "y").toList());
                ops.add(st -> st.flatMap(x -> failing.test(x) ? IntStream.of(x) : null).toArray());
                ops.add(st -> st.flatMap(x -> IntStream.of(x).filter(failing)).toArray());
                ops.add(st -> st.flatmap(x -> failing.test(x) ? Arrays.asList(x) : null).toArray());
                ops.add(st -> st.flatMapArray(x -> failing.test(x) ? new int[] { x } : null).toArray());
                ops.add(st -> st.flatMapToObj(x -> failing.test(x) ? Stream.of(x) : null).toList());
                ops.add(st -> st.flatMapArrayToObj(x -> failing.test(x) ? new Integer[] { x } : null).toList());
                ops.add(st -> st.flatmapToObj(x -> failing.test(x) ? Arrays.asList(x) : null).toList());
                ops.add(st -> st.onEach(failing::test).toArray());
                ops.add(st -> {
                    st.forEach(failing::test);
                    return null;
                });
                ops.add(st -> st.toMap(x -> failing.test(x) ? x : 0, x -> x, Integer::sum, HashMap::new));
                ops.add(st -> st.groupTo(x -> failing.test(x) ? x : 0, java.util.stream.Collectors.counting(), HashMap::new));
                ops.add(st -> st.reduce(0, (x, y) -> failing.test(y) ? x + y : 0));
                // Without an identity, the first element of a slice is the left operand.
                ops.add(st -> st.reduce((x, y) -> failing.test(x) && failing.test(y) ? Math.max(x, y) : 0));
                ops.add(st -> st.collect(IntList::new, (l, x) -> l.add(failing.test(x) ? x : 0), IntList::addAll));
                ops.add(st -> st.anyMatch(x -> !failing.test(x)));
                ops.add(st -> st.allMatch(failing::test));
                ops.add(st -> st.noneMatch(x -> !failing.test(x)));
                ops.add(st -> st.findFirst(x -> !failing.test(x)));
                ops.add(st -> st.findAny(x -> !failing.test(x)));
                ops.add(st -> st.findLast(x -> !failing.test(x)));
                ops.add(st -> st.zipWith(IntStream.of(a), (x, y) -> failing.test(x) ? x : 0).toArray());
                ops.add(st -> st.zipWith(IntStream.of(a), IntStream.of(a), 0, 0, 0, (x, y, z) -> failing.test(x) ? x : 0).toArray());

                for (final SplitStrategy ss : SplitStrategy.values()) {
                    for (int mode = 0; mode < 3; mode++) {
                        final AsyncExecutor executor = mode == 0 ? null : mode == 1 ? new AsyncExecutor(Runnable::run) : new AsyncExecutor(single);

                        for (int i = 0; i < ops.size(); i++) {
                            final Function<IntStream, Object> op = ops.get(i);
                            final AtomicInteger closed = new AtomicInteger();
                            final IntStream stream = new ParallelArrayIntStream(a, 0, a.length, false, 4, ss, executor, false, null)
                                    .onClose(closed::incrementAndGet);

                            final Throwable thrown = assertThrows(Throwable.class, () -> op.apply(stream), ss + " mode=" + mode + " op#" + i);

                            assertSame(failure, thrown, ss + " mode=" + mode + " op#" + i);
                            assertEquals(1, closed.get(), ss + " mode=" + mode + " op#" + i);
                        }
                    }
                }
            }
        } finally {
            single.shutdownNow();
        }
    }

    // A checked exception of a terminal callback is rethrown as itself, not wrapped.
    @Test
    public void testCheckedExceptionOfForEachIsRethrownAsIs() {
        final int[] a = source(33);
        final IOException failure = new IOException("io");

        for (final SplitStrategy ss : SplitStrategy.values()) {
            final IOException thrown = assertThrows(IOException.class, () -> parallel(a, FROM, FROM + 33, 4, ss).forEach(x -> {
                if (x == a[FROM + 20]) {
                    throw failure;
                }
            }));

            assertSame(failure, thrown);

            assertSame(failure, assertThrows(IOException.class, () -> parallel(a, FROM, FROM + 33, 4, ss).anyMatch(x -> {
                if (x == a[FROM + 20]) {
                    throw failure;
                }

                return false;
            })));
        }
    }

    // Callbacks that return null where a value is required, null arguments and a reused stream fail exactly as on the
    // sequential stream (same exception type and message).
    @Test
    public void testContractViolationsMatchTheSequentialStream() {
        final int[] a = new int[40];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        final List<Function<IntStream, Object>> ops = new ArrayList<>();
        ops.add(st -> st.collect(() -> (IntList) null, IntList::add, IntList::addAll));
        ops.add(st -> st.toMap(x -> x, x -> x, Integer::sum, () -> (HashMap<Integer, Integer>) null));
        ops.add(st -> st.groupTo(x -> x, java.util.stream.Collectors.counting(), () -> (HashMap<Integer, Long>) null));
        ops.add(st -> st.groupTo(x -> x == 17 ? null : x, java.util.stream.Collectors.counting(), HashMap::new).size());
        ops.add(st -> st.toMap(x -> x == 17 ? null : x, x -> x, Integer::sum, HashMap::new).size());
        ops.add(st -> st.toMap(x -> x % 5, x -> x == 17 ? null : x, Integer::sum, HashMap::new).size());
        // The null key is the first element, of the sequential stream and of the worker that takes it: a TreeMap rejects
        // a null key with a different message while it is still empty, so a null key in the middle made the message
        // depend on whether a worker received it as its first element (code review 2026-11-30).
        ops.add(st -> st.toMap(x -> x == 0 ? null : x, x -> x, Integer::sum, TreeMap::new).size());
        ops.add(st -> st.mapToObj(x -> (String) null).toList());
        ops.add(st -> st.flatMapArrayToObj(x -> new String[] { null, null }).toList().size());
        ops.add(st -> st.flatmapToObj(x -> Arrays.asList((String) null)).toList().size());
        ops.add(st -> st.flatMapToObj(x -> Stream.of((String) null)).toList().size());
        ops.add(st -> st.filter(null));
        ops.add(st -> st.map(null));
        ops.add(st -> st.zipWith(null, (x, y) -> x));
        ops.add(st -> st.zipWith(IntStream.of(a), (java.util.function.IntBinaryOperator) null));
        ops.add(st -> st.toMap(x -> x, x -> x, null, HashMap::new));
        ops.add(st -> st.reduce(null));
        ops.add(st -> st.findFirst(null));
        ops.add(st -> {
            final IntStream closedPartner = IntStream.of(a);
            closedPartner.close();
            return st.zipWith(closedPartner, (x, y) -> x).count();
        });
        ops.add(st -> {
            st.findFirst(x -> x == 3);
            return st.findFirst(x -> x == 3);
        });
        ops.add(st -> {
            st.filter(x -> true).count();
            return st.map(x -> x).count();
        });
        ops.add(st -> {
            final IntStream closedMapped = IntStream.of(1, 2);
            closedMapped.close();
            return st.flatMap(x -> closedMapped).count();
        });

        for (final SplitStrategy ss : SplitStrategy.values()) {
            for (int i = 0; i < ops.size(); i++) {
                final Function<IntStream, Object> op = ops.get(i);
                final AtomicInteger closedSequential = new AtomicInteger();
                final AtomicInteger closedParallel = new AtomicInteger();

                final String expected = outcome(() -> op.apply(IntStream.of(a).onClose(closedSequential::incrementAndGet)));
                final String actual = outcome(() -> op.apply(parallel(a, 0, a.length, 4, ss).onClose(closedParallel::incrementAndGet)));

                assertEquals(expected, actual, ss + " op#" + i);
                assertEquals(closedSequential.get(), closedParallel.get(), ss + " op#" + i);
            }
        }
    }

    // The example of the class Javadoc.
    @Test
    public void testClassJavadocExample() {
        final int[] largeIntArray = { 1, -2, 3 };
        final IntStream stream = IntStream.of(largeIntArray).parallel();

        final int sum = stream.filter(i -> i > 0).sum();

        assertEquals(4, sum);
    }
}
