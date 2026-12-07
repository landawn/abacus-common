package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, group G40: ParallelArrayShortStream and ParallelIteratorShortStream.
 */
public class DeepReview20261130G40Test extends TestBase {

    private static final int THREADS = 4;

    private static short[] range(final int n) {
        final short[] a = new short[n];

        for (int i = 0; i < n; i++) {
            a[i] = (short) i;
        }

        return a;
    }

    private static ShortStream parallelArray(final short[] a, final int maxThreadNum, final SplitStrategy splitStrategy) {
        return new ParallelArrayShortStream(a, 0, a.length, false, maxThreadNum, splitStrategy, null, false, null);
    }

    private static ShortStream parallelIterator(final short[] a, final int maxThreadNum, final SplitStrategy splitStrategy) {
        return new ParallelIteratorShortStream(ShortIterator.of(a), false, maxThreadNum, splitStrategy, null, false, null);
    }

    private static ShortStream partner(final short[] a, final boolean arrayBacked) {
        return arrayBacked ? ShortStream.of(a) : ShortStream.of(ShortIterator.of(a));
    }

    private static short[] sorted(final ShortStream s) {
        final short[] a = s.toArray();
        Arrays.sort(a);
        return a;
    }

    // G40-4: the worker count of the padded zipWith overloads is now computed in a local variable (as the unpadded
    // overloads do). Every combination of known (array-backed) and unknown (iterator-backed) partner lengths, including
    // an empty receiver with an empty partner (zero workers), must still produce the tuples of the sequential zip.
    @Test
    public void paddedZipWithOfParallelArrayStreamMatchesSequentialZip() {
        final short padA = -7;
        final short padB = -9;
        final short padC = -11;

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (final int n : new int[] { 0, 1, 2, 5, 40 }) {
                final short[] a = range(n);

                for (final int m : new int[] { 0, 1, 3, 40, 45 }) {
                    final short[] b = range(m);

                    for (final boolean arrayBacked : new boolean[] { true, false }) {
                        final String msg = splitStrategy + " n=" + n + " m=" + m + " arrayBacked=" + arrayBacked;

                        final short[] expected2 = sorted(ShortStream.of(a).zipWith(ShortStream.of(b), padA, padB, (x, y) -> (short) (x * 3 + y)));
                        final short[] actual2 = sorted(
                                parallelArray(a, THREADS, splitStrategy).zipWith(partner(b, arrayBacked), padA, padB, (x, y) -> (short) (x * 3 + y)));
                        assertEquals(Math.max(n, m), actual2.length, msg);
                        assertArrayEquals(expected2, actual2, msg);

                        final short[] expected3 = sorted(
                                ShortStream.of(a).zipWith(ShortStream.of(b), ShortStream.of(a), padA, padB, padC, (x, y, z) -> (short) (x * 3 + y + z)));
                        // b array-backed and c iterator-backed (and the reverse) take the "length unknown" branch.
                        final short[] actual3 = sorted(parallelArray(a, THREADS, splitStrategy).zipWith(partner(b, arrayBacked), partner(a, true), padA, padB,
                                padC, (x, y, z) -> (short) (x * 3 + y + z)));
                        assertEquals(Math.max(n, m), actual3.length, msg);
                        assertArrayEquals(expected3, actual3, msg);

                        final short[] actual3b = sorted(parallelArray(a, THREADS, splitStrategy).zipWith(partner(b, true), partner(a, arrayBacked), padA, padB,
                                padC, (x, y, z) -> (short) (x * 3 + y + z)));
                        assertArrayEquals(expected3, actual3b, msg);
                    }
                }
            }
        }
    }

    // G40-3 / hint S4: the zipWith overloads now say that the output order is not guaranteed on worker threads. Pin
    // what IS guaranteed: the same tuples as the sequential zip (the pairs are formed in encounter order), and the
    // encounter order itself when the stream is limited to one thread.
    @Test
    public void zipWithOnWorkerThreadsFormsTheTuplesOfTheSequentialZip() {
        final short[] a = range(500);
        final short[] b = range(480);
        final short[] expected2 = ShortStream.of(a).zipWith(ShortStream.of(b), (x, y) -> (short) (x * 7 + y)).toArray();
        final short[] expected3 = ShortStream.of(a).zipWith(ShortStream.of(b), ShortStream.of(a), (x, y, z) -> (short) (x * 7 + y - z)).toArray();
        final short[] sortedExpected2 = expected2.clone();
        final short[] sortedExpected3 = expected3.clone();
        Arrays.sort(sortedExpected2);
        Arrays.sort(sortedExpected3);

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            assertArrayEquals(sortedExpected2, sorted(parallelArray(a, THREADS, splitStrategy).zipWith(ShortStream.of(b), (x, y) -> (short) (x * 7 + y))));
            assertArrayEquals(sortedExpected2, sorted(parallelIterator(a, THREADS, splitStrategy).zipWith(ShortStream.of(b), (x, y) -> (short) (x * 7 + y))));
            assertArrayEquals(sortedExpected3,
                    sorted(parallelArray(a, THREADS, splitStrategy).zipWith(ShortStream.of(b), ShortStream.of(a), (x, y, z) -> (short) (x * 7 + y - z))));
            assertArrayEquals(sortedExpected3,
                    sorted(parallelIterator(a, THREADS, splitStrategy).zipWith(ShortStream.of(b), ShortStream.of(a), (x, y, z) -> (short) (x * 7 + y - z))));

            // One thread: no worker threads, encounter order is kept.
            assertArrayEquals(expected2, parallelArray(a, 1, splitStrategy).zipWith(ShortStream.of(b), (x, y) -> (short) (x * 7 + y)).toArray());
            assertArrayEquals(expected2, parallelIterator(a, 1, splitStrategy).zipWith(ShortStream.of(b), (x, y) -> (short) (x * 7 + y)).toArray());
            assertArrayEquals(expected3,
                    parallelArray(a, 1, splitStrategy).zipWith(ShortStream.of(b), ShortStream.of(a), (x, y, z) -> (short) (x * 7 + y - z)).toArray());
            assertArrayEquals(expected3,
                    parallelIterator(a, 1, splitStrategy).zipWith(ShortStream.of(b), ShortStream.of(a), (x, y, z) -> (short) (x * 7 + y - z)).toArray());
        }
    }

    // G40-2 / hint S3: onEach on the parallel path applies the action when a worker takes an element, ahead of the
    // consumer. The consumer takes ONE element and then waits (latch, no sleep) until the action has seen a second one.
    @Test
    public void onEachRunsAheadOfTheConsumerOnTheParallelPath() throws InterruptedException {
        final short[] a = range(2000);

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (final boolean arraySource : new boolean[] { true, false }) {
                final CountDownLatch secondAction = new CountDownLatch(2);
                final ShortStream source = arraySource ? parallelArray(a, THREADS, splitStrategy) : parallelIterator(a, THREADS, splitStrategy);

                try (ShortStream stream = source.onEach(x -> secondAction.countDown())) {
                    final ShortIterator iter = stream.iterator();
                    assertTrue(iter.hasNext());
                    iter.nextShort();

                    assertTrue(secondAction.await(30, TimeUnit.SECONDS),
                            "the workers must apply the action beyond the one element consumed: " + splitStrategy + " arraySource=" + arraySource);
                }
            }
        }
    }

    // G40-2 / hint S3, the other half of the sentence: when the stream "can be processed sequentially" (one thread, or
    // an array stream of at most one element) the action is applied only to the elements the downstream pulls.
    @Test
    public void onEachOnTheSequentialPathAppliesTheActionOnlyToPulledElements() {
        final short[] a = range(2000);
        final AtomicInteger actions = new AtomicInteger();

        assertArrayEquals(new short[] { 0 }, parallelArray(a, 1, SplitStrategy.ARRAY).onEach(x -> actions.incrementAndGet()).limit(1).toArray());
        assertEquals(1, actions.get());

        actions.set(0);
        assertArrayEquals(new short[] { 0 }, parallelIterator(a, 1, SplitStrategy.ITERATOR).onEach(x -> actions.incrementAndGet()).limit(1).toArray());
        assertEquals(1, actions.get());

        actions.set(0);
        assertArrayEquals(new short[] { 9 }, parallelArray(new short[] { 9 }, THREADS, SplitStrategy.ARRAY).onEach(x -> actions.incrementAndGet()).toArray());
        assertEquals(1, actions.get());
    }

    // G40-1 / hint S2: the class Javadoc now describes takeWhile (lock-free shared cursor) and dropWhile (locked shared
    // cursor) correctly; neither slices the array, so both give the same elements under either split strategy.
    @Test
    public void takeWhileAndDropWhileDoNotDependOnTheSplitStrategy() {
        final short[] a = range(1000);
        final short[] tail = Arrays.copyOfRange(a, 300, a.length);

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            assertArrayEquals(a, sorted(parallelArray(a, THREADS, splitStrategy).takeWhile(x -> true)), splitStrategy.toString());
            assertEquals(0, parallelArray(a, THREADS, splitStrategy).takeWhile(x -> false).count(), splitStrategy.toString());

            // dropWhile drops the leading run sequentially (under its lock), so the retained set is exact.
            assertArrayEquals(tail, sorted(parallelArray(a, THREADS, splitStrategy).dropWhile(x -> x < 300)), splitStrategy.toString());
            assertArrayEquals(a, sorted(parallelArray(a, THREADS, splitStrategy).dropWhile(x -> false)), splitStrategy.toString());
            assertEquals(0, parallelArray(a, THREADS, splitStrategy).dropWhile(x -> true).count(), splitStrategy.toString());

            assertArrayEquals(a, sorted(parallelIterator(a, THREADS, splitStrategy).takeWhile(x -> true)), splitStrategy.toString());
            assertArrayEquals(tail, sorted(parallelIterator(a, THREADS, splitStrategy).dropWhile(x -> x < 300)), splitStrategy.toString());
        }
    }

    // takeWhile on worker threads gives no prefix guarantee, but every element it returns satisfies the predicate.
    @Test
    public void takeWhileOnWorkerThreadsReturnsOnlyMatchingElements() {
        final short[] a = range(1000);

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (final short x : parallelArray(a, THREADS, splitStrategy).takeWhile(v -> v < 500).toArray()) {
                assertTrue(x < 500);
            }

            for (final short x : parallelIterator(a, THREADS, splitStrategy).takeWhile(v -> v < 500).toArray()) {
                assertTrue(x < 500);
            }
        }
    }
}
