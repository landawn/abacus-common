package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-12-04, group G44 (ByteStream.java). This round changed only Javadoc in ByteStream; these tests pin the
 * behaviour that the completed Javadoc now states (the closing rule of the N-ary and 3-ary zips/merge, appendIfEmpty()
 * without elements, the overflow bound of sum(), the set-operation note of the class Javadoc, when concat(byte[]...) and
 * concat(List) read their inputs) and guard the concrete factories of ByteStream (range/rangeClosed, of(InputStream))
 * against a brute-force model.
 */
public class DeepReview20261204G44Test extends TestBase {

    private static final ByteMergeSelector SELECTOR = new ByteMergeSelector();

    private static final class ByteMergeSelector implements com.landawn.abacus.util.function.ByteBiFunction<MergeResult> {
        @Override
        public MergeResult apply(final byte x, final byte y) {
            return x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        }
    }

    // Javadoc of zip(Collection, zipFunction) and zip(Collection, valuesForNone, zipFunction): a closed input closes the
    // streams that precede it in the collection and leaves the ones after it untouched.
    @Test
    public void testNaryZipWithClosedInputClosesOnlyThePrecedingStreams() {
        for (final boolean padded : new boolean[] { false, true }) {
            final List<String> closed = new ArrayList<>();
            final ByteStream a = ByteStream.of((byte) 1).onClose(() -> closed.add("a"));
            final ByteStream b = ByteStream.of((byte) 2).onClose(() -> closed.add("b"));
            final ByteStream c = ByteStream.of((byte) 3).onClose(() -> closed.add("c"));
            b.close();
            closed.clear();

            if (padded) {
                assertThrows(IllegalStateException.class, () -> ByteStream.zip(Arrays.asList(a, b, c), new byte[] { 0, 0, 0 }, x -> x[0]));
            } else {
                assertThrows(IllegalStateException.class, () -> ByteStream.zip(Arrays.asList(a, b, c), x -> x[0]));
            }

            assertEquals(Arrays.asList("a"), closed);
            assertEquals(3, c.sum()); // c is still open
        }
    }

    // Javadoc of the 3-ary zip(a, b, c, ..) (plain and padded) and merge(a, b, c, ..): the same rule in argument order.
    @Test
    public void testTernaryZipAndMergeWithClosedInputCloseOnlyThePrecedingStreams() {
        for (int kind = 0; kind < 3; kind++) {
            for (int closedIndex = 0; closedIndex < 3; closedIndex++) {
                final List<String> closed = new ArrayList<>();
                final ByteStream[] s = new ByteStream[3];

                for (int i = 0; i < 3; i++) {
                    final String name = String.valueOf((char) ('a' + i));
                    s[i] = ByteStream.of((byte) (i + 1)).onClose(() -> closed.add(name));
                }

                s[closedIndex].close();
                closed.clear();

                if (kind == 0) {
                    assertThrows(IllegalStateException.class, () -> ByteStream.zip(s[0], s[1], s[2], (x, y, z) -> x));
                } else if (kind == 1) {
                    assertThrows(IllegalStateException.class, () -> ByteStream.zip(s[0], s[1], s[2], (byte) 0, (byte) 0, (byte) 0, (x, y, z) -> x));
                } else {
                    assertThrows(IllegalStateException.class, () -> ByteStream.merge(s[0], s[1], s[2], SELECTOR));
                }

                final List<String> expected = new ArrayList<>();

                for (int i = 0; i < closedIndex; i++) {
                    expected.add(String.valueOf((char) ('a' + i)));
                }

                assertEquals(expected, closed, "kind " + kind + ", closed input " + closedIndex);

                for (int i = closedIndex + 1; i < 3; i++) {
                    assertEquals(i + 1, s[i].sum()); // the inputs after the closed one are still open
                }
            }
        }
    }

    // Javadoc of appendIfEmpty(byte...): this stream itself is returned when no elements are given.
    @Test
    public void testAppendIfEmptyWithoutElementsReturnsThisStream() {
        final ByteStream nonEmpty = ByteStream.of((byte) 1, (byte) 2);
        assertSame(nonEmpty, nonEmpty.appendIfEmpty());
        assertSame(nonEmpty, nonEmpty.appendIfEmpty((byte[]) null));
        assertArrayEquals(new byte[] { 1, 2 }, nonEmpty.toArray());

        final ByteStream empty = ByteStream.empty();
        assertSame(empty, empty.appendIfEmpty());
        assertEquals(0, empty.count());

        final ByteStream parallel = ByteStream.of((byte) 3).parallel(2);
        assertSame(parallel, parallel.appendIfEmpty(new byte[0]));
        assertArrayEquals(new byte[] { 3 }, parallel.toArray());

        assertArrayEquals(new byte[] { 7, 8 }, ByteStream.empty().appendIfEmpty((byte) 7, (byte) 8).toArray());
    }

    // Javadoc of sum(): 16,909,320 elements of 127 (or 16,777,216 of -128) still fit in an int, one more overflows;
    // summaryStatistics().getSum() returns the total as a long.
    @Test
    public void testSumOverflowBoundStatedInJavadoc() {
        assertEquals(16_909_320 * 127, ByteStream.repeat((byte) 127, 16_909_320).sum());
        assertThrows(ArithmeticException.class, () -> ByteStream.repeat((byte) 127, 16_909_321).sum());
        assertEquals(Integer.MIN_VALUE, ByteStream.repeat((byte) -128, 16_777_216).sum());
        assertThrows(ArithmeticException.class, () -> ByteStream.repeat((byte) -128, 16_777_217).sum());

        final byte[] array = new byte[16_909_321];
        Arrays.fill(array, (byte) 127);
        assertThrows(ArithmeticException.class, () -> ByteStream.of(array).sum());
        assertEquals(16_909_321L * 127, ByteStream.of(array).summaryStatistics().getSum());
    }

    // Class Javadoc, "Set operations": elements are compared as boxed Bytes, so a List<Integer> matches nothing.
    @Test
    public void testSetOperationsCompareBoxedBytes() {
        assertEquals(0, ByteStream.of((byte) 1, (byte) 2).intersection(Arrays.asList(1, 2)).count());
        assertArrayEquals(new byte[] { 1, 2 }, ByteStream.of((byte) 1, (byte) 2).difference(Arrays.asList(1, 2)).toArray());
        assertArrayEquals(new byte[] { 1, 2 }, ByteStream.of((byte) 1, (byte) 2).intersection(Arrays.asList((byte) 1, (byte) 2)).toArray());
    }

    // Javadoc of concat(byte[]...) and concat(List<byte[]>): the arrays are read when the traversal reaches them; the
    // list is read through an iterator taken when the method is called.
    @Test
    public void testConcatOfArraysReadsTheInputsWhenTraversed() {
        final byte[][] rows = { { 1, 2 }, { 3 } };
        final ByteStream fromArrays = ByteStream.concat(rows);
        rows[1] = new byte[] { 4, 5 };
        assertArrayEquals(new byte[] { 1, 2, 4, 5 }, fromArrays.toArray());

        final List<byte[]> list = new ArrayList<>(Arrays.asList(new byte[] { 1 }, new byte[] { 2 }));
        final ByteStream fromList = ByteStream.concat(list);
        list.set(1, new byte[] { 6 }); // not a structural change
        assertArrayEquals(new byte[] { 1, 6 }, fromList.toArray());

        final List<byte[]> growing = new ArrayList<>(Arrays.asList(new byte[] { 1 }, new byte[] { 2 }));
        final ByteStream fromGrowing = ByteStream.concat(growing);
        growing.add(new byte[] { 3 });
        assertThrows(java.util.ConcurrentModificationException.class, fromGrowing::toArray);
    }

    // range/rangeClosed with and without a step, over the whole byte domain: toArray, count, skip and toByteList agree
    // with a plain int loop (incl. the steps Byte.MIN_VALUE/Byte.MAX_VALUE whose next value leaves the byte range).
    @Test
    public void testRangeFactoriesMatchAPlainLoop() {
        final byte[] steps = { -128, -127, -3, -2, -1, 1, 2, 3, 127 };

        for (int s = -128; s <= 127; s++) {
            for (int e = -128; e <= 127; e++) {
                final int s0 = s;
                final int e0 = e;
                checkRange(() -> ByteStream.range((byte) s0, (byte) e0), expected(s, e, 1, false), s, e, 1);
                checkRange(() -> ByteStream.rangeClosed((byte) s0, (byte) e0), expected(s, e, 1, true), s, e, 1);

                if ((s & 7) == 0 && (e & 7) == 0 || s == -128 || s == 127 || e == -128 || e == 127) {
                    for (final byte by : steps) {
                        checkRange(() -> ByteStream.range((byte) s0, (byte) e0, by), expected(s, e, by, false), s, e, by);
                        checkRange(() -> ByteStream.rangeClosed((byte) s0, (byte) e0, by), expected(s, e, by, true), s, e, by);
                    }
                }
            }
        }

        assertTrue(ByteStream.range((byte) 127, (byte) -128, (byte) -128).toByteList().equals(ByteList.of((byte) 127, (byte) -1)));
        assertThrows(IllegalArgumentException.class, () -> ByteStream.range((byte) 0, (byte) 1, (byte) 0));
        assertThrows(IllegalArgumentException.class, () -> ByteStream.rangeClosed((byte) 0, (byte) 0, (byte) 0));
    }

    private static void checkRange(final Supplier<ByteStream> range, final byte[] expected, final int s, final int e, final int by) {
        final String label = "s=" + s + ", e=" + e + ", by=" + by;
        assertArrayEquals(expected, range.get().toArray(), label);

        if ((s + e) % 5 == 0) {
            assertEquals(expected.length, range.get().count(), label);
            assertArrayEquals(expected, range.get().toByteList().toArray(), label);
            final int k = expected.length / 2;
            assertArrayEquals(Arrays.copyOfRange(expected, k, expected.length), range.get().skip(k).toArray(), label);
        }
    }

    private static byte[] expected(final int s, final int e, final int by, final boolean closed) {
        final ByteList list = new ByteList();

        if (by > 0) {
            for (int v = s; closed ? v <= e : v < e; v += by) {
                list.add((byte) v);
            }
        } else {
            for (int v = s; closed ? v >= e : v > e; v += by) {
                list.add((byte) v);
            }
        }

        return list.toArray();
    }

    // of(InputStream): toArray()/toByteList()/count(), and toArray() after a skip, give the (rest of the) input, whatever the
    // read sizes of the input (one byte, a few bytes, a full buffer), also for inputs larger than one 8K buffer.
    @Test
    public void testInputStreamBulkReadsMatchElementWiseReads() {
        final Random random = new Random(20261204);

        for (final int size : new int[] { 0, 1, 2, 8191, 8192, 8193, 20_000, 70_000 }) {
            final byte[] data = new byte[size];
            random.nextBytes(data);

            for (int seed = 0; seed < 4; seed++) {
                assertArrayEquals(data, ByteStream.of(new ChunkedInput(data, seed)).toArray());
                assertArrayEquals(data, ByteStream.of(new ChunkedInput(data, seed)).toByteList().toArray());
                assertEquals(size, ByteStream.of(new ChunkedInput(data, seed)).count());

                final int skip = Math.min(size, 3 + seed * 1000);
                assertArrayEquals(Arrays.copyOfRange(data, skip, size), ByteStream.of(new ChunkedInput(data, seed)).skip(skip).toArray());
            }
        }
    }

    private static final class ChunkedInput extends InputStream {
        private final byte[] data;
        private final Random random;
        private int pos = 0;

        ChunkedInput(final byte[] data, final int seed) {
            this.data = data;
            this.random = new Random(seed);
        }

        @Override
        public int read() {
            return pos < data.length ? data[pos++] & 0xFF : -1;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) {
            if (pos >= data.length) {
                return -1;
            }

            final int mode = random.nextInt(4);
            int n = mode == 0 ? 1 : mode == 1 ? random.nextInt(len) + 1 : mode == 2 ? len : random.nextInt(8000) + 1;
            n = Math.min(Math.min(n, len), data.length - pos);
            System.arraycopy(data, pos, b, off, n);
            pos += n;
            return n;
        }
    }
}
