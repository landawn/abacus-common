package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RankSelectionOptimizationTest {
    @Test
    void smallListMediansKeepStableTiesAndPresentNulls() {
        final String first = new String("a");
        final String second = new String("b");
        final Comparator<String> byLength = Comparator.nullsLast(Comparator.comparingInt(String::length));

        for (final List<String> values : List.of(List.of(first, second), Arrays.asList(first, second), new ArrayList<>(List.of(first, second)))) {
            final var pair = Median.of(values, byLength);
            assertSame(first, pair.left());
            assertSame(second, pair.right().get());
            assertSame(second, Median.of(values, 1, 2, (a, b) -> {
                throw new AssertionError("A singleton needs no comparison");
            }).left());
        }

        final List<String> padded = Arrays.asList("padding", first, second, null, "padding");
        final var odd = Median.of(padded, 1, 4, byLength);
        assertSame(second, odd.left());
        assertFalse(odd.right().isPresent());
        final var even = Median.of(padded, 2, 4, byLength);
        assertSame(second, even.left());
        assertEquals(u.Nullable.of(null), even.right());
    }

    @Test
    void tinyUnorderedMediansAgreeWithSortingForEveryInputWithTies() {
        for (final int length : new int[] { 4, 5 }) {
            for (int bits = 0; bits < (1 << (length * 2)); bits++) {
                final byte[] bytes = new byte[length];
                final short[] shorts = new short[length];
                final char[] chars = new char[length];
                final int[] sorted = new int[length];
                for (int i = 0; i < length; i++) {
                    final int value = bits >>> (2 * i) & 3;
                    bytes[i] = (byte) (value * 85 - 128);
                    shorts[i] = (short) (value * 21845 - 32768);
                    chars[i] = (char) (value * 21845);
                    sorted[i] = value;
                }
                Arrays.sort(sorted);
                final int lower = sorted[(length - 1) / 2];
                final int upper = sorted[length / 2];
                assertEquals(lower * 85 - 128, N.lowerMedian(bytes));
                assertEquals(lower * 21845 - 32768, N.lowerMedian(shorts));
                assertEquals(lower * 21845, N.lowerMedian(chars));
                assertEquals((lower + upper) * 42.5 - 128, N.median(bytes));
                assertEquals((lower + upper) * 10922.5 - 32768, N.median(shorts));
                assertEquals((char) (lower * 21845), Median.of(chars).left());
                if (length == 4) {
                    assertEquals((char) (upper * 21845), Median.of(chars).right().get());
                }
            }
        }
    }

    @Test
    void narrowTopMatchesSortingAcrossGroupingThresholdsAndPartialLastBuckets() {
        final Random random = new Random(604);
        for (final int length : new int[] { 1750, 1751, 2047, 2048, 4096, 8192, 8193 }) {
            for (final int width : new int[] { 258, 1024, 65536 }) {
                final char[] chars = new char[length + 2];
                final short[] shorts = new short[length + 2];
                for (int i = 1; i <= length; i++) {
                    final int key = i % 4 == 0 ? 128 : random.nextInt(width);
                    chars[i] = (char) key;
                    shorts[i] = (short) (key + Short.MIN_VALUE);
                }
                final char[] sortedChars = Arrays.copyOfRange(chars, 1, length + 1);
                final short[] sortedShorts = Arrays.copyOfRange(shorts, 1, length + 1);
                Arrays.sort(sortedChars);
                Arrays.sort(sortedShorts);
                for (final int n : new int[] { 65, 1023, 1024, 1025, length - 1 }) {
                    assertArrayEquals(Arrays.copyOfRange(sortedChars, length - n, length), N.top(chars, 1, length + 1, n));
                    assertArrayEquals(Arrays.copyOfRange(sortedShorts, length - n, length), N.top(shorts, 1, length + 1, n));
                }
            }
        }
    }

    @Test
    void orderedDistinctPreservesNanPayloadAndSignedZeroOrder() {
        final double nan = Double.longBitsToDouble(0x7ff8_0000_0000_0001L);
        final double[] doubles = N.distinct(new double[] { 4, nan, Double.NaN, 2, 2, +0.0, -0.0, -0.0, -2, 4 }, 1, 9);
        assertArrayEquals(new double[] { nan, 2, +0.0, -0.0, -2 }, doubles);
        assertEquals(Double.doubleToRawLongBits(nan), Double.doubleToRawLongBits(doubles[0]));
        final float first = Float.intBitsToFloat(0x7fc0_0001);
        final float[] floats = N.distinct(new float[] { -1, -0.0f, -0.0f, +0.0f, first, Float.NaN });
        assertArrayEquals(new float[] { -1, -0.0f, +0.0f, first }, floats);
        assertEquals(Float.floatToRawIntBits(first), Float.floatToRawIntBits(floats[3]));
        assertArrayEquals(new int[] { 4, 3, 2, 1 }, N.distinct(new int[] { 4, 4, 3, 3, 2, 1 }));
        assertArrayEquals(new long[] { Long.MIN_VALUE, 0, Long.MAX_VALUE }, N.distinct(new long[] { Long.MIN_VALUE, 0, 0, Long.MAX_VALUE }));
    }

    @Test
    void narrowPrimitiveRanksRespectDescendingSlicesAndBoundaryTies() {
        for (final int length : new int[] { 4, 5, 6, 63, 64, 65, 1023, 1024, 1025, 8192 }) {
            final byte[] bytes = new byte[length + 2];
            final short[] shorts = new short[length + 2];
            final char[] chars = new char[length + 2];

            for (int i = 1; i <= length; i++) {
                bytes[i] = (byte) (127 - 255 * (i - 1) / (length - 1));
                shorts[i] = (short) (32767 - 65535 * (i - 1) / (length - 1));
                chars[i] = (char) (65535 - 65535 * (i - 1) / (length - 1));
            }

            final byte[] beforeBytes = bytes.clone();
            final short[] beforeShorts = shorts.clone();
            final char[] beforeChars = chars.clone();
            final int lower = length / 2 + 1;
            final int upper = (length + 1) / 2;
            final int end = length + 1;

            assertEquals(bytes[lower], N.lowerMedian(bytes, 1, end));
            assertEquals(shorts[lower], N.lowerMedian(shorts, 1, end));
            assertEquals(chars[lower], N.lowerMedian(chars, 1, end));
            assertEquals((bytes[lower] + bytes[upper]) / 2d, N.median(bytes, 1, end));
            assertEquals((shorts[lower] + shorts[upper]) / 2d, N.median(shorts, 1, end));
            assertEquals(bytes[lower], Median.of(bytes, 1, end).left());
            assertEquals(shorts[lower], Median.of(shorts, 1, end).left());
            assertEquals(chars[lower], Median.of(chars, 1, end).left());

            if ((length & 1) == 0) {
                assertEquals(bytes[upper], Median.of(bytes, 1, end).right().get());
                assertEquals(shorts[upper], Median.of(shorts, 1, end).right().get());
                assertEquals(chars[upper], Median.of(chars, 1, end).right().get());
            }

            final int rank = length / 3 + 1;
            assertEquals(bytes[rank], N.kthLargest(bytes, 1, end, rank));
            assertEquals(shorts[rank], N.kthLargest(shorts, 1, end, rank));
            assertEquals(chars[rank], N.kthLargest(chars, 1, end, rank));
            if (length > 65) {
                final int n = Math.max(65, length / 2);
                final byte[] expectedBytes = Arrays.copyOfRange(bytes, 1, n + 1);
                final short[] expectedShorts = Arrays.copyOfRange(shorts, 1, n + 1);
                final char[] expectedChars = Arrays.copyOfRange(chars, 1, n + 1);
                Arrays.sort(expectedBytes);
                Arrays.sort(expectedShorts);
                Arrays.sort(expectedChars);
                assertArrayEquals(expectedBytes, N.top(bytes, 1, end, n));
                assertArrayEquals(expectedShorts, N.top(shorts, 1, end, n));
                assertArrayEquals(expectedChars, N.top(chars, 1, end, n));
            }
            assertArrayEquals(beforeBytes, bytes);
            assertArrayEquals(beforeShorts, shorts);
            assertArrayEquals(beforeChars, chars);
        }
    }
}
