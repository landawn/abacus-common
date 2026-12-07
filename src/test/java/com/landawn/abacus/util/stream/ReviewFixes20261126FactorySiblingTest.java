package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.ShortIterator;

/**
 * Ports of the Int-only regression test {@code IntStreamTest#testWave7Fixes_deferBulkAdvanceBufferCodePointsFlattenFailFastConcatO2dAndMergePrune}
 * to the Long, Float, Double, Short, Char and Byte streams, whose static factories received the same fixes:
 * {@code defer} keeps failure-atomic bulk advance, {@code of(direct XBuffer)} bulk reads, oversized {@code repeat}/{@code range}
 * and sparse {@code flatten} fail fast, aligned/jagged {@code flatten} fast paths, {@code concat(x[]...)} bulk advance,
 * {@code concat(List<x[]>)} count recovery, O(depth) nested {@code concat} and pruning k-way {@code merge}.
 */
public class ReviewFixes20261126FactorySiblingTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private static final long HUGE = 10_000_000_000L;

    private static final long OVERSIZED = Integer.MAX_VALUE - 7L;

    private static final int EMPTY_MERGE_INPUTS = 64;

    private static final int MERGE_HAS_NEXT_LIMIT = 500;

    /**
     * A one-element list whose iterator returns {@code first}, {@code second}, {@code third} and throws once from
     * {@code hasNext()} before {@code third}.
     */
    private static <A> List<A> flakyChunks(final A first, final A second, final A third) {
        final List<A> list = new ArrayList<A>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<A> iterator() {
                return new Iterator<A>() {
                    private int step = 0;
                    private boolean threw = false;

                    @Override
                    public boolean hasNext() {
                        if (step == 2 && !threw) {
                            threw = true;
                            throw new IllegalStateException("flaky");
                        }

                        return step < 3;
                    }

                    @Override
                    public A next() {
                        if (step == 0) {
                            step++;
                            return first;
                        } else if (step == 1) {
                            step++;
                            return second;
                        } else if (step == 2) {
                            step++;
                            return third;
                        }

                        throw new NoSuchElementException();
                    }
                };
            }
        };

        list.add(first);

        return list;
    }

    private static void assertPruned(final AtomicInteger emptyHasNextCalls) {
        assertTrue(emptyHasNextCalls.get() < MERGE_HAS_NEXT_LIMIT, "Exhausted inputs should be pruned once, got " + emptyHasNextCalls.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // LongStream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testLongStreamDeferKeepsFailureAtomicAdvanceForHugeSkip() {
        // LongStream.defer keeps supportsFailureAtomicAdvance() so skip of a huge repeat is O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertTrue(LongStream.defer(() -> LongStream.repeat(42L, HUGE)).iteratorEx().supportsFailureAtomicAdvance());
            assertArrayEquals(new long[] { 42L }, LongStream.defer(() -> LongStream.repeat(42L, HUGE)).skip(HUGE - 1).toArray());
        });
    }

    @Test
    public void testLongStreamOfDirectBufferBulkToArrayAndToListFromPosition() {
        // LongStream.of(direct LongBuffer) bulk toArray()/toList() from the position, and an empty direct buffer
        final LongBuffer direct = ByteBuffer.allocateDirect(4 * Long.BYTES).asLongBuffer();
        direct.put(new long[] { 10L, 20L, 30L, 40L }).flip().position(1);
        assertTrue(direct.isDirect());
        assertFalse(direct.hasArray());
        assertArrayEquals(new long[] { 20L, 30L, 40L }, LongStream.of(direct).toArray());
        assertArrayEquals(new long[] { 20L, 30L, 40L }, LongStream.of(direct).toLongList().toArray());
        assertArrayEquals(new long[] { 30L, 40L }, LongStream.of(direct).skip(1).toArray());
        assertEquals(1, direct.position());

        final LongBuffer emptyDirect = ByteBuffer.allocateDirect(2 * Long.BYTES).asLongBuffer();
        emptyDirect.limit(0);
        assertArrayEquals(new long[0], LongStream.of(emptyDirect).toArray());
        assertEquals(0, LongStream.of(emptyDirect).toLongList().size());
    }

    @Test
    public void testLongStreamOversizedRepeatAndRangeToListFailFast() {
        // LongStream.repeat(...)/range(...).toLongList() reject more than MAX_ARRAY_SIZE elements in O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertThrows(IllegalStateException.class, () -> LongStream.repeat(1L, OVERSIZED).toLongList());
            assertThrows(IllegalStateException.class, () -> LongStream.repeat(1L, OVERSIZED).toArray());
            assertThrows(IllegalStateException.class, () -> LongStream.range(0L, 3_000_000_000L).toLongList());
        });
    }

    @Test
    public void testLongStreamSparseAlignedFlattenToArrayFailsFast() {
        // LongStream.flatten(a, valueForAlignment, false).toArray() rejects an oversized aligned total in O(1)
        final long[][] hugeSparse = new long[1_000_000][];
        hugeSparse[0] = new long[3_000];
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> LongStream.flatten(hugeSparse, 0L, false).toArray()));
    }

    @Test
    public void testLongStreamAlignedHorizontalFlattenToArrayAndToListAfterSkip() {
        // LongStream.flatten(a, valueForAlignment, false) bulk toList() fresh and after a partial advance
        final long[][] mat = { { 1L, 2L }, null, { 3L, 4L, 5L } };
        assertArrayEquals(new long[] { 1L, 2L, 9L, 9L, 9L, 9L, 3L, 4L, 5L }, LongStream.flatten(mat, 9L, false).toArray());
        assertArrayEquals(new long[] { 2L, 9L, 9L, 9L, 9L, 3L, 4L, 5L }, LongStream.flatten(mat, 9L, false).skip(1).toLongList().toArray());
        assertArrayEquals(new long[] { 9L, 3L, 4L, 5L }, LongStream.flatten(mat, 9L, false).skip(5).toArray());
    }

    @Test
    public void testLongStreamJaggedVerticalFlattenSingleNonEmptyRow() {
        // LongStream.flatten(a, true) with a single non-empty row returns that row directly
        final long[][] oneRow = new long[100][];
        oneRow[57] = new long[] { 7L, 8L, 9L };
        assertArrayEquals(new long[] { 7L, 8L, 9L }, LongStream.flatten(oneRow, true).toArray());
        assertEquals(3L, LongStream.flatten(oneRow, true).count());
    }

    @Test
    public void testLongStreamConcatArraysWithNullAndEmptySupportsFailureAtomicAdvance() {
        // LongStream.concat(long[]...) supports failure-atomic bulk advance across null/empty arrays
        final LongIteratorEx iter = LongStream.concat(new long[] { 1L, 2L }, null, new long[0], new long[] { 3L, 4L, 5L }).iteratorEx();
        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(3);
        assertArrayEquals(new long[] { 4L, 5L }, iter.toArray());
        assertArrayEquals(new long[] { 3L }, LongStream.concat(new long[] { 1L, 2L }, null, new long[0], new long[] { 3L }).skip(2).toArray());
    }

    @Test
    public void testLongStreamConcatListCountRecoversAfterFailure() {
        // LongStream.concat(List<long[]>).count() failure recovery never corrupts cur/cursor into a negative count
        final LongIteratorEx iter = LongStream.concat(flakyChunks(new long[] { 1L, 2L, 3L, 4L, 5L }, new long[] { 10L }, new long[] { 20L, 30L })).iteratorEx();

        for (int i = 0; i < 4; i++) {
            iter.nextLong();
        }

        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(2L, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testLongStreamNestedConcatFortyLevelsIsLinear() {
        // LongStream.concat(Collection) caches availability so 40 nested levels run in O(depth), not O(2^depth)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            LongStream nested = LongStream.of(0L);

            for (int i = 1; i <= 40; i++) {
                nested = LongStream.concat(nested, LongStream.of((long) i));
            }

            assertEquals(41L, nested.count());
        });
    }

    @Test
    public void testLongStreamMergeCollectionPrunesExhaustedInputs() {
        // LongStream.merge(Collection, selector) prunes exhausted inputs once instead of probing them per element
        final AtomicInteger emptyHasNextCalls = new AtomicInteger();
        final List<LongStream> inputs = new ArrayList<>();

        for (int i = 0; i < EMPTY_MERGE_INPUTS; i++) {
            inputs.add(LongStream.of(new LongIterator() {
                @Override
                public boolean hasNext() {
                    emptyHasNextCalls.incrementAndGet();
                    return false;
                }

                @Override
                public long nextLong() {
                    throw new NoSuchElementException();
                }
            }));
        }

        inputs.add(LongStream.range(0L, 1000L));
        assertEquals(1000L, LongStream.merge(inputs, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).count());
        assertPruned(emptyHasNextCalls);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // FloatStream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testFloatStreamDeferKeepsFailureAtomicAdvanceForHugeSkip() {
        // FloatStream.defer keeps supportsFailureAtomicAdvance() so skip of a huge repeat is O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertTrue(FloatStream.defer(() -> FloatStream.repeat(42f, HUGE)).iteratorEx().supportsFailureAtomicAdvance());
            assertArrayEquals(new float[] { 42f }, FloatStream.defer(() -> FloatStream.repeat(42f, HUGE)).skip(HUGE - 1).toArray());
        });
    }

    @Test
    public void testFloatStreamOfDirectBufferBulkToArrayAndToListFromPosition() {
        // FloatStream.of(direct FloatBuffer) bulk toArray()/toList() from the position, and an empty direct buffer
        final FloatBuffer direct = ByteBuffer.allocateDirect(4 * Float.BYTES).asFloatBuffer();
        direct.put(new float[] { 10f, 20.5f, 30f, -0.0f }).flip().position(1);
        assertTrue(direct.isDirect());
        assertFalse(direct.hasArray());
        assertArrayEquals(new float[] { 20.5f, 30f, -0.0f }, FloatStream.of(direct).toArray());
        assertArrayEquals(new float[] { 20.5f, 30f, -0.0f }, FloatStream.of(direct).toFloatList().toArray());
        assertArrayEquals(new float[] { 30f, -0.0f }, FloatStream.of(direct).skip(1).toArray());
        assertEquals(1, direct.position());

        final FloatBuffer emptyDirect = ByteBuffer.allocateDirect(4 * Float.BYTES).asFloatBuffer();
        emptyDirect.limit(0);
        assertArrayEquals(new float[0], FloatStream.of(emptyDirect).toArray());
        assertEquals(0, FloatStream.of(emptyDirect).toFloatList().size());
    }

    @Test
    public void testFloatStreamOversizedRepeatToListFailsFast() {
        // FloatStream.repeat(...).toFloatList() rejects more than MAX_ARRAY_SIZE elements in O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertThrows(IllegalStateException.class, () -> FloatStream.repeat(1f, OVERSIZED).toFloatList());
            assertThrows(IllegalStateException.class, () -> FloatStream.repeat(1f, OVERSIZED).toArray());
        });
    }

    @Test
    public void testFloatStreamSparseAlignedFlattenToArrayFailsFast() {
        // FloatStream.flatten(a, valueForAlignment, false).toArray() rejects an oversized aligned total in O(1)
        final float[][] hugeSparse = new float[1_000_000][];
        hugeSparse[0] = new float[3_000];
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> FloatStream.flatten(hugeSparse, 0f, false).toArray()));
    }

    @Test
    public void testFloatStreamAlignedHorizontalFlattenToArrayAndToListAfterSkip() {
        // FloatStream.flatten(a, valueForAlignment, false) bulk toList() fresh and after a partial advance
        final float[][] mat = { { 1f, 2f }, null, { 3f, 4f, 5f } };
        assertArrayEquals(new float[] { 1f, 2f, 9f, 9f, 9f, 9f, 3f, 4f, 5f }, FloatStream.flatten(mat, 9f, false).toArray());
        assertArrayEquals(new float[] { 2f, 9f, 9f, 9f, 9f, 3f, 4f, 5f }, FloatStream.flatten(mat, 9f, false).skip(1).toFloatList().toArray());
        assertArrayEquals(new float[] { 9f, 3f, 4f, 5f }, FloatStream.flatten(mat, 9f, false).skip(5).toArray());

        final float[] negativeZero = FloatStream.flatten(new float[][] { { 1f }, { 2f, 3f } }, -0.0f, false).toArray();
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(negativeZero[1]));
    }

    @Test
    public void testFloatStreamJaggedVerticalFlattenSingleNonEmptyRow() {
        // FloatStream.flatten(a, true) with a single non-empty row returns that row directly
        final float[][] oneRow = new float[100][];
        oneRow[57] = new float[] { 7f, 8f, 9f };
        assertArrayEquals(new float[] { 7f, 8f, 9f }, FloatStream.flatten(oneRow, true).toArray());
        assertEquals(3L, FloatStream.flatten(oneRow, true).count());
    }

    @Test
    public void testFloatStreamConcatArraysWithNullAndEmptySupportsFailureAtomicAdvance() {
        // FloatStream.concat(float[]...) supports failure-atomic bulk advance across null/empty arrays
        final FloatIteratorEx iter = FloatStream.concat(new float[] { 1f, 2f }, null, new float[0], new float[] { 3f, 4f, 5f }).iteratorEx();
        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(3);
        assertArrayEquals(new float[] { 4f, 5f }, iter.toArray());
        assertArrayEquals(new float[] { 3f }, FloatStream.concat(new float[] { 1f, 2f }, null, new float[0], new float[] { 3f }).skip(2).toArray());
    }

    @Test
    public void testFloatStreamConcatListCountRecoversAfterFailure() {
        // FloatStream.concat(List<float[]>).count() failure recovery never corrupts cur/cursor into a negative count
        final FloatIteratorEx iter = FloatStream.concat(flakyChunks(new float[] { 1f, 2f, 3f, 4f, 5f }, new float[] { 10f }, new float[] { 20f, 30f }))
                .iteratorEx();

        for (int i = 0; i < 4; i++) {
            iter.nextFloat();
        }

        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(2L, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testFloatStreamNestedConcatFortyLevelsIsLinear() {
        // FloatStream.concat(Collection) caches availability so 40 nested levels run in O(depth), not O(2^depth)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            FloatStream nested = FloatStream.of(0f);

            for (int i = 1; i <= 40; i++) {
                nested = FloatStream.concat(nested, FloatStream.of((float) i));
            }

            assertEquals(41L, nested.count());
        });
    }

    @Test
    public void testFloatStreamMergeCollectionPrunesExhaustedInputs() {
        // FloatStream.merge(Collection, selector) prunes exhausted inputs once instead of probing them per element
        final AtomicInteger emptyHasNextCalls = new AtomicInteger();
        final List<FloatStream> inputs = new ArrayList<>();

        for (int i = 0; i < EMPTY_MERGE_INPUTS; i++) {
            inputs.add(FloatStream.of(new FloatIterator() {
                @Override
                public boolean hasNext() {
                    emptyHasNextCalls.incrementAndGet();
                    return false;
                }

                @Override
                public float nextFloat() {
                    throw new NoSuchElementException();
                }
            }));
        }

        final float[] values = new float[1000];

        for (int i = 0; i < values.length; i++) {
            values[i] = i;
        }

        inputs.add(FloatStream.of(values));
        assertEquals(1000L, FloatStream.merge(inputs, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).count());
        assertPruned(emptyHasNextCalls);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // DoubleStream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testDoubleStreamDeferKeepsFailureAtomicAdvanceForHugeSkip() {
        // DoubleStream.defer keeps supportsFailureAtomicAdvance() so skip of a huge repeat is O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertTrue(DoubleStream.defer(() -> DoubleStream.repeat(42d, HUGE)).iteratorEx().supportsFailureAtomicAdvance());
            assertArrayEquals(new double[] { 42d }, DoubleStream.defer(() -> DoubleStream.repeat(42d, HUGE)).skip(HUGE - 1).toArray());
        });
    }

    @Test
    public void testDoubleStreamOfDirectBufferBulkToArrayAndToListFromPosition() {
        // DoubleStream.of(direct DoubleBuffer) bulk toArray()/toList() from the position, and an empty direct buffer
        final DoubleBuffer direct = ByteBuffer.allocateDirect(4 * Double.BYTES).asDoubleBuffer();
        direct.put(new double[] { 10d, 20.5d, 30d, -0.0d }).flip().position(1);
        assertTrue(direct.isDirect());
        assertFalse(direct.hasArray());
        assertArrayEquals(new double[] { 20.5d, 30d, -0.0d }, DoubleStream.of(direct).toArray());
        assertArrayEquals(new double[] { 20.5d, 30d, -0.0d }, DoubleStream.of(direct).toDoubleList().toArray());
        assertArrayEquals(new double[] { 30d, -0.0d }, DoubleStream.of(direct).skip(1).toArray());
        assertEquals(1, direct.position());

        final DoubleBuffer emptyDirect = ByteBuffer.allocateDirect(2 * Double.BYTES).asDoubleBuffer();
        emptyDirect.limit(0);
        assertArrayEquals(new double[0], DoubleStream.of(emptyDirect).toArray());
        assertEquals(0, DoubleStream.of(emptyDirect).toDoubleList().size());
    }

    @Test
    public void testDoubleStreamOversizedRepeatToListFailsFast() {
        // DoubleStream.repeat(...).toDoubleList() rejects more than MAX_ARRAY_SIZE elements in O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertThrows(IllegalStateException.class, () -> DoubleStream.repeat(1d, OVERSIZED).toDoubleList());
            assertThrows(IllegalStateException.class, () -> DoubleStream.repeat(1d, OVERSIZED).toArray());
        });
    }

    @Test
    public void testDoubleStreamSparseAlignedFlattenToArrayFailsFast() {
        // DoubleStream.flatten(a, valueForAlignment, false).toArray() rejects an oversized aligned total in O(1)
        final double[][] hugeSparse = new double[1_000_000][];
        hugeSparse[0] = new double[3_000];
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> DoubleStream.flatten(hugeSparse, 0d, false).toArray()));
    }

    @Test
    public void testDoubleStreamAlignedHorizontalFlattenToArrayAndToListAfterSkip() {
        // DoubleStream.flatten(a, valueForAlignment, false) bulk toList() fresh and after a partial advance
        final double[][] mat = { { 1d, 2d }, null, { 3d, 4d, 5d } };
        assertArrayEquals(new double[] { 1d, 2d, 9d, 9d, 9d, 9d, 3d, 4d, 5d }, DoubleStream.flatten(mat, 9d, false).toArray());
        assertArrayEquals(new double[] { 2d, 9d, 9d, 9d, 9d, 3d, 4d, 5d }, DoubleStream.flatten(mat, 9d, false).skip(1).toDoubleList().toArray());
        assertArrayEquals(new double[] { 9d, 3d, 4d, 5d }, DoubleStream.flatten(mat, 9d, false).skip(5).toArray());
    }

    @Test
    public void testDoubleStreamJaggedVerticalFlattenSingleNonEmptyRow() {
        // DoubleStream.flatten(a, true) with a single non-empty row returns that row directly
        final double[][] oneRow = new double[100][];
        oneRow[57] = new double[] { 7d, 8d, 9d };
        assertArrayEquals(new double[] { 7d, 8d, 9d }, DoubleStream.flatten(oneRow, true).toArray());
        assertEquals(3L, DoubleStream.flatten(oneRow, true).count());
    }

    @Test
    public void testDoubleStreamConcatArraysWithNullAndEmptySupportsFailureAtomicAdvance() {
        // DoubleStream.concat(double[]...) supports failure-atomic bulk advance across null/empty arrays
        final DoubleIteratorEx iter = DoubleStream.concat(new double[] { 1d, 2d }, null, new double[0], new double[] { 3d, 4d, 5d }).iteratorEx();
        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(3);
        assertArrayEquals(new double[] { 4d, 5d }, iter.toArray());
        assertArrayEquals(new double[] { 3d }, DoubleStream.concat(new double[] { 1d, 2d }, null, new double[0], new double[] { 3d }).skip(2).toArray());
    }

    @Test
    public void testDoubleStreamConcatListCountRecoversAfterFailure() {
        // DoubleStream.concat(List<double[]>).count() failure recovery never corrupts cur/cursor into a negative count
        final DoubleIteratorEx iter = DoubleStream.concat(flakyChunks(new double[] { 1d, 2d, 3d, 4d, 5d }, new double[] { 10d }, new double[] { 20d, 30d }))
                .iteratorEx();

        for (int i = 0; i < 4; i++) {
            iter.nextDouble();
        }

        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(2L, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testDoubleStreamNestedConcatFortyLevelsIsLinear() {
        // DoubleStream.concat(Collection) caches availability so 40 nested levels run in O(depth), not O(2^depth)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            DoubleStream nested = DoubleStream.of(0d);

            for (int i = 1; i <= 40; i++) {
                nested = DoubleStream.concat(nested, DoubleStream.of((double) i));
            }

            assertEquals(41L, nested.count());
        });
    }

    @Test
    public void testDoubleStreamMergeCollectionPrunesExhaustedInputs() {
        // DoubleStream.merge(Collection, selector) prunes exhausted inputs once instead of probing them per element
        final AtomicInteger emptyHasNextCalls = new AtomicInteger();
        final List<DoubleStream> inputs = new ArrayList<>();

        for (int i = 0; i < EMPTY_MERGE_INPUTS; i++) {
            inputs.add(DoubleStream.of(new DoubleIterator() {
                @Override
                public boolean hasNext() {
                    emptyHasNextCalls.incrementAndGet();
                    return false;
                }

                @Override
                public double nextDouble() {
                    throw new NoSuchElementException();
                }
            }));
        }

        final double[] values = new double[1000];

        for (int i = 0; i < values.length; i++) {
            values[i] = i;
        }

        inputs.add(DoubleStream.of(values));
        assertEquals(1000L, DoubleStream.merge(inputs, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).count());
        assertPruned(emptyHasNextCalls);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ShortStream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testShortStreamDeferKeepsFailureAtomicAdvanceForHugeSkip() {
        // ShortStream.defer keeps supportsFailureAtomicAdvance() so skip of a huge repeat is O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertTrue(ShortStream.defer(() -> ShortStream.repeat((short) 42, HUGE)).iteratorEx().supportsFailureAtomicAdvance());
            assertArrayEquals(new short[] { 42 }, ShortStream.defer(() -> ShortStream.repeat((short) 42, HUGE)).skip(HUGE - 1).toArray());
        });
    }

    @Test
    public void testShortStreamOfDirectBufferBulkToArrayAndToListFromPosition() {
        // ShortStream.of(direct ShortBuffer) bulk toArray()/toList() from the position, and an empty direct buffer
        final ShortBuffer direct = ByteBuffer.allocateDirect(4 * Short.BYTES).asShortBuffer();
        direct.put(new short[] { 10, 20, 30, -40 }).flip().position(1);
        assertTrue(direct.isDirect());
        assertFalse(direct.hasArray());
        assertArrayEquals(new short[] { 20, 30, -40 }, ShortStream.of(direct).toArray());
        assertArrayEquals(new short[] { 20, 30, -40 }, ShortStream.of(direct).toShortList().toArray());
        assertArrayEquals(new short[] { 30, -40 }, ShortStream.of(direct).skip(1).toArray());
        assertEquals(1, direct.position());

        final ShortBuffer emptyDirect = ByteBuffer.allocateDirect(4 * Short.BYTES).asShortBuffer();
        emptyDirect.limit(0);
        assertArrayEquals(new short[0], ShortStream.of(emptyDirect).toArray());
        assertEquals(0, ShortStream.of(emptyDirect).toShortList().size());
    }

    @Test
    public void testShortStreamOversizedRepeatToListFailsFast() {
        // ShortStream.repeat(...).toShortList() rejects more than MAX_ARRAY_SIZE elements in O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertThrows(IllegalStateException.class, () -> ShortStream.repeat((short) 1, OVERSIZED).toShortList());
            assertThrows(IllegalStateException.class, () -> ShortStream.repeat((short) 1, OVERSIZED).toArray());
        });
    }

    @Test
    public void testShortStreamSparseAlignedFlattenToArrayFailsFast() {
        // ShortStream.flatten(a, valueForAlignment, false).toArray() rejects an oversized aligned total in O(1)
        final short[][] hugeSparse = new short[1_000_000][];
        hugeSparse[0] = new short[3_000];
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> ShortStream.flatten(hugeSparse, (short) 0, false).toArray()));
    }

    @Test
    public void testShortStreamAlignedHorizontalFlattenToArrayAndToListAfterSkip() {
        // ShortStream.flatten(a, valueForAlignment, false) bulk toList() fresh and after a partial advance
        final short[][] mat = { { 1, 2 }, null, { 3, 4, 5 } };
        assertArrayEquals(new short[] { 1, 2, 9, 9, 9, 9, 3, 4, 5 }, ShortStream.flatten(mat, (short) 9, false).toArray());
        assertArrayEquals(new short[] { 2, 9, 9, 9, 9, 3, 4, 5 }, ShortStream.flatten(mat, (short) 9, false).skip(1).toShortList().toArray());
        assertArrayEquals(new short[] { 9, 3, 4, 5 }, ShortStream.flatten(mat, (short) 9, false).skip(5).toArray());
    }

    @Test
    public void testShortStreamJaggedVerticalFlattenSingleNonEmptyRow() {
        // ShortStream.flatten(a, true) with a single non-empty row returns that row directly
        final short[][] oneRow = new short[100][];
        oneRow[57] = new short[] { 7, 8, 9 };
        assertArrayEquals(new short[] { 7, 8, 9 }, ShortStream.flatten(oneRow, true).toArray());
        assertEquals(3L, ShortStream.flatten(oneRow, true).count());
    }

    @Test
    public void testShortStreamConcatArraysWithNullAndEmptySupportsFailureAtomicAdvance() {
        // ShortStream.concat(short[]...) supports failure-atomic bulk advance across null/empty arrays
        final ShortIteratorEx iter = ShortStream.concat(new short[] { 1, 2 }, null, new short[0], new short[] { 3, 4, 5 }).iteratorEx();
        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(3);
        assertArrayEquals(new short[] { 4, 5 }, iter.toArray());
        assertArrayEquals(new short[] { 3 }, ShortStream.concat(new short[] { 1, 2 }, null, new short[0], new short[] { 3 }).skip(2).toArray());
    }

    @Test
    public void testShortStreamConcatListCountRecoversAfterFailure() {
        // ShortStream.concat(List<short[]>).count() failure recovery never corrupts cur/cursor into a negative count
        final ShortIteratorEx iter = ShortStream.concat(flakyChunks(new short[] { 1, 2, 3, 4, 5 }, new short[] { 10 }, new short[] { 20, 30 })).iteratorEx();

        for (int i = 0; i < 4; i++) {
            iter.nextShort();
        }

        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(2L, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testShortStreamNestedConcatFortyLevelsIsLinear() {
        // ShortStream.concat(Collection) caches availability so 40 nested levels run in O(depth), not O(2^depth)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            ShortStream nested = ShortStream.of((short) 0);

            for (int i = 1; i <= 40; i++) {
                nested = ShortStream.concat(nested, ShortStream.of((short) i));
            }

            assertEquals(41L, nested.count());
        });
    }

    @Test
    public void testShortStreamMergeCollectionPrunesExhaustedInputs() {
        // ShortStream.merge(Collection, selector) prunes exhausted inputs once instead of probing them per element
        final AtomicInteger emptyHasNextCalls = new AtomicInteger();
        final List<ShortStream> inputs = new ArrayList<>();

        for (int i = 0; i < EMPTY_MERGE_INPUTS; i++) {
            inputs.add(ShortStream.of(new ShortIterator() {
                @Override
                public boolean hasNext() {
                    emptyHasNextCalls.incrementAndGet();
                    return false;
                }

                @Override
                public short nextShort() {
                    throw new NoSuchElementException();
                }
            }));
        }

        inputs.add(ShortStream.range((short) 0, (short) 1000));
        assertEquals(1000L, ShortStream.merge(inputs, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).count());
        assertPruned(emptyHasNextCalls);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // CharStream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCharStreamDeferKeepsFailureAtomicAdvanceForHugeSkip() {
        // CharStream.defer keeps supportsFailureAtomicAdvance() so skip of a huge repeat is O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertTrue(CharStream.defer(() -> CharStream.repeat('x', HUGE)).iteratorEx().supportsFailureAtomicAdvance());
            assertArrayEquals(new char[] { 'x' }, CharStream.defer(() -> CharStream.repeat('x', HUGE)).skip(HUGE - 1).toArray());
        });
    }

    @Test
    public void testCharStreamOfDirectBufferBulkToArrayAndToListFromPosition() {
        // CharStream.of(direct CharBuffer) bulk toArray()/toList() from the position, and an empty direct buffer
        final CharBuffer direct = ByteBuffer.allocateDirect(4 * Character.BYTES).asCharBuffer();
        direct.put(new char[] { 'a', 'b', 'c', '￿' }).flip().position(1);
        assertTrue(direct.isDirect());
        assertFalse(direct.hasArray());
        assertArrayEquals(new char[] { 'b', 'c', '￿' }, CharStream.of(direct).toArray());
        assertArrayEquals(new char[] { 'b', 'c', '￿' }, CharStream.of(direct).toCharList().toArray());
        assertArrayEquals(new char[] { 'c', '￿' }, CharStream.of(direct).skip(1).toArray());
        assertEquals(1, direct.position());

        final CharBuffer emptyDirect = ByteBuffer.allocateDirect(4 * Character.BYTES).asCharBuffer();
        emptyDirect.limit(0);
        assertArrayEquals(new char[0], CharStream.of(emptyDirect).toArray());
        assertEquals(0, CharStream.of(emptyDirect).toCharList().size());
    }

    @Test
    public void testCharStreamOversizedRepeatToListFailsFast() {
        // CharStream.repeat(...).toCharList() rejects more than MAX_ARRAY_SIZE elements in O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertThrows(IllegalStateException.class, () -> CharStream.repeat('x', OVERSIZED).toCharList());
            assertThrows(IllegalStateException.class, () -> CharStream.repeat('x', OVERSIZED).toArray());
        });
    }

    @Test
    public void testCharStreamSparseAlignedFlattenToArrayFailsFast() {
        // CharStream.flatten(a, valueForAlignment, false).toArray() rejects an oversized aligned total in O(1)
        final char[][] hugeSparse = new char[1_000_000][];
        hugeSparse[0] = new char[3_000];
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> CharStream.flatten(hugeSparse, ' ', false).toArray()));
    }

    @Test
    public void testCharStreamAlignedHorizontalFlattenToArrayAndToListAfterSkip() {
        // CharStream.flatten(a, valueForAlignment, false) bulk toList() fresh and after a partial advance
        final char[][] mat = { { 'a', 'b' }, null, { 'c', 'd', 'e' } };
        assertArrayEquals(new char[] { 'a', 'b', '_', '_', '_', '_', 'c', 'd', 'e' }, CharStream.flatten(mat, '_', false).toArray());
        assertArrayEquals(new char[] { 'b', '_', '_', '_', '_', 'c', 'd', 'e' }, CharStream.flatten(mat, '_', false).skip(1).toCharList().toArray());
        assertArrayEquals(new char[] { '_', 'c', 'd', 'e' }, CharStream.flatten(mat, '_', false).skip(5).toArray());
    }

    @Test
    public void testCharStreamJaggedVerticalFlattenSingleNonEmptyRow() {
        // CharStream.flatten(a, true) with a single non-empty row returns that row directly
        final char[][] oneRow = new char[100][];
        oneRow[57] = new char[] { 'x', 'y', 'z' };
        assertArrayEquals(new char[] { 'x', 'y', 'z' }, CharStream.flatten(oneRow, true).toArray());
        assertEquals(3L, CharStream.flatten(oneRow, true).count());
    }

    @Test
    public void testCharStreamConcatArraysWithNullAndEmptySupportsFailureAtomicAdvance() {
        // CharStream.concat(char[]...) supports failure-atomic bulk advance across null/empty arrays
        final CharIteratorEx iter = CharStream.concat(new char[] { 'a', 'b' }, null, new char[0], new char[] { 'c', 'd', 'e' }).iteratorEx();
        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(3);
        assertArrayEquals(new char[] { 'd', 'e' }, iter.toArray());
        assertArrayEquals(new char[] { 'c' }, CharStream.concat(new char[] { 'a', 'b' }, null, new char[0], new char[] { 'c' }).skip(2).toArray());
    }

    @Test
    public void testCharStreamConcatListCountRecoversAfterFailure() {
        // CharStream.concat(List<char[]>).count() failure recovery never corrupts cur/cursor into a negative count
        final CharIteratorEx iter = CharStream.concat(flakyChunks(new char[] { 'a', 'b', 'c', 'd', 'e' }, new char[] { 'k' }, new char[] { 'u', 'v' }))
                .iteratorEx();

        for (int i = 0; i < 4; i++) {
            iter.nextChar();
        }

        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(2L, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testCharStreamNestedConcatFortyLevelsIsLinear() {
        // CharStream.concat(Collection) caches availability so 40 nested levels run in O(depth), not O(2^depth)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            CharStream nested = CharStream.of('0');

            for (int i = 1; i <= 40; i++) {
                nested = CharStream.concat(nested, CharStream.of((char) ('0' + i)));
            }

            assertEquals(41L, nested.count());
        });
    }

    @Test
    public void testCharStreamMergeCollectionPrunesExhaustedInputs() {
        // CharStream.merge(Collection, selector) prunes exhausted inputs once instead of probing them per element
        final AtomicInteger emptyHasNextCalls = new AtomicInteger();
        final List<CharStream> inputs = new ArrayList<>();

        for (int i = 0; i < EMPTY_MERGE_INPUTS; i++) {
            inputs.add(CharStream.of(new CharIterator() {
                @Override
                public boolean hasNext() {
                    emptyHasNextCalls.incrementAndGet();
                    return false;
                }

                @Override
                public char nextChar() {
                    throw new NoSuchElementException();
                }
            }));
        }

        inputs.add(CharStream.range((char) 0, (char) 1000));
        assertEquals(1000L, CharStream.merge(inputs, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).count());
        assertPruned(emptyHasNextCalls);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ByteStream
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testByteStreamDeferKeepsFailureAtomicAdvanceForHugeSkip() {
        // ByteStream.defer keeps supportsFailureAtomicAdvance() so skip of a huge repeat is O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertTrue(ByteStream.defer(() -> ByteStream.repeat((byte) 42, HUGE)).iteratorEx().supportsFailureAtomicAdvance());
            assertArrayEquals(new byte[] { 42 }, ByteStream.defer(() -> ByteStream.repeat((byte) 42, HUGE)).skip(HUGE - 1).toArray());
        });
    }

    @Test
    public void testByteStreamOfDirectBufferBulkToArrayAndToListFromPosition() {
        // ByteStream.of(direct ByteBuffer) bulk toArray()/toList() from the position, and an empty direct buffer
        final ByteBuffer direct = ByteBuffer.allocateDirect(4);
        direct.put(new byte[] { 10, 20, 30, -40 }).flip().position(1);
        assertTrue(direct.isDirect());
        assertArrayEquals(new byte[] { 20, 30, -40 }, ByteStream.of(direct).toArray());
        assertArrayEquals(new byte[] { 20, 30, -40 }, ByteStream.of(direct).toByteList().toArray());
        assertArrayEquals(new byte[] { 30, -40 }, ByteStream.of(direct).skip(1).toArray());
        assertEquals(1, direct.position());

        final ByteBuffer emptyDirect = ByteBuffer.allocateDirect(16);
        emptyDirect.limit(0);
        assertArrayEquals(new byte[0], ByteStream.of(emptyDirect).toArray());
        assertEquals(0, ByteStream.of(emptyDirect).toByteList().size());
    }

    @Test
    public void testByteStreamOversizedRepeatToListFailsFast() {
        // ByteStream.repeat(...).toByteList() rejects more than MAX_ARRAY_SIZE elements in O(1)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertThrows(IllegalStateException.class, () -> ByteStream.repeat((byte) 1, OVERSIZED).toByteList());
            assertThrows(IllegalStateException.class, () -> ByteStream.repeat((byte) 1, OVERSIZED).toArray());
        });
    }

    @Test
    public void testByteStreamSparseAlignedFlattenToArrayFailsFast() {
        // ByteStream.flatten(a, valueForAlignment, false).toArray() rejects an oversized aligned total in O(1)
        final byte[][] hugeSparse = new byte[1_000_000][];
        hugeSparse[0] = new byte[3_000];
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> ByteStream.flatten(hugeSparse, (byte) 0, false).toArray()));
    }

    @Test
    public void testByteStreamAlignedHorizontalFlattenToArrayAndToListAfterSkip() {
        // ByteStream.flatten(a, valueForAlignment, false) bulk toList() fresh and after a partial advance
        final byte[][] mat = { { 1, 2 }, null, { 3, 4, 5 } };
        assertArrayEquals(new byte[] { 1, 2, 9, 9, 9, 9, 3, 4, 5 }, ByteStream.flatten(mat, (byte) 9, false).toArray());
        assertArrayEquals(new byte[] { 2, 9, 9, 9, 9, 3, 4, 5 }, ByteStream.flatten(mat, (byte) 9, false).skip(1).toByteList().toArray());
        assertArrayEquals(new byte[] { 9, 3, 4, 5 }, ByteStream.flatten(mat, (byte) 9, false).skip(5).toArray());
    }

    @Test
    public void testByteStreamJaggedVerticalFlattenSingleNonEmptyRow() {
        // ByteStream.flatten(a, true) with a single non-empty row returns that row directly
        final byte[][] oneRow = new byte[100][];
        oneRow[57] = new byte[] { 7, 8, 9 };
        assertArrayEquals(new byte[] { 7, 8, 9 }, ByteStream.flatten(oneRow, true).toArray());
        assertEquals(3L, ByteStream.flatten(oneRow, true).count());
    }

    @Test
    public void testByteStreamConcatArraysWithNullAndEmptySupportsFailureAtomicAdvance() {
        // ByteStream.concat(byte[]...) supports failure-atomic bulk advance across null/empty arrays
        final ByteIteratorEx iter = ByteStream.concat(new byte[] { 1, 2 }, null, new byte[0], new byte[] { 3, 4, 5 }).iteratorEx();
        assertTrue(iter.supportsFailureAtomicAdvance());
        iter.advance(3);
        assertArrayEquals(new byte[] { 4, 5 }, iter.toArray());
        assertArrayEquals(new byte[] { 3 }, ByteStream.concat(new byte[] { 1, 2 }, null, new byte[0], new byte[] { 3 }).skip(2).toArray());
    }

    @Test
    public void testByteStreamConcatListCountRecoversAfterFailure() {
        // ByteStream.concat(List<byte[]>).count() failure recovery never corrupts cur/cursor into a negative count
        final ByteIteratorEx iter = ByteStream.concat(flakyChunks(new byte[] { 1, 2, 3, 4, 5 }, new byte[] { 10 }, new byte[] { 20, 30 })).iteratorEx();

        for (int i = 0; i < 4; i++) {
            iter.nextByte();
        }

        assertThrows(IllegalStateException.class, iter::count);
        assertEquals(2L, iter.count());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testByteStreamNestedConcatFortyLevelsIsLinear() {
        // ByteStream.concat(Collection) caches availability so 40 nested levels run in O(depth), not O(2^depth)
        assertTimeoutPreemptively(TIMEOUT, () -> {
            ByteStream nested = ByteStream.of((byte) 0);

            for (int i = 1; i <= 40; i++) {
                nested = ByteStream.concat(nested, ByteStream.of((byte) i));
            }

            assertEquals(41L, nested.count());
        });
    }

    @Test
    public void testByteStreamMergeCollectionPrunesExhaustedInputs() {
        // ByteStream.merge(Collection, selector) prunes exhausted inputs once instead of probing them per element
        final AtomicInteger emptyHasNextCalls = new AtomicInteger();
        final List<ByteStream> inputs = new ArrayList<>();

        for (int i = 0; i < EMPTY_MERGE_INPUTS; i++) {
            inputs.add(ByteStream.of(new ByteIterator() {
                @Override
                public boolean hasNext() {
                    emptyHasNextCalls.incrementAndGet();
                    return false;
                }

                @Override
                public byte nextByte() {
                    throw new NoSuchElementException();
                }
            }));
        }

        final byte[] values = new byte[1000];

        for (int i = 0; i < values.length; i++) {
            values[i] = (byte) (i / 8 - 64);
        }

        inputs.add(ByteStream.of(values));
        assertEquals(1000L, ByteStream.merge(inputs, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).count());
        assertPruned(emptyHasNextCalls);
    }
}
