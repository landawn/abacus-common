package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * Deep review 2026-12-04, group G30 (DoubleStream.java). This round changed only Javadoc in DoubleStream; these tests pin the
 * behaviour that the completed Javadoc now states (null array/iterator inputs of the static zip/merge factories, the
 * closing rule and the defaults copy of the N-ary zips) and a few class-Javadoc claims that were verified while reviewing.
 */
public class DeepReview20261204G30Test extends TestBase {

    private static final double[] NULL_ARRAY = null;
    private static final DoubleIterator NULL_ITERATOR = null;

    // G30-1: a null array is treated as an empty one by the static array zips and merges.
    @Test
    public void testNullArraysAreTreatedAsEmpty() {
        assertEquals(0, DoubleStream.zip(NULL_ARRAY, new double[] { 1, 2 }, Double::sum).count());
        assertEquals(0, DoubleStream.zip(new double[] { 1 }, NULL_ARRAY, new double[] { 2 }, (x, y, z) -> x + y + z).count());
        assertArrayEquals(new double[] { 11, 12 }, DoubleStream.zip(NULL_ARRAY, new double[] { 1, 2 }, 10, 20, Double::sum).toArray());
        assertArrayEquals(new double[] { 111, 112 },
                DoubleStream.zip(new double[] { 1 }, NULL_ARRAY, new double[] { 100, 101 }, 1, 10, 0, (x, y, z) -> x + y + z).toArray());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.merge(NULL_ARRAY, new double[] { 1, 2 }, (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(new double[] { 1, 2, 3 },
                DoubleStream.merge(new double[] { 1, 3 }, NULL_ARRAY, new double[] { 2 }, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());
    }

    // G30-1: a null iterator is treated as an empty one by the static iterator zips and merges.
    @Test
    public void testNullIteratorsAreTreatedAsEmpty() {
        assertEquals(0, DoubleStream.zip(NULL_ITERATOR, DoubleIterator.of(1, 2), Double::sum).count());
        assertEquals(0, DoubleStream.zip(DoubleIterator.of(1), NULL_ITERATOR, DoubleIterator.of(2), (x, y, z) -> x + y + z).count());
        assertArrayEquals(new double[] { 11, 12 }, DoubleStream.zip(NULL_ITERATOR, DoubleIterator.of(1, 2), 10, 20, Double::sum).toArray());
        assertArrayEquals(new double[] { 111, 112 },
                DoubleStream.zip(DoubleIterator.of(1), NULL_ITERATOR, DoubleIterator.of(100, 101), 1, 10, 0, (x, y, z) -> x + y + z).toArray());
        assertArrayEquals(new double[] { 1, 2 }, DoubleStream.merge(NULL_ITERATOR, DoubleIterator.of(1, 2), (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(new double[] { 1, 2, 3 },
                DoubleStream
                        .merge(DoubleIterator.of(1, 3), NULL_ITERATOR, DoubleIterator.of(2),
                                (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());
    }

    // G30-2: an already closed stream in the collection passed to an N-ary zip closes the streams before it and leaves
    // the ones after it untouched, as Stream.zip(Collection, ...) documents.
    @Test
    public void testNaryZipWithClosedInputClosesOnlyThePrecedingStreams() {
        for (final boolean padded : new boolean[] { false, true }) {
            final List<String> closed = new ArrayList<>();
            final DoubleStream a = DoubleStream.of(1).onClose(() -> closed.add("a"));
            final DoubleStream b = DoubleStream.of(2).onClose(() -> closed.add("b"));
            final DoubleStream c = DoubleStream.of(3).onClose(() -> closed.add("c"));
            b.close();
            closed.clear();

            if (padded) {
                assertThrows(IllegalStateException.class, () -> DoubleStream.zip(Arrays.asList(a, b, c), new double[] { 0, 0, 0 }, x -> x[0]));
            } else {
                assertThrows(IllegalStateException.class, () -> DoubleStream.zip(Arrays.asList(a, b, c), x -> x[0]));
            }

            assertEquals(Arrays.asList("a"), closed);
            assertEquals(3, c.sum(), 0.0); // c is still open
        }
    }

    // G30-3: the padded N-ary zip copies valuesForNone when it is called.
    @Test
    public void testNaryPaddedZipCopiesDefaults() {
        final double[] defaults = { -1, -2 };
        final DoubleStream zipped = DoubleStream.zip(Arrays.asList(DoubleStream.of(1, 2), DoubleStream.of(10)), defaults, x -> x[0] + x[1]);
        defaults[1] = -1000;

        assertArrayEquals(new double[] { 11, 0 }, zipped.toArray());
    }

    // Class Javadoc: distinct() and toSet() compare with Double.equals - one NaN, -0.0 and 0.0 distinct - also on a sorted stream.
    @Test
    public void testDistinctAndToSetUseDoubleEquals() {
        final double otherNaN = Double.longBitsToDouble(0x7ff8000000000001L);

        assertEquals(DoubleList.of(0.0, -0.0, Double.NaN), DoubleStream.of(0.0, -0.0, Double.NaN, otherNaN, Double.NaN).distinct().toDoubleList());
        assertEquals(DoubleList.of(-0.0, 0.0, Double.NaN), DoubleStream.of(0.0, -0.0, Double.NaN, otherNaN, Double.NaN).sorted().distinct().toDoubleList());
        assertEquals(3, DoubleStream.of(0.0, -0.0, Double.NaN, otherNaN).sorted().toSet().size());
        assertEquals(DoubleList.of(Double.NaN), DoubleStream.repeat(Double.NaN, 20).distinct().toDoubleList());
        assertEquals(DoubleList.of(Double.NaN), DoubleStream.repeat(Double.NaN, 3).distinct().toDoubleList());
    }

    // Class Javadoc: min()/max() propagate NaN (Math.min/Math.max), also on a sorted stream, where NaN sorts last.
    @Test
    public void testMinMaxPropagateNaNOnSortedStreams() {
        assertTrue(Double.isNaN(DoubleStream.of(3.0, Double.NaN, 1.0).sorted().min().get()));
        assertTrue(Double.isNaN(DoubleStream.of(DoubleList.of(3.0, Double.NaN, 1.0).iterator()).sorted().min().get()));
        assertTrue(Double.isNaN(DoubleStream.of(3.0, Double.NaN, 1.0).sorted().max().get()));
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(DoubleStream.of(0.0, -0.0).min().get()));
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(DoubleStream.of(-0.0, 0.0).max().get()));
    }

    // Class Javadoc: the compensated, overflow-safe sum()/average() examples.
    @Test
    public void testClassJavadocSumExamples() {
        final double max = Double.MAX_VALUE;

        assertEquals(1.0000000000000002E16, DoubleStream.of(1e16, 1.0, 1.0).sum(), 0.0);
        assertEquals(2.0, DoubleStream.of(1.0, 1e100, 1.0, -1e100).sum(), 0.0);
        assertEquals(Double.POSITIVE_INFINITY, DoubleStream.of(max, max).sum(), 0.0);
        assertEquals(max, DoubleStream.of(max, max).average().get(), 0.0);
        assertEquals(0.0, DoubleStream.of(max, max, -max, -max).sum(), 0.0);
        assertEquals(Double.NEGATIVE_INFINITY, DoubleStream.of(max, max, Double.NEGATIVE_INFINITY).sum(), 0.0);
        assertEquals(26.400000000000002, DoubleStream.of(1.5, 2.7, 3.1, 4.9, 5.2).filter(d -> d > 3.0).map(d -> d * 2).sum(), 0.0);
    }

    // G30-5, class Javadoc count() row: from(jdk) followed only by skip delegates count() (after the skip) to the JDK stream,
    // which may or may not run its own peek; any other abacus operation (here map) traverses the pipeline.
    @Test
    public void testCountOnFromJdkStream() {
        for (final boolean parallel : new boolean[] { false, true }) {
            final AtomicInteger peeks = new AtomicInteger();
            final java.util.stream.DoubleStream jdk = java.util.stream.IntStream.range(0, 10).asDoubleStream().peek(x -> peeks.incrementAndGet());
            assertEquals(7, DoubleStream.from(parallel ? jdk.parallel() : jdk).skip(3).count());

            final java.util.stream.DoubleStream jdk2 = java.util.stream.IntStream.range(0, 10).asDoubleStream().peek(x -> peeks.incrementAndGet());
            assertEquals(5, DoubleStream.from(parallel ? jdk2.parallel() : jdk2).skip(3).skip(2).count());

            peeks.set(0);
            final java.util.stream.DoubleStream jdk3 = java.util.stream.IntStream.range(0, 10).asDoubleStream().peek(x -> peeks.incrementAndGet());
            assertEquals(10, DoubleStream.from(parallel ? jdk3.parallel() : jdk3).map(x -> x).count());
            assertEquals(10, peeks.get());
        }
    }

    // mapMulti Javadoc: if the mapper throws, none of the values it emitted during that call reach the result.
    @Test
    public void testMapMultiDropsValuesOfAFailedCall() {
        final DoubleIterator iter = DoubleStream.of(1, 2, 3).mapMulti((d, consumer) -> {
            consumer.accept(d);

            if (d == 2) {
                throw new IllegalStateException("fails for 2");
            }

            consumer.accept(d * 10);
        }).iterator();

        final List<Object> out = new ArrayList<>();

        for (int i = 0; i < 8; i++) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                out.add(iter.nextDouble());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        assertEquals(Arrays.asList(1.0, 10.0, "EX", 3.0, 30.0), out);
        assertFalse(iter.hasNext());
    }
}
