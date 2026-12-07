package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for the deep review of 2026-12-04, group G36 (ArrayFloatStream).
 */
public class DeepReview20261204G36Test extends TestBase {

    /** An empty iterator-backed stream: the reference appendIfEmpty(..) implementation. */
    private static FloatStream emptyIteratorStream() {
        return new IteratorFloatStream(new FloatIteratorEx() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public float nextFloat() {
                throw new NoSuchElementException();
            }
        }, false, null);
    }

    private static float[] oneTo(final int n) {
        final float[] a = new float[n];

        for (int i = 0; i < n; i++) {
            a[i] = i + 1;
        }

        return a;
    }

    /** 1..14 through a map(..) that fails once, on {@code failAt}: a supplied stream that is not failure-atomic. */
    private static Supplier<FloatStream> failingOnce(final float failAt) {
        final AtomicBoolean thrown = new AtomicBoolean();

        return () -> FloatStream.of(oneTo(14)).map(x -> {
            if (x == failAt && !thrown.getAndSet(true)) {
                throw new IllegalStateException("once " + x);
            }

            return x;
        });
    }

    /** Reads the stream element by element; a failed call is recorded as "EX" and the same iterator is used again. */
    private static List<Object> drainRetrying(final FloatStream s) {
        final FloatIteratorEx iter = s.iteratorEx();
        final List<Object> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                out.add(iter.nextFloat());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G36-1: appendIfEmpty(Supplier) on an empty array-backed stream: resumable skip of the supplied stream, so a step(n)
    // gap that fails inside the supplied stream is finished by the retried call (as IteratorFloatStream does)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_g36_1_appendIfEmptyStepFinishesTheGapAfterAFailure() {
        for (final float failAt : new float[] { 2, 3, 4, 6, 7 }) {
            final List<Object> plain = drainRetrying(failingOnce(failAt).get().step(4));
            final List<Object> arrayBacked = drainRetrying(FloatStream.empty().appendIfEmpty(failingOnce(failAt)).step(4));
            final List<Object> iteratorBacked = drainRetrying(emptyIteratorStream().appendIfEmpty(failingOnce(failAt)).step(4));

            assertEquals(plain, iteratorBacked, "failAt=" + failAt);
            assertEquals(plain, arrayBacked, "failAt=" + failAt);
        }

        // r175: [1.0, EX, 4.0, 8.0, 12.0] - the rest of the gap was dropped and the stride shifted
        assertEquals(List.of(1f, "EX", 6f, 10f, 14f), drainRetrying(FloatStream.empty().appendIfEmpty(failingOnce(3)).step(4)));
        assertEquals(List.of(1f, 5f, "EX", 10f, 14f), drainRetrying(FloatStream.empty().appendIfEmpty(failingOnce(6)).step(4)));
    }

    @Test
    public void test_g36_1_appendIfEmptyStepWithoutFailure() {
        assertArrayEquals(new float[] { 1, 5, 9, 13 }, FloatStream.empty().appendIfEmpty(() -> FloatStream.of(oneTo(14)).map(x -> x)).step(4).toArray());
        assertArrayEquals(new float[] { 1, 5, 9, 13 }, FloatStream.empty().appendIfEmpty(() -> FloatStream.of(oneTo(14))).step(4).toArray());

        // gaps longer than SCAN_CLOSED_CHECK_INTERVAL are skipped in parts
        assertArrayEquals(new float[] { 1, 2001, 4001 }, FloatStream.empty().appendIfEmpty(() -> FloatStream.of(oneTo(5000)).map(x -> x)).step(2000).toArray());
        assertArrayEquals(new float[] { 1, 2001, 4001 }, FloatStream.empty().appendIfEmpty(() -> FloatStream.of(oneTo(5000))).step(2000).toArray());

        // a supplied stream with an advance(n) of its own (asFloatStream()) and an empty or null one
        assertArrayEquals(new float[] { 0, 3, 6, 9 }, FloatStream.empty().appendIfEmpty(() -> IntStream.range(0, 11).asFloatStream()).step(3).toArray());
        assertArrayEquals(new float[0], FloatStream.empty().appendIfEmpty(FloatStream::empty).step(3).toArray());
        assertArrayEquals(new float[0], FloatStream.empty().appendIfEmpty(() -> null).step(3).toArray());

        // a non-empty stream ignores the supplier
        assertArrayEquals(new float[] { 7, 9 }, FloatStream.of(7f, 8f, 9f).appendIfEmpty(() -> FloatStream.of(1f, 2f, 3f)).step(2).toArray());
    }

    @Test
    public void test_g36_1_appendIfEmptyAdvanceResumablyDirectly() {
        final FloatStream s = FloatStream.empty().appendIfEmpty(() -> FloatStream.of(oneTo(10)).map(x -> x - 1));
        final FloatIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(iter));

        iter.advanceResumably(0, left);
        iter.advanceResumably(-3, left);
        assertEquals(0f, iter.nextFloat()); // nothing skipped by n <= 0

        iter.advanceResumably(3, left);
        assertEquals(4f, iter.nextFloat());

        iter.advanceResumably(100, left);
        assertFalse(iter.hasNext());
    }

    @Test
    public void test_g36_1_appendIfEmptyAdvanceResumablyFailingSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final FloatStream s = FloatStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier");
        });
        final FloatIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertEquals(5L, left[0]); // nothing was skipped

        // the failure is cached: the supplier runs at most once
        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(1, calls.get());
    }

    @Test
    public void test_g36_1_appendIfEmptyAdvanceResumablyAfterClose() {
        final AtomicInteger calls = new AtomicInteger();
        final FloatStream s = FloatStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return FloatStream.of(oneTo(10));
        });
        final FloatIteratorEx iter = s.iteratorEx();

        assertEquals(1f, iter.nextFloat());

        s.close();

        final long[] left = { -1 };
        iter.advanceResumably(3, left); // a no-op after close()
        assertFalse(iter.hasNext());
        assertEquals(1, calls.get());

        // closed before the supplier ran: it never runs
        final FloatStream s2 = FloatStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return FloatStream.of(oneTo(10));
        });
        final FloatIteratorEx iter2 = s2.iteratorEx();
        s2.close();
        iter2.advanceResumably(3, left);
        assertFalse(iter2.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void test_g36_1_appendIfEmptyStepClosesTheSuppliedStream() {
        final AtomicInteger closed = new AtomicInteger();
        final FloatStream s = FloatStream.empty().appendIfEmpty(() -> FloatStream.of(oneTo(20)).map(x -> x).onClose(closed::incrementAndGet)).step(5);

        assertArrayEquals(new float[] { 1, 6, 11, 16 }, s.toArray());
        assertEquals(1, closed.get());
    }

    @Test
    public void test_g36_1_appendIfEmptyOnNonEmptyStreamReturnsThis() {
        final FloatStream s = FloatStream.of(1f, 2f, 3f);
        assertSame(s, s.appendIfEmpty(() -> FloatStream.of(4f)));
        assertEquals(3, s.count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G36-2: step(n).toArray() and asDoubleStream().toArray() copy on locals (as G23 in ArrayIntStream)
    // ---------------------------------------------------------------------------------------------------------------

    private static float[] sample(final int size) {
        final float[] a = new float[size];

        for (int i = 0; i < size; i++) {
            a[i] = i * 1.37f - 50f;
        }

        a[size / 2] = Float.NaN;
        a[size / 3] = -0.0f;

        return a;
    }

    private static float[] expectedStep(final float[] a, final int from, final int to, final long step, final int skip) {
        final List<Float> out = new ArrayList<>();

        for (long i = from; i < to; i = step >= to - i ? to : i + step) {
            out.add(a[(int) i]);
        }

        final int start = Math.min(skip, out.size());
        final float[] ret = new float[out.size() - start];

        for (int i = start; i < out.size(); i++) {
            ret[i - start] = out.get(i);
        }

        return ret;
    }

    // step(n).toArray() copies on locals now: every step over every range, also after an advance of the step iterator and
    // for steps beyond the int range.
    @Test
    public void test_g36_2_stepToArrayOverRangesAndAfterAdvance() {
        final float[] a = sample(100);

        for (int from = 0; from <= 100; from += 7) {
            for (int to = from; to <= 100; to += 11) {
                for (final long step : new long[] { 2, 3, 7, 50, 99, 100, 101, Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, Long.MAX_VALUE }) {
                    for (final int skip : new int[] { 0, 1, 2, 30 }) {
                        final float[] expected = expectedStep(a, from, to, step, skip);
                        final String msg = "from=" + from + " to=" + to + " step=" + step + " skip=" + skip;

                        assertArrayEquals(expected, FloatStream.of(a, from, to).step(step).skip(skip).toArray(), msg);
                        assertEquals(expected.length, FloatStream.of(a, from, to).step(step).skip(skip).toFloatList().size(), msg);
                        assertEquals(expected.length, FloatStream.of(a, from, to).step(step).skip(skip).count(), msg);
                    }
                }
            }
        }
    }

    // The step iterator's toArray() after a partial traversal (next and advance): the rest of the strided range, then nothing.
    @Test
    public void test_g36_2_stepIteratorToArrayAfterNext() {
        final float[] a = sample(100);

        for (final long step : new long[] { 2, 3, 7, 33, 97, 98, Integer.MAX_VALUE, Long.MAX_VALUE }) {
            for (final int consumed : new int[] { 0, 1, 2, 3 }) {
                final float[] all = expectedStep(a, 1, 99, step, 0);
                final FloatIteratorEx it = FloatStream.of(a, 1, 99).step(step).iteratorEx();
                int k = 0;

                for (int i = 0; i < consumed && it.hasNext(); i++) {
                    if (i % 2 == 0) {
                        assertEquals(all[k], it.nextFloat());
                    } else {
                        it.advance(1);
                    }

                    k++;
                }

                final float[] rest = new float[all.length - k];
                System.arraycopy(all, k, rest, 0, rest.length);

                assertArrayEquals(rest, it.toArray(), "step=" + step + " consumed=" + consumed);
                assertFalse(it.hasNext());
                assertEquals(0, it.toArray().length);
                assertEquals(0, it.count());
            }
        }
    }

    // asDoubleStream().toArray() copies on locals now: same values (NaN and -0.0 included) for a sub-range, for the empty
    // range and after an advance of the widening iterator (skip on the widened stream).
    @Test
    public void test_g36_2_asDoubleStreamToArrayOverRangesAndAfterAdvance() {
        final float[] a = sample(1000);

        for (final int[] range : new int[][] { { 0, 0 }, { 0, 1 }, { 3, 3 }, { 0, 1000 }, { 17, 983 }, { 999, 1000 } }) {
            final int from = range[0];
            final int to = range[1];

            for (final int skip : new int[] { 0, 1, 5, 2000 }) {
                final int start = Math.min(to, from + skip);
                final int len = to - start;
                final double[] expected = new double[len];

                for (int i = 0; i < len; i++) {
                    expected[i] = a[start + i];
                }

                assertArrayEquals(expected, FloatStream.of(a, from, to).asDoubleStream().skip(skip).toArray());
                assertEquals(len, FloatStream.of(a, from, to).asDoubleStream().skip(skip).toDoubleList().size());
            }
        }

        final double[] widened = FloatStream.of(-0.0f, Float.NaN, Float.MAX_VALUE, Float.MIN_VALUE).asDoubleStream().toArray();
        assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(widened[0]));
        assertArrayEquals(new double[] { -0.0d, Double.NaN, Float.MAX_VALUE, Float.MIN_VALUE }, widened);
    }

    // The widening iterator's toArray() after a partial traversal: the rest of the range, then nothing (the cursor is at the
    // end after the copy).
    @Test
    public void test_g36_2_asDoubleStreamIteratorToArrayAfterNext() {
        final float[] a = sample(20);

        final DoubleIteratorEx doubles = FloatStream.of(a, 2, 18).asDoubleStream().iteratorEx();
        assertEquals(a[2], doubles.nextDouble());
        doubles.advance(3);
        assertEquals(a[6], doubles.nextDouble());

        final double[] expected = new double[11];

        for (int i = 0; i < 11; i++) {
            expected[i] = a[7 + i];
        }

        assertArrayEquals(expected, doubles.toArray());
        assertFalse(doubles.hasNext());
        assertEquals(0, doubles.toArray().length);
        assertEquals(0, doubles.count());
    }
}
