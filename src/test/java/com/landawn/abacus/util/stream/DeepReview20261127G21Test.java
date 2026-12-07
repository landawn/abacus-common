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
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.u.OptionalInt;

/**
 * Deep review 2026-11-27, group G21: AbstractIntStream, ArrayIntStream and IteratorIntStream.
 */
public class DeepReview20261127G21Test extends TestBase {

    /** Array-backed (whole array and a slice) and iterator-backed sources over the same elements. */
    private static List<Function<int[], IntStream>> sequentialSources() {
        final List<Function<int[], IntStream>> list = new ArrayList<>();
        list.add(IntStream::of);
        list.add(a -> {
            final int[] padded = new int[a.length + 4];
            System.arraycopy(a, 0, padded, 2, a.length);
            return IntStream.of(padded, 2, 2 + a.length);
        });
        list.add(a -> IntStream.of(IntIterator.of(a)));
        list.add(a -> IntStream.of(a).map(i -> i)); // iterator-backed, without a bulk advance
        return list;
    }

    private static List<Function<int[], IntStream>> sources(final boolean sortedInput) {
        final List<Function<int[], IntStream>> list = new ArrayList<>(sequentialSources());

        if (sortedInput) {
            list.add(a -> IntStream.of(a).sorted());
            list.add(a -> IntStream.of(IntIterator.of(a)).sorted().filter(i -> true));
        }

        return list;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap / flatMapTo* / flatMapToObj: an iterator obtained before close() stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    private static List<Function<int[], IntStream>> flatMapSources() {
        return Arrays.asList(IntStream::of, a -> IntStream.of(IntIterator.of(a)));
    }

    @Test
    public void test_flatMap_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<int[], IntStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final IntStream s = src.apply(new int[] { 1, 2 })
                    .onClose(() -> events.add("up"))
                    .flatMap(i -> IntStream.of(i, i * 10).onClose(() -> events.add("child" + i)));
            final IntIterator iter = s.iterator();

            assertEquals(1, iter.nextInt());
            s.close();
            assertEquals(Arrays.asList("child1", "up"), events);

            // r156..base: hasNext() still returned true and nextInt() returned 10 from the closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
            assertEquals(Arrays.asList("child1", "up"), events);
        }
    }

    @Test
    public void test_flatMap_elementReportedBeforeCloseIsStillReturned() {
        // The closed flag is checked in hasNext() only: an element hasNext() already reported before close() is still
        // returned by next() (as StreamFlatMapCleanupReview20261009Test pins); the iterator stops after it.
        for (final Function<int[], IntStream> src : flatMapSources()) {
            final IntStream s = src.apply(new int[] { 1, 2 }).flatMap(i -> IntStream.of(i, i * 10));
            final IntIterator iter = s.iterator();

            assertEquals(1, iter.nextInt());
            assertTrue(iter.hasNext());
            s.close();
            assertEquals(10, iter.nextInt());
            assertFalse(iter.hasNext());

            final Stream<String> objs = src.apply(new int[] { 1, 2 }).flatMapToObj(i -> Stream.of("a" + i, "b" + i));
            final Iterator<String> objIter = objs.iterator();

            assertEquals("a1", objIter.next());
            assertTrue(objIter.hasNext());
            objs.close();
            assertEquals("b1", objIter.next());
            assertFalse(objIter.hasNext());
        }
    }

    @Test
    public void test_flatMapToPrimitives_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<int[], IntStream> src : flatMapSources()) {
            {
                final CharStream s = src.apply(new int[] { 1, 2 }).flatMapToChar(i -> CharStream.of((char) ('a' + i), (char) ('A' + i)));
                final CharIterator iter = s.iterator();
                assertEquals('b', iter.nextChar());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextChar);
            }
            {
                final ByteStream s = src.apply(new int[] { 1, 2 }).flatMapToByte(i -> ByteStream.of((byte) i, (byte) (i * 10)));
                final ByteIterator iter = s.iterator();
                assertEquals(1, iter.nextByte());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextByte);
            }
            {
                final ShortStream s = src.apply(new int[] { 1, 2 }).flatMapToShort(i -> ShortStream.of((short) i, (short) (i * 10)));
                final ShortIterator iter = s.iterator();
                assertEquals(1, iter.nextShort());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextShort);
            }
            {
                final LongStream s = src.apply(new int[] { 1, 2 }).flatMapToLong(i -> LongStream.of(i, i * 10L));
                final LongIterator iter = s.iterator();
                assertEquals(1L, iter.nextLong());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextLong);
            }
            {
                final FloatStream s = src.apply(new int[] { 1, 2 }).flatMapToFloat(i -> FloatStream.of(i, i * 10f));
                final FloatIterator iter = s.iterator();
                assertEquals(1f, iter.nextFloat());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextFloat);
            }
            {
                final DoubleStream s = src.apply(new int[] { 1, 2 }).flatMapToDouble(i -> DoubleStream.of(i, i * 10d));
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
        for (final Function<int[], IntStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final Stream<String> s = src.apply(new int[] { 1, 2 }).flatMapToObj(i -> Stream.of("a" + i, "b" + i).onClose(() -> events.add("child" + i)));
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
        for (final Function<int[], IntStream> src : flatMapSources()) {
            final IntList seen = new IntList();
            final IntStream[] holder = new IntStream[1];
            holder[0] = src.apply(new int[] { 1, 2, 3 }).flatMap(i -> IntStream.of(i, i * 10, i * 100));

            final IntIterator iter = holder[0].iterator();

            while (iter.hasNext()) {
                final int v = iter.nextInt();
                seen.add(v);

                if (v == 10) {
                    holder[0].close();
                }
            }

            // r156..base: [1, 10, 100] - the rest of the closed child was still emitted.
            assertEquals(IntList.of(1, 10), seen);
        }
    }

    @Test
    public void test_flatMap_unchangedWithoutClose() {
        for (final Function<int[], IntStream> src : sources(false)) {
            assertArrayEquals(new int[] { 1, 10, 3, 30 }, src.apply(new int[] { 1, 2, 3 }).flatMap(i -> i == 2 ? null : IntStream.of(i, i * 10)).toArray());
            assertArrayEquals(new long[] { 1, 10, 3, 30 },
                    src.apply(new int[] { 1, 2, 3 }).flatMapToLong(i -> i == 2 ? LongStream.empty() : LongStream.of(i, i * 10L)).toArray());
            assertEquals(Arrays.asList("1", "3"), src.apply(new int[] { 1, 2, 3 }).flatMapToObj(i -> i == 2 ? null : Stream.of(String.valueOf(i))).toList());
            assertEquals(4, src.apply(new int[] { 1, 2 }).flatMap(i -> IntStream.of(i, i)).count());
            assertArrayEquals(new int[] { 2, 2 }, src.apply(new int[] { 1, 2 }).flatMap(i -> IntStream.of(i, i)).skip(2).toArray());
        }

        // A mapper that closes the stream still stops it (already the case before this review).
        final IntStream[] holder = new IntStream[1];
        holder[0] = IntStream.of(1, 2, 3).flatMap(i -> {
            if (i == 2) {
                holder[0].close();
            }

            return IntStream.of(i, i);
        });
        final IntIterator iter = holder[0].iterator();
        final IntList seen = new IntList();

        while (iter.hasNext()) {
            seen.add(iter.nextInt());
        }

        assertEquals(IntList.of(1, 1), seen);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Regression pins: array- and iterator-backed implementations agree with a reference for the reordering and
    // replaying stages and their bulk paths (count / skip / limit / step / toArray after a partial read).
    // ---------------------------------------------------------------------------------------------------------------

    private static void checkStage(final String name, final int[] a, final UnaryOperator<IntStream> op, final int[] expected) {
        int si = 0;

        for (final Function<int[], IntStream> src : sequentialSources()) {
            final String tag = name + " src" + si++ + " " + Arrays.toString(a);

            assertArrayEquals(expected, op.apply(src.apply(a)).toArray(), tag);
            assertEquals(expected.length, op.apply(src.apply(a)).count(), tag);

            for (int k = 0; k <= expected.length + 1; k++) {
                final int n = k;
                final int from = Math.min(k, expected.length);
                assertArrayEquals(Arrays.copyOfRange(expected, from, expected.length), op.apply(src.apply(a)).skip(n).toArray(), tag + " skip " + k);
                assertEquals(expected.length - from, op.apply(src.apply(a)).skip(n).count(), tag + " skip count " + k);
                assertArrayEquals(Arrays.copyOfRange(expected, 0, from), op.apply(src.apply(a)).limit(n).toArray(), tag + " limit " + k);

                final IntIterator iter = op.apply(src.apply(a)).iterator();
                final IntList got = new IntList();

                for (int j = 0; j < k && iter.hasNext(); j++) {
                    got.add(iter.nextInt());
                }

                got.addAll(IntList.of(iter.toArray()));
                assertArrayEquals(expected, got.toArray(), tag + " partial read + toArray " + k);

                for (int step = 2; step <= 3; step++) {
                    final int st = step;
                    final IntList stepped = new IntList();

                    for (int q = 0; q < expected.length; q += step) {
                        stepped.add(expected[q]);
                    }

                    assertArrayEquals(stepped.toArray(), op.apply(src.apply(a)).step(st).toArray(), tag + " step " + step);
                    assertArrayEquals(Arrays.copyOfRange(stepped.toArray(), Math.min(k, stepped.size()), stepped.size()),
                            op.apply(src.apply(a)).step(st).skip(n).toArray(), tag + " step " + step + " skip " + k);
                }
            }
        }
    }

    private static int[] sortedCopy(final int[] a) {
        final int[] b = a.clone();
        Arrays.sort(b);
        return b;
    }

    private static int[] reversedCopy(final int[] a) {
        final int[] b = a.clone();
        N.reverse(b);
        return b;
    }

    @Test
    public void test_reorderingAndReplayingStages_agreeAcrossImplementations() {
        final Random rnd = new Random(20261127);

        for (int len = 0; len <= 7; len++) {
            for (int rep = 0; rep < 3; rep++) {
                final int[] a = new int[len];

                for (int i = 0; i < len; i++) {
                    a[i] = rnd.nextInt(5) - 2;
                }

                final int[] sorted = sortedCopy(a);

                checkStage("reversed", a, IntStream::reversed, reversedCopy(a));
                checkStage("sorted", a, IntStream::sorted, sorted);
                checkStage("reverseSorted", a, IntStream::reverseSorted, reversedCopy(sorted));
                checkStage("distinct", a, IntStream::distinct, Arrays.stream(a).distinct().toArray());
                checkStage("sorted.distinct", a, s -> s.sorted().distinct(), Arrays.stream(sorted).distinct().toArray());

                for (final int d : new int[] { -9, -1, 0, 1, 3, 8, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
                    final int[] rotated = a.clone();
                    N.rotate(rotated, d);
                    checkStage("rotated " + d, a, s -> s.rotated(d), rotated);
                }

                for (int r = 0; r <= 3; r++) {
                    final long rounds = r;
                    final IntList expected = new IntList();

                    for (int q = 0; q < r; q++) {
                        expected.addAll(a);
                    }

                    checkStage("cycled " + r, a, s -> s.cycled(rounds), expected.toArray());

                    if (len > 0) {
                        checkStage("cycled().limit " + r, a, s -> s.cycled().limit(rounds * a.length), expected.toArray());
                    }
                }
            }
        }
    }

    @Test
    public void test_terminalOperations_agreeAcrossImplementations() {
        final Random rnd = new Random(7);
        final List<Integer> c = Arrays.asList(1, 1, 2, -1, 9, 9);

        for (int len = 0; len <= 8; len++) {
            for (int rep = 0; rep < 3; rep++) {
                final int[] a0 = new int[len];

                for (int i = 0; i < len; i++) {
                    a0[i] = rnd.nextInt(7) - 3;
                }

                for (final boolean sortedInput : new boolean[] { false, true }) {
                    final int[] a = sortedInput ? sortedCopy(a0) : a0;
                    final int[] s = sortedCopy(a);
                    int si = 0;

                    for (final Function<int[], IntStream> src : sources(sortedInput)) {
                        final String tag = "src" + si++ + " " + Arrays.toString(a);

                        for (int k = 1; k <= len + 1; k++) {
                            final int kk = k;
                            final int[] topK = Arrays.copyOfRange(s, Math.max(0, len - k), len);
                            assertEquals(k <= len ? (Integer) s[len - k] : null, boxed(src.apply(a).kthLargest(kk)), tag + " kthLargest " + k);
                            assertArrayEquals(topK, src.apply(a).top(kk).sorted().toArray(), tag + " top " + k);
                            assertArrayEquals(topK, src.apply(a).top(kk, Integer::compare).sorted().toArray(), tag + " top cmp " + k);
                            assertArrayEquals(Arrays.copyOfRange(s, 0, Math.min(k, len)),
                                    src.apply(a).top(kk, java.util.Comparator.reverseOrder()).sorted().toArray(), tag + " top reversed " + k);
                        }

                        assertEquals(len == 0 ? null : (Integer) s[0], boxed(src.apply(a).min()), tag);
                        assertEquals(len == 0 ? null : (Integer) s[len - 1], boxed(src.apply(a).max()), tag);
                        assertEquals(len == 0 ? null : (Integer) a[0], boxed(src.apply(a).first()), tag);
                        assertEquals(len == 0 ? null : (Integer) a[len - 1], boxed(src.apply(a).last()), tag);
                        assertEquals(Arrays.stream(a).sum(), src.apply(a).sum(), tag);
                        assertEquals(len, src.apply(a).count(), tag);

                        for (int p = 0; p <= len; p++) {
                            assertEquals(p < len ? (Integer) a[p] : null, boxed(src.apply(a).elementAt(p)), tag + " elementAt " + p);
                        }

                        assertArrayEquals(multisetOp(a, c, false), src.apply(a).intersection(c).toArray(), tag + " intersection");
                        assertArrayEquals(multisetOp(a, c, true), src.apply(a).difference(c).toArray(), tag + " difference");
                        assertArrayEquals(symmetricDifference(a, c), src.apply(a).symmetricDifference(c).toArray(), tag + " symmetricDifference");
                        assertArrayEquals(sortedCopy(symmetricDifference(a, c)), src.apply(a).symmetricDifference(Multiset.create(c)).sorted().toArray(),
                                tag + " symmetricDifference(Multiset)");

                        final IntSummaryStatisticsView stats = new IntSummaryStatisticsView(src.apply(a).summaryStatisticsAndPercentiles().left());
                        assertEquals(len, stats.count, tag);

                        if (len > 0) {
                            assertEquals(Arrays.stream(a).sum(), stats.sum, tag);
                            assertEquals(s[0], stats.min, tag);
                            assertEquals(s[len - 1], stats.max, tag);
                        }

                        // The source array is never reordered by a terminal operation.
                        assertArrayEquals(sortedInput ? sortedCopy(a0) : a0, a, tag);
                    }
                }
            }
        }
    }

    private static final class IntSummaryStatisticsView {
        final long count;
        final long sum;
        final int min;
        final int max;

        IntSummaryStatisticsView(final java.util.IntSummaryStatistics s) {
            count = s.getCount();
            sum = s.getSum();
            min = s.getMin();
            max = s.getMax();
        }
    }

    private static Integer boxed(final OptionalInt o) {
        return o.isPresent() ? o.get() : null;
    }

    private static int[] multisetOp(final int[] a, final List<Integer> c, final boolean difference) {
        final Multiset<Integer> ms = Multiset.create(c);
        final IntList result = new IntList();

        for (final int v : a) {
            if (ms.remove(v) != difference) {
                result.add(v);
            }
        }

        return result.toArray();
    }

    private static int[] symmetricDifference(final int[] a, final List<Integer> c) {
        final Multiset<Integer> ms = Multiset.create(c);
        final IntList result = new IntList();

        for (final int v : a) {
            if (!ms.remove(v)) {
                result.add(v);
            }
        }

        for (final Integer v : c) {
            if (ms.remove(v)) {
                result.add(v);
            }
        }

        return result.toArray();
    }

    @Test
    public void test_cycledRounds_arrayBulkPaths() {
        final int[] a = { 4, 5, 6 };

        // O(1) count/advance/toArray of ArrayIntStream.cycled(rounds) after a partial read, against the element-by-element path.
        for (int read = 0; read <= 9; read++) {
            for (int skip = 0; skip <= 10; skip++) {
                final IntIterator arrayIter = IntStream.of(a).cycled(3).iterator();
                final IntIterator plainIter = IntStream.of(a).map(i -> i).cycled(3).iterator();

                for (int j = 0; j < read; j++) {
                    assertEquals(plainIter.hasNext(), arrayIter.hasNext());

                    if (plainIter.hasNext()) {
                        assertEquals(plainIter.nextInt(), arrayIter.nextInt());
                    }
                }

                final IntStream arrayRest = IntStream.of(arrayIter).skip(skip);
                final IntStream plainRest = IntStream.of(plainIter).skip(skip);
                assertArrayEquals(plainRest.toArray(), arrayRest.toArray(), "read " + read + " skip " + skip);
            }
        }

        assertEquals(3L * Integer.MAX_VALUE, IntStream.of(a).cycled(Integer.MAX_VALUE).count());
        assertThrows(ArithmeticException.class, () -> IntStream.of(a).cycled(Long.MAX_VALUE).count());
        assertTrue(IntStream.of(a).cycled(Long.MAX_VALUE).skip(Long.MAX_VALUE - 1).iterator().hasNext());
    }
}
