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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;

/**
 * Deep review 2026-11-27, group G33: AbstractShortStream, ArrayShortStream and IteratorShortStream.
 */
public class DeepReview20261127G33Test extends TestBase {

    /** Array-backed (whole array and a slice) and iterator-backed sources over the same elements. */
    private static List<Function<short[], ShortStream>> sequentialSources() {
        final List<Function<short[], ShortStream>> list = new ArrayList<>();
        list.add(ShortStream::of);
        list.add(a -> {
            final short[] padded = new short[a.length + 4];
            System.arraycopy(a, 0, padded, 2, a.length);
            return ShortStream.of(padded, 2, 2 + a.length);
        });
        list.add(a -> ShortStream.of(ShortIterator.of(a)));
        // An upstream stage without a bulk advance(): skip/step must fall back to reading element by element.
        list.add(a -> ShortStream.of(ShortIterator.of(a)).map(x -> x));
        return list;
    }

    /** One array-backed and one iterator-backed source: the two implementations of the flatMap templates. */
    private static List<Function<short[], ShortStream>> flatMapSources() {
        return Arrays.asList(ShortStream::of, a -> ShortStream.of(ShortIterator.of(a)));
    }

    private static short[] s(final int... values) {
        final short[] a = new short[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (short) values[i];
        }

        return a;
    }

    private static short[] random(final Random rnd, final int n, final int bound) {
        final short[] a = new short[n];

        for (int i = 0; i < n; i++) {
            a[i] = (short) (rnd.nextInt(bound) - bound / 2);
        }

        return a;
    }

    private static short[] toArray(final List<Short> list) {
        final short[] a = new short[list.size()];

        for (int i = 0; i < a.length; i++) {
            a[i] = list.get(i);
        }

        return a;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap / flatMapToInt / flatMapToObj: an iterator obtained before close() stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_flatMap_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final ShortStream stream = src.apply(s(1, 2))
                    .onClose(() -> events.add("up"))
                    .flatMap(x -> ShortStream.of(x, (short) (x * 10)).onClose(() -> events.add("child" + x)));
            final ShortIterator iter = stream.iterator();

            assertEquals(1, iter.nextShort());
            stream.close();
            assertEquals(Arrays.asList("child1", "up"), events);

            // base: hasNext() still returned true and nextShort() returned 10 from the already closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextShort);
            assertEquals(Arrays.asList("child1", "up"), events);
        }
    }

    @Test
    public void test_flatMapToInt_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final IntStream stream = src.apply(s(1, 2)).flatMapToInt(x -> IntStream.of(x, x * 10).onClose(() -> events.add("child" + x)));
            final IntIterator iter = stream.iterator();

            assertEquals(1, iter.nextInt());
            stream.close();
            assertEquals(Arrays.asList("child1"), events);

            // base: returned 10 from the already closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }
    }

    @Test
    public void test_flatMapToObj_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final Stream<String> stream = src.apply(s(1, 2)).flatMapToObj(x -> Stream.of("a" + x, "b" + x).onClose(() -> events.add("child" + x)));
            final Iterator<String> iter = stream.iterator();

            assertEquals("a1", iter.next());
            stream.close();
            assertEquals(Arrays.asList("child1"), events);

            // base: returned "b1" from the already closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void test_flatMap_closedByDownstreamActionStopsAtOnce() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final ShortList seen = new ShortList();
            final ShortStream stream = src.apply(s(1, 2, 3)).flatMap(x -> ShortStream.of(x, (short) (x * 10), (short) (x * 100)));
            final ShortIterator iter = stream.iterator();

            while (iter.hasNext()) {
                final short v = iter.nextShort();
                seen.add(v);

                if (v == 10) {
                    stream.close();
                }
            }

            // base: [1, 10, 100] - the rest of the closed child stream was still emitted.
            assertEquals(ShortList.of(s(1, 10)), seen);
        }
    }

    @Test
    public void test_flatMapToIntAndObj_closedByDownstreamActionStopsAtOnce() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final IntList seenInts = new IntList();
            final IntStream ints = src.apply(s(1, 2)).flatMapToInt(x -> IntStream.of(x, x * 10, x * 100));
            final IntIterator intIter = ints.iterator();

            while (intIter.hasNext()) {
                final int v = intIter.nextInt();
                seenInts.add(v);

                if (v == 10) {
                    ints.close();
                }
            }

            assertEquals(IntList.of(1, 10), seenInts);

            final List<String> seenObjs = new ArrayList<>();
            final Stream<String> objs = src.apply(s(1, 2)).flatMapToObj(x -> Stream.of("a" + x, "b" + x, "c" + x));
            final Iterator<String> objIter = objs.iterator();

            while (objIter.hasNext()) {
                final String v = objIter.next();
                seenObjs.add(v);

                if (v.equals("b1")) {
                    objs.close();
                }
            }

            assertEquals(Arrays.asList("a1", "b1"), seenObjs);
        }
    }

    @Test
    public void test_flatMap_unchangedWithoutClose() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();

            assertArrayEquals(s(1, 10, 3, 30),
                    src.apply(s(1, 2, 3))
                            .onClose(() -> events.add("up"))
                            .flatMap(x -> x == 2 ? null : ShortStream.of(x, (short) (x * 10)).onClose(() -> events.add("child" + x)))
                            .toArray());
            assertEquals(Arrays.asList("child1", "child3", "up"), events);

            assertArrayEquals(new int[] { 1, 10, 3, 30 },
                    src.apply(s(1, 2, 3)).flatMapToInt(x -> x == 2 ? IntStream.empty() : IntStream.of(x, x * 10)).toArray());
            assertEquals(Arrays.asList("1", "10", "3", "30"),
                    src.apply(s(1, 2, 3)).flatMapToObj(x -> x == 2 ? null : Stream.of(String.valueOf(x), String.valueOf(x * 10))).toList());

            // A closed stream that is read through a fresh terminal operation is still rejected.
            final ShortStream closed = src.apply(s(1)).flatMap(x -> ShortStream.of(x));
            closed.close();
            assertThrows(IllegalStateException.class, closed::toArray);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // IteratorShortStream.top: the sorted-tail result reports its sorted state, as ArrayShortStream.top's does
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_top_sortedTailIsMarkedSorted() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final ShortStream top = src.apply(s(5, -3, 9, 1, 7)).sorted().top(3);

            // base (iterator-backed): marked unsorted, so the following sorted() added a sorting stage.
            assertTrue(top.isSorted());
            assertSame(top, top.sorted());
            assertArrayEquals(s(5, 7, 9), top.toArray());

            final ShortStream byComparator = src.apply(s(5, -3, 9, 1, 7)).sorted().top(2, Short::compare);
            assertFalse(byComparator.isSorted()); // not the stream's own comparator: heap path, order unspecified
            final short[] heapResult = byComparator.toArray();
            Arrays.sort(heapResult);
            assertArrayEquals(s(7, 9), heapResult);

            assertFalse(src.apply(s(5, -3, 9, 1, 7)).top(3).isSorted()); // unsorted source: unchanged
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // AbstractShortStream.symmetricDifference(null / empty): this stream's elements, sorted state kept
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_symmetricDifference_nullOrEmptyKeepsSortedState() {
        for (final Function<short[], ShortStream> src : flatMapSources()) {
            final ShortStream withEmpty = src.apply(s(3, 1, 2)).sorted().symmetricDifference(new ArrayList<Short>());

            // base: marked unsorted, so the following sorted() added a sorting stage.
            assertTrue(withEmpty.isSorted());
            assertSame(withEmpty, withEmpty.sorted());
            assertArrayEquals(s(1, 2, 3), withEmpty.toArray());

            final ShortStream withNull = src.apply(s(3, 1, 2)).sorted().symmetricDifference(null);
            assertTrue(withNull.isSorted());
            assertArrayEquals(s(1, 2, 3), withNull.toArray());

            // A non-empty collection still yields an unsorted result (its own elements are appended).
            final ShortStream withElements = src.apply(s(3, 1, 2)).sorted().symmetricDifference(Arrays.asList((short) 0, (short) 2));
            assertFalse(withElements.isSorted());
            assertArrayEquals(s(1, 3, 0), withElements.toArray());

            assertFalse(src.apply(s(3, 1, 2)).symmetricDifference(new ArrayList<Short>()).isSorted()); // unsorted source: unchanged
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Cross-checks of the Short-specific and index-arithmetic paths against a naive model (all sources agree)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_step_skip_count_toArray_matchNaiveModel() {
        final Random rnd = new Random(1);

        for (int n = 0; n < 12; n++) {
            final short[] a = random(rnd, n, 100);

            for (int step = 1; step < 6; step++) {
                final List<Short> expected = new ArrayList<>();

                for (int i = 0; i < n; i += step) {
                    expected.add(a[i]);
                }

                for (int skip = 0; skip < 5; skip++) {
                    final short[] e = toArray(expected.subList(Math.min(skip, expected.size()), expected.size()));

                    for (final Function<short[], ShortStream> src : sequentialSources()) {
                        final String msg = "n=" + n + ", step=" + step + ", skip=" + skip;
                        assertArrayEquals(e, src.apply(a).step(step).skip(skip).toArray(), msg);
                        assertEquals(e.length, src.apply(a).step(step).skip(skip).count(), msg);
                        assertArrayEquals(e, src.apply(a).step(step).skip(skip).toShortList().toArray(), msg);
                    }
                }
            }
        }
    }

    @Test
    public void test_cycledRounds_skip_count_toArray_matchNaiveModel() {
        final Random rnd = new Random(2);

        for (int n = 0; n < 6; n++) {
            final short[] a = random(rnd, n, 100);

            for (int rounds = 0; rounds < 5; rounds++) {
                final List<Short> expected = new ArrayList<>();

                for (int k = 0; k < rounds; k++) {
                    for (final short v : a) {
                        expected.add(v);
                    }
                }

                for (int skip = 0; skip < 14; skip++) {
                    final short[] e = toArray(expected.subList(Math.min(skip, expected.size()), expected.size()));

                    for (final Function<short[], ShortStream> src : sequentialSources()) {
                        final String msg = "n=" + n + ", rounds=" + rounds + ", skip=" + skip;
                        assertArrayEquals(e, src.apply(a).cycled(rounds).skip(skip).toArray(), msg);
                        assertEquals(e.length, src.apply(a).cycled(rounds).skip(skip).count(), msg);

                        final ShortIterator iter = src.apply(a).cycled(rounds).skip(skip).iterator();
                        final List<Short> read = new ArrayList<>();

                        while (iter.hasNext()) {
                            read.add(iter.nextShort());
                        }

                        assertArrayEquals(e, toArray(read), msg);
                    }
                }
            }
        }
    }

    @Test
    public void test_rotated_reversed_sorted_reverseSorted_matchNaiveModel() {
        final Random rnd = new Random(3);

        for (int n = 0; n < 7; n++) {
            final short[] a = random(rnd, n, 100);

            for (final int distance : new int[] { 0, 1, -1, 2, -3, 5, 7, -8, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
                final short[] e = new short[n];

                for (int i = 0; i < n; i++) {
                    e[(int) (((i + (long) distance) % n + n) % n)] = a[i];
                }

                for (int skip = 0; skip < 4; skip++) {
                    final short[] ee = Arrays.copyOfRange(e, Math.min(skip, n), n);

                    for (final Function<short[], ShortStream> src : sequentialSources()) {
                        assertArrayEquals(ee, src.apply(a).rotated(distance).skip(skip).toArray(), "n=" + n + ", distance=" + distance);
                        assertEquals(ee.length, src.apply(a).rotated(distance).skip(skip).count());
                    }
                }
            }

            final short[] reversed = a.clone();
            N.reverse(reversed);
            final short[] sorted = a.clone();
            Arrays.sort(sorted);
            final short[] reverseSorted = sorted.clone();
            N.reverse(reverseSorted);

            for (int skip = 0; skip < 4; skip++) {
                final int from = Math.min(skip, n);

                for (final Function<short[], ShortStream> src : sequentialSources()) {
                    assertArrayEquals(Arrays.copyOfRange(reversed, from, n), src.apply(a).reversed().skip(skip).toArray());
                    assertArrayEquals(Arrays.copyOfRange(sorted, from, n), src.apply(a).sorted().skip(skip).toArray());
                    assertArrayEquals(Arrays.copyOfRange(reverseSorted, from, n), src.apply(a).reverseSorted().skip(skip).toArray());
                    assertArrayEquals(Arrays.copyOfRange(reverseSorted, from, n), src.apply(a).sorted().reverseSorted().skip(skip).toArray());
                }
            }
        }
    }

    @Test
    public void test_kthLargest_top_distinct_toSet_matchNaiveModel() {
        final Random rnd = new Random(4);

        // 5000 and 9000 elements with k > 512 take IteratorShortStream.kthLargest's heap + histogram path; values span the
        // whole short range (including negative values) for the 0xFFFF-indexed presence tables of distinct()/toSet().
        for (final int n : new int[] { 0, 1, 2, 5, 64, 65, 300, 5000, 9000 }) {
            final short[] a = random(rnd, n, n < 100 ? 20 : 65536);
            final short[] sorted = a.clone();
            Arrays.sort(sorted);

            for (final int k : new int[] { 1, 2, 3, 16, 17, 100, 511, 512, 513, 600, 4096, 4097, 5000, 8999, 9000, 9001 }) {
                for (final Function<short[], ShortStream> src : sequentialSources()) {
                    final String msg = "n=" + n + ", k=" + k;

                    if (k > n) {
                        assertFalse(src.apply(a).kthLargest(k).isPresent(), msg);
                        assertFalse(src.apply(a).sorted().kthLargest(k).isPresent(), msg);
                    } else {
                        assertEquals(sorted[n - k], src.apply(a).kthLargest(k).get(), msg);
                        assertEquals(sorted[n - k], src.apply(a).sorted().kthLargest(k).get(), msg);
                    }

                    final short[] expectedTop = Arrays.copyOfRange(sorted, Math.max(0, n - k), n);
                    final short[] top = src.apply(a).top(k).toArray();
                    Arrays.sort(top);
                    assertArrayEquals(expectedTop, top, msg);
                    // A sorted stream keeps its order on the sorted-tail path.
                    assertArrayEquals(expectedTop, src.apply(a).sorted().top(k).toArray(), msg);
                    final short[] topByComparator = src.apply(a).top(k, (x, y) -> Short.compare(x, y)).toArray();
                    Arrays.sort(topByComparator);
                    assertArrayEquals(expectedTop, topByComparator, msg);
                }
            }

            final short[] distinct = N.distinct(a);
            final short[] sortedDistinct = N.distinct(sorted);

            for (final Function<short[], ShortStream> src : sequentialSources()) {
                assertArrayEquals(distinct, src.apply(a).distinct().toArray());
                assertArrayEquals(sortedDistinct, src.apply(a).sorted().distinct().toArray());
                assertEquals(ShortStream.of(distinct).boxed().toSet(), src.apply(a).toSet());
                assertEquals(ShortStream.of(distinct).boxed().toSet(), src.apply(a).sorted().toSet());
            }
        }
    }
}
