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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-27, group G27: AbstractDoubleStream, ArrayDoubleStream and IteratorDoubleStream.
 */
public class DeepReview20261127G27Test extends TestBase {

    /** An array-backed and an iterator-backed source over the same elements. */
    private static List<Function<double[], DoubleStream>> flatMapSources() {
        return Arrays.asList(DoubleStream::of, a -> DoubleStream.of(DoubleIterator.of(a)));
    }

    /** Array-backed (whole array and a slice) and iterator-backed sources over the same elements. */
    private static List<Function<double[], DoubleStream>> sequentialSources() {
        final List<Function<double[], DoubleStream>> list = new ArrayList<>();
        list.add(DoubleStream::of);
        list.add(a -> {
            final double[] padded = new double[a.length + 4];
            System.arraycopy(a, 0, padded, 2, a.length);
            return DoubleStream.of(padded, 2, 2 + a.length);
        });
        list.add(a -> DoubleStream.of(DoubleIterator.of(a)));
        list.add(a -> DoubleStream.of(a).map(d -> d)); // iterator-backed, without a bulk advance
        return list;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap / flatMapToInt/Long/Float / flatMapToObj: an iterator obtained before close() stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_flatMap_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<double[], DoubleStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final DoubleStream s = src.apply(new double[] { 1, 2 })
                    .onClose(() -> events.add("up"))
                    .flatMap(d -> DoubleStream.of(d, d * 10).onClose(() -> events.add("child" + (int) d)));
            final DoubleIterator iter = s.iterator();

            assertEquals(1d, iter.nextDouble());
            s.close();
            assertEquals(Arrays.asList("child1", "up"), events);

            // base: hasNext() still returned true and nextDouble() returned 10.0 from the closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextDouble);
            assertEquals(Arrays.asList("child1", "up"), events);
        }
    }

    @Test
    public void test_flatMap_elementReportedByHasNextBeforeCloseIsStillReturned() {
        for (final Function<double[], DoubleStream> src : flatMapSources()) {
            final DoubleStream s = src.apply(new double[] { 1, 2 }).flatMap(d -> DoubleStream.of(d, d * 10));
            final DoubleIterator iter = s.iterator();

            assertEquals(1d, iter.nextDouble());
            assertTrue(iter.hasNext());
            s.close();
            // Only hasNext() checks the closed flag: the element it already reported is still handed out.
            assertEquals(10d, iter.nextDouble());
            assertFalse(iter.hasNext());

            final Stream<String> o = src.apply(new double[] { 1, 2 }).flatMapToObj(d -> Stream.of("a" + (int) d, "b" + (int) d));
            final Iterator<String> oi = o.iterator();
            assertEquals("a1", oi.next());
            assertTrue(oi.hasNext());
            o.close();
            assertEquals("b1", oi.next());
            assertFalse(oi.hasNext());
        }
    }

    @Test
    public void test_flatMapToPrimitives_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<double[], DoubleStream> src : flatMapSources()) {
            {
                final IntStream s = src.apply(new double[] { 1, 2 }).flatMapToInt(d -> IntStream.of((int) d, (int) d * 10));
                final IntIterator iter = s.iterator();
                assertEquals(1, iter.nextInt());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextInt);
            }
            {
                final LongStream s = src.apply(new double[] { 1, 2 }).flatMapToLong(d -> LongStream.of((long) d, (long) d * 10));
                final LongIterator iter = s.iterator();
                assertEquals(1L, iter.nextLong());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextLong);
            }
            {
                final FloatStream s = src.apply(new double[] { 1, 2 }).flatMapToFloat(d -> FloatStream.of((float) d, (float) d * 10));
                final FloatIterator iter = s.iterator();
                assertEquals(1f, iter.nextFloat());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextFloat);
            }
        }
    }

    @Test
    public void test_flatMapToObj_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<double[], DoubleStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final Stream<String> s = src.apply(new double[] { 1, 2 })
                    .flatMapToObj(d -> Stream.of("a" + (int) d, "b" + (int) d).onClose(() -> events.add("child" + (int) d)));
            final Iterator<String> iter = s.iterator();

            assertEquals("a1", iter.next());
            s.close();
            assertEquals(Arrays.asList("child1"), events);
            // base: hasNext() returned true and next() returned "b1" from the closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void test_flatMap_closedByDownstreamActionStopsAtOnce() {
        for (final Function<double[], DoubleStream> src : flatMapSources()) {
            final DoubleList seen = new DoubleList();
            final DoubleStream[] holder = new DoubleStream[1];
            holder[0] = src.apply(new double[] { 1, 2, 3 }).flatMap(d -> DoubleStream.of(d, d * 10, d * 100));

            final DoubleIterator iter = holder[0].iterator();

            while (iter.hasNext()) {
                final double v = iter.nextDouble();
                seen.add(v);

                if (v == 10d) {
                    holder[0].close();
                }
            }

            // base: [1.0, 10.0, 100.0] - the rest of the closed child was still emitted.
            assertEquals(DoubleList.of(1, 10), seen);
        }
    }

    @Test
    public void test_flatMapToObj_closedByDownstreamActionStopsAtOnce() {
        for (final Function<double[], DoubleStream> src : flatMapSources()) {
            final List<String> seen = new ArrayList<>();
            final List<Stream<String>> holder = new ArrayList<>();
            holder.add(src.apply(new double[] { 1, 2 }).flatMapToObj(d -> Stream.of("a" + (int) d, "b" + (int) d, "c" + (int) d)));

            final Iterator<String> iter = holder.get(0).iterator();

            while (iter.hasNext()) {
                final String v = iter.next();
                seen.add(v);

                if ("b1".equals(v)) {
                    holder.get(0).close();
                }
            }

            // base: [a1, b1, c1]
            assertEquals(Arrays.asList("a1", "b1"), seen);
        }
    }

    @Test
    public void test_flatMap_unchangedWithoutClose() {
        for (final Function<double[], DoubleStream> src : sequentialSources()) {
            assertArrayEquals(new double[] { 1, 10, 3, 30 },
                    src.apply(new double[] { 1, 2, 3 }).flatMap(d -> d == 2 ? null : DoubleStream.of(d, d * 10)).toArray());
            assertArrayEquals(new int[] { 1, 10, 3, 30 },
                    src.apply(new double[] { 1, 2, 3 }).flatMapToInt(d -> d == 2 ? IntStream.empty() : IntStream.of((int) d, (int) d * 10)).toArray());
            assertArrayEquals(new long[] { 1, 10, 3, 30 },
                    src.apply(new double[] { 1, 2, 3 }).flatMapToLong(d -> d == 2 ? null : LongStream.of((long) d, (long) d * 10)).toArray());
            assertArrayEquals(new float[] { 1, 10, 3, 30 },
                    src.apply(new double[] { 1, 2, 3 })
                            .flatMapToFloat(d -> d == 2 ? FloatStream.empty() : FloatStream.of((float) d, (float) d * 10))
                            .toArray());
            assertEquals(Arrays.asList("1", "3"),
                    src.apply(new double[] { 1, 2, 3 }).flatMapToObj(d -> d == 2 ? null : Stream.of(String.valueOf((int) d))).toList());
            assertEquals(4, src.apply(new double[] { 1, 2 }).flatMap(d -> DoubleStream.of(d, d)).count());
            assertArrayEquals(new double[] { 2, 2 }, src.apply(new double[] { 1, 2 }).flatMap(d -> DoubleStream.of(d, d)).skip(2).toArray());
        }

        // A mapper that closes the stream still stops it (already the case before this review).
        final DoubleStream[] holder = new DoubleStream[1];
        holder[0] = DoubleStream.of(1, 2, 3).flatMap(d -> {
            if (d == 2) {
                holder[0].close();
            }

            return DoubleStream.of(d, d);
        });
        final DoubleIterator iter = holder[0].iterator();
        final DoubleList seen = new DoubleList();

        while (iter.hasNext()) {
            seen.add(iter.nextDouble());
        }

        assertEquals(DoubleList.of(1, 1), seen);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Regression pins: array-backed, iterator-backed and sorted paths agree with each other and with a reference.
    // ---------------------------------------------------------------------------------------------------------------

    private static final double[] SPECIALS = { Double.NaN, -0.0, 0.0, 1.0, -1.0, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 2.5 };

    private static double[] randomArray(final Random rnd, final int len) {
        final double[] a = new double[len];

        for (int i = 0; i < len; i++) {
            a[i] = rnd.nextInt(3) == 0 ? SPECIALS[rnd.nextInt(SPECIALS.length)] : rnd.nextInt(10);
        }

        return a;
    }

    private static DoubleStream sortedArrayStream(final double[] a) {
        final double[] sorted = a.clone();
        Arrays.sort(sorted);
        return new ArrayDoubleStream(sorted, 0, sorted.length, true, null);
    }

    @Test
    public void test_minMaxKthLargestDistinct_allPathsAgree_withNaNAndSignedZero() {
        final Random rnd = new Random(20261127);

        for (int t = 0; t < 500; t++) {
            final double[] a = randomArray(rnd, 1 + rnd.nextInt(30));
            final double[] sorted = a.clone();
            Arrays.sort(sorted);

            final String minMax = String.valueOf(DoubleStream.of(a).min()) + DoubleStream.of(a).max();
            assertEquals(minMax, String.valueOf(DoubleStream.of(DoubleIterator.of(a)).min()) + DoubleStream.of(DoubleIterator.of(a)).max());
            assertEquals(minMax, String.valueOf(sortedArrayStream(a).min()) + sortedArrayStream(a).max());
            assertEquals(minMax, String.valueOf(DoubleStream.of(DoubleIterator.of(a)).sorted().min()) + DoubleStream.of(DoubleIterator.of(a)).sorted().max());

            for (int k = 1; k <= a.length + 1; k++) {
                final String expected = k > a.length ? "OptionalDouble.empty" : "OptionalDouble[" + sorted[a.length - k] + "]";
                assertEquals(expected, String.valueOf(DoubleStream.of(a).kthLargest(k)), "k=" + k + " " + Arrays.toString(a));
                assertEquals(expected, String.valueOf(DoubleStream.of(DoubleIterator.of(a)).kthLargest(k)));
                assertEquals(expected, String.valueOf(sortedArrayStream(a).kthLargest(k)));
                assertEquals(expected, String.valueOf(DoubleStream.of(DoubleIterator.of(a)).sorted().kthLargest(k)));
            }

            final double[] distinct = DoubleStream.of(a).distinct().toArray();
            assertArrayEquals(distinct, DoubleStream.of(DoubleIterator.of(a)).distinct().toArray());
            assertArrayEquals(N.distinct(a), distinct);

            final double[] sortedDistinct = sortedArrayStream(a).distinct().toArray();
            assertArrayEquals(N.distinct(sorted), sortedDistinct);
            assertArrayEquals(sortedDistinct, DoubleStream.of(DoubleIterator.of(a)).sorted().distinct().toArray());
        }
    }

    @Test
    public void test_top_arrayAndIteratorPathsAgree() {
        final Random rnd = new Random(1127);

        for (int t = 0; t < 500; t++) {
            final double[] a = randomArray(rnd, 2 + rnd.nextInt(30));
            final int n = 1 + rnd.nextInt(a.length - 1);

            final double[] fromArray = DoubleStream.of(a).top(n).toArray();
            // The primitive heap mirrors the PriorityQueue transitions of N.top, so even the element order is the same.
            assertArrayEquals(N.top(a, 0, a.length, n, StreamBase.DOUBLE_COMPARATOR), fromArray);
            assertArrayEquals(fromArray, DoubleStream.of(DoubleIterator.of(a)).top(n).toArray());
            assertArrayEquals(DoubleStream.of(a).top(n, Comparator.naturalOrder()).toArray(),
                    DoubleStream.of(DoubleIterator.of(a)).top(n, Comparator.naturalOrder()).toArray());

            final double[] sorted = a.clone();
            Arrays.sort(sorted);
            final double[] tail = Arrays.copyOfRange(sorted, a.length - n, a.length);
            assertArrayEquals(tail, sortedArrayStream(a).top(n).toArray());
            assertArrayEquals(tail, DoubleStream.of(DoubleIterator.of(a)).sorted().top(n).toArray());

            final double[] reversedTop = DoubleStream.of(a).top(n, Comparator.reverseOrder()).sorted().toArray();
            assertArrayEquals(Arrays.copyOfRange(sorted, 0, n), reversedTop);
            assertArrayEquals(reversedTop, DoubleStream.of(DoubleIterator.of(a)).top(n, Comparator.reverseOrder()).sorted().toArray());
        }
    }

    @Test
    public void test_cycledRoundsAndStep_bulkPathsAfterPartialRead() {
        for (final Function<double[], DoubleStream> src : sequentialSources()) {
            for (int len = 1; len < 5; len++) {
                final double[] a = new double[len];

                for (int i = 0; i < len; i++) {
                    a[i] = i + 1;
                }

                for (int rounds = 2; rounds < 5; rounds++) {
                    final List<Double> all = new ArrayList<>();

                    for (int r = 0; r < rounds; r++) {
                        for (final double d : a) {
                            all.add(d);
                        }
                    }

                    for (int skip = 0; skip <= all.size() + 1; skip++) {
                        final List<Double> expected = all.subList(Math.min(skip, all.size()), all.size());
                        assertEquals(expected, src.apply(a).cycled(rounds).skip(skip).boxed().toList());
                        assertEquals(expected.size(), src.apply(a).cycled(rounds).skip(skip).count());
                        assertEquals(expected.size(), src.apply(a).cycled(rounds).skip(skip).toArray().length);
                    }
                }
            }

            for (int len = 0; len < 12; len++) {
                final double[] a = new double[len];

                for (int i = 0; i < len; i++) {
                    a[i] = i;
                }

                for (int step = 1; step < 5; step++) {
                    final List<Double> all = new ArrayList<>();

                    for (int i = 0; i < len; i += step) {
                        all.add((double) i);
                    }

                    for (int skip = 0; skip < 6; skip++) {
                        final List<Double> expected = all.subList(Math.min(skip, all.size()), all.size());
                        assertEquals(expected, src.apply(a).step(step).skip(skip).boxed().toList());
                        assertEquals(expected.size(), src.apply(a).step(step).skip(skip).count());
                        assertEquals(expected, DoubleList.of(src.apply(a).step(step).skip(skip).toArray()).boxed());
                    }
                }
            }
        }
    }

    @Test
    public void test_rotatedAndSymmetricDifference() {
        for (final Function<double[], DoubleStream> src : sequentialSources()) {
            assertArrayEquals(new double[] { 4, 5, 1, 2, 3 }, src.apply(new double[] { 1, 2, 3, 4, 5 }).rotated(Integer.MIN_VALUE).toArray());
            assertArrayEquals(new double[] { 3, 4, 5, 1, 2 }, src.apply(new double[] { 1, 2, 3, 4, 5 }).rotated(-2).toArray());
            assertArrayEquals(new double[] { 4, 5, 1, 2, 3 }, src.apply(new double[] { 1, 2, 3, 4, 5 }).rotated(7).toArray());

            final Multiset<Double> ms = new Multiset<>();
            ms.add(1.0, 3);
            ms.add(null, 2);
            ms.add(5.0);
            // A null element of the collection is emitted as 0.0, as flatmap does.
            assertArrayEquals(new double[] { 2, 1, 1, 0, 0, 5 }, src.apply(new double[] { 1, 2 }).symmetricDifference(ms).toArray());
            assertArrayEquals(new double[] { 2, 1, 0, 5, 0 },
                    src.apply(new double[] { 1, 2 }).symmetricDifference(Arrays.asList(1.0, null, 1.0, 5.0, null)).toArray());
        }
    }
}
