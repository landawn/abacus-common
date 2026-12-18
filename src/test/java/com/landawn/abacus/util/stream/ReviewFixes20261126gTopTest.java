package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ShortList;

// Review 2026-11-26 (fix8b H1): top(n[, comparator]) of IteratorStream and the 5 primitive Iterator*Streams stops pulling
// the upstream within 1024 further pulls once the stream is closed from an upstream callback during its lazy init() (so an
// infinite source terminates), and IteratorStream.top releases its buffered candidates on exhaustion. Normal top() results
// must be unchanged.
public class ReviewFixes20261126gTopTest extends TestBase {

    private static final int CLOSE_AT = 5;
    private static final int SIZE = 100_000;
    // init() reads its closed flag at least once per this many pulls (IteratorXxxStream.TOP_CLOSED_CHECK_INTERVAL).
    private static final int CHECK_INTERVAL = 1024;
    // The pull that calls close() is pull number CLOSE_AT + 1; at most CHECK_INTERVAL further pulls may follow it.
    private static final int MAX_PULLS = CLOSE_AT + 1 + CHECK_INTERVAL;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    // ================================================================ item 1: stop pulling once closed during init()

    @FunctionalInterface
    private interface TopBuilder {
        /** Builds a top(..) stream whose upstream calls {@code onPull} once for each pulled element. */
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> build(Runnable onPull);
    }

    /** Runs count() on a top stream that closes itself when the (CLOSE_AT + 1)-th upstream element is pulled. */
    private static void stopsAtClose(final String name, final TopBuilder builder) {
        final AtomicInteger pulled = new AtomicInteger();
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] holder = new BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[1];
        holder[0] = builder.build(() -> {
            if (pulled.incrementAndGet() == CLOSE_AT + 1) {
                holder[0].close();
            }
        });

        final long count = holder[0].count();
        assertPullsStopped(name, pulled.get());
        assertEquals(0, count, name + ": a top() closed during its init() reports no elements");
    }

    private static void assertPullsStopped(final String name, final int pulled) {
        assertTrue(pulled >= CLOSE_AT + 1 && pulled <= MAX_PULLS,
                name + ": init() must stop pulling within " + CHECK_INTERVAL + " pulls after close(), but pulled " + pulled + " of " + SIZE);
    }

    // Every case is checked and all failures are reported together.
    private final List<String> failures = new ArrayList<>();

    private void assertStopsAtClose(final String name, final TopBuilder builder) {
        try {
            stopsAtClose(name, builder);
        } catch (final AssertionError e) {
            failures.add(e.getMessage());
        }
    }

    /** The same on an infinite upstream: init() must return once the stream is closed. */
    private void assertInfiniteStopsAtClose(final String name, final TopBuilder builder) {
        try {
            assertTimeoutPreemptively(TIMEOUT, () -> stopsAtClose(name, builder), name + ": init() kept pulling an infinite source after close()");
        } catch (final AssertionError e) {
            failures.add(e.getMessage());
        }
    }

    private void assertNoFailures() {
        assertTrue(failures.isEmpty(), failures.size() + " case(s) failed:\n" + String.join("\n", failures));
    }

    private static final Comparator<Integer> INT_CMP = (a, b) -> Integer.compare(a, b);
    private static final Comparator<Long> LONG_CMP = (a, b) -> Long.compare(a, b);
    private static final Comparator<Short> SHORT_CMP = (a, b) -> Short.compare(a, b);
    private static final Comparator<Float> FLOAT_CMP = (a, b) -> Float.compare(a, b);
    private static final Comparator<Double> DOUBLE_CMP = (a, b) -> Double.compare(a, b);

    private static Integer[] boxedRange() {
        final Integer[] a = new Integer[SIZE];

        for (int i = 0; i < SIZE; i++) {
            a[i] = i;
        }

        return a;
    }

    @Test
    public void testObjTopStopsPullingAfterCloseInInit() {
        // heap path: explicit comparator and top(n) (natural comparator)
        assertStopsAtClose("Stream.top(n, cmp)", r -> Stream.of(Arrays.asList(boxedRange()).iterator()).onEach(x -> r.run()).top(3, Comparator.naturalOrder()));
        assertStopsAtClose("Stream.top(n, reverse)",
                r -> Stream.of(Arrays.asList(boxedRange()).iterator()).onEach(x -> r.run()).top(3, Comparator.reverseOrder()));
        assertStopsAtClose("Stream.top(n)", r -> Stream.of(Arrays.asList(boxedRange()).iterator()).onEach(x -> r.run()).top(3));
        // peek / map upstream callbacks
        assertStopsAtClose("Stream.peek.top(n)", r -> Stream.of(Arrays.asList(boxedRange()).iterator()).peek(x -> r.run()).top(3));
        assertStopsAtClose("Stream.map.top(n, cmp)", r -> Stream.of(Arrays.asList(boxedRange()).iterator()).map(x -> {
            r.run();
            return x;
        }).top(3, Comparator.naturalOrder()));
        // sorted (window) path
        assertStopsAtClose("sorted Stream.top(n)", r -> Stream.of(boxedRange()).sorted().onEach(x -> r.run()).top(3));
        assertStopsAtClose("sorted Stream.top(n, natural)", r -> Stream.of(boxedRange()).sorted().onEach(x -> r.run()).top(3, Comparator.naturalOrder()));
        assertNoFailures();
    }

    @Test
    public void testObjTopInfiniteSourceClosedInInit() {
        assertInfiniteStopsAtClose("Stream.iterate.top(n, cmp)", r -> Stream.iterate(0, x -> x + 1).onEach(x -> r.run()).top(3, Comparator.naturalOrder()));
        assertInfiniteStopsAtClose("Stream.iterate.top(n)", r -> Stream.iterate(0, x -> x + 1).onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("Stream.iterate.top(n, reverse)", r -> Stream.iterate(0, x -> x + 1).onEach(x -> r.run()).top(3, Comparator.reverseOrder()));
        assertNoFailures();
    }

    @Test
    public void testObjTopClosedInInitOtherTerminals() {
        final AtomicInteger pulled = new AtomicInteger();
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] h = new Stream[1];
        h[0] = Stream.of(Arrays.asList(boxedRange()).iterator()).onEach(x -> {
            if (pulled.incrementAndGet() == CLOSE_AT + 1) {
                h[0].close();
            }
        }).top(3, Comparator.naturalOrder());

        assertEquals(0, h[0].toArray().length);
        assertPullsStopped("terminal", pulled.get());

        pulled.set(0);
        final Stream<Integer>[] h2 = new Stream[1];
        h2[0] = Stream.of(Arrays.asList(boxedRange()).iterator()).onEach(x -> {
            if (pulled.incrementAndGet() == CLOSE_AT + 1) {
                h2[0].close();
            }
        }).top(3);
        final ObjIteratorEx<Integer> it = h2[0].iteratorEx();
        assertFalse(it.hasNext());
        assertPullsStopped("terminal", pulled.get());
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(0, it.count());
        assertEquals(0, it.toArray().length);
    }

    @Test
    public void testIntTopStopsPullingAfterCloseInInit() {
        // range(..) is flagged sorted: the window path; of(array) is not: the natural heap path
        assertStopsAtClose("IntStream.range.top(n)", r -> IntStream.range(0, SIZE).onEach(x -> r.run()).top(3));
        assertStopsAtClose("IntStream.of(array).top(n)", r -> IntStream.of(IntList.range(0, SIZE).toArray()).onEach(x -> r.run()).top(3));
        assertStopsAtClose("IntStream.top(n, cmp)", r -> IntStream.range(0, SIZE).onEach(x -> r.run()).top(3, INT_CMP));
        assertStopsAtClose("IntStream.of(iter).peek.top(n)", r -> IntStream.of(IntList.range(0, SIZE).iterator()).peek(x -> r.run()).top(3));
        assertStopsAtClose("IntStream.map.top(n, cmp)", r -> IntStream.of(IntList.range(0, SIZE).iterator()).map(x -> {
            r.run();
            return x;
        }).top(3, Comparator.reverseOrder()));
        assertStopsAtClose("sorted IntStream.top(n)", r -> IntStream.of(IntList.range(0, SIZE).toArray()).sorted().onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("IntStream.iterate.top(n)", r -> IntStream.iterate(0, x -> x + 1).onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("IntStream.iterate.top(n, cmp)", r -> IntStream.iterate(0, x -> x + 1).onEach(x -> r.run()).top(3, INT_CMP));
        assertNoFailures();
    }

    @Test
    public void testIntTopClosedInInitOtherTerminals() {
        final AtomicInteger pulled = new AtomicInteger();
        final IntStream[] h = new IntStream[1];
        h[0] = IntStream.range(0, SIZE).onEach(x -> {
            if (pulled.incrementAndGet() == CLOSE_AT + 1) {
                h[0].close();
            }
        }).top(3);
        assertEquals(0, h[0].toArray().length);
        assertPullsStopped("terminal", pulled.get());

        pulled.set(0);
        h[0] = IntStream.range(0, SIZE).onEach(x -> {
            if (pulled.incrementAndGet() == CLOSE_AT + 1) {
                h[0].close();
            }
        }).top(3, INT_CMP);
        final IntIteratorEx it = h[0].iteratorEx();
        assertFalse(it.hasNext());
        assertPullsStopped("terminal", pulled.get());
        assertThrows(NoSuchElementException.class, it::nextInt);
        assertEquals(0, it.count());
    }

    @Test
    public void testLongTopStopsPullingAfterCloseInInit() {
        assertStopsAtClose("LongStream.range.top(n)", r -> LongStream.range(0, SIZE).onEach(x -> r.run()).top(3));
        assertStopsAtClose("LongStream.of(array).top(n)", r -> LongStream.of(LongList.range(0, SIZE).toArray()).onEach(x -> r.run()).top(3));
        assertStopsAtClose("LongStream.top(n, cmp)", r -> LongStream.range(0, SIZE).onEach(x -> r.run()).top(3, LONG_CMP));
        assertStopsAtClose("sorted LongStream.top(n)", r -> LongStream.of(LongList.range(0, SIZE).toArray()).sorted().onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("LongStream.iterate.top(n)", r -> LongStream.iterate(0, x -> x + 1).onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("LongStream.iterate.top(n, cmp)", r -> LongStream.iterate(0, x -> x + 1).onEach(x -> r.run()).top(3, LONG_CMP));
        assertNoFailures();
    }

    @Test
    public void testShortTopStopsPullingAfterCloseInInit() {
        // range(..) is flagged sorted: the window path (a short range holds at most 65,536 values, still far above MAX_PULLS)
        assertStopsAtClose("ShortStream.range.top(n)", r -> ShortStream.range(Short.MIN_VALUE, Short.MAX_VALUE).onEach(x -> r.run()).top(3));
        assertStopsAtClose("ShortStream.of(array).top(n)", r -> ShortStream.of(shortValues()).onEach(x -> r.run()).top(3));
        assertStopsAtClose("ShortStream.top(n, cmp)", r -> ShortStream.of(shortValues()).onEach(x -> r.run()).top(3, SHORT_CMP));
        assertStopsAtClose("sorted ShortStream.top(n)", r -> ShortStream.of(shortValues()).sorted().onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("ShortStream.iterate.top(n)", r -> ShortStream.iterate((short) 0, x -> (short) (x + 1)).onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("ShortStream.iterate.top(n, cmp)",
                r -> ShortStream.iterate((short) 0, x -> (short) (x + 1)).onEach(x -> r.run()).top(3, SHORT_CMP));
        assertNoFailures();
    }

    /** SIZE ascending short values (each repeated 4 times, so they fit a short). */
    private static short[] shortValues() {
        final short[] a = new short[SIZE];

        for (int i = 0; i < SIZE; i++) {
            a[i] = (short) (i / 4);
        }

        return a;
    }

    private static float[] floatRange() {
        final float[] a = new float[SIZE];

        for (int i = 0; i < SIZE; i++) {
            a[i] = i;
        }

        return a;
    }

    private static double[] doubleRange() {
        final double[] a = new double[SIZE];

        for (int i = 0; i < SIZE; i++) {
            a[i] = i;
        }

        return a;
    }

    @Test
    public void testFloatTopStopsPullingAfterCloseInInit() {
        assertStopsAtClose("FloatStream.top(n)", r -> FloatStream.of(floatRange()).onEach(x -> r.run()).top(3));
        assertStopsAtClose("FloatStream.top(n, cmp)", r -> FloatStream.of(floatRange()).onEach(x -> r.run()).top(3, FLOAT_CMP));
        assertStopsAtClose("sorted FloatStream.top(n)", r -> FloatStream.of(floatRange()).sorted().onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("FloatStream.iterate.top(n)", r -> FloatStream.iterate(0f, x -> x + 1).onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("FloatStream.iterate.top(n, cmp)", r -> FloatStream.iterate(0f, x -> x + 1).onEach(x -> r.run()).top(3, FLOAT_CMP));
        assertNoFailures();
    }

    @Test
    public void testDoubleTopStopsPullingAfterCloseInInit() {
        assertStopsAtClose("DoubleStream.top(n)", r -> DoubleStream.of(doubleRange()).onEach(x -> r.run()).top(3));
        assertStopsAtClose("DoubleStream.top(n, cmp)", r -> DoubleStream.of(doubleRange()).onEach(x -> r.run()).top(3, DOUBLE_CMP));
        assertStopsAtClose("sorted DoubleStream.top(n)", r -> DoubleStream.of(doubleRange()).sorted().onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("DoubleStream.iterate.top(n)", r -> DoubleStream.iterate(0d, x -> x + 1).onEach(x -> r.run()).top(3));
        assertInfiniteStopsAtClose("DoubleStream.iterate.top(n, cmp)", r -> DoubleStream.iterate(0d, x -> x + 1).onEach(x -> r.run()).top(3, DOUBLE_CMP));
        assertNoFailures();
    }

    @Test
    public void testTopNotClosedStillDrainsSource() {
        // without close() init() still reads the whole source (unchanged)
        final AtomicInteger pulled = new AtomicInteger();
        assertEquals(3, IntStream.range(0, SIZE).onEach(x -> pulled.incrementAndGet()).top(3).count());
        assertEquals(SIZE, pulled.get());

        pulled.set(0);
        assertEquals(3, Stream.of(Arrays.asList(boxedRange()).iterator()).onEach(x -> pulled.incrementAndGet()).top(3).count());
        assertEquals(SIZE, pulled.get());

        // closing the stream before the terminal pulls nothing
        pulled.set(0);
        final Stream<Integer> s = Stream.of(Arrays.asList(boxedRange()).iterator()).onEach(x -> pulled.incrementAndGet()).top(3);
        final ObjIteratorEx<Integer> it = s.iteratorEx();
        s.close();
        assertFalse(it.hasNext());
        assertEquals(0, pulled.get());
    }

    // ================================================================ results unchanged

    /** The documented algorithm of the heap path: a size-n min-heap, iterated in heap-array order. */
    private static <T> List<T> heapModel(final List<T> input, final int n, final Comparator<? super T> cmp) {
        final List<T> result = new ArrayList<>();

        if (n == 0) {
            return result;
        }

        final PriorityQueue<Object[]> heap = new PriorityQueue<>((a, b) -> cmp.compare((T) a[0], (T) b[0]));

        for (final T next : input) {
            if (heap.size() >= n) {
                if (cmp.compare(next, (T) heap.peek()[0]) > 0) {
                    final Object[] h = heap.poll();
                    h[0] = next;
                    heap.offer(h);
                }
            } else {
                heap.offer(new Object[] { next });
            }
        }

        for (final Object[] h : heap) {
            result.add((T) h[0]);
        }

        return result;
    }

    /** The sorted (window) path: the last n elements in encounter order. */
    private static <T> List<T> lastN(final List<T> input, final int n) {
        return new ArrayList<>(input.subList(Math.max(0, input.size() - n), input.size()));
    }

    private static final int[] NS = { 0, 1, 2, 3, 5, 6, 7, 100, Integer.MAX_VALUE };

    private static final List<List<Integer>> INT_INPUTS = Arrays.asList(Collections.<Integer> emptyList(), Arrays.asList(4), Arrays.asList(3, 1, 3, 2, 3, 1),
            Arrays.asList(1, 2, 3, 4, 5, 6), Arrays.asList(6, 5, 4, 3, 2, 1), Arrays.asList(9, -1, 7, 7, 0, 12, -5, 3, 12, 8, 2),
            Arrays.asList(Integer.MIN_VALUE, Integer.MAX_VALUE, 0, -1, 1));

    @Test
    public void testObjTopResultsUnchanged() {
        final List<Comparator<Integer>> cmps = Arrays.asList(Comparator.<Integer> naturalOrder(), Comparator.<Integer> reverseOrder(), INT_CMP);

        for (final List<Integer> in : INT_INPUTS) {
            for (final int n : NS) {
                assertEquals(heapModel(in, n, Comparator.naturalOrder()), Stream.of(in.iterator()).top(n).toList(), in + " top(" + n + ")");

                for (final Comparator<Integer> cmp : cmps) {
                    assertEquals(heapModel(in, n, cmp), Stream.of(in.iterator()).top(n, cmp).toList(), in + " top(" + n + ", cmp)");
                    assertEquals(heapModel(in, n, cmp), Arrays.asList(Stream.of(in.iterator()).top(n, cmp).toArray()));
                    assertEquals(heapModel(in, n, cmp).size(), Stream.of(in.iterator()).top(n, cmp).count());
                }

                // sorted input: window path
                final List<Integer> sorted = new ArrayList<>(in);
                Collections.sort(sorted);
                assertEquals(lastN(sorted, n), Stream.of(in).sorted().onEach(x -> {
                }).top(n).toList(), sorted + " sorted top(" + n + ")");
            }
        }
    }

    @Test
    public void testObjTopNullsWithComparator() {
        final List<Integer> in = Arrays.asList(3, null, 1, null, 4, 1, 5, null);
        final List<Comparator<Integer>> cmps = Arrays.asList(Comparator.nullsFirst(Comparator.<Integer> naturalOrder()),
                Comparator.nullsLast(Comparator.<Integer> naturalOrder()), Comparator.nullsFirst(Comparator.<Integer> reverseOrder()));

        for (final Comparator<Integer> cmp : cmps) {
            for (final int n : NS) {
                assertEquals(heapModel(in, n, cmp), Stream.of(in.iterator()).top(n, cmp).toList(), "nulls top(" + n + ")");
                final Integer[] a = Stream.of(in.iterator()).top(n, cmp).toArray(Integer[]::new);
                assertEquals(heapModel(in, n, cmp), Arrays.asList(a));
            }
        }
    }

    @Test
    public void testObjTopIteratorProtocolUnchanged() {
        final List<Integer> in = Arrays.asList(9, -1, 7, 7, 0, 12, -5, 3, 12, 8, 2);
        final List<Integer> expected = heapModel(in, 4, Comparator.naturalOrder());

        // next() to the end, then hasNext()/next()/count()/toArray() after exhaustion
        ObjIteratorEx<Integer> it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        final List<Integer> got = new ArrayList<>();
        while (it.hasNext()) {
            got.add(it.next());
        }
        assertEquals(expected, got);
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(0, it.count());
        assertEquals(0, it.toArray().length);
        final Integer[] empty = { 1, 2 };
        assertSame(empty, it.toArray(empty));
        assertNull(empty[0]);
        it.advance(3);
        assertFalse(it.hasNext());

        // partial next() then count()
        it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        assertEquals(expected.get(0), it.next());
        assertEquals(3, it.count());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);

        // partial advance then next()/toArray()
        it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        it.advance(1);
        assertEquals(expected.get(1), it.next());
        assertArrayEquals(expected.subList(2, 4).toArray(), it.toArray());
        assertFalse(it.hasNext());
        assertEquals(0, it.count());

        // advance exactly to the end, and past the end
        it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        it.advance(4);
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        it.advance(Long.MAX_VALUE);
        assertFalse(it.hasNext());
        assertEquals(0, it.count());

        // toArray(A[]): too small, exact, larger (a[len] = null), then empty after
        it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        it.next();
        Integer[] a = it.toArray(new Integer[0]);
        assertEquals(expected.subList(1, 4), Arrays.asList(a));
        assertFalse(it.hasNext());
        it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        a = new Integer[] { 100, 100, 100, 100, 100, 100 };
        assertSame(a, it.toArray(a));
        assertEquals(Arrays.asList(expected.get(0), expected.get(1), expected.get(2), expected.get(3), null, 100), Arrays.asList(a));
        assertEquals(0, it.toArray(new Integer[0]).length);
        it = Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx();
        a = new Integer[4];
        assertSame(a, it.toArray(a));
        assertEquals(expected, Arrays.asList(a));

        // toArray() of an unconsumed buffer, then the sorted path
        assertArrayEquals(expected.toArray(), Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).iteratorEx().toArray());
        it = Stream.of(1, 2, 3, 4, 5).sorted().onEach(x -> {
        }).top(2).iteratorEx();
        assertEquals(4, it.next());
        assertEquals(5, it.next());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);

        // skip/limit after top
        assertEquals(expected.subList(1, 3), Stream.of(in.iterator()).top(4, Comparator.naturalOrder()).skip(1).limit(2).toList());
    }

    private static <T, L> void checkPrimitive(final String name, final List<T> in, final Comparator<T> cmp, final Function<Integer, List<T>> topNatural,
            final java.util.function.BiFunction<Integer, Comparator<T>, List<T>> topCmp, final Function<Integer, List<T>> topSorted) {
        for (final int n : NS) {
            assertEquals(heapModel(in, n, cmp), topNatural.apply(n), name + " " + in + " top(" + n + ")");
            assertEquals(heapModel(in, n, cmp), topCmp.apply(n, cmp), name + " " + in + " top(" + n + ", cmp)");
            assertEquals(heapModel(in, n, Collections.reverseOrder(cmp)), topCmp.apply(n, Collections.reverseOrder(cmp)), name + " top(" + n + ", reverse)");

            final List<T> sorted = new ArrayList<>(in);
            sorted.sort(cmp);
            assertEquals(lastN(sorted, n), topSorted.apply(n), name + " sorted top(" + n + ")");
        }
    }

    @Test
    public void testPrimitiveTopResultsUnchanged() {
        for (final List<Integer> in : INT_INPUTS) {
            final int[] a = in.stream().mapToInt(Integer::intValue).toArray();
            checkPrimitive("int", in, INT_CMP, n -> IntStream.of(IntList.of(a).iterator()).top(n).boxed().toList(),
                    (n, c) -> IntStream.of(IntList.of(a).iterator()).top(n, c).boxed().toList(), n -> IntStream.of(a.clone()).sorted().onEach(x -> {
                    }).top(n).boxed().toList());

            final long[] la = in.stream().mapToLong(Integer::longValue).toArray();
            final List<Long> lin = new ArrayList<>();
            for (final long x : la) {
                lin.add(x);
            }
            checkPrimitive("long", lin, LONG_CMP, n -> LongStream.of(LongList.of(la).iterator()).top(n).boxed().toList(),
                    (n, c) -> LongStream.of(LongList.of(la).iterator()).top(n, c).boxed().toList(), n -> LongStream.of(la.clone()).sorted().onEach(x -> {
                    }).top(n).boxed().toList());

            final short[] sa = new short[a.length];
            final List<Short> sin = new ArrayList<>();
            for (int i = 0; i < a.length; i++) {
                sa[i] = (short) a[i];
                sin.add(sa[i]);
            }
            checkPrimitive("short", sin, SHORT_CMP, n -> ShortStream.of(ShortList.of(sa).iterator()).top(n).boxed().toList(),
                    (n, c) -> ShortStream.of(ShortList.of(sa).iterator()).top(n, c).boxed().toList(), n -> ShortStream.of(sa.clone()).sorted().onEach(x -> {
                    }).top(n).boxed().toList());

            final float[] fa = new float[a.length];
            final List<Float> fin = new ArrayList<>();
            for (int i = 0; i < a.length; i++) {
                fa[i] = a[i];
                fin.add(fa[i]);
            }
            checkPrimitive("float", fin, FLOAT_CMP, n -> FloatStream.of(FloatList.of(fa).iterator()).top(n).boxed().toList(),
                    (n, c) -> FloatStream.of(FloatList.of(fa).iterator()).top(n, c).boxed().toList(), n -> FloatStream.of(fa.clone()).sorted().onEach(x -> {
                    }).top(n).boxed().toList());

            final double[] da = in.stream().mapToDouble(Integer::doubleValue).toArray();
            final List<Double> din = new ArrayList<>();
            for (final double x : da) {
                din.add(x);
            }
            checkPrimitive("double", din, DOUBLE_CMP, n -> DoubleStream.of(DoubleList.of(da).iterator()).top(n).boxed().toList(),
                    (n, c) -> DoubleStream.of(DoubleList.of(da).iterator()).top(n, c).boxed().toList(), n -> DoubleStream.of(da.clone()).sorted().onEach(x -> {
                    }).top(n).boxed().toList());
        }

        // NaN / -0.0 keep the Double.compare total order
        final List<Double> special = Arrays.asList(Double.NaN, -0.0, 0.0, 1.0, Double.NaN, -1.0, Double.POSITIVE_INFINITY);
        final double[] sp = special.stream().mapToDouble(Double::doubleValue).toArray();
        for (final int n : NS) {
            assertEquals(heapModel(special, n, DOUBLE_CMP), DoubleStream.of(DoubleList.of(sp).iterator()).top(n).boxed().toList());
            assertEquals(heapModel(special, n, DOUBLE_CMP), DoubleStream.of(DoubleList.of(sp).iterator()).top(n, DOUBLE_CMP).boxed().toList());
        }
    }

    // ================================================================ item 2: IteratorStream.top releases its buffer on exhaustion

    private static final class Box {
        final int v;
        @SuppressWarnings("unused")
        final byte[] payload = new byte[1024];

        Box(final int v) {
            this.v = v;
        }
    }

    /** Creates fresh Box elements; keeps no reference to them. */
    private static final class BoxSource extends ObjIterator<Box> {
        private int next = 0;
        private final int size;

        BoxSource(final int size) {
            this.size = size;
        }

        @Override
        public boolean hasNext() {
            return next < size;
        }

        @Override
        public Box next() {
            if (next >= size) {
                throw new NoSuchElementException();
            }

            return new Box(next++);
        }
    }

    private static boolean allCollected(final List<WeakReference<Box>> refs) throws InterruptedException {
        return collectedExcept(refs, 0);
    }

    private static boolean collectedExcept(final List<WeakReference<Box>> refs, final int remaining) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            if (refs.stream().filter(r -> !r.refersTo(null)).count() == remaining) {
                return true;
            }

            System.gc();
            Thread.sleep(20);
        }

        return refs.stream().filter(r -> !r.refersTo(null)).count() == remaining;
    }

    private static final Comparator<Box> BOX_CMP = Comparator.comparingInt(b -> b.v);

    @Tag("slow-test")
    @Test
    public void topAndTailReleaseConsumedAndSkippedValuesBeforeExhaustion() throws Exception {
        for (final boolean top : new boolean[] { true, false }) {
            final List<WeakReference<Box>> refs = new ArrayList<>();
            final Stream<Box> input = Stream.of(new BoxSource(13)).onEach(b -> refs.add(new WeakReference<>(b)));
            try (var result = top ? input.top(5, BOX_CMP) : input.takeLast(5)) {
                final ObjIteratorEx<Box> cursor = result.iteratorEx();
                cursor.next();
                cursor.advance(2); // The skipped range crosses the end of the tail ring.
                assertEquals(13, refs.size());
                assertTrue(collectedExcept(refs, 2), top ? "top retained consumed values" : "tail retained consumed values");
                assertTrue(cursor.next().v >= 8);
                assertTrue(cursor.next().v >= 8);
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    public void partialSkipsLeaveTheRemainingBufferAvailableAfterFailedArrayConversion() {
        final List<Integer> values = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        for (int kind = 0; kind < 3; kind++) {
            final var input = new IteratorStream<>(values.iterator(), kind == 1, null, null);
            try (var stream = kind == 0 ? input.takeLast(5) : input.top(5)) {
                final var cursor = stream.iteratorEx();
                final List<Integer> expected = kind == 2 ? heapModel(values, 5, Integer::compare) : values.subList(3, 8);
                assertEquals(expected.get(0), cursor.next());
                cursor.advance(2);
                assertThrows(ArrayStoreException.class, () -> cursor.toArray(new String[2]));
                assertEquals(expected.subList(3, 5), cursor.toList());
                assertFalse(cursor.hasNext());
            }
        }
    }

    private void assertReleased(final String name, final java.util.function.Consumer<ObjIteratorEx<Box>> drain) throws Exception {
        final List<WeakReference<Box>> refs = new ArrayList<>();
        final Stream<Box> s = Stream.of(new BoxSource(20)).onEach(b -> refs.add(new WeakReference<>(b))).top(3, BOX_CMP);
        final ObjIteratorEx<Box> it = s.iteratorEx();

        drain.accept(it);

        assertEquals(20, refs.size());

        if (!allCollected(refs)) {
            failures.add(name + ": a drained top() iterator must not keep its buffered candidates reachable");
        }

        assertFalse(it.hasNext());
        s.close();
    }

    @Tag("slow-test")
    @Test
    public void testObjTopBufferReleasedOnExhaustion() throws Exception {
        assertReleased("next()", it -> {
            int k = 0;
            while (it.hasNext()) {
                it.next();
                k++;
            }
            assertEquals(3, k);
        });
        assertReleased("count()", it -> assertEquals(3, it.count()));
        assertReleased("next() + count()", it -> {
            it.next();
            assertEquals(2, it.count());
        });
        assertReleased("advance(3)", it -> it.advance(3));
        assertReleased("advance(MAX)", it -> it.advance(Long.MAX_VALUE));
        assertReleased("toArray()", it -> assertEquals(3, it.toArray().length));
        assertReleased("toArray(A[])", it -> assertEquals(3, it.toArray(new Box[0]).length));
        assertReleased("drained toArray()", it -> {
            it.advance(2);
            it.next();
            assertEquals(0, it.toArray().length);
        });
        assertNoFailures();
    }
}
