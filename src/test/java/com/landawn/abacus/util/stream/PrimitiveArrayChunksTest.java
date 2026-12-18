package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Array;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.ImmutableList;

@Tag("unit")
class PrimitiveArrayChunksTest {
    @Test
    void stepResumesItsGapAcrossRowFetchFailures() {
        checkGap(new byte[] { 0, 1 }, new byte[] { 2, 3, 4, 5 }, rows -> ByteStream.concat(rows).step(4).iteratorEx());
        checkGap(new char[] { 0, 1 }, new char[] { 2, 3, 4, 5 }, rows -> CharStream.concat(rows).step(4).iteratorEx());
        checkGap(new short[] { 0, 1 }, new short[] { 2, 3, 4, 5 }, rows -> ShortStream.concat(rows).step(4).iteratorEx());
        checkGap(new int[] { 0, 1 }, new int[] { 2, 3, 4, 5 }, rows -> IntStream.concat(rows).step(4).iteratorEx());
        checkGap(new long[] { 0, 1 }, new long[] { 2, 3, 4, 5 }, rows -> LongStream.concat(rows).step(4).iteratorEx());
        checkGap(new float[] { 0, 1 }, new float[] { 2, 3, 4, 5 }, rows -> FloatStream.concat(rows).step(4).iteratorEx());
        checkGap(new double[] { 0, 1 }, new double[] { 2, 3, 4, 5 }, rows -> DoubleStream.concat(rows).step(4).iteratorEx());
    }

    private static <A> void checkGap(final A first, final A second, final Function<List<A>, IteratorEx<?>> step) {
        final RuntimeException failure = new IllegalStateException("row not ready");
        final List<A> rows = new AbstractList<>() {
            private int failures = 2;

            @Override
            public A get(final int index) {
                if (index == 1 && failures-- > 0) {
                    throw failure;
                }
                return index == 0 ? first : second;
            }

            @Override
            public int size() {
                return 2;
            }
        };

        final IteratorEx<?> it = step.apply(rows);
        assertEquals(Array.get(first, 0), it.next());
        assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext));
        assertSame(failure, assertThrows(IllegalStateException.class, it::next));
        assertEquals(Array.get(second, 2), it.next());
        assertFalse(it.hasNext());
    }

    @Test
    void aRowSupplierCannotOverwriteThePendingRow() {
        final AtomicReference<IntIteratorEx> alias = new AtomicReference<>();
        final AtomicBoolean first = new AtomicBoolean(true);
        final List<int[]> rows = new AbstractList<>() {
            @Override
            public int[] get(final int index) {
                if (first.getAndSet(false)) {
                    final IntIteratorEx it = alias.get();
                    assertThrows(IllegalStateException.class, it::hasNext);
                    assertThrows(IllegalStateException.class, it::nextInt);
                    assertThrows(IllegalStateException.class, it::count);
                    assertThrows(IllegalStateException.class, () -> it.advance(2));
                    assertThrows(IllegalStateException.class, it::toArray);
                    assertThrows(IllegalStateException.class, it::toList);
                }

                return new int[] { index };
            }

            @Override
            public int size() {
                return 3;
            }
        };

        final IntIteratorEx it = IntStream.concat(rows).iteratorEx();
        alias.set(it);
        assertArrayEquals(new int[] { 0, 1, 2 }, it.toArray());
        assertFalse(it.hasNext());
    }

    @Test
    void bulkCopyUsesTheCurrentRowBeforeReadingTheNextOne() {
        final List<double[]> rows = new AbstractList<>() {
            private final double[] scratch = new double[2];

            @Override
            public double[] get(final int index) {
                scratch[0] = index;
                scratch[1] = -scratch[0];
                return scratch;
            }

            @Override
            public int size() {
                return 3;
            }
        };
        final DoubleIteratorEx it = DoubleStream.concat(rows).iteratorEx();
        assertEquals(0d, it.nextDouble());
        assertArrayEquals(new double[] { -0d, 1, -1, 2, -2 }, it.toList().toArray());

        final int[] tail = { 8, 9 };
        final List<int[]> mutable = new ArrayList<>(Arrays.asList(null, new int[] { 1, 2 }, new int[0], null));
        final IntIteratorEx ints = IntStream.concat(mutable).iteratorEx();
        assertEquals(1, ints.nextInt());
        mutable.set(3, tail);
        final int[] copy = ints.toArray();
        tail[0] = -1;
        assertArrayEquals(new int[] { 2, 8, 9 }, copy);
        assertFalse(ints.hasNext());
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void aMalformedRowFailsWhenReachedAndLeavesTheFollowingRowsAvailable() {
        final List<int[]> rows = (List) List.of(new int[] { 1, 2 }, new byte[] { 3 }, new int[] { 4, 5 }, new int[] { 6 });
        final IntIteratorEx it = IntStream.concat(rows).iteratorEx();
        assertThrows(ClassCastException.class, it::toArray);
        assertArrayEquals(new int[] { 4, 5, 6 }, it.toArray());
    }

    @Test
    void repeatedRowsAreSeekableAndStillShareTheLiveArray() {
        checkRows(new byte[] { 1, 2, 3 }, rows -> ByteStream.concat(rows).iteratorEx());
        checkRows(new char[] { 1, 2, 3 }, rows -> CharStream.concat(rows).iteratorEx());
        checkRows(new short[] { 1, 2, 3 }, rows -> ShortStream.concat(rows).iteratorEx());
        checkRows(new int[] { 1, 2, 3 }, rows -> IntStream.concat(rows).iteratorEx());
        checkRows(new long[] { 1, 2, 3 }, rows -> LongStream.concat(rows).iteratorEx());
        checkRows(new float[] { 1, 2, 3 }, rows -> FloatStream.concat(rows).iteratorEx());
        checkRows(new double[] { 1, 2, 3 }, rows -> DoubleStream.concat(rows).iteratorEx());

        assertEquals(0, IntStream.concat(Collections.<int[]> nCopies(10, null)).count());
        assertEquals(0, ShortStream.concat(Collections.nCopies(10, new short[0])).count());
    }

    private static <A> void checkRows(final A row, final Function<List<A>, IteratorEx<?>> source) {
        final long size = 3L * Integer.MAX_VALUE;
        final IteratorEx<?> it = source.apply(ImmutableList.wrap(Collections.nCopies(Integer.MAX_VALUE, row)));
        assertEquals(size, ObjIteratorEx.wrappedSize(it));
        assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(it));
        assertEquals(Array.get(row, 0), it.next());
        it.advance(size - 3);
        Array.set(row, 2, Array.get(row, 0));
        assertEquals(Array.get(row, 1), it.next());
        assertEquals(Array.get(row, 0), it.next());
        assertFalse(it.hasNext());
        assertEquals(size, source.apply(Collections.nCopies(Integer.MAX_VALUE, row)).count());
    }

    @Test
    void repeatedBoxedValuesKeepTheirSizeAndUnboxingRules() {
        checkValue(ByteStream.of(Collections.nCopies(Integer.MAX_VALUE, (byte) 7)).iteratorEx(), (byte) 7);
        checkValue(CharStream.of(Collections.nCopies(Integer.MAX_VALUE, 'A')).iteratorEx(), 'A');
        checkValue(ShortStream.of(Collections.nCopies(Integer.MAX_VALUE, (short) -7)).iteratorEx(), (short) -7);
        checkValue(IntStream.of(ImmutableList.wrap(Collections.<Integer> nCopies(Integer.MAX_VALUE, null))).iteratorEx(), 0);
        checkValue(LongStream.of(Collections.nCopies(Integer.MAX_VALUE, 8L)).iteratorEx(), 8L);
        checkValue(FloatStream.of(Collections.nCopies(Integer.MAX_VALUE, -0f)).iteratorEx(), -0f);
        checkValue(DoubleStream.of(Collections.nCopies(Integer.MAX_VALUE, Double.NaN)).iteratorEx(), Double.NaN);
    }

    private static void checkValue(final IteratorEx<?> it, final Object value) {
        assertEquals(Integer.MAX_VALUE, ObjIteratorEx.wrappedSize(it));
        assertTrue(ObjIteratorEx.supportsFailureAtomicAdvance(it));
        it.advance(Integer.MAX_VALUE - 1);
        assertEquals(value, it.next());
        assertFalse(it.hasNext());
    }
}
