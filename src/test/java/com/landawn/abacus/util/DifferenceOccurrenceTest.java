package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DifferenceOccurrenceTest {

    @Test
    void unevenInputsRetainTheEarliestUnmatchedCopiesOnTheRight() {
        final Random random = new Random(21659);
        for (final int length : new int[] { 0, 1, 7, 8, 9, 16, 63, 64, 65, 256, 513 }) {
            final int[] a = random.ints(length, -7, 8).toArray();
            final int[] b = random.ints(257, -40, 41).toArray();
            verify(a, b);
            verify(b, a);
            verify(b, Arrays.copyOf(b, Math.min(length, b.length)));
        }
    }

    private static void verify(final int[] a, final int[] b) {
        final List<Integer> left = Arrays.stream(a).boxed().toList();
        final List<Integer> right = Arrays.stream(b).boxed().toList();
        final var boxed = Difference.of(left, right);
        check(left, right, boxed.common(), boxed.onlyOnLeft(), boxed.onlyOnRight());
        final var primitive = Difference.of(a, b);
        check(left, right, primitive.common().boxed(), primitive.onlyOnLeft().boxed(), primitive.onlyOnRight().boxed());
        final long[] longsA = Arrays.stream(a).mapToLong(i -> i * 0x123456789L).toArray();
        final long[] longsB = Arrays.stream(b).mapToLong(i -> i * 0x123456789L).toArray();
        final var longs = Difference.of(longsA, longsB);
        check(Arrays.stream(longsA).boxed().toList(), Arrays.stream(longsB).boxed().toList(), longs.common().boxed(), longs.onlyOnLeft().boxed(),
                longs.onlyOnRight().boxed());

        final BooleanList boolA = new BooleanList();
        final BooleanList boolB = new BooleanList();
        final CharList charA = new CharList();
        final CharList charB = new CharList();
        final ShortList shortA = new ShortList();
        final ShortList shortB = new ShortList();
        final ByteList byteA = new ByteList();
        final ByteList byteB = new ByteList();
        for (final int i : a) {
            boolA.add(i >= 1);
            charA.add((char) (i * 1000));
            shortA.add((short) (i * 997));
            byteA.add((byte) i);
        }
        for (final int i : b) {
            boolB.add(i >= 1);
            charB.add((char) (i * 1000));
            shortB.add((short) (i * 997));
            byteB.add((byte) i);
        }
        verify(boolA, boolB, Difference.of(boolA, boolB));
        verify(charA, charB, Difference.of(charA, charB));
        verify(shortA, shortB, Difference.of(shortA, shortB));
        verify(byteA, byteB, Difference.of(byteA, byteB));
    }

    private static <T, L extends PrimitiveList<T, ?, L>> void verify(final L a, final L b, final Difference<L, L> diff) {
        check(a.boxed(), b.boxed(), diff.common().boxed(), diff.onlyOnLeft().boxed(), diff.onlyOnRight().boxed());
    }

    private static <T> void check(final List<T> a, final List<T> b, final List<T> common, final List<T> left, final List<T> right) {
        final List<T> expectedCommon = new ArrayList<>();
        final List<T> expectedLeft = new ArrayList<>();
        final List<T> expectedRight = new ArrayList<>(b);

        for (final T value : a) {
            // Cancelling the last matching occurrence leaves the earliest representatives.
            final int index = expectedRight.lastIndexOf(value);
            if (index == -1) {
                expectedLeft.add(value);
            } else {
                expectedCommon.add(value);
                expectedRight.remove(index);
            }
        }
        assertEquals(expectedCommon, common);
        assertEquals(expectedLeft, left);
        assertEquals(expectedRight, right);
    }

    @Test
    void changingFromRepeatedToDistinctKeysRetainsTheCompleteRightPrefix() {
        final int[] left = IntStream.range(-51, 60).toArray();
        for (final int distinct : new int[] { 1, 7, 8, 63, 64, 65, 95, 96, 97, 256 }) {
            final int[] right = IntStream.range(0, 2048).map(i -> i < 1600 ? i % 3 - 1 : i % distinct - 38).toArray();
            verify(left, right);
        }
    }

    @Test
    void clusteredKeysKeepDuplicatesAndZerosWhenTheIndexChanges() {
        final int[] left = IntStream.range(0, 256).map(i -> i % 4 == 0 ? 0 : (i % 148) * 0x10000).toArray();
        for (final int cardinality : new int[] { 3, 64, 65, 128, 512 }) {
            final int[] right = IntStream.range(0, 2048).map(i -> i % 3 == 1 ? 0 : (i % cardinality) * 0x10000).toArray();
            verify(left, right);
            verify(right, left);
        }
    }

    @Test
    void denseRangesKeepFullWidthKeysAndIgnoreUnusedBackingSlots() {
        for (final long start : new long[] { Long.MIN_VALUE, -1L, (1L << 32) - 36, Long.MAX_VALUE - 511 }) {
            final long[] a = IntStream.range(0, 133).mapToLong(i -> start + (i % 89)).toArray();
            a[0] = start ^ (1L << 32);
            a[64] = start ^ Long.MIN_VALUE;
            a[128] = start - 1;
            final long[] b = IntStream.range(0, 514).mapToLong(i -> start + (i % 71)).toArray();
            b[513] = a[0];
            final LongList left = LongList.of(a);
            final LongList right = LongList.of(b, 513);
            verify(left, right, Difference.of(left, right));
            b[251] = Long.MIN_VALUE;
            b[252] = Long.MAX_VALUE;
            verify(left, right, Difference.of(left, right));
        }

        final int[] left = IntStream.range(0, 128).map(i -> Integer.MIN_VALUE + i).toArray();
        final int[] right = IntStream.range(0, 256).map(i -> Integer.MAX_VALUE - (i % 80)).toArray();
        right[254] = Integer.MIN_VALUE;
        final IntList a = IntList.of(left);
        final IntList b = IntList.of(right, 254);
        verify(a, b, Difference.of(a, b));
        verify(left, right);
    }

    @Test
    void orderedIntegerInputsKeepDuplicatesAndOnlyReadTheLiveRange() {
        for (final int size : new int[] { 127, 128, 129, 301 }) {
            final int[] x = IntStream.range(0, size + 8).map(i -> i / 2 - 30).toArray();
            final int[] y = IntStream.range(0, size + 21).map(i -> i / 3 - 12).toArray();
            x[0] = Integer.MIN_VALUE;
            y[size + 1] = Integer.MAX_VALUE;
            x[size] = y[size + 2] = Integer.MIN_VALUE;
            final IntList a = IntList.of(x, size);
            final IntList b = IntList.of(y, size + 2);
            final var result = Difference.of(a, b);
            verify(a, b, result);
            verify(b, a, Difference.of(b, a));
            x[size - 1] = Integer.MIN_VALUE;
            verify(a, b, Difference.of(a, b));

            final long[] times = IntStream.range(0, size + 2).mapToLong(i -> 1_730_000_000_000_000_000L + (i / 3) * 1_000_000_000L).toArray();
            times[0] = Long.MIN_VALUE;
            times[size] = Long.MAX_VALUE;
            times[size + 1] = -1;
            final LongList first = LongList.of(times, size + 1);
            final LongList second = LongList.of(times.clone(), size);
            second.set(0, times[1]);
            final var comparison = Difference.of(first, second);
            verify(first, second, comparison);
            final long original = comparison.common().get(0);
            first.set(1, 0);
            second.set(0, 0);
            assertEquals(original, comparison.common().get(0));
            verify(first, second, Difference.of(first, second));
        }
    }

    @Test
    void aCompactLeftRangeRetainsUntrackedKeysAndTheEarliestSurplusRightCopies() {
        final int[] left = IntStream.range(0, 256).map(i -> (i * 31) % 143 - 70).toArray();
        final int[] right = IntStream.range(0, 1600).map(i -> i < 80 ? (i + 1) * 10001 : i % 191 - 80).toArray();
        verify(left, right);
        for (final long origin : new long[] { Long.MIN_VALUE, 0L, Long.MAX_VALUE - 255 }) {
            final long[] longs = IntStream.range(0, 256).mapToLong(i -> origin + (i % 121)).toArray();
            final long[] others = IntStream.range(0, 1600).mapToLong(i -> origin + (i % 121) + (i % 3 == 0 ? 0L : 1L << 32)).toArray();
            final LongList a = LongList.of(longs);
            final LongList b = LongList.of(others);
            verify(a, b, Difference.of(a, b));
        }
    }

    @Test
    void sparseAndDenseDistributionsKeepOrderAcrossTheSamplingBoundary() {
        final int[] left = IntStream.range(-100, 2049).toArray();
        for (final int distinct : new int[] { 2, 127, 2048, 2049 }) {
            final int[] right = IntStream.range(0, 3200).map(i -> distinct == 2 ? (i & 1) * 2048 : i % distinct).toArray();
            final var diff = Difference.of(left, right);
            check(Arrays.stream(left).boxed().toList(), Arrays.stream(right).boxed().toList(), diff.common().boxed(), diff.onlyOnLeft().boxed(),
                    diff.onlyOnRight().boxed());
        }
    }

    @Test
    void comparingAPrimitiveArrayToItselfKeepsIndependentResultsAndNanPayloads() {
        final int[] a = { 0, 1, 2, 3, 4 };
        final var diff = Difference.of(a, a);
        a[2] = -1;
        diff.onlyOnLeft().add(123);
        assertEquals(IntList.of(0, 1, 2, 3, 4), diff.common());
        assertEquals(IntList.of(123), diff.onlyOnLeft());
        assertEquals(new IntList(), diff.onlyOnRight());
        final float[] f = { Float.intBitsToFloat(0x7fc00456), -0f };
        final var floats = Difference.of(f, f);
        Arrays.fill(f, 0f);
        assertEquals(0x7fc00456, Float.floatToRawIntBits(floats.common().get(0)));
        assertEquals(-0f, floats.common().get(1));
    }

    @Test
    void comparingAnArrayToItselfMakesAnIndependentMutableCopy() {
        final String[] values = IntStream.range(0, 256).mapToObj(i -> i % 3 == 1 ? null : String.valueOf(i)).toArray(String[]::new);
        final var result = Difference.of(values, values);
        assertEquals(Arrays.asList(values), result.common());
        assertSame(values[128], result.common().get(128));
        Arrays.fill(values, null);
        assertEquals("128", result.common().get(128));
        result.common().clear();
        result.onlyOnLeft().add("a");
        result.onlyOnRight().add("b");
        assertEquals(List.of("a"), result.onlyOnLeft());
        assertEquals(List.of("b"), result.onlyOnRight());
    }

    @Test
    void unboxingOnlyAffectsComparisonAndNeverReplacesAnObjectInTheResult() {
        final List<Integer> right = new ArrayList<>(IntStream.range(0, 1024).map(i -> i % 200 + 2000).boxed().toList());
        final Integer key = Integer.valueOf(2000);
        final List<Integer> repeated = new ArrayList<>(java.util.Collections.nCopies(128, key));
        final var dense = Difference.of(repeated, right);
        assertSame(key, dense.common().getFirst());
        assertSame(key, dense.onlyOnLeft().getFirst());
        assertSame(right.get(1), dense.onlyOnRight().getFirst());
        assertSame(right.get(201), dense.onlyOnRight().get(199));
        final var diff = Difference.of(List.of(key), right);
        assertSame(key, diff.common().getFirst());
        assertSame(right.getFirst(), diff.onlyOnRight().getFirst());
        assertSame(right.get(800), diff.onlyOnRight().get(800));
        assertSame(right.get(1001), diff.onlyOnRight().get(1000));
        final var self = Difference.of(right, right);
        right.clear();
        assertEquals(1024, self.common().size());
        assertEquals(1023, diff.onlyOnRight().size());
        self.common().add(1);
        self.onlyOnLeft().add(2);
        self.onlyOnRight().add(3);
        assertEquals(1025, self.common().size());
        assertEquals(List.of(2), self.onlyOnLeft());
        assertEquals(List.of(3), self.onlyOnRight());
    }

    @Test
    void skewedFloatingPointInputsKeepNanPayloadsWhenSwitchingTheIndexedSide() {
        final float nan = Float.intBitsToFloat(0x7fc00456);
        final double otherNan = Double.longBitsToDouble(0x7ff8000000000456L);
        final float[] floats = new float[1024];
        final double[] doubles = new double[1024];
        for (int i = 0; i < floats.length; i++) {
            floats[i] = i;
            doubles[i] = i;
        }
        floats[1] = nan;
        floats[1023] = Float.NaN;
        doubles[1] = otherNan;
        doubles[1023] = Double.NaN;
        final var f = Difference.of(new float[] { Float.NaN, -0f, 42f, 42f, 0f }, floats);
        final var d = Difference.of(new double[] { Double.NaN, -0d, 42d, 42d, 0d }, doubles);
        assertEquals(FloatList.of(Float.NaN, 42f, 0f), f.common());
        assertEquals(DoubleList.of(Double.NaN, 42d, 0d), d.common());
        assertEquals(FloatList.of(-0f, 42f), f.onlyOnLeft());
        assertEquals(DoubleList.of(-0d, 42d), d.onlyOnLeft());
        assertEquals(1021, f.onlyOnRight().size());
        assertEquals(1021, d.onlyOnRight().size());
        assertEquals(0x7fc00456, Float.floatToRawIntBits(f.onlyOnRight().get(0)));
        assertEquals(0x7ff8000000000456L, Double.doubleToRawLongBits(d.onlyOnRight().get(0)));
    }

    @Test
    void signedZeroAndNanPayloadsRetainTheirOriginalRepresentatives() {
        final float a = Float.intBitsToFloat(0x7fc00123);
        final float b = Float.intBitsToFloat(0x7fc00456);
        final float[] right = new float[1024];
        Arrays.fill(right, -0f);
        right[0] = b;
        right[1] = 0f;
        right[2] = a;
        final var floats = Difference.of(new float[] { a, -0f }, right);
        assertEquals(0x7fc00123, Float.floatToRawIntBits(floats.common().get(0)));
        assertEquals(0x7fc00456, Float.floatToRawIntBits(floats.onlyOnRight().get(0)));
        assertEquals(0f, floats.onlyOnRight().get(1));
        assertEquals(-0f, floats.onlyOnRight().get(2));
        final double x = Double.longBitsToDouble(0x7ff8000000000123L);
        final double y = Double.longBitsToDouble(0x7ff8000000000456L);
        final double[] values = new double[1024];
        values[0] = y;
        values[1] = -0d;
        values[2] = x;
        final var doubles = Difference.of(new double[] { x, 0d }, values);
        assertEquals(0x7ff8000000000123L, Double.doubleToRawLongBits(doubles.common().get(0)));
        assertEquals(0x7ff8000000000456L, Double.doubleToRawLongBits(doubles.onlyOnRight().get(0)));
        assertEquals(-0d, doubles.onlyOnRight().get(1));
        assertEquals(0d, doubles.onlyOnRight().get(2));
    }
}
