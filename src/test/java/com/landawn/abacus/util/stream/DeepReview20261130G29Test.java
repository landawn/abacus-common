package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, group G29: ParallelArrayLongStream / ParallelIteratorLongStream.
 *
 * <p>The review changed Javadoc only. These tests pin the behaviour that the corrected Javadoc now states (the
 * {@code takeWhile} prefix guarantee, the read-ahead of parallel intermediate operations) and the edge paths that were
 * traced during the review (worker counts of 0 and 1 in {@code zipWith}, array ranges that do not start at 0, the
 * sequential shortcuts, encounter-order {@code findFirst}/{@code findLast} under the shared-cursor strategy).
 */
public class DeepReview20261130G29Test extends TestBase {

    private interface Factory {
        LongStream of(long[] a, int threads);
    }

    /** ARRAY split, ITERATOR split, an array range inside a larger array (both splits) and the iterator-backed stream. */
    private static final List<Factory> FACTORIES = List.of(
            (a, t) -> new ParallelArrayLongStream(a, 0, a.length, false, t, SplitStrategy.ARRAY, null, false, null),
            (a, t) -> new ParallelArrayLongStream(a, 0, a.length, false, t, SplitStrategy.ITERATOR, null, false, null),
            (a, t) -> new ParallelArrayLongStream(pad(a), 3, 3 + a.length, false, t, SplitStrategy.ARRAY, null, false, null),
            (a, t) -> new ParallelArrayLongStream(pad(a), 3, 3 + a.length, false, t, SplitStrategy.ITERATOR, null, false, null),
            (a, t) -> new ParallelIteratorLongStream(LongIterator.of(a), false, t, SplitStrategy.ITERATOR, null, false, null));

    private static long[] range(final int n) {
        final long[] a = new long[n];

        for (int i = 0; i < n; i++) {
            a[i] = i + 1;
        }

        return a;
    }

    // The elements outside [3, 3 + a.length) would match most predicates used below if a worker read them by mistake.
    private static long[] pad(final long[] a) {
        final long[] b = new long[a.length + 8];
        Arrays.fill(b, 2);
        System.arraycopy(a, 0, b, 3, a.length);
        return b;
    }

    private static long[] sorted(final long[] a) {
        final long[] b = a.clone();
        Arrays.sort(b);
        return b;
    }

    private static void await(final CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timed out");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // takeWhile: every element before the first non-matching one is retained (Javadoc of ParallelArrayLongStream.takeWhile)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testTakeWhileRetainsEveryElementBeforeTheFirstNonMatchingOne() {
        final Random rnd = new Random(20261130);

        for (int iter = 0; iter < 60; iter++) {
            final int n = 1 + rnd.nextInt(200);
            final int threads = 2 + rnd.nextInt(7);
            final long k = 1 + rnd.nextInt(n + 3);
            final long[] a = range(n);

            for (int f = 0; f < FACTORIES.size(); f++) {
                final String tag = "factory " + f + ", n=" + n + ", threads=" + threads + ", k=" + k;
                final long[] result = FACTORIES.get(f).of(a, threads).takeWhile(x -> x != k).toArray();
                final Set<Long> set = new HashSet<>();

                for (final long v : result) {
                    assertTrue(set.add(v), tag + ": duplicate " + v);
                    assertTrue(v >= 1 && v <= n, tag + ": element outside the range " + v);
                }

                for (long v = 1; v < Math.min(k, n + 1); v++) {
                    assertTrue(set.contains(v), tag + ": missing prefix element " + v);
                }

                assertFalse(set.contains(k), tag + ": the non-matching element was retained");
            }
        }
    }

    // Two workers: the one that claimed the first element is held inside the predicate until the other has tested the
    // second (non-matching) element. The first element was claimed before the non-matching one, so it must still be
    // retained; the worker that found the non-matching element stops, so nothing else is claimed.
    @Test
    public void testTakeWhileStillRetainsAClaimedElementAfterASiblingFoundTheNonMatchingOne() throws InterruptedException {
        for (int f = 0; f < FACTORIES.size(); f++) {
            final CountDownLatch secondTested = new CountDownLatch(1);
            final long[] a = { 10, 20, 30, 40, 50, 60 };

            final long[] result = FACTORIES.get(f).of(a, 2).takeWhile(x -> {
                if (x == 10) {
                    await(secondTested);

                    // Best effort only (the assertion holds in either order): let the sibling record the end of the
                    // prefix before this element's test completes.
                    try {
                        Thread.sleep(20);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }

                    return true;
                }

                secondTested.countDown();
                return false;
            }).toArray();

            assertArrayEquals(new long[] { 10 }, result, "factory " + f);
        }
    }

    @Test
    public void testDropWhileDropsExactlyTheLeadingRun() {
        final Random rnd = new Random(7);

        for (int iter = 0; iter < 40; iter++) {
            final int n = 1 + rnd.nextInt(200);
            final int threads = 2 + rnd.nextInt(7);
            final long k = 1 + rnd.nextInt(n + 3);
            final long[] a = range(n);
            final long[] expected = LongStream.of(a).dropWhile(x -> x < k).toArray();

            for (int f = 0; f < FACTORIES.size(); f++) {
                assertArrayEquals(expected, sorted(FACTORIES.get(f).of(a, threads).dropWhile(x -> x < k).toArray()),
                        "factory " + f + ", n=" + n + ", threads=" + threads + ", k=" + k);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Read-ahead (class Javadoc, onEach): the workers do not wait for the consumer
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testOnEachRunsAheadOfTheConsumer() {
        for (int f = 0; f < FACTORIES.size(); f++) {
            final CountDownLatch secondAction = new CountDownLatch(2);
            final AtomicInteger calls = new AtomicInteger();

            try (LongStream s = FACTORIES.get(f).of(range(64), 2).onEach(x -> {
                calls.incrementAndGet();
                secondAction.countDown();
            })) {
                final LongIterator iter = s.iterator();

                assertTrue(iter.hasNext(), "factory " + f);
                iter.nextLong();

                // Only one element has been consumed; the action is applied to further elements without another pull.
                await(secondAction);
                assertTrue(calls.get() >= 2, "factory " + f);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // zipWith: worker counts derived from the lengths of array-backed partners (0 and 1 workers), and padding
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testZipWithPartnersOfEveryLength() {
        for (final int n : new int[] { 0, 1, 2, 5, 40 }) {
            final long[] a = range(n);

            for (final int m : new int[] { 0, 1, 3, n, n + 2 }) {
                final long[] b = range(m);

                for (int f = 0; f < FACTORIES.size(); f++) {
                    final Factory factory = FACTORIES.get(f);
                    final String tag = "factory " + f + ", n=" + n + ", m=" + m;

                    assertArrayEquals(sorted(LongStream.of(a).zipWith(LongStream.of(b), (x, y) -> x * 1000 + y).toArray()),
                            sorted(factory.of(a, 4).zipWith(LongStream.of(b), (x, y) -> x * 1000 + y).toArray()), tag + " zip2");

                    assertArrayEquals(sorted(LongStream.of(a).zipWith(LongStream.of(b), LongStream.of(a), (x, y, z) -> x * 1000 + y + z).toArray()),
                            sorted(factory.of(a, 4).zipWith(LongStream.of(b), LongStream.of(a), (x, y, z) -> x * 1000 + y + z).toArray()), tag + " zip3");

                    assertArrayEquals(sorted(LongStream.of(a).zipWith(LongStream.of(b), -1, -2, (x, y) -> x * 1000 + y).toArray()),
                            sorted(factory.of(a, 4).zipWith(LongStream.of(b), -1, -2, (x, y) -> x * 1000 + y).toArray()), tag + " padded zip2");

                    assertArrayEquals(sorted(LongStream.of(a).zipWith(LongStream.of(b), -1, -2, (x, y) -> x * 1000 + y).toArray()),
                            sorted(factory.of(a, 4).zipWith(LongStream.of(LongIterator.of(b)), -1, -2, (x, y) -> x * 1000 + y).toArray()),
                            tag + " padded zip2 with an iterator-backed partner");

                    assertArrayEquals(sorted(LongStream.of(a).zipWith(LongStream.of(b), LongStream.of(a), -1, -2, -3, (x, y, z) -> x * 1000 + y + z).toArray()),
                            sorted(factory.of(a, 4).zipWith(LongStream.of(b), LongStream.of(a), -1, -2, -3, (x, y, z) -> x * 1000 + y + z).toArray()),
                            tag + " padded zip3");
                }
            }
        }
    }

    // Sibling hint S4: all four zipWith overloads of both classes now say that the output order is not guaranteed on
    // worker threads (the tuples are formed in encounter order, the results are published concurrently). The zip
    // function of the first tuple is held back until the consumer has received another result.
    @Test
    public void testZipWithOutputOrderIsNotTheEncounterOrder() {
        final long[] a = range(200);

        for (int f = 0; f < FACTORIES.size(); f++) {
            for (int overload = 0; overload < 4; overload++) {
                final CountDownLatch otherResultConsumed = new CountDownLatch(1);
                final LongStream receiver = FACTORIES.get(f).of(a, 4);
                final LongStream zipped;

                switch (overload) {
                    case 0:
                        zipped = receiver.zipWith(LongStream.of(a), (x, y) -> {
                            if (x == 1) {
                                await(otherResultConsumed);
                            }

                            return x + y + x;
                        });
                        break;

                    case 1:
                        zipped = receiver.zipWith(LongStream.of(a), LongStream.of(a), (x, y, z) -> {
                            if (x == 1) {
                                await(otherResultConsumed);
                            }

                            return x + y + z;
                        });
                        break;

                    case 2:
                        zipped = receiver.zipWith(LongStream.of(a), -1, -1, (x, y) -> {
                            if (x == 1) {
                                await(otherResultConsumed);
                            }

                            return x + y + x;
                        });
                        break;

                    default:
                        zipped = receiver.zipWith(LongStream.of(a), LongStream.of(a), -1, -1, -1, (x, y, z) -> {
                            if (x == 1) {
                                await(otherResultConsumed);
                            }

                            return x + y + z;
                        });
                        break;
                }

                final String tag = "factory " + f + ", overload " + overload;

                try (LongStream s = zipped) {
                    final LongIterator iter = s.iterator();
                    final long[] actual = new long[a.length];
                    int count = 0;

                    while (iter.hasNext()) {
                        actual[count++] = iter.nextLong();
                        otherResultConsumed.countDown();
                    }

                    assertEquals(a.length, count, tag);
                    // The result of the first tuple (3) was still being computed when another result arrived.
                    assertTrue(actual[0] != 3, tag);

                    final long[] expected = new long[a.length];

                    for (int i = 0; i < expected.length; i++) {
                        expected[i] = 3L * (i + 1);
                    }

                    assertArrayEquals(expected, sorted(actual), tag);
                }
            }
        }
    }

    // On the single-thread shortcut the streams are zipped sequentially, in order, and the result is still parallel.
    @Test
    public void testZipWithOnASingleThreadKeepsTheEncounterOrder() {
        final long[] a = range(50);
        final long[] expected = LongStream.of(a).map(x -> 2 * x).toArray();

        for (int f = 0; f < FACTORIES.size(); f++) {
            final LongStream zipped = FACTORIES.get(f).of(a, 1).zipWith(LongStream.of(a), Long::sum);

            assertTrue(zipped.isParallel(), "factory " + f);
            assertArrayEquals(expected, zipped.toArray(), "factory " + f);
            assertArrayEquals(expected, FACTORIES.get(f).of(a, 1).zipWith(LongStream.of(a), -1, -1, Long::sum).toArray(), "factory " + f);
            assertArrayEquals(LongStream.of(a).map(x -> 3 * x).toArray(),
                    FACTORIES.get(f).of(a, 1).zipWith(LongStream.of(a), LongStream.of(a), (x, y, z) -> x + y + z).toArray(), "factory " + f);
            assertArrayEquals(LongStream.of(a).map(x -> 3 * x).toArray(),
                    FACTORIES.get(f).of(a, 1).zipWith(LongStream.of(a), LongStream.of(a), -1, -1, -1, (x, y, z) -> x + y + z).toArray(), "factory " + f);
        }
    }

    // Sibling hint S6: statements of the new ParallelIteratorLongStream Javadoc that the other tests do not cover -
    // on a single thread the intermediate operations keep the encounter order and their result is still parallel.
    @Test
    public void testSingleThreadIntermediateOperationsKeepTheEncounterOrder() {
        final long[] a = range(50);

        for (int f = 0; f < FACTORIES.size(); f++) {
            final Factory factory = FACTORIES.get(f);
            final String tag = "factory " + f;

            assertArrayEquals(LongStream.of(a).filter(x -> x % 3 == 0).toArray(), factory.of(a, 1).filter(x -> x % 3 == 0).toArray(), tag);
            assertArrayEquals(LongStream.of(a).takeWhile(x -> x < 20).toArray(), factory.of(a, 1).takeWhile(x -> x < 20).toArray(), tag);
            assertArrayEquals(LongStream.of(a).dropWhile(x -> x < 20).toArray(), factory.of(a, 1).dropWhile(x -> x < 20).toArray(), tag);
            assertArrayEquals(LongStream.of(a).map(x -> -x).toArray(), factory.of(a, 1).map(x -> -x).toArray(), tag);
            assertArrayEquals(LongStream.of(a).mapToInt(x -> (int) -x).toArray(), factory.of(a, 1).mapToInt(x -> (int) -x).toArray(), tag);
            assertEquals(LongStream.of(a).mapToObj(x -> "s" + x).toList(), factory.of(a, 1).mapToObj(x -> "s" + x).toList(), tag);
            assertArrayEquals(LongStream.of(a).flatMap(x -> x % 2 == 0 ? null : LongStream.of(x, -x)).toArray(),
                    factory.of(a, 1).flatMap(x -> x % 2 == 0 ? null : LongStream.of(x, -x)).toArray(), tag);
            assertArrayEquals(LongStream.of(a).flatmap(x -> x % 2 == 0 ? null : Arrays.asList(x, null, -x)).toArray(),
                    factory.of(a, 1).flatmap(x -> x % 2 == 0 ? null : Arrays.asList(x, null, -x)).toArray(), tag);
            assertArrayEquals(LongStream.of(a).flatMapArray(x -> x % 2 == 0 ? null : new long[] { x, -x }).toArray(),
                    factory.of(a, 1).flatMapArray(x -> x % 2 == 0 ? null : new long[] { x, -x }).toArray(), tag);
            assertEquals(LongStream.of(a).flatmapToObj(x -> x % 2 == 0 ? null : Arrays.asList(x, -x)).toList(),
                    factory.of(a, 1).flatmapToObj(x -> x % 2 == 0 ? null : Arrays.asList(x, -x)).toList(), tag);

            final List<Long> seen = new ArrayList<>();
            assertArrayEquals(a, factory.of(a, 1).onEach(seen::add).toArray(), tag);
            assertEquals(LongStream.of(a).boxed().toList(), seen, tag);

            assertTrue(factory.of(a, 1).filter(x -> true).isParallel(), tag);
            assertTrue(factory.of(a, 1).map(x -> x).isParallel(), tag);
            assertTrue(factory.of(a, 1).isParallel(), tag);
        }
    }

    // findAny on worker threads returns a match (not necessarily the first); every match is acceptable.
    @Test
    public void testFindAnyReturnsSomeMatch() throws Exception {
        final long[] a = range(300);

        for (int f = 0; f < FACTORIES.size(); f++) {
            for (int rep = 0; rep < 20; rep++) {
                final long found = FACTORIES.get(f).of(a, 6).findAny(x -> x % 7 == 3).get();

                assertEquals(3, found % 7, "factory " + f);
                assertTrue(found >= 1 && found <= 300, "factory " + f);
            }

            assertEquals(3, FACTORIES.get(f).of(a, 1).findAny(x -> x % 7 == 3).get(), "factory " + f + ": single thread returns the first match");
            assertFalse(FACTORIES.get(f).of(a, 6).findAny(x -> x > 300).isPresent(), "factory " + f);
        }
    }

    // An empty array-backed partner gives the zip no worker at all: the result is empty and both streams are still closed.
    @Test
    public void testZipWithEmptyPartnerClosesBothStreams() {
        for (int f = 0; f < FACTORIES.size(); f++) {
            final AtomicInteger closedA = new AtomicInteger();
            final AtomicInteger closedB = new AtomicInteger();

            final long[] result = FACTORIES.get(f)
                    .of(range(10), 4)
                    .onClose(closedA::incrementAndGet)
                    .zipWith(LongStream.of(new long[0]).onClose(closedB::incrementAndGet), Long::sum)
                    .toArray();

            assertEquals(0, result.length, "factory " + f);
            assertEquals(1, closedA.get(), "factory " + f);
            assertEquals(1, closedB.get(), "factory " + f);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // findFirst / findLast keep the encounter order although the workers race for the elements
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testFindFirstAndFindLastFollowEncounterOrderWhenManyElementsMatch() throws Exception {
        final long[] a = range(300);

        for (int f = 0; f < FACTORIES.size(); f++) {
            for (int rep = 0; rep < 40; rep++) {
                final long k = 1 + (rep * 37) % 300;
                final String tag = "factory " + f + ", k=" + k;

                assertEquals(k, FACTORIES.get(f).of(a, 6).findFirst(x -> x >= k).get(), tag);
                assertEquals(k, FACTORIES.get(f).of(a, 6).findLast(x -> x <= k).get(), tag);
                assertEquals(1, FACTORIES.get(f).of(a, 6).findFirst(x -> true).get(), tag);
                assertEquals(300, FACTORIES.get(f).of(a, 6).findLast(x -> true).get(), tag);
                assertFalse(FACTORIES.get(f).of(a, 6).findFirst(x -> x > 300).isPresent(), tag);
                assertFalse(FACTORIES.get(f).of(a, 6).findLast(x -> x < 1).isPresent(), tag);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Every overridden operation returns what the sequential stream returns (as a multiset where order is unspecified),
    // for sizes around the sequential shortcut (0 and 1 elements), more threads than elements, and one thread
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelResultsMatchSequentialResults() throws Exception {
        for (final int n : new int[] { 0, 1, 2, 3, 7, 100 }) {
            for (final int threads : new int[] { 1, 2, 3, 16 }) {
                final long[] a = range(n);

                for (int f = 0; f < FACTORIES.size(); f++) {
                    final Factory factory = FACTORIES.get(f);
                    final String tag = "factory " + f + ", n=" + n + ", threads=" + threads + ": ";

                    assertArrayEquals(LongStream.of(a).filter(x -> x % 3 == 2).toArray(), sorted(factory.of(a, threads).filter(x -> x % 3 == 2).toArray()),
                            tag + "filter");
                    assertArrayEquals(LongStream.of(a).map(x -> x * 2).toArray(), sorted(factory.of(a, threads).map(x -> x * 2).toArray()), tag + "map");
                    assertEquals(LongStream.of(a).mapToInt(x -> (int) x * 2).sum(), factory.of(a, threads).mapToInt(x -> (int) x * 2).sum(), tag + "mapToInt");
                    assertEquals(LongStream.of(a).mapToFloat(x -> x).sum(), factory.of(a, threads).mapToFloat(x -> x).sum(), tag + "mapToFloat");
                    assertEquals(LongStream.of(a).mapToDouble(x -> x).sum(), factory.of(a, threads).mapToDouble(x -> x).sum(), tag + "mapToDouble");
                    assertEquals(LongStream.of(a).mapToObj(x -> "s" + x).sorted().toList(), factory.of(a, threads).mapToObj(x -> "s" + x).sorted().toList(),
                            tag + "mapToObj");

                    assertArrayEquals(LongStream.of(a).flatMap(x -> x % 2 == 0 ? null : LongStream.of(x, -x)).sorted().toArray(),
                            sorted(factory.of(a, threads).flatMap(x -> x % 2 == 0 ? null : LongStream.of(x, -x)).toArray()), tag + "flatMap");
                    assertArrayEquals(LongStream.of(a).flatmap(x -> x % 2 == 0 ? null : Arrays.asList(x, null, -x)).sorted().toArray(),
                            sorted(factory.of(a, threads).flatmap(x -> x % 2 == 0 ? null : Arrays.asList(x, null, -x)).toArray()), tag + "flatmap");
                    assertArrayEquals(LongStream.of(a).flatMapArray(x -> x % 2 == 0 ? null : new long[] { x, -x }).sorted().toArray(),
                            sorted(factory.of(a, threads).flatMapArray(x -> x % 2 == 0 ? null : new long[] { x, -x }).toArray()), tag + "flatMapArray");
                    assertEquals(LongStream.of(a).flatMapToInt(x -> IntStream.of((int) x, 1)).sum(),
                            factory.of(a, threads).flatMapToInt(x -> IntStream.of((int) x, 1)).sum(), tag + "flatMapToInt");
                    assertEquals(LongStream.of(a).flatMapToFloat(x -> FloatStream.of(x, 1)).sum(),
                            factory.of(a, threads).flatMapToFloat(x -> FloatStream.of(x, 1)).sum(), tag + "flatMapToFloat");
                    assertEquals(LongStream.of(a).flatMapToDouble(x -> DoubleStream.of(x, 1)).sum(),
                            factory.of(a, threads).flatMapToDouble(x -> DoubleStream.of(x, 1)).sum(), tag + "flatMapToDouble");
                    assertEquals(LongStream.of(a).flatMapToObj(x -> Stream.of("a" + x, "b" + x)).sorted().toList(),
                            factory.of(a, threads).flatMapToObj(x -> Stream.of("a" + x, "b" + x)).sorted().toList(), tag + "flatMapToObj");
                    assertEquals(LongStream.of(a).flatMapArrayToObj(x -> x % 2 == 0 ? null : new String[] { "a" + x, "b" + x }).sorted().toList(),
                            factory.of(a, threads).flatMapArrayToObj(x -> x % 2 == 0 ? null : new String[] { "a" + x, "b" + x }).sorted().toList(),
                            tag + "flatMapArrayToObj");
                    assertEquals(LongStream.of(a).flatmapToObj(x -> x % 2 == 0 ? null : Arrays.asList("a" + x, "b" + x)).sorted().toList(),
                            factory.of(a, threads).flatmapToObj(x -> x % 2 == 0 ? null : Arrays.asList("a" + x, "b" + x)).sorted().toList(),
                            tag + "flatmapToObj");

                    final AtomicInteger onEachCalls = new AtomicInteger();
                    assertArrayEquals(a, sorted(factory.of(a, threads).onEach(x -> onEachCalls.incrementAndGet()).toArray()), tag + "onEach");
                    assertEquals(n, onEachCalls.get(), tag + "onEach calls");

                    final AtomicInteger forEachSum = new AtomicInteger();
                    factory.of(a, threads).forEach(x -> forEachSum.addAndGet((int) x));
                    assertEquals(n * (n + 1) / 2, forEachSum.get(), tag + "forEach");

                    final Map<Long, Long> expectedMap = LongStream.of(a).toMap(x -> x % 5, x -> x, Long::sum, (Supplier<Map<Long, Long>>) TreeMap::new);
                    assertEquals(expectedMap, factory.of(a, threads).toMap(x -> x % 5, x -> x, Long::sum, (Supplier<Map<Long, Long>>) TreeMap::new),
                            tag + "toMap");
                    assertEquals(expectedMap,
                            factory.of(a, threads)
                                    .groupTo(x -> x % 5, java.util.stream.Collectors.summingLong(x -> x), (Supplier<Map<Long, Long>>) TreeMap::new),
                            tag + "groupTo");

                    assertEquals(LongStream.of(a).reduce(0, Long::sum), factory.of(a, threads).reduce(0, Long::sum), tag + "reduce with identity");
                    assertEquals(LongStream.of(a).reduce(Math::max), factory.of(a, threads).reduce(Math::max), tag + "reduce");
                    assertArrayEquals(a, sorted(factory.of(a, threads).collect(LongList::new, LongList::add, LongList::addAll).toArray()), tag + "collect");

                    assertEquals(n >= 5, factory.of(a, threads).anyMatch(x -> x == 5), tag + "anyMatch");
                    assertEquals(n < 5, factory.of(a, threads).allMatch(x -> x != 5), tag + "allMatch");
                    assertEquals(n < 5, factory.of(a, threads).noneMatch(x -> x == 5), tag + "noneMatch");
                    assertEquals(LongStream.of(a).findFirst(x -> x % 3 == 2), factory.of(a, threads).findFirst(x -> x % 3 == 2), tag + "findFirst");
                    assertEquals(LongStream.of(a).findLast(x -> x % 3 == 2), factory.of(a, threads).findLast(x -> x % 3 == 2), tag + "findLast");
                    assertEquals(n >= 2, factory.of(a, threads).findAny(x -> x % 3 == 2).isPresent(), tag + "findAny");
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Close handlers run once and the source stream is closed, also on the sequential shortcuts (one thread)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSequentialShortcutsCloseTheSourceOnce() {
        final List<java.util.function.Function<LongStream, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> ops = new ArrayList<>();
        ops.add(s -> s.filter(x -> true));
        ops.add(s -> s.takeWhile(x -> true));
        ops.add(s -> s.dropWhile(x -> false));
        ops.add(s -> s.map(x -> x));
        ops.add(s -> s.mapToObj(x -> x));
        ops.add(s -> s.flatMap(x -> LongStream.of(x)));
        ops.add(s -> s.flatMapArray(x -> new long[] { x }));
        ops.add(s -> s.flatMapArrayToObj(x -> new Long[] { x }));
        ops.add(s -> s.flatmapToObj(x -> Arrays.asList(x)));
        ops.add(s -> s.onEach(x -> {
            // nothing to do
        }));
        ops.add(s -> s.zipWith(LongStream.of(1, 2, 3), Long::sum));
        ops.add(s -> s.zipWith(LongStream.of(1, 2, 3), 0, 0, Long::sum));

        final List<Supplier<LongStream>> sources = List.of(
                () -> new ParallelArrayLongStream(range(20), 0, 20, false, 1, SplitStrategy.ARRAY, null, false, null),
                () -> new ParallelArrayLongStream(range(1), 0, 1, false, 4, SplitStrategy.ARRAY, null, false, null),
                () -> new ParallelIteratorLongStream(LongIterator.of(range(20)), false, 1, SplitStrategy.ITERATOR, null, false, null));

        for (int s = 0; s < sources.size(); s++) {
            for (int o = 0; o < ops.size(); o++) {
                final String tag = "source " + s + ", op " + o;

                // closed without being consumed
                final AtomicInteger closed = new AtomicInteger();
                final LongStream source = sources.get(s).get().onClose(closed::incrementAndGet);
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> derived = ops.get(o).apply(source);

                assertTrue(derived.isParallel(), tag + ": the derived stream keeps the parallel settings");
                derived.close();
                derived.close();
                assertEquals(1, closed.get(), tag);
                assertThrows(IllegalStateException.class, source::count, tag);

                // consumed by a terminal operation
                final AtomicInteger closed2 = new AtomicInteger();
                ops.get(o).apply(sources.get(s).get().onClose(closed2::incrementAndGet)).count();
                assertEquals(1, closed2.get(), tag);
            }
        }
    }
}
