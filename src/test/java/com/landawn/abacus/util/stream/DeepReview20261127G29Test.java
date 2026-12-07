package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-11-27, group G29 (FloatStream.java): pins the contracts the FloatStream Javadoc states (several of
 * them newly documented in this round) across the array-, iterator- and parallel-backed implementations, and checks
 * the static factories against straightforward reference results.
 */
public class DeepReview20261127G29Test extends TestBase {

    private static final String[] KINDS = { "array", "iterator", "parallelArray", "parallelIterator" };

    private static FloatStream make(final String kind, final float... a) {
        switch (kind) {
            case "array":
                return FloatStream.of(a);
            case "iterator":
                return FloatStream.of(FloatIterator.of(a));
            case "parallelArray":
                return FloatStream.of(a).parallel(4);
            default:
                return FloatStream.of(FloatIterator.of(a)).parallel(4);
        }
    }

    private static float[] sorted(final float[] a) {
        final float[] c = a.clone();
        Arrays.sort(c);
        return c;
    }

    // Class Javadoc: a null function argument is rejected with IllegalArgumentException and the stream is closed first.
    @Test
    public void testNullFunctionArgumentIsRejectedAndClosesTheStream() {
        for (final String kind : KINDS) {
            final AtomicInteger closed = new AtomicInteger();
            final FloatStream s = make(kind, 1f, 2f).onClose(closed::incrementAndGet);

            assertThrows(IllegalArgumentException.class, () -> s.map(null), kind);
            assertEquals(1, closed.get(), kind);
            assertThrows(IllegalStateException.class, s::count, kind);
        }
    }

    // flatMapArray / flatmapToObj / flatMapArrayToObj: a null array or collection returned by the mapper is empty.
    @Test
    public void testNullMappedArraysAndCollectionsAreTreatedAsEmpty() {
        for (final String kind : KINDS) {
            assertArrayEquals(new float[] { 1f, 3f }, sorted(make(kind, 1f, 2f, 3f).flatMapArray(f -> f == 2f ? null : new float[] { f }).toArray()), kind);
            assertEquals(Arrays.asList("1.0", "3.0"),
                    make(kind, 1f, 2f, 3f).flatmapToObj(f -> f == 2f ? null : Arrays.asList(String.valueOf(f))).sorted().toList(), kind);
            assertEquals(Arrays.asList("1.0", "3.0"),
                    make(kind, 1f, 2f, 3f).flatMapArrayToObj(f -> f == 2f ? null : new String[] { String.valueOf(f) }).sorted().toList(), kind);
            // and, as documented before: flatMap's null stream and flatmap's null collection / null element
            assertArrayEquals(new float[] { 1f, 3f }, sorted(make(kind, 1f, 2f, 3f).flatMap(f -> f == 2f ? null : FloatStream.of(f)).toArray()), kind);
            assertArrayEquals(new float[] { 0f, 1f, 3f },
                    sorted(make(kind, 1f, 2f, 3f).flatmap(f -> f == 2f ? null : f == 3f ? Arrays.asList(null, f) : Arrays.asList(f)).toArray()), kind);
        }
    }

    // iterate(init, FloatPredicate, f): f runs when the next element is requested, and nothing runs after the predicate fails.
    @Test
    public void testIterateWithPredicateIsLazyAndLatchesExhaustion() {
        final AtomicInteger fCalls = new AtomicInteger();
        final AtomicInteger testCalls = new AtomicInteger();

        final FloatIterator iter = FloatStream.iterate(1f, x -> {
            testCalls.incrementAndGet();
            return x < 4f;
        }, x -> {
            fCalls.incrementAndGet();
            return x + 1f;
        }).iterator();

        assertEquals(0, fCalls.get());
        assertEquals(0, testCalls.get());

        assertTrue(iter.hasNext());
        assertEquals(1f, iter.nextFloat());
        assertEquals(0, fCalls.get()); // the next value is not computed when the previous one is returned
        assertEquals(1, testCalls.get());

        assertEquals(2f, iter.nextFloat());
        assertEquals(3f, iter.nextFloat());
        assertFalse(iter.hasNext()); // f(3) = 4 fails the predicate
        assertEquals(3, fCalls.get());
        assertEquals(4, testCalls.get());

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertEquals(3, fCalls.get());
        assertEquals(4, testCalls.get());
        assertThrows(java.util.NoSuchElementException.class, iter::nextFloat);
        assertEquals(3, fCalls.get());
        assertEquals(4, testCalls.get());
    }

    // The array / iterator parameters of zip, merge and concat that are documented as "null is treated as empty".
    @Test
    public void testNullArraysAndIteratorsAreTreatedAsEmpty() {
        final float[] a = { 1f, 3f };
        final FloatBinaryOperatorHolder h = new FloatBinaryOperatorHolder();

        assertEquals(0, FloatStream.zip((float[]) null, a, h.sum).count());
        assertEquals(0, FloatStream.zip(a, null, a, h.sum3).count());
        assertArrayEquals(new float[] { 1f, 3f }, FloatStream.zip(null, a, 0f, 0f, h.sum).toArray());
        assertArrayEquals(new float[] { 2f, 6f }, FloatStream.zip(a, null, a, 0f, 0f, 0f, h.sum3).toArray());
        assertEquals(0, FloatStream.zip((FloatIterator) null, FloatIterator.of(a), h.sum).count());
        assertEquals(0, FloatStream.zip(FloatIterator.of(a), null, FloatIterator.of(a), h.sum3).count());
        assertArrayEquals(new float[] { 1f, 3f }, FloatStream.zip((FloatIterator) null, FloatIterator.of(a), 0f, 0f, h.sum).toArray());
        assertArrayEquals(new float[] { 2f, 6f }, FloatStream.zip(FloatIterator.of(a), null, FloatIterator.of(a), 0f, 0f, 0f, h.sum3).toArray());

        assertArrayEquals(a, FloatStream.merge((float[]) null, a, h.takeSmaller).toArray());
        assertArrayEquals(a, FloatStream.merge(a, null, h.takeSmaller).toArray());
        assertArrayEquals(new float[] { 1f, 1f, 3f, 3f }, FloatStream.merge(a, null, a, h.takeSmaller).toArray());
        assertArrayEquals(a, FloatStream.merge((FloatIterator) null, FloatIterator.of(a), h.takeSmaller).toArray());
        assertArrayEquals(new float[] { 1f, 1f, 3f, 3f }, FloatStream.merge(FloatIterator.of(a), null, FloatIterator.of(a), h.takeSmaller).toArray());

        assertArrayEquals(new float[] { 1f, 3f, 1f, 3f }, FloatStream.concat(a, null, a).toArray());
        assertArrayEquals(new float[] { 1f, 3f, 1f, 3f }, FloatStream.concat(FloatIterator.of(a), null, FloatIterator.of(a)).toArray());
        assertArrayEquals(new float[] { 1f, 3f, 1f, 3f }, FloatStream.concat(FloatStream.of(a), null, FloatStream.of(a)).toArray());
        assertArrayEquals(new float[] { 1f, 3f, 1f, 3f }, FloatStream.concat(Arrays.asList(a, null, a)).toArray());
        assertArrayEquals(new float[] { 1f, 3f, 1f, 3f }, FloatStream.concatIterators(Arrays.asList(FloatIterator.of(a), null, FloatIterator.of(a))).toArray());
        assertEquals(0, FloatStream.of((FloatIterator) null).count());
    }

    private static final class FloatBinaryOperatorHolder {
        final com.landawn.abacus.util.function.FloatBinaryOperator sum = (x, y) -> x + y;
        final com.landawn.abacus.util.function.FloatTernaryOperator sum3 = (x, y, z) -> x + y + z;
        final com.landawn.abacus.util.function.FloatBiFunction<MergeResult> takeSmaller = (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST
                : MergeResult.TAKE_SECOND;
    }

    // top(n, Comparators.naturalOrder()) with n > 64 on an unsorted array-backed stream (the path that selects on a copy).
    @Test
    public void testTopWithComparatorsNaturalOrderAndLargeN() {
        final Random rnd = new Random(29);
        final float[] a = new float[500];

        for (int i = 0; i < a.length; i++) {
            a[i] = rnd.nextInt(1000) - 500;
        }

        a[7] = Float.NaN;
        a[8] = -0.0f;
        a[9] = 0.0f;

        final float[] original = a.clone();
        final float[] all = sorted(a);
        final float[] expected = Arrays.copyOfRange(all, all.length - 100, all.length);

        for (final String kind : KINDS) {
            assertArrayEquals(expected, sorted(make(kind, a).top(100, Comparators.naturalOrder()).toArray()), kind);
            assertArrayEquals(expected, sorted(make(kind, a).top(100).toArray()), kind);
            assertArrayEquals(expected, sorted(make(kind, a).top(100, Comparator.naturalOrder()).toArray()), kind);
        }

        assertArrayEquals(original, a); // the source array is not modified
    }

    // zip(Collection, ...) passes a fresh float[] to every zipFunction call (documented allocation), so a retained
    // argument array is never overwritten by a later element.
    @Test
    public void testZipCollectionPassesAFreshArrayPerElement() {
        final List<float[]> seen = new ArrayList<>();
        final float[] r1 = FloatStream.zip(Arrays.asList(FloatStream.of(1f, 2f), FloatStream.of(3f, 4f)), args -> {
            seen.add(args);
            return args[0] + args[1];
        }).toArray();

        assertArrayEquals(new float[] { 4f, 6f }, r1);
        assertEquals(2, seen.size());
        assertNotSame(seen.get(0), seen.get(1));
        assertArrayEquals(new float[] { 1f, 3f }, seen.get(0));

        seen.clear();
        final float[] r2 = FloatStream.zip(Arrays.asList(FloatStream.of(1f, 2f), FloatStream.of(3f)), new float[] { -1f, -2f }, args -> {
            seen.add(args);
            return args[0] + args[1];
        }).toArray();

        assertArrayEquals(new float[] { 4f, 0f }, r2);
        assertNotSame(seen.get(0), seen.get(1));
        assertArrayEquals(new float[] { 1f, 3f }, seen.get(0));
        assertArrayEquals(new float[] { 2f, -2f }, seen.get(1));
    }

    // repeat(..): toArray()/toFloatList() over MAX_ARRAY_SIZE (Integer.MAX_VALUE - 8) fail up front with the same message
    // as the flatten/concat iterators (cross item from g20; base: "... larger than Integer.MAX_VALUE - 8: ...").
    @Test
    public void testRepeatOverArrayLimitMessage() {
        final long n = Integer.MAX_VALUE - 7L;

        final IllegalStateException e1 = assertThrows(IllegalStateException.class, () -> FloatStream.repeat(1.5f, n).toArray());
        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: " + n, e1.getMessage());

        final IllegalStateException e2 = assertThrows(IllegalStateException.class, () -> FloatStream.repeat(1.5f, Long.MAX_VALUE).toFloatList());
        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: " + Long.MAX_VALUE, e2.getMessage());

        // the count itself is unaffected
        assertEquals(n, FloatStream.repeat(1.5f, n).count());
        assertArrayEquals(new float[] { 1.5f, 1.5f }, FloatStream.repeat(1.5f, n).skip(n - 2).toArray());
    }

    // Class Javadoc example: a "<=" selector mis-orders NaN, a Float.compare selector does not.
    @Test
    public void testMergeSelectorNaNExampleFromClassJavadoc() {
        assertArrayEquals(new float[] { 1f, Float.NaN, 2f, 3f },
                FloatStream.merge(new float[] { 2f, 3f }, new float[] { 1f, Float.NaN }, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());
        assertArrayEquals(new float[] { 1f, 2f, 3f, Float.NaN },
                FloatStream
                        .merge(new float[] { 2f, 3f }, new float[] { 1f, Float.NaN },
                                (x, y) -> Float.compare(x, y) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());
    }

    // toMap(keyMapper, valueMapper, mapFactory): the documented lambda / method-call forms (a constructor reference is
    // ambiguous at compile time, see the Javadoc note).
    @Test
    public void testToMapWithLambdaOrMethodCallFactory() {
        final java.util.LinkedHashMap<Integer, Float> m1 = FloatStream.of(3.5f, 1.2f)
                .toMap(f -> (int) f, f -> f, () -> new java.util.LinkedHashMap<Integer, Float>());
        assertEquals(Arrays.asList(3, 1), new ArrayList<>(m1.keySet()));

        final java.util.TreeMap<Integer, Float> m2 = FloatStream.of(3.5f, 1.2f).toMap(f -> (int) f, f -> f, com.landawn.abacus.util.Suppliers.ofTreeMap());
        assertEquals(Arrays.asList(1, 3), new ArrayList<>(m2.keySet()));
    }

    // Differential check of the static factories (flatten in all modes, concat, buffers, repeat, zip, merge) against
    // straightforward reference results, through toArray/toList/count/skip and partially consumed iterators.
    @Test
    public void testStaticFactoriesAgainstReferenceResults() {
        final Random rnd = new Random(20261127);

        for (int round = 0; round < 400; round++) {
            final float[][] a = randomJagged(rnd);
            final float pad = rnd.nextBoolean() ? 0f : -1f;

            final FloatList rowMajor = new FloatList();
            int maxLen = 0;

            for (final float[] r : a) {
                if (r != null) {
                    rowMajor.addAll(r);
                    maxLen = Math.max(maxLen, r.length);
                }
            }

            final FloatList colMajor = new FloatList();

            for (int c = 0; c < maxLen; c++) {
                for (final float[] r : a) {
                    if (r != null && c < r.length) {
                        colMajor.add(r[c]);
                    }
                }
            }

            final FloatList alignH = new FloatList();
            final FloatList alignV = new FloatList();

            if (!rowMajor.isEmpty()) {
                if (a.length == 1) {
                    alignH.addAll(a[0]);
                    alignV.addAll(a[0]);
                } else {
                    for (final float[] r : a) {
                        for (int c = 0; c < maxLen; c++) {
                            alignH.add(r != null && c < r.length ? r[c] : pad);
                        }
                    }

                    for (int c = 0; c < maxLen; c++) {
                        for (final float[] r : a) {
                            alignV.add(r != null && c < r.length ? r[c] : pad);
                        }
                    }
                }
            }

            final String label = Arrays.deepToString(a);
            check("flatten " + label, rowMajor.toArray(), () -> FloatStream.flatten(a), rnd);
            check("flatten(h) " + label, rowMajor.toArray(), () -> FloatStream.flatten(a, false), rnd);
            check("flatten(v) " + label, colMajor.toArray(), () -> FloatStream.flatten(a, true), rnd);
            check("flatten(pad, h) " + label, alignH.toArray(), () -> FloatStream.flatten(a, pad, false), rnd);
            check("flatten(pad, v) " + label, alignV.toArray(), () -> FloatStream.flatten(a, pad, true), rnd);
            check("concat(float[]...) " + label, rowMajor.toArray(), () -> FloatStream.concat(a), rnd);
            check("concat(List) " + label, rowMajor.toArray(), () -> FloatStream.concat(Arrays.asList(a)), rnd);

            final float[] flat = rowMajor.toArray();
            final int pos = flat.length == 0 ? 0 : rnd.nextInt(flat.length + 1);
            final int lim = pos + (flat.length == pos ? 0 : rnd.nextInt(flat.length - pos + 1));
            final float[] window = Arrays.copyOfRange(flat, pos, lim);

            check("heap buffer", window, () -> {
                final FloatBuffer b = FloatBuffer.wrap(flat);
                b.limit(lim).position(pos);
                return FloatStream.of(b);
            }, rnd);
            check("direct buffer", window, () -> {
                final FloatBuffer b = ByteBuffer.allocateDirect(Math.max(4, flat.length * 4)).asFloatBuffer();
                b.put(flat);
                b.limit(lim).position(pos);
                return FloatStream.of(b);
            }, rnd);

            final int n = rnd.nextInt(30);
            final float[] rep = new float[n];
            Arrays.fill(rep, -0.0f);
            check("repeat " + n, rep, () -> FloatStream.repeat(-0.0f, n), rnd);

            final float[] x = randomRow(rnd);
            final float[] y = randomRow(rnd);
            final float[] zipped = new float[Math.min(x.length, y.length)];
            final float[] zippedLong = new float[Math.max(x.length, y.length)];

            for (int i = 0; i < zippedLong.length; i++) {
                if (i < zipped.length) {
                    zipped[i] = x[i] * 100 + y[i];
                }

                zippedLong[i] = (i < x.length ? x[i] : -7f) * 100 + (i < y.length ? y[i] : -9f);
            }

            check("zip", zipped, () -> FloatStream.zip(x, y, (p, q) -> p * 100 + q), rnd);
            check("zip(default)", zippedLong, () -> FloatStream.zip(x, y, -7f, -9f, (p, q) -> p * 100 + q), rnd);

            final int k = rnd.nextInt(7);
            final List<float[]> parts = new ArrayList<>();
            final FloatList mergedAll = new FloatList();

            for (int i = 0; i < k; i++) {
                final float[] r = sorted(randomRow(rnd));
                parts.add(r);
                mergedAll.addAll(r);
            }

            mergedAll.sort();

            check("merge(Collection) " + k, mergedAll.toArray(), () -> {
                final List<FloatStream> streams = new ArrayList<>();

                for (final float[] r : parts) {
                    streams.add(FloatStream.of(r));
                }

                return FloatStream.merge(streams, (p, q) -> Float.compare(p, q) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
            }, rnd);
        }
    }

    private interface Source {
        FloatStream get();
    }

    private static void check(final String label, final float[] expected, final Source src, final Random rnd) {
        assertArrayEquals(expected, src.get().toArray(), label);
        assertArrayEquals(expected, src.get().toFloatList().toArray(), label);
        assertEquals(expected.length, src.get().count(), label);

        for (int t = 0; t < 3; t++) {
            final int skip = rnd.nextInt(expected.length + 3);
            final float[] rest = Arrays.copyOfRange(expected, Math.min(skip, expected.length), expected.length);
            assertArrayEquals(rest, src.get().skip(skip).toArray(), label + " skip " + skip);
            assertEquals(rest.length, src.get().skip(skip).count(), label + " skip " + skip);

            // read some elements one by one, then finish with a bulk operation of the same iterator
            final FloatIteratorEx iter = src.get().iteratorEx();
            final FloatList read = new FloatList();

            for (int i = 0; i < skip && iter.hasNext(); i++) {
                read.add(iter.nextFloat());
            }

            switch (rnd.nextInt(3)) {
                case 0:
                    read.addAll(iter.toArray());
                    assertArrayEquals(expected, read.toArray(), label + " partial + toArray");
                    break;
                case 1:
                    read.addAll(iter.toList());
                    assertArrayEquals(expected, read.toArray(), label + " partial + toList");
                    break;
                default:
                    assertEquals(expected.length - read.size(), iter.count(), label + " partial + count");
            }
        }
    }

    private static float[][] randomJagged(final Random rnd) {
        final int rows = rnd.nextInt(7);
        final float[][] a = new float[rows][];
        float v = 1;

        for (int i = 0; i < rows; i++) {
            final int kind = rnd.nextInt(6);

            if (kind > 0) {
                final int len = kind == 1 ? 0 : rnd.nextInt(kind == 5 ? 40 : 6);
                a[i] = new float[len];

                for (int j = 0; j < len; j++) {
                    a[i][j] = v++;
                }
            }
        }

        return a;
    }

    private static float[] randomRow(final Random rnd) {
        final float[] r = new float[rnd.nextInt(rnd.nextBoolean() ? 5 : 30)];

        for (int i = 0; i < r.length; i++) {
            r[i] = rnd.nextInt(20);
        }

        return r;
    }

    @SuppressWarnings("unused")
    private static Supplier<FloatStream> unused() {
        return FloatStream::empty;
    }
}
