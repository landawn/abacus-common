package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-11-27, group G26 ({@code DoubleStream.java}): pins the documented results of the class Javadoc and of
 * the static factories implemented in {@code DoubleStream}.
 */
public class DeepReview20261127G26Test extends TestBase {

    private static final double MAX = Double.MAX_VALUE;

    private static MergeResult ascending(final double x, final double y) {
        return Double.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
    }

    // ---- class Javadoc / sum / average claims

    @Test
    public void testClassDocUsageExampleSum() {
        // The class-level usage example: the elements after map are the binary values 6.2, 9.8 and 10.4, whose
        // correctly rounded (compensated) sum is 26.400000000000002, not 26.4.
        assertEquals(26.400000000000002, DoubleStream.of(1.5, 2.7, 3.1, 4.9, 5.2).filter(d -> d > 3.0).map(d -> d * 2).sum(), 0.0);
        assertEquals(26.4, DoubleStream.of(1.5, 2.7, 3.1, 4.9, 5.2).filter(d -> d > 3.0).map(d -> d * 2).reduce(0.0, Double::sum), 0.0);
    }

    @Test
    public void testClassDocCompensatedSummationClaims() {
        assertEquals(1.0000000000000002E16, DoubleStream.of(1e16, 1.0, 1.0).sum(), 0.0);
        assertEquals(1.0E16, DoubleStream.of(1e16, 1.0, 1.0).reduce(0.0, Double::sum), 0.0);
        assertEquals(2.0, DoubleStream.of(1.0, 1e100, 1.0, -1e100).sum(), 0.0);
        assertEquals(2.0, DoubleStream.of(1.0, 1e100, 1.0, -1e100).average().getAsDouble() * 4, 0.0);
        assertEquals(0.0, DoubleStream.of(1.0, 1e100, 1.0, -1e100).summaryStatistics().getSum(), 0.0);
    }

    @Test
    public void testOverflowSafeSumAndAverageClaims() {
        assertEquals(Double.POSITIVE_INFINITY, DoubleStream.of(MAX, MAX).sum(), 0.0);
        assertEquals(MAX, DoubleStream.of(MAX, MAX).average().getAsDouble(), 0.0);
        assertEquals(Double.POSITIVE_INFINITY, DoubleStream.of(MAX, MAX).summaryStatistics().getAverage(), 0.0);
        assertEquals(0.0, DoubleStream.of(MAX, MAX, -MAX, -MAX).sum(), 0.0);
        assertEquals(0.0, DoubleStream.of(MAX, MAX, -MAX, -MAX).average().getAsDouble(), 0.0);
        assertEquals(MAX, DoubleStream.of(MAX, MAX, -MAX).sum(), 0.0);
        assertEquals(MAX, DoubleStream.of(MAX, -MAX, MAX).sum(), 0.0);
        assertEquals(Double.NEGATIVE_INFINITY, DoubleStream.of(MAX, MAX, Double.NEGATIVE_INFINITY).sum(), 0.0);
        assertEquals(Double.NEGATIVE_INFINITY, DoubleStream.of(Double.NEGATIVE_INFINITY, MAX, MAX).sum(), 0.0);
        assertEquals(Double.NEGATIVE_INFINITY, DoubleStream.of(MAX, MAX, Double.NEGATIVE_INFINITY).average().getAsDouble(), 0.0);
        assertEquals(Double.NEGATIVE_INFINITY, DoubleStream.of(Double.NEGATIVE_INFINITY, MAX, MAX).average().getAsDouble(), 0.0);
        assertTrue(Double.isNaN(DoubleStream.of(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).average().getAsDouble()));
        // the iterator-based path gives the same results as the array path
        assertEquals(MAX, DoubleStream.of(DoubleList.of(MAX, MAX).iterator()).average().getAsDouble(), 0.0);
        assertEquals(Double.POSITIVE_INFINITY, DoubleStream.of(DoubleList.of(MAX, MAX).iterator()).sum(), 0.0);
    }

    @Test
    public void testClassDocMergeSelectorNaNExample() {
        assertArrayEquals(new double[] { 1.0, Double.NaN, 2.0, 3.0 },
                DoubleStream.of(2.0, 3.0)
                        .mergeWith(DoubleStream.of(1.0, Double.NaN), (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0, Double.NaN },
                DoubleStream.of(2.0, 3.0).mergeWith(DoubleStream.of(1.0, Double.NaN), DeepReview20261127G26Test::ascending).toArray());
    }

    @Test
    public void testClassDocSetOperationClaims() {
        assertArrayEquals(new double[] { Double.NaN, 0.0 }, DoubleStream.of(Double.NaN, -0.0, 0.0, 1.0).intersection(Arrays.asList(Double.NaN, 0.0)).toArray());
        assertEquals(0, DoubleStream.of(1.0, 2.0, 3.0).intersection(Arrays.asList(1, 2)).count());
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0 }, DoubleStream.of(1.0, 2.0, 3.0).difference(Arrays.asList(1, 2)).toArray());
    }

    @Test
    public void testMinMaxKthLargestSignedZeroAndNaN() {
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(DoubleStream.of(0.0, -0.0).min().getAsDouble()));
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(DoubleStream.of(0.0, -0.0).max().getAsDouble()));
        assertTrue(Double.isNaN(DoubleStream.of(5.0, Double.NaN, 3.0).min().getAsDouble()));
        assertTrue(Double.isNaN(DoubleStream.of(1.0, Double.NaN).sorted().min().getAsDouble()));
        assertTrue(Double.isNaN(DoubleStream.of(1.0, Double.NaN, 5.0, 3.0).kthLargest(1).getAsDouble()));
        assertEquals(5.0, DoubleStream.of(DoubleList.of(1.0, Double.NaN, 5.0, 3.0).iterator()).kthLargest(2).getAsDouble(), 0.0);
        assertArrayEquals(new double[] { 8.0, Double.NaN }, DoubleStream.of(5.0, Double.NaN, 8.0, -0.0, 0.0).top(2).sorted().toArray());
    }

    @Test
    public void testFindFirstFindAnyAndPrependAppendOnParallelStreams() {
        // findFirst()/findAny() are aliases of first(): a sequential read of the pipeline iterator, also in parallel.
        assertEquals(1.0, DoubleStream.of(1.0, 2.0, 3.0).parallel(2).findFirst().getAsDouble(), 0.0);
        assertEquals(1.0, DoubleStream.of(1.0, 2.0, 3.0).parallel(2).findAny().getAsDouble(), 0.0);
        assertFalse(DoubleStream.empty().parallel(2).findAny().isPresent());

        // prepend/append pull their sources sequentially but keep the parallel mode for downstream stages.
        final DoubleStream prepended = DoubleStream.of(1.0, 2.0, 3.0).parallel(2).prepend(0.0, -1.0);
        assertTrue(prepended.isParallel());
        assertArrayEquals(new double[] { -1.0, 0.0, 1.0, 2.0, 3.0 }, prepended.sorted().toArray());
        final DoubleStream appended = DoubleStream.of(1.0, 2.0, 3.0).parallel(2).append(4.0);
        assertTrue(appended.isParallel());
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0, 4.0 }, appended.sorted().toArray());
        assertArrayEquals(new double[] { 1.0, 2.0 }, DoubleStream.of(1.0, 2.0).prepend((double[]) null).append((double[]) null).toArray());
    }

    @Test
    public void testNullMappedArraysAndCollectionsAreEmptyInEveryVariant() {
        final List<java.util.function.Supplier<DoubleStream>> variants = Arrays.asList(() -> DoubleStream.of(1.0, 2.0, 3.0),
                () -> DoubleStream.of(DoubleList.of(1.0, 2.0, 3.0).iterator()), () -> DoubleStream.of(1.0, 2.0, 3.0).parallel(2),
                () -> DoubleStream.of(DoubleList.of(1.0, 2.0, 3.0).iterator()).parallel(2));

        for (final java.util.function.Supplier<DoubleStream> variant : variants) {
            assertArrayEquals(new double[] { 2.0, 2.0 }, variant.get().flatMapArray(d -> d == 2.0 ? new double[] { d, d } : null).toArray());
            assertEquals(Arrays.asList("2.0"), variant.get().flatmapToObj(d -> d == 2.0 ? Arrays.asList(String.valueOf(d)) : null).toList());
            assertEquals(Arrays.asList("2.0"), variant.get().flatMapArrayToObj(d -> d == 2.0 ? new String[] { String.valueOf(d) } : null).toList());
            assertArrayEquals(new double[] { 2.0 }, variant.get().flatmap(d -> d == 2.0 ? Arrays.asList(d) : null).toArray());
            assertArrayEquals(new double[] { 2.0 }, variant.get().flatMap(d -> d == 2.0 ? DoubleStream.of(d) : null).toArray());
        }
    }

    // ---- static factories

    @Test
    public void testFromJdkStreamSkipCountAndToArray() {
        assertEquals(2, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).skip(2).count());
        assertArrayEquals(new double[] { 3, 4 }, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).skip(2).toArray());
        assertArrayEquals(new double[] { 2, 3, 4 }, DoubleStream.from(java.util.stream.DoubleStream.of(1, 2, 3, 4)).skip(1).toDoubleList().toArray());

        final AtomicInteger closed = new AtomicInteger();
        final java.util.stream.DoubleStream jdk = java.util.stream.DoubleStream.of(1, 2, 3).parallel().onClose(closed::incrementAndGet);
        final DoubleStream s = DoubleStream.from(jdk);
        assertTrue(s.isParallel());
        assertFalse(jdk.isParallel()); // switched at call time, as documented
        assertEquals(6.0, s.sum(), 0.0);
        assertEquals(1, closed.get());

        assertEquals(0, DoubleStream.from(null).count());
    }

    @Test
    public void testOfDoubleBufferHeapSliceAndDirect() {
        final double[] backing = { 0, 1, 2, 3, 4, 5, 6 };
        final DoubleBuffer slice = DoubleBuffer.wrap(backing, 2, 3).slice(); // arrayOffset 2, [position 0, limit 3)
        assertArrayEquals(new double[] { 2, 3, 4 }, DoubleStream.of(slice).toArray());

        final DoubleBuffer direct = ByteBuffer.allocateDirect(8 * 5).asDoubleBuffer();
        direct.put(new double[] { 1.5, 2.5, 3.5, 4.5, 5.5 });
        direct.position(1);
        final DoubleStream s = DoubleStream.of(direct);
        direct.put(2, 30.5); // a live view: an element not read yet sees the write
        direct.limit(2); // does not affect the stream: the window is fixed at call time
        assertArrayEquals(new double[] { 2.5, 30.5, 4.5, 5.5 }, s.toArray());
        assertEquals(1, direct.position());

        final DoubleBuffer direct2 = ByteBuffer.allocateDirect(8 * 5).asDoubleBuffer();
        direct2.put(new double[] { 1, 2, 3, 4, 5 }).flip();
        assertEquals(2, DoubleStream.of(direct2).skip(3).count());
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.of(direct2).skip(3).toArray());
        assertEquals(0, DoubleStream.of((DoubleBuffer) null).count());
    }

    @Test
    public void testOfBoxedNullElementsAreZero() {
        assertArrayEquals(new double[] { 1.5, 0.0, 3.2 }, DoubleStream.of(new Double[] { 1.5, null, 3.2 }).toArray());
        assertArrayEquals(new double[] { 0.0, 3.0, 0.0 }, DoubleStream.of(new Double[] { 1.0, null, 3.0, null, 5.0 }, 1, 4).toArray());
        assertArrayEquals(new double[] { 1.5, 0.0, 3.2 }, DoubleStream.of(Arrays.asList(1.5, null, 3.2)).toArray());
        assertEquals(30.8, DoubleStream.of(new Double[] { 10.5, null, 20.3 }).sum(), 0.0);
        assertEquals(60.900000000000006, DoubleStream.of(10.5, 20.3, 30.1).sum(), 0.0);
        assertThrows(IndexOutOfBoundsException.class, () -> DoubleStream.of((double[]) null, 0, 1));
        assertEquals(0, DoubleStream.of((double[]) null, 0, 0).count());
    }

    @Test
    public void testFlattenVerticalDenseJaggedAndNullRows() {
        final double[][] dense = { { 1, 2 }, null, { 3, 4 } };
        assertArrayEquals(new double[] { 1, 3, 2, 4 }, DoubleStream.flatten(dense, true).toArray());
        assertEquals(4, DoubleStream.flatten(dense, true).count());

        // jagged enough for the column-index walk: one long row among many short or empty ones
        final double[][] jagged = new double[10][];
        jagged[0] = new double[] { 1, 2, 3, 4, 5, 6, 7, 8 };
        jagged[5] = new double[] { 9 };
        jagged[9] = new double[0];
        assertArrayEquals(new double[] { 1, 9, 2, 3, 4, 5, 6, 7, 8 }, DoubleStream.flatten(jagged, true).toArray());
        assertArrayEquals(new double[] { 3, 4, 5, 6, 7, 8 }, DoubleStream.flatten(jagged, true).skip(3).toArray());
        assertEquals(9, DoubleStream.flatten(jagged, true).count());
        assertArrayEquals(new double[] { 1, 2, 3, 4, 5, 6, 7, 8, 9 }, DoubleStream.flatten(jagged, false).toArray());
        assertEquals(0, DoubleStream.flatten(new double[][] { null, {} }, true).count());
    }

    @Test
    public void testFlattenWithAlignmentSkipAndToArray() {
        final double[][] jagged = { { 1.0, 2.0, 3.0 }, { 4.0, 5.0 }, { 6.0 } };
        assertArrayEquals(new double[] { 1.0, 4.0, 6.0, 2.0, 5.0, 0.0, 3.0, 0.0, 0.0 }, DoubleStream.flatten(jagged, 0.0, true).toArray());
        assertArrayEquals(new double[] { 5.0, 0.0, 3.0, 0.0, 0.0 }, DoubleStream.flatten(jagged, 0.0, true).skip(4).toArray());
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0, -1.0, 6.0, -1.0, -1.0 }, DoubleStream.flatten(jagged, -1.0, false).toArray());
        assertArrayEquals(new double[] { 5.0, -1.0, 6.0, -1.0, -1.0 }, DoubleStream.flatten(jagged, -1.0, false).skip(4).toArray());
        assertArrayEquals(new double[] { -1.0, 6.0, -1.0, -1.0 }, DoubleStream.flatten(jagged, -1.0, false).skip(5).toDoubleList().toArray());
        // a -0.0 padding value is written (its raw bits are not zero)
        final double[] padded = DoubleStream.flatten(jagged, -0.0, false).toArray();
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(padded[5]));
        assertEquals(21.0, DoubleStream.flatten(jagged, Double.NaN, true).filter(d -> !Double.isNaN(d)).sum(), 0.0);
        assertEquals(9, DoubleStream.flatten(jagged, 0.0, true).count());
    }

    @Test
    public void testRepeatSignedZeroNaNAndSkip() {
        final double[] negZeros = DoubleStream.repeat(-0.0, 20).toArray();
        assertEquals(20, negZeros.length);
        for (final double d : negZeros) {
            assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(d));
        }

        assertEquals(15, DoubleStream.repeat(2.5, 20).skip(5).count());
        assertEquals(125.0, DoubleStream.repeat(2.5, 100).limit(50).sum(), 0.0);
        assertTrue(Double.isNaN(DoubleStream.repeat(Double.NaN, 3).min().getAsDouble()));
        assertTrue(Double.isNaN(DoubleStream.repeat(Double.NaN, 30).max().getAsDouble()));
        assertEquals(0, DoubleStream.repeat(1.0, 0).count());
        assertThrows(IllegalArgumentException.class, () -> DoubleStream.repeat(1.0, -1));
    }

    @Test
    public void testConcatArraysAndListWithNullRows() {
        assertArrayEquals(new double[] { 4, 5 }, DoubleStream.concat(new double[] { 1, 2 }, null, new double[] { 3, 4, 5 }).skip(3).toArray());
        assertEquals(5, DoubleStream.concat(new double[] { 1, 2 }, null, new double[] { 3, 4, 5 }).count());

        final double[] big = new double[20];
        for (int i = 0; i < big.length; i++) {
            big[i] = i;
        }

        final List<double[]> rows = new ArrayList<>();
        rows.add(big);
        rows.add(null);
        rows.add(new double[] { 100 });
        rows.add(big);
        final DoubleList expected = new DoubleList();
        for (int i = 2; i < 20; i++) {
            expected.add(i);
        }
        expected.add(100);
        expected.addAll(big);
        assertEquals(expected, DoubleStream.concat(rows).skip(2).toDoubleList());
        assertEquals(39, DoubleStream.concat(rows).skip(2).count());
    }

    @Test
    public void testConcatStreamsClosesEachInputOnce() {
        final AtomicInteger closed = new AtomicInteger();
        final List<DoubleStream> streams = Arrays.asList(DoubleStream.of(1, 2).onClose(closed::incrementAndGet), null,
                DoubleStream.of(3).onClose(closed::incrementAndGet));
        final DoubleStream s = DoubleStream.concat(streams);
        assertArrayEquals(new double[] { 1, 2, 3 }, s.toArray());
        assertEquals(2, closed.get());
    }

    @Test
    public void testIterateVariants() {
        assertEquals(0, DoubleStream.iterate(1.0, d -> d > 5, d -> d + 1).count());
        assertArrayEquals(new double[] { 1000.0, 500.0, 250.0, 125.0, 62.5, 31.25, 15.625, 7.8125, 3.90625, 1.953125 },
                DoubleStream.iterate(1000.0, d -> d > 1.0, d -> d / 2).toArray());
        final AtomicInteger remaining = new AtomicInteger(9);
        assertArrayEquals(new double[] { 2.0, 4.0, 8.0, 16.0, 32.0, 64.0, 128.0, 256.0, 512.0 },
                DoubleStream.iterate(2.0, () -> remaining.getAndDecrement() > 0, d -> d * 2).toArray());
        final double[] state = { 1.0 };
        assertArrayEquals(new double[] { 1.0, 2.0, 3.0, 4.0, 5.0 }, DoubleStream.iterate(() -> state[0] <= 5.0, () -> state[0]++).toArray());
        assertArrayEquals(new double[] { 2.0, 3.0, 4.5, 6.75, 10.125, 15.1875 }, DoubleStream.iterate(2.0, d -> d * 1.5).limit(6).toArray());
    }

    @Test
    public void testZipAndMergeFactories() {
        assertArrayEquals(new double[] { 10.0, 13.0, 13.0, 9.0 },
                DoubleStream.zip(new double[] { 1, 2 }, new double[] { 3, 4, 5 }, new double[] { 6, 7, 8, 9 }, 0, 0, 0, (x, y, z) -> x + y + z).toArray());
        assertArrayEquals(new double[] { 10.0, 13.0, 13.0, 9.0 },
                DoubleStream.zip(DoubleIterator.of(1, 2), DoubleIterator.of(3, 4, 5), DoubleIterator.of(6, 7, 8, 9), 0, 0, 0, (x, y, z) -> x + y + z)
                        .toArray());
        assertArrayEquals(new double[] { 9.0, 12.0 },
                DoubleStream.zip(Arrays.asList(DoubleStream.of(1, 2), DoubleStream.of(3, 4), DoubleStream.of(5, 6)), v -> v[0] + v[1] + v[2]).toArray());
        assertThrows(NullPointerException.class, () -> DoubleStream.zip(Arrays.asList(DoubleStream.of(1), DoubleStream.of(2)), v -> null).toArray());
        assertThrows(NullPointerException.class,
                () -> DoubleStream.zip(Arrays.asList(DoubleStream.of(1), DoubleStream.of(2)), new double[] { 0, 0 }, v -> null).toArray());

        assertArrayEquals(new double[] { 5.0, 4.0, 3.0, 2.0, 1.0, 0.0 },
                DoubleStream
                        .merge(new double[] { 5, 3, 1 }, new double[] { 4, 2, 0 },
                                (x, y) -> Double.compare(x, y) > 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());

        final List<DoubleStream> five = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            five.add(DoubleStream.iterate(idx + 1.0, d -> d + 5).limit(3));
        }
        final double[] expected = new double[15];
        for (int i = 0; i < 15; i++) {
            expected[i] = i + 1;
        }
        assertArrayEquals(expected, DoubleStream.merge(five, DeepReview20261127G26Test::ascending).toArray());
    }

    @Test
    public void testDeferredTransformViaJdkStreamCloseBeforeTraversal() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger transferred = new AtomicInteger();
        final DoubleStream source = DoubleStream.of(1, 2, 3).onClose(closed::incrementAndGet);
        final DoubleStream result = source.transformViaJdkStream(s -> {
            transferred.incrementAndGet();
            return s.map(x -> x * 2);
        }, true);
        result.close();
        assertEquals(0, transferred.get());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, source::count);

        assertArrayEquals(new double[] { 2, 4, 6 }, DoubleStream.of(1, 2, 3).transformViaJdkStream(s -> s.map(x -> x * 2), true).toArray());
        assertArrayEquals(new double[] { 1, 2, 3 }, DoubleStream.of(3, 1, 2).transformViaJdkStream(s -> s.sorted()).toArray());
    }

    @Test
    public void testDeferNullSupplierResultAndCloseBeforeTraversal() {
        assertEquals(0, DoubleStream.defer(() -> null).count());

        final AtomicInteger supplied = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final DoubleStream deferred = DoubleStream.defer(() -> {
            supplied.incrementAndGet();
            return DoubleStream.of(1, 2).onClose(closed::incrementAndGet);
        });
        deferred.close();
        // deep review 2026-11-30 (round 6, primitive defer): closing an untraversed deferred stream no longer calls the
        // supplier, as Stream.defer (it was called once so that the supplied stream could be closed: 1 and 1).
        assertEquals(0, supplied.get());
        assertEquals(0, closed.get());

        // Once a traversal has started, the supplied stream is closed with the deferred one as before.
        final DoubleStream traversed = DoubleStream.defer(() -> {
            supplied.incrementAndGet();
            return DoubleStream.of(1, 2).onClose(closed::incrementAndGet);
        });
        assertTrue(traversed.iterator().hasNext());
        traversed.close();
        assertEquals(1, supplied.get());
        assertEquals(1, closed.get());
    }
}
