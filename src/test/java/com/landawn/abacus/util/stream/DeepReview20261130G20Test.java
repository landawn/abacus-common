package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Deep review 2026-11-30, group G20: {@code ParallelPrimitiveBuffer} and the seven primitive {@code *IteratorEx} classes.
 *
 * <p>The review found no defect in these classes and changed no behaviour (comments and Javadoc only). The tests below
 * pin paths that the earlier ring tests do not reach directly: the 28 typed zip workers (seven element types, four
 * overloads each) called through the package-private factories, on an inline executor (where the order is the
 * sequential one, so the results can be compared exactly with the sequential zip) and on pool workers; the encoding of
 * the zip result of every type as a {@code long}; that a plain zip never reads a longer source past the last complete
 * tuple; that the concat factories read nothing before the first traversal; and that a consumer whose interrupt flag is
 * set drains a ring that has nothing left to wait for without failing.
 */
public class DeepReview20261130G20Test extends TestBase {

    private static final int QUIET_NAN_WITH_PAYLOAD = 0x7fc12345;
    private static final long QUIET_DOUBLE_NAN_WITH_PAYLOAD = 0x7ff8000012345678L;

    private static AsyncExecutor inlineExecutor() {
        return new AsyncExecutor(Runnable::run);
    }

    private static int[] rawBits(final float[] a) {
        final int[] result = new int[a.length];

        for (int i = 0; i < a.length; i++) {
            result[i] = Float.floatToRawIntBits(a[i]);
        }

        return result;
    }

    private static long[] rawBits(final double[] a) {
        final long[] result = new long[a.length];

        for (int i = 0; i < a.length; i++) {
            result[i] = Double.doubleToRawLongBits(a[i]);
        }

        return result;
    }

    @Test
    public void testByteZipWorkersOnInlineExecutorMatchSequentialZip() {
        final AsyncExecutor inline = inlineExecutor();
        final byte[] a = { -128, -1, 0, 1, 127 };
        final byte[] b = { 5, -7, 100 };
        final byte[] c = { 9, -9, 3, 4 };
        final byte na = -11;
        final byte nb = 22;
        final byte nc = -33;

        final ByteIterator longer = ByteIterator.of(a);
        assertArrayEquals(ByteStream.zip(ByteIterator.of(a), ByteIterator.of(b), (x, y) -> (byte) (x ^ y)).toArray(),
                ParallelPrimitiveBuffer.parallelZip(longer, ByteIterator.of(b), (x, y) -> (byte) (x ^ y), 3, false, inline).toArray());
        assertEquals((byte) 1, longer.nextByte(), "the longer source must not be read past the last complete tuple");

        assertArrayEquals(ByteStream.zip(ByteIterator.of(a), ByteIterator.of(b), ByteIterator.of(c), (x, y, z) -> (byte) (x - y + z)).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(ByteIterator.of(a), ByteIterator.of(b), ByteIterator.of(c), (x, y, z) -> (byte) (x - y + z), 3, false, inline)
                        .toArray());

        assertArrayEquals(ByteStream.zip(ByteIterator.of(a), ByteIterator.of(b), na, nb, (x, y) -> (byte) (x - y)).toArray(),
                ParallelPrimitiveBuffer.parallelZip(ByteIterator.of(a), ByteIterator.of(b), na, nb, (x, y) -> (byte) (x - y), 3, false, inline).toArray());

        assertArrayEquals(ByteStream.zip(ByteIterator.of(b), ByteIterator.of(a), ByteIterator.of(c), na, nb, nc, (x, y, z) -> (byte) (x + 2 * y - z)).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(ByteIterator.of(b), ByteIterator.of(a), ByteIterator.of(c), na, nb, nc, (x, y, z) -> (byte) (x + 2 * y - z), 3, false,
                                inline)
                        .toArray());

        // The result of the zip function travels as a long: a negative byte must come back as itself.
        assertArrayEquals(new byte[] { -128, -1, 0 },
                ParallelPrimitiveBuffer.parallelZip(ByteIterator.of(a), ByteIterator.of(b), (x, y) -> x, 2, false, inline).toArray());
    }

    @Test
    public void testCharZipWorkersOnInlineExecutorMatchSequentialZip() {
        final AsyncExecutor inline = inlineExecutor();
        final char[] a = { '\u0000', 'a', '翿', '耀', '￿' };
        final char[] b = { 'x', '￾', '1' };
        final char[] c = { 'q', 'r', 's', 't' };
        final char na = '￰';
        final char nb = '#';
        final char nc = '老';

        final CharIterator longer = CharIterator.of(a);
        assertArrayEquals(CharStream.zip(CharIterator.of(a), CharIterator.of(b), (x, y) -> (char) (x ^ y)).toArray(),
                ParallelPrimitiveBuffer.parallelZip(longer, CharIterator.of(b), (x, y) -> (char) (x ^ y), 3, false, inline).toArray());
        assertEquals('耀', longer.nextChar(), "the longer source must not be read past the last complete tuple");

        assertArrayEquals(CharStream.zip(CharIterator.of(a), CharIterator.of(b), CharIterator.of(c), (x, y, z) -> (char) (x - y + z)).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(CharIterator.of(a), CharIterator.of(b), CharIterator.of(c), (x, y, z) -> (char) (x - y + z), 3, false, inline)
                        .toArray());

        assertArrayEquals(CharStream.zip(CharIterator.of(a), CharIterator.of(b), na, nb, (x, y) -> (char) (x - y)).toArray(),
                ParallelPrimitiveBuffer.parallelZip(CharIterator.of(a), CharIterator.of(b), na, nb, (x, y) -> (char) (x - y), 3, false, inline).toArray());

        assertArrayEquals(CharStream.zip(CharIterator.of(b), CharIterator.of(a), CharIterator.of(c), na, nb, nc, (x, y, z) -> (char) (x + 2 * y - z)).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(CharIterator.of(b), CharIterator.of(a), CharIterator.of(c), na, nb, nc, (x, y, z) -> (char) (x + 2 * y - z), 3, false,
                                inline)
                        .toArray());

        // A char above 0x7FFF must not be sign-extended on the way through the ring.
        assertArrayEquals(new char[] { '￿', '耀', '翿' },
                ParallelPrimitiveBuffer.parallelZip(CharIterator.of('￿', '耀', '翿'), CharIterator.of(b), (x, y) -> x, 2, false, inline).toArray());
    }

    @Test
    public void testShortZipWorkersOnInlineExecutorMatchSequentialZip() {
        final AsyncExecutor inline = inlineExecutor();
        final short[] a = { Short.MIN_VALUE, -1, 0, 1, Short.MAX_VALUE };
        final short[] b = { 500, -700, 10000 };
        final short[] c = { 9, -9, 3, 4 };
        final short na = -1111;
        final short nb = 2222;
        final short nc = -3333;

        final ShortIterator longer = ShortIterator.of(a);
        assertArrayEquals(ShortStream.zip(ShortIterator.of(a), ShortIterator.of(b), (x, y) -> (short) (x ^ y)).toArray(),
                ParallelPrimitiveBuffer.parallelZip(longer, ShortIterator.of(b), (x, y) -> (short) (x ^ y), 3, false, inline).toArray());
        assertEquals((short) 1, longer.nextShort(), "the longer source must not be read past the last complete tuple");

        assertArrayEquals(ShortStream.zip(ShortIterator.of(a), ShortIterator.of(b), ShortIterator.of(c), (x, y, z) -> (short) (x - y + z)).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(ShortIterator.of(a), ShortIterator.of(b), ShortIterator.of(c), (x, y, z) -> (short) (x - y + z), 3, false, inline)
                        .toArray());

        assertArrayEquals(ShortStream.zip(ShortIterator.of(a), ShortIterator.of(b), na, nb, (x, y) -> (short) (x - y)).toArray(),
                ParallelPrimitiveBuffer.parallelZip(ShortIterator.of(a), ShortIterator.of(b), na, nb, (x, y) -> (short) (x - y), 3, false, inline).toArray());

        assertArrayEquals(
                ShortStream.zip(ShortIterator.of(b), ShortIterator.of(a), ShortIterator.of(c), na, nb, nc, (x, y, z) -> (short) (x + 2 * y - z)).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(ShortIterator.of(b), ShortIterator.of(a), ShortIterator.of(c), na, nb, nc, (x, y, z) -> (short) (x + 2 * y - z), 3, false,
                                inline)
                        .toArray());

        assertArrayEquals(new short[] { Short.MIN_VALUE, -1, 0 },
                ParallelPrimitiveBuffer.parallelZip(ShortIterator.of(a), ShortIterator.of(b), (x, y) -> x, 2, false, inline).toArray());
    }

    @Test
    public void testIntAndLongZipWorkersOnInlineExecutorMatchSequentialZip() {
        final AsyncExecutor inline = inlineExecutor();
        final int[] a = { Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE };
        final int[] b = { 500, -700, 10000 };
        final int[] c = { 9, -9, 3, 4 };

        final IntIterator longer = IntIterator.of(a);
        assertArrayEquals(IntStream.zip(IntIterator.of(a), IntIterator.of(b), (x, y) -> x ^ y).toArray(),
                ParallelPrimitiveBuffer.parallelZip(longer, IntIterator.of(b), (x, y) -> x ^ y, 3, false, inline).toArray());
        assertEquals(1, longer.nextInt(), "the longer source must not be read past the last complete tuple");

        // The first source is the shorter one here: the other one must not be read at all once it has run out.
        final IntIterator untouched = IntIterator.of(a);
        assertArrayEquals(new int[0], ParallelPrimitiveBuffer.parallelZip(IntIterator.empty(), untouched, (x, y) -> x + y, 3, false, inline).toArray());
        assertEquals(Integer.MIN_VALUE, untouched.nextInt());

        assertArrayEquals(IntStream.zip(IntIterator.of(a), IntIterator.of(b), IntIterator.of(c), (x, y, z) -> x - y + z).toArray(),
                ParallelPrimitiveBuffer.parallelZip(IntIterator.of(a), IntIterator.of(b), IntIterator.of(c), (x, y, z) -> x - y + z, 3, false, inline)
                        .toArray());
        assertArrayEquals(IntStream.zip(IntIterator.of(a), IntIterator.of(b), -11, 22, (x, y) -> x - y).toArray(),
                ParallelPrimitiveBuffer.parallelZip(IntIterator.of(a), IntIterator.of(b), -11, 22, (x, y) -> x - y, 3, false, inline).toArray());
        assertArrayEquals(IntStream.zip(IntIterator.of(b), IntIterator.of(a), IntIterator.of(c), -11, 22, -33, (x, y, z) -> x + 2 * y - z).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(IntIterator.of(b), IntIterator.of(a), IntIterator.of(c), -11, 22, -33, (x, y, z) -> x + 2 * y - z, 3, false, inline)
                        .toArray());
        // A null source is an empty one.
        assertArrayEquals(new int[] { 22 - 500, 22 + 700, 22 - 10000 },
                ParallelPrimitiveBuffer.parallelZip((IntIterator) null, IntIterator.of(b), 22, -1, (x, y) -> x - y, 3, false, inline).toArray());

        final long[] la = { Long.MIN_VALUE, -1, 0, 1, Long.MAX_VALUE };
        final long[] lb = { 500, -700, 10000 };
        final long[] lc = { 9, -9, 3, 4 };

        final LongIterator longerLong = LongIterator.of(la);
        assertArrayEquals(LongStream.zip(LongIterator.of(la), LongIterator.of(lb), (x, y) -> x ^ y).toArray(),
                ParallelPrimitiveBuffer.parallelZip(longerLong, LongIterator.of(lb), (x, y) -> x ^ y, 3, false, inline).toArray());
        assertEquals(1L, longerLong.nextLong(), "the longer source must not be read past the last complete tuple");

        assertArrayEquals(LongStream.zip(LongIterator.of(la), LongIterator.of(lb), LongIterator.of(lc), (x, y, z) -> x - y + z).toArray(),
                ParallelPrimitiveBuffer.parallelZip(LongIterator.of(la), LongIterator.of(lb), LongIterator.of(lc), (x, y, z) -> x - y + z, 3, false, inline)
                        .toArray());
        assertArrayEquals(LongStream.zip(LongIterator.of(la), LongIterator.of(lb), -11L, 22L, (x, y) -> x - y).toArray(),
                ParallelPrimitiveBuffer.parallelZip(LongIterator.of(la), LongIterator.of(lb), -11L, 22L, (x, y) -> x - y, 3, false, inline).toArray());
        assertArrayEquals(LongStream.zip(LongIterator.of(lb), LongIterator.of(la), LongIterator.of(lc), -11L, 22L, -33L, (x, y, z) -> x + 2 * y - z).toArray(),
                ParallelPrimitiveBuffer
                        .parallelZip(LongIterator.of(lb), LongIterator.of(la), LongIterator.of(lc), -11L, 22L, -33L, (x, y, z) -> x + 2 * y - z, 3, false,
                                inline)
                        .toArray());
    }

    @Test
    public void testFloatZipWorkersOnInlineExecutorKeepRawBits() {
        final AsyncExecutor inline = inlineExecutor();
        final float nan = Float.intBitsToFloat(QUIET_NAN_WITH_PAYLOAD);
        final float[] a = { -0.0f, nan, Float.NEGATIVE_INFINITY, 1.5f, Float.MIN_VALUE };
        final float[] b = { 2f, 3f, 4f };
        final float[] c = { 0.25f, -8f, 16f, 32f };
        final float na = -11f;
        final float nb = nan;
        final float nc = -0.0f;

        final FloatIterator longer = FloatIterator.of(a);
        // (x, y) -> x returns the first source unchanged: -0.0f and the NaN payload must survive the long encoding.
        assertArrayEquals(new int[] { Float.floatToRawIntBits(-0.0f), QUIET_NAN_WITH_PAYLOAD, Float.floatToRawIntBits(Float.NEGATIVE_INFINITY) },
                rawBits(ParallelPrimitiveBuffer.parallelZip(longer, FloatIterator.of(b), (x, y) -> x, 3, false, inline).toArray()));
        assertEquals(1.5f, longer.nextFloat(), "the longer source must not be read past the last complete tuple");

        assertArrayEquals(rawBits(FloatStream.zip(FloatIterator.of(a), FloatIterator.of(b), FloatIterator.of(c), (x, y, z) -> x * y + z).toArray()),
                rawBits(ParallelPrimitiveBuffer
                        .parallelZip(FloatIterator.of(a), FloatIterator.of(b), FloatIterator.of(c), (x, y, z) -> x * y + z, 3, false, inline)
                        .toArray()));

        assertArrayEquals(rawBits(FloatStream.zip(FloatIterator.of(a), FloatIterator.of(b), na, nb, (x, y) -> y).toArray()),
                rawBits(ParallelPrimitiveBuffer.parallelZip(FloatIterator.of(a), FloatIterator.of(b), na, nb, (x, y) -> y, 3, false, inline).toArray()));

        assertArrayEquals(
                rawBits(FloatStream.zip(FloatIterator.of(b), FloatIterator.of(a), FloatIterator.of(c), na, nb, nc, (x, y, z) -> x == na ? z : x - z).toArray()),
                rawBits(ParallelPrimitiveBuffer.parallelZip(FloatIterator.of(b), FloatIterator.of(a), FloatIterator.of(c), na, nb, nc,
                        (x, y, z) -> x == na ? z : x - z, 3, false, inline).toArray()));
    }

    @Test
    public void testDoubleZipWorkersOnInlineExecutorKeepRawBits() {
        final AsyncExecutor inline = inlineExecutor();
        final double nan = Double.longBitsToDouble(QUIET_DOUBLE_NAN_WITH_PAYLOAD);
        final double[] a = { -0.0d, nan, Double.NEGATIVE_INFINITY, 1.5d, Double.MIN_VALUE };
        final double[] b = { 2d, 3d, 4d };
        final double[] c = { 0.25d, -8d, 16d, 32d };
        final double na = -11d;
        final double nb = nan;
        final double nc = -0.0d;

        final DoubleIterator longer = DoubleIterator.of(a);
        assertArrayEquals(new long[] { Double.doubleToRawLongBits(-0.0d), QUIET_DOUBLE_NAN_WITH_PAYLOAD, Double.doubleToRawLongBits(Double.NEGATIVE_INFINITY) },
                rawBits(ParallelPrimitiveBuffer.parallelZip(longer, DoubleIterator.of(b), (x, y) -> x, 3, false, inline).toArray()));
        assertEquals(1.5d, longer.nextDouble(), "the longer source must not be read past the last complete tuple");

        assertArrayEquals(rawBits(DoubleStream.zip(DoubleIterator.of(a), DoubleIterator.of(b), DoubleIterator.of(c), (x, y, z) -> x * y + z).toArray()),
                rawBits(ParallelPrimitiveBuffer
                        .parallelZip(DoubleIterator.of(a), DoubleIterator.of(b), DoubleIterator.of(c), (x, y, z) -> x * y + z, 3, false, inline)
                        .toArray()));

        assertArrayEquals(rawBits(DoubleStream.zip(DoubleIterator.of(a), DoubleIterator.of(b), na, nb, (x, y) -> y).toArray()),
                rawBits(ParallelPrimitiveBuffer.parallelZip(DoubleIterator.of(a), DoubleIterator.of(b), na, nb, (x, y) -> y, 3, false, inline).toArray()));

        assertArrayEquals(
                rawBits(DoubleStream.zip(DoubleIterator.of(b), DoubleIterator.of(a), DoubleIterator.of(c), na, nb, nc, (x, y, z) -> x == na ? z : x - z)
                        .toArray()),
                rawBits(ParallelPrimitiveBuffer.parallelZip(DoubleIterator.of(b), DoubleIterator.of(a), DoubleIterator.of(c), na, nb, nc,
                        (x, y, z) -> x == na ? z : x - z, 3, false, inline).toArray()));
    }

    /**
     * The padded three-source zip of the five element types the earlier pool test left out, on pool workers: every
     * tuple is zipped and delivered exactly once (the order is unspecified, so the results are compared sorted).
     */
    @Test
    @Timeout(60)
    public void testPaddedZipWorkersOnPoolWorkersDeliverEveryTupleOnce() {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        final AsyncExecutor executor = new AsyncExecutor(pool);
        final int n = 2000;

        try {
            final byte[] ba = new byte[n];
            final byte[] bb = new byte[n / 2];
            final byte[] bc = new byte[n + 7];
            final char[] ca = new char[n];
            final char[] cb = new char[n / 2];
            final char[] cc = new char[n + 7];
            final short[] sa = new short[n];
            final short[] sb = new short[n / 2];
            final short[] sc = new short[n + 7];
            final float[] fa = new float[n];
            final float[] fb = new float[n / 2];
            final float[] fc = new float[n + 7];
            final double[] da = new double[n];
            final double[] db = new double[n / 2];
            final double[] dc = new double[n + 7];

            for (int i = 0; i < n + 7; i++) {
                if (i < n) {
                    ba[i] = (byte) (i * 7);
                    ca[i] = (char) (i * 37);
                    sa[i] = (short) (i * 131);
                    fa[i] = i * 0.5f;
                    da[i] = i * 0.25d;
                }

                if (i < n / 2) {
                    bb[i] = (byte) (i * 3 + 1);
                    cb[i] = (char) (i * 11 + 1);
                    sb[i] = (short) (-i * 17);
                    fb[i] = -i;
                    db[i] = -i * 3d;
                }

                bc[i] = (byte) (i - 100);
                cc[i] = (char) (0xffff - i);
                sc[i] = (short) (i - 30000);
                fc[i] = i * 1000f;
                dc[i] = i * 1e9;
            }

            final byte[] expectedBytes = ByteStream
                    .zip(ByteIterator.of(ba), ByteIterator.of(bb), ByteIterator.of(bc), (byte) -1, (byte) -2, (byte) -3, (x, y, z) -> (byte) (x + y - z))
                    .toArray();
            final byte[] actualBytes = ParallelPrimitiveBuffer
                    .parallelZip(ByteIterator.of(ba), ByteIterator.of(bb), ByteIterator.of(bc), (byte) -1, (byte) -2, (byte) -3,
                            (x, y, z) -> (byte) (x + y - z), 3, false, executor)
                    .toArray();
            Arrays.sort(expectedBytes);
            Arrays.sort(actualBytes);
            assertArrayEquals(expectedBytes, actualBytes);

            final char[] expectedChars = CharStream
                    .zip(CharIterator.of(ca), CharIterator.of(cb), CharIterator.of(cc), '￿', '耀', 'c', (x, y, z) -> (char) (x + y - z))
                    .toArray();
            final char[] actualChars = ParallelPrimitiveBuffer
                    .parallelZip(CharIterator.of(ca), CharIterator.of(cb), CharIterator.of(cc), '￿', '耀', 'c', (x, y, z) -> (char) (x + y - z), 3, false,
                            executor)
                    .toArray();
            Arrays.sort(expectedChars);
            Arrays.sort(actualChars);
            assertArrayEquals(expectedChars, actualChars);

            final short[] expectedShorts = ShortStream
                    .zip(ShortIterator.of(sa), ShortIterator.of(sb), ShortIterator.of(sc), (short) -1, (short) -2, (short) -3, (x, y, z) -> (short) (x + y - z))
                    .toArray();
            final short[] actualShorts = ParallelPrimitiveBuffer
                    .parallelZip(ShortIterator.of(sa), ShortIterator.of(sb), ShortIterator.of(sc), (short) -1, (short) -2, (short) -3,
                            (x, y, z) -> (short) (x + y - z), 3, false, executor)
                    .toArray();
            Arrays.sort(expectedShorts);
            Arrays.sort(actualShorts);
            assertArrayEquals(expectedShorts, actualShorts);

            final float[] expectedFloats = FloatStream
                    .zip(FloatIterator.of(fa), FloatIterator.of(fb), FloatIterator.of(fc), -1f, -2f, -3f, (x, y, z) -> x + y - z)
                    .toArray();
            final float[] actualFloats = ParallelPrimitiveBuffer
                    .parallelZip(FloatIterator.of(fa), FloatIterator.of(fb), FloatIterator.of(fc), -1f, -2f, -3f, (x, y, z) -> x + y - z, 3, false, executor)
                    .toArray();
            Arrays.sort(expectedFloats);
            Arrays.sort(actualFloats);
            assertArrayEquals(rawBits(expectedFloats), rawBits(actualFloats));

            final double[] expectedDoubles = DoubleStream
                    .zip(DoubleIterator.of(da), DoubleIterator.of(db), DoubleIterator.of(dc), -1d, -2d, -3d, (x, y, z) -> x + y - z)
                    .toArray();
            final double[] actualDoubles = ParallelPrimitiveBuffer
                    .parallelZip(DoubleIterator.of(da), DoubleIterator.of(db), DoubleIterator.of(dc), -1d, -2d, -3d, (x, y, z) -> x + y - z, 3, false, executor)
                    .toArray();
            Arrays.sort(expectedDoubles);
            Arrays.sort(actualDoubles);
            assertArrayEquals(rawBits(expectedDoubles), rawBits(actualDoubles));
        } finally {
            pool.shutdownNow();
        }
    }

    /** A zip function that fails stops the zip: the failure reaches the consumer and no further tuple is pulled. */
    @Test
    public void testZipFunctionFailureOnInlineExecutorStopsPullingTuples() {
        final AtomicInteger pulled = new AtomicInteger();
        final IntIterator counting = new IntIterator() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                return next < 100;
            }

            @Override
            public int nextInt() {
                pulled.incrementAndGet();
                return next++;
            }
        };

        final IntStream zipped = ParallelPrimitiveBuffer.parallelZip(counting, IntIterator.of(new int[100]), (x, y) -> {
            if (x == 3) {
                throw new IllegalStateException("zip failed at 3");
            }

            return x + y;
        }, 3, false, inlineExecutor());
        final IntIterator iter = zipped.iteratorEx();

        assertEquals(0, iter.nextInt());
        assertEquals(1, iter.nextInt());
        assertEquals(2, iter.nextInt());
        assertEquals("zip failed at 3", assertThrows(IllegalStateException.class, iter::hasNext).getMessage());
        assertEquals(4, pulled.get(), "no tuple is pulled after the failing one");
        // The failure was reported once; the ring is closed and empty afterwards.
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextInt);
        assertEquals(4, pulled.get());
        zipped.close();
    }

    /** The concat factories read nothing before the first traversal, skip {@code null} and empty iterators, and leave the caller's list alone. */
    @Test
    public void testConcatFactoriesAreLazyAndTreatNullAsEmpty() {
        final AsyncExecutor inline = inlineExecutor();

        assertEquals(0, ParallelPrimitiveBuffer.concatInt(null, false, inline).count());
        assertEquals(0, ParallelPrimitiveBuffer.concatDouble(new ArrayList<>(), false, inline).count());

        final AtomicInteger calls = new AtomicInteger();
        final IntIterator counting = new IntIterator() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                calls.incrementAndGet();
                return next < 3;
            }

            @Override
            public int nextInt() {
                calls.incrementAndGet();
                return next++;
            }
        };

        final List<IntIterator> sources = new ArrayList<>();
        sources.add(null);
        sources.add(counting);
        sources.add(IntIterator.EMPTY);
        sources.add(IntIteratorEx.EMPTY);

        final IntStream concatenated = ParallelPrimitiveBuffer.concatInt(sources, false, inline);
        assertEquals(0, calls.get(), "creating the stream must not read a source");
        assertArrayEquals(new int[] { 0, 1, 2 }, concatenated.toArray());
        assertEquals(4, sources.size(), "the caller's list is not modified");
        assertTrue(calls.get() > 0);

        final double nan = Double.longBitsToDouble(QUIET_DOUBLE_NAN_WITH_PAYLOAD);
        final List<DoubleIterator> doubles = new ArrayList<>();
        doubles.add(DoubleIterator.of(-0.0d, nan));
        doubles.add(null);
        doubles.add(DoubleIterator.of(Double.MAX_VALUE));
        assertArrayEquals(new long[] { Double.doubleToRawLongBits(-0.0d), QUIET_DOUBLE_NAN_WITH_PAYLOAD, Double.doubleToRawLongBits(Double.MAX_VALUE) },
                rawBits(ParallelPrimitiveBuffer.concatDouble(doubles, false, inline).toArray()));
    }

    /**
     * {@code hasNext()} waits interruptibly, but only when there is something to wait for. Once every worker has finished,
     * a consumer whose interrupt flag is set drains the published values and sees a normal end; the flag stays set.
     */
    @Test
    @Timeout(60)
    public void testInterruptedConsumerDrainsFinishedRingWithoutFailure() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            final Class<?> ringClass = Class.forName(ParallelPrimitiveBuffer.class.getName() + "$PrimitiveRing");
            final Constructor<?> constructor = ringClass.getDeclaredConstructor(List.class, boolean.class, AsyncExecutor.class);
            constructor.setAccessible(true);

            final List<LongIterator> sources = new ArrayList<>();
            sources.add(LongIterator.of(1, 2, 3, 4, 5));
            sources.add(LongIterator.of(6, 7, 8, 9, 10));

            final LongIteratorEx ring = (LongIteratorEx) constructor.newInstance(sources, false, new AsyncExecutor(pool));
            assertTrue(ring.hasNext()); // starts the workers and caches the first value

            final Field remainingField = ringClass.getDeclaredField("remaining");
            remainingField.setAccessible(true);
            final AtomicInteger remaining = (AtomicInteger) remainingField.get(ring);
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);

            // The ring holds 128 values for two workers, so both workers finish without waiting for the consumer.
            while (remaining.get() > 0) {
                assertTrue(System.nanoTime() < deadline, "the workers did not finish");
                Thread.yield();
            }

            Thread.currentThread().interrupt();

            try {
                long sum = 0;
                int count = 0;

                while (ring.hasNext()) {
                    sum += ring.nextLong();
                    count++;
                }

                assertEquals(10, count);
                assertEquals(55, sum);
                assertFalse(ring.hasNext());
                assertThrows(NoSuchElementException.class, ring::nextLong);
                assertTrue(Thread.currentThread().isInterrupted(), "the ring must not consume the consumer's interrupt");
            } finally {
                Thread.interrupted(); // do not leak the flag into the test runner
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
