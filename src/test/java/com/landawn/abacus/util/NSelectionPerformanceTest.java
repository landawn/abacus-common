package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;

class NSelectionPerformanceTest extends TestBase {

    @Test
    void narrowPrimitiveComparatorsKeepPriorityQueueIterationOrder() {
        final Random random = new Random(345612);
        final int length = 213;
        for (int shape = 0; shape < 5; shape++) {
            final char[] chars = new char[length + 4];
            final short[] shorts = new short[chars.length];
            final byte[] bytes = new byte[chars.length];
            for (int i = 0; i < chars.length; i++) {
                final int value = switch (shape) {
                    case 0 -> random.nextInt();
                    case 1 -> random.nextInt(5) - 2;
                    case 2 -> i - 100;
                    case 3 -> 100 - i;
                    default -> i % 2 == 0 ? Short.MIN_VALUE : Short.MAX_VALUE;
                };
                chars[i] = (char) value;
                shorts[i] = (short) value;
                bytes[i] = (byte) value;
            }
            bytes[2] = Byte.MIN_VALUE;
            bytes[3] = Byte.MAX_VALUE;
            chars[2] = Character.MIN_VALUE;
            chars[3] = Character.MAX_VALUE;

            for (final int n : new int[] { 1, 2, 63, 64, 65, 127, length - 1 }) {
                for (final Comparator<Character> order : NSelectionPerformanceTest.<Character> heapOrders()) {
                    assertEquals(heapOrder(length, n, order, i -> chars[i + 2]), N.toList(N.top(chars, 2, length + 2, n, order)));
                }
                for (final Comparator<Byte> order : NSelectionPerformanceTest.<Byte> heapOrders()) {
                    assertEquals(heapOrder(length, n, order, i -> bytes[i + 2]), N.toList(N.top(bytes, 2, length + 2, n, order)));
                }
                for (final Comparator<Short> order : NSelectionPerformanceTest.<Short> heapOrders()) {
                    assertEquals(heapOrder(length, n, order, i -> shorts[i + 2]), N.toList(N.top(shorts, 2, length + 2, n, order)));
                }
            }
        }
    }

    private static <T extends Comparable<? super T>> List<Comparator<T>> heapOrders() {
        return List.of(Comparator.<T> naturalOrder(), Comparators.<T> nullsLast(), Comparator.<T> reverseOrder(), Comparators.<T> reverseOrder(),
                Comparators.<T> nullsFirst(Comparator.reverseOrder()), Comparator.comparingInt(value -> value.hashCode() & 3));
    }

    private static <T> List<T> heapOrder(final int length, final int n, final Comparator<T> order, final IntFunction<T> valueAt) {
        final PriorityQueue<T> heap = new PriorityQueue<>(n, order);
        for (int i = 0; i < length; i++) {
            final T value = valueAt.apply(i);
            if (heap.size() < n) {
                heap.add(value);
            } else if (order.compare(heap.peek(), value) < 0) {
                heap.poll();
                heap.add(value);
            }
        }
        return new ArrayList<>(heap);
    }

    @Test
    void narrowPrimitiveRanksAndTopValuesMatchSortedRanges() {
        final Random random = new Random(23915);

        for (final int size : new int[] { 64, 65, 129, 1023, 1024, 1025, 2047, 2048, 2049, 4096, 8193 }) {
            for (int shape = 0; shape < 5; shape++) {
                final short[] shorts = new short[size + 4];
                final char[] chars = new char[size + 4];
                final byte[] bytes = new byte[size + 4];

                for (int i = 0; i < shorts.length; i++) {
                    final int value = switch (shape) {
                        case 0 -> random.nextInt();
                        case 1 -> random.nextInt(32) - 16;
                        case 2 -> (i & 1) == 0 ? Short.MIN_VALUE : Short.MAX_VALUE;
                        case 3 -> i == size + 1 ? Short.MAX_VALUE : -1;
                        default -> i == size + 1 ? 0 : 512;
                    };
                    shorts[i] = (short) value;
                    chars[i] = (char) value;
                    bytes[i] = (byte) value;
                }

                final short[] ss = Arrays.copyOfRange(shorts, 2, size + 2);
                final char[] cs = Arrays.copyOfRange(chars, 2, size + 2);
                final byte[] bs = Arrays.copyOfRange(bytes, 2, size + 2);
                Arrays.sort(ss);
                Arrays.sort(cs);
                Arrays.sort(bs);

                final int lower = (size - 1) / 2;
                final int upper = size / 2;
                assertEquals((ss[lower] + ss[upper]) / 2d, N.median(shorts, 2, size + 2));
                assertEquals((bs[lower] + bs[upper]) / 2d, N.median(bytes, 2, size + 2));
                assertEquals(ss[lower], N.lowerMedian(shorts, 2, size + 2));
                assertEquals(cs[lower], N.lowerMedian(chars, 2, size + 2));
                assertEquals(bs[lower], N.lowerMedian(bytes, 2, size + 2));

                for (final int k : new int[] { 1, 64, Math.min(size, 65), size / 2, size - 1 }) {
                    assertEquals(ss[size - k], N.kthLargest(shorts, 2, size + 2, k));
                    assertEquals(cs[size - k], N.kthLargest(chars, 2, size + 2, k));
                    assertEquals(bs[size - k], N.kthLargest(bytes, 2, size + 2, k));

                    final short[] topShorts = N.top(shorts, 2, size + 2, k);
                    final char[] topChars = N.top(chars, 2, size + 2, k);
                    final byte[] topBytes = N.top(bytes, 2, size + 2, k);
                    Arrays.sort(topShorts);
                    Arrays.sort(topChars);
                    Arrays.sort(topBytes);
                    assertArrayEquals(Arrays.copyOfRange(ss, size - k, size), topShorts);
                    assertArrayEquals(Arrays.copyOfRange(cs, size - k, size), topChars);
                    assertArrayEquals(Arrays.copyOfRange(bs, size - k, size), topBytes);
                }
            }
        }
    }

    @Test
    void selectedRanksAndReportedSortedRunsMatchFullSort() {
        final Random random = new Random(71293);
        for (final int size : new int[] { 1, 2, 3, 4, 15, 16, 17, 31, 32, 33, 127, 128, 129, 1023, 1024, 8192 }) {
            for (int shape = 0; shape < 7; shape++) {
                final int[] input = data(random, size, shape);
                for (final int target : new int[] { 0, size / 16, size / 8, size / 2, size - 1 - size / 8, size - 1 }) {
                    checkSelection(input, target);
                }
            }
        }
    }

    @Test
    void everyRankOfSmallRandomArraysMatchesFullSort() {
        final Random random = new Random(18412);
        for (int size = 1; size <= 80; size++) {
            final int[] input = data(random, size, size % 7);
            for (int target = 0; target < size; target++) {
                checkSelection(input, target);
            }
        }
    }

    private static void checkSelection(final int[] source, final int target) {
        final int[] ints = source.clone();
        final int[] expectedInts = source.clone();
        final long[] longs = Arrays.stream(source).mapToLong(value -> (long) value * Integer.MAX_VALUE).toArray();
        final long[] expectedLongs = longs.clone();
        final float[] floats = new float[source.length];
        final double[] doubles = new double[source.length];
        for (int i = 0; i < source.length; i++) {
            floats[i] = source[i] / 3f;
            doubles[i] = source[i] / 3d;
        }
        final float[] expectedFloats = floats.clone();
        final double[] expectedDoubles = doubles.clone();
        Arrays.sort(expectedInts);
        Arrays.sort(expectedLongs);
        Arrays.sort(expectedFloats);
        Arrays.sort(expectedDoubles);

        final int intFrom = N.selectInPlace(ints, target);
        final int longFrom = N.selectInPlace(longs, target);
        final int floatFrom = N.selectInPlace(floats, target);
        final int doubleFrom = N.selectInPlace(doubles, target);
        for (final int from : new int[] { intFrom, longFrom, floatFrom, doubleFrom }) {
            assertTrue(from >= 0 && from <= target);
        }
        for (int i = intFrom; i <= target; i++) {
            assertEquals(expectedInts[i], ints[i]);
        }
        for (int i = longFrom; i <= target; i++) {
            assertEquals(expectedLongs[i], longs[i]);
        }
        for (int i = floatFrom; i <= target; i++) {
            assertEquals(expectedFloats[i], floats[i]);
        }
        for (int i = doubleFrom; i <= target; i++) {
            assertEquals(expectedDoubles[i], doubles[i]);
        }
        for (int i = 0; i < source.length; i++) {
            assertTrue(i < target ? ints[i] <= ints[target] : ints[i] >= ints[target]);
            assertTrue(i < target ? longs[i] <= longs[target] : longs[i] >= longs[target]);
            assertTrue(i < target ? Float.compare(floats[i], floats[target]) <= 0 : Float.compare(floats[i], floats[target]) >= 0);
            assertTrue(i < target ? Double.compare(doubles[i], doubles[target]) <= 0 : Double.compare(doubles[i], doubles[target]) >= 0);
        }
        Arrays.sort(ints);
        Arrays.sort(longs);
        Arrays.sort(floats);
        Arrays.sort(doubles);
        assertArrayEquals(expectedInts, ints);
        assertArrayEquals(expectedLongs, longs);
        assertArrayEquals(expectedFloats, floats);
        assertArrayEquals(expectedDoubles, doubles);
    }

    @Test
    void publicCallersPreserveRangeAndMatchSortedResults() {
        final Random random = new Random(942);
        for (final int size : new int[] { 4, 16, 17, 130, 1024, 1025, 8192 }) {
            for (int shape = 0; shape < 7; shape++) {
                final int[] ints = data(random, size + 2, shape);
                final int[] original = ints.clone();
                final long[] longs = Arrays.stream(ints).mapToLong(value -> value).toArray();
                final float[] floats = new float[ints.length];
                final double[] doubles = new double[ints.length];
                for (int i = 0; i < ints.length; i++) {
                    floats[i] = ints[i];
                    doubles[i] = ints[i];
                }
                final int[] sorted = Arrays.copyOfRange(ints, 1, size + 1);
                Arrays.sort(sorted);
                final int lower = sorted[(size - 1) / 2];
                final int upper = sorted[size / 2];
                assertEquals(lower / 2d + upper / 2d, N.median(ints, 1, size + 1));
                assertEquals(lower / 2d + upper / 2d, N.median(longs, 1, size + 1));
                assertEquals(N.median((float) lower, (float) upper), N.median(floats, 1, size + 1));
                assertEquals(lower / 2d + upper / 2d, N.median(doubles, 1, size + 1));
                assertEquals(lower, Median.of(ints, 1, size + 1).left());
                assertEquals((long) lower, Median.of(longs, 1, size + 1).left());
                assertEquals((float) lower, Median.of(floats, 1, size + 1).left());
                assertEquals((double) lower, Median.of(doubles, 1, size + 1).left());
                if (size % 2 == 0) {
                    assertEquals(upper, Median.of(ints, 1, size + 1).right().get());
                    assertEquals((long) upper, Median.of(longs, 1, size + 1).right().get());
                    assertEquals((float) upper, Median.of(floats, 1, size + 1).right().get());
                    assertEquals((double) upper, Median.of(doubles, 1, size + 1).right().get());
                }
                for (final int k : new int[] { 1, Math.min(65, size), Math.max(1, size / 10), size / 2, size - 1, size }) {
                    assertEquals(sorted[size - k], N.kthLargest(ints, 1, size + 1, k));
                    assertEquals((long) sorted[size - k], N.kthLargest(longs, 1, size + 1, k));
                    assertEquals((float) sorted[size - k], N.kthLargest(floats, 1, size + 1, k));
                    assertEquals((double) sorted[size - k], N.kthLargest(doubles, 1, size + 1, k));
                    final int[] topInts = N.top(ints, 1, size + 1, k);
                    final long[] topLongs = N.top(longs, 1, size + 1, k);
                    final float[] topFloats = N.top(floats, 1, size + 1, k);
                    final double[] topDoubles = N.top(doubles, 1, size + 1, k);
                    Arrays.sort(topInts);
                    Arrays.sort(topLongs);
                    Arrays.sort(topFloats);
                    Arrays.sort(topDoubles);
                    assertEquals(k, topInts.length);
                    assertEquals(k, topLongs.length);
                    assertEquals(k, topFloats.length);
                    assertEquals(k, topDoubles.length);
                    for (int i = 0; i < k; i++) {
                        assertEquals(sorted[size - k + i], topInts[i]);
                        assertEquals((long) sorted[size - k + i], topLongs[i]);
                        assertEquals((float) sorted[size - k + i], topFloats[i]);
                        assertEquals((double) sorted[size - k + i], topDoubles[i]);
                    }
                }
                assertArrayEquals(original, ints);
                for (int i = 0; i < ints.length; i++) {
                    assertEquals((long) original[i], longs[i]);
                    assertEquals((float) original[i], floats[i]);
                    assertEquals((double) original[i], doubles[i]);
                }
            }
        }
    }

    @Test
    void floatingPointRanksMatchSortedBitsAcrossZeroAndNanBoundaries() {
        for (final int size : new int[] { 63, 64, 65, 1024, 1025, 8192 }) {
            for (int shape = 0; shape < 6; shape++) {
                final double[] doubles = new double[size + 2];
                final float[] floats = new float[size + 2];
                doubles[0] = floats[0] = -1;
                doubles[size + 1] = floats[size + 1] = 1;

                for (int i = 0; i < size; i++) {
                    final double value = switch (shape) {
                        case 0 -> (i & 1) == 0 ? -0.0 : 0.0;
                        case 1 -> i == 0 ? Double.NaN : (i & 1) == 0 ? Double.POSITIVE_INFINITY : -0.0;
                        case 2 -> i % 3 == 0 ? Double.NaN : i % 7 - 3;
                        case 3 -> (i & 1) == 0 ? Double.NaN : -i;
                        case 4 -> i == size / 2 ? -0.0 : i - size / 2;
                        default -> i < size / 4 ? Double.NaN : size / 2 - i;
                    };

                    // Distinct NaNs, including negative NaNs, compare as ties.
                    doubles[i + 1] = Double.isNaN(value) ? Double.longBitsToDouble(0xfff8000000000001L + i) : value;
                    floats[i + 1] = Double.isNaN(value) ? Float.intBitsToFloat(0xffc00001 + i) : (float) value;
                }

                final double[] sortedDoubles = Arrays.copyOfRange(doubles, 1, size + 1);
                final float[] sortedFloats = Arrays.copyOfRange(floats, 1, size + 1);
                Arrays.sort(sortedDoubles);
                Arrays.sort(sortedFloats);
                final int lo = (size - 1) / 2;
                final int hi = size / 2;
                final Pair<Double, OptionalDouble> pairD = Median.of(doubles, 1, size + 1);
                final Pair<Float, OptionalFloat> pairF = Median.of(floats, 1, size + 1);
                assertEquals(Double.doubleToRawLongBits(sortedDoubles[lo]), Double.doubleToRawLongBits(pairD.left()));
                assertEquals(Float.floatToRawIntBits(sortedFloats[lo]), Float.floatToRawIntBits(pairF.left()));
                assertEquals(lo != hi, pairD.right().isPresent());
                assertEquals(lo != hi, pairF.right().isPresent());

                if (lo != hi) {
                    assertEquals(Double.doubleToRawLongBits(sortedDoubles[hi]), Double.doubleToRawLongBits(pairD.right().get()));
                    assertEquals(Float.floatToRawIntBits(sortedFloats[hi]), Float.floatToRawIntBits(pairF.right().get()));
                }

                assertEquals(Double.doubleToRawLongBits(sortedDoubles[lo]), Double.doubleToRawLongBits(N.lowerMedian(doubles, 1, size + 1)));
                assertEquals(Float.floatToRawIntBits(sortedFloats[lo]), Float.floatToRawIntBits(N.lowerMedian(floats, 1, size + 1)));
                assertEquals(sortedDoubles[lo] / 2 + sortedDoubles[hi] / 2, N.median(doubles, 1, size + 1));
                assertEquals(sortedFloats[lo] / 2d + sortedFloats[hi] / 2d, N.median(floats, 1, size + 1));

                if (size >= 1024) {
                    for (final int k : new int[] { size / 4, size / 2, 3 * size / 4 }) {
                        assertEquals(Double.doubleToRawLongBits(sortedDoubles[size - k]), Double.doubleToRawLongBits(N.kthLargest(doubles, 1, size + 1, k)));
                        assertEquals(Float.floatToRawIntBits(sortedFloats[size - k]), Float.floatToRawIntBits(N.kthLargest(floats, 1, size + 1, k)));
                    }
                }
            }
        }
    }

    @Test
    void floatingPointFallbackPreservesRawNanPayloadsAndSignedZeros() {
        final double[] doubles = { Double.longBitsToDouble(0x7ff8000000000001L), 0d, -0d, Double.NEGATIVE_INFINITY, 3d,
                Double.longBitsToDouble(0xfff8000000000002L), Double.POSITIVE_INFINITY, -1d };
        final float[] floats = { Float.intBitsToFloat(0x7fc00001), 0f, -0f, Float.NEGATIVE_INFINITY, 3f, Float.intBitsToFloat(0xffc00002),
                Float.POSITIVE_INFINITY, -1f };
        final double[] sortedDoubles = doubles.clone();
        final float[] sortedFloats = floats.clone();
        Arrays.sort(sortedDoubles);
        Arrays.sort(sortedFloats);
        for (int target = 0; target < doubles.length; target++) {
            final double[] actualDoubles = doubles.clone();
            final float[] actualFloats = floats.clone();
            assertEquals(0, N.selectInPlace(actualDoubles, target));
            assertEquals(0, N.selectInPlace(actualFloats, target));
            for (int i = 0; i < doubles.length; i++) {
                assertEquals(Double.doubleToRawLongBits(sortedDoubles[i]), Double.doubleToRawLongBits(actualDoubles[i]));
                assertEquals(Float.floatToRawIntBits(sortedFloats[i]), Float.floatToRawIntBits(actualFloats[i]));
            }
        }
    }

    @Test
    void genericSelectInPlaceAcrossThresholdsAndShapes() {
        final Random random = new Random(20261209L);
        final Comparator<Integer> nat = Comparator.naturalOrder();

        for (final int size : new int[] { 1, 2, 3, 4, 5, 16, 17, 127, 128, 129, 299, 300, 301, 600, 601, 1024, 4096 }) {
            for (int shape = 0; shape < 8; shape++) {
                final Integer[] base = new Integer[size];

                if (shape == 7) {
                    // Leading ties followed by descending tail
                    for (int i = 0; i < size; i++) {
                        base[i] = i < 3 ? size : size - i;
                    }
                } else {
                    final int[] raw = data(random, size, shape);

                    for (int i = 0; i < size; i++) {
                        base[i] = raw[i];
                    }
                }

                final Integer[] expected = base.clone();
                Arrays.sort(expected, nat);

                for (final int target : new int[] { 0, size / 10, size / 2, size - 1 - size / 10, size - 1 }) {
                    final Integer[] actual = base.clone();
                    N.selectInPlace(actual, target, nat);
                    assertEquals(expected[target], actual[target]);

                    for (int i = 0; i < size; i++) {
                        assertTrue(i < target ? nat.compare(actual[i], actual[target]) <= 0 : nat.compare(actual[i], actual[target]) >= 0);
                    }

                    Arrays.sort(actual, nat);
                    assertArrayEquals(expected, actual);
                }
            }
        }

        // Null-aware comparators
        final Integer[] withNulls = new Integer[800];

        for (int i = 0; i < withNulls.length; i++) {
            withNulls[i] = i % 9 == 0 ? null : random.nextInt(50);
        }

        for (final Comparator<Integer> cmp : List.of(Comparators.<Integer> nullsFirst(), Comparators.<Integer> nullsLast())) {
            final Integer[] expected = withNulls.clone();
            Arrays.sort(expected, cmp);

            for (final int target : new int[] { 0, 50, 400, 750, 799 }) {
                final Integer[] actual = withNulls.clone();
                N.selectInPlace(actual, target, cmp);
                assertEquals(expected[target], actual[target]);
            }
        }

        // Broken comparators across Bitmask64 and Floyd-Rivest thresholds must never overrun or hang
        final Comparator<Integer> neverZero = (x, y) -> x <= y ? -1 : 1;
        final Comparator<Integer> alwaysPos = (x, y) -> 1;

        for (final int size : new int[] { 128, 256, 650 }) {
            final Integer[] a = new Integer[size];

            for (int i = 0; i < size; i++) {
                a[i] = random.nextInt(7);
            }

            for (final Comparator<Integer> cmp : List.of(neverZero, alwaysPos)) {
                try {
                    N.selectInPlace(a.clone(), size / 2, cmp);
                } catch (final IllegalArgumentException ignored) {
                    // Arrays.sort fallback may reject broken comparator contract
                }
            }
        }
    }

    @Test
    void exactLongMeanMatchesBigDecimalAcrossBoundaries() {
        final long[] critical = { Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MIN_VALUE + 511, Long.MIN_VALUE + 512, Long.MIN_VALUE + 513, Long.MIN_VALUE + 1024,
                -(1L << 62) - 1025, -(1L << 62) - 513, -(1L << 62) - 512, -(1L << 62) - 511, -(1L << 62) - 1, -(1L << 62), -(1L << 62) + 1, -(1L << 53) - 2,
                -(1L << 53) - 1, -(1L << 53), -(1L << 53) + 1, -3L, -2L, -1L, 0L, 1L, 2L, 3L, (1L << 53) - 1, (1L << 53), (1L << 53) + 1, (1L << 53) + 2,
                (1L << 62) - 1, (1L << 62), (1L << 62) + 1, (1L << 62) + 511, (1L << 62) + 512, (1L << 62) + 513, (1L << 62) + 1025, Long.MAX_VALUE - 1024,
                Long.MAX_VALUE - 513, Long.MAX_VALUE - 512, Long.MAX_VALUE - 511, Long.MAX_VALUE - 1, Long.MAX_VALUE };

        for (final long a : critical) {
            for (final long b : critical) {
                final double expected = BigDecimal.valueOf(a).add(BigDecimal.valueOf(b)).divide(BigDecimal.valueOf(2)).doubleValue();
                final double actual = N.median(new long[] { a, b });
                assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual), "a=" + a + ", b=" + b);
            }
        }

        final Random random = new Random(991122L);

        for (int i = 0; i < 10_000; i++) {
            final long a = random.nextLong();
            final long b = random.nextLong();
            final double expected = BigDecimal.valueOf(a).add(BigDecimal.valueOf(b)).divide(BigDecimal.valueOf(2)).doubleValue();
            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(N.median(new long[] { a, b })));
            // Also verify 4-element median path
            final long[] four = { Long.MIN_VALUE, a, b, Long.MAX_VALUE };
            final long[] sorted = four.clone();
            Arrays.sort(sorted);
            final double exp4 = BigDecimal.valueOf(sorted[1]).add(BigDecimal.valueOf(sorted[2])).divide(BigDecimal.valueOf(2)).doubleValue();
            assertEquals(Double.doubleToRawLongBits(exp4), Double.doubleToRawLongBits(N.median(four)));
        }
    }

    @Test
    void smallFixedNetworksCoverAllPermutationsOf4And5() {
        for (final int[] base4 : new int[][] { { 1, 2, 3, 4 }, { 1, 2, 2, 4 }, { 2, 2, 2, 2 } }) {
            verifyAllPermutations(base4, 0);
        }

        for (final int[] base5 : new int[][] { { 1, 2, 3, 4, 5 }, { 1, 2, 2, 3, 5 }, { 3, 3, 3, 3, 3 } }) {
            verifyAllPermutations(base5, 0);
        }

        // Floating-point len=4/5 with -0.0 and distinct NaN payloads must match Arrays.sort bit-for-bit
        final double nan1 = Double.longBitsToDouble(0x7ff8000000000011L);
        final double nan2 = Double.longBitsToDouble(0x7ff8000000000022L);
        final double[] d4 = { nan1, 0.0, -0.0, nan2 };
        final double[] d4s = d4.clone();
        Arrays.sort(d4s);
        final Pair<Double, OptionalDouble> m4 = Median.of(d4);
        assertEquals(Double.doubleToRawLongBits(d4s[1]), Double.doubleToRawLongBits(m4.left()));
        assertEquals(Double.doubleToRawLongBits(d4s[2]), Double.doubleToRawLongBits(m4.right().get()));
        assertEquals(Double.doubleToRawLongBits(d4s[1]), Double.doubleToRawLongBits(N.lowerMedian(d4)));

        final float fnan1 = Float.intBitsToFloat(0x7fc00011);
        final float fnan2 = Float.intBitsToFloat(0x7fc00022);
        final float[] f5 = { fnan1, 0.0f, -0.0f, fnan2, -1.0f };
        final float[] f5s = f5.clone();
        Arrays.sort(f5s);
        final Pair<Float, OptionalFloat> m5 = Median.of(f5);
        assertEquals(Float.floatToRawIntBits(f5s[2]), Float.floatToRawIntBits(m5.left()));
        assertTrue(m5.right().isEmpty());
        assertEquals(Float.floatToRawIntBits(f5s[2]), Float.floatToRawIntBits(N.lowerMedian(f5)));
    }

    private static void verifyAllPermutations(final int[] a, final int idx) {
        if (idx == a.length) {
            final int[] sorted = a.clone();
            Arrays.sort(sorted);
            final int n = a.length;
            final int lower = sorted[(n - 1) / 2];
            final int upper = sorted[n / 2];

            assertEquals(lower / 2.0 + upper / 2.0, N.median(a));
            assertEquals(lower, N.lowerMedian(a));
            final Pair<Integer, OptionalInt> mp = Median.of(a);
            assertEquals(lower, mp.left());
            assertEquals(n % 2 == 0, mp.right().isPresent());

            if (n % 2 == 0) {
                assertEquals(upper, mp.right().get());
            }

            final long[] la = new long[n];
            final float[] fa = new float[n];
            final double[] da = new double[n];
            final Integer[] oa = new Integer[n];

            for (int i = 0; i < n; i++) {
                la[i] = a[i];
                fa[i] = a[i];
                da[i] = a[i];
                oa[i] = a[i];
            }

            assertEquals(lower / 2.0 + upper / 2.0, N.median(la));
            assertEquals((float) (lower + upper) / 2f, N.median(fa));
            assertEquals(lower / 2.0 + upper / 2.0, N.median(da));
            assertEquals((long) lower, N.lowerMedian(la));
            assertEquals((float) lower, N.lowerMedian(fa));
            assertEquals((double) lower, N.lowerMedian(da));
            assertEquals(Integer.valueOf(lower), N.lowerMedian(oa));
            assertEquals(Integer.valueOf(lower), N.lowerMedian(Arrays.asList(oa)));
            assertEquals(Integer.valueOf(lower), N.lowerMedian(new LinkedList<>(Arrays.asList(oa))));

            final Pair<Long, OptionalLong> ml = Median.of(la);
            final Pair<Float, OptionalFloat> mf = Median.of(fa);
            final Pair<Double, OptionalDouble> md = Median.of(da);
            assertEquals((long) lower, ml.left());
            assertEquals((float) lower, mf.left());
            assertEquals((double) lower, md.left());

            if (n % 2 == 0) {
                assertEquals((long) upper, ml.right().get());
                assertEquals((float) upper, mf.right().get());
                assertEquals((double) upper, md.right().get());
            }

            return;
        }

        for (int i = idx; i < a.length; i++) {
            final int t = a[idx];
            a[idx] = a[i];
            a[i] = t;
            verifyAllPermutations(a, idx + 1);
            a[i] = a[idx];
            a[idx] = t;
        }
    }

    @Test
    void kthLargestAndTopAcrossAllAdaptivePathsAndCollectionKinds() {
        final Random random = new Random(314159L);
        final int len = 2000;
        final int[] ks = { 1, 2, 3, 64, 65, 100, len / 16 - 1, len / 16, len / 16 + 1, len / 2, len - 100, len - 65, len - 64, len - 2, len - 1, len };

        for (int shape = 0; shape < 6; shape++) {
            final int[] ints = data(random, len, shape);
            final long[] longs = new long[len];
            final float[] floats = new float[len];
            final double[] doubles = new double[len];
            final Integer[] objs = new Integer[len];

            for (int i = 0; i < len; i++) {
                longs[i] = ints[i] * 3L;
                floats[i] = ints[i] * 0.5f;
                doubles[i] = ints[i] * 0.5;
                objs[i] = ints[i];
            }

            final int[] sortedInts = ints.clone();
            Arrays.sort(sortedInts);
            final List<Integer> arrList = new ArrayList<>(Arrays.asList(objs));
            final List<Integer> linkedList = new LinkedList<>(arrList);
            final Comparator<Integer> nat = Comparator.naturalOrder();

            for (final int k : ks) {
                final int exp = sortedInts[len - k];
                assertEquals(exp, N.kthLargest(ints, k));
                assertEquals(exp * 3L, N.kthLargest(longs, k));
                assertEquals(exp * 0.5f, N.kthLargest(floats, k));
                assertEquals(exp * 0.5, N.kthLargest(doubles, k));
                assertEquals(Integer.valueOf(exp), N.kthLargest(objs, k, nat));
                assertEquals(Integer.valueOf(exp), N.kthLargest(arrList, k, nat));
                assertEquals(Integer.valueOf(exp), N.kthLargest(linkedList, k, nat));
                assertEquals(Integer.valueOf(exp), Iterables.kthLargest(arrList, k, nat).get());
                assertEquals(Integer.valueOf(exp), Iterables.kthLargest(linkedList, k, nat).get());

                final int[] topI = N.top(ints, k);
                final long[] topL = N.top(longs, k);
                final float[] topF = N.top(floats, k);
                final double[] topD = N.top(doubles, k);
                Arrays.sort(topI);
                Arrays.sort(topL);
                Arrays.sort(topF);
                Arrays.sort(topD);
                assertArrayEquals(Arrays.copyOfRange(sortedInts, len - k, len), topI);

                for (int i = 0; i < k; i++) {
                    assertEquals(sortedInts[len - k + i] * 3L, topL[i]);
                    assertEquals(sortedInts[len - k + i] * 0.5f, topF[i]);
                    assertEquals(sortedInts[len - k + i] * 0.5, topD[i]);
                }

                // All collection kinds must agree on exact list order for N.top
                final List<Integer> topArr = N.top(objs, k, nat);
                final List<Integer> topAl = N.top(arrList, k, nat);
                final List<Integer> topLl = N.top(linkedList, k, nat);
                assertEquals(topArr, topAl);
                assertEquals(topAl, topLl);
                final List<Integer> topSorted = new ArrayList<>(topAl);
                Collections.sort(topSorted);
                final List<Integer> expList = new ArrayList<>(k);

                for (int i = len - k; i < len; i++) {
                    expList.add(sortedInts[i]);
                }

                assertEquals(expList, topSorted);
            }

            assertEquals(Integer.valueOf(sortedInts[(len - 1) / 2]), Iterables.lowerMedian(arrList, nat).get());
            assertEquals(Integer.valueOf(sortedInts[(len - 1) / 2]), Iterables.lowerMedian(linkedList, nat).get());
        }

        // Exact PriorityQueue element-order parity for Comparator.naturalOrder() and Comparator.reverseOrder()
        final int[] smallInts = data(random, 200, 0);
        final double[] smallDoubles = new double[200];

        for (int i = 0; i < 200; i++) {
            smallDoubles[i] = i % 19 == 0 ? -0.0 : (i % 23 == 0 ? Double.NaN : smallInts[i] * 0.25);
        }

        for (final int n : new int[] { 1, 2, 10, 64, 100 }) {
            for (final Comparator<Integer> cmp : List.of(Comparator.<Integer> naturalOrder(), Comparators.<Integer> nullsLast(),
                    Comparator.<Integer> reverseOrder(), Comparators.<Integer> reverseOrder(), Comparators.<Integer> nullsFirst(Comparator.reverseOrder()))) {
                final PriorityQueue<Integer> pq = new PriorityQueue<>(n, cmp);

                for (final int v : smallInts) {
                    if (pq.size() >= n) {
                        if (cmp.compare(pq.peek(), v) < 0) {
                            pq.poll();
                            pq.add(v);
                        }
                    } else {
                        pq.offer(v);
                    }
                }

                final int[] expected = new int[n];
                int idx = 0;

                for (final int v : pq) {
                    expected[idx++] = v;
                }

                assertArrayEquals(expected, N.top(smallInts, n, cmp), "int n=" + n);
            }

            for (final Comparator<Double> cmp : List.of(Comparator.<Double> naturalOrder(), Comparator.<Double> reverseOrder())) {
                final PriorityQueue<Double> pq = new PriorityQueue<>(n, cmp);

                for (final double v : smallDoubles) {
                    if (pq.size() >= n) {
                        if (cmp.compare(pq.peek(), v) < 0) {
                            pq.poll();
                            pq.add(v);
                        }
                    } else {
                        pq.offer(v);
                    }
                }

                final double[] expected = new double[n];
                int idx = 0;

                for (final double v : pq) {
                    expected[idx++] = v;
                }

                final double[] actual = N.top(smallDoubles, n, cmp);
                assertEquals(expected.length, actual.length);

                for (int i = 0; i < expected.length; i++) {
                    assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]), "double n=" + n + " i=" + i);
                }
            }
        }

        // Distinct Collection (LinkedHashSet) agreement on large n (selectInPlace path)
        final List<Integer> distinctList = new ArrayList<>(500);

        for (int i = 0; i < 500; i++) {
            distinctList.add((i * 137) % 500);
        }

        final LinkedHashSet<Integer> distinctSet = new LinkedHashSet<>(distinctList);
        assertEquals(N.top(distinctList, 250, Comparator.naturalOrder()), N.top(distinctSet, 250, Comparator.naturalOrder()));
        assertEquals(N.kthLargest(distinctList, 250, Comparator.naturalOrder()), N.kthLargest(distinctSet, 250, Comparator.naturalOrder()));

        // NaN payload bit-exactness for kthLargest when heapSize > 64 and heapSize < len/16
        final double[] manyWithNans = new double[2000];

        for (int i = 0; i < 1900; i++) {
            manyWithNans[i] = random.nextDouble();
        }

        for (int i = 0; i < 100; i++) {
            manyWithNans[1900 + i] = Double.longBitsToDouble(0x7ff8000000000001L + i);
        }

        final double[] sortedNans = manyWithNans.clone();
        Arrays.sort(sortedNans);
        final double kthNan = N.kthLargest(manyWithNans, 80);
        assertEquals(Double.doubleToRawLongBits(sortedNans[2000 - 80]), Double.doubleToRawLongBits(kthNan));
    }

    @Test
    void memoryAllocationsStayBoundedOnOptimizedPaths() {
        final java.lang.management.ThreadMXBean rawBean = ManagementFactory.getThreadMXBean();

        if (!(rawBean instanceof com.sun.management.ThreadMXBean allocBean) || !allocBean.isThreadAllocatedMemorySupported()) {
            return;
        }

        allocBean.setThreadAllocatedMemoryEnabled(true);
        final long tid = Thread.currentThread().getId();

        final int[] int4 = { 9, 2, 7, 4 };
        final long[] long2 = { Long.MAX_VALUE - 5, Long.MAX_VALUE - 1 };
        final long[] long4 = { 900L, 200L, 700L, 400L };
        final int[] sorted4k = new int[4096];
        final int[] rev4k = new int[4096];
        final int[] rand10k = data(new Random(77L), 10_000, 0);
        final char[] chars = new char[rand10k.length];
        final byte[] bytes = new byte[rand10k.length];
        final short[] shorts = new short[rand10k.length];
        for (int i = 0; i < rand10k.length; i++) {
            chars[i] = (char) rand10k[i];
            bytes[i] = (byte) rand10k[i];
            shorts[i] = (short) rand10k[i];
        }

        for (int i = 0; i < sorted4k.length; i++) {
            sorted4k[i] = i;
            rev4k[i] = sorted4k.length - i;
        }

        // Warmup so JIT compiles paths and eliminates one-time class/constant init allocations
        double sink = 0;

        for (int i = 0; i < 500; i++) {
            sink += N.median(int4) + N.median(long2) + N.median(long4);
            sink += N.median(sorted4k) + N.median(rev4k) + N.lowerMedian(sorted4k);
            sink += N.kthLargest(sorted4k, 2048) + N.kthLargest(rand10k, 2);
            sink += N.kthLargest(rand10k, 100);
            sink += N.top(rand10k, 100)[0];
            sink += N.top(rand10k, 100, Comparator.naturalOrder())[0];
            sink += N.top(rand10k, 100, Comparator.reverseOrder())[0];
            sink += N.top(rand10k, 9900)[0];
            sink += narrowTop(chars, bytes, shorts);
        }

        // Zero-allocation paths
        long before = allocBean.getThreadAllocatedBytes(tid);

        for (int i = 0; i < 100; i++) {
            sink += N.median(int4) + N.median(long2) + N.median(long4);
            sink += N.median(sorted4k) + N.median(rev4k) + N.lowerMedian(sorted4k);
            sink += N.kthLargest(sorted4k, 2048) + N.kthLargest(rand10k, 2);
        }

        long perIter = (allocBean.getThreadAllocatedBytes(tid) - before) / 100;
        assertEquals(0L, perIter, "Expected zero allocation for small/sorted/k=2 fast paths");

        // O(k) allocation instead of O(n) copy for small k / n and boxing-free Comparator.naturalOrder/reverseOrder
        before = allocBean.getThreadAllocatedBytes(tid);

        for (int i = 0; i < 100; i++) {
            sink += N.kthLargest(rand10k, 100);
        }

        perIter = (allocBean.getThreadAllocatedBytes(tid) - before) / 100;
        assertTrue(perIter <= 2_048L, "Expected O(k) allocation for kthLargest(10k, 100), got " + perIter);

        before = allocBean.getThreadAllocatedBytes(tid);

        for (int i = 0; i < 100; i++) {
            sink += N.top(rand10k, 100)[0];
            sink += N.top(rand10k, 100, Comparator.naturalOrder())[0];
            sink += N.top(rand10k, 100, Comparator.reverseOrder())[0];
        }

        perIter = (allocBean.getThreadAllocatedBytes(tid) - before) / 100;
        assertTrue(perIter <= 4_096L, "Expected boxing-free O(n) allocation for top(10k, 100), got " + perIter);

        before = allocBean.getThreadAllocatedBytes(tid);

        for (int i = 0; i < 100; i++) {
            sink += narrowTop(chars, bytes, shorts);
        }

        perIter = (allocBean.getThreadAllocatedBytes(tid) - before) / 100;
        assertTrue(perIter <= 2_048L, "Expected six primitive result arrays without boxed heap storage, got " + perIter);

        // Drop-heap path allocates output (~39.6 KB) + tiny 100-int heap (~0.4 KB), not full copy + output (~80 KB)
        before = allocBean.getThreadAllocatedBytes(tid);

        for (int i = 0; i < 100; i++) {
            sink += N.top(rand10k, 9900)[0];
        }

        perIter = (allocBean.getThreadAllocatedBytes(tid) - before) / 100;
        assertTrue(perIter <= 44_000L, "Expected drop-heap allocation <= 44 KB for top(10k, 9900), got " + perIter);
        assertTrue(Double.isFinite(sink));
    }

    private static int narrowTop(final char[] chars, final byte[] bytes, final short[] shorts) {
        return N.top(chars, 100, Comparator.naturalOrder())[0] + N.top(chars, 100, Comparator.reverseOrder())[0]
                + N.top(bytes, 100, Comparator.naturalOrder())[0] + N.top(bytes, 100, Comparator.reverseOrder())[0]
                + N.top(shorts, 100, Comparator.naturalOrder())[0] + N.top(shorts, 100, Comparator.reverseOrder())[0];
    }

    private static int[] data(final Random random, final int size, final int shape) {
        final int[] result = new int[size];
        for (int i = 0; i < size; i++) {
            result[i] = switch (shape) {
                case 0 -> random.nextInt();
                case 1 -> random.nextInt(5);
                case 2 -> i;
                case 3 -> size - i;
                case 4 -> Math.min(i, size - i);
                case 5 -> 42;
                default -> i % 2 == 0 ? Integer.MIN_VALUE : Integer.MAX_VALUE;
            };
        }
        return result;
    }
}
