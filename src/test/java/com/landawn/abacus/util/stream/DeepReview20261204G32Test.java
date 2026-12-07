package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.u.OptionalDouble;

/**
 * Deep review 2026-12-04, group G32 (ArrayDoubleStream): step(n).toArray() copying on locals; appendIfEmpty(Supplier) on an
 * empty stream skipping through the supplied stream's resumable skip (a retried step(n) resumes an interrupted gap). The
 * other tests pin what the review verified: the array-backed stages give, element for element, what the same stages give
 * on an iterator-backed stream (including NaN, -0.0 and the sorted shortcuts of distinct/min/max/kthLargest/top), also
 * when the iterator is driven by a mix of hasNext()/nextDouble()/advance(n) before a bulk terminal, and the statements
 * corrected in the Javadoc of cycled(..) and appendIfEmpty(..).
 */
public class DeepReview20261204G32Test extends TestBase {

    private static final double[] SPECIALS = { Double.NaN, -0.0, 0.0, 1.0, -1.0, 2.0, 3.0, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
            Double.longBitsToDouble(0x7ff8000000000123L), 1.5, -2.5, Double.MAX_VALUE, -Double.MAX_VALUE, Double.MIN_VALUE };

    private static double[] randomArray(final Random rnd, final int len) {
        final double[] a = new double[len];

        for (int i = 0; i < len; i++) {
            a[i] = rnd.nextInt(3) == 0 ? SPECIALS[rnd.nextInt(SPECIALS.length)] : rnd.nextInt(6);
        }

        return a;
    }

    private static DoubleStream arrayStream(final double[] a, final int from, final int to, final boolean sorted) {
        return new ArrayDoubleStream(a.clone(), from, to, sorted, null);
    }

    // An iterator-backed stream over the same range: a plain DoubleIterator, so no array shortcut applies.
    private static DoubleStream iteratorStream(final double[] a, final int from, final int to, final boolean sorted) {
        final double[] copy = a.clone();

        return new IteratorDoubleStream(new DoubleIterator() {
            private int cursor = from;

            @Override
            public boolean hasNext() {
                return cursor < to;
            }

            @Override
            public double nextDouble() {
                if (cursor >= to) {
                    throw new NoSuchElementException();
                }

                return copy[cursor++];
            }
        }, sorted, null);
    }

    // doubleToLongBits, not the raw bits: which NaN payload a computed result (min, max, a selection) carries is not
    // specified (the Math.min/max intrinsics may return the canonical NaN), so all NaNs compare equal here; -0.0 and 0.0
    // still differ.
    private static String bits(final double... a) {
        final StringBuilder sb = new StringBuilder("[");

        for (final double d : a) {
            sb.append(Long.toHexString(Double.doubleToLongBits(d))).append(',');
        }

        return sb.append(']').toString();
    }

    private static String bits(final OptionalDouble o) {
        return o.isPresent() ? bits(o.get()) : "empty";
    }

    private static String result(final Function<DoubleStream, Object> f, final DoubleStream s) {
        try {
            final Object r = f.apply(s);
            return r instanceof double[] ? bits((double[]) r) : String.valueOf(r);
        } catch (final RuntimeException e) {
            return e.getClass().getName();
        }
    }

    // Drives an iterator with a seeded mix of hasNext()/nextDouble()/advance(n), then a bulk toArray() or count().
    private static String walk(final DoubleIteratorEx iter, final long seed) {
        final Random r = new Random(seed);
        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < 10; i++) {
            final int op = r.nextInt(4);

            if (op == 0) {
                sb.append('h').append(iter.hasNext()).append(' ');
            } else if (op == 1) {
                try {
                    sb.append('n').append(bits(iter.nextDouble())).append(' ');
                } catch (final NoSuchElementException e) {
                    sb.append("nNSEE ");
                }
            } else {
                final long n = r.nextInt(6) == 0 ? Long.MAX_VALUE : r.nextInt(5);
                iter.advance(n);
                sb.append('a').append(n).append(' ');
            }
        }

        return r.nextBoolean() ? sb.append("toArray").append(bits(iter.toArray())).toString() : sb.append("count").append(iter.count()).toString();
    }

    private static final List<Function<DoubleStream, DoubleStream>> STAGES = List.of( //
            s -> s.filter(d -> !(d > 2)), //
            s -> s.takeWhile(d -> !(d > 3)), //
            s -> s.dropWhile(d -> d < 2), //
            s -> s.step(2), //
            s -> s.step(3), //
            s -> s.step(Long.MAX_VALUE), //
            DoubleStream::distinct, //
            s -> s.limit(2), //
            s -> s.skip(2), //
            s -> s.cycled(3), //
            s -> s.cycled(3).step(2), //
            s -> s.cycled().limit(11), //
            s -> s.dropWhile(d -> d < 2).step(2), //
            s -> s.top(2).sorted(), //
            s -> s.top(3, Comparators.naturalOrder()).sorted(), //
            s -> s.top(3, Comparator.naturalOrder()).sorted(), //
            s -> s.top(2, Comparator.reverseOrder()).sorted(), //
            s -> s.appendIfEmpty(() -> DoubleStream.of(7.0, 8.0)), //
            s -> s.flatMapArray(d -> d > 2 ? null : new double[] { d, d }), //
            s -> s.boxed().skip(1).mapToDouble(d -> d));

    private static final List<Function<DoubleStream, Object>> TERMINALS = List.of( //
            DoubleStream::toArray, //
            DoubleStream::count, //
            s -> bits(s.sum()), //
            s -> s.average().toString(), //
            s -> bits(s.min()), //
            s -> bits(s.max()), //
            s -> bits(s.kthLargest(1)), //
            s -> bits(s.kthLargest(2)), //
            s -> bits(s.kthLargest(3)), //
            s -> new TreeSet<>(s.toSet()), //
            s -> new TreeMap<>(s.toMultiset().toMap()), //
            DoubleStream::toList, //
            s -> s.boxed().toList(), //
            s -> s.distinct().toArray(), //
            s -> s.summaryStatistics().toString(), //
            s -> s.step(2).skip(1).toArray());

    @Test
    public void testArrayStagesMatchIteratorBackedStagesOnSpecialValues() {
        final Random rnd = new Random(20261204L);

        for (int trial = 0; trial < 150; trial++) {
            final int len = rnd.nextInt(9);
            final double[] a = randomArray(rnd, len + 4);
            final int from = rnd.nextInt(3);
            final int to = from + len;
            final boolean sorted = rnd.nextBoolean();

            if (sorted) {
                Arrays.sort(a, from, to);
            }

            final String ctx = Arrays.toString(Arrays.copyOfRange(a, from, to)) + " sorted=" + sorted;

            for (int si = 0; si < STAGES.size(); si++) {
                final Function<DoubleStream, DoubleStream> stage = STAGES.get(si);

                for (int ti = 0; ti < TERMINALS.size(); ti++) {
                    final Function<DoubleStream, Object> terminal = TERMINALS.get(ti);
                    final Function<DoubleStream, Object> pipeline = s -> terminal.apply(stage.apply(s));

                    assertEquals(result(pipeline, iteratorStream(a, from, to, sorted)), result(pipeline, arrayStream(a, from, to, sorted)),
                            "stage " + si + ", terminal " + ti + ": " + ctx);
                }

                final long seed = rnd.nextLong();
                assertEquals(walk(stage.apply(iteratorStream(a, from, to, sorted)).iteratorEx(), seed),
                        walk(stage.apply(arrayStream(a, from, to, sorted)).iteratorEx(), seed), "walk of stage " + si + ": " + ctx);
            }
        }
    }

    @Test
    public void testSortedShortcutsAgreeWithTheScanOnNaNAndSignedZero() {
        final double[] a = { 3.0, Double.NaN, -0.0, 0.0, Double.NEGATIVE_INFINITY, Double.NaN, 0.0, -0.0 };
        final double[] sorted = a.clone();
        Arrays.sort(sorted);

        assertEquals(bits(DoubleStream.of(a).min()), bits(new ArrayDoubleStream(sorted.clone(), true, null).min()));
        assertEquals(bits(Double.NaN), bits(new ArrayDoubleStream(sorted.clone(), true, null).min()));
        assertEquals(bits(DoubleStream.of(a).max()), bits(new ArrayDoubleStream(sorted.clone(), true, null).max()));

        for (int k = 1; k <= a.length; k++) {
            assertEquals(bits(DoubleStream.of(a).kthLargest(k)), bits(new ArrayDoubleStream(sorted.clone(), true, null).kthLargest(k)), "k=" + k);
        }

        // distinct: Double.equals semantics on both paths (one NaN, -0.0 and 0.0 kept apart)
        final double[] unsortedDistinct = DoubleStream.of(a).distinct().sorted().toArray();
        assertEquals(bits(unsortedDistinct), bits(new ArrayDoubleStream(sorted.clone(), true, null).distinct().toArray()));
        assertEquals(bits(Double.NEGATIVE_INFINITY, -0.0, 0.0, 3.0, Double.NaN), bits(unsortedDistinct));

        for (int n = 1; n <= a.length; n++) {
            assertEquals(bits(DoubleStream.of(a).top(n).sorted().toArray()), bits(new ArrayDoubleStream(sorted.clone(), true, null).top(n).toArray()),
                    "n=" + n);
        }
    }

    @Test
    public void testCycledReturnsThisStreamForOneRoundOrAnEmptyStream() {
        final DoubleStream s = DoubleStream.of(1.0, 2.0);
        assertSame(s, s.cycled(1));
        assertEquals(bits(1.0, 2.0), bits(s.toArray()));

        final DoubleStream empty = new ArrayDoubleStream(new double[] { 1.0, 2.0 }, 1, 1);
        assertSame(empty, empty.cycled());
        empty.close();

        final DoubleStream empty2 = new ArrayDoubleStream(new double[] { 1.0, 2.0 }, 1, 1);
        assertSame(empty2, empty2.cycled(5));
        empty2.close();

        final DoubleStream s2 = DoubleStream.of(1.0, 2.0);
        final DoubleStream zeroRounds = s2.cycled(0);
        assertNotSame(s2, zeroRounds);
        assertEquals(0, zeroRounds.count());
    }

    @Test
    public void testAppendIfEmptySupplierRunsOnceAndItsFailureIsRethrown() {
        final AtomicInteger calls = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("supplier failed");

        try (DoubleStream s = new ArrayDoubleStream(new double[0]).appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw failure;
        })) {
            final DoubleIteratorEx iter = s.iteratorEx();

            assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertSame(failure, assertThrows(IllegalStateException.class, iter::nextDouble));
            assertSame(failure, assertThrows(IllegalStateException.class, iter::count));
            assertEquals(1, calls.get());
        }

        final AtomicInteger calls2 = new AtomicInteger();
        final DoubleStream ok = new ArrayDoubleStream(new double[0]).appendIfEmpty(() -> {
            calls2.incrementAndGet();
            return DoubleStream.of(4.0, 5.0);
        });
        final DoubleIteratorEx iter = ok.iteratorEx();
        assertTrue(iter.hasNext());
        assertEquals(4.0, iter.nextDouble());
        assertEquals(1, iter.count());
        ok.close();
        assertEquals(1, calls2.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G32-1 (from G23): step(n).toArray() copies on locals - every step over every range, also after an advance of the
    // step iterator and for steps beyond the int range.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testStepToArrayOverRangesAndAfterAdvance() {
        final double[] a = new double[100];

        for (int i = 0; i < a.length; i++) {
            a[i] = i * 1.5 - 7;
        }

        for (int from = 0; from <= 100; from += 7) {
            for (int to = from; to <= 100; to += 11) {
                for (final long step : new long[] { 2, 3, 7, 50, 99, 100, 101, Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, Long.MAX_VALUE }) {
                    for (final int skip : new int[] { 0, 1, 2, 30 }) {
                        final double[] expected = expectedStep(a, from, to, step, skip);
                        final String ctx = "from=" + from + " to=" + to + " step=" + step + " skip=" + skip;

                        assertArrayEquals(expected, DoubleStream.of(a, from, to).step(step).skip(skip).toArray(), ctx);
                        assertArrayEquals(expected, DoubleStream.of(a, from, to).step(step).skip(skip).toDoubleList().toArray(), ctx);
                        assertEquals(expected.length, DoubleStream.of(a, from, to).step(step).skip(skip).count(), ctx);

                        // the iterator itself: partly consumed by next(), then the bulk copy
                        final DoubleIteratorEx iter = DoubleStream.of(a, from, to).step(step).iteratorEx();
                        iter.advance(skip);
                        final double[] rest = iter.toArray();
                        assertArrayEquals(expected, rest, ctx);
                        assertEquals(0, iter.toArray().length, ctx);
                        assertFalse(iter.hasNext(), ctx);
                    }
                }
            }
        }
    }

    private static double[] expectedStep(final double[] a, final int from, final int to, final long step, final int skip) {
        final DoubleList list = new DoubleList();

        for (long i = from; i < to; i += step) {
            list.add(a[(int) i]);

            if (step >= to - i) {
                break;
            }
        }

        final int s = Math.min(skip, list.size());
        return list.copy(s, list.size()).toArray();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G32-2 (from G28): appendIfEmpty(Supplier) on an empty array-backed stream skips through the supplied stream's
    // resumable skip, so a step(n) gap that fails inside the supplied stream is finished by the retried call (as the
    // iterator-backed appendIfEmpty and the supplied stream on its own do).
    // ---------------------------------------------------------------------------------------------------------------

    /** An empty iterator-backed stream: the reference appendIfEmpty(..) implementation. */
    private static DoubleStream emptyIteratorStream() {
        return new IteratorDoubleStream(new DoubleIteratorEx() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public double nextDouble() {
                throw new NoSuchElementException();
            }
        }, false, null);
    }

    private static double[] oneToFourteen() {
        final double[] a = new double[14];

        for (int i = 0; i < a.length; i++) {
            a[i] = i + 1;
        }

        return a;
    }

    /** 1..14 through a map(..) that fails once, on {@code failAt}: a supplied stream that is not failure-atomic. */
    private static Supplier<DoubleStream> failingOnce(final double failAt) {
        final AtomicBoolean thrown = new AtomicBoolean();

        return () -> DoubleStream.of(oneToFourteen()).map(x -> {
            if (x == failAt && !thrown.getAndSet(true)) {
                throw new IllegalStateException("once " + x);
            }

            return x;
        });
    }

    /** Reads the stream element by element; a failed call is recorded as "EX" and the same iterator is used again. */
    private static List<Object> drainRetrying(final DoubleStream s) {
        final DoubleIteratorEx iter = s.iteratorEx();
        final List<Object> out = new ArrayList<>();

        for (int guard = 0; guard < 100; guard++) {
            try {
                if (!iter.hasNext()) {
                    break;
                }

                out.add(iter.nextDouble());
            } catch (final IllegalStateException e) {
                out.add("EX");
            }
        }

        s.close();
        return out;
    }

    @Test
    public void testAppendIfEmptyStepFinishesTheGapAfterAFailure() {
        for (final double failAt : new double[] { 2, 3, 4, 6, 7 }) {
            final List<Object> plain = drainRetrying(failingOnce(failAt).get().step(4));
            final List<Object> arrayBacked = drainRetrying(DoubleStream.empty().appendIfEmpty(failingOnce(failAt)).step(4));
            final List<Object> iteratorBacked = drainRetrying(emptyIteratorStream().appendIfEmpty(failingOnce(failAt)).step(4));

            assertEquals(plain, iteratorBacked, "failAt=" + failAt);
            assertEquals(plain, arrayBacked, "failAt=" + failAt);
        }

        // r175: [1.0, EX, 4.0, 8.0, 12.0] - the rest of the gap was dropped and the stride shifted
        assertEquals(List.of(1.0, "EX", 6.0, 10.0, 14.0), drainRetrying(DoubleStream.empty().appendIfEmpty(failingOnce(3)).step(4)));
        assertEquals(List.of(1.0, 5.0, "EX", 10.0, 14.0), drainRetrying(DoubleStream.empty().appendIfEmpty(failingOnce(6)).step(4)));
    }

    @Test
    public void testAppendIfEmptyStepWithoutFailure() {
        final double[] expected = { 1, 5, 9, 13 };

        assertArrayEquals(expected, DoubleStream.empty().appendIfEmpty(() -> DoubleStream.of(oneToFourteen()).map(x -> x)).step(4).toArray());
        assertArrayEquals(expected, DoubleStream.empty().appendIfEmpty(() -> DoubleStream.of(oneToFourteen())).step(4).toArray());

        // gaps longer than SCAN_CLOSED_CHECK_INTERVAL are skipped in parts
        final double[] big = new double[5000];

        for (int i = 0; i < big.length; i++) {
            big[i] = i;
        }

        assertArrayEquals(new double[] { 0, 2000, 4000 }, DoubleStream.empty().appendIfEmpty(() -> DoubleStream.of(big).map(x -> x)).step(2000).toArray());
        assertArrayEquals(new double[] { 0, 2000, 4000 }, DoubleStream.empty().appendIfEmpty(() -> DoubleStream.of(big)).step(2000).toArray());

        // a supplied stream with an advance(n) of its own (asDoubleStream()) and an empty or null one
        assertArrayEquals(new double[] { 0, 3, 6, 9 }, DoubleStream.empty().appendIfEmpty(() -> IntStream.range(0, 11).asDoubleStream()).step(3).toArray());
        assertArrayEquals(new double[0], DoubleStream.empty().appendIfEmpty(DoubleStream::empty).step(3).toArray());
        assertArrayEquals(new double[0], DoubleStream.empty().appendIfEmpty(() -> null).step(3).toArray());

        // a non-empty stream ignores the supplier
        assertArrayEquals(new double[] { 7, 9 }, DoubleStream.of(7.0, 8.0, 9.0).appendIfEmpty(() -> DoubleStream.of(1.0, 2.0, 3.0)).step(2).toArray());
    }

    @Test
    public void testAppendIfEmptyAdvanceResumablyDirectly() {
        final DoubleStream s = DoubleStream.empty().appendIfEmpty(() -> DoubleStream.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9).map(x -> x));
        final DoubleIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertEquals(ObjIteratorEx.SKIP_RESUMABLY, ObjIteratorEx.skipKind(iter));

        iter.advanceResumably(0, left);
        iter.advanceResumably(-3, left);
        assertEquals(0.0, iter.nextDouble()); // nothing skipped by n <= 0

        iter.advanceResumably(3, left);
        assertEquals(4.0, iter.nextDouble());

        iter.advanceResumably(100, left);
        assertFalse(iter.hasNext());
        s.close();
    }

    @Test
    public void testAppendIfEmptyAdvanceResumablyFailingSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final DoubleStream s = DoubleStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier");
        });
        final DoubleIteratorEx iter = s.iteratorEx();
        final long[] left = { -1 };

        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertEquals(5L, left[0]); // nothing was skipped

        // the failure is cached: the supplier runs at most once
        assertThrows(IllegalStateException.class, () -> iter.advanceResumably(5, left));
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(1, calls.get());
        s.close();
    }

    @Test
    public void testAppendIfEmptyAdvanceResumablyAfterClose() {
        final AtomicInteger calls = new AtomicInteger();
        final DoubleStream s = DoubleStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return DoubleStream.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
        });
        final DoubleIteratorEx iter = s.iteratorEx();

        assertEquals(0.0, iter.nextDouble());

        s.close();

        final long[] left = { -1 };
        iter.advanceResumably(3, left); // a no-op after close()
        assertFalse(iter.hasNext());
        assertEquals(1, calls.get());

        // closed before the supplier ran: it never runs
        final DoubleStream s2 = DoubleStream.empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return DoubleStream.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
        });
        final DoubleIteratorEx iter2 = s2.iteratorEx();
        s2.close();
        iter2.advanceResumably(3, left);
        assertFalse(iter2.hasNext());
        assertEquals(1, calls.get());
    }

    @Test
    public void testAppendIfEmptyStepClosesTheSuppliedStream() {
        final AtomicInteger closed = new AtomicInteger();
        final double[] a = new double[20];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        final DoubleStream s = DoubleStream.empty().appendIfEmpty(() -> DoubleStream.of(a).map(x -> x).onClose(closed::incrementAndGet)).step(5);

        assertArrayEquals(new double[] { 0, 5, 10, 15 }, s.toArray());
        assertEquals(1, closed.get());
    }
}
