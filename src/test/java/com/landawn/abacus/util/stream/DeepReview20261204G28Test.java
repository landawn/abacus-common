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
import com.landawn.abacus.util.LongList;

/**
 * Tests for the deep review of 2026-12-04, group G28 (ArrayLongStream).
 */
public class DeepReview20261204G28Test extends TestBase {

    /** An empty iterator-backed stream: the reference appendIfEmpty(..) implementation. */
    private static LongStream emptyIteratorStream() {
        return new IteratorLongStream(new LongIteratorEx() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public long nextLong() {
                throw new NoSuchElementException();
            }
        }, false, null);
    }

    /** 1..14 through a map(..) that fails once, on {@code failAt}: a supplied stream that is not failure-atomic. */
    private static Supplier<LongStream> failingOnce(final long failAt) {
        final AtomicBoolean thrown = new AtomicBoolean();

        return () -> LongStream.range(1, 15).map(x -> {
            if (x == failAt && !thrown.getAndSet(true)) {
                throw new IllegalStateException("once " + x);
            }

            return x;
        });
    }

    /** Reads the stream element by element; a failed call is recorded as "EX" and the same iterator is used again. */
    private static List<Object> drainRetrying(final LongStream s) {
        final LongIteratorEx iter = s.iteratorEx();
        final List<Object> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                out.add(iter.nextLong());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        return out;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G28-1: ArrayLongStream.appendIfEmpty(Supplier) on an empty stream: resumable skip of the supplied stream, so a
    // step(n) gap that fails inside the supplied stream is finished by the retried call (as IteratorLongStream does)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void test_g28_1_appendIfEmptyStepFinishesTheGapAfterAFailure() {
        for (final long failAt : new long[] { 2, 3, 4, 6, 7 }) {
            final List<Object> plain = drainRetrying(failingOnce(failAt).get().step(4));
            final List<Object> arrayBacked = drainRetrying(LongStream.empty().appendIfEmpty(failingOnce(failAt)).step(4));
            final List<Object> iteratorBacked = drainRetrying(emptyIteratorStream().appendIfEmpty(failingOnce(failAt)).step(4));

            assertEquals(plain, iteratorBacked, "failAt=" + failAt);
            assertEquals(plain, arrayBacked, "failAt=" + failAt);
        }

        // r175: [1, EX, 4, 8, 12] - the rest of the gap was dropped and the stride shifted
        assertEquals(List.of(1L, "EX", 6L, 10L, 14L), drainRetrying(LongStream.empty().appendIfEmpty(failingOnce(3)).step(4)));
        assertEquals(List.of(1L, 5L, "EX", 10L, 14L), drainRetrying(LongStream.empty().appendIfEmpty(failingOnce(6)).step(4)));
    }

    @Test
    public void test_g28_1_appendIfEmptyStepWithoutFailure() {
        assertArrayEquals(new long[] { 1, 5, 9, 13 }, LongStream.empty().appendIfEmpty(() -> LongStream.range(1, 15).map(x -> x)).step(4).toArray());
        assertArrayEquals(new long[] { 1, 5, 9, 13 }, LongStream.empty().appendIfEmpty(() -> LongStream.range(1, 15)).step(4).toArray());
        assertArrayEquals(new long[] { 1, 5, 9, 13 },
                LongStream.empty().appendIfEmpty(() -> LongStream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14)).step(4).toArray());

        // gaps longer than SCAN_CLOSED_CHECK_INTERVAL are skipped in parts
        assertArrayEquals(new long[] { 0, 2000, 4000 }, LongStream.empty().appendIfEmpty(() -> LongStream.range(0, 5000).map(x -> x)).step(2000).toArray());
        assertArrayEquals(new long[] { 0, 2000, 4000 }, LongStream.empty().appendIfEmpty(() -> LongStream.range(0, 5000)).step(2000).toArray());

        // a supplied stream with an advance(n) of its own (asLongStream()) and an empty or null one
        assertArrayEquals(new long[] { 0, 3, 6, 9 }, LongStream.empty().appendIfEmpty(() -> IntStream.range(0, 11).asLongStream()).step(3).toArray());
        assertArrayEquals(new long[0], LongStream.empty().appendIfEmpty(LongStream::empty).step(3).toArray());
        assertArrayEquals(new long[0], LongStream.empty().appendIfEmpty(() -> null).step(3).toArray());

        // a non-empty stream ignores the supplier
        assertArrayEquals(new long[] { 7, 9 }, LongStream.of(7, 8, 9).appendIfEmpty(() -> LongStream.of(1, 2, 3)).step(2).toArray());
    }

    @Test
    public void test_g28_1_appendIfEmptyAdvanceResumablyDirectly() {
        final LongStream s = LongStream.empty().appendIfEmpty(() -> LongStream.range(0, 10).map(x -> x));
        final LongIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(iter));

        iter.advanceResumably(0, left);
        iter.advanceResumably(-3, left);
        assertEquals(0L, iter.nextLong()); // nothing skipped by n <= 0

        iter.advanceResumably(3, left);
        assertEquals(4L, iter.nextLong());

        iter.advanceResumably(100, left);
        assertFalse(iter.hasNext());
    }

    @Test
    public void test_g28_1_appendIfEmptyAdvanceResumablyFailingSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final LongStream s = LongStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier");
        });
        final LongIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertEquals(5L, left[0]); // nothing was skipped

        // the failure is cached: the supplier runs at most once
        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(1, calls.get());
    }

    @Test
    public void test_g28_1_appendIfEmptyAdvanceResumablyAfterClose() {
        final AtomicInteger calls = new AtomicInteger();
        final LongStream s = LongStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return LongStream.range(0, 10);
        });
        final LongIteratorEx iter = s.iteratorEx();

        assertEquals(0L, iter.nextLong());

        s.close();

        final long[] left = { -1 };
        iter.advanceResumably(3, left); // a no-op after close()
        assertFalse(iter.hasNext());
        assertEquals(1, calls.get());

        // closed before the supplier ran: it never runs
        final LongStream s2 = LongStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return LongStream.range(0, 10);
        });
        final LongIteratorEx iter2 = s2.iteratorEx();
        s2.close();
        iter2.advanceResumably(3, left);
        assertFalse(iter2.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void test_g28_1_appendIfEmptyStepClosesTheSuppliedStream() {
        final AtomicInteger closed = new AtomicInteger();
        final LongStream s = LongStream.empty().appendIfEmpty(() -> LongStream.range(0, 20).map(x -> x).onClose(closed::incrementAndGet)).step(5);

        assertArrayEquals(new long[] { 0, 5, 10, 15 }, s.toArray());
        assertEquals(1, closed.get());
    }

    @Test
    public void test_g28_1_appendIfEmptyOnNonEmptyStreamReturnsThis() {
        final LongStream s = LongStream.of(1, 2, 3);
        assertSame(s, s.appendIfEmpty(() -> LongStream.of(4)));
        assertEquals(3, s.count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G28-2: step(n) and asFloatStream()/asDoubleStream() toArray() copy on locals (as G23 in ArrayIntStream)
    // ---------------------------------------------------------------------------------------------------------------

    private static long[] sample(final int size) {
        final long[] a = new long[size];

        for (int i = 0; i < size; i++) {
            a[i] = i * 3_000_000_037L - 1_000_000_000_000L;
        }

        return a;
    }

    // asFloatStream()/asDoubleStream().toArray() copy on locals now: same values for a sub-range, for the empty range and
    // after an advance of the widening iterator (skip on the widened stream).
    @Test
    public void testWideningToArrayOverRangesAndAfterAdvance() {
        final long[] a = sample(1000);

        for (final int[] range : new int[][] { { 0, 0 }, { 0, 1 }, { 3, 3 }, { 0, 1000 }, { 17, 983 }, { 999, 1000 } }) {
            final int from = range[0];
            final int to = range[1];

            for (final int skip : new int[] { 0, 1, 5, 2000 }) {
                final int start = Math.min(to, from + skip);
                final int len = to - start;
                final float[] expectedFloat = new float[len];
                final double[] expectedDouble = new double[len];

                for (int i = 0; i < len; i++) {
                    expectedFloat[i] = a[start + i];
                    expectedDouble[i] = a[start + i];
                }

                assertArrayEquals(expectedFloat, LongStream.of(a, from, to).asFloatStream().skip(skip).toArray());
                assertArrayEquals(expectedDouble, LongStream.of(a, from, to).asDoubleStream().skip(skip).toArray());
                assertEquals(len, LongStream.of(a, from, to).asFloatStream().skip(skip).toFloatList().size());
                assertEquals(len, LongStream.of(a, from, to).asDoubleStream().skip(skip).toDoubleList().size());
            }
        }

        assertArrayEquals(new float[] { Long.MIN_VALUE, -1, 0, 16777217L, Long.MAX_VALUE },
                LongStream.of(Long.MIN_VALUE, -1, 0, 16777217L, Long.MAX_VALUE).asFloatStream().toArray());
        assertArrayEquals(new double[] { Long.MIN_VALUE, -1, 0, (1L << 53) + 1, Long.MAX_VALUE },
                LongStream.of(Long.MIN_VALUE, -1, 0, (1L << 53) + 1, Long.MAX_VALUE).asDoubleStream().toArray());
    }

    // The widening iterators' toArray() after a partial traversal: the rest of the range, then nothing (the cursor is at the
    // end after the copy).
    @Test
    public void testWideningIteratorToArrayAfterNext() {
        final long[] a = sample(20);

        final FloatIteratorEx floats = LongStream.of(a, 2, 18).asFloatStream().iteratorEx();
        assertEquals(a[2], floats.nextFloat());
        floats.advance(3);
        assertEquals(a[6], floats.nextFloat());

        final float[] expectedFloat = new float[11];

        for (int i = 0; i < 11; i++) {
            expectedFloat[i] = a[7 + i];
        }

        assertArrayEquals(expectedFloat, floats.toArray());
        assertFalse(floats.hasNext());
        assertEquals(0, floats.toArray().length);
        assertEquals(0, floats.count());

        final DoubleIteratorEx doubles = LongStream.of(a, 2, 18).asDoubleStream().iteratorEx();
        assertEquals(a[2], doubles.nextDouble());
        doubles.advance(3);
        assertEquals(a[6], doubles.nextDouble());

        final double[] expectedDouble = new double[11];

        for (int i = 0; i < 11; i++) {
            expectedDouble[i] = a[7 + i];
        }

        assertArrayEquals(expectedDouble, doubles.toArray());
        assertFalse(doubles.hasNext());
        assertEquals(0, doubles.toArray().length);
        assertEquals(0, doubles.count());
    }

    // step(n).toArray() copies on locals now: every step over every range, also after an advance of the step iterator and
    // for steps beyond the int range.
    @Test
    public void testStepToArrayOverRangesAndAfterAdvance() {
        final long[] a = sample(100);

        for (int from = 0; from <= 100; from += 7) {
            for (int to = from; to <= 100; to += 11) {
                for (final long step : new long[] { 2, 3, 7, 50, 99, 100, 101, Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, Long.MAX_VALUE }) {
                    for (final int skip : new int[] { 0, 1, 2, 30 }) {
                        final long[] expected = expectedStep(a, from, to, step, skip);

                        assertArrayEquals(expected, LongStream.of(a, from, to).step(step).skip(skip).toArray(),
                                "from=" + from + " to=" + to + " step=" + step + " skip=" + skip);
                        assertEquals(expected.length, LongStream.of(a, from, to).step(step).skip(skip).toLongList().size());
                        assertEquals(expected.length, LongStream.of(a, from, to).step(step).skip(skip).count());
                    }
                }
            }
        }
    }

    // The step iterator's toArray() after a partial traversal (next and advance): the rest of the strided range, then nothing.
    @Test
    public void testStepIteratorToArrayAfterNext() {
        final long[] a = sample(100);

        for (final long step : new long[] { 2, 3, 7, 33, 97, 98, Integer.MAX_VALUE, Long.MAX_VALUE }) {
            for (final int consumed : new int[] { 0, 1, 2, 3 }) {
                final long[] all = expectedStep(a, 1, 99, step, 0);
                final LongIteratorEx it = LongStream.of(a, 1, 99).step(step).iteratorEx();
                int k = 0;

                for (int i = 0; i < consumed && it.hasNext(); i++) {
                    if (i % 2 == 0) {
                        assertEquals(all[k], it.nextLong());
                    } else {
                        it.advance(1);
                    }

                    k++;
                }

                final long[] rest = new long[all.length - k];
                System.arraycopy(all, k, rest, 0, rest.length);

                assertArrayEquals(rest, it.toArray(), "step=" + step + " consumed=" + consumed);
                assertFalse(it.hasNext());
                assertEquals(0, it.toArray().length);
                assertEquals(0, it.count());
            }
        }
    }

    private static long[] expectedStep(final long[] a, final int from, final int to, final long step, final int skip) {
        final LongList list = new LongList();

        for (long i = from; i < to; i += step) {
            list.add(a[(int) i]);

            if (step >= to - i) {
                break;
            }
        }

        final int s = Math.min(skip, list.size());
        return list.copy(s, list.size()).toArray();
    }
}
