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
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.u.OptionalFloat;

/**
 * Deep review 2026-11-27, group G30: AbstractFloatStream, ArrayFloatStream and IteratorFloatStream.
 */
public class DeepReview20261127G30Test extends TestBase {

    /** Array-backed (whole array and a slice) and iterator-backed sources over the same elements. */
    private static List<Function<float[], FloatStream>> sequentialSources() {
        final List<Function<float[], FloatStream>> list = new ArrayList<>();
        list.add(FloatStream::of);
        list.add(a -> {
            final float[] padded = new float[a.length + 4];
            Arrays.fill(padded, 77f);
            System.arraycopy(a, 0, padded, 2, a.length);
            return FloatStream.of(padded, 2, 2 + a.length);
        });
        list.add(a -> FloatStream.of(FloatIterator.of(a)));
        list.add(a -> FloatStream.of(a).map(f -> f)); // iterator-backed, without a bulk advance
        return list;
    }

    private static List<Function<float[], FloatStream>> sources(final boolean sortedInput) {
        final List<Function<float[], FloatStream>> list = new ArrayList<>(sequentialSources());

        if (sortedInput) {
            list.add(a -> FloatStream.of(a).sorted());
            list.add(a -> FloatStream.of(FloatIterator.of(a)).sorted().filter(f -> true));
        }

        return list;
    }

    private static List<Function<float[], FloatStream>> flatMapSources() {
        // parallel(1) runs the inherited sequential ArrayFloatStream/IteratorFloatStream stages.
        return Arrays.asList(FloatStream::of, a -> FloatStream.of(FloatIterator.of(a)), a -> FloatStream.of(a).parallel(1),
                a -> FloatStream.of(FloatIterator.of(a)).parallel(1));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G30-1: flatMap / flatMapTo* / flatMapToObj: an iterator obtained before close() stops after close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_flatMap_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<float[], FloatStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final FloatStream s = src.apply(new float[] { 1, 2 })
                    .onClose(() -> events.add("up"))
                    .flatMap(f -> FloatStream.of(f, f * 10).onClose(() -> events.add("child" + (int) f)));
            final FloatIterator iter = s.iterator();

            assertEquals(1f, iter.nextFloat());
            s.close();
            assertEquals(Arrays.asList("child1", "up"), events);

            // base: hasNext() still returned true and nextFloat() returned 10.0 from the closed child stream.
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextFloat);
            assertEquals(Arrays.asList("child1", "up"), events);
        }
    }

    @Test
    public void test_flatMapToPrimitives_iteratorObtainedBeforeCloseStopsAfterClose() {
        for (final Function<float[], FloatStream> src : flatMapSources()) {
            {
                final IntStream s = src.apply(new float[] { 1, 2 }).flatMapToInt(f -> IntStream.of((int) f, (int) f * 10));
                final IntIterator iter = s.iterator();
                assertEquals(1, iter.nextInt());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextInt);
            }
            {
                final LongStream s = src.apply(new float[] { 1, 2 }).flatMapToLong(f -> LongStream.of((long) f, (long) f * 10));
                final LongIterator iter = s.iterator();
                assertEquals(1L, iter.nextLong());
                s.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextLong);
            }
            {
                final DoubleStream s = src.apply(new float[] { 1, 2 }).flatMapToDouble(f -> DoubleStream.of(f, f * 10d));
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
        for (final Function<float[], FloatStream> src : flatMapSources()) {
            final List<String> events = new ArrayList<>();
            final Stream<String> s = src.apply(new float[] { 1, 2 })
                    .flatMapToObj(f -> Stream.of("a" + (int) f, "b" + (int) f).onClose(() -> events.add("child" + (int) f)));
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
        for (final Function<float[], FloatStream> src : flatMapSources()) {
            final FloatList seen = new FloatList();
            final FloatStream[] holder = new FloatStream[1];
            holder[0] = src.apply(new float[] { 1, 2, 3 }).flatMap(f -> FloatStream.of(f, f * 10, f * 100));

            final FloatIterator iter = holder[0].iterator();

            while (iter.hasNext()) {
                final float v = iter.nextFloat();
                seen.add(v);

                if (v == 10f) {
                    holder[0].close();
                }
            }

            // base: [1, 10, 100] - the rest of the closed child was still emitted.
            assertEquals(FloatList.of(1f, 10f), seen);
        }
    }

    @Test
    public void test_flatMap_unchangedWithoutClose() {
        for (final Function<float[], FloatStream> src : sources(false)) {
            assertArrayEquals(new float[] { 1, 10, 3, 30 },
                    src.apply(new float[] { 1, 2, 3 }).flatMap(f -> f == 2 ? null : FloatStream.of(f, f * 10)).toArray());
            assertArrayEquals(new int[] { 1, 10, 3, 30 },
                    src.apply(new float[] { 1, 2, 3 }).flatMapToInt(f -> f == 2 ? IntStream.empty() : IntStream.of((int) f, (int) f * 10)).toArray());
            assertArrayEquals(new long[] { 1, 10, 3, 30 },
                    src.apply(new float[] { 1, 2, 3 }).flatMapToLong(f -> f == 2 ? LongStream.empty() : LongStream.of((long) f, (long) f * 10)).toArray());
            assertArrayEquals(new double[] { 1, 10, 3, 30 },
                    src.apply(new float[] { 1, 2, 3 }).flatMapToDouble(f -> f == 2 ? null : DoubleStream.of(f, f * 10d)).toArray());
            assertEquals(Arrays.asList("1.0", "3.0"),
                    src.apply(new float[] { 1, 2, 3 }).flatMapToObj(f -> f == 2 ? null : Stream.of(String.valueOf(f))).toList());
            assertEquals(4, src.apply(new float[] { 1, 2 }).flatMap(f -> FloatStream.of(f, f)).count());
            assertArrayEquals(new float[] { 2, 2 }, src.apply(new float[] { 1, 2 }).flatMap(f -> FloatStream.of(f, f)).skip(2).toArray());
        }

        // A mapper that closes the stream still stops it (already the case before this review).
        final FloatStream[] holder = new FloatStream[1];
        holder[0] = FloatStream.of(1, 2, 3).flatMap(f -> {
            if (f == 2) {
                holder[0].close();
            }

            return FloatStream.of(f, f);
        });
        final FloatIterator iter = holder[0].iterator();
        final FloatList seen = new FloatList();

        while (iter.hasNext()) {
            seen.add(iter.nextFloat());
        }

        assertEquals(FloatList.of(1f, 1f), seen);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Regression pins: array- and iterator-backed implementations agree with a reference, including NaN (two bit
    // patterns), -0.0f/+0.0f and infinities, for the reordering/replaying stages and the terminal operations.
    // ---------------------------------------------------------------------------------------------------------------

    private static final float OTHER_NAN = Float.intBitsToFloat(0x7fc00001);
    private static final float[] POOL = { -0.0f, 0.0f, Float.NaN, OTHER_NAN, 1f, -1f, 2.5f, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.MIN_VALUE,
            -Float.MAX_VALUE };

    private static float[] randomArray(final Random rnd, final int len) {
        final float[] a = new float[len];

        for (int i = 0; i < len; i++) {
            a[i] = POOL[rnd.nextInt(POOL.length)];
        }

        return a;
    }

    private static float[] sortedCopy(final float[] a) {
        final float[] b = a.clone();
        Arrays.sort(b);
        return b;
    }

    private static float[] reversedCopy(final float[] a) {
        final float[] b = a.clone();
        N.reverse(b);
        return b;
    }

    private static float[] distinctCopy(final float[] a) {
        final Set<Float> set = new LinkedHashSet<>();

        for (final float f : a) {
            set.add(f);
        }

        final float[] b = new float[set.size()];
        int i = 0;

        for (final Float f : set) {
            b[i++] = f;
        }

        return b;
    }

    private static void checkStage(final String name, final float[] a, final UnaryOperator<FloatStream> op, final float[] expected) {
        int si = 0;

        for (final Function<float[], FloatStream> src : sequentialSources()) {
            final String tag = name + " src" + si++ + " " + Arrays.toString(a);

            assertArrayEquals(expected, op.apply(src.apply(a)).toArray(), tag);
            assertEquals(expected.length, op.apply(src.apply(a)).count(), tag);

            for (int k = 0; k <= expected.length + 1; k++) {
                final int n = k;
                final int from = Math.min(k, expected.length);
                assertArrayEquals(Arrays.copyOfRange(expected, from, expected.length), op.apply(src.apply(a)).skip(n).toArray(), tag + " skip " + k);
                assertArrayEquals(Arrays.copyOfRange(expected, 0, from), op.apply(src.apply(a)).limit(n).toArray(), tag + " limit " + k);

                final FloatIterator iter = op.apply(src.apply(a)).iterator();
                final FloatList got = new FloatList();

                for (int j = 0; j < k && iter.hasNext(); j++) {
                    got.add(iter.nextFloat());
                }

                got.addAll(FloatList.of(iter.toArray()));
                assertArrayEquals(expected, got.toArray(), tag + " partial read + toArray " + k);
            }
        }
    }

    @Test
    public void test_reorderingAndReplayingStages_agreeAcrossImplementations() {
        final Random rnd = new Random(20261127);

        for (int len = 0; len <= 7; len++) {
            for (int rep = 0; rep < 3; rep++) {
                final float[] a = randomArray(rnd, len);
                final float[] sorted = sortedCopy(a);

                checkStage("reversed", a, FloatStream::reversed, reversedCopy(a));
                checkStage("sorted", a, FloatStream::sorted, sorted);
                checkStage("reverseSorted", a, FloatStream::reverseSorted, reversedCopy(sorted));
                checkStage("distinct", a, FloatStream::distinct, distinctCopy(a));
                checkStage("sorted.distinct", a, s -> s.sorted().distinct(), distinctCopy(sorted));

                for (final int d : new int[] { -9, -1, 0, 1, 3, 8, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
                    final float[] rotated = a.clone();
                    N.rotate(rotated, d);
                    checkStage("rotated " + d, a, s -> s.rotated(d), rotated);
                }

                for (int r = 0; r <= 3; r++) {
                    final long rounds = r;
                    final FloatList expected = new FloatList();

                    for (int q = 0; q < r; q++) {
                        expected.addAll(a);
                    }

                    checkStage("cycled " + r, a, s -> s.cycled(rounds), expected.toArray());

                    if (len > 0) {
                        checkStage("cycled().limit " + r, a, s -> s.cycled().limit(rounds * a.length), expected.toArray());
                    }
                }

                // asDoubleStream keeps the order and the values (widened exactly).
                final double[] widened = new double[len];

                for (int i = 0; i < len; i++) {
                    widened[i] = a[i];
                }

                for (final Function<float[], FloatStream> src : sources(false)) {
                    assertArrayEquals(widened, src.apply(a).asDoubleStream().toArray());
                    assertEquals(len, src.apply(a).asDoubleStream().count());
                    assertArrayEquals(Arrays.copyOfRange(widened, Math.min(2, len), len), src.apply(a).asDoubleStream().skip(2).toArray());
                }
            }
        }
    }

    private static Float boxed(final OptionalFloat o) {
        return o.isPresent() ? o.get() : null;
    }

    private static float mathMin(final float[] a) {
        float r = a[0];

        for (int i = 1; i < a.length; i++) {
            r = Math.min(r, a[i]);
        }

        return r;
    }

    private static float mathMax(final float[] a) {
        float r = a[0];

        for (int i = 1; i < a.length; i++) {
            r = Math.max(r, a[i]);
        }

        return r;
    }

    @Test
    public void test_terminalOperations_agreeAcrossImplementations() {
        final Random rnd = new Random(7);

        for (int len = 0; len <= 8; len++) {
            for (int rep = 0; rep < 4; rep++) {
                final float[] a0 = randomArray(rnd, len);

                for (final boolean sortedInput : new boolean[] { false, true }) {
                    final float[] a = sortedInput ? sortedCopy(a0) : a0;
                    final float[] original = a.clone();
                    final float[] s = sortedCopy(a);
                    final double sum = FloatStream.of(a).sum();
                    final Set<Float> set = new HashSet<>();

                    for (final float f : a) {
                        set.add(f);
                    }

                    int si = 0;

                    for (final Function<float[], FloatStream> src : sources(sortedInput)) {
                        final String tag = "src" + si++ + " " + Arrays.toString(a);

                        for (int k = 1; k <= len + 1; k++) {
                            final int kk = k;
                            final float[] topK = Arrays.copyOfRange(s, Math.max(0, len - k), len);
                            assertEquals(k <= len ? (Float) s[len - k] : null, boxed(src.apply(a).kthLargest(kk)), tag + " kthLargest " + k);
                            assertArrayEquals(topK, src.apply(a).top(kk).sorted().toArray(), tag + " top " + k);
                            assertArrayEquals(topK, src.apply(a).top(kk, Float::compare).sorted().toArray(), tag + " top cmp " + k);
                            assertArrayEquals(topK, src.apply(a).top(kk, java.util.Comparator.naturalOrder()).sorted().toArray(), tag + " top natural " + k);
                            assertArrayEquals(Arrays.copyOfRange(s, 0, Math.min(k, len)),
                                    src.apply(a).top(kk, java.util.Comparator.reverseOrder()).sorted().toArray(), tag + " top reversed " + k);
                        }

                        // min()/max() propagate NaN (Math.min/Math.max), also on the sorted shortcuts.
                        assertEquals(len == 0 ? null : (Float) mathMin(a), boxed(src.apply(a).min()), tag + " min");
                        assertEquals(len == 0 ? null : (Float) mathMax(a), boxed(src.apply(a).max()), tag + " max");
                        assertEquals(len == 0 ? null : (Float) a[0], boxed(src.apply(a).first()), tag);
                        assertEquals(len == 0 ? null : (Float) a[len - 1], boxed(src.apply(a).last()), tag);
                        // Same algorithm and order in every implementation: bit-identical sums.
                        assertEquals(Double.doubleToLongBits(sum), Double.doubleToLongBits(src.apply(a).sum()), tag + " sum");
                        assertEquals(len == 0, src.apply(a).average().isEmpty(), tag + " average");
                        assertEquals(len, src.apply(a).count(), tag);
                        assertEquals(set, src.apply(a).toSet(), tag + " toSet");

                        for (int p = 0; p <= len; p++) {
                            assertEquals(p < len ? (Float) a[p] : null, boxed(src.apply(a).elementAt(p)), tag + " elementAt " + p);
                        }

                        if (len > 0) {
                            assertEquals(src.apply(a).percentiles().get(), FloatStream.of(s).percentiles().get(), tag + " percentiles");
                        }

                        // The source array is never reordered by an intermediate or terminal operation.
                        assertArrayEquals(original, a, tag);
                    }
                }
            }
        }
    }
}
