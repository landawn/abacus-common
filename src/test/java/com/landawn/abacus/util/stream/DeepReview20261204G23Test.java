package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntList;

/**
 * Deep review 2026-12-04, group G23 (ArrayIntStream).
 */
public class DeepReview20261204G23Test extends TestBase {

    private static int[] sample(final int size) {
        final int[] a = new int[size];

        for (int i = 0; i < size; i++) {
            a[i] = i * 37 - 1000;
        }

        return a;
    }

    // asLongStream()/asFloatStream()/asDoubleStream().toArray() copy on locals now: same values for a sub-range, for
    // the empty range and after an advance of the widening iterator (skip on the widened stream).
    @Test
    public void testWideningToArrayOverRangesAndAfterAdvance() {
        final int[] a = sample(1000);

        for (final int[] range : new int[][] { { 0, 0 }, { 0, 1 }, { 3, 3 }, { 0, 1000 }, { 17, 983 }, { 999, 1000 } }) {
            final int from = range[0];
            final int to = range[1];

            for (final int skip : new int[] { 0, 1, 5, 2000 }) {
                final int start = Math.min(to, from + skip);
                final int len = to - start;
                final long[] expectedLong = new long[len];
                final float[] expectedFloat = new float[len];
                final double[] expectedDouble = new double[len];

                for (int i = 0; i < len; i++) {
                    expectedLong[i] = a[start + i];
                    expectedFloat[i] = a[start + i];
                    expectedDouble[i] = a[start + i];
                }

                assertArrayEquals(expectedLong, IntStream.of(a, from, to).asLongStream().skip(skip).toArray());
                assertArrayEquals(expectedFloat, IntStream.of(a, from, to).asFloatStream().skip(skip).toArray());
                assertArrayEquals(expectedDouble, IntStream.of(a, from, to).asDoubleStream().skip(skip).toArray());
                assertEquals(len, IntStream.of(a, from, to).asLongStream().skip(skip).toLongList().size());
                assertEquals(len, IntStream.of(a, from, to).asFloatStream().skip(skip).toFloatList().size());
                assertEquals(len, IntStream.of(a, from, to).asDoubleStream().skip(skip).toDoubleList().size());
            }
        }

        assertArrayEquals(new long[] { Integer.MIN_VALUE, -1, 0, Integer.MAX_VALUE },
                IntStream.of(Integer.MIN_VALUE, -1, 0, Integer.MAX_VALUE).asLongStream().toArray());
        assertArrayEquals(new float[] { 16777217f, Integer.MAX_VALUE }, IntStream.of(16777217, Integer.MAX_VALUE).asFloatStream().toArray());
    }

    // step(n).toArray() copies on locals now: every step over every range, also after an advance of the step iterator
    // and for steps beyond the int range.
    @Test
    public void testStepToArrayOverRangesAndAfterAdvance() {
        final int[] a = sample(100);

        for (int from = 0; from <= 100; from += 7) {
            for (int to = from; to <= 100; to += 11) {
                for (final long step : new long[] { 2, 3, 7, 50, 99, 100, 101, Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, Long.MAX_VALUE }) {
                    for (final int skip : new int[] { 0, 1, 2, 30 }) {
                        final int[] expected = expectedStep(a, from, to, step, skip);

                        assertArrayEquals(expected, IntStream.of(a, from, to).step(step).skip(skip).toArray(),
                                "from=" + from + " to=" + to + " step=" + step + " skip=" + skip);
                        assertEquals(expected.length, IntStream.of(a, from, to).step(step).skip(skip).toIntList().size());
                        assertEquals(expected.length, IntStream.of(a, from, to).step(step).skip(skip).count());
                    }
                }
            }
        }
    }

    private static int[] expectedStep(final int[] a, final int from, final int to, final long step, final int skip) {
        final IntList list = new IntList();

        for (long i = from; i < to; i += step) {
            list.add(a[(int) i]);

            if (step >= to - i) {
                break;
            }
        }

        final int s = Math.min(skip, list.size());
        return list.copy(s, list.size()).toArray();
    }
}
