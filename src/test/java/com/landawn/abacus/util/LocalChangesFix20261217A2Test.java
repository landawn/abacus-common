package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Pins the results of the primitive and {@code Integer} counting paths of {@link Difference}: the flat counter
 * tables (growth, hits, misses, exhausted keys, zero, and the move to the shared counter after long probe chains
 * during an add, a rehash or a removal), the skewed and dense paths, the sorted merge, and the prefix and
 * no-match shortcuts. Every result is checked against a plain multiset reference: common and left-only values
 * keep the left order, and the right-only values are the earliest surplus right occurrences.
 */
public class LocalChangesFix20261217A2Test extends TestBase {

    // ---------------------------------------------------------------- reference

    // Returns {common indexes into a, left-only indexes into a, right-only indexes into b}.
    private static int[][] expectedIndexes(final long[] keysA, final long[] keysB) {
        final Map<Long, Integer> counts = new HashMap<>();
        for (final long key : keysB) {
            counts.merge(key, 1, Integer::sum);
        }
        final IntList common = new IntList();
        final IntList left = new IntList();
        final IntList right = new IntList();
        for (int i = 0; i < keysA.length; i++) {
            final Integer count = counts.get(keysA[i]);
            if (count != null && count > 0) {
                counts.put(keysA[i], count - 1);
                common.add(i);
            } else {
                left.add(i);
            }
        }
        for (int j = 0; j < keysB.length; j++) {
            final Integer count = counts.get(keysB[j]);
            if (count != null && count > 0) {
                counts.put(keysB[j], count - 1);
                right.add(j);
            }
        }
        return new int[][] { common.toArray(), left.toArray(), right.toArray() };
    }

    private static long[] pick(final long[] raw, final int[] indexes) {
        final long[] result = new long[indexes.length];
        for (int i = 0; i < indexes.length; i++) {
            result[i] = raw[indexes[i]];
        }
        return result;
    }

    private static int[][] check(final long[] rawA, final long[] rawB, final long[] keysA, final long[] keysB, final long[] common, final long[] left,
            final long[] right) {
        final int[][] expected = expectedIndexes(keysA, keysB);
        assertArrayEquals(pick(rawA, expected[0]), common, "common");
        assertArrayEquals(pick(rawA, expected[1]), left, "onlyOnLeft");
        assertArrayEquals(pick(rawB, expected[2]), right, "onlyOnRight");
        return expected;
    }

    private static long[] raw(final int[] a) {
        return Arrays.stream(a).asLongStream().toArray();
    }

    private static long[] raw(final IntList a) {
        return raw(a.toArray());
    }

    private static long[] raw(final char[] a) {
        final long[] result = new long[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = a[i];
        }
        return result;
    }

    private static long[] raw(final short[] a) {
        final long[] result = new long[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = a[i];
        }
        return result;
    }

    private static long[] rawBits(final float[] a) {
        final long[] result = new long[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = Float.floatToRawIntBits(a[i]);
        }
        return result;
    }

    private static long[] keyBits(final float[] a) {
        final long[] result = new long[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = Float.floatToIntBits(a[i]);
        }
        return result;
    }

    private static long[] rawBits(final double[] a) {
        final long[] result = new long[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = Double.doubleToRawLongBits(a[i]);
        }
        return result;
    }

    private static long[] keyBits(final double[] a) {
        final long[] result = new long[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = Double.doubleToLongBits(a[i]);
        }
        return result;
    }

    private static int[][] checkInts(final int[] a, final int[] b) {
        final Difference<IntList, IntList> d = Difference.of(a, b);
        return check(raw(a), raw(b), raw(a), raw(b), raw(d.common()), raw(d.onlyOnLeft()), raw(d.onlyOnRight()));
    }

    private static int[][] checkLongs(final long[] a, final long[] b) {
        final Difference<LongList, LongList> d = Difference.of(a, b);
        return check(a, b, a, b, d.common().toArray(), d.onlyOnLeft().toArray(), d.onlyOnRight().toArray());
    }

    private static void checkChars(final char[] a, final char[] b) {
        final Difference<CharList, CharList> d = Difference.of(a, b);
        check(raw(a), raw(b), raw(a), raw(b), raw(d.common().toArray()), raw(d.onlyOnLeft().toArray()), raw(d.onlyOnRight().toArray()));
    }

    private static void checkShorts(final short[] a, final short[] b) {
        final Difference<ShortList, ShortList> d = Difference.of(a, b);
        check(raw(a), raw(b), raw(a), raw(b), raw(d.common().toArray()), raw(d.onlyOnLeft().toArray()), raw(d.onlyOnRight().toArray()));
    }

    private static int[][] checkFloats(final float[] a, final float[] b) {
        final Difference<FloatList, FloatList> d = Difference.of(a, b);
        return check(rawBits(a), rawBits(b), keyBits(a), keyBits(b), rawBits(d.common().toArray()), rawBits(d.onlyOnLeft().toArray()),
                rawBits(d.onlyOnRight().toArray()));
    }

    private static int[][] checkDoubles(final double[] a, final double[] b) {
        final Difference<DoubleList, DoubleList> d = Difference.of(a, b);
        return check(rawBits(a), rawBits(b), keyBits(a), keyBits(b), rawBits(d.common().toArray()), rawBits(d.onlyOnLeft().toArray()),
                rawBits(d.onlyOnRight().toArray()));
    }

    // Checks values and the identity of every returned element.
    private static int[][] checkIntegers(final List<Integer> a, final List<Integer> b) {
        final Difference<List<Integer>, List<Integer>> d = Difference.of(a, b);
        final long[] keysA = a.stream().mapToLong(Integer::longValue).toArray();
        final long[] keysB = b.stream().mapToLong(Integer::longValue).toArray();
        final int[][] expected = expectedIndexes(keysA, keysB);
        assertIdentical(a, expected[0], d.common());
        assertIdentical(a, expected[1], d.onlyOnLeft());
        assertIdentical(b, expected[2], d.onlyOnRight());
        return expected;
    }

    private static void assertIdentical(final List<Integer> source, final int[] indexes, final List<Integer> actual) {
        assertEquals(indexes.length, actual.size());
        for (int i = 0; i < indexes.length; i++) {
            assertSame(source.get(indexes[i]), actual.get(i));
        }
    }

    @SuppressWarnings({ "deprecation", "removal" })
    private static List<Integer> boxDistinct(final int[] values) {
        final List<Integer> result = new ArrayList<>(values.length);
        for (final int value : values) {
            result.add(new Integer(value));
        }
        return result;
    }

    // ---------------------------------------------------------------- colliding keys

    private static int inverse(final int odd) {
        int x = odd;
        for (int i = 0; i < 6; i++) {
            x *= 2 - odd * x;
        }
        return x;
    }

    private static long inverse(final long odd) {
        long x = odd;
        for (int i = 0; i < 7; i++) {
            x *= 2 - odd * x;
        }
        return x;
    }

    private static final int INT_INVERSE = inverse(0x9E3779B9);
    private static final long LONG_INVERSE = inverse(0x9E3779B97F4A7C15L);

    // Distinct nonzero int keys whose flat-table hash, h ^ (h >>> 16) with h = key * 0x9E3779B9,
    // is the same in the low 16 bits, so they share one probe chain in every table up to 65536 slots.
    private static int[] collidingInts(final Random random, final int count) {
        final int[] keys = new int[count];
        final java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int i = 0; i < count;) {
            final int high = random.nextInt() & 0xFFFF0000;
            final int h = high | ((high >>> 16) ^ 0x1234);
            final int key = h * INT_INVERSE;
            if (key != 0 && !Float.isNaN(Float.intBitsToFloat(key)) && seen.add(key)) {
                keys[i++] = key;
            }
        }
        return keys;
    }

    // Distinct nonzero long keys whose flat-table hash agrees in the low 16 bits.
    private static long[] collidingLongs(final Random random, final int count) {
        final long[] keys = new long[count];
        final java.util.Set<Long> seen = new java.util.HashSet<>();
        for (int i = 0; i < count;) {
            long h2 = random.nextLong() & ~0xFFFFL;
            h2 |= ((h2 >>> 16) ^ 0x4321) & 0xFFFF;
            final long key = (h2 ^ (h2 >>> 32)) * LONG_INVERSE;
            if (key != 0 && !Double.isNaN(Double.longBitsToDouble(key)) && seen.add(key)) {
                keys[i++] = key;
            }
        }
        return keys;
    }

    private static float[] floatsOf(final int[] bits) {
        final float[] result = new float[bits.length];
        for (int i = 0; i < bits.length; i++) {
            result[i] = Float.intBitsToFloat(bits[i]);
        }
        return result;
    }

    private static double[] doublesOf(final long[] bits) {
        final double[] result = new double[bits.length];
        for (int i = 0; i < bits.length; i++) {
            result[i] = Double.longBitsToDouble(bits[i]);
        }
        return result;
    }

    private static int[] concat(final int[]... parts) {
        final IntList result = new IntList();
        for (final int[] part : parts) {
            result.addAll(part);
        }
        return result.toArray();
    }

    private static long[] concat(final long[]... parts) {
        final LongList result = new LongList();
        for (final long[] part : parts) {
            result.addAll(part);
        }
        return result.toArray();
    }

    // ---------------------------------------------------------------- flat counter tables

    @Test
    public void testFlatTableGrowsAndCountsWideKeysWithDuplicatesAndZero() {
        final Random random = new Random(20261217);
        for (final int size : new int[] { 9, 64, 65, 130, 1000, 3000 }) {
            final int[] b = random.ints(size, 0, 1 << 24).toArray();
            final int[] a = random.ints(size, 0, 1 << 24).toArray();
            for (int i = 0; i < size / 3; i++) {
                a[random.nextInt(size)] = b[random.nextInt(size)];
            }
            // Repeated values exhaust their right count; zero uses its own counter.
            for (int i = 0; i < size / 10; i++) {
                a[random.nextInt(size)] = b[0];
                a[random.nextInt(size)] = 0;
                b[random.nextInt(size)] = 0;
            }
            checkInts(a, b);
            checkInts(b, a);
            checkLongs(Arrays.stream(a).mapToLong(v -> v * 0x9E3779B97F4AL).toArray(), Arrays.stream(b).mapToLong(v -> v * 0x9E3779B97F4AL).toArray());
            checkFloats(floatsOf(a), floatsOf(b));
            checkDoubles(Arrays.stream(a).asDoubleStream().toArray(), Arrays.stream(b).asDoubleStream().toArray());
            checkIntegers(boxDistinct(a), boxDistinct(b));
        }
    }

    @Test
    public void testFlatTableSmallInputsKeepExactResults() {
        // a = {5, 0, 7, 5, 9, 0, 3, 5, 8}, b = {0, 5, 11, 5, 3, 12, 13, 14, 15, 16}
        final int[] a = { 5, 0, 7, 5, 9, 0, 3, 5, 8 };
        final int[] b = { 0, 5, 11, 5, 3, 12, 13, 14, 15, 16 };
        final Difference<IntList, IntList> d = Difference.of(a, b);
        assertEquals(IntList.of(5, 0, 5, 3), d.common());
        assertEquals(IntList.of(7, 9, 0, 5, 8), d.onlyOnLeft());
        assertEquals(IntList.of(11, 12, 13, 14, 15, 16), d.onlyOnRight());
        checkInts(a, b);
        checkInts(b, a);
    }

    @Test
    public void testWideCharAndShortInputsUseTheFlatTable() {
        final Random random = new Random(7);
        for (final int[] sizes : new int[][] { { 1000, 1000 }, { 1000, 300 }, { 10000, 100 }, { 70, 300 }, { 100, 10000 }, { 300, 300 } }) {
            final char[] a = new char[sizes[0]];
            final char[] b = new char[sizes[1]];
            for (int i = 0; i < a.length; i++) {
                a[i] = (char) random.nextInt(60000);
            }
            for (int i = 0; i < b.length; i++) {
                b[i] = (char) random.nextInt(60000);
            }
            for (int i = 0; i < Math.min(a.length, b.length) / 3; i++) {
                b[random.nextInt(b.length)] = a[random.nextInt(a.length)];
            }
            a[0] = 0;
            b[b.length - 1] = 0;
            b[0] = 59999;
            checkChars(a, b);
            checkChars(b, a);

            final short[] sa = new short[a.length];
            final short[] sb = new short[b.length];
            for (int i = 0; i < a.length; i++) {
                sa[i] = (short) (a[i] - 30000);
            }
            for (int i = 0; i < b.length; i++) {
                sb[i] = (short) (b[i] - 30000);
            }
            checkShorts(sa, sb);
            checkShorts(sb, sa);
        }
    }

    @Test
    public void testCollidingKeysMoveToTheSharedCounterWhileAdding() {
        final Random random = new Random(1);
        final int[] colliding = collidingInts(random, 1500);
        final int[] b = Arrays.copyOf(colliding, 1200);
        final int[] a = concat(Arrays.copyOfRange(colliding, 600, 1500), Arrays.copyOf(colliding, 100), new int[] { 0, 0, 5 });
        checkInts(a, b);
        checkInts(b, a);
        checkFloats(floatsOf(a), floatsOf(b));
        checkIntegers(boxDistinct(a), boxDistinct(b));

        final long[] longColliding = collidingLongs(random, 1500);
        final long[] lb = Arrays.copyOf(longColliding, 1200);
        final long[] la = concat(Arrays.copyOfRange(longColliding, 600, 1500), Arrays.copyOf(longColliding, 100), new long[] { 0, 0, 5 });
        checkLongs(la, lb);
        checkLongs(lb, la);
        checkDoubles(doublesOf(la), doublesOf(lb));
    }

    @Test
    public void testCollidingKeysMoveToTheSharedCounterWhileRemoving() {
        // 100 colliding right keys stay within the probe budget while they are added. Misses of
        // further colliding keys from the left then walk the whole chain and exceed it.
        final Random random = new Random(2);
        final int[] colliding = collidingInts(random, 400);
        final int[] b = concat(Arrays.copyOf(colliding, 100), Arrays.copyOf(colliding, 20));
        final int[] a = concat(Arrays.copyOfRange(colliding, 100, 400), Arrays.copyOfRange(colliding, 10, 30), Arrays.copyOf(colliding, 15));
        final int[][] expected = checkInts(a, b);
        assertEquals(35, expected[0].length);
        checkFloats(floatsOf(a), floatsOf(b));
        checkIntegers(boxDistinct(a), boxDistinct(b));

        final long[] longColliding = collidingLongs(random, 400);
        final long[] lb = concat(Arrays.copyOf(longColliding, 100), Arrays.copyOf(longColliding, 20));
        final long[] la = concat(Arrays.copyOfRange(longColliding, 100, 400), Arrays.copyOfRange(longColliding, 10, 30), Arrays.copyOf(longColliding, 15));
        assertEquals(35, checkLongs(la, lb)[0].length);
        checkDoubles(doublesOf(la), doublesOf(lb));
    }

    @Test
    public void testCollidingKeysAtEveryChainLengthAroundTheBudget() {
        // Chain lengths around the probe budget move the counts during an add, a rehash or a removal.
        final Random random = new Random(3);
        for (int colliding = 60; colliding <= 160; colliding++) {
            final int[] keys = collidingInts(random, colliding + 60);
            final int[] spread = random.ints(140, 1, 1 << 30).toArray();
            final int[] b = concat(Arrays.copyOf(spread, colliding % 41), Arrays.copyOf(keys, colliding), Arrays.copyOf(keys, 7));
            final int[] a = concat(Arrays.copyOfRange(keys, colliding - 30, colliding + 60), Arrays.copyOf(spread, 20));
            checkInts(a, b);
            checkInts(b, a);

            final long[] longKeys = collidingLongs(random, colliding + 60);
            final long[] longSpread = random.longs(140).toArray();
            final long[] lb = concat(Arrays.copyOf(longSpread, colliding % 41), Arrays.copyOf(longKeys, colliding), Arrays.copyOf(longKeys, 7));
            final long[] la = concat(Arrays.copyOfRange(longKeys, colliding - 30, colliding + 60), Arrays.copyOf(longSpread, 20));
            checkLongs(la, lb);
            checkLongs(lb, la);
        }
    }

    // ---------------------------------------------------------------- shortcuts and other counting paths

    @Test
    public void testIntegerListsWithoutMatchesReturnCopiesOfBothSides() {
        final int[] left = new int[100];
        final int[] right = new int[100];
        for (int i = 0; i < 100; i++) {
            left[i] = i * 3;
            right[i] = 1000 + i * 5;
        }
        final List<Integer> a = boxDistinct(left);
        final List<Integer> b = boxDistinct(right);
        final Difference<List<Integer>, List<Integer>> d = Difference.of(a, b);
        assertTrue(d.common().isEmpty());
        assertIdentical(a, java.util.stream.IntStream.range(0, 100).toArray(), d.onlyOnLeft());
        assertIdentical(b, java.util.stream.IntStream.range(0, 100).toArray(), d.onlyOnRight());

        // A right side of 200 values in a compact range is counted by value.
        final List<Integer> dense = boxDistinct(java.util.stream.IntStream.range(0, 200).map(i -> 5000 + i % 150).toArray());
        final Difference<List<Integer>, List<Integer>> d2 = Difference.of(a, dense);
        assertTrue(d2.common().isEmpty());
        assertIdentical(a, java.util.stream.IntStream.range(0, 100).toArray(), d2.onlyOnLeft());
        assertIdentical(dense, java.util.stream.IntStream.range(0, 200).toArray(), d2.onlyOnRight());
    }

    @Test
    public void testLongListsWithoutMatchesReturnCopiesOfBothSides() {
        final long[] a = { 19, 11, 15, 13, 17, 12, 14, 16, 18, 10 };
        final long[] b = { 101, 100, 103, 102, 105, 104 };
        final Difference<LongList, LongList> d = Difference.of(a, b);
        assertEquals(new LongList(), d.common());
        assertEquals(LongList.of(a), d.onlyOnLeft());
        assertEquals(LongList.of(b), d.onlyOnRight());
        final Difference<IntList, IntList> ints = Difference.of(new int[] { 19, 11, 15, 13, 17, 12, 14, 16, 18, 10 }, new int[] { 101, 100, 103 });
        assertEquals(new IntList(), ints.common());
        assertEquals(IntList.of(19, 11, 15, 13, 17, 12, 14, 16, 18, 10), ints.onlyOnLeft());
        assertEquals(IntList.of(101, 100, 103), ints.onlyOnRight());
    }

    @Test
    public void testFloatAndDoublePrefixShortcut() {
        final float nanPayload = Float.intBitsToFloat(0x7fc00001);
        final Difference<FloatList, FloatList> f = Difference.of(new float[] { 1f, nanPayload, 3f, -0f }, new float[] { 1f, nanPayload });
        assertEquals(FloatList.of(1f, nanPayload), f.common());
        assertEquals(Float.floatToRawIntBits(nanPayload), Float.floatToRawIntBits(f.common().get(1)));
        assertEquals(FloatList.of(3f, -0f), f.onlyOnLeft());
        assertTrue(f.onlyOnRight().isEmpty());
        final Difference<FloatList, FloatList> fEqual = Difference.of(new float[] { 2f, 1f, 3f }, new float[] { 2f, 1f, 3f });
        assertEquals(FloatList.of(2f, 1f, 3f), fEqual.common());
        assertTrue(fEqual.onlyOnLeft().isEmpty());
        assertTrue(fEqual.onlyOnRight().isEmpty());
        // -0.0 and 0.0 differ, so this is no prefix.
        checkFloats(new float[] { -0f, 1f, 2f }, new float[] { 0f, 1f });
        checkFloats(new float[] { 1f, nanPayload, 3f, -0f }, new float[] { 1f, nanPayload });

        final double nan = Double.longBitsToDouble(0x7ff8000000000001L);
        final Difference<DoubleList, DoubleList> d = Difference.of(new double[] { 1d, nan, 3d, -0d }, new double[] { 1d, nan });
        assertEquals(DoubleList.of(1d, nan), d.common());
        assertEquals(Double.doubleToRawLongBits(nan), Double.doubleToRawLongBits(d.common().get(1)));
        assertEquals(DoubleList.of(3d, -0d), d.onlyOnLeft());
        assertTrue(d.onlyOnRight().isEmpty());
        final Difference<DoubleList, DoubleList> dEqual = Difference.of(new double[] { 2d, 1d, nan }, new double[] { 2d, 1d, Double.NaN });
        assertEquals(3, dEqual.common().size());
        assertEquals(Double.doubleToRawLongBits(nan), Double.doubleToRawLongBits(dEqual.common().get(2)));
        assertTrue(dEqual.onlyOnLeft().isEmpty());
        assertTrue(dEqual.onlyOnRight().isEmpty());
        checkDoubles(new double[] { -0d, 1d, 2d }, new double[] { 0d, 1d });
        checkDoubles(new double[] { 1d, nan, 3d, -0d }, new double[] { 1d, nan });
    }

    @Test
    public void testFloatAndDoubleWithoutMatchesAndWithTheRightFullyConsumed() {
        final Difference<FloatList, FloatList> none = Difference.of(new float[] { 1f, 2f, 3f, 4f }, new float[] { 5f, 6f, 7f });
        assertTrue(none.common().isEmpty());
        assertEquals(FloatList.of(1f, 2f, 3f, 4f), none.onlyOnLeft());
        assertEquals(FloatList.of(5f, 6f, 7f), none.onlyOnRight());
        final Difference<FloatList, FloatList> consumed = Difference.of(new float[] { 3f, 1f, 2f, 1f }, new float[] { 1f, 2f });
        assertEquals(FloatList.of(1f, 2f), consumed.common());
        assertEquals(FloatList.of(3f, 1f), consumed.onlyOnLeft());
        assertTrue(consumed.onlyOnRight().isEmpty());

        final Difference<DoubleList, DoubleList> dNone = Difference.of(new double[] { 1d, 2d, 3d, 4d }, new double[] { 5d, 6d, 7d });
        assertTrue(dNone.common().isEmpty());
        assertEquals(DoubleList.of(1d, 2d, 3d, 4d), dNone.onlyOnLeft());
        assertEquals(DoubleList.of(5d, 6d, 7d), dNone.onlyOnRight());
        final Difference<DoubleList, DoubleList> dConsumed = Difference.of(new double[] { 3d, 1d, 2d, 1d }, new double[] { 1d, 2d });
        assertEquals(DoubleList.of(1d, 2d), dConsumed.common());
        assertEquals(DoubleList.of(3d, 1d), dConsumed.onlyOnLeft());
        assertTrue(dConsumed.onlyOnRight().isEmpty());
    }

    @Test
    public void testSkewedFloatAndDoubleTrialOfTheRightKeys() {
        final Random random = new Random(11);
        // 70 left values against 300 right values: the first right keys are counted on trial.
        final float[] left = new float[70];
        for (int i = 0; i < left.length; i++) {
            left[i] = random.nextInt(20);
        }
        // 10 distinct right values: the whole right side fits the trial table.
        final float[] fewDistinct = new float[300];
        for (int i = 0; i < fewDistinct.length; i++) {
            fewDistinct[i] = random.nextInt(10);
        }
        // 300 distinct right values: the trial gives up and the left keys are indexed instead.
        final float[] allDistinct = new float[300];
        for (int i = 0; i < allDistinct.length; i++) {
            allDistinct[i] = i % 2 == 0 ? i : -i;
        }
        checkFloats(left, fewDistinct);
        checkFloats(left, allDistinct);
        checkDoubles(toDoubles(left), toDoubles(fewDistinct));
        checkDoubles(toDoubles(left), toDoubles(allDistinct));
        final Difference<FloatList, FloatList> d = Difference.of(left, fewDistinct);
        assertEquals(300 - d.common().size(), d.onlyOnRight().size());
    }

    private static double[] toDoubles(final float[] a) {
        final double[] result = new double[a.length];
        for (int i = 0; i < a.length; i++) {
            result[i] = a[i];
        }
        return result;
    }

    @Test
    public void testSortedMergeWithNoMatchesAndWithOneSideFullyMatched() {
        final int[] low = java.util.stream.IntStream.range(0, 200).toArray();
        final int[] high = java.util.stream.IntStream.range(1000, 1200).toArray();
        final Difference<IntList, IntList> none = Difference.of(low, high);
        assertTrue(none.common().isEmpty());
        assertEquals(IntList.of(low), none.onlyOnLeft());
        assertEquals(IntList.of(high), none.onlyOnRight());

        final int[] evens = java.util.stream.IntStream.range(0, 200).map(i -> i * 2).toArray();
        final int[] all = java.util.stream.IntStream.range(0, 400).toArray();
        final Difference<IntList, IntList> leftMatched = Difference.of(evens, all);
        assertEquals(IntList.of(evens), leftMatched.common());
        assertTrue(leftMatched.onlyOnLeft().isEmpty());
        assertEquals(IntList.of(java.util.stream.IntStream.range(0, 200).map(i -> i * 2 + 1).toArray()), leftMatched.onlyOnRight());
        final Difference<IntList, IntList> rightMatched = Difference.of(all, evens);
        assertEquals(IntList.of(evens), rightMatched.common());
        assertEquals(IntList.of(java.util.stream.IntStream.range(0, 200).map(i -> i * 2 + 1).toArray()), rightMatched.onlyOnLeft());
        assertTrue(rightMatched.onlyOnRight().isEmpty());

        final long[] lLow = Arrays.stream(low).mapToLong(i -> i * 0x100000000L).toArray();
        final long[] lHigh = Arrays.stream(high).mapToLong(i -> i * 0x100000000L).toArray();
        final Difference<LongList, LongList> lNone = Difference.of(lLow, lHigh);
        assertTrue(lNone.common().isEmpty());
        assertEquals(LongList.of(lLow), lNone.onlyOnLeft());
        assertEquals(LongList.of(lHigh), lNone.onlyOnRight());
        final long[] lEvens = Arrays.stream(evens).asLongStream().toArray();
        final long[] lAll = Arrays.stream(all).asLongStream().toArray();
        final Difference<LongList, LongList> lLeftMatched = Difference.of(lEvens, lAll);
        assertEquals(LongList.of(lEvens), lLeftMatched.common());
        assertTrue(lLeftMatched.onlyOnLeft().isEmpty());
        assertEquals(200, lLeftMatched.onlyOnRight().size());
        final Difference<LongList, LongList> lRightMatched = Difference.of(lAll, lEvens);
        assertEquals(LongList.of(lEvens), lRightMatched.common());
        assertEquals(200, lRightMatched.onlyOnLeft().size());
        assertTrue(lRightMatched.onlyOnRight().isEmpty());
        checkLongs(lAll, lEvens);
        checkLongs(lEvens, lAll);
    }

    @Test
    public void testCompactRangeWithFewOccupiedBlocksIsRejectedLate() {
        // 2200 right values: the first 1100 in [0, 3], then values in [2100, 2103]. The span stays
        // narrow until after the early sparseness check, so the final check rejects the value table.
        final Random random = new Random(5);
        final int[] b = new int[2200];
        for (int i = 0; i < b.length; i++) {
            b[i] = i <= 1100 || i == b.length - 1 ? random.nextInt(4) : 2100 + random.nextInt(4);
        }
        final int[] a = new int[2200];
        for (int i = 0; i < a.length; i++) {
            a[i] = random.nextBoolean() ? random.nextInt(4) : 2100 + random.nextInt(6);
        }
        checkInts(a, b);
        checkLongs(Arrays.stream(a).asLongStream().toArray(), Arrays.stream(b).asLongStream().toArray());
        checkIntegers(boxDistinct(a), boxDistinct(b));
    }

    @Test
    public void testAllEqualRightValues() {
        final int[] same = new int[300];
        Arrays.fill(same, 5);
        final int[] left = java.util.stream.IntStream.range(0, 100).map(i -> i % 7).toArray();
        final Difference<IntList, IntList> d = Difference.of(left, same);
        assertEquals(14, d.common().size());
        assertEquals(86, d.onlyOnLeft().size());
        assertEquals(286, d.onlyOnRight().size());
        checkInts(left, same);
        final long[] longSame = new long[300];
        Arrays.fill(longSame, Long.MIN_VALUE);
        final long[] longLeft = java.util.stream.IntStream.range(0, 100).mapToLong(i -> i % 3 == 0 ? Long.MIN_VALUE : Long.MAX_VALUE).toArray();
        assertEquals(34, checkLongs(longLeft, longSame)[0].length);
        checkIntegers(boxDistinct(left), boxDistinct(same));
    }
}
