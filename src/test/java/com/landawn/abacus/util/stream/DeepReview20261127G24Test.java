/*
 * Copyright (C) 2026 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-27, group G24: AbstractLongStream, ArrayLongStream and IteratorLongStream.
 */
public class DeepReview20261127G24Test extends TestBase {

    /** Array-backed (whole array and a slice) and iterator-backed sources over the same elements. */
    private static List<Function<long[], LongStream>> sequentialSources() {
        final List<Function<long[], LongStream>> list = new ArrayList<>();
        list.add(LongStream::of);
        list.add(a -> {
            final long[] padded = new long[a.length + 4];
            System.arraycopy(a, 0, padded, 2, a.length);
            return LongStream.of(padded, 2, 2 + a.length);
        });
        list.add(a -> LongStream.of(LongIterator.of(a)));
        list.add(a -> LongStream.of(a).map(v -> v)); // iterator-backed, without a bulk advance
        return list;
    }

    private static List<Function<long[], LongStream>> flatMapSources() {
        // parallel(1): the parallel streams run these stages through the sequential Array/IteratorLongStream code.
        return Arrays.asList(LongStream::of, a -> LongStream.of(LongIterator.of(a)), a -> LongStream.of(a).parallel(1),
                a -> LongStream.of(LongIterator.of(a)).parallel(1));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // average(): iterator-backed streams round the exact total once after an overflow, as array-backed ones do
    // ---------------------------------------------------------------------------------------------------------------

    /** The correctly rounded mean, computed independently (exact decimal quotient rounded to 40 digits, then to double). */
    private static double referenceMean(final long[] a) {
        BigInteger total = BigInteger.ZERO;

        for (final long v : a) {
            total = total.add(BigInteger.valueOf(v));
        }

        return new BigDecimal(total).divide(BigDecimal.valueOf(a.length), new MathContext(40)).doubleValue();
    }

    private static boolean partialSumOverflows(final long[] a) {
        long sum = 0;

        for (final long v : a) {
            final long r = sum + v;

            if (((sum ^ r) & (v ^ r)) < 0) {
                return true;
            }

            sum = r;
        }

        return false;
    }

    @Test
    public void test_average_afterOverflow_iteratorMatchesArray() {
        final long[][] cases = { //
                { 9184746790110183406L, 6761510649316521097L, 6741054041318478463L, 6629584888196887100L, 8850779753134520473L, 7284449621131545334L,
                        4809893583386544600L },
                { 5534025776941066066L, 7345404908996490428L, 6362740726141887817L, 7232593574782144284L, 9217488051413591235L, 8239732847869052868L,
                        9040998096298225494L },
                { 7803691438123235758L, 8837344367737138329L, 4869709655939488771L, 6729418628992091139L, 6246171409453133342L } };

        for (final long[] a : cases) {
            final double expected = referenceMean(a);
            assertEquals(expected, N.average(a), 0d);
            assertEquals(expected, LongStream.of(a).average().get(), 0d);
            // base: the total was converted to double before the division (two roundings): one ulp below.
            assertEquals(expected, LongStream.of(LongIterator.of(a)).average().get(), 0d);
            assertEquals(expected, LongStream.of(LongIterator.of(a)).parallel(2).average().get(), 0d);
            assertEquals(expected, LongStream.of(a).map(v -> v).average().get(), 0d);
        }
    }

    @Test
    public void test_average_partialOverflowThatCancels_iteratorMatchesArray() {
        // A running sum overflows, the next element brings the total back into the long range. N.average(long[], ...)
        // (ArrayLongStream) divides the exact total then; base IteratorLongStream converted the long total to double first.
        final long[] a = { 5069066699618966035L, 6650805962115111627L, -5840006905963255498L };
        final double expected = referenceMean(a);

        assertEquals(1.9599552519236073E18, expected, 0d);
        assertEquals(expected, LongStream.of(a).average().get(), 0d);
        assertEquals(expected, LongStream.of(LongIterator.of(a)).average().get(), 0d);

        // Without a partial overflow (other order) both convert the long total first and still agree with each other.
        final long[] b = { a[0], a[2], a[1] };
        assertEquals(LongStream.of(b).average().get(), LongStream.of(LongIterator.of(b)).average().get(), 0d);
    }

    @Test
    public void test_average_randomSweep_iteratorMatchesArray() {
        final Random rnd = new Random(20261127L);
        int overflowCases = 0;

        for (int round = 0; round < 3000; round++) {
            final int n = 1 + rnd.nextInt(9);
            final long[] a = new long[n];
            final int mode = round % 4;

            for (int i = 0; i < n; i++) {
                switch (mode) {
                    case 0:
                        a[i] = rnd.nextLong();
                        break;
                    case 1:
                        a[i] = Long.MAX_VALUE - (rnd.nextLong() >>> 2);
                        break;
                    case 2:
                        a[i] = Long.MIN_VALUE + (rnd.nextLong() >>> 2);
                        break;
                    default:
                        a[i] = rnd.nextInt(1000) - 500;
                        break;
                }
            }

            if (partialSumOverflows(a)) {
                overflowCases++;
                assertEquals(referenceMean(a), LongStream.of(LongIterator.of(a)).average().get(), 0d, () -> Arrays.toString(a));
            }

            final double fromArray = LongStream.of(a).average().get();
            assertEquals(fromArray, LongStream.of(LongIterator.of(a)).average().get(), 0d, () -> Arrays.toString(a));
            assertEquals(fromArray, LongStream.of(a).map(v -> v).average().get(), 0d, () -> Arrays.toString(a));
        }

        assertFalse(overflowCases < 1000, "too few overflow cases: " + overflowCases);
    }

    /**
     * The data of IteratorLongStreamTest.testAverage_overflowCarryMatchesExactSum (G099-05), whose reference
     * {@code BigInteger total.doubleValue() / n} pins the former double rounding: with this review's fix the
     * iterator-backed average equals {@code N.average(long...)} (the array-backed result) instead.
     */
    @Test
    public void test_average_g099Data_matchesArrayAverage() {
        final long max = Long.MAX_VALUE;
        final long min = Long.MIN_VALUE;
        final long[][] cases = { { max, 1 }, { max, 1, -2 }, { max, max, max, min, min, 5 }, { min, -1 }, { min, min, min, 7 }, { min, -1, 2 },
                { max, max, min, min, min, max }, { max - 1, 1, 1, -3 }, { 1L << 62, 1L << 62, 1L << 62, -(1L << 62) }, { max, max, max, max, max, max, max },
                { min, min, min, min, min, min, min }, { 0 }, { 5 }, { -5, 5 } };

        for (final long[] values : cases) {
            assertEquals(N.average(values), LongStream.of(LongIterator.of(values)).average().get(), 0d, Arrays.toString(values));
        }

        final Random random = new Random(20260926L);

        for (int round = 0; round < 200; round++) {
            final long[] values = new long[1 + random.nextInt(300)];

            for (int i = 0; i < values.length; i++) {
                values[i] = round % 3 == 0 ? random.nextLong() : (random.nextBoolean() ? max - random.nextInt(1000) : min + random.nextInt(1000));
            }

            assertEquals(N.average(values), LongStream.of(LongIterator.of(values)).average().get(), 0d, "round=" + round);
        }

        final long[] many = new long[10_000];
        Arrays.fill(many, max / 2 + 12345);
        assertEquals(N.average(many), LongStream.of(LongIterator.of(many)).average().get(), 0d);
        assertEquals(referenceMean(many), LongStream.of(LongIterator.of(many)).average().get(), 0d);
    }

    @Test
    public void test_average_edgeTotals() {
        final long M = Long.MAX_VALUE;
        final long m = Long.MIN_VALUE;
        final long[][] cases = { { M, M }, { m, m }, { M, M, M }, { m, m, m }, { M, 1, -2 }, { M, 1, -1 }, { M, M, m, m }, { m, -1, M, 1 },
                { M, M, M, M, M, M, M, M, M, M, m + 7 }, { 1, 2, 3 }, { -7 }, { 0, 0 } };

        for (final long[] a : cases) {
            final double fromArray = LongStream.of(a).average().get();
            assertEquals(fromArray, LongStream.of(LongIterator.of(a)).average().get(), 0d, () -> Arrays.toString(a));

            if (partialSumOverflows(a)) {
                assertEquals(referenceMean(a), fromArray, 0d, () -> Arrays.toString(a));
            }
        }

        // An exact zero total after overflows is +0.0 on both paths.
        assertEquals(Double.doubleToLongBits(0d), Double.doubleToLongBits(LongStream.of(LongIterator.of(M, 1, m, 0)).average().get()));
        assertEquals(Double.doubleToLongBits(0d), Double.doubleToLongBits(LongStream.of(M, 1, m, 0).average().get()));
        assertFalse(LongStream.of(LongIterator.of(new long[0])).average().isPresent());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap / flatMapTo* / flatMapToObj: an iterator obtained before close() stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_flatMap_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<long[], LongStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final LongStream s = src.apply(new long[] { 1, 2 })
                    .onClose(() -> events.add("up"))
                    .flatMap(v -> LongStream.of(v, v * 10).onClose(() -> events.add("child" + v)));
            final LongIterator iter = s.iterator();

            assertEquals(1L, iter.nextLong());
            s.close();
            assertEquals(Arrays.asList("child1", "up"), events);

            // base: hasNext() still returned true and nextLong() returned 10 from the closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextLong);
            assertEquals(Arrays.asList("child1", "up"), events);
        }
    }

    @Test
    public void test_flatMapToPrimitives_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<long[], LongStream> src : flatMapSources()) {
            {
                final IntStream s = src.apply(new long[] { 1, 2 }).flatMapToInt(v -> IntStream.of((int) v, (int) v * 10));
                final IntIterator iter = s.iterator();
                assertEquals(1, iter.nextInt());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextInt);
            }
            {
                final FloatStream s = src.apply(new long[] { 1, 2 }).flatMapToFloat(v -> FloatStream.of(v, v * 10f));
                final FloatIterator iter = s.iterator();
                assertEquals(1f, iter.nextFloat());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextFloat);
            }
            {
                final DoubleStream s = src.apply(new long[] { 1, 2 }).flatMapToDouble(v -> DoubleStream.of(v, v * 10d));
                final DoubleIterator iter = s.iterator();
                assertEquals(1d, iter.nextDouble());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextDouble);
            }
        }
    }

    @Test
    public void test_flatMapToObj_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<long[], LongStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final Stream<String> s = src.apply(new long[] { 1, 2 }).flatMapToObj(v -> Stream.of("a" + v, "b" + v).onClose(() -> events.add("child" + v)));
            final Iterator<String> iter = s.iterator();

            assertEquals("a1", iter.next());
            s.close();
            assertEquals(Arrays.asList("child1"), events);
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void test_flatMap_closedByDownstreamActionStopsAtOnce() {
        for (final Function<long[], LongStream> src : flatMapSources()) {
            final LongList seen = new LongList();
            final LongStream[] holder = new LongStream[1];
            holder[0] = src.apply(new long[] { 1, 2, 3 }).flatMap(v -> LongStream.of(v, v * 10, v * 100));

            final LongIterator iter = holder[0].iterator();

            while (iter.hasNext()) {
                final long v = iter.nextLong();
                seen.add(v);

                if (v == 10) {
                    holder[0].close();
                }
            }

            // base: [1, 10, 100] - the rest of the closed child was still emitted.
            assertEquals(LongList.of(1, 10), seen);
        }
    }

    @Test
    public void test_flatMap_unchangedWithoutClose() {
        for (final Function<long[], LongStream> src : sequentialSources()) {
            assertArrayEquals(new long[] { 1, 10, 3, 30 }, src.apply(new long[] { 1, 2, 3 }).flatMap(v -> v == 2 ? null : LongStream.of(v, v * 10)).toArray());
            assertArrayEquals(new int[] { 1, 10, 3, 30 },
                    src.apply(new long[] { 1, 2, 3 }).flatMapToInt(v -> v == 2 ? IntStream.empty() : IntStream.of((int) v, (int) v * 10)).toArray());
            assertArrayEquals(new double[] { 1, 10, 3, 30 },
                    src.apply(new long[] { 1, 2, 3 }).flatMapToDouble(v -> v == 2 ? null : DoubleStream.of(v, v * 10d)).toArray(), 0d);
            assertArrayEquals(new float[] { 1, 10 }, src.apply(new long[] { 1 }).flatMapToFloat(v -> FloatStream.of(v, v * 10f)).toArray(), 0f);
            assertEquals(Arrays.asList("1", "3"), src.apply(new long[] { 1, 2, 3 }).flatMapToObj(v -> v == 2 ? null : Stream.of(String.valueOf(v))).toList());
            assertEquals(4, src.apply(new long[] { 1, 2 }).flatMap(v -> LongStream.of(v, v)).count());
            assertArrayEquals(new long[] { 2, 2 }, src.apply(new long[] { 1, 2 }).flatMap(v -> LongStream.of(v, v)).skip(2).toArray());
        }

        // A mapper that closes the stream still stops it (already the case before this review).
        final LongStream[] holder = new LongStream[1];
        holder[0] = LongStream.of(1, 2, 3).flatMap(v -> {
            if (v == 2) {
                holder[0].close();
            }

            return LongStream.of(v, v);
        });
        final LongIterator iter = holder[0].iterator();
        final LongList seen = new LongList();

        while (iter.hasNext()) {
            seen.add(iter.nextLong());
        }

        assertEquals(LongList.of(1, 1), seen);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Regression pins: array- and iterator-backed implementations agree with a reference for the reordering and
    // replaying stages and their bulk paths (count / skip / toArray after a partial read).
    // ---------------------------------------------------------------------------------------------------------------

    private static void checkStage(final String name, final long[] a, final UnaryOperator<LongStream> op, final long[] expected) {
        for (final Function<long[], LongStream> src : sequentialSources()) {
            assertArrayEquals(expected, op.apply(src.apply(a)).toArray(), name + " toArray");
            assertEquals(expected.length, op.apply(src.apply(a)).count(), name + " count");

            for (int k = 0; k <= expected.length + 1; k++) {
                final int skip = k;
                final long[] tail = Arrays.copyOfRange(expected, Math.min(skip, expected.length), expected.length);
                assertArrayEquals(tail, op.apply(src.apply(a)).skip(skip).toArray(), name + " skip " + skip);

                // Partial read, then a bulk call on the same iterator.
                final LongIterator iter = op.apply(src.apply(a)).iterator();
                final LongList head = new LongList();

                for (int i = 0; i < skip && iter.hasNext(); i++) {
                    head.add(iter.nextLong());
                }

                assertArrayEquals(Arrays.copyOfRange(expected, 0, head.size()), head.toArray(), name + " head " + skip);
                final LongList rest = new LongList();

                while (iter.hasNext()) {
                    rest.add(iter.nextLong());
                }

                assertArrayEquals(tail, rest.toArray(), name + " rest " + skip);
            }
        }
    }

    @Test
    public void test_reorderingAndReplayingStages_agreeAcrossImplementations() {
        final long[] a = { 5, Long.MIN_VALUE, 3, Long.MAX_VALUE, 3, 0, -1 };

        checkStage("reversed", a, LongStream::reversed, new long[] { -1, 0, 3, Long.MAX_VALUE, 3, Long.MIN_VALUE, 5 });
        checkStage("rotated(2)", a, s -> s.rotated(2), new long[] { 0, -1, 5, Long.MIN_VALUE, 3, Long.MAX_VALUE, 3 });
        checkStage("rotated(-9)", a, s -> s.rotated(-9), new long[] { 3, Long.MAX_VALUE, 3, 0, -1, 5, Long.MIN_VALUE });
        checkStage("rotated(MIN)", a, s -> s.rotated(Integer.MIN_VALUE), rotateReference(a, Integer.MIN_VALUE));
        checkStage("sorted", a, LongStream::sorted, new long[] { Long.MIN_VALUE, -1, 0, 3, 3, 5, Long.MAX_VALUE });
        checkStage("reverseSorted", a, LongStream::reverseSorted, new long[] { Long.MAX_VALUE, 5, 3, 3, 0, -1, Long.MIN_VALUE });
        checkStage("distinct", a, LongStream::distinct, new long[] { 5, Long.MIN_VALUE, 3, Long.MAX_VALUE, 0, -1 });
        checkStage("sorted.distinct", a, s -> s.sorted().distinct(), new long[] { Long.MIN_VALUE, -1, 0, 3, 5, Long.MAX_VALUE });
        checkStage("step(3)", a, s -> s.step(3), new long[] { 5, Long.MAX_VALUE, -1 });
        checkStage("step(MAX)", a, s -> s.step(Long.MAX_VALUE), new long[] { 5 });
        checkStage("cycled(3)", new long[] { 1, 2 }, s -> s.cycled(3), new long[] { 1, 2, 1, 2, 1, 2 });
        checkStage("cycled().limit(5)", new long[] { 1, 2 }, s -> s.cycled().limit(5), new long[] { 1, 2, 1, 2, 1 });
        checkStage("scan", new long[] { 1, 2, 3 }, s -> s.scan(10, true, Long::sum), new long[] { 10, 11, 13, 16 });
    }

    private static long[] rotateReference(final long[] a, final int distance) {
        final List<Long> list = new ArrayList<>();

        for (final long v : a) {
            list.add(v);
        }

        java.util.Collections.rotate(list, distance);
        return list.stream().mapToLong(Long::longValue).toArray();
    }

    @Test
    public void test_terminalOperations_agreeAcrossImplementations() {
        final long[] a = { 5, Long.MIN_VALUE, 3, Long.MAX_VALUE, 3, 0, -1 };

        for (final Function<long[], LongStream> src : sequentialSources()) {
            assertEquals(Long.MAX_VALUE, src.apply(a).kthLargest(1).get());
            assertEquals(5L, src.apply(a).kthLargest(2).get());
            assertEquals(Long.MIN_VALUE, src.apply(a).kthLargest(7).get());
            assertFalse(src.apply(a).kthLargest(8).isPresent());
            assertEquals(3L, src.apply(a).sorted().kthLargest(3).get());
            assertArrayEquals(new long[] { 3, 5, Long.MAX_VALUE }, src.apply(a).top(3).sorted().toArray());
            assertArrayEquals(new long[] { 5, Long.MAX_VALUE }, src.apply(a).sorted().top(2).toArray());
            assertArrayEquals(new long[] { Long.MIN_VALUE, -1 }, src.apply(a).top(2, java.util.Comparator.reverseOrder()).sorted().toArray());
            assertEquals(N.sum(a), src.apply(a).sum());
            assertEquals(Long.MIN_VALUE, src.apply(a).min().get());
            assertEquals(Long.MAX_VALUE, src.apply(a).max().get());
            assertEquals(Long.MIN_VALUE, src.apply(a).sorted().min().get());
            assertEquals(Long.MAX_VALUE, src.apply(a).sorted().max().get());
            assertEquals(5L, src.apply(a).first().get());
            assertEquals(-1L, src.apply(a).last().get());
            assertEquals(3L, src.apply(a).elementAt(2).get());
        }
    }
}
