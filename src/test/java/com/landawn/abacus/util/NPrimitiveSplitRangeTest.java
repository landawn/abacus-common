package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class NPrimitiveSplitRangeTest extends TestBase {

    @Test
    void byteShortAndLongSlicesStayWithinTheRequestedRange() {
        assertSplitRange(N::split, new byte[] { 0, 1, 2, 3, 4, 5 }, new byte[] { 1, 2 }, new byte[] { 3, 4 }, new byte[] { 3 });
        assertSplitRange(N::split, new short[] { 0, 1, 2, 3, 4, 5 }, new short[] { 1, 2 }, new short[] { 3, 4 }, new short[] { 3 });
        assertSplitRange(N::split, new long[] { 0, 1, 2, 3, 4, 5 }, new long[] { 1, 2 }, new long[] { 3, 4 }, new long[] { 3 });
    }

    @Test
    void floatAndDoubleSlicesRetainSignedZeroAndNonFiniteValues() {
        assertSplitRange(N::split, new float[] { 9, -0.0f, Float.NaN, Float.NEGATIVE_INFINITY, 0.0f, 9 }, new float[] { -0.0f, Float.NaN },
                new float[] { Float.NEGATIVE_INFINITY, 0.0f }, new float[] { Float.NEGATIVE_INFINITY });
        assertSplitRange(N::split, new double[] { 9, -0.0, Double.NaN, Double.NEGATIVE_INFINITY, 0.0, 9 }, new double[] { -0.0, Double.NaN },
                new double[] { Double.NEGATIVE_INFINITY, 0.0 }, new double[] { Double.NEGATIVE_INFINITY });
    }

    private static <A> void assertSplitRange(final RangeSplitter<A> split, final A source, final A first, final A second, final A partial) {
        assertArrayEquals(new Object[] { first, second }, split.split(source, 1, 5, 2).toArray());
        assertArrayEquals(new Object[] { first, partial }, split.split(source, 1, 4, 2).toArray());

        final List<A> singleChunk = split.split(source, 0, 6, Integer.MAX_VALUE);
        assertArrayEquals(new Object[] { source }, singleChunk.toArray());
        assertNotSame(source, singleChunk.getFirst());

        assertTrue(split.split(source, 6, 6, 2).isEmpty());
        assertTrue(split.split(null, 0, 0, 2).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> split.split(source, 2, 2, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> split.split(source, 1, 7, 2));
    }

    @FunctionalInterface
    private interface RangeSplitter<A> {
        List<A> split(A source, int fromIndex, int toIndex, int chunkSize);
    }
}
