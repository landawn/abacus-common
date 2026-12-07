package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.function.FloatBiFunction;

/**
 * Deep review 2026-11-30, group G34 (FloatStream.java): pins the behaviour of the static factories implemented in
 * FloatStream and the statements its Javadoc makes about them.
 */
public class DeepReview20261130G34Test extends TestBase {

    private static final FloatBiFunction<MergeResult> ASCENDING = (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;

    private static void assertSameBits(final float[] expected, final float[] actual, final String message) {
        assertEquals(expected.length, actual.length, message + ": length, expected " + Arrays.toString(expected) + " but was " + Arrays.toString(actual));

        for (int i = 0; i < expected.length; i++) {
            assertEquals(Float.floatToRawIntBits(expected[i]), Float.floatToRawIntBits(actual[i]),
                    message + ": index " + i + ", expected " + Arrays.toString(expected) + " but was " + Arrays.toString(actual));
        }
    }

    private static float[] drain(final FloatIteratorEx iter) {
        final FloatList list = new FloatList();

        while (iter.hasNext()) {
            list.add(iter.nextFloat());
        }

        assertThrows(NoSuchElementException.class, iter::nextFloat);

        return list.trimToSize().toArray();
    }

    /**
     * Compares every bulk path of the iterator behind {@code source} (advance, count, toArray, toList, and the stream's
     * skip/limit) with a plain hasNext()/nextFloat() walk of a fresh instance.
     */
    private static void assertBulkPathsMatchElementwiseWalk(final String label, final Supplier<FloatStream> source, final Random rnd) {
        final float[] full = drain(source.get().iteratorEx());

        for (int round = 0; round < 8; round++) {
            final int consumed = rnd.nextInt(full.length + 1);
            final long advanced = round < 2 ? 0 : rnd.nextInt(full.length + 3);
            final FloatIteratorEx iter = source.get().iteratorEx();

            for (int i = 0; i < consumed; i++) {
                iter.nextFloat();
            }

            iter.advance(advanced);
            iter.advance(0);
            iter.advance(-1);

            final float[] expected = Arrays.copyOfRange(full, (int) Math.min(full.length, consumed + advanced), full.length);
            final String message = label + " consumed=" + consumed + " advanced=" + advanced + " mode=" + (round % 4);

            switch (round % 4) {
                case 0:
                    assertSameBits(expected, iter.toArray(), message);
                    break;
                case 1:
                    assertSameBits(expected, iter.toList().trimToSize().toArray(), message);
                    break;
                case 2:
                    assertEquals(expected.length, iter.count(), message);
                    break;
                default:
                    assertSameBits(expected, drain(iter), message);
                    break;
            }

            assertFalse(iter.hasNext(), message);
            assertEquals(0, iter.count(), message);
            assertEquals(0, iter.toArray().length, message);
            assertEquals(0, iter.toList().size(), message);
        }

        for (int round = 0; round < 3; round++) {
            final int skip = rnd.nextInt(full.length + 3);
            final int limit = rnd.nextInt(full.length + 3);
            final int from = Math.min(full.length, skip);
            final float[] expected = Arrays.copyOfRange(full, from, Math.min(full.length, from + limit));
            final String message = label + " skip=" + skip + " limit=" + limit;

            assertSameBits(expected, source.get().skip(skip).limit(limit).toArray(), message);
            assertSameBits(expected, source.get().skip(skip).limit(limit).toFloatList().trimToSize().toArray(), message);
            assertEquals(full.length - from, source.get().skip(skip).count(), message);
        }
    }

    private static float[][] randomRows(final Random rnd, final boolean jagged) {
        final float[][] rows = new float[rnd.nextInt(9)][];
        int value = 1;

        for (int i = 0; i < rows.length; i++) {
            if (rnd.nextInt(8) == 0) {
                continue; // a null row
            }

            final int len = jagged ? (rnd.nextInt(6) == 0 ? rnd.nextInt(90) : rnd.nextInt(3)) : rnd.nextInt(6);
            rows[i] = new float[len];

            for (int j = 0; j < len; j++) {
                rows[i][j] = rnd.nextInt(9) == 0 ? -0f : value++;
            }
        }

        return rows;
    }

    private static float[] columnMajor(final float[][] rows, final boolean padded, final float pad) {
        int maxLen = 0;

        for (final float[] row : rows) {
            maxLen = Math.max(maxLen, row == null ? 0 : row.length);
        }

        final FloatList list = new FloatList();

        for (int col = 0; col < maxLen; col++) {
            for (final float[] row : rows) {
                if (row != null && col < row.length) {
                    list.add(row[col]);
                } else if (padded) {
                    list.add(pad);
                }
            }
        }

        return list.trimToSize().toArray();
    }

    private static float[] rowMajor(final float[][] rows, final boolean padded, final float pad) {
        int maxLen = 0;

        for (final float[] row : rows) {
            maxLen = Math.max(maxLen, row == null ? 0 : row.length);
        }

        final FloatList list = new FloatList();

        for (final float[] row : rows) {
            for (int col = 0; col < (padded ? maxLen : row == null ? 0 : row.length); col++) {
                list.add(row != null && col < row.length ? row[col] : pad);
            }
        }

        return list.trimToSize().toArray();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // prepend / append / appendIfEmpty with no elements (Javadoc: "this stream itself")

    @Test
    public void testAppendIfEmptyWithoutElementsReturnsThisStream() {
        final FloatStream arrayBacked = FloatStream.of(1f, 2f);

        assertSame(arrayBacked, arrayBacked.appendIfEmpty());
        assertSame(arrayBacked, arrayBacked.appendIfEmpty((float[]) null));
        assertSame(arrayBacked, arrayBacked.append());
        assertSame(arrayBacked, arrayBacked.prepend((float[]) null));
        assertArrayEquals(new float[] { 1f, 2f }, arrayBacked.toArray());

        final FloatStream iteratorBacked = FloatStream.of(1f, 2f).map(f -> f + 1);

        assertSame(iteratorBacked, iteratorBacked.appendIfEmpty(new float[0]));
        assertArrayEquals(new float[] { 2f, 3f }, iteratorBacked.toArray());

        assertArrayEquals(new float[] { 7f }, FloatStream.empty().appendIfEmpty(7f).toArray());
        assertArrayEquals(new float[] { 1f }, FloatStream.of(1f).appendIfEmpty(7f).toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // of(...)

    @Test
    public void testOfArrayIsNotCopiedAndNullIsEmpty() {
        final float[] a = { 1f, 2f, 3f };
        final FloatStream whole = FloatStream.of(a);
        final FloatStream range = FloatStream.of(a, 1, 3);

        a[1] = 7f;
        a[2] = 9f;

        assertArrayEquals(new float[] { 1f, 7f, 9f }, whole.toArray());
        assertArrayEquals(new float[] { 7f, 9f }, range.toArray());

        assertEquals(0, FloatStream.of((float[]) null).count());
        assertEquals(0, FloatStream.of().count());
        assertEquals(0, FloatStream.of((float[]) null, 0, 0).count());
        assertEquals(0, FloatStream.of(a, 3, 3).count());

        assertThrows(IndexOutOfBoundsException.class, () -> FloatStream.of((float[]) null, 0, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> FloatStream.of(a, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> FloatStream.of(a, 2, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> FloatStream.of(a, 0, 4));
    }

    @Test
    public void testOfBoxedSourcesUnboxNullElementsToZero() {
        final Float[] boxed = { 1.5f, null, 3.5f };

        assertArrayEquals(new float[] { 1.5f, 0f, 3.5f }, FloatStream.of(boxed).toArray());
        assertArrayEquals(new float[] { 0f, 3.5f }, FloatStream.of(boxed, 1, 3).toArray());
        assertArrayEquals(new float[] { 1.5f, 0f }, FloatStream.of(Arrays.asList(1.5f, null)).toArray());

        assertEquals(0, FloatStream.of((Float[]) null).count());
        assertEquals(0, FloatStream.of((Float[]) null, 0, 0).count());
        assertEquals(0, FloatStream.of((Collection<Float>) null).count());
        assertEquals(0, FloatStream.ofNullable(null).count());
        assertArrayEquals(new float[] { 2.5f }, FloatStream.ofNullable(2.5f).toArray());

        assertThrows(IndexOutOfBoundsException.class, () -> FloatStream.of((Float[]) null, 0, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> FloatStream.of(boxed, 2, 1));

        // the value the Javadoc example of of(Float[]) states
        assertEquals(61.599998474121094d, FloatStream.of(new Float[] { 10.5f, 20.3f, 30.8f }).sum());
    }

    @Test
    public void testOfDirectBufferIsFixedWindowAndLiveView() {
        final FloatBuffer buf = ByteBuffer.allocateDirect(10 * Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();

        for (int i = 0; i < 10; i++) {
            buf.put(i, i);
        }

        assertFalse(buf.hasArray());
        buf.position(2).limit(8);

        final FloatStream stream = FloatStream.of(buf);

        assertEquals(2, buf.position());
        assertEquals(8, buf.limit());

        // a later limit()/position() change does not move the window; a write is seen by elements not read yet
        buf.put(5, 55f);
        buf.limit(3);
        buf.position(3);

        assertArrayEquals(new float[] { 2f, 3f, 4f, 55f, 6f, 7f }, stream.toArray());
        assertEquals(3, buf.position());
        assertEquals(3, buf.limit());

        buf.clear();
        buf.put(5, 5f);
        buf.position(2).limit(8);

        assertEquals(6, FloatStream.of(buf).count());
        assertEquals(2, FloatStream.of(buf).skip(4).count());
        assertArrayEquals(new float[] { 6f, 7f }, FloatStream.of(buf).skip(4).toArray());
        assertArrayEquals(new float[] { 3f, 4f }, FloatStream.of(buf).skip(1).limit(2).toFloatList().toArray());
        assertEquals(0, FloatStream.of(buf).skip(6).toArray().length);
        assertEquals(0, FloatStream.of(buf).skip(600).count());
        assertEquals(2, buf.position());
        assertEquals(8, buf.limit());

        buf.position(8);
        assertEquals(0, FloatStream.of(buf).count());
        assertEquals(0, FloatStream.of(buf).toArray().length);
        assertEquals(0, FloatStream.of((FloatBuffer) null).count());

        final Random rnd = new Random(34);
        buf.position(1).limit(9);
        assertBulkPathsMatchElementwiseWalk("direct buffer", () -> FloatStream.of(buf), rnd);

        final FloatBuffer readOnly = FloatBuffer.wrap(new float[] { 1f, 2f, 3f, 4f, 5f, 6f }, 1, 4).asReadOnlyBuffer();
        assertFalse(readOnly.hasArray());
        assertArrayEquals(new float[] { 2f, 3f, 4f, 5f }, FloatStream.of(readOnly).toArray());
        assertBulkPathsMatchElementwiseWalk("read-only buffer", () -> FloatStream.of(readOnly), rnd);
    }

    @Test
    public void testOfArrayBackedBufferHonoursArrayOffset() {
        final float[] backing = { 1f, 2f, 3f, 4f, 5f, 6f, 7f };
        final FloatBuffer slice = FloatBuffer.wrap(backing, 2, 4).slice(); // elements 3..6, arrayOffset 2

        assertTrue(slice.hasArray());
        assertEquals(2, slice.arrayOffset());

        slice.position(1);

        final FloatStream stream = FloatStream.of(slice);
        backing[4] = 50f; // live view of the backing array

        assertArrayEquals(new float[] { 4f, 50f, 6f }, stream.toArray());
        assertEquals(1, slice.position());
        assertEquals(2, FloatStream.of(slice).skip(1).count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatten

    @Test
    public void testFlattenTreatsNullArrayAndNullRowsAsEmpty() {
        final float[][] rows = { null, { 1f, 2f }, {}, null, { 3f } };

        assertArrayEquals(new float[] { 1f, 2f, 3f }, FloatStream.flatten(rows).toArray());
        assertArrayEquals(new float[] { 1f, 2f, 3f }, FloatStream.flatten(rows, false).toArray());
        assertArrayEquals(new float[] { 1f, 3f, 2f }, FloatStream.flatten(rows, true).toArray());

        assertEquals(0, FloatStream.flatten((float[][]) null).count());
        assertEquals(0, FloatStream.flatten((float[][]) null, true).count());
        assertEquals(0, FloatStream.flatten((float[][]) null, 9f, true).count());
        assertEquals(0, FloatStream.flatten(new float[][] { null, {} }, true).count());
        assertArrayEquals(new float[] { 1f, 2f }, FloatStream.flatten(new float[][] { { 1f, 2f } }, true).toArray());

        final float[][][] cube = { null, { { 1f }, null, { 2f, 3f } }, {} };

        assertArrayEquals(new float[] { 1f, 2f, 3f }, FloatStream.flatten(cube).toArray());
        assertEquals(0, FloatStream.flatten((float[][][]) null).count());
    }

    @Test
    public void testFlattenVerticallyWithOneLongRowAmongShortOnes() {
        // 40 rows * longest row 60 = 2400 positions for 98 elements: the jagged column-major walk
        final float[][] rows = new float[40][];
        int value = 1;

        for (int i = 0; i < rows.length; i++) {
            rows[i] = i == 7 ? new float[60] : i % 9 == 0 ? null : new float[i % 3];

            for (int j = 0; rows[i] != null && j < rows[i].length; j++) {
                rows[i][j] = value++;
            }
        }

        final float[] expected = columnMajor(rows, false, 0f);

        assertArrayEquals(expected, FloatStream.flatten(rows, true).toArray());
        assertArrayEquals(expected, drain(FloatStream.flatten(rows, true).iteratorEx()));
        assertEquals(expected.length, FloatStream.flatten(rows, true).count());
        assertArrayEquals(Arrays.copyOfRange(expected, 30, 45), FloatStream.flatten(rows, true).skip(30).limit(15).toArray());
        assertArrayEquals(Arrays.copyOfRange(expected, expected.length - 3, expected.length),
                FloatStream.flatten(rows, true).skip(expected.length - 3).toFloatList().toArray());
    }

    @Test
    public void testFlattenWithAlignmentPadsEveryRowToTheLongest() {
        final float[][] jagged = { { 1f, 2f }, { 3f, 4f, 5f }, null, { 6f } };

        assertArrayEquals(new float[] { 1f, 2f, -1f, 3f, 4f, 5f, -1f, -1f, -1f, 6f, -1f, -1f }, FloatStream.flatten(jagged, -1f, false).toArray());
        assertArrayEquals(new float[] { 1f, 3f, -1f, 6f, 2f, 4f, -1f, -1f, -1f, 5f, -1f, -1f }, FloatStream.flatten(jagged, -1f, true).toArray());
        assertEquals(jagged.length * 3, FloatStream.flatten(jagged, -1f, false).count());
        assertEquals(jagged.length * 3, FloatStream.flatten(jagged, -1f, true).count());

        assertArrayEquals(new float[] { 4f, 5f, -1f, -1f, -1f, 6f, -1f, -1f }, FloatStream.flatten(jagged, -1f, false).skip(4).toArray());
        assertArrayEquals(new float[] { 4f, -1f, -1f }, FloatStream.flatten(jagged, -1f, true).skip(5).limit(3).toArray());
        assertEquals(1, FloatStream.flatten(jagged, -1f, true).skip(11).count());
        assertEquals(0, FloatStream.flatten(jagged, -1f, false).skip(12).count());

        // nothing to align: a single row is returned as it is, and there is no padding when no row has an element
        assertArrayEquals(new float[] { 1f, 2f }, FloatStream.flatten(new float[][] { { 1f, 2f } }, 9f, true).toArray());
        assertEquals(0, FloatStream.flatten(new float[][] { null }, 9f, false).count());
        assertEquals(0, FloatStream.flatten(new float[][] { null, {} }, 9f, false).count());
        assertEquals(0, FloatStream.flatten(new float[][] { null, {} }, 9f, true).count());

        // the padding value keeps its bits (-0.0f is not replaced by the +0.0f a new array holds), in every path
        for (final float pad : new float[] { -0f, 0f, Float.NaN }) {
            for (final boolean vertically : new boolean[] { false, true }) {
                final float[] expected = vertically ? columnMajor(jagged, true, pad) : rowMajor(jagged, true, pad);

                assertSameBits(expected, FloatStream.flatten(jagged, pad, vertically).toArray(), "toArray pad=" + pad + " vertically=" + vertically);
                assertSameBits(expected, drain(FloatStream.flatten(jagged, pad, vertically).iteratorEx()), "walk pad=" + pad + " vertically=" + vertically);
                assertSameBits(Arrays.copyOfRange(expected, 2, expected.length), FloatStream.flatten(jagged, pad, vertically).skip(2).toFloatList().toArray(),
                        "skip pad=" + pad + " vertically=" + vertically);
            }
        }
    }

    @Test
    public void testFlattenBulkPathsMatchElementwiseWalk() {
        final Random rnd = new Random(20261130);

        for (int i = 0; i < 60; i++) {
            final float[][] rows = randomRows(rnd, i % 2 == 0);
            final String label = "#" + i + " " + Arrays.deepToString(rows);

            assertSameBits(rowMajor(rows, false, 0f), FloatStream.flatten(rows).toArray(), "flatten " + label);
            assertSameBits(columnMajor(rows, false, 0f), FloatStream.flatten(rows, true).toArray(), "flatten vertically " + label);

            assertBulkPathsMatchElementwiseWalk("flatten " + label, () -> FloatStream.flatten(rows), rnd);
            assertBulkPathsMatchElementwiseWalk("flatten(false) " + label, () -> FloatStream.flatten(rows, false), rnd);
            assertBulkPathsMatchElementwiseWalk("flatten(true) " + label, () -> FloatStream.flatten(rows, true), rnd);

            for (final float pad : new float[] { 0f, -0f, -1f }) {
                boolean hasElement = false;

                for (final float[] row : rows) {
                    hasElement |= row != null && row.length > 0;
                }

                if (rows.length > 1 && hasElement) {
                    assertSameBits(rowMajor(rows, true, pad), FloatStream.flatten(rows, pad, false).toArray(), "padded " + pad + " " + label);
                    assertSameBits(columnMajor(rows, true, pad), FloatStream.flatten(rows, pad, true).toArray(), "padded vertically " + pad + " " + label);
                }

                assertBulkPathsMatchElementwiseWalk("padded(false) " + pad + " " + label, () -> FloatStream.flatten(rows, pad, false), rnd);
                assertBulkPathsMatchElementwiseWalk("padded(true) " + pad + " " + label, () -> FloatStream.flatten(rows, pad, true), rnd);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // repeat / iterate / defer

    @Test
    public void testRepeatBulkOperations() {
        assertEquals(0, FloatStream.repeat(1f, 0).count());
        assertThrows(IllegalArgumentException.class, () -> FloatStream.repeat(1f, -1));

        assertTrue(FloatStream.repeat(1f, 3).isSorted());
        assertTrue(FloatStream.repeat(1f, 30).isSorted());
        assertFalse(FloatStream.repeat(Float.NaN, 3).isSorted());
        assertFalse(FloatStream.repeat(Float.NaN, 30).isSorted());

        assertSameBits(new float[] { -0f, -0f, -0f }, FloatStream.repeat(-0f, 3).toArray(), "small -0.0f");
        assertSameBits(new float[] { -0f, -0f, -0f }, FloatStream.repeat(-0f, 30).skip(27).toArray(), "large -0.0f");
        assertSameBits(new float[12], FloatStream.repeat(0f, 12).toArray(), "large +0.0f");
        assertTrue(FloatStream.repeat(Float.NaN, 12).allMatch(Float::isNaN));

        assertEquals(3, FloatStream.repeat(1f, Long.MAX_VALUE).skip(Long.MAX_VALUE - 3).count());
        assertArrayEquals(new float[] { 2f, 2f }, FloatStream.repeat(2f, Long.MAX_VALUE).limit(2).toArray());
        assertThrows(IllegalStateException.class, () -> FloatStream.repeat(1f, Long.MAX_VALUE).toArray());
        assertThrows(IllegalStateException.class, () -> FloatStream.repeat(1f, Integer.MAX_VALUE).toFloatList());

        final Random rnd = new Random(7);

        for (final int n : new int[] { 1, 9, 10, 11, 40 }) {
            assertBulkPathsMatchElementwiseWalk("repeat " + n, () -> FloatStream.repeat(3.5f, n), rnd);
        }
    }

    @Test
    public void testIterateWithPredicateDoesNotReapplyFunctionAfterPredicateFailure() {
        final AtomicInteger functionCalls = new AtomicInteger();
        final AtomicInteger predicateCalls = new AtomicInteger();

        final FloatIteratorEx iter = FloatStream.iterate(1f, x -> {
            if (predicateCalls.incrementAndGet() == 2) {
                throw new IllegalStateException("predicate");
            }

            return x < 4;
        }, x -> {
            functionCalls.incrementAndGet();
            return x + 1;
        }).iteratorEx();

        assertEquals(1f, iter.nextFloat());
        assertThrows(IllegalStateException.class, iter::hasNext); // f(1) = 2 was computed, the predicate failed on it
        assertEquals(1, functionCalls.get());
        assertEquals(2f, iter.nextFloat()); // the retry tests the same value again
        assertEquals(1, functionCalls.get());
        assertEquals(3f, iter.nextFloat());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextFloat);
        assertEquals(3, functionCalls.get()); // neither f nor the predicate runs again once the predicate returned false
        assertEquals(5, predicateCalls.get());
    }

    @Test
    public void testIterateWithSuppliersStopsAskingAfterFalse() {
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final FloatIteratorEx iter = FloatStream.iterate(() -> hasNextCalls.incrementAndGet() < 3, () -> 1f).iteratorEx();

        assertArrayEquals(new float[] { 1f, 1f }, drain(iter));
        assertFalse(iter.hasNext());
        assertEquals(3, hasNextCalls.get());

        final AtomicInteger hasNextCalls2 = new AtomicInteger();

        assertArrayEquals(new float[] { 0f, 0.5f, 1f, 1.5f }, FloatStream.iterate(0f, () -> hasNextCalls2.incrementAndGet() <= 4, x -> x + 0.5f).toArray());
        assertEquals(5, hasNextCalls2.get());
        assertArrayEquals(new float[] { 1f, 2f, 4f, 8f, 16f, 32f, 64f }, FloatStream.iterate(1f, x -> x < 100, x -> x * 2).toArray());
        assertEquals(0, FloatStream.iterate(100f, x -> x < 100, x -> x * 2).count());
    }

    @Test
    public void testDeferSupplierOutcomeIsMemoized() {
        final AtomicInteger calls = new AtomicInteger();
        final List<String> log = new ArrayList<>();

        // deep review 2026-11-30 (round 6, primitive defer): closing before any traversal no longer invokes the supplier,
        // as Stream.defer (it was invoked once so that the supplied stream could be closed: 1 call, [supplied closed])
        FloatStream.defer(() -> {
            calls.incrementAndGet();
            return FloatStream.of(1f, 2f).onClose(() -> log.add("supplied closed"));
        }).close();

        assertEquals(0, calls.get());
        assertEquals(Arrays.asList(), log);

        // once a traversal has started, the supplied stream is closed with the deferred one as before
        assertEquals(2, FloatStream.defer(() -> {
            calls.incrementAndGet();
            return FloatStream.of(1f, 2f).onClose(() -> log.add("supplied closed"));
        }).count());

        assertEquals(1, calls.get());
        assertEquals(Arrays.asList("supplied closed"), log);

        // a failure is final: the terminal operation's own close() does not invoke the supplier again
        calls.set(0);
        final FloatStream failing = FloatStream.defer(() -> {
            calls.incrementAndGet();
            throw new UnsupportedOperationException("supplier");
        });

        assertThrows(UnsupportedOperationException.class, failing::toArray);
        assertEquals(1, calls.get());

        // ... and (round 6, primitive defer) a failing supplier is not invoked by the close of a stream that was never
        // traversed, so it cannot fail that close any more (its failure propagated from close(), after 1 call)
        calls.set(0);
        final FloatStream failingOnClose = FloatStream.defer(() -> {
            calls.incrementAndGet();
            throw new UnsupportedOperationException("supplier");
        });

        failingOnClose.close();
        assertEquals(0, calls.get());

        assertEquals(0, FloatStream.defer(() -> null).count());
        assertEquals(2, FloatStream.defer(() -> FloatStream.of(1f, 2f, 3f)).skip(1).count());
        assertThrows(IllegalArgumentException.class, () -> FloatStream.defer(null));

        final FloatStream[] self = new FloatStream[1];
        self[0] = FloatStream.defer(() -> self[0]);
        assertThrows(IllegalStateException.class, () -> self[0].toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // concat

    @Test
    public void testConcatListIsIteratedLazilyWhileCollectionsAreSnapshotted() {
        // concat(List<float[]>): not snapshotted - an element replaced before traversal is the one returned
        final List<float[]> arrays = new ArrayList<>(Arrays.asList(new float[] { 1f }, new float[] { 2f }));
        final FloatStream fromList = FloatStream.concat(arrays);

        arrays.set(1, new float[] { 9f, 10f });

        assertArrayEquals(new float[] { 1f, 9f, 10f }, fromList.toArray());
        assertEquals(0, FloatStream.concat((List<float[]>) null).count());
        assertArrayEquals(new float[] { 1f, 2f },
                FloatStream.concat(Arrays.asList(null, new float[] { 1f }, new float[0], null, new float[] { 2f })).toArray());

        // concat(Collection<FloatStream>): membership and order are fixed when the method is called
        final List<FloatStream> streams = new ArrayList<>(Arrays.asList(FloatStream.of(1f), FloatStream.of(2f)));
        final FloatStream fromStreams = FloatStream.concat(streams);

        streams.set(0, FloatStream.of(7f));
        streams.add(FloatStream.of(3f));

        assertArrayEquals(new float[] { 1f, 2f }, fromStreams.toArray());

        // concatIterators(Collection): the same
        final List<FloatIterator> iterators = new ArrayList<>(Arrays.asList(FloatIterator.of(1f), null, FloatIterator.of(2f)));
        final FloatStream fromIterators = FloatStream.concatIterators(iterators);

        iterators.set(0, FloatIterator.of(7f));
        iterators.add(FloatIterator.of(3f));

        assertArrayEquals(new float[] { 1f, 2f }, fromIterators.toArray());
        assertEquals(0, FloatStream.concatIterators(null).count());

        // traversal releases the iterators from the private snapshot only: the caller's collection is not modified
        final List<FloatIterator> untouched = new ArrayList<>(Arrays.asList(FloatIterator.of(1f), FloatIterator.of(2f)));

        assertEquals(2, FloatStream.concatIterators(untouched).count());
        assertEquals(2, untouched.size());
        assertNotNull(untouched.get(0));
        assertNotNull(untouched.get(1));
    }

    @Test
    public void testConcatBulkPathsMatchElementwiseWalk() {
        final Random rnd = new Random(4711);

        for (int i = 0; i < 40; i++) {
            final float[][] rows = randomRows(rnd, i % 2 == 0);
            final String label = "#" + i + " " + Arrays.deepToString(rows);
            final List<float[]> list = Arrays.asList(rows);

            assertSameBits(rowMajor(rows, false, 0f), FloatStream.concat(rows).toArray(), "concat arrays " + label);
            assertSameBits(rowMajor(rows, false, 0f), FloatStream.concat(list).toArray(), "concat list " + label);

            assertBulkPathsMatchElementwiseWalk("concat arrays " + label, () -> FloatStream.concat(rows), rnd);
            assertBulkPathsMatchElementwiseWalk("concat list " + label, () -> FloatStream.concat(list), rnd);
            assertBulkPathsMatchElementwiseWalk("concat streams " + label, () -> {
                final List<FloatStream> streams = new ArrayList<>();

                for (final float[] row : rows) {
                    streams.add(row == null ? null : FloatStream.of(row));
                }

                return FloatStream.concat(streams);
            }, rnd);
            assertBulkPathsMatchElementwiseWalk("concat iterators " + label, () -> {
                final FloatIterator[] iterators = new FloatIterator[rows.length];

                for (int j = 0; j < rows.length; j++) {
                    iterators[j] = rows[j] == null ? null : FloatIterator.of(rows[j]);
                }

                return FloatStream.concat(iterators);
            }, rnd);
        }
    }

    @Test
    public void testConcatStreamsClosesEachExhaustedInputBeforeOpeningTheNext() {
        final List<String> log = new ArrayList<>();
        final FloatStream first = FloatStream.of(1f, 2f).onClose(() -> log.add("first"));
        final FloatStream second = FloatStream.of(3f).onClose(() -> log.add("second"));
        final FloatStream last = FloatStream.of(4f).onClose(() -> log.add("last"));

        try (FloatStream concatenated = FloatStream.concat(first, null, second, last).onClose(() -> log.add("concatenated"))) {
            final FloatIteratorEx iter = concatenated.iteratorEx();

            assertEquals(1f, iter.nextFloat());
            assertEquals(2f, iter.nextFloat());
            assertTrue(log.isEmpty());
            assertEquals(3f, iter.nextFloat());
            assertEquals(Arrays.asList("first"), log);
            assertEquals(4f, iter.nextFloat());
            assertEquals(Arrays.asList("first", "second"), log);
            assertFalse(iter.hasNext());
            // round 12, D4a: the last input is closed when it is exhausted too (it used to be closed with the concatenation)
            assertEquals(Arrays.asList("first", "second", "last"), log);
        }

        assertEquals(Arrays.asList("first", "second", "last", "concatenated"), log);

        // a failure while closing an exhausted input ends the traversal; the remaining inputs are still closed
        log.clear();
        final FloatStream failingClose = FloatStream.of(1f).onClose(() -> {
            throw new UnsupportedOperationException("close");
        });
        final FloatStream remaining = FloatStream.of(2f).onClose(() -> log.add("remaining"));

        assertThrows(UnsupportedOperationException.class, () -> FloatStream.concat(failingClose, remaining).toArray());
        assertEquals(Arrays.asList("remaining"), log);

        // inputs are opened lazily: an input that is already closed is reported when the traversal reaches it
        log.clear();
        final FloatStream alreadyClosed = FloatStream.of(9f);
        alreadyClosed.close();

        try (FloatStream concatenated = FloatStream.concat(FloatStream.of(1f).onClose(() -> log.add("open")), alreadyClosed)) {
            final FloatIteratorEx iter = concatenated.iteratorEx();

            assertEquals(1f, iter.nextFloat());
            assertThrows(IllegalStateException.class, iter::hasNext);
        }

        assertEquals(Arrays.asList("open"), log);
        assertThrows(IllegalStateException.class, () -> FloatStream.concat(Arrays.asList(FloatStream.of(1f), alreadyClosed)).toArray());
    }

    // ---- G34-9 (hint S9): concat(streams)/append/prepend: count() and toArray()/toFloatList() take array-backed inputs
    // in one step. A performance change: the results, the order in which the inputs are closed and the
    // close-from-a-callback behaviour are the element-wise ones, so these tests pass on the base too.

    private static FloatStream mixedConcat(final List<String> closeLog) {
        return FloatStream.concat(FloatStream.of(1f, 2f, 3f).onClose(() -> closeLog.add("array")), null,
                FloatStream.of(new float[0]).onClose(() -> closeLog.add("empty")),
                FloatStream.of(FloatIterator.of(4f, 5f)).onClose(() -> closeLog.add("iterator")),
                FloatStream.of(6f, 7f).map(f -> f).onClose(() -> closeLog.add("mapped")), FloatStream.of(8f).onClose(() -> closeLog.add("last")));
    }

    @Test
    public void concatOfStreamsBulkTerminalsReturnTheElementWiseResult() {
        final float[] expected = { 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f };
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "iterator", "mapped", "last");

        for (int terminal = 0; terminal < 5; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final FloatStream concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertArrayEquals(expected, concat.toArray());
                    break;
                case 1:
                    assertEquals(FloatList.of(expected), concat.toFloatList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(Arrays.asList(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f), concat.boxed().toList()); // the element-wise reference
                    break;
                default:
                    assertEquals(36d, concat.sum());
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after nextFloat() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.length; consumed++) {
            final float[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 6; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final FloatStream concat = mixedConcat(closeLog);
                final FloatIteratorEx iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], iter.nextFloat());
                }

                if (mode >= 3) {
                    assertEquals(consumed < expected.length, iter.hasNext());
                }

                switch (mode % 3) {
                    case 0:
                        assertArrayEquals(rest, iter.toArray(), "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(FloatList.of(rest), iter.toList(), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.length, iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::nextFloat);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, FloatStream.concat(FloatStream.empty(), null, FloatStream.of(new float[0])).count());
        assertEquals(0, FloatStream.concat(FloatStream.empty(), FloatStream.empty()).toArray().length);
        assertTrue(FloatStream.concat(Arrays.asList(FloatStream.empty(), FloatStream.of(FloatIterator.empty()))).toFloatList().isEmpty());
    }

    @Test
    public void appendAndPrependChainsOfArrayBackedStreams() {
        final float[] all = new float[3005];

        for (int i = 0; i < all.length; i++) {
            all[i] = i - 2;
        }

        final float[] a = Arrays.copyOfRange(all, 2, 1002); // 0 .. 999
        final float[] b = Arrays.copyOfRange(all, 1002, 3002); // 1000 .. 2999
        final Supplier<FloatStream> chain = () -> FloatStream.of(a).append(b).append(3000f, 3001f).prepend(-2f, -1f).append(FloatStream.of(3002f));

        assertArrayEquals(all, chain.get().toArray());
        assertEquals(FloatList.of(all), chain.get().toFloatList());
        assertEquals(all.length, chain.get().count());
        assertArrayEquals(Arrays.copyOfRange(all, 1500, all.length), chain.get().skip(1500).toArray());
        assertEquals(all.length - 2999, chain.get().skip(2999).count());
        assertArrayEquals(Arrays.copyOfRange(all, 0, 7), FloatStream.of(a).append(b).prepend(-2f, -1f).limit(7).toArray());

        final Random rnd = new Random(9);
        assertBulkPathsMatchElementwiseWalk("append/prepend chain", chain, rnd);

        // a nested concat with a stage behind it, an iterator-backed input and a parallel receiver
        assertArrayEquals(new float[] { 2f, 3f, 4f, 5f, 6f },
                FloatStream.of(1f, 2f).append(3f).map(f -> f + 1).append(FloatStream.of(FloatIterator.of(5f, 6f))).toArray());
        assertEquals(5, FloatStream.of(1f, 2f).append(3f).map(f -> f + 1).append(FloatStream.of(FloatIterator.of(5f, 6f))).count());
        assertArrayEquals(new float[] { 1f, 2f, 3f, 4f, 5f }, FloatStream.of(3f, 1f).parallel(2).append(5f, 2f).append(4f).sorted().toArray());
        assertEquals(5, FloatStream.of(3f, 1f).parallel(2).append(5f, 2f).append(4f).count());

        // the result never shares the array of an input
        final float[] source = { 1f, 2f, 3f };
        final float[] array = FloatStream.concat(FloatStream.of(source)).toArray();
        array[0] = 99f;
        final FloatList list = FloatStream.of(source).append(FloatStream.empty()).toFloatList();
        list.set(1, 98f);
        list.add(4f);
        final FloatList nested = FloatStream.of(source).append(FloatStream.empty()).prepend(FloatStream.empty()).toFloatList();
        nested.set(2, 97f);
        assertArrayEquals(new float[] { 1f, 2f, 3f }, source);
        assertArrayEquals(new float[] { 99f, 2f, 3f }, array);
        assertEquals(FloatList.of(1f, 98f, 3f, 4f), list);
        assertEquals(FloatList.of(1f, 2f, 97f), nested);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5, FloatStream.of(1f, 2f).onEach(f -> calls[0]++).append(3f, 4f).append(FloatStream.of(5f).onEach(f -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    public void concatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final FloatStream[] combined = new FloatStream[1];
                final List<String> closeLog = new ArrayList<>();
                final FloatStream closing = FloatStream.of(3f, 4f, 5f).onEach(x -> {
                    if (x == 4f) {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final FloatStream last = FloatStream.of(6f).onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? FloatStream.concat(FloatStream.of(1f, 2f), closing, last) : FloatStream.of(1f, 2f).append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertArrayEquals(new float[] { 1f, 2f, 3f, 4f }, combined[0].toArray(), "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(FloatList.of(1f, 2f, 3f, 4f), combined[0].toFloatList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final FloatStream[] filtered = new FloatStream[1];
            final FloatStream closingFilter = FloatStream.of(3f, 4f, 5f).filter(x -> {
                if (x == 4f) {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? FloatStream.concat(FloatStream.of(1f, 2f), closingFilter, FloatStream.of(6f))
                    : FloatStream.of(1f, 2f).append(closingFilter).append(6f);
            assertArrayEquals(new float[] { 1f, 2f, 3f }, filtered[0].toArray(), "shape " + shape);

            // the CHANGES 63* example
            final FloatStream[] holder = new FloatStream[1];
            holder[0] = shape == 0 ? FloatStream.concat(FloatStream.of(1f, 2f).onEach(f -> holder[0].close()), FloatStream.of(3f))
                    : FloatStream.of(1f, 2f).onEach(f -> holder[0].close()).append(3f);
            assertArrayEquals(new float[] { 1f }, holder[0].toArray(), "shape " + shape);
        }
    }

    @Test
    public void concatBulkTerminalsKeepNaNPayloadsAndSignedZeros() {
        final float payloadNaN = Float.intBitsToFloat(0x7fc00001);
        final float negativeNaN = Float.intBitsToFloat(0xffc00123);
        final float[] a = { -0f, 0f, Float.NaN, payloadNaN, Float.NEGATIVE_INFINITY };
        final float[] b = { negativeNaN, -0f, Float.POSITIVE_INFINITY, Float.MIN_VALUE, -0f };
        final float[] c = { payloadNaN, 0f, -0f };
        final float[] expected = new float[a.length + b.length + c.length];

        System.arraycopy(a, 0, expected, 0, a.length);
        System.arraycopy(b, 0, expected, a.length, b.length);
        System.arraycopy(c, 0, expected, a.length + b.length, c.length);

        // array-backed inputs only (all taken in one step), nested, and mixed with an iterator-backed input
        assertSameBits(expected, FloatStream.concat(FloatStream.of(a), FloatStream.of(b), FloatStream.of(c)).toArray(), "concat toArray");
        assertSameBits(expected, FloatStream.concat(FloatStream.of(a), FloatStream.of(b), FloatStream.of(c)).toFloatList().trimToSize().toArray(),
                "concat toFloatList");
        assertSameBits(expected, FloatStream.of(a).append(b).append(c).toArray(), "append chain");
        assertSameBits(expected, FloatStream.of(b).prepend(a).append(FloatStream.of(c)).toFloatList().trimToSize().toArray(), "prepend/append");
        assertSameBits(expected, FloatStream.of(a).append(FloatStream.of(FloatIterator.of(b))).append(c).toArray(), "mixed");
        assertSameBits(expected, drain(FloatStream.of(a).append(b).append(c).iteratorEx()), "element-wise reference");
        assertSameBits(Arrays.copyOfRange(expected, 3, expected.length), FloatStream.of(a).append(b).append(c).skip(3).toArray(), "after skip");
        assertEquals(expected.length, FloatStream.of(a).append(b).append(c).count());
        assertEquals(expected.length - 6, FloatStream.of(a).append(b).append(c).skip(6).count());

        final Random rnd = new Random(77);
        assertBulkPathsMatchElementwiseWalk("special values", () -> FloatStream.of(a).append(b).append(FloatStream.of(c).map(f -> f)).prepend(c), rnd);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // zip

    @Test
    public void testZipStreamsClosesOnlyTheSourcesAlreadyOpened() {
        final List<String> log = new ArrayList<>();

        // b is closed: a was opened first, so it is closed
        final FloatStream a1 = FloatStream.of(1f).onClose(() -> log.add("a"));
        final FloatStream b1 = FloatStream.of(2f);
        b1.close();

        assertThrows(IllegalStateException.class, () -> FloatStream.zip(a1, b1, (x, y) -> x + y));
        assertEquals(Arrays.asList("a"), log);

        // a is closed: b was never opened and stays usable
        log.clear();
        final FloatStream a2 = FloatStream.of(1f);
        a2.close();
        final FloatStream b2 = FloatStream.of(2f).onClose(() -> log.add("b"));

        assertThrows(IllegalStateException.class, () -> FloatStream.zip(a2, b2, 0f, 0f, (x, y) -> x + y));
        assertTrue(log.isEmpty());
        assertEquals(1, b2.count());

        // a null zip function is rejected before any source is touched
        log.clear();
        final FloatStream a3 = FloatStream.of(1f).onClose(() -> log.add("a"));

        assertThrows(IllegalArgumentException.class,
                () -> FloatStream.zip(a3, FloatStream.of(2f), (com.landawn.abacus.util.function.FloatBinaryOperator) null));
        assertTrue(log.isEmpty());
        assertEquals(1, a3.count());

        // the zipped stream closes every source, also the longer ones it did not exhaust
        log.clear();
        final FloatStream a4 = FloatStream.of(1f).onClose(() -> log.add("a"));
        final FloatStream b4 = FloatStream.of(2f, 3f).onClose(() -> log.add("b"));
        final FloatStream c4 = FloatStream.of(4f, 5f, 6f).onClose(() -> log.add("c"));

        assertArrayEquals(new float[] { 7f }, FloatStream.zip(a4, b4, c4, (x, y, z) -> x + y + z).toArray());
        assertEquals(Arrays.asList("a", "b", "c"), log);

        assertArrayEquals(new float[] { 5f, 6f }, FloatStream.zip(null, FloatStream.of(4f, 5f), 1f, 0f, (x, y) -> x + y).toArray());
        assertEquals(0, FloatStream.zip(null, FloatStream.of(4f, 5f), (x, y) -> x + y).count());
    }

    @Test
    public void testZipArraysAndIterators() {
        final float[] a = { 1f, 2f };
        final float[] b = { 10f, 20f, 30f };
        final float[] c = { 100f };

        assertArrayEquals(new float[] { 11f, 22f }, FloatStream.zip(a, b, (x, y) -> x + y).toArray());
        assertArrayEquals(new float[] { 111f }, FloatStream.zip(a, b, c, (x, y, z) -> x + y + z).toArray());
        assertArrayEquals(new float[] { 11f, 22f, 37f }, FloatStream.zip(a, b, 7f, 8f, (x, y) -> x + y).toArray());
        assertArrayEquals(new float[] { 111f, 31f, 46f }, FloatStream.zip(a, b, c, 7f, 8f, 9f, (x, y, z) -> x + y + z).toArray());
        assertEquals(0, FloatStream.zip(a, (float[]) null, (x, y) -> x + y).count());
        assertArrayEquals(new float[] { 9f, 10f }, FloatStream.zip(a, (float[]) null, 7f, 8f, (x, y) -> x + y).toArray());
        assertEquals(0, FloatStream.zip((float[]) null, (float[]) null, 7f, 8f, (x, y) -> x + y).count());

        assertArrayEquals(new float[] { 11f, 22f }, FloatStream.zip(FloatIterator.of(a), FloatIterator.of(b), (x, y) -> x + y).toArray());
        assertArrayEquals(new float[] { 11f, 22f, 37f }, FloatStream.zip(FloatIterator.of(a), FloatIterator.of(b), 7f, 8f, (x, y) -> x + y).toArray());
        assertArrayEquals(new float[] { 17f, 27f, 37f }, FloatStream.zip((FloatIterator) null, FloatIterator.of(b), 7f, 8f, (x, y) -> x + y).toArray());

        // an exhausted zip throws NoSuchElementException without pulling from the longer iterator
        final FloatIterator longer = FloatIterator.of(b);
        final FloatIteratorEx zipped = FloatStream.zip(FloatIterator.of(a), longer, (x, y) -> x + y).iteratorEx();

        assertArrayEquals(new float[] { 11f, 22f }, drain(zipped));
        assertThrows(NoSuchElementException.class, zipped::nextFloat);
        assertEquals(30f, longer.nextFloat());

        final Random rnd = new Random(99);

        assertBulkPathsMatchElementwiseWalk("zip2", () -> FloatStream.zip(b, b, (x, y) -> x + y), rnd);
        assertBulkPathsMatchElementwiseWalk("zip3", () -> FloatStream.zip(b, b, a, (x, y, z) -> x + y + z), rnd);
        assertBulkPathsMatchElementwiseWalk("zip2 padded", () -> FloatStream.zip(a, b, 7f, 8f, (x, y) -> x + y), rnd);
        assertBulkPathsMatchElementwiseWalk("zip3 padded", () -> FloatStream.zip(a, b, c, 7f, 8f, 9f, (x, y, z) -> x + y + z), rnd);
    }

    @Test
    public void testZipCollection() {
        assertArrayEquals(new float[] { 9f, 12f },
                FloatStream.zip(Arrays.asList(FloatStream.of(1f, 2f), FloatStream.of(3f, 4f), FloatStream.of(5f, 6f, 7f)), fs -> fs[0] + fs[1] + fs[2])
                        .toArray());

        // the default values are copied when zip is called
        final float[] defaults = { 10f, 20f };
        final FloatStream padded = FloatStream.zip(Arrays.asList(FloatStream.of(1f, 2f), FloatStream.of(5f)), defaults, fs -> fs[0] + fs[1]);

        defaults[1] = 99f;

        assertArrayEquals(new float[] { 6f, 22f }, padded.toArray());

        // a null stream is an empty one; a null result of the zip function is rejected when the element is reached
        assertEquals(0, FloatStream.zip(Arrays.asList(FloatStream.of(1f, 2f), null), fs -> fs[0] + fs[1]).count());
        assertArrayEquals(new float[] { 21f, 22f },
                FloatStream.zip(Arrays.asList(FloatStream.of(1f, 2f), null), defaults.clone(), fs -> fs[0] + 20f).toArray());
        assertEquals(0, FloatStream.zip((List<FloatStream>) null, fs -> 1f).count());

        final NullPointerException e = assertThrows(NullPointerException.class,
                () -> FloatStream.zip(Arrays.asList(FloatStream.of(1f, 2f)), fs -> fs[0] == 2f ? null : fs[0]).toArray());
        assertEquals("zipFunction returned null", e.getMessage());
        assertThrows(NullPointerException.class, () -> FloatStream.zip(Arrays.asList(FloatStream.of(1f)), new float[] { 0f }, fs -> null).toArray());

        assertThrows(IllegalArgumentException.class, () -> FloatStream.zip(Arrays.asList(FloatStream.of(1f)), null));
        assertThrows(IllegalArgumentException.class, () -> FloatStream.zip(Arrays.asList(FloatStream.of(1f)), new float[] { 0f }, null));
        assertThrows(IllegalArgumentException.class, () -> FloatStream.zip(Arrays.asList(FloatStream.of(1f)), new float[] { 0f, 1f }, fs -> fs[0]));

        final FloatStream closed = FloatStream.of(5f);
        closed.close();

        assertThrows(IllegalStateException.class, () -> FloatStream.zip(Arrays.asList(FloatStream.of(1f), closed), fs -> fs[0]));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // merge

    @Test
    public void testMergeArraysAndIterators() {
        final float[] a = { 1f, 4f, 7f };
        final float[] b = { 2f, 5f, 8f };
        final float[] c = { 3f, 6f, 9f };

        assertArrayEquals(new float[] { 1f, 2f, 4f, 5f, 7f, 8f }, FloatStream.merge(a, b, ASCENDING).toArray());
        assertArrayEquals(new float[] { 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f }, FloatStream.merge(a, b, c, ASCENDING).toArray());
        assertArrayEquals(new float[] { 1f, 2f, 4f, 5f, 7f, 8f }, FloatStream.merge(a, b, null, ASCENDING).toArray());
        assertArrayEquals(a, FloatStream.merge(a, (float[]) null, ASCENDING).toArray());
        assertArrayEquals(b, FloatStream.merge((float[]) null, b, ASCENDING).toArray());
        assertEquals(0, FloatStream.merge((float[]) null, (float[]) null, ASCENDING).count());
        assertArrayEquals(new float[] { 1f, 4f, 7f, 2f, 5f, 8f }, FloatStream.merge(a, b, (x, y) -> MergeResult.TAKE_FIRST).toArray());

        assertArrayEquals(new float[] { 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f },
                FloatStream.merge(FloatIterator.of(a), FloatIterator.of(b), FloatIterator.of(c), ASCENDING).toArray());
        assertArrayEquals(c, FloatStream.merge((FloatIterator) null, null, FloatIterator.of(c), ASCENDING).toArray());

        // the class Javadoc example: a "<=" selector does not sort when NaN is involved
        final float[] unsorted = FloatStream
                .merge(new float[] { 2f, 3f }, new float[] { 1f, Float.NaN }, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                .toArray();
        assertSameBits(new float[] { 1f, Float.NaN, 2f, 3f }, unsorted, "<= selector");
        assertSameBits(new float[] { 1f, 2f, 3f, Float.NaN }, FloatStream.merge(new float[] { 2f, 3f }, new float[] { 1f, Float.NaN }, ASCENDING).toArray(),
                "Float.compare selector");

        assertThrows(IllegalArgumentException.class, () -> FloatStream.merge(a, b, null));
        assertThrows(IllegalArgumentException.class, () -> FloatStream.merge(a, b, c, null));
        assertThrows(IllegalArgumentException.class, () -> FloatStream.merge(FloatIterator.of(a), FloatIterator.of(b), null));

        final NullPointerException e = assertThrows(NullPointerException.class, () -> FloatStream.merge(a, b, (x, y) -> null).toArray());
        assertEquals("nextSelector returned null", e.getMessage());

        // a throwing selector does not lose the two heads it was comparing
        final AtomicInteger selectorCalls = new AtomicInteger();
        final FloatIteratorEx iter = FloatStream.merge(FloatIterator.of(1f, 3f), FloatIterator.of(2f, 4f), (x, y) -> {
            if (selectorCalls.incrementAndGet() == 2) {
                throw new UnsupportedOperationException("selector");
            }

            return Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        }).iteratorEx();

        assertEquals(1f, iter.nextFloat());
        assertThrows(UnsupportedOperationException.class, iter::nextFloat);
        assertArrayEquals(new float[] { 2f, 3f, 4f }, drain(iter));

        final Random rnd = new Random(5);

        assertBulkPathsMatchElementwiseWalk("merge2", () -> FloatStream.merge(a, b, ASCENDING), rnd);
        assertBulkPathsMatchElementwiseWalk("merge3", () -> FloatStream.merge(a, b, c, ASCENDING), rnd);
    }

    @Test
    public void testMergeCollectionMatchesLeftToRightMergeForTakeFirstOnTies() {
        final Random rnd = new Random(1234);

        for (int k = 0; k <= 9; k++) {
            final float[][] sorted = new float[k][];

            for (int i = 0; i < k; i++) {
                sorted[i] = new float[rnd.nextInt(6)];

                for (int j = 0; j < sorted[i].length; j++) {
                    sorted[i][j] = rnd.nextInt(5); // many ties
                }

                Arrays.sort(sorted[i]);
            }

            // tag each element with its source so that the order among ties is visible: value + source / 16
            final List<FloatStream> streams = new ArrayList<>();
            float[] expected = new float[0];

            for (int i = 0; i < k; i++) {
                final float tag = i / 16f;
                final float[] tagged = FloatStream.of(sorted[i]).map(f -> f + tag).toArray();

                streams.add(FloatStream.of(tagged));
                expected = FloatStream.merge(expected, tagged, (x, y) -> (int) x <= (int) y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray();
            }

            assertSameBits(expected, FloatStream.merge(streams, (x, y) -> (int) x <= (int) y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray(),
                    "k=" + k);
        }
    }

    @Test
    public void testMergeCollectionWithAClosedInputClosesOnlyThePrecedingOnes() {
        final String[][] expectedClosed = { {}, { "s0" }, { "s0", "s1" }, { "s0", "s1", "s2" }, { "s0", "s1", "s2", "s3" } };

        for (int closedIndex = 0; closedIndex < 5; closedIndex++) {
            final List<String> log = new ArrayList<>();
            final List<FloatStream> streams = new ArrayList<>();

            for (int i = 0; i < 5; i++) {
                final String name = "s" + i;
                streams.add(FloatStream.of(i, i + 10f).onClose(() -> log.add(name)));
            }

            streams.get(closedIndex).close();
            log.clear();

            assertThrows(IllegalStateException.class, () -> FloatStream.merge(streams, ASCENDING), "closed input " + closedIndex);

            final List<String> closed = new ArrayList<>(log);
            closed.sort(null);
            assertEquals(Arrays.asList(expectedClosed[closedIndex]), closed, "closed input " + closedIndex);

            for (int i = closedIndex + 1; i < 5; i++) {
                assertEquals(2, streams.get(i).count(), "input " + i + " after closed input " + closedIndex + " stays usable");
            }
        }
    }

    @Test
    public void testMergeCollectionEdgeCases() {
        assertEquals(0, FloatStream.merge((List<FloatStream>) null, ASCENDING).count());
        assertEquals(0, FloatStream.merge(new ArrayList<FloatStream>(), ASCENDING).count());
        assertEquals(0, FloatStream.merge(Arrays.asList((FloatStream) null), ASCENDING).count());
        assertEquals(0, FloatStream.merge(Arrays.asList((FloatStream) null, null), ASCENDING).count());
        assertThrows(IllegalArgumentException.class, () -> FloatStream.merge(Arrays.asList(FloatStream.of(1f)), null));

        // a single stream is returned directly
        final FloatStream single = FloatStream.of(3f, 1f);
        assertSame(single, FloatStream.merge(Arrays.asList(single), ASCENDING));
        assertArrayEquals(new float[] { 3f, 1f }, single.toArray());

        // closing the merged stream closes every input (null inputs are skipped)
        final List<String> log = new ArrayList<>();
        final List<FloatStream> streams = new ArrayList<>();

        for (int i = 0; i < 7; i++) {
            final String name = "s" + i;
            streams.add(i == 3 ? null : FloatStream.of(i, i + 10f).onClose(() -> log.add(name)));
        }

        assertArrayEquals(new float[] { 0f, 1f, 2f, 4f, 5f, 6f, 10f, 11f, 12f, 14f, 15f, 16f }, FloatStream.merge(streams, ASCENDING).toArray());
        log.sort(null);
        assertEquals(Arrays.asList("s0", "s1", "s2", "s4", "s5", "s6"), log);

        assertArrayEquals(new float[] { 1f, 2f, 3f }, FloatStream.merge(FloatStream.of(1f), null, FloatStream.of(2f, 3f), ASCENDING).toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // findFirst() / findAny() and a few values stated in the Javadoc

    @Test
    public void testFindFirstAndFindAnyAreAliasesOfFirst() {
        assertEquals(1f, FloatStream.of(1f, 2f, 3f).findFirst().get());
        assertEquals(1f, FloatStream.of(1f, 2f, 3f).findAny().get());
        assertEquals(1f, FloatStream.of(1f, 2f, 3f).parallel().findAny().get());
        assertFalse(FloatStream.empty().findFirst().isPresent());
        assertFalse(FloatStream.empty().findAny().isPresent());

        final FloatStream closed = FloatStream.of(1f);
        closed.close();

        assertThrows(IllegalStateException.class, closed::findFirst);
        assertThrows(IllegalStateException.class, closed::findAny);
    }

    @Test
    public void testValuesStatedInTheJavadoc() {
        assertEquals(61.5d, FloatStream.of(10.5f, 20.3f, 30.7f).sum());
        assertEquals(0d, FloatStream.of(-0.0f, 0.0f).sum());
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(FloatStream.of(0.0f, -0.0f).min().get()));
        assertTrue(Float.isNaN(FloatStream.of(1f, Float.NaN, 3f).sorted().min().get()));
        assertTrue(Float.isNaN(FloatStream.of(1f, Float.NaN, 3f).max().get()));
        assertEquals(40.7f, FloatStream.of(10.5f, 30.2f, 20.8f, 50.1f, 40.7f).kthLargest(2).get());
        assertTrue(Float.isNaN(FloatStream.of(1.5f, Float.NaN, Float.POSITIVE_INFINITY).kthLargest(1).get()));

        final Map<Integer, Integer> summed = FloatStream.of(1.5f, 1.7f, 2.3f, 2.8f, 1.2f).toMap(f -> (int) f, f -> (int) (f * 10), Integer::sum);

        assertEquals(Map.of(1, 44, 2, 51), summed);
        assertArrayEquals(new double[] { 1.100000023841858d, 2.200000047683716d, 3.299999952316284d },
                FloatStream.of(1.1f, 2.2f, 3.3f).asDoubleStream().toArray());
        assertArrayEquals(new float[] { 0f, 7f }, FloatStream.of(1f).flatmap(x -> Arrays.asList((Float) null, 7f)).toArray());
        assertEquals(0, FloatStream.of(1.5f, 2.5f).intersection(Arrays.asList(1.5, 2.5)).count());
        assertEquals(3, FloatStream.of(Float.NaN, Float.intBitsToFloat(0x7fc00001), -0.0f, 0.0f).distinct().count());
    }
}
