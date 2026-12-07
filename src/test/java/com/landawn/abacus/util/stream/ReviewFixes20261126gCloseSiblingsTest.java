package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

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
 * Regression tests for the 2026-11-26 (g) close siblings of I4d: the 8 {@code ArrayStream.flatMapArray*} methods and the
 * sorted branch of the 7 primitive {@code Array*Stream.distinct()} now stop after close(): an iterator obtained before
 * close() reports no further elements, and the array returned by a mapper that closes the stream is not emitted.
 * Results without close() are unchanged.
 */
public class ReviewFixes20261126gCloseSiblingsTest extends TestBase {

    // ---------------------------------------------------------------- drain helpers

    private static List<Object> drain(final Iterator<?> it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.next());
        }
        return list;
    }

    private static List<Object> drain(final CharIterator it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.nextChar());
        }
        return list;
    }

    private static List<Object> drain(final ByteIterator it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.nextByte());
        }
        return list;
    }

    private static List<Object> drain(final ShortIterator it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.nextShort());
        }
        return list;
    }

    private static List<Object> drain(final IntIterator it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.nextInt());
        }
        return list;
    }

    private static List<Object> drain(final LongIterator it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.nextLong());
        }
        return list;
    }

    private static List<Object> drain(final FloatIterator it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.nextFloat());
        }
        return list;
    }

    private static List<Object> drain(final DoubleIterator it) {
        final List<Object> list = new ArrayList<>();
        while (it.hasNext()) {
            list.add(it.nextDouble());
        }
        return list;
    }

    private static List<Object> list(final Object... a) {
        return Arrays.asList(a);
    }

    // ================================================================ ArrayStream.flatMapArray*: close stops the iterator

    @Test
    public void testFlatMapArrayStopsAfterClose() {
        // Closed between the two elements of one mapped array and before the next source element is mapped.
        final Stream<Integer> s = Stream.of(1, 2, 3, 4).flatMapArray(x -> new Integer[] { x, x * 10 });
        final Iterator<Integer> it = s.iterator();
        assertEquals(1, it.next());
        s.close();
        // r153: kept emitting [10, 2, 20, 3, 30, 4, 40]
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertFalse(it.hasNext());
    }

    @Test
    public void testFlatMapArrayToCharStopsAfterClose() {
        final CharStream s = Stream.of(1, 2, 3).flatMapArrayToChar(x -> new char[] { (char) ('a' + x), (char) ('A' + x) });
        final CharIterator it = s.iterator();
        assertEquals('b', it.nextChar());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextChar);
    }

    @Test
    public void testFlatMapArrayToByteStopsAfterClose() {
        final ByteStream s = Stream.of(1, 2, 3).flatMapArrayToByte(x -> new byte[] { x.byteValue(), (byte) (x * 10) });
        final ByteIterator it = s.iterator();
        assertEquals(1, it.nextByte());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextByte);
    }

    @Test
    public void testFlatMapArrayToShortStopsAfterClose() {
        final ShortStream s = Stream.of(1, 2, 3).flatMapArrayToShort(x -> new short[] { x.shortValue(), (short) (x * 10) });
        final ShortIterator it = s.iterator();
        assertEquals(1, it.nextShort());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextShort);
    }

    @Test
    public void testFlatMapArrayToIntStopsAfterClose() {
        final IntStream s = Stream.of(1, 2, 3).flatMapArrayToInt(x -> new int[] { x, x * 10 });
        final IntIterator it = s.iterator();
        assertEquals(1, it.nextInt());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextInt);
    }

    @Test
    public void testFlatMapArrayToLongStopsAfterClose() {
        final LongStream s = Stream.of(1, 2, 3).flatMapArrayToLong(x -> new long[] { x, x * 10L });
        final LongIterator it = s.iterator();
        assertEquals(1L, it.nextLong());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextLong);
    }

    @Test
    public void testFlatMapArrayToFloatStopsAfterClose() {
        final FloatStream s = Stream.of(1, 2, 3).flatMapArrayToFloat(x -> new float[] { x, x * 10f });
        final FloatIterator it = s.iterator();
        assertEquals(1f, it.nextFloat());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextFloat);
    }

    @Test
    public void testFlatMapArrayToDoubleStopsAfterClose() {
        final DoubleStream s = Stream.of(1, 2, 3).flatMapArrayToDouble(x -> new double[] { x, x * 10d });
        final DoubleIterator it = s.iterator();
        assertEquals(1d, it.nextDouble());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextDouble);
    }

    @Test
    public void testFlatMapArrayStopsWhenClosedBeforeFirstHasNext() {
        final Stream<Integer> s = Stream.of(1, 2).flatMapArray(x -> new Integer[] { x });
        final Iterator<Integer> it = s.iterator();
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);

        final IntStream is = Stream.of(1, 2).flatMapArrayToInt(x -> new int[] { x });
        final IntIterator iit = is.iterator();
        is.close();
        assertFalse(iit.hasNext());
        assertThrows(NoSuchElementException.class, iit::nextInt);
    }

    // ================================================================ ArrayStream.flatMapArray*: a mapper that closes the stream

    @Test
    public void testFlatMapArrayMapperClosesStream() {
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] h = new Stream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArray(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new Integer[] { x, x * 10 };
        });
        // r153: [1, 10, 2, 20, 3, 30]
        assertEquals(list(1, 10), drain(h[0].iterator()));
    }

    @Test
    public void testFlatMapArrayToCharMapperClosesStream() {
        final CharStream[] h = new CharStream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArrayToChar(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new char[] { (char) ('a' + x) };
        });
        assertEquals(list('b'), drain(h[0].iterator()));
    }

    @Test
    public void testFlatMapArrayToByteMapperClosesStream() {
        final ByteStream[] h = new ByteStream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArrayToByte(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new byte[] { x.byteValue() };
        });
        assertEquals(list((byte) 1), drain(h[0].iterator()));
    }

    @Test
    public void testFlatMapArrayToShortMapperClosesStream() {
        final ShortStream[] h = new ShortStream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArrayToShort(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new short[] { x.shortValue() };
        });
        assertEquals(list((short) 1), drain(h[0].iterator()));
    }

    @Test
    public void testFlatMapArrayToIntMapperClosesStream() {
        final IntStream[] h = new IntStream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArrayToInt(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new int[] { x };
        });
        assertEquals(list(1), drain(h[0].iterator()));
    }

    @Test
    public void testFlatMapArrayToLongMapperClosesStream() {
        final LongStream[] h = new LongStream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArrayToLong(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new long[] { x };
        });
        assertEquals(list(1L), drain(h[0].iterator()));
    }

    @Test
    public void testFlatMapArrayToFloatMapperClosesStream() {
        final FloatStream[] h = new FloatStream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArrayToFloat(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new float[] { x };
        });
        assertEquals(list(1f), drain(h[0].iterator()));
    }

    @Test
    public void testFlatMapArrayToDoubleMapperClosesStream() {
        final DoubleStream[] h = new DoubleStream[1];
        h[0] = Stream.of(1, 2, 3).flatMapArrayToDouble(x -> {
            if (x == 2) {
                h[0].close();
            }
            return new double[] { x };
        });
        assertEquals(list(1d), drain(h[0].iterator()));
    }

    // ================================================================ ArrayStream.flatMapArray*: results unchanged without close

    @Test
    public void testFlatMapArrayResultsUnchanged() {
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArray(x -> new Integer[] { x }).iterator()));
        assertEquals(list(5, 50), drain(Stream.of(5).flatMapArray(x -> new Integer[] { x, x * 10 }).iterator()));
        // null mapped array and empty mapped array are skipped; null elements inside a mapped array are emitted
        assertEquals(list(1, null, 3, null),
                drain(Stream.of(1, 2, 3, 4, 5)
                        .flatMapArray(x -> x == 2 ? null : x == 4 ? new Integer[0] : x == 5 ? new Integer[] { null } : new Integer[] { x, null })
                        .limit(4)
                        .iterator()));
        assertEquals(list(1, null, 3, null, null),
                drain(Stream.of(1, 2, 3, 4, 5)
                        .flatMapArray(x -> x == 2 ? null : x == 4 ? new Integer[0] : x == 5 ? new Integer[] { null } : new Integer[] { x, null })
                        .iterator()));
        assertEquals(list((Object) null), drain(Stream.of((Integer) null).flatMapArray(x -> new Integer[] { x }).iterator()));
        // sub-range
        final Integer[] a = { 0, 1, 2, 3, 4 };
        assertEquals(list(1, 10, 2, 20, 3, 30), drain(Stream.of(a, 1, 4).flatMapArray(x -> new Integer[] { x, x * 10 }).iterator()));
        assertEquals(list(0), drain(Stream.of(a, 0, 1).flatMapArray(x -> new Integer[] { x }).iterator()));
        assertEquals(list(4), drain(Stream.of(a, 4, 5).flatMapArray(x -> new Integer[] { x }).iterator()));
        assertEquals(list(), drain(Stream.of(a, 2, 2).flatMapArray(x -> new Integer[] { x }).iterator()));
        // terminal ops and count
        assertEquals(Arrays.asList(1, 1, 2, 2), Stream.of(1, 2).flatMapArray(x -> new Integer[] { x, x }).toList());
        assertEquals(4, Stream.of(1, 2).flatMapArray(x -> new Integer[] { x, x }).count());
        // a plain hasNext() repeated does not consume
        final Iterator<Integer> it = Stream.of(1, 2).flatMapArray(x -> new Integer[] { x }).iterator();
        assertEquals(true, it.hasNext());
        assertEquals(true, it.hasNext());
        assertEquals(1, it.next());
        assertEquals(2, it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testFlatMapArrayToPrimitiveResultsUnchanged() {
        final Integer[] a = { 0, 1, 2, 3, 4 };

        // char
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArrayToChar(x -> new char[] { 'a' }).iterator()));
        assertEquals(list('a', 'b'), drain(Stream.of(1).flatMapArrayToChar(x -> new char[] { 'a', 'b' }).iterator()));
        assertEquals(list('b', 'd'),
                drain(Stream.of(1, 2, 3, 4).flatMapArrayToChar(x -> x % 2 == 0 ? (x == 2 ? null : new char[0]) : new char[] { (char) ('a' + x) }).iterator()));
        assertEquals(list('b', 'c', 'd'), drain(Stream.of(a, 1, 4).flatMapArrayToChar(x -> new char[] { (char) ('a' + x) }).iterator()));
        final CharIterator cit = Stream.of(1, 2).flatMapArrayToChar(x -> new char[] { 'x' }).iterator();
        cit.nextChar();
        cit.nextChar();
        assertFalse(cit.hasNext());
        assertThrows(NoSuchElementException.class, cit::nextChar);

        // byte
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArrayToByte(x -> new byte[] { 1 }).iterator()));
        assertEquals(list((byte) 5, (byte) 6), drain(Stream.of(5).flatMapArrayToByte(x -> new byte[] { 5, 6 }).iterator()));
        assertEquals(list((byte) 1, (byte) 3),
                drain(Stream.of(1, 2, 3, 4).flatMapArrayToByte(x -> x % 2 == 0 ? (x == 2 ? null : new byte[0]) : new byte[] { x.byteValue() }).iterator()));
        assertEquals(list((byte) 1, (byte) 2, (byte) 3), drain(Stream.of(a, 1, 4).flatMapArrayToByte(x -> new byte[] { x.byteValue() }).iterator()));
        final ByteIterator bit = Stream.of(1).flatMapArrayToByte(x -> new byte[] { 9 }).iterator();
        bit.nextByte();
        assertFalse(bit.hasNext());
        assertThrows(NoSuchElementException.class, bit::nextByte);

        // short
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArrayToShort(x -> new short[] { 1 }).iterator()));
        assertEquals(list((short) 5, (short) 6), drain(Stream.of(5).flatMapArrayToShort(x -> new short[] { 5, 6 }).iterator()));
        assertEquals(list((short) 1, (short) 3),
                drain(Stream.of(1, 2, 3, 4).flatMapArrayToShort(x -> x % 2 == 0 ? (x == 2 ? null : new short[0]) : new short[] { x.shortValue() }).iterator()));
        assertEquals(list((short) 1, (short) 2, (short) 3), drain(Stream.of(a, 1, 4).flatMapArrayToShort(x -> new short[] { x.shortValue() }).iterator()));
        final ShortIterator sit = Stream.of(1).flatMapArrayToShort(x -> new short[] { 9 }).iterator();
        sit.nextShort();
        assertFalse(sit.hasNext());
        assertThrows(NoSuchElementException.class, sit::nextShort);

        // int
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArrayToInt(x -> new int[] { 1 }).iterator()));
        assertEquals(list(5, 6), drain(Stream.of(5).flatMapArrayToInt(x -> new int[] { 5, 6 }).iterator()));
        assertEquals(list(1, 3), drain(Stream.of(1, 2, 3, 4).flatMapArrayToInt(x -> x % 2 == 0 ? (x == 2 ? null : new int[0]) : new int[] { x }).iterator()));
        assertEquals(list(1, 10, 2, 20, 3, 30), drain(Stream.of(a, 1, 4).flatMapArrayToInt(x -> new int[] { x, x * 10 }).iterator()));
        assertEquals(list(0), drain(Stream.of(a, 0, 1).flatMapArrayToInt(x -> new int[] { x }).iterator()));
        assertEquals(list(4), drain(Stream.of(a, 4, 5).flatMapArrayToInt(x -> new int[] { x }).iterator()));
        assertEquals(6, Stream.of(1, 2, 3).flatMapArrayToInt(x -> new int[] { x, x }).count());
        final IntIterator iit = Stream.of(1).flatMapArrayToInt(x -> new int[] { 9 }).iterator();
        iit.nextInt();
        assertFalse(iit.hasNext());
        assertThrows(NoSuchElementException.class, iit::nextInt);

        // long
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArrayToLong(x -> new long[] { 1 }).iterator()));
        assertEquals(list(5L, 6L), drain(Stream.of(5).flatMapArrayToLong(x -> new long[] { 5, 6 }).iterator()));
        assertEquals(list(1L, 3L),
                drain(Stream.of(1, 2, 3, 4).flatMapArrayToLong(x -> x % 2 == 0 ? (x == 2 ? null : new long[0]) : new long[] { x }).iterator()));
        assertEquals(list(1L, 2L, 3L), drain(Stream.of(a, 1, 4).flatMapArrayToLong(x -> new long[] { x }).iterator()));
        final LongIterator lit = Stream.of(1).flatMapArrayToLong(x -> new long[] { 9 }).iterator();
        lit.nextLong();
        assertFalse(lit.hasNext());
        assertThrows(NoSuchElementException.class, lit::nextLong);

        // float
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArrayToFloat(x -> new float[] { 1 }).iterator()));
        assertEquals(list(5f, Float.NaN), drain(Stream.of(5).flatMapArrayToFloat(x -> new float[] { 5, Float.NaN }).iterator()));
        assertEquals(list(1f, 3f),
                drain(Stream.of(1, 2, 3, 4).flatMapArrayToFloat(x -> x % 2 == 0 ? (x == 2 ? null : new float[0]) : new float[] { x }).iterator()));
        assertEquals(list(1f, 2f, 3f), drain(Stream.of(a, 1, 4).flatMapArrayToFloat(x -> new float[] { x }).iterator()));
        final FloatIterator fit = Stream.of(1).flatMapArrayToFloat(x -> new float[] { 9 }).iterator();
        fit.nextFloat();
        assertFalse(fit.hasNext());
        assertThrows(NoSuchElementException.class, fit::nextFloat);

        // double
        assertEquals(list(), drain(Stream.of(new Integer[0]).flatMapArrayToDouble(x -> new double[] { 1 }).iterator()));
        assertEquals(list(5d, Double.NaN), drain(Stream.of(5).flatMapArrayToDouble(x -> new double[] { 5, Double.NaN }).iterator()));
        assertEquals(list(1d, 3d),
                drain(Stream.of(1, 2, 3, 4).flatMapArrayToDouble(x -> x % 2 == 0 ? (x == 2 ? null : new double[0]) : new double[] { x }).iterator()));
        assertEquals(list(1d, 2d, 3d), drain(Stream.of(a, 1, 4).flatMapArrayToDouble(x -> new double[] { x }).iterator()));
        final DoubleIterator dit = Stream.of(1).flatMapArrayToDouble(x -> new double[] { 9 }).iterator();
        dit.nextDouble();
        assertFalse(dit.hasNext());
        assertThrows(NoSuchElementException.class, dit::nextDouble);
    }

    // ================================================================ sorted Array*Stream.distinct(): close stops the iterator

    @Test
    public void testSortedArrayIntStreamDistinctStopsAfterClose() {
        // the public path of the probe: IntStream.of(..).sorted() is an ArrayIntStream flagged sorted
        final IntStream pub = IntStream.of(1, 1, 2, 3, 4).sorted().distinct();
        final IntIterator pit = pub.iterator();
        assertEquals(1, pit.nextInt());
        pub.close();
        // r153: kept emitting [2, 3, 4]
        assertFalse(pit.hasNext());
        assertThrows(NoSuchElementException.class, pit::nextInt);

        final IntStream s = new ArrayIntStream(new int[] { 0, 1, 1, 2, 3 }, true, null).distinct();
        final IntIterator it = s.iterator();
        assertEquals(0, it.nextInt());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextInt);
    }

    @Test
    public void testSortedArrayByteStreamDistinctStopsAfterClose() {
        final ByteStream s = new ArrayByteStream(new byte[] { 0, 1, 1, 2, 3 }, true, null).distinct();
        final ByteIterator it = s.iterator();
        assertEquals(0, it.nextByte());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextByte);
    }

    @Test
    public void testSortedArrayCharStreamDistinctStopsAfterClose() {
        final CharStream s = new ArrayCharStream(new char[] { 'a', 'b', 'b', 'c' }, true, null).distinct();
        final CharIterator it = s.iterator();
        assertEquals('a', it.nextChar());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextChar);
    }

    @Test
    public void testSortedArrayShortStreamDistinctStopsAfterClose() {
        final ShortStream s = new ArrayShortStream(new short[] { 0, 1, 1, 2, 3 }, true, null).distinct();
        final ShortIterator it = s.iterator();
        assertEquals(0, it.nextShort());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextShort);
    }

    @Test
    public void testSortedArrayLongStreamDistinctStopsAfterClose() {
        final LongStream s = new ArrayLongStream(new long[] { 0, 1, 1, 2, 3 }, true, null).distinct();
        final LongIterator it = s.iterator();
        assertEquals(0L, it.nextLong());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextLong);
    }

    @Test
    public void testSortedArrayFloatStreamDistinctStopsAfterClose() {
        final FloatStream s = new ArrayFloatStream(new float[] { 0, 1, 1, 2, 3 }, true, null).distinct();
        final FloatIterator it = s.iterator();
        assertEquals(0f, it.nextFloat());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextFloat);
    }

    @Test
    public void testSortedArrayDoubleStreamDistinctStopsAfterClose() {
        final DoubleStream s = new ArrayDoubleStream(new double[] { 0, 1, 1, 2, 3 }, true, null).distinct();
        final DoubleIterator it = s.iterator();
        assertEquals(0d, it.nextDouble());
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextDouble);
    }

    @Test
    public void testSortedArrayDistinctStopsWhenClosedBeforeFirstHasNext() {
        final IntStream s = new ArrayIntStream(new int[] { 0, 1, 2 }, true, null).distinct();
        final IntIterator it = s.iterator();
        s.close();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::nextInt);

        final DoubleStream ds = new ArrayDoubleStream(new double[] { 0, 1, 2 }, true, null).distinct();
        final DoubleIterator dit = ds.iterator();
        ds.close();
        assertFalse(dit.hasNext());
        assertThrows(NoSuchElementException.class, dit::nextDouble);
    }

    // ================================================================ sorted Array*Stream.distinct(): results unchanged without close

    @Test
    public void testSortedArrayDistinctResultsUnchanged() {
        // int (also the public sorted() path); empty and single take the unchanged size <= 1 shortcut
        assertEquals(list(), drain(new ArrayIntStream(new int[0], true, null).distinct().iterator()));
        assertEquals(list(7), drain(new ArrayIntStream(new int[] { 7 }, true, null).distinct().iterator()));
        assertEquals(list(7), drain(new ArrayIntStream(new int[] { 7, 7, 7 }, true, null).distinct().iterator()));
        assertEquals(list(0, 1, 2, 3), drain(new ArrayIntStream(new int[] { 0, 1, 1, 2, 3, 3 }, true, null).distinct().iterator()));
        assertEquals(list(1, 2, 3, 4), drain(IntStream.of(4, 1, 3, 1, 2, 4).sorted().distinct().iterator()));
        final int[] ia = { 0, 1, 1, 2, 2, 5, 5 };
        assertEquals(list(1, 2), drain(new ArrayIntStream(ia, 1, 5, true, null).distinct().iterator()));
        assertEquals(list(0, 1), drain(new ArrayIntStream(ia, 0, 3, true, null).distinct().iterator()));
        assertEquals(list(2, 5), drain(new ArrayIntStream(ia, 4, 7, true, null).distinct().iterator()));
        assertEquals(list(5), drain(new ArrayIntStream(ia, 5, 7, true, null).distinct().iterator()));
        assertEquals(4, new ArrayIntStream(ia, 0, 7, true, null).distinct().count());
        final IntIterator iit = new ArrayIntStream(new int[] { 1, 1, 2 }, true, null).distinct().iterator();
        assertEquals(true, iit.hasNext());
        assertEquals(true, iit.hasNext());
        assertEquals(1, iit.nextInt());
        assertEquals(2, iit.nextInt());
        assertFalse(iit.hasNext());
        assertThrows(NoSuchElementException.class, iit::nextInt);

        // byte
        assertEquals(list((byte) -1, (byte) 0, (byte) 2), drain(new ArrayByteStream(new byte[] { -1, -1, 0, 2, 2 }, true, null).distinct().iterator()));
        assertEquals(list((byte) 0, (byte) 2), drain(new ArrayByteStream(new byte[] { -1, -1, 0, 2, 2, 3 }, 2, 5, true, null).distinct().iterator()));
        assertEquals(list((byte) 3), drain(new ArrayByteStream(new byte[] { 3, 3 }, true, null).distinct().iterator()));

        // char
        assertEquals(list('a', 'b', 'c'), drain(new ArrayCharStream(new char[] { 'a', 'a', 'b', 'c', 'c' }, true, null).distinct().iterator()));
        assertEquals(list('b', 'c'), drain(new ArrayCharStream(new char[] { 'a', 'a', 'b', 'c', 'c', 'd' }, 2, 5, true, null).distinct().iterator()));

        // short
        assertEquals(list((short) -1, (short) 0, (short) 2), drain(new ArrayShortStream(new short[] { -1, -1, 0, 2, 2 }, true, null).distinct().iterator()));
        assertEquals(list((short) 0, (short) 2), drain(new ArrayShortStream(new short[] { -1, -1, 0, 2, 2, 3 }, 2, 5, true, null).distinct().iterator()));

        // long
        assertEquals(list(Long.MIN_VALUE, 0L, Long.MAX_VALUE),
                drain(new ArrayLongStream(new long[] { Long.MIN_VALUE, Long.MIN_VALUE, 0, Long.MAX_VALUE, Long.MAX_VALUE }, true, null).distinct().iterator()));
        assertEquals(list(0L, 2L), drain(new ArrayLongStream(new long[] { -1, -1, 0, 2, 2, 3 }, 2, 5, true, null).distinct().iterator()));

        // float: NaN equals NaN (N.equals)
        assertEquals(list(-1f, 0f, Float.NaN), drain(new ArrayFloatStream(new float[] { -1, -1, 0, Float.NaN, Float.NaN }, true, null).distinct().iterator()));
        assertEquals(list(0f, 2f), drain(new ArrayFloatStream(new float[] { -1, -1, 0, 2, 2, 3 }, 2, 5, true, null).distinct().iterator()));

        // double: NaN equals NaN (N.equals)
        assertEquals(list(-1d, 0d, Double.NaN),
                drain(new ArrayDoubleStream(new double[] { -1, -1, 0, Double.NaN, Double.NaN }, true, null).distinct().iterator()));
        assertEquals(list(0d, 2d), drain(new ArrayDoubleStream(new double[] { -1, -1, 0, 2, 2, 3 }, 2, 5, true, null).distinct().iterator()));
    }
}
