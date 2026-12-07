package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-12-04, group G34 (FloatStream.java).
 */
public class DeepReview20261204G34Test extends TestBase {

    // G34-1 (sibling of G30): the N-ary zips document that an already closed input closes the inputs before it and
    // leaves the ones after it open.
    @Test
    public void testNaryZipWithClosedInputClosesOnlyThePrecedingStreams() {
        for (final boolean padded : new boolean[] { false, true }) {
            final List<String> closed = new ArrayList<>();
            final FloatStream a = FloatStream.of(1f).onClose(() -> closed.add("a"));
            final FloatStream b = FloatStream.of(2f).onClose(() -> closed.add("b"));
            final FloatStream c = FloatStream.of(3f).onClose(() -> closed.add("c"));
            b.close();
            closed.clear();

            if (padded) {
                assertThrows(IllegalStateException.class, () -> FloatStream.zip(Arrays.asList(a, b, c), new float[] { 0f, 0f, 0f }, x -> x[0]));
            } else {
                assertThrows(IllegalStateException.class, () -> FloatStream.zip(Arrays.asList(a, b, c), x -> x[0]));
            }

            assertEquals(Arrays.asList("a"), closed);
            assertEquals(3.0, c.sum(), 0.0); // c is still open
        }
    }

    // Class Javadoc: distinct() and toSet() compare with Float.equals - one NaN, -0.0f and 0.0f distinct - also on a sorted stream.
    @Test
    public void testDistinctAndToSetUseFloatEquals() {
        final float otherNaN = Float.intBitsToFloat(0x7fc00001);

        assertEquals(FloatList.of(0.0f, -0.0f, Float.NaN), FloatStream.of(0.0f, -0.0f, Float.NaN, otherNaN, Float.NaN).distinct().toFloatList());
        assertEquals(FloatList.of(-0.0f, 0.0f, Float.NaN), FloatStream.of(0.0f, -0.0f, Float.NaN, otherNaN, Float.NaN).sorted().distinct().toFloatList());
        assertEquals(FloatList.of(-0.0f, 0.0f, Float.NaN),
                FloatStream.of(FloatList.of(0.0f, -0.0f, Float.NaN, otherNaN, Float.NaN).iterator()).sorted().distinct().toFloatList());
        assertEquals(3, FloatStream.of(0.0f, -0.0f, Float.NaN, otherNaN).sorted().toSet().size());
        assertEquals(FloatList.of(Float.NaN), FloatStream.repeat(Float.NaN, 20).distinct().toFloatList());
        assertEquals(FloatList.of(Float.NaN), FloatStream.repeat(Float.NaN, 3).distinct().toFloatList());
    }

    // Class Javadoc: min()/max() propagate NaN (Math.min/Math.max), also on a sorted stream, where NaN sorts last.
    @Test
    public void testMinMaxPropagateNaNOnSortedStreams() {
        assertTrue(Float.isNaN(FloatStream.of(3f, Float.NaN, 1f).sorted().min().get()));
        assertTrue(Float.isNaN(FloatStream.of(FloatList.of(3f, Float.NaN, 1f).iterator()).sorted().min().get()));
        assertTrue(Float.isNaN(FloatStream.of(FloatList.of(3f, Float.NaN, 1f).iterator()).sorted().max().get()));
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(FloatStream.of(0.0f, -0.0f).min().get()));
        assertEquals(Float.floatToRawIntBits(0.0f), Float.floatToRawIntBits(FloatStream.of(-0.0f, 0.0f).max().get()));
    }

    // Class Javadoc: a "<=" merge selector disagrees with Float.compare on NaN.
    @Test
    public void testClassJavadocMergeSelectorExample() {
        final float[] a = { 2.0f, 3.0f };
        final float[] b = { 1.0f, Float.NaN };

        assertArrayEquals(new float[] { 1.0f, Float.NaN, 2.0f, 3.0f },
                FloatStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray());
        assertArrayEquals(new float[] { 1.0f, 2.0f, 3.0f, Float.NaN },
                FloatStream.merge(a, b, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray());
    }

    // Class Javadoc: intersection/difference match by boxed equals, so a List<Double> never matches a Float.
    @Test
    public void testSetOperationsUseBoxedFloatEquals() {
        assertEquals(0, FloatStream.of(1.5f, 2.5f).intersection(Arrays.asList(1.5, 2.5)).count());
        assertArrayEquals(new float[] { 1.5f, 2.5f }, FloatStream.of(1.5f, 2.5f).difference(Arrays.asList(1.5, 2.5)).toArray());
        assertArrayEquals(new float[] { Float.NaN }, FloatStream.of(Float.NaN, -0.0f).intersection(Arrays.asList(Float.NaN, 0.0f)).toArray());
    }

    // The bulk overrides of the factory iterators (count/advance/toArray/toList) give the element-wise result after any skip.
    @Test
    public void testFactoryBulkPathsMatchElementWise() {
        final float[][][] shapes = { //
                { { 1f, 2f, 3f }, { 4f, 5f, 6f }, { 7f, 8f, 9f } }, //
                { { 1f, 2f }, { 3f, 4f, 5f }, { 6f } }, //
                { null, { 1f }, {}, { 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f, 12f, 13f, 14f, 15f, 16f, 17f, 18f, 19f, 20f }, null, { 21f } }, //
                { {}, null }, //
                { { 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f, 12f, 13f, 14f, 15f, 16f, 17f, 18f, 19f, 20f, 21f, 22f } }, //
                { { 1f }, { 2f }, { 3f }, { 4f }, { 5f }, { 6f }, { 7f }, { 8f }, { 9f }, { 10f, 11f, 12f, 13f, 14f, 15f, 16f, 17f, 18f } } };

        for (final float[][] a : shapes) {
            final int max = a.length * Arrays.stream(a).mapToInt(r -> r == null ? 0 : r.length).max().orElse(0) + 1;

            checkBulkPaths(() -> FloatStream.flatten(a), max);
            checkBulkPaths(() -> FloatStream.flatten(a, true), max);
            checkBulkPaths(() -> FloatStream.flatten(a, -1f, true), max);
            checkBulkPaths(() -> FloatStream.flatten(a, -1f, false), max);
            checkBulkPaths(() -> FloatStream.flatten(a, 0f, false), max);
            checkBulkPaths(() -> FloatStream.concat(a), max);
            checkBulkPaths(() -> FloatStream.concat(Arrays.asList(a)), max);
            checkBulkPaths(() -> {
                final List<FloatStream> list = new ArrayList<>();

                for (int i = 0; i < a.length; i++) {
                    list.add(a[i] == null ? null : i % 2 == 0 ? FloatStream.of(a[i]) : FloatStream.of(FloatIterator.of(a[i])));
                }

                return FloatStream.concat(list);
            }, max);
            checkBulkPaths(() -> {
                FloatStream s = FloatStream.empty();

                for (final float[] row : a) {
                    s = s.append(row == null ? new float[0] : row);
                }

                return s;
            }, max);

            if (a.length >= 2) {
                checkBulkPaths(() -> FloatStream.zip(a[0], a[1], (x, y) -> x * 100 + y), max);
                checkBulkPaths(() -> FloatStream.zip(a[0], a[1], -1f, -2f, (x, y) -> x * 100 + y), max);
                checkBulkPaths(() -> FloatStream.merge(a[0], a[1], (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND), max);
                checkBulkPaths(() -> {
                    final List<FloatStream> list = new ArrayList<>();

                    for (final float[] row : a) {
                        list.add(row == null ? null : FloatStream.of(row));
                    }

                    return FloatStream.merge(list, (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
                }, max);
            }

            final float[] row = a[a.length - 1] == null ? new float[0] : a[a.length - 1];
            final FloatBuffer direct = ByteBuffer.allocateDirect(row.length * 4 + 8).asFloatBuffer();
            direct.put(-9f).put(row).flip();
            direct.position(1);
            checkBulkPaths(() -> FloatStream.of(direct), row.length + 1);
            checkBulkPaths(() -> FloatStream.of(direct.asReadOnlyBuffer()), row.length + 1);
            checkBulkPaths(() -> FloatStream.repeat(1.5f, row.length), row.length + 1);
        }
    }

    private static void checkBulkPaths(final Supplier<FloatStream> source, final int maxSkip) {
        final float[] all = elementWise(source.get());

        for (int k = 0; k <= maxSkip; k++) {
            final float[] expected = k >= all.length ? new float[0] : Arrays.copyOfRange(all, k, all.length);

            assertArrayEquals(expected, source.get().skip(k).toArray(), "skip " + k);
            assertEquals(expected.length, source.get().skip(k).count(), "skip " + k);
            assertArrayEquals(expected, source.get().skip(k).toFloatList().toArray(), "skip " + k);
            assertArrayEquals(expected, elementWise(source.get().skip(k)), "skip " + k);
        }
    }

    private static float[] elementWise(final FloatStream s) {
        try (FloatStream stream = s) {
            final FloatIteratorEx iter = stream.iteratorEx();
            final FloatList result = new FloatList();

            while (iter.hasNext()) {
                result.add(iter.nextFloat());
            }

            return result.toArray();
        }
    }
}
