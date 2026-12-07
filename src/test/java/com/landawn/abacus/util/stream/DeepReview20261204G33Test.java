package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.DoublePredicate;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04 (G33): ParallelArrayDoubleStream and ParallelIteratorDoubleStream.
 *
 * <p>{@code filter} of ParallelArrayDoubleStream under {@code SplitStrategy.ITERATOR} claims runs of consecutive indices
 * (as the terminal operations do) instead of one index per step: every element of the range must still be tested exactly
 * once and the result must equal the sequential one, for offset, odd-sized and short ranges and any thread count. The
 * other tests pin documented parallel behaviour of both classes.
 */
public class DeepReview20261204G33Test extends TestBase {

    private static final int[] THREADS = { 2, 3, 4, 8 };

    // { arrayLength, fromIndex, toIndex }: offset, odd-sized, short (one element per claim) and long (chunked) ranges
    private static final int[][] RANGES = { { 2, 0, 2 }, { 3, 1, 3 }, { 10, 3, 10 }, { 257, 0, 257 }, { 2_100, 7, 2_093 }, { 20_011, 5, 20_008 },
            { 100_003, 0, 100_003 } };

    private static double[] indexValues(final int length) {
        final double[] a = new double[length];

        for (int i = 0; i < length; i++) {
            a[i] = i;
        }

        return a;
    }

    private static double[] sorted(final double[] a) {
        final double[] b = a.clone();
        Arrays.sort(b);
        return b;
    }

    private static void assertFilterTestsEachElementOnce(final SplitStrategy strategy, final DoublePredicate keep) {
        for (final int[] range : RANGES) {
            final double[] a = indexValues(range[0]);
            final int from = range[1];
            final int to = range[2];
            final double[] expected = DoubleStream.of(a, from, to).filter(keep).toArray();

            for (final int threads : THREADS) {
                final AtomicIntegerArray calls = new AtomicIntegerArray(a.length);
                final DoubleStream stream = DoubleStream.of(a, from, to).parallel(new ParallelSettings(threads, strategy, null));

                assertTrue(stream instanceof ParallelArrayDoubleStream);

                final double[] actual = stream.filter(d -> {
                    calls.incrementAndGet((int) d);
                    return keep.test(d);
                }).toArray();

                final String where = strategy + ", threads=" + threads + ", range=" + Arrays.toString(range);
                assertArrayEquals(expected, sorted(actual), where);

                for (int i = 0; i < a.length; i++) {
                    final int expectedCalls = i >= from && i < to ? 1 : 0;

                    if (calls.get(i) != expectedCalls) {
                        fail("index " + i + " tested " + calls.get(i) + " times, " + where);
                    }
                }
            }
        }
    }

    @Test
    public void testArrayFilter_iteratorStrategy_testsEachElementExactlyOnce() {
        assertFilterTestsEachElementOnce(SplitStrategy.ITERATOR, d -> ((long) d) % 97 == 3);
        assertFilterTestsEachElementOnce(SplitStrategy.ITERATOR, d -> true);
        assertFilterTestsEachElementOnce(SplitStrategy.ITERATOR, d -> false);
    }

    @Test
    public void testArrayFilter_arrayStrategy_testsEachElementExactlyOnce() {
        assertFilterTestsEachElementOnce(SplitStrategy.ARRAY, d -> ((long) d) % 97 == 3);
        assertFilterTestsEachElementOnce(SplitStrategy.ARRAY, d -> true);
    }

    @Test
    public void testArrayFilter_iteratorStrategy_preservesNegativeZeroAndNaN() {
        final double[] a = new double[5_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = i % 3 == 0 ? -0.0 : (i % 3 == 1 ? Double.NaN : i);
        }

        final double[] actual = DoubleStream.of(a).parallel(new ParallelSettings(4, SplitStrategy.ITERATOR, null)).filter(d -> !(d > 0)).toArray();

        assertEquals(3_334, actual.length);

        int negativeZeros = 0;
        int nans = 0;

        for (final double d : actual) {
            if (Double.doubleToRawLongBits(d) == Double.doubleToRawLongBits(-0.0)) {
                negativeZeros++;
            } else if (Double.isNaN(d)) {
                nans++;
            }
        }

        assertEquals(1_667, negativeZeros);
        assertEquals(1_667, nans);
    }

    // Documented in the takeWhile Javadoc of both classes: every element that precedes the first non-matching one is
    // retained; a later matching element may be retained too, a non-matching one never.
    @Test
    public void testTakeWhile_retainsEveryElementBeforeTheFirstNonMatchingOne() {
        final double[] a = indexValues(20_000);
        a[12_345] = -1;

        for (int round = 0; round < 5; round++) {
            for (final int threads : THREADS) {
                final ParallelSettings ps = new ParallelSettings(threads, SplitStrategy.ITERATOR, null);
                final double[] fromArray = DoubleStream.of(a).parallel(ps).takeWhile(d -> d >= 0).toArray();
                final double[] fromIterator = DoubleStream.of(DoubleIterator.of(a)).parallel(ps).takeWhile(d -> d >= 0).toArray();

                for (final double[] result : new double[][] { fromArray, fromIterator }) {
                    final double[] s = sorted(result);
                    assertTrue(s.length >= 12_345, "length " + s.length);

                    // s[0] == 0 also shows that the non-matching -1 was not retained
                    for (int i = 0; i < 12_345; i++) {
                        if (s[i] != i) {
                            fail("element " + i + " of the prefix is missing, threads=" + threads);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testIteratorStream_dropWhileDropsExactlyTheLeadingRun() {
        final double[] a = indexValues(10_000);
        a[7_000] = 1; // a matching element after the first non-matching one (index 5_000) is kept

        final double[] expected = sorted(DoubleStream.of(a).dropWhile(d -> d < 5_000).toArray());
        assertEquals(5_000, expected.length);

        for (final int threads : THREADS) {
            final DoubleStream stream = DoubleStream.of(DoubleIterator.of(a)).parallel(threads);
            assertTrue(stream instanceof ParallelIteratorDoubleStream);
            assertArrayEquals(expected, sorted(stream.dropWhile(d -> d < 5_000).toArray()));
        }
    }

    // Documented in the flatmap Javadoc of both classes: a null element of a mapped collection is emitted as 0.0d.
    @Test
    public void testFlatmap_nullCollectionElementIsZero() {
        final double[] a = indexValues(100);
        final double[] expected = sorted(DoubleStream.of(a).flatmap(d -> Arrays.asList(d, null)).toArray());

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final ParallelSettings ps = new ParallelSettings(4, strategy, null);
            assertArrayEquals(expected, sorted(DoubleStream.of(a).parallel(ps).flatmap(d -> Arrays.asList(d, null)).toArray()));
            assertArrayEquals(expected, sorted(DoubleStream.of(DoubleIterator.of(a)).parallel(ps).flatmap(d -> Arrays.asList(d, null)).toArray()));
        }

        // one 0.0 per null, plus the source element 0.0
        assertEquals(101, DoubleStream.of(a).parallel(4).flatmap(d -> Arrays.asList(d, null)).filter(d -> d == 0.0).count());
    }

    // An array partner of length 0 makes the zip run with no worker at all; the result is empty.
    @Test
    public void testArrayZipWith_emptyArrayPartner() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final ParallelSettings ps = new ParallelSettings(4, strategy, null);

            assertEquals(0, DoubleStream.of(indexValues(10)).parallel(ps).zipWith(DoubleStream.of(new double[0]), Double::sum).count());
            assertEquals(0,
                    DoubleStream.of(indexValues(10))
                            .parallel(ps)
                            .zipWith(DoubleStream.of(1, 2, 3), DoubleStream.of(new double[0]), (x, y, z) -> x + y + z)
                            .count());
            assertArrayEquals(new double[] { 1, 3 }, sorted(DoubleStream.of(0, 1, 2, 3).parallel(ps).zipWith(DoubleStream.of(1, 2), Double::sum).toArray()));
        }
    }
}
