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
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-27, group G39: AbstractByteStream, ArrayByteStream and IteratorByteStream.
 */
public class DeepReview20261127G39Test extends TestBase {

    /** Array-backed (whole array and a slice) and iterator-backed sources over the same elements. */
    private static List<Function<byte[], ByteStream>> sequentialSources() {
        final List<Function<byte[], ByteStream>> list = new ArrayList<>();
        list.add(ByteStream::of);
        list.add(a -> {
            final byte[] padded = new byte[a.length + 4];
            System.arraycopy(a, 0, padded, 2, a.length);
            return ByteStream.of(padded, 2, 2 + a.length);
        });
        list.add(a -> ByteStream.of(ByteIterator.of(a)));
        // An upstream stage without a bulk advance(): skip/step must fall back to reading element by element.
        list.add(a -> ByteStream.of(ByteIterator.of(a)).map(x -> x));
        return list;
    }

    /** One array-backed and one iterator-backed source: the two implementations of the flatMap templates. */
    private static List<Function<byte[], ByteStream>> flatMapSources() {
        return Arrays.asList(ByteStream::of, a -> ByteStream.of(ByteIterator.of(a)));
    }

    private static byte[] b(final int... values) {
        final byte[] a = new byte[values.length];

        for (int i = 0; i < values.length; i++) {
            a[i] = (byte) values[i];
        }

        return a;
    }

    private static byte[] random(final Random rnd, final int n, final int bound) {
        final byte[] a = new byte[n];

        for (int i = 0; i < n; i++) {
            a[i] = (byte) (rnd.nextInt(bound) - bound / 2);
        }

        return a;
    }

    private static byte[] toArray(final List<Byte> list) {
        final byte[] a = new byte[list.size()];

        for (int i = 0; i < a.length; i++) {
            a[i] = list.get(i);
        }

        return a;
    }

    private static List<Byte> boxed(final byte[] a) {
        final List<Byte> list = new ArrayList<>(a.length);

        for (final byte v : a) {
            list.add(v);
        }

        return list;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatMap / flatMapToInt / flatMapToObj: an iterator obtained before close() stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_flatMap_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final ByteStream stream = src.apply(b(1, 2))
                    .onClose(() -> events.add("up"))
                    .flatMap(x -> ByteStream.of(x, (byte) (x * 10)).onClose(() -> events.add("child" + x)));
            final ByteIterator iter = stream.iterator();

            assertEquals(1, iter.nextByte());
            stream.close();
            assertEquals(Arrays.asList("child1", "up"), events);

            // base: hasNext() still returned true and nextByte() returned 10 from the already closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextByte);
            assertEquals(Arrays.asList("child1", "up"), events);
        }
    }

    @Test
    public void test_flatMapToInt_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final IntStream stream = src.apply(b(1, 2)).flatMapToInt(x -> IntStream.of(x, x * 10).onClose(() -> events.add("child" + x)));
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
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final Stream<String> stream = src.apply(b(1, 2)).flatMapToObj(x -> Stream.of("a" + x, "b" + x).onClose(() -> events.add("child" + x)));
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
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final ByteList seen = new ByteList();
            final ByteStream stream = src.apply(b(1, 2, 3)).flatMap(x -> ByteStream.of(x, (byte) (x * 10), (byte) (x * 20)));
            final ByteIterator iter = stream.iterator();

            while (iter.hasNext()) {
                final byte v = iter.nextByte();
                seen.add(v);

                if (v == 10) {
                    stream.close();
                }
            }

            // base: [1, 10, 20] - the rest of the closed child stream was still emitted.
            assertEquals(ByteList.of(b(1, 10)), seen);
        }
    }

    @Test
    public void test_flatMapToIntAndObj_closedByDownstreamActionStopsAtOnce() {
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final IntList seenInts = new IntList();
            final IntStream ints = src.apply(b(1, 2)).flatMapToInt(x -> IntStream.of(x, x * 10, x * 100));
            final IntIterator intIter = ints.iterator();

            while (intIter.hasNext()) {
                final int v = intIter.nextInt();
                seenInts.add(v);

                if (v == 10) {
                    ints.close();
                }
            }

            // base: [1, 10, 100].
            assertEquals(IntList.of(1, 10), seenInts);

            final List<String> seenObjs = new ArrayList<>();
            final Stream<String> objs = src.apply(b(1, 2)).flatMapToObj(x -> Stream.of("a" + x, "b" + x, "c" + x));
            final Iterator<String> objIter = objs.iterator();

            while (objIter.hasNext()) {
                final String v = objIter.next();
                seenObjs.add(v);

                if (v.equals("b1")) {
                    objs.close();
                }
            }

            // base: [a1, b1, c1].
            assertEquals(Arrays.asList("a1", "b1"), seenObjs);
        }
    }

    @Test
    public void test_flatMap_elementReportedBeforeCloseIsStillReturned() {
        // Only hasNext() checks the closed flag: an element hasNext() already reported is still handed out by next*()
        // (the rule StreamFlatMapCleanupReview20261009Test pins), and the iterator stops right after it.
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final ByteStream stream = src.apply(b(1, 2)).flatMap(x -> ByteStream.of(x, (byte) (x * 10)));
            final ByteIterator iter = stream.iterator();

            assertTrue(iter.hasNext());
            stream.close();
            assertEquals(1, iter.nextByte());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void test_flatMap_unchangedWithoutClose() {
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();

            assertArrayEquals(b(1, 10, 3, 30),
                    src.apply(b(1, 2, 3))
                            .onClose(() -> events.add("up"))
                            .flatMap(x -> x == 2 ? null : ByteStream.of(x, (byte) (x * 10)).onClose(() -> events.add("child" + x)))
                            .toArray());
            assertEquals(Arrays.asList("child1", "child3", "up"), events);

            assertArrayEquals(new int[] { 1, 10, 3, 30 },
                    src.apply(b(1, 2, 3)).flatMapToInt(x -> x == 2 ? IntStream.empty() : IntStream.of(x, x * 10)).toArray());
            assertEquals(Arrays.asList("1", "10", "3", "30"),
                    src.apply(b(1, 2, 3)).flatMapToObj(x -> x == 2 ? null : Stream.of(String.valueOf(x), String.valueOf(x * 10))).toList());

            // A closed stream that is read through a fresh terminal operation is still rejected.
            final ByteStream closed = src.apply(b(1)).flatMap(x -> ByteStream.of(x));
            closed.close();
            assertThrows(IllegalStateException.class, closed::toArray);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // AbstractByteStream.symmetricDifference(null / empty): this stream's elements, sorted state kept
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_symmetricDifference_nullOrEmptyKeepsSortedState() {
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final ByteStream withEmpty = src.apply(b(3, 1, 2)).sorted().symmetricDifference(new ArrayList<Byte>());

            // base: marked unsorted, so the following sorted() added a sorting stage.
            assertTrue(withEmpty.isSorted());
            assertSame(withEmpty, withEmpty.sorted());
            assertArrayEquals(b(1, 2, 3), withEmpty.toArray());

            final ByteStream withNull = src.apply(b(3, 1, 2)).sorted().symmetricDifference(null);
            assertTrue(withNull.isSorted());
            assertArrayEquals(b(1, 2, 3), withNull.toArray());

            final ByteStream withEmptyMultiset = src.apply(b(3, 1, 2)).sorted().symmetricDifference(new Multiset<Byte>());
            assertTrue(withEmptyMultiset.isSorted());
            assertArrayEquals(b(1, 2, 3), withEmptyMultiset.toArray());

            // A non-empty collection still yields an unsorted result (its own elements are appended); a collection that
            // holds only nulls takes that path too (each null is emitted as 0).
            final ByteStream withElements = src.apply(b(3, 1, 2)).sorted().symmetricDifference(Arrays.asList((byte) 0, (byte) 2));
            assertFalse(withElements.isSorted());
            assertArrayEquals(b(1, 3, 0), withElements.toArray());

            final ByteStream withOnlyNull = src.apply(b(3, 1, 2)).sorted().symmetricDifference(Arrays.asList((Byte) null));
            assertFalse(withOnlyNull.isSorted());
            assertArrayEquals(b(1, 2, 3, 0), withOnlyNull.toArray());

            assertFalse(src.apply(b(3, 1, 2)).symmetricDifference(new ArrayList<Byte>()).isSorted()); // unsorted source: unchanged
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Cross-checks of the byte-specific counting paths against a naive model (all sources agree)
    // ---------------------------------------------------------------------------------------------------------------

    /** Counts of the non-null Byte elements of c (other element types never match a byte stream element). */
    private static Map<Byte, Integer> byteCounts(final Collection<?> c) {
        final Map<Byte, Integer> counts = new HashMap<>();

        if (c != null) {
            for (final Object e : c) {
                if (e instanceof Byte) {
                    counts.merge((Byte) e, 1, Integer::sum);
                }
            }
        }

        return counts;
    }

    private static byte[] naiveIntersection(final byte[] a, final Collection<?> c) {
        final Map<Byte, Integer> counts = byteCounts(c);
        final List<Byte> result = new ArrayList<>();

        for (final byte v : a) {
            final Integer cnt = counts.get(v);

            if (cnt != null && cnt > 0) {
                counts.put(v, cnt - 1);
                result.add(v);
            }
        }

        return toArray(result);
    }

    private static byte[] naiveDifference(final byte[] a, final Collection<?> c) {
        final Map<Byte, Integer> counts = byteCounts(c);
        final List<Byte> result = new ArrayList<>();

        for (final byte v : a) {
            final Integer cnt = counts.get(v);

            if (cnt != null && cnt > 0) {
                counts.put(v, cnt - 1);
            } else {
                result.add(v);
            }
        }

        return toArray(result);
    }

    private static byte[] naiveSymmetricDifference(final byte[] a, final Collection<Byte> c) {
        final Map<Byte, Integer> counts = new HashMap<>(); // null key: the nulls of c

        if (c != null) {
            for (final Byte e : c) {
                counts.merge(e, 1, Integer::sum);
            }
        }

        final List<Byte> result = new ArrayList<>();

        for (final byte v : a) {
            final Integer cnt = counts.get(v);

            if (cnt != null && cnt > 0) {
                counts.put(v, cnt - 1);
            } else {
                result.add(v);
            }
        }

        if (c != null) {
            // c's remaining elements in c's iteration order (Multiset: grouped per element in entry order); null -> 0.
            for (final Byte e : c) {
                final Integer cnt = counts.get(e);

                if (cnt != null && cnt > 0) {
                    counts.put(e, cnt - 1);
                    result.add(e == null ? 0 : e);
                }
            }
        }

        return toArray(result);
    }

    @Test
    public void test_intersection_difference_symmetricDifference_matchNaiveModel() {
        final Random rnd = new Random(5);

        for (int round = 0; round < 60; round++) {
            final int n = rnd.nextInt(12);
            final byte[] a = random(rnd, n, 8);
            final List<Byte> list = new ArrayList<>();
            final int m = rnd.nextInt(10);

            for (int i = 0; i < m; i++) {
                list.add(rnd.nextInt(6) == 0 ? null : (byte) (rnd.nextInt(8) - 4));
            }

            final Multiset<Byte> multiset = new Multiset<>();

            for (final Byte e : list) {
                multiset.add(e);
            }

            // Non-Byte elements never match a byte element.
            final List<Object> mixed = new ArrayList<>(list);
            mixed.add(1);
            mixed.add((short) 2);

            for (final Collection<Byte> c : Arrays.<Collection<Byte>> asList(list, multiset, null, new ArrayList<>())) {
                for (final Function<byte[], ByteStream> src : sequentialSources()) {
                    final String msg = Arrays.toString(a) + " vs " + c;
                    assertArrayEquals(naiveIntersection(a, c), src.apply(a).intersection(c).toArray(), msg);
                    assertArrayEquals(naiveDifference(a, c), src.apply(a).difference(c).toArray(), msg);
                    assertArrayEquals(naiveSymmetricDifference(a, c), src.apply(a).symmetricDifference(c).toArray(), msg);
                }
            }

            for (final Function<byte[], ByteStream> src : sequentialSources()) {
                assertArrayEquals(naiveIntersection(a, mixed), src.apply(a).intersection(mixed).toArray());
                assertArrayEquals(naiveDifference(a, mixed), src.apply(a).difference(mixed).toArray());
            }
        }
    }

    @Test
    public void test_setOperations_keepSortedStateOfSortedSource() {
        for (final Function<byte[], ByteStream> src : flatMapSources()) {
            final ByteStream intersection = src.apply(b(5, 1, 3, 3)).sorted().intersection(Arrays.asList((byte) 3, (byte) 5));
            assertTrue(intersection.isSorted());
            assertArrayEquals(b(3, 5), intersection.toArray());

            final ByteStream difference = src.apply(b(5, 1, 3, 3)).sorted().difference(Arrays.asList((byte) 3, (byte) 5));
            assertTrue(difference.isSorted());
            assertArrayEquals(b(1, 3), difference.toArray());

            final ByteStream emptyDifference = src.apply(b(5, 1, 3, 3)).sorted().difference(new ArrayList<Byte>());
            assertTrue(emptyDifference.isSorted());
            assertArrayEquals(b(1, 3, 3, 5), emptyDifference.toArray());
        }
    }

    @Test
    public void test_distinct_toSet_toMultiset_kthLargest_matchNaiveModel() {
        final Random rnd = new Random(6);

        // 1025+ elements take ArrayByteStream.toMultiset's counting table, 513+ its toSet presence table; the full byte
        // range (including negative values) exercises the & 0xFF / + 128 indexing of every 256-slot table.
        for (final int n : new int[] { 0, 1, 2, 5, 64, 65, 300, 513, 1025, 3000 }) {
            final byte[] a = random(rnd, n, n < 100 ? 20 : 256);
            final byte[] sorted = a.clone();
            Arrays.sort(sorted);

            final Set<Byte> distinct = new LinkedHashSet<>(boxed(a));
            final byte[] distinctArray = toArray(new ArrayList<>(distinct));
            final Map<Byte, Integer> counts = byteCounts(boxed(a));

            for (final Function<byte[], ByteStream> src : sequentialSources()) {
                final String msg = "n=" + n;
                assertArrayEquals(distinctArray, src.apply(a).distinct().toArray(), msg);
                assertArrayEquals(toArray(new ArrayList<>(new LinkedHashSet<>(boxed(sorted)))), src.apply(a).sorted().distinct().toArray(), msg);
                assertEquals(distinct, src.apply(a).toSet(), msg);
                assertEquals(distinct, src.apply(a).sorted().toSet(), msg);

                final Multiset<Byte> multiset = src.apply(a).toMultiset();
                assertEquals(counts.size(), multiset.countOfDistinctElements(), msg);

                for (final Map.Entry<Byte, Integer> e : counts.entrySet()) {
                    assertEquals(e.getValue().intValue(), multiset.getCount(e.getKey()), msg);
                }

                for (final int k : new int[] { 1, 2, 3, 64, 65, 2048, 2049, 2999, 3000, 3001 }) {
                    if (k > n) {
                        assertFalse(src.apply(a).kthLargest(k).isPresent(), msg + ", k=" + k);
                        assertFalse(src.apply(a).sorted().kthLargest(k).isPresent(), msg + ", k=" + k);
                    } else {
                        assertEquals(sorted[n - k], src.apply(a).kthLargest(k).get(), msg + ", k=" + k);
                        assertEquals(sorted[n - k], src.apply(a).sorted().kthLargest(k).get(), msg + ", k=" + k);
                    }
                }
            }
        }
    }

    @Test
    public void test_step_cycledRounds_rotated_matchNaiveModel() {
        final Random rnd = new Random(7);

        for (int n = 0; n < 8; n++) {
            final byte[] a = random(rnd, n, 256);

            for (int step = 1; step < 5; step++) {
                final List<Byte> expected = new ArrayList<>();

                for (int i = 0; i < n; i += step) {
                    expected.add(a[i]);
                }

                for (int skip = 0; skip < 4; skip++) {
                    final byte[] e = toArray(expected.subList(Math.min(skip, expected.size()), expected.size()));

                    for (final Function<byte[], ByteStream> src : sequentialSources()) {
                        assertArrayEquals(e, src.apply(a).step(step).skip(skip).toArray(), "n=" + n + ", step=" + step + ", skip=" + skip);
                        assertEquals(e.length, src.apply(a).step(step).skip(skip).count());
                    }
                }
            }

            for (int rounds = 0; rounds < 4; rounds++) {
                final List<Byte> expected = new ArrayList<>();

                for (int r = 0; r < rounds; r++) {
                    expected.addAll(boxed(a));
                }

                for (int skip = 0; skip < 10; skip++) {
                    final byte[] e = toArray(expected.subList(Math.min(skip, expected.size()), expected.size()));

                    for (final Function<byte[], ByteStream> src : sequentialSources()) {
                        assertArrayEquals(e, src.apply(a).cycled(rounds).skip(skip).toArray(), "n=" + n + ", rounds=" + rounds + ", skip=" + skip);
                        assertEquals(e.length, src.apply(a).cycled(rounds).skip(skip).count());
                    }
                }
            }

            for (final int distance : new int[] { 0, 1, -1, 3, -5, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
                final byte[] e = new byte[n];

                for (int i = 0; i < n; i++) {
                    e[(int) (((i + (long) distance) % n + n) % n)] = a[i];
                }

                for (final Function<byte[], ByteStream> src : sequentialSources()) {
                    assertArrayEquals(e, src.apply(a).rotated(distance).toArray(), "n=" + n + ", distance=" + distance);
                }
            }

            final byte[] reverseSorted = a.clone();
            Arrays.sort(reverseSorted);
            N.reverse(reverseSorted);

            for (final Function<byte[], ByteStream> src : sequentialSources()) {
                assertArrayEquals(reverseSorted, src.apply(a).reverseSorted().toArray());
                assertArrayEquals(reverseSorted, src.apply(a).sorted().reverseSorted().toArray());
            }
        }
    }

    @Test
    public void test_sum_average_summaryStatistics_matchNaiveModel() {
        final Random rnd = new Random(8);

        for (final int n : new int[] { 0, 1, 7, 1000 }) {
            final byte[] a = random(rnd, n, 256);
            long sum = 0;

            for (final byte v : a) {
                sum += v;
            }

            for (final Function<byte[], ByteStream> src : sequentialSources()) {
                assertEquals(sum, src.apply(a).sum());

                if (n == 0) {
                    assertFalse(src.apply(a).average().isPresent());
                } else {
                    assertEquals((double) sum / n, src.apply(a).average().getAsDouble());
                }

                assertEquals(sum, src.apply(a).summaryStatistics().getSum());
                assertEquals(n, src.apply(a).summaryStatistics().getCount());
            }
        }
    }
}
