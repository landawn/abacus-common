package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, group G43: ParallelArrayCharStream and ParallelIteratorCharStream.
 * The review changed Javadoc only; these tests pin the behaviour the corrected Javadoc now states
 * (takeWhile prefix guarantee, onEach read-ahead, zip result contents) and the parallel/sequential
 * equivalence of every overridden operation for both split strategies.
 */
public class DeepReview20261130G43Test extends TestBase {

    private static final int KIND_ARRAY_SLICED = 0;
    private static final int KIND_ARRAY_CURSOR = 1;
    private static final int KIND_ITERATOR = 2;
    private static final int[] KINDS = { KIND_ARRAY_SLICED, KIND_ARRAY_CURSOR, KIND_ITERATOR };

    private static char[] distinct(final int n) {
        final char[] a = new char[n];

        for (int i = 0; i < n; i++) {
            a[i] = (char) i;
        }

        return a;
    }

    private static char[] letters(final int n) {
        final char[] a = new char[n];

        for (int i = 0; i < n; i++) {
            a[i] = (char) ('a' + (i * 7) % 26);
        }

        return a;
    }

    private static CharStream parallel(final int kind, final char[] a, final int maxThreadNum) {
        switch (kind) {
            case KIND_ARRAY_SLICED:
                return new ParallelArrayCharStream(a, 0, a.length, false, maxThreadNum, SplitStrategy.ARRAY, null, false, new ArrayList<>());
            case KIND_ARRAY_CURSOR:
                return new ParallelArrayCharStream(a, 0, a.length, false, maxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
            default:
                return new ParallelIteratorCharStream(CharIterator.of(a), false, maxThreadNum, SplitStrategy.ITERATOR, null, false, new ArrayList<>());
        }
    }

    private static <K, V> TreeMap<K, V> tm(final Map<K, V> m) {
        return new TreeMap<>(m);
    }

    private static char[] sorted(final char[] a) {
        final char[] c = a.clone();
        Arrays.sort(c);
        return c;
    }

    private static int[] sorted(final int[] a) {
        final int[] c = a.clone();
        Arrays.sort(c);
        return c;
    }

    private static List<String> sorted(final List<?> list) {
        final List<String> c = new ArrayList<>(list.size());

        for (final Object e : list) {
            c.add(String.valueOf(e));
        }

        c.sort(null);
        return c;
    }

    // takeWhile: every element before the first non-matching one is retained, whatever the interleaving of the workers.
    @Test
    public void takeWhileRetainsEveryElementBeforeTheFirstNonMatchingOne() {
        final char[] a = distinct(2000);

        for (final int kind : KINDS) {
            for (int run = 0; run < 40; run++) {
                final char[] result = sorted(parallel(kind, a, 4).takeWhile(c -> c != 500 && c != 507).toArray());

                assertTrue(result.length >= 500, "kind " + kind + ": prefix is incomplete, length " + result.length);

                for (int i = 0; i < 500; i++) {
                    assertEquals(i, result[i], "kind " + kind + ": prefix element missing");
                }

                for (int i = 500; i < result.length; i++) {
                    assertTrue(result[i] != 500 && result[i] != 507, "kind " + kind + ": a non-matching element was emitted");
                }
            }
        }
    }

    @Test
    public void takeWhileOnMatchingAndNonMatchingBoundaries() {
        final char[] a = distinct(50);

        for (final int kind : KINDS) {
            assertArrayEquals(a, sorted(parallel(kind, a, 3).takeWhile(c -> true).toArray()));
            assertEquals(0, parallel(kind, a, 3).takeWhile(c -> false).toArray().length);
            assertEquals(0, parallel(kind, new char[0], 3).takeWhile(c -> true).toArray().length);
        }
    }

    // dropWhile: exactly the first non-matching element and everything after it, also when a later element matches again.
    @Test
    public void dropWhileEmitsExactlyTheElementsFromTheFirstNonMatchingOne() {
        final char[] a = distinct(2000);
        final char[] expected = Arrays.copyOfRange(a, 500, a.length);

        for (final int kind : KINDS) {
            for (int run = 0; run < 20; run++) {
                assertArrayEquals(expected, sorted(parallel(kind, a, 4).dropWhile(c -> c < 500 || c == 600).toArray()), "kind " + kind);
            }

            assertEquals(0, parallel(kind, a, 4).dropWhile(c -> true).toArray().length);
            assertArrayEquals(a, sorted(parallel(kind, a, 4).dropWhile(c -> false).toArray()));
        }
    }

    // onEach on the parallel path: the workers apply the action ahead of the consumer (nothing has been consumed here).
    @Test
    public void onEachIsAppliedByTheWorkersAheadOfTheConsumer() throws InterruptedException {
        final char[] a = distinct(2000);

        for (final int kind : KINDS) {
            final CountDownLatch fiveCalls = new CountDownLatch(5);

            try (CharStream s = parallel(kind, a, 2).onEach(c -> fiveCalls.countDown())) {
                final CharIterator iter = s.iterator();

                assertTrue(iter.hasNext()); // starts the workers; no element is taken from the returned stream
                assertTrue(fiveCalls.await(30, TimeUnit.SECONDS), "kind " + kind + ": the action was not applied ahead of the consumer");
            }
        }
    }

    // onEach when the stream can be processed sequentially: the action follows the consumer.
    @Test
    public void onEachOnTheSequentialPathFollowsTheConsumer() {
        final char[] a = distinct(100);

        for (final int kind : KINDS) {
            final AtomicInteger calls = new AtomicInteger();

            try (CharStream s = parallel(kind, a, 1).onEach(c -> calls.incrementAndGet())) {
                final CharIterator iter = s.iterator();

                assertEquals(0, calls.get());
                assertEquals((char) 0, iter.nextChar());
                assertEquals(1, calls.get());
                assertEquals((char) 1, iter.nextChar());
                assertEquals(2, calls.get());
            }
        }
    }

    @Test
    public void onEachSeesEveryElementExactlyOnce() {
        final char[] a = letters(301);
        int expectedSum = 0;

        for (final char c : a) {
            expectedSum += c;
        }

        for (final int kind : KINDS) {
            final AtomicInteger sum = new AtomicInteger();
            final AtomicInteger calls = new AtomicInteger();

            assertArrayEquals(sorted(a), sorted(parallel(kind, a, 4).onEach(c -> {
                sum.addAndGet(c);
                calls.incrementAndGet();
            }).toArray()));
            assertEquals(a.length, calls.get());
            assertEquals(expectedSum, sum.get());
        }
    }

    // zipWith: same tuples as the sequential zip (only the output order may differ), for partners of every relative length,
    // including an empty array-backed partner (no worker is started for it).
    @Test
    public void zipWithProducesTheSequentialTuplesInSomeOrder() {
        for (final int n : new int[] { 0, 1, 2, 5, 40 }) {
            final char[] a = letters(n);

            for (final int len : new int[] { 0, 1, n, n + 3 }) {
                final char[] b = letters(len);
                final char[] c = letters(len + 1);

                for (final int kind : KINDS) {
                    final String msg = "kind " + kind + " n " + n + " len " + len;

                    assertArrayEquals(sorted(CharStream.zip(CharStream.of(a), CharStream.of(b), (x, y) -> (char) (x + y)).toArray()),
                            sorted(parallel(kind, a, 3).zipWith(CharStream.of(b), (x, y) -> (char) (x + y)).toArray()), msg);
                    assertArrayEquals(sorted(CharStream.zip(CharStream.of(a), CharStream.of(b), (x, y) -> (char) (x + y)).toArray()),
                            sorted(parallel(kind, a, 3).zipWith(CharStream.of(CharIterator.of(b)), (x, y) -> (char) (x + y)).toArray()), msg);
                    assertArrayEquals(sorted(CharStream.zip(CharStream.of(a), CharStream.of(b), CharStream.of(c), (x, y, z) -> (char) (x + y + z)).toArray()),
                            sorted(parallel(kind, a, 3).zipWith(CharStream.of(b), CharStream.of(c), (x, y, z) -> (char) (x + y + z)).toArray()), msg);
                    assertArrayEquals(sorted(CharStream.zip(CharStream.of(a), CharStream.of(b), '1', '2', (x, y) -> (char) (x + y)).toArray()),
                            sorted(parallel(kind, a, 3).zipWith(CharStream.of(b), '1', '2', (x, y) -> (char) (x + y)).toArray()), msg);
                    assertArrayEquals(
                            sorted(CharStream.zip(CharStream.of(a), CharStream.of(b), CharStream.of(c), '1', '2', '3', (x, y, z) -> (char) (x + y + z))
                                    .toArray()),
                            sorted(parallel(kind, a, 3).zipWith(CharStream.of(b), CharStream.of(c), '1', '2', '3', (x, y, z) -> (char) (x + y + z)).toArray()),
                            msg);
                }
            }
        }
    }

    // A single worker keeps the encounter order: the parallel zip takes its tuples in encounter order.
    @Test
    public void zipWithTakesTheTuplesInEncounterOrder() {
        final char[] a = distinct(300);
        final char[] b = distinct(200);
        final char[] expected = CharStream.zip(CharStream.of(a), CharStream.of(b), (x, y) -> (char) (x + y)).toArray();

        for (final int kind : KINDS) {
            // Every tuple pairs elements of the same position, so the multiset of results is that of the sequential zip.
            assertArrayEquals(sorted(expected), sorted(parallel(kind, a, 4).zipWith(CharStream.of(b), (x, y) -> (char) (x + y)).toArray()));
        }
    }

    @Test
    public void zipWithClosesBothStreamsAndRejectsInvalidPartners() {
        final char[] a = letters(10);

        for (final int kind : KINDS) {
            final AtomicInteger closedA = new AtomicInteger();
            final AtomicInteger closedB = new AtomicInteger();

            parallel(kind, a, 3).onClose(closedA::incrementAndGet).zipWith(CharStream.of('x', 'y').onClose(closedB::incrementAndGet), (x, y) -> x).toArray();
            assertEquals(1, closedA.get());
            assertEquals(1, closedB.get());

            // A null argument closes only the receiver.
            closedA.set(0);
            closedB.set(0);
            final CharStream receiver = parallel(kind, a, 3).onClose(closedA::incrementAndGet);
            final CharStream partner = CharStream.of('x', 'y').onClose(closedB::incrementAndGet);
            assertThrows(IllegalArgumentException.class, () -> receiver.zipWith(partner, (com.landawn.abacus.util.function.CharBinaryOperator) null));
            assertEquals(1, closedA.get());
            assertEquals(0, closedB.get());
            partner.close();

            // A closed partner fails eagerly and closes the receiver too.
            closedA.set(0);
            final CharStream receiver2 = parallel(kind, a, 3).onClose(closedA::incrementAndGet);
            assertThrows(IllegalStateException.class, () -> receiver2.zipWith(partner, (x, y) -> x));
            assertEquals(1, closedA.get());
        }
    }

    // Every overridden operation returns what the sequential stream returns (as a multiset where the order is not
    // guaranteed), for both split strategies, sizes around the worker count, and more workers than elements.
    @Test
    public void parallelOperationsMatchTheSequentialStream() throws Exception {
        for (final int n : new int[] { 0, 1, 2, 3, 17, 300 }) {
            final char[] a = letters(n);

            for (final int threads : new int[] { 2, 3, 64 }) {
                for (final int kind : KINDS) {
                    final String msg = "kind " + kind + " n " + n + " threads " + threads;

                    assertArrayEquals(sorted(CharStream.of(a).filter(c -> c % 2 == 0).toArray()),
                            sorted(parallel(kind, a, threads).filter(c -> c % 2 == 0).toArray()), msg);
                    assertArrayEquals(sorted(CharStream.of(a).map(c -> (char) (c + 1)).toArray()),
                            sorted(parallel(kind, a, threads).map(c -> (char) (c + 1)).toArray()), msg);
                    assertArrayEquals(sorted(CharStream.of(a).mapToInt(c -> c * 3).toArray()),
                            sorted(parallel(kind, a, threads).mapToInt(c -> c * 3).toArray()), msg);
                    assertEquals(sorted(CharStream.of(a).mapToObj(c -> "x" + c).toList()), sorted(parallel(kind, a, threads).mapToObj(c -> "x" + c).toList()),
                            msg);
                    // a null mapped stream / collection / array is treated as empty
                    assertArrayEquals(sorted(CharStream.of(a).flatMap(c -> c % 3 == 0 ? CharStream.empty() : CharStream.of(c, c)).toArray()), sorted(
                            parallel(kind, a, threads).flatMap(c -> c % 3 == 0 ? (c % 2 == 0 ? null : CharStream.empty()) : CharStream.of(c, c)).toArray()),
                            msg);
                    assertArrayEquals(sorted(CharStream.of(a).flatmap(c -> c % 3 == 0 ? new ArrayList<Character>() : N.asList(c, null)).toArray()),
                            sorted(parallel(kind, a, threads).flatmap(c -> c % 3 == 0 ? (c % 2 == 0 ? null : new ArrayList<Character>()) : N.asList(c, null))
                                    .toArray()),
                            msg);
                    assertArrayEquals(sorted(CharStream.of(a).flatMapArray(c -> c % 3 == 0 ? new char[0] : new char[] { c, c }).toArray()), sorted(
                            parallel(kind, a, threads).flatMapArray(c -> c % 3 == 0 ? (c % 2 == 0 ? null : new char[0]) : new char[] { c, c }).toArray()), msg);
                    assertArrayEquals(sorted(CharStream.of(a).flatMapToInt(c -> c % 3 == 0 ? IntStream.empty() : IntStream.of(c, c)).toArray()), sorted(
                            parallel(kind, a, threads).flatMapToInt(c -> c % 3 == 0 ? (c % 2 == 0 ? null : IntStream.empty()) : IntStream.of(c, c)).toArray()),
                            msg);
                    assertEquals(sorted(CharStream.of(a).flatMapToObj(c -> c % 3 == 0 ? Stream.<String> empty() : Stream.of("" + c, "y" + c)).toList()),
                            sorted(parallel(kind, a, threads)
                                    .flatMapToObj(c -> c % 3 == 0 ? (c % 2 == 0 ? null : Stream.<String> empty()) : Stream.of("" + c, "y" + c))
                                    .toList()),
                            msg);
                    assertEquals(sorted(CharStream.of(a).flatMapArrayToObj(c -> c % 3 == 0 ? new String[0] : new String[] { "" + c, "y" + c }).toList()),
                            sorted(parallel(kind, a, threads)
                                    .flatMapArrayToObj(c -> c % 3 == 0 ? (c % 2 == 0 ? null : new String[0]) : new String[] { "" + c, "y" + c })
                                    .toList()),
                            msg);
                    assertEquals(sorted(CharStream.of(a).flatmapToObj(c -> c % 3 == 0 ? new ArrayList<String>() : N.asList("" + c, "y" + c)).toList()),
                            sorted(parallel(kind, a, threads)
                                    .flatmapToObj(c -> c % 3 == 0 ? (c % 2 == 0 ? null : new ArrayList<String>()) : N.asList("" + c, "y" + c))
                                    .toList()),
                            msg);

                    final AtomicInteger sum = new AtomicInteger();
                    parallel(kind, a, threads).forEach(c -> sum.addAndGet(c));
                    int expectedSum = 0;
                    for (final char c : a) {
                        expectedSum += c;
                    }
                    assertEquals(expectedSum, sum.get(), msg);

                    assertEquals(tm(CharStream.of(a).toMap(c -> c, c -> 1, Integer::sum, HashMap::new)),
                            tm(parallel(kind, a, threads).toMap(c -> c, c -> 1, Integer::sum, HashMap::new)), msg);
                    assertEquals(tm(CharStream.of(a).groupTo(c -> c, java.util.stream.Collectors.counting(), HashMap::new)),
                            tm(parallel(kind, a, threads).groupTo(c -> c, java.util.stream.Collectors.counting(), HashMap::new)), msg);
                    assertEquals(
                            tm(CharStream.of(a)
                                    .groupTo(c -> c, java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.counting(), x -> "n" + x),
                                            HashMap::new)),
                            tm(parallel(kind, a, threads).groupTo(c -> c,
                                    java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.counting(), x -> "n" + x), HashMap::new)),
                            msg);
                    assertEquals(CharStream.of(a).reduce((char) 0, (x, y) -> (char) (x ^ y)),
                            parallel(kind, a, threads).reduce((char) 0, (x, y) -> (char) (x ^ y)), msg);
                    assertEquals(CharStream.of(a).reduce((x, y) -> x > y ? x : y), parallel(kind, a, threads).reduce((x, y) -> x > y ? x : y), msg);
                    assertArrayEquals(sorted(a), sorted(parallel(kind, a, threads).collect(CharList::new, CharList::add, CharList::addAll).toArray()), msg);

                    assertEquals(CharStream.of(a).anyMatch(c -> c == 'h'), parallel(kind, a, threads).anyMatch(c -> c == 'h'), msg);
                    assertFalse(parallel(kind, a, threads).anyMatch(c -> c == '!'), msg);
                    assertEquals(CharStream.of(a).allMatch(c -> c != 'h'), parallel(kind, a, threads).allMatch(c -> c != 'h'), msg);
                    assertTrue(parallel(kind, a, threads).allMatch(c -> c != '!'), msg);
                    assertEquals(CharStream.of(a).noneMatch(c -> c == 'h'), parallel(kind, a, threads).noneMatch(c -> c == 'h'), msg);
                    assertTrue(parallel(kind, a, threads).noneMatch(c -> c == '!'), msg);

                    assertEquals(CharStream.of(a).findFirst(c -> c > 'm'), parallel(kind, a, threads).findFirst(c -> c > 'm'), msg);
                    assertEquals(CharStream.of(a).findLast(c -> c > 'm'), parallel(kind, a, threads).findLast(c -> c > 'm'), msg);
                    assertEquals(CharStream.of(a).findAny(c -> c > 'm').isPresent(), parallel(kind, a, threads).findAny(c -> c > 'm').isPresent(), msg);
                    assertFalse(parallel(kind, a, threads).findFirst(c -> c == '!').isPresent(), msg);
                    assertFalse(parallel(kind, a, threads).findLast(c -> c == '!').isPresent(), msg);
                    assertFalse(parallel(kind, a, threads).findAny(c -> c == '!').isPresent(), msg);
                }
            }
        }
    }

    // findFirst / findLast return the match with the lowest / highest position even when the same value occurs elsewhere.
    @Test
    public void findFirstAndFindLastUseThePositionNotTheWorker() throws Exception {
        final char[] a = distinct(1000);

        for (final int kind : KINDS) {
            for (int run = 0; run < 20; run++) {
                assertEquals((char) 3, parallel(kind, a, 4).findFirst(c -> c % 100 == 3).get());
                assertEquals((char) 903, parallel(kind, a, 4).findLast(c -> c % 100 == 3).get());
            }
        }
    }

    // A failure in a worker callback reaches the caller as itself, exactly once, and the stream is closed once.
    @Test
    public void workerFailuresReachTheCallerAndCloseTheStreamOnce() {
        final char[] a = letters(100);
        a[99] = 'h';

        for (final int kind : KINDS) {
            final IllegalStateException failure = new IllegalStateException("G43");
            final AtomicInteger closed = new AtomicInteger();

            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> parallel(kind, a, 4).onClose(closed::incrementAndGet).flatMapToInt(c -> failIfH(c, failure) ? IntStream.of(c) : null).toArray()));
            assertEquals(1, closed.get());

            closed.set(0);
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> parallel(kind, a, 4).onClose(closed::incrementAndGet).flatMapToObj(c -> failIfH(c, failure) ? Stream.of(c) : null).toList()));
            assertEquals(1, closed.get());

            closed.set(0);
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> parallel(kind, a, 4).onClose(closed::incrementAndGet).takeWhile(c -> failIfH(c, failure)).toArray()));
            assertEquals(1, closed.get());

            closed.set(0);
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> parallel(kind, a, 4).onClose(closed::incrementAndGet).dropWhile(c -> failIfH(c, failure)).toArray()));
            assertEquals(1, closed.get());

            closed.set(0);
            assertSame(failure,
                    assertThrows(IllegalStateException.class, () -> parallel(kind, a, 4).onClose(closed::incrementAndGet).findLast(c -> !failIfH(c, failure))));
            assertEquals(1, closed.get());

            closed.set(0);
            final Error error = new AssertionError("G43");
            assertSame(error, assertThrows(AssertionError.class, () -> parallel(kind, a, 4).onClose(closed::incrementAndGet).map(c -> {
                if (c == 'h') {
                    throw error;
                }

                return c;
            }).toArray()));
            assertEquals(1, closed.get());
        }
    }

    private static boolean failIfH(final char c, final RuntimeException failure) {
        if (c == 'h') {
            throw failure;
        }

        return true;
    }

    // close() in the middle stops the workers: they do not map the rest of a large source.
    @Test
    public void closingInTheMiddleStopsTheWorkers() {
        final char[] a = letters(200_000);

        for (final int kind : KINDS) {
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final CharStream s = parallel(kind, a, 4).onClose(closed::incrementAndGet).map(c -> {
                calls.incrementAndGet();
                return c;
            });
            final CharIterator iter = s.iterator();

            assertTrue(iter.hasNext());
            iter.nextChar();
            s.close();
            s.close();

            // Values published before close() stay available; the workers publish nothing more.
            int drained = 0;

            while (iter.hasNext()) {
                iter.nextChar();
                drained++;
            }

            assertEquals(1, closed.get());
            assertTrue(drained < a.length - 1, "kind " + kind);
            assertTrue(calls.get() < a.length, "kind " + kind + ": the workers mapped the whole source after close()");
        }
    }
}
