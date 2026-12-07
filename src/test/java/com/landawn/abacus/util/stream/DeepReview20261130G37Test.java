package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, group G37: ParallelArrayFloatStream and ParallelIteratorFloatStream.
 * The review changed no behaviour (Javadoc corrections and a readability change in the padded zipWith overloads); these
 * tests cover the touched zipWith paths and pin contracts the corrected Javadoc states that had no test yet.
 */
public class DeepReview20261130G37Test extends TestBase {

    private static final int THREADS = 4;

    private static float[] sorted(final float[] a) {
        final float[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    private static float[] range(final int n) {
        final float[] a = new float[n];

        for (int i = 0; i < n; i++) {
            a[i] = i + 1;
        }

        return a;
    }

    private static FloatStream parallelArray(final float[] a, final SplitStrategy splitStrategy, final AtomicInteger closeCounter) {
        return new ParallelArrayFloatStream(a, 0, a.length, false, THREADS, splitStrategy, null, false, closeHandlers(closeCounter));
    }

    private static FloatStream parallelIterator(final float[] a, final AtomicInteger closeCounter) {
        return new ParallelIteratorFloatStream(FloatIterator.of(a), false, THREADS, null, null, false, closeHandlers(closeCounter));
    }

    private static List<StreamBase.LocalRunnable> closeHandlers(final AtomicInteger closeCounter) {
        final List<StreamBase.LocalRunnable> handlers = new ArrayList<>();

        if (closeCounter != null) {
            handlers.add(StreamBase.LocalRunnable.wrap((Runnable) closeCounter::incrementAndGet));
        }

        return handlers;
    }

    // The padded zipWith overloads size their worker pool from the longest input when the partners are array-backed
    // (0 workers when every input is empty, 1 when the longest has one element) and from maxThreadNum otherwise.
    @Test
    public void test_paddedZipWith_arrayPartnersOfEverySize_matchesSequentialZip() {
        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (int lenA = 0; lenA <= 5; lenA++) {
                for (int lenB = 0; lenB <= 5; lenB++) {
                    final float[] a = range(lenA);
                    final float[] b = range(lenB);
                    final float[] expected = FloatStream.zip(a, b, -1f, -2f, (x, y) -> x * 10 + y).toArray();
                    final AtomicInteger closedA = new AtomicInteger();
                    final AtomicInteger closedB = new AtomicInteger();

                    final float[] actual = parallelArray(a, splitStrategy, closedA)
                            .zipWith(FloatStream.of(b).onClose(closedB::incrementAndGet), -1f, -2f, (x, y) -> x * 10 + y)
                            .toArray();

                    final String msg = splitStrategy + " lenA=" + lenA + " lenB=" + lenB;
                    assertArrayEquals(sorted(expected), sorted(actual), msg);
                    assertEquals(1, closedA.get(), msg);
                    assertEquals(1, closedB.get(), msg);
                }
            }
        }
    }

    @Test
    public void test_paddedZipWith_threeArrayPartnersOfEverySize_matchesSequentialZip() {
        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (int lenA = 0; lenA <= 3; lenA++) {
                for (int lenB = 0; lenB <= 3; lenB++) {
                    for (int lenC = 0; lenC <= 3; lenC++) {
                        final float[] a = range(lenA);
                        final float[] b = range(lenB);
                        final float[] c = range(lenC);
                        final float[] expected = FloatStream.zip(a, b, c, -1f, -2f, -3f, (x, y, z) -> x * 100 + y * 10 + z).toArray();
                        final AtomicInteger closedA = new AtomicInteger();
                        final AtomicInteger closedB = new AtomicInteger();
                        final AtomicInteger closedC = new AtomicInteger();

                        final float[] actual = parallelArray(a, splitStrategy, closedA)
                                .zipWith(FloatStream.of(b).onClose(closedB::incrementAndGet), FloatStream.of(c).onClose(closedC::incrementAndGet), -1f, -2f,
                                        -3f, (x, y, z) -> x * 100 + y * 10 + z)
                                .toArray();

                        final String msg = splitStrategy + " lenA=" + lenA + " lenB=" + lenB + " lenC=" + lenC;
                        assertArrayEquals(sorted(expected), sorted(actual), msg);
                        assertEquals(1, closedA.get(), msg);
                        assertEquals(1, closedB.get(), msg);
                        assertEquals(1, closedC.get(), msg);
                    }
                }
            }
        }
    }

    // A partner of unknown length (iterator-backed) keeps the full worker count; one array-backed and one iterator-backed
    // partner must not be capped by the array-backed one alone.
    @Test
    public void test_paddedZipWith_iteratorPartnerLongerThanArrayInputs_isNotTruncated() {
        final float[] a = range(2);
        final float[] b = range(1);
        final float[] c = range(40);

        final float[] expected2 = FloatStream.zip(a, c, -1f, -2f, (x, y) -> x * 100 + y).toArray();
        final float[] actual2 = parallelArray(a, SplitStrategy.ARRAY, null).zipWith(FloatStream.of(FloatIterator.of(c)), -1f, -2f, (x, y) -> x * 100 + y)
                .toArray();
        assertArrayEquals(sorted(expected2), sorted(actual2));

        final float[] expected3 = FloatStream.zip(a, b, c, -1f, -2f, -3f, (x, y, z) -> x * 10000 + y * 100 + z).toArray();
        final float[] actual3 = parallelArray(a, SplitStrategy.ARRAY, null)
                .zipWith(FloatStream.of(b), FloatStream.of(FloatIterator.of(c)), -1f, -2f, -3f, (x, y, z) -> x * 10000 + y * 100 + z)
                .toArray();
        assertArrayEquals(sorted(expected3), sorted(actual3));

        // an empty receiver with one thread per element of the longest input
        final float[] actualEmptyReceiver = parallelArray(new float[0], SplitStrategy.ITERATOR, null)
                .zipWith(FloatStream.of(c), -1f, -2f, (x, y) -> x * 100 + y)
                .toArray();
        assertArrayEquals(sorted(FloatStream.of(c).map(y -> -100 + y).toArray()), sorted(actualEmptyReceiver));
    }

    // The unpadded zipWith caps its workers at the number of pairs: none for an empty array-backed partner.
    @Test
    public void test_zipWith_emptyArrayPartner_isEmptyAndClosesBothStreams() {
        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            final AtomicInteger closedA = new AtomicInteger();
            final AtomicInteger closedB = new AtomicInteger();
            final AtomicInteger calls = new AtomicInteger();

            final float[] actual = parallelArray(range(50), splitStrategy, closedA).zipWith(FloatStream.empty().onClose(closedB::incrementAndGet), (x, y) -> {
                calls.incrementAndGet();
                return x + y;
            }).toArray();

            assertEquals(0, actual.length, splitStrategy.toString());
            assertEquals(0, calls.get(), splitStrategy.toString());
            assertEquals(1, closedA.get(), splitStrategy.toString());
            assertEquals(1, closedB.get(), splitStrategy.toString());

            final AtomicInteger closedC = new AtomicInteger();
            final float[] actual3 = parallelArray(range(50), splitStrategy, null)
                    .zipWith(FloatStream.of(range(7)), FloatStream.empty().onClose(closedC::incrementAndGet), (x, y, z) -> x + y + z)
                    .toArray();
            assertEquals(0, actual3.length, splitStrategy.toString());
            assertEquals(1, closedC.get(), splitStrategy.toString());
        }
    }

    // Class Javadoc: takeWhile ignores the split strategy (shared lock-free cursor). Whatever the strategy, every element
    // of the sequential prefix is returned and nothing that fails the predicate is.
    @Test
    public void test_takeWhile_everySplitStrategy_returnsWholePrefixAndOnlyMatchingElements() {
        final int n = 2000;
        final float[] a = range(n);
        final float firstFailing = 1500;

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (int round = 0; round < 20; round++) {
                final float[] actual = sorted(parallelArray(a, splitStrategy, null).takeWhile(x -> x != firstFailing).toArray());
                final String msg = splitStrategy + " round=" + round;

                assertTrue(actual.length >= firstFailing - 1, msg);

                for (int i = 0; i < firstFailing - 1; i++) {
                    assertEquals(a[i], actual[i], msg);
                }

                for (final float value : actual) {
                    assertTrue(value != firstFailing, msg);
                }
            }

            assertArrayEquals(a, sorted(parallelArray(a, splitStrategy, null).takeWhile(x -> true).toArray()), splitStrategy.toString());
            assertEquals(0, parallelArray(a, splitStrategy, null).takeWhile(x -> false).count(), splitStrategy.toString());
        }
    }

    // Class Javadoc: dropWhile ignores the split strategy too (one locked cursor): exactly the sequential remainder is kept.
    @Test
    public void test_dropWhile_everySplitStrategy_keepsExactlyTheSequentialRemainder() {
        final float[] a = { 1, 2, 3, 9, 1, 2, 3, 9, 4, 5, 6, 1, 1, 1, 7, 8, 2, 2 };

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            for (int round = 0; round < 50; round++) {
                final float[] expected = FloatStream.of(a).dropWhile(x -> x < 9).toArray();
                assertArrayEquals(sorted(expected), sorted(parallelArray(a, splitStrategy, null).dropWhile(x -> x < 9).toArray()), splitStrategy.toString());
                assertArrayEquals(sorted(expected), sorted(parallelIterator(a, null).dropWhile(x -> x < 9).toArray()));
            }
        }
    }

    // Every operation of the array-backed stream slices [fromIndex, toIndex): a range that starts after index 0 and ends
    // before the end of the array must never read the elements outside it.
    @Test
    public void test_subRangeOfArray_everyOperationStaysInsideTheRange() throws Exception {
        final float outside = -999;

        for (final int n : new int[] { 2, 3, 7, 50, 333 }) {
            final float[] padded = new float[n + 9];
            Arrays.fill(padded, outside);

            for (int i = 0; i < n; i++) {
                padded[4 + i] = i + 1;
            }

            final float[] a = Arrays.copyOfRange(padded, 4, 4 + n);
            final float expectedSum = n * (n + 1) / 2f;

            for (final int threadNum : new int[] { 2, 3, 8 }) {
                for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
                    final Supplier<FloatStream> s = () -> new ParallelArrayFloatStream(padded, 4, 4 + n, false, threadNum, splitStrategy, null, false, null);
                    final String msg = "n=" + n + " threadNum=" + threadNum + " " + splitStrategy;

                    assertArrayEquals(a, sorted(s.get().filter(x -> true).toArray()), msg);
                    assertArrayEquals(a, sorted(s.get().takeWhile(x -> true).toArray()), msg);
                    assertArrayEquals(a, sorted(s.get().dropWhile(x -> false).toArray()), msg);
                    assertArrayEquals(a, sorted(s.get().map(x -> x).toArray()), msg);
                    assertEquals((long) expectedSum, s.get().mapToInt(x -> (int) x).sum(), msg);
                    assertEquals((long) expectedSum, s.get().mapToLong(x -> (long) x).sum(), msg);
                    assertEquals(expectedSum, s.get().mapToDouble(x -> x).sum(), msg);
                    assertEquals(n, s.get().mapToObj(x -> x).filter(x -> x != outside).count(), msg);
                    assertArrayEquals(a, sorted(s.get().flatMap(FloatStream::of).toArray()), msg);
                    assertArrayEquals(a, sorted(s.get().flatmap(x -> List.of(x)).toArray()), msg);
                    assertArrayEquals(a, sorted(s.get().flatMapArray(x -> new float[] { x }).toArray()), msg);
                    assertEquals((long) expectedSum, s.get().flatMapToInt(x -> IntStream.of((int) x)).sum(), msg);
                    assertEquals((long) expectedSum, s.get().flatMapToLong(x -> LongStream.of((long) x)).sum(), msg);
                    assertEquals(expectedSum, s.get().flatMapToDouble(x -> DoubleStream.of(x)).sum(), msg);
                    assertEquals(n, s.get().flatMapToObj(x -> Stream.of(x)).filter(x -> x != outside).count(), msg);
                    assertEquals(n, s.get().flatMapArrayToObj(x -> new Float[] { x }).filter(x -> x != outside).count(), msg);
                    assertEquals(n, s.get().flatmapToObj(x -> List.of(x)).filter(x -> x != outside).count(), msg);
                    assertArrayEquals(a, sorted(s.get().onEach(x -> {
                    }).toArray()), msg);

                    final AtomicInteger forEachSum = new AtomicInteger();
                    s.get().forEach(x -> forEachSum.addAndGet((int) x));
                    assertEquals((int) expectedSum, forEachSum.get(), msg);

                    final TreeMap<Float, Float> expectedMap = FloatStream.of(a).toMap(x -> x, x -> x, Float::sum, TreeMap::new);
                    final TreeMap<Float, Float> actualMap = s.get().toMap(x -> x, x -> x, Float::sum, TreeMap::new);
                    assertEquals(expectedMap, actualMap, msg);

                    final TreeMap<Integer, Long> expectedGroups = FloatStream.of(a)
                            .groupTo(x -> (int) x % 3, java.util.stream.Collectors.counting(), TreeMap::new);
                    final TreeMap<Integer, Long> actualGroups = s.get().groupTo(x -> (int) x % 3, java.util.stream.Collectors.counting(), TreeMap::new);
                    assertEquals(expectedGroups, actualGroups, msg);
                    assertEquals(expectedSum, s.get().reduce(0f, Float::sum), msg);
                    assertEquals(expectedSum, s.get().reduce(Float::sum).get(), msg);
                    assertArrayEquals(a, sorted(s.get().collect(FloatList::new, FloatList::add, FloatList::addAll).toArray()), msg);
                    assertFalse(s.get().anyMatch(x -> x == outside), msg);
                    assertTrue(s.get().allMatch(x -> x != outside), msg);
                    assertTrue(s.get().noneMatch(x -> x == outside), msg);
                    assertEquals(1f, s.get().findFirst(x -> true).get(), msg);
                    assertEquals(n, s.get().findLast(x -> true).get(), msg);
                    assertFalse(s.get().findAny(x -> x == outside).isPresent(), msg);
                    assertArrayEquals(a, sorted(s.get().zipWith(FloatStream.of(padded), (x, y) -> x).toArray()), msg);
                    assertEquals(n + 9, s.get().zipWith(FloatStream.of(padded), -5f, -6f, (x, y) -> x).count(), msg);
                    assertArrayEquals(a, s.get().sequential().toArray(), msg);
                }
            }
        }
    }

    // The parallel stages hand floats to the consumer as raw int bits: NaN payloads, the sign of zero and the extreme
    // values must arrive bit for bit, whatever stage produced them.
    @Test
    public void test_parallelStages_passNaNPayloadsAndSignedZeroBitExact() {
        final float[] a = { Float.intBitsToFloat(0x7fc00001), Float.intBitsToFloat(0xffc12345), -0.0f, 0.0f, Float.NEGATIVE_INFINITY, Float.MIN_VALUE,
                -Float.MAX_VALUE };
        final int[] expectedBits = bits(a);

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            final List<Supplier<FloatStream>> sources = new ArrayList<>();
            sources.add(() -> new ParallelArrayFloatStream(a, 0, a.length, false, 3, splitStrategy, null, false, null));
            sources.add(() -> new ParallelIteratorFloatStream(FloatIterator.of(a), false, 3, splitStrategy, null, false, null));

            for (final Supplier<FloatStream> s : sources) {
                assertArrayEquals(expectedBits, bits(s.get().filter(x -> true).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().dropWhile(x -> false).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().takeWhile(x -> true).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().map(x -> x).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().flatMap(FloatStream::of).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().flatMapArray(x -> new float[] { x }).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().flatmap(x -> List.of(x)).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().zipWith(FloatStream.of(a), (x, y) -> x).toArray()));
                assertArrayEquals(expectedBits, bits(s.get().zipWith(FloatStream.empty(), 1f, 2f, (x, y) -> x).toArray()));
            }
        }
    }

    private static int[] bits(final float[] a) {
        final int[] result = new int[a.length];

        for (int i = 0; i < a.length; i++) {
            result[i] = Float.floatToRawIntBits(a[i]);
        }

        Arrays.sort(result);
        return result;
    }

    // onEach Javadoc: in parallel the action runs on the workers, once per element they take; a full traversal applies it
    // to every element exactly once (a short-circuiting consumer may leave it applied to more elements than it consumed).
    @Test
    public void test_onEach_parallel_fullTraversalAppliesActionExactlyOncePerElement() {
        final int n = 5000;
        final float[] a = range(n);

        for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
            final List<Supplier<FloatStream>> sources = new ArrayList<>();
            sources.add(() -> parallelArray(a, splitStrategy, null));
            sources.add(() -> parallelIterator(a, null));

            for (final Supplier<FloatStream> s : sources) {
                final AtomicInteger[] seen = new AtomicInteger[n + 1];

                for (int i = 0; i <= n; i++) {
                    seen[i] = new AtomicInteger();
                }

                final float[] result = s.get().onEach(x -> seen[(int) x].incrementAndGet()).toArray();

                assertArrayEquals(a, sorted(result), splitStrategy.toString());

                for (int i = 1; i <= n; i++) {
                    assertEquals(1, seen[i].get(), splitStrategy + " element " + i);
                }

                // short-circuit: the consumer gets exactly what it asked for, and no element is given to the action twice
                final AtomicInteger[] seenLimited = new AtomicInteger[n + 1];

                for (int i = 0; i <= n; i++) {
                    seenLimited[i] = new AtomicInteger();
                }

                assertEquals(3, s.get().onEach(x -> seenLimited[(int) x].incrementAndGet()).limit(3).toArray().length, splitStrategy.toString());

                for (int i = 1; i <= n; i++) {
                    assertTrue(seenLimited[i].get() <= 1, splitStrategy + " element " + i);
                }
            }
        }
    }
}
