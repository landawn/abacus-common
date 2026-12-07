package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Tests for the 2026-11-26 review-2 fixes in the primitive streams (items 8, 57, 61, 62).
 */
public class ReviewFixes20261126cStreamTest extends TestBase {

    private static final class Boom extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Boom(final String message) {
            super(message);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #8: symmetricDifference pre-sizes its Multiset from c; the output must stay exactly the same.
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Reference semantics: the stream's elements not cancelled by an occurrence in c (in stream order), then the
     * occurrences of c not cancelled by an element of the stream (in c's order).
     */
    private static <T> List<T> referenceSymmetricDifference(final List<T> left, final List<T> c) {
        final Map<T, Integer> counts = new HashMap<>();

        for (final T e : c) {
            counts.merge(e, 1, Integer::sum);
        }

        final List<T> result = new ArrayList<>();

        for (final T e : left) {
            final Integer n = counts.get(e);

            if (n == null) {
                result.add(e);
            } else if (n == 1) {
                counts.remove(e);
            } else {
                counts.put(e, n - 1);
            }
        }

        for (final T e : c) {
            final Integer n = counts.get(e);

            if (n != null) {
                result.add(e);

                if (n == 1) {
                    counts.remove(e);
                } else {
                    counts.put(e, n - 1);
                }
            }
        }

        return result;
    }

    @Test
    public void testPrimitiveSymmetricDifferenceMatchesReferenceOnRandomInputs() {
        final Random rnd = new Random(20261126L);

        for (int round = 0; round < 300; round++) {
            final int leftSize = rnd.nextInt(60);
            final int rightSize = round % 10 == 0 ? 0 : rnd.nextInt(2000);
            final int range = 1 + rnd.nextInt(round % 3 == 0 ? 5 : 3000);

            final List<Integer> left = new ArrayList<>();
            final List<Integer> right = new ArrayList<>();

            for (int i = 0; i < leftSize; i++) {
                left.add(rnd.nextInt(range) - range / 2);
            }

            for (int i = 0; i < rightSize; i++) {
                right.add(rnd.nextInt(range) - range / 2);
            }

            final int[] leftInts = left.stream().mapToInt(Integer::intValue).toArray();

            // int
            assertEquals(referenceSymmetricDifference(left, right), IntStream.of(leftInts).symmetricDifference(right).boxed().toList(), "int " + round);
            assertEquals(referenceSymmetricDifference(left, right), IntStream.of(IntIterator.of(leftInts)).symmetricDifference(right).boxed().toList(),
                    "int iterator " + round);

            // long
            final List<Long> leftL = new ArrayList<>();
            final List<Long> rightL = new ArrayList<>();
            left.forEach(v -> leftL.add(v * 1_000_000_007L));
            right.forEach(v -> rightL.add(v * 1_000_000_007L));
            assertEquals(referenceSymmetricDifference(leftL, rightL),
                    LongStream.of(leftL.stream().mapToLong(Long::longValue).toArray()).symmetricDifference(rightL).boxed().toList(), "long " + round);

            // double (including -0.0 / 0.0 / NaN, compared with Double.equals as Multiset does)
            final List<Double> leftD = new ArrayList<>();
            final List<Double> rightD = new ArrayList<>();
            left.forEach(v -> leftD.add(toDouble(v)));
            right.forEach(v -> rightD.add(toDouble(v)));
            final double[] leftDs = new double[leftD.size()];

            for (int i = 0; i < leftDs.length; i++) {
                leftDs[i] = leftD.get(i);
            }

            assertEquals(referenceSymmetricDifference(leftD, rightD), DoubleStream.of(leftDs).symmetricDifference(rightD).boxed().toList(), "double " + round);

            // float
            final List<Float> leftF = new ArrayList<>();
            final List<Float> rightF = new ArrayList<>();
            leftD.forEach(v -> leftF.add(v.floatValue()));
            rightD.forEach(v -> rightF.add(v.floatValue()));
            final float[] leftFs = new float[leftF.size()];

            for (int i = 0; i < leftFs.length; i++) {
                leftFs[i] = leftF.get(i);
            }

            assertEquals(referenceSymmetricDifference(leftF, rightF), FloatStream.of(leftFs).symmetricDifference(rightF).boxed().toList(), "float " + round);

            // short
            final List<Short> leftS = new ArrayList<>();
            final List<Short> rightS = new ArrayList<>();
            left.forEach(v -> leftS.add((short) (int) v));
            right.forEach(v -> rightS.add((short) (int) v));
            final short[] leftSs = new short[leftS.size()];

            for (int i = 0; i < leftSs.length; i++) {
                leftSs[i] = leftS.get(i);
            }

            assertEquals(referenceSymmetricDifference(leftS, rightS), ShortStream.of(leftSs).symmetricDifference(rightS).boxed().toList(), "short " + round);
        }
    }

    private static double toDouble(final int v) {
        if (v % 7 == 0) {
            return Double.NaN;
        } else if (v % 11 == 0) {
            return -0.0;
        } else if (v % 13 == 0) {
            return 0.0;
        }

        return v / 4.0;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #57: IntDistinctSet / LongDistinctSet grow before falling back to a HashSet.
    // ---------------------------------------------------------------------------------------------------------------

    private static Object fieldValue(final Object target, final String name) throws ReflectiveOperationException {
        final Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    @Test
    public void testIntDistinctSetKeepsOrdinaryDataInThePrimitiveTable() throws ReflectiveOperationException {
        for (final int n : new int[] { 3_000, 10_000, 100_000, 1_000_000 }) {
            for (final int expectedSize : new int[] { 16, n }) {
                final StreamBase.IntDistinctSet set = new StreamBase.IntDistinctSet(expectedSize);

                for (int v = 1; v <= n; v++) {
                    assertTrue(set.add(v), "first add of " + v);
                }

                for (int v = 1; v <= n; v++) {
                    assertFalse(set.add(v), "second add of " + v);
                }

                // Ordinary sequential data must never be mistaken for an adversarial collision pattern.
                assertTrue(fieldValue(set, "fallback") == null, "n=" + n + ", expectedSize=" + expectedSize + ": fell back to HashSet");
                assertTrue(fieldValue(set, "table") instanceof int[], "n=" + n);
            }
        }
    }

    @Test
    public void testLongDistinctSetKeepsOrdinaryDataInThePrimitiveTable() throws ReflectiveOperationException {
        for (final int n : new int[] { 3_000, 10_000, 100_000, 1_000_000 }) {
            for (final int expectedSize : new int[] { 16, n }) {
                final StreamBase.LongDistinctSet set = new StreamBase.LongDistinctSet(expectedSize);

                for (long v = 1; v <= n; v++) {
                    assertTrue(set.add(v), "first add of " + v);
                }

                for (long v = 1; v <= n; v++) {
                    assertFalse(set.add(v), "second add of " + v);
                }

                assertTrue(fieldValue(set, "fallback") == null, "n=" + n + ", expectedSize=" + expectedSize + ": fell back to HashSet");
                assertTrue(fieldValue(set, "table") instanceof long[], "n=" + n);
            }
        }
    }

    @Test
    public void testPrimitiveDistinctOnOrdinaryDataMatchesHashSet() {
        final Random rnd = new Random(57L);

        for (final int n : new int[] { 3_000, 10_000, 100_000, 1_000_000 }) {
            final int[] ints = new int[n * 2];
            final long[] longs = new long[n * 2];

            for (int i = 0; i < n; i++) {
                ints[i] = i;
                longs[i] = i;
            }

            for (int i = n; i < ints.length; i++) {
                ints[i] = rnd.nextInt(n);
                longs[i] = ints[i];
            }

            final LinkedHashSet<Integer> expectedInts = new LinkedHashSet<>();

            for (final int v : ints) {
                expectedInts.add(v);
            }

            final int[] expectedIntArray = expectedInts.stream().mapToInt(Integer::intValue).toArray();
            final long[] expectedLongArray = expectedInts.stream().mapToLong(Integer::longValue).toArray();

            assertArrayEquals(expectedIntArray, IntStream.of(ints).distinct().toArray(), "array int n=" + n);
            assertArrayEquals(expectedIntArray, IntStream.of(IntIterator.of(ints)).distinct().toArray(), "iterator int n=" + n);
            assertArrayEquals(expectedLongArray, LongStream.of(longs).distinct().toArray(), "array long n=" + n);
            assertArrayEquals(expectedLongArray, LongStream.of(LongIterator.of(longs)).distinct().toArray(), "iterator long n=" + n);
        }
    }

    @Test
    public void testLongDistinctSetAdversarialCollisionsFallBackCorrectly() throws ReflectiveOperationException {
        // Values whose mixed hash lands in the same slot of a 512-slot table: a 64-probe run while the table is still
        // sparse is treated as adversarial and switches to the HashSet fallback; results must stay correct.
        final List<Long> colliding = new ArrayList<>();

        for (long v = 1; colliding.size() < 80; v++) {
            long x = v;
            x ^= x >>> 33;
            x *= 0xff51afd7ed558ccdL;
            x ^= x >>> 33;
            x *= 0xc4ceb9fe1a85ec53L;
            final int h = (int) (x ^ (x >>> 33));

            if ((h & 511) == 7) {
                colliding.add(v);
            }
        }

        final StreamBase.LongDistinctSet set = new StreamBase.LongDistinctSet(256);

        for (final long v : colliding) {
            assertTrue(set.add(v), "first add of " + v);
        }

        for (final long v : colliding) {
            assertFalse(set.add(v), "second add of " + v);
        }

        assertTrue(fieldValue(set, "fallback") != null, "the adversarial pattern must switch to the HashSet fallback");

        assertTrue(set.add(0L));
        assertFalse(set.add(0L));
        assertTrue(set.add(-1L));
        assertFalse(set.add(-1L));
        assertTrue(set.add(Long.MIN_VALUE));
        assertFalse(set.add(Long.MIN_VALUE));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #61: ArrayStream / IteratorStream flatMapToXxx release a mapped child whose iteratorEx() throws.
    // ---------------------------------------------------------------------------------------------------------------

    private static Collection<StreamBase.LocalRunnable> closeHandlers(final Runnable handler) {
        return new ArrayDeque<>(Arrays.asList(StreamBase.LocalRunnable.wrap(handler)));
    }

    private static void assertReleasesFailingChild(final List<String> failures, final String label,
            final BiFunction<Stream<Integer>, Runnable, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> flatMapper) {
        for (final String kind : new String[] { "array", "iterator" }) {
            try {
                assertReleasesFailingChild(label + "/" + kind, kind, flatMapper);
            } catch (final AssertionError e) {
                failures.add(e.getMessage());
            }
        }
    }

    private static void assertReleasesFailingChild(final String label, final String kind,
            final BiFunction<Stream<Integer>, Runnable, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> flatMapper) {
        final boolean[] childClosed = { false };
        final IllegalStateException closeFailure = new IllegalStateException("closeFail");
        final Runnable closeHandler = () -> {
            childClosed[0] = true;
            throw closeFailure;
        };

        final Stream<Integer> outer = kind.equals("array") ? Stream.of(1, 2) : Stream.of(Arrays.asList(1, 2).iterator());
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = flatMapper.apply(outer, closeHandler);

        try {
            final Iterator<?> iter = mapped.iterator();

            final Boom thrown = assertThrows(Boom.class, iter::hasNext, label);
            assertTrue(childClosed[0], label + ": the adopted child must be released when opening it fails");
            assertTrue(Arrays.asList(thrown.getSuppressed()).contains(closeFailure), label + ": its close failure must be attached");
        } finally {
            try {
                mapped.close();
            } catch (final IllegalStateException e) {
                // Code without the fix releases the child only here, so its close failure surfaces from close().
                assertTrue(e == closeFailure || Arrays.asList(e.getSuppressed()).contains(closeFailure), label + ": unexpected close failure " + e);
            }
        }
    }

    @Test
    public void testObjectFlatMapToPrimitiveReleasesChildWhoseIteratorExFails() {
        final List<String> failures = new ArrayList<>();

        assertReleasesFailingChild(failures, "char",
                (outer, h) -> outer.flatMapToChar(x -> new IteratorCharStream(CharIterator.of('a', 'b'), closeHandlers(h)) {
                    @Override
                    CharIteratorEx iteratorEx() {
                        throw new Boom("open");
                    }
                }));

        assertReleasesFailingChild(failures, "byte",
                (outer, h) -> outer.flatMapToByte(x -> new IteratorByteStream(ByteIterator.of((byte) 1, (byte) 2), closeHandlers(h)) {
                    @Override
                    ByteIteratorEx iteratorEx() {
                        throw new Boom("open");
                    }
                }));

        assertReleasesFailingChild(failures, "short",
                (outer, h) -> outer.flatMapToShort(x -> new IteratorShortStream(ShortIterator.of((short) 1, (short) 2), closeHandlers(h)) {
                    @Override
                    ShortIteratorEx iteratorEx() {
                        throw new Boom("open");
                    }
                }));

        assertReleasesFailingChild(failures, "int", (outer, h) -> outer.flatMapToInt(x -> new IteratorIntStream(IntIterator.of(1, 2), closeHandlers(h)) {
            @Override
            IntIteratorEx iteratorEx() {
                throw new Boom("open");
            }
        }));

        assertReleasesFailingChild(failures, "long", (outer, h) -> outer.flatMapToLong(x -> new IteratorLongStream(LongIterator.of(1L, 2L), closeHandlers(h)) {
            @Override
            LongIteratorEx iteratorEx() {
                throw new Boom("open");
            }
        }));

        assertReleasesFailingChild(failures, "float",
                (outer, h) -> outer.flatMapToFloat(x -> new IteratorFloatStream(FloatIterator.of(1f, 2f), closeHandlers(h)) {
                    @Override
                    FloatIteratorEx iteratorEx() {
                        throw new Boom("open");
                    }
                }));

        assertReleasesFailingChild(failures, "double",
                (outer, h) -> outer.flatMapToDouble(x -> new IteratorDoubleStream(DoubleIterator.of(1d, 2d), closeHandlers(h)) {
                    @Override
                    DoubleIteratorEx iteratorEx() {
                        throw new Boom("open");
                    }
                }));

        assertTrue(failures.isEmpty(), failures.size() + " of 14 cases failed: " + failures);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #62: the dead k == 1 branches of IteratorXxxStream.kthLargest were removed; results must stay the same.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testIteratorPrimitiveKthLargestUnchanged() {
        final Random rnd = new Random(62L);

        for (int round = 0; round < 200; round++) {
            final int n = rnd.nextInt(40);
            final int[] values = new int[n];

            for (int i = 0; i < n; i++) {
                values[i] = rnd.nextInt(41) - 20;
            }

            final int[] sortedDesc = IntStream.of(values).sorted().reversed().toArray();

            for (final int k : new int[] { 1, 2, 3, n, n + 1 }) {
                if (k < 1) {
                    continue;
                }

                final boolean present = k <= n;
                final int expected = present ? sortedDesc[k - 1] : 0;
                final String msg = "round " + round + ", k=" + k;

                for (final boolean sorted : new boolean[] { false, true }) {
                    final int[] src = sorted ? IntStream.of(values).sorted().toArray() : values;
                    final Function<IntStream, IntStream> prep = s -> sorted ? s.sorted() : s;

                    assertEquals(present, prep.apply(IntStream.of(IntIterator.of(src))).kthLargest(k).isPresent(), msg);
                    if (present) {
                        assertEquals(expected, prep.apply(IntStream.of(IntIterator.of(src))).kthLargest(k).get(), msg);
                        assertEquals(expected, prep.apply(IntStream.of(IntIterator.of(src))).asLongStream().kthLargest(k).get(), msg);
                        assertEquals(expected, prep.apply(IntStream.of(IntIterator.of(src))).asDoubleStream().kthLargest(k).get(), msg);
                        assertEquals(expected, prep.apply(IntStream.of(IntIterator.of(src))).asFloatStream().kthLargest(k).get(), msg);
                        assertEquals(expected, prep.apply(IntStream.of(IntIterator.of(src))).mapToShort(v -> (short) v).kthLargest(k).get(), msg);
                        assertEquals(expected + 100, prep.apply(IntStream.of(IntIterator.of(src))).mapToChar(v -> (char) (v + 100)).kthLargest(k).get(), msg);
                    } else {
                        assertFalse(prep.apply(IntStream.of(IntIterator.of(src))).mapToShort(v -> (short) v).kthLargest(k).isPresent(), msg);
                        assertFalse(prep.apply(IntStream.of(IntIterator.of(src))).mapToChar(v -> (char) (v + 100)).kthLargest(k).isPresent(), msg);
                    }
                }
            }
        }
    }
}
