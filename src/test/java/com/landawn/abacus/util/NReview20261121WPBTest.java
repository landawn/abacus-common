package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Comparator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class NReview20261121WPBTest extends TestBase {

    // The values quoted in the Javadoc of N.average(float...) / N.average(float[], int, int).
    @Test
    public void testAverageFloatJavadocValues() {
        assertEquals(0.2000000054637591d, N.average(0.1f, 0.2f, 0.3f));
        assertEquals(0.2000000054637591d, N.average(new float[] { 0.1f, 0.2f, 0.3f }, 0, 3));

        // Boxed Floats go through their decimal spelling: (0.1 + 0.2 + 0.3) / 3 = 0.6 / 3, which is not 0.2.
        assertEquals(0.19999999999999998d, N.averageDouble(new Float[] { 0.1f, 0.2f, 0.3f }));
        assertEquals(0.19999999999999998d, N.averageDouble(new Float[] { 0.1f, 0.2f, 0.3f }, 0, 3));
        assertEquals(0.19999999999999998d, N.averageDouble(Arrays.asList(0.1f, 0.2f, 0.3f)));
        assertEquals(0.19999999999999998d, N.averageDouble(Arrays.asList(0.1f, 0.2f, 0.3f), 0, 3));
    }

    // Natural-order top(n) of a primitive array returns the n largest values for n on both sides of the selection threshold (64).
    @Test
    public void testTopPrimitiveNaturalOrderAroundSelectionThreshold() {
        final int len = 1000;
        final int[] ints = new int[len];
        final long[] longs = new long[len];
        final double[] doubles = new double[len];

        for (int i = 0; i < len; i++) {
            final int value = (i * 7919) % len;
            ints[i] = value;
            longs[i] = value;
            doubles[i] = value;
        }

        for (final int n : new int[] { 1, 64, 65, 500, 999 }) {
            final int[] expected = new int[n];

            for (int i = 0; i < n; i++) {
                expected[i] = len - n + i;
            }

            final int[] topInts = N.top(ints, n);
            Arrays.sort(topInts);
            assertArrayEquals(expected, topInts);

            final long[] topLongs = N.top(longs, n);
            Arrays.sort(topLongs);
            assertArrayEquals(Arrays.stream(expected).asLongStream().toArray(), topLongs);

            final double[] topDoubles = N.top(doubles, n);
            Arrays.sort(topDoubles);
            assertArrayEquals(Arrays.stream(expected).asDoubleStream().toArray(), topDoubles);

            final int[] topByComparator = N.top(ints, n, Comparator.naturalOrder());
            Arrays.sort(topByComparator);
            assertArrayEquals(expected, topByComparator);
        }
    }
}
