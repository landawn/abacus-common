package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.StreamBase.LocalRunnable;

/**
 * Deep review 2026-11-27, group G13: {@code ArrayStream}.
 */
public class DeepReview20261127G13Test extends TestBase {

    /** The range [1, 7) of this array is {@code [1, 2, 5, 3, 1, 4]}; the sentinels outside it must never show up. */
    private static Integer[] padded() {
        return new Integer[] { -1, 1, 2, 5, 3, 1, 4, -2 };
    }

    private static Stream<Integer> range() {
        return new ArrayStream<>(padded(), 1, 7);
    }

    // ---------------------------------------------------------------- flatMap family stops after close() (BUG, g21 follow-up)

    @Test
    public void testFlatMapIteratorObtainedBeforeCloseStopsAfterClose() {
        final List<String> events = new ArrayList<>();
        final Stream<Integer> s = new ArrayStream<>(padded(), 1, 3).onClose(() -> events.add("up"))
                .flatMap(i -> Stream.of(i, i * 10).onClose(() -> events.add("child" + i)));
        final Iterator<Integer> iter = s.iterator();

        assertEquals(1, iter.next());
        s.close();
        assertEquals(Arrays.asList("child1", "up"), events);

        // base: hasNext() still returned true and next() returned 10 from the already closed child stream
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(Arrays.asList("child1", "up"), events);
    }

    @Test
    public void testFlatMapToPrimitivesIteratorObtainedBeforeCloseStopsAfterClose() {
        // Every leftover is recorded, so a run on the base reports all seven at once.
        final List<String> leftovers = new ArrayList<>();
        {
            final List<String> events = new ArrayList<>();
            final CharStream s = range().flatMapToChar(i -> CharStream.of((char) ('a' + i), (char) ('A' + i)).onClose(() -> events.add("child" + i)));
            final CharIterator iter = s.iterator();
            assertEquals('b', iter.nextChar());
            s.close();
            assertEquals(Arrays.asList("child1"), events);
            checkStopped("char", iter.hasNext(), iter::nextChar, leftovers);
        }
        {
            final ByteStream s = range().flatMapToByte(i -> ByteStream.of(i.byteValue(), (byte) (i * 10)));
            final ByteIterator iter = s.iterator();
            assertEquals(1, iter.nextByte());
            s.close();
            checkStopped("byte", iter.hasNext(), iter::nextByte, leftovers);
        }
        {
            final ShortStream s = range().flatMapToShort(i -> ShortStream.of(i.shortValue(), (short) (i * 10)));
            final ShortIterator iter = s.iterator();
            assertEquals(1, iter.nextShort());
            s.close();
            checkStopped("short", iter.hasNext(), iter::nextShort, leftovers);
        }
        {
            final IntStream s = range().flatMapToInt(i -> IntStream.of(i, i * 10));
            final IntIterator iter = s.iterator();
            assertEquals(1, iter.nextInt());
            s.close();
            checkStopped("int", iter.hasNext(), iter::nextInt, leftovers);
        }
        {
            final LongStream s = range().flatMapToLong(i -> LongStream.of(i, i * 10L));
            final LongIterator iter = s.iterator();
            assertEquals(1L, iter.nextLong());
            s.close();
            checkStopped("long", iter.hasNext(), iter::nextLong, leftovers);
        }
        {
            final FloatStream s = range().flatMapToFloat(i -> FloatStream.of(i, i * 10f));
            final FloatIterator iter = s.iterator();
            assertEquals(1f, iter.nextFloat());
            s.close();
            checkStopped("float", iter.hasNext(), iter::nextFloat, leftovers);
        }
        {
            final DoubleStream s = range().flatMapToDouble(i -> DoubleStream.of(i, i * 10d));
            final DoubleIterator iter = s.iterator();
            assertEquals(1d, iter.nextDouble());
            s.close();
            checkStopped("double", iter.hasNext(), iter::nextDouble, leftovers);
        }

        // base: every one still reported the second element of the already closed child stream
        assertEquals(new ArrayList<>(), leftovers);
    }

    private static void checkStopped(final String name, final boolean hasNextAfterClose, final Runnable next, final List<String> leftovers) {
        if (hasNextAfterClose) {
            leftovers.add(name + ".hasNext");
        }

        try {
            next.run();
            leftovers.add(name + ".next");
        } catch (final NoSuchElementException e) {
            // expected
        }
    }

    // ---------------------------------------------------------------- appendIfEmpty / ifEmpty stop after close() (BUG)

    @Test
    public void testAppendIfEmptyIteratorObtainedBeforeCloseStopsAfterClose() {
        final List<String> events = new ArrayList<>();
        final Stream<Integer> s = new ArrayStream<>(padded(), 2, 2).onClose(() -> events.add("up"))
                .appendIfEmpty(() -> Stream.of(7, 8, 9).onClose(() -> events.add("supplied")));
        final Iterator<Integer> iter = s.iterator();

        assertEquals(7, iter.next());
        s.close();
        assertEquals(Arrays.asList("supplied", "up"), events);

        // base: hasNext() still returned true and next() returned 8 from the already closed supplied stream
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        // closed before the first read: the supplier is never called
        final AtomicInteger supplied = new AtomicInteger();
        final Stream<Integer> s2 = new ArrayStream<>(padded(), 2, 2).appendIfEmpty(() -> {
            supplied.incrementAndGet();
            return Stream.of(7);
        });
        final Iterator<Integer> iter2 = s2.iterator();
        s2.close();
        assertFalse(iter2.hasNext());
        assertEquals(0, supplied.get());
    }

    @Test
    public void testAppendIfEmptyUnchangedWithoutClose() {
        final List<String> events = new ArrayList<>();
        assertEquals(Arrays.asList(7, 8, 9),
                new ArrayStream<>(padded(), 2, 2).onClose(() -> events.add("up"))
                        .appendIfEmpty(() -> Stream.of(7, 8, 9).onClose(() -> events.add("supplied")))
                        .toList());
        assertEquals(Arrays.asList("supplied", "up"), events);

        assertEquals(3, new ArrayStream<>(padded(), 2, 2).appendIfEmpty(() -> Stream.of(7, 8, 9)).count());
        assertEquals(Arrays.asList(8, 9), new ArrayStream<>(padded(), 2, 2).appendIfEmpty(() -> Stream.of(7, 8, 9)).skip(1).toList());
        assertArrayEquals(new Integer[] { 7, 8, 9 }, new ArrayStream<>(padded(), 2, 2).appendIfEmpty(() -> Stream.of(7, 8, 9)).toArray(Integer[]::new));
        assertEquals(new ArrayList<>(), new ArrayStream<>(padded(), 2, 2).appendIfEmpty(() -> null).toList());
        assertEquals(Arrays.asList(1, 2), new ArrayStream<>(padded(), 1, 3).appendIfEmpty(() -> Stream.of(7)).toList());
    }

    @Test
    public void testIfEmptyActionNotRunAfterClose() {
        final AtomicInteger runs = new AtomicInteger();
        final Stream<Integer> s = new ArrayStream<>(padded(), 2, 2).ifEmpty(runs::incrementAndGet);
        final Iterator<Integer> iter = s.iterator();
        s.close();

        // base: the action ran on the first hasNext() after close()
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, runs.get());

        // unchanged without close: run once
        assertEquals(new ArrayList<>(), new ArrayStream<>(padded(), 2, 2).ifEmpty(runs::incrementAndGet).toList());
        assertEquals(1, runs.get());
        assertEquals(0, new ArrayStream<>(padded(), 2, 2).ifEmpty(runs::incrementAndGet).count());
        assertEquals(2, runs.get());
        assertEquals(Arrays.asList(1, 2), new ArrayStream<>(padded(), 1, 3).ifEmpty(runs::incrementAndGet).toList());
        assertEquals(2, runs.get());

        final Iterator<Integer> once = new ArrayStream<>(padded(), 2, 2).ifEmpty(runs::incrementAndGet).iterator();
        assertFalse(once.hasNext());
        assertFalse(once.hasNext());
        assertEquals(3, runs.get());
    }

    @Test
    public void testFlatMapElementReportedBeforeCloseIsStillReturned() {
        // As StreamFlatMapCleanupReview20261009Test pins: close() between hasNext() and next() does not drop the pending element.
        final Stream<Integer> s = new ArrayStream<>(padded(), 1, 3).flatMap(i -> Stream.of(i, i * 10));
        final Iterator<Integer> iter = s.iterator();
        assertTrue(iter.hasNext());
        s.close();
        assertEquals(1, iter.next());
        assertFalse(iter.hasNext());

        final IntStream is = new ArrayStream<>(padded(), 1, 3).flatMapToInt(i -> IntStream.of(i, i * 10));
        final IntIterator intIter = is.iterator();
        assertTrue(intIter.hasNext());
        is.close();
        assertEquals(1, intIter.nextInt());
        assertFalse(intIter.hasNext());
    }

    @Test
    public void testFlatMapClosedByDownstreamActionStopsAtOnce() {
        final List<Integer> seen = new ArrayList<>();
        final Stream<Integer> s = new ArrayStream<>(padded(), 1, 4).flatMap(i -> Stream.of(i, i * 10, i * 100));
        final Iterator<Integer> iter = s.iterator();

        while (iter.hasNext()) {
            final Integer v = iter.next();
            seen.add(v);

            if (v == 10) {
                s.close();
            }
        }

        // base: [1, 10, 100] - the rest of the closed child was still emitted
        assertEquals(Arrays.asList(1, 10), seen);

        final List<Integer> seenInts = new ArrayList<>();
        final IntStream is = new ArrayStream<>(padded(), 1, 4).flatMapToInt(i -> IntStream.of(i, i * 10, i * 100));
        final IntIterator intIter = is.iterator();

        while (intIter.hasNext()) {
            final int v = intIter.nextInt();
            seenInts.add(v);

            if (v == 10) {
                is.close();
            }
        }

        assertEquals(Arrays.asList(1, 10), seenInts);
    }

    @Test
    public void testFlatMapFamilyUnchangedWithoutClose() {
        assertEquals(Arrays.asList(1, 10, 5, 50), new ArrayStream<>(padded(), 1, 4).flatMap(i -> i == 2 ? null : Stream.of(i, i * 10)).toList());
        assertEquals(Arrays.asList(1, 10, 2, 20), new ArrayStream<>(padded(), 1, 3).flatMap(i -> Stream.of(i, i * 10)).skip(0).toList());
        assertEquals("bBcC", new ArrayStream<>(padded(), 1, 3).flatMapToChar(i -> CharStream.of((char) ('a' + i), (char) ('A' + i))).join(""));
        assertArrayEquals(new byte[] { 1, 10, 5, 50 },
                new ArrayStream<>(padded(), 1, 4).flatMapToByte(i -> i == 2 ? null : ByteStream.of(i.byteValue(), (byte) (i * 10))).toArray());
        assertArrayEquals(new short[] { 1, 10, 2, 20 },
                new ArrayStream<>(padded(), 1, 3).flatMapToShort(i -> ShortStream.of(i.shortValue(), (short) (i * 10))).toArray());
        assertArrayEquals(new int[] { 1, 10, 5, 50 },
                new ArrayStream<>(padded(), 1, 4).flatMapToInt(i -> i == 2 ? IntStream.empty() : IntStream.of(i, i * 10)).toArray());
        assertArrayEquals(new long[] { 1, 10, 2, 20 }, new ArrayStream<>(padded(), 1, 3).flatMapToLong(i -> LongStream.of(i, i * 10L)).toArray());
        assertArrayEquals(new float[] { 1, 10, 2, 20 }, new ArrayStream<>(padded(), 1, 3).flatMapToFloat(i -> FloatStream.of(i, i * 10f)).toArray());
        assertArrayEquals(new double[] { 1, 10, 2, 20 }, new ArrayStream<>(padded(), 1, 3).flatMapToDouble(i -> DoubleStream.of(i, i * 10d)).toArray());
        assertEquals(0, new ArrayStream<>(padded(), 2, 2).flatMap(i -> Stream.of(i)).count());

        // each child is closed once it is exhausted, and the last one by the outer close
        final List<String> events = new ArrayList<>();
        final List<Integer> all = new ArrayStream<>(padded(), 1, 4).flatMap(i -> Stream.of(i).onClose(() -> events.add("child" + i))).toList();
        assertEquals(Arrays.asList(1, 2, 5), all);
        assertEquals(Arrays.asList("child1", "child2", "child5"), events);
    }

    // ---------------------------------------------------------------- dropWhile bulk terminal paths (PERF)

    @Test
    public void testDropWhileCountTestsOnlyThePrefix() {
        final AtomicInteger calls = new AtomicInteger();

        assertEquals(4, range().dropWhile(x -> {
            calls.incrementAndGet();
            return x < 3;
        }).count());

        // 1 and 2 are dropped, 5 ends the prefix; 3, 1, 4 are never tested
        assertEquals(3, calls.get());

        assertEquals(0, range().dropWhile(x -> true).count());
        assertEquals(6, range().dropWhile(x -> false).count());
        assertEquals(0, new ArrayStream<>(padded(), 3, 3).dropWhile(x -> false).count());
    }

    @Test
    public void testDropWhileToListAndToArray() {
        final AtomicInteger calls = new AtomicInteger();

        final List<Integer> list = range().dropWhile(x -> {
            calls.incrementAndGet();
            return x < 3;
        }).toList();

        assertEquals(Arrays.asList(5, 3, 1, 4), list);
        assertEquals(3, calls.get());
        list.add(9); // mutable
        assertEquals(5, list.size());

        assertArrayEquals(new Object[] { 5, 3, 1, 4 }, range().dropWhile(x -> x < 3).toArray());
        assertEquals(Object[].class, range().dropWhile(x -> x < 3).toArray().getClass());
        assertArrayEquals(new Integer[] { 5, 3, 1, 4 }, range().dropWhile(x -> x < 3).toArray(Integer[]::new));

        assertEquals(new ArrayList<>(), range().dropWhile(x -> true).toList());
        assertArrayEquals(new Object[0], range().dropWhile(x -> true).toArray());
        assertEquals(Arrays.asList(1, 2, 5, 3, 1, 4), range().dropWhile(x -> false).toList());
        assertArrayEquals(new Object[] { 1, 2, 5, 3, 1, 4 }, range().dropWhile(x -> false).toArray());

        // the sorted state survives, and a skip downstream still sees the dropped view
        assertEquals(Arrays.asList(3, 4), Stream.of(1, 2, 3, 4).sorted().dropWhile(x -> x < 2).skip(1).toList());
        assertEquals(1, Stream.of(1, 2, 3, 4).sorted().dropWhile(x -> x < 2).skip(2).count());
    }

    @Test
    public void testDropWhileIteratorBulkAfterPartialConsumption() {
        ObjIteratorEx<Integer> it = range().dropWhile(x -> x < 3).iteratorEx();
        assertEquals(5, it.next());
        assertEquals(Arrays.asList(3, 1, 4), it.toList());
        assertFalse(it.hasNext());
        assertEquals(0, it.count());
        assertEquals(new ArrayList<>(), it.toList());

        // long enough: filled in place with the null terminator after the copied elements
        it = range().dropWhile(x -> x < 3).iteratorEx();
        it.next();
        final Integer[] a = { 7, 7, 7, 7, 7 };
        assertSame(a, it.toArray(a));
        assertArrayEquals(new Integer[] { 3, 1, 4, null, 7 }, a);
        assertFalse(it.hasNext());

        // too short: a new array of the same runtime type
        it = range().dropWhile(x -> x < 3).iteratorEx();
        final Integer[] small = new Integer[1];
        final Integer[] r = it.toArray(small);
        assertNotSame(small, r);
        assertEquals(Integer[].class, r.getClass());
        assertArrayEquals(new Integer[] { 5, 3, 1, 4 }, r);

        // exact length
        it = range().dropWhile(x -> x < 3).iteratorEx();
        final Integer[] exact = new Integer[4];
        assertSame(exact, it.toArray(exact));
        assertArrayEquals(new Integer[] { 5, 3, 1, 4 }, exact);

        it = range().dropWhile(x -> x < 3).iteratorEx();
        it.next();
        it.next();
        assertEquals(2, it.count());
        assertFalse(it.hasNext());

        // nothing left: only the null terminator is written
        it = range().dropWhile(x -> true).iteratorEx();
        final Integer[] b = { 7, 7 };
        assertSame(b, it.toArray(b));
        assertNull(b[0]);
        assertEquals(7, b[1]);

        final ObjIteratorEx<Integer> it2 = range().dropWhile(x -> x < 3).iteratorEx();
        assertThrows(NullPointerException.class, () -> it2.toArray((Integer[]) null));
        assertEquals(Arrays.asList(5, 3, 1, 4), it2.toList()); // rejected before consuming anything
    }

    @Test
    public void testDropWhileIteratorToArrayStoreFailureConsumesNothing() {
        // The bulk copy fails before the cursor moves (as ObjIteratorEx.of(array).toArray(A[]) does); the inherited
        // toList().toArray(a) used to drain the iterator first, losing the remaining elements.
        final ObjIteratorEx<Integer> it = range().dropWhile(x -> x < 3).iteratorEx();
        it.next();
        assertThrows(ArrayStoreException.class, () -> it.toArray(new String[0]));
        assertEquals(Arrays.asList(3, 1, 4), it.toList());

        final ObjIteratorEx<Integer> it2 = range().dropWhile(x -> x < 3).iteratorEx();
        assertThrows(ArrayStoreException.class, () -> it2.toArray(new String[10]));
        assertEquals(Arrays.asList(5, 3, 1, 4), it2.toList());
    }

    // ---------------------------------------------------------------- presized toList (PERF)

    @Test
    public void testMapToList() {
        final AtomicInteger calls = new AtomicInteger();
        final List<String> list = range().map(x -> {
            calls.incrementAndGet();
            return "v" + x;
        }).toList();

        assertEquals(Arrays.asList("v1", "v2", "v5", "v3", "v1", "v4"), list);
        assertEquals(6, calls.get());
        assertEquals(ArrayList.class, list.getClass());
        list.add("x"); // mutable

        assertEquals(new ArrayList<>(), new ArrayStream<>(padded(), 2, 2).map(x -> x).toList());
        assertEquals(Arrays.asList(null, null), Stream.of(1, 2).map(x -> null).toList());

        final ObjIteratorEx<Integer> it = range().map(x -> x * 10).iteratorEx();
        assertEquals(10, it.next());
        assertEquals(20, it.next());
        assertEquals(Arrays.asList(50, 30, 10, 40), it.toList());
        assertFalse(it.hasNext());
        assertEquals(new ArrayList<>(), it.toList());
    }

    @Test
    public void testOnEachToList() {
        final List<Integer> seen = new ArrayList<>();
        final List<Integer> list = range().onEach(seen::add).toList();

        assertEquals(Arrays.asList(1, 2, 5, 3, 1, 4), list);
        assertEquals(list, seen);
        list.add(9); // mutable

        seen.clear();
        final ObjIteratorEx<Integer> it = range().onEach(seen::add).iteratorEx();
        assertEquals(1, it.next());
        assertEquals(Arrays.asList(2, 5, 3, 1, 4), it.toList());
        assertEquals(Arrays.asList(1, 2, 5, 3, 1, 4), seen);
        assertFalse(it.hasNext());
    }

    @Test
    public void testStepToList() {
        final Integer[] a = new Integer[12];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        for (int from = 0; from <= 3; from++) {
            for (int to = from; to <= a.length; to++) {
                for (int step = 1; step <= 14; step++) {
                    final List<Integer> expected = new ArrayList<>();

                    for (int i = from; i < to; i += step) {
                        expected.add(a[i]);
                    }

                    final String msg = "from=" + from + ", to=" + to + ", step=" + step;
                    assertEquals(expected, new ArrayStream<>(a, from, to).step(step).toList(), msg);
                    assertEquals(expected, Arrays.asList(new ArrayStream<>(a, from, to).step(step).toArray(Integer[]::new)), msg);

                    if (step > 1 && expected.size() > 1) {
                        final ObjIteratorEx<Integer> it = new ArrayStream<>(a, from, to).step(step).iteratorEx();
                        assertEquals(expected.get(0), it.next(), msg);
                        assertEquals(expected.subList(1, expected.size()), it.toList(), msg);
                        assertFalse(it.hasNext(), msg);
                    }
                }
            }
        }

        assertEquals(Collections.singletonList(0), new ArrayStream<>(a).step(Long.MAX_VALUE).toList());
        assertEquals(Arrays.asList(0, 11), new ArrayStream<>(a).step(11).toList());
    }

    @Test
    public void testTopToList() {
        final List<Integer> top = range().top(3, Comparator.naturalOrder()).toList();
        final List<Integer> sorted = new ArrayList<>(top);
        Collections.sort(sorted);
        assertEquals(Arrays.asList(3, 4, 5), sorted);
        assertEquals(ArrayList.class, top.getClass());
        top.add(9); // mutable
        assertEquals(4, top.size());

        // partially consumed: only the remaining selected elements
        ObjIteratorEx<Integer> it = range().top(3, Comparator.naturalOrder()).iteratorEx();
        final Integer first = it.next();
        final List<Integer> rest = it.toList();
        assertEquals(2, rest.size());
        rest.add(first);
        Collections.sort(rest);
        assertEquals(Arrays.asList(3, 4, 5), rest);
        assertFalse(it.hasNext());
        assertEquals(new ArrayList<>(), it.toList());
        assertEquals(0, it.count());

        // the list handed over is not shared with the iterator
        it = range().top(2, Comparator.naturalOrder()).iteratorEx();
        final List<Integer> handed = it.toList();
        handed.clear();
        assertFalse(it.hasNext());
        assertEquals(new ArrayList<>(), it.toList());

        // a closed stream's iterator yields nothing
        final Stream<Integer> s = range().top(2, Comparator.naturalOrder());
        final ObjIteratorEx<Integer> closedIt = s.iteratorEx();
        s.close();
        assertEquals(new ArrayList<>(), closedIt.toList());

        // comparator failure: propagates and the stream is closed
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> failing = range().onClose(closed::incrementAndGet).top(2, (a, b) -> {
            throw new IllegalStateException("boom");
        });
        assertThrows(IllegalStateException.class, failing::toList);
        assertEquals(1, closed.get());

        // n >= size and the sorted shortcut stay array views
        assertEquals(Arrays.asList(1, 2, 5, 3, 1, 4), range().top(6, Comparator.naturalOrder()).toList());
        assertEquals(Arrays.asList(4, 5), Stream.of(1, 2, 3, 4, 5).sorted().top(2, Comparator.naturalOrder()).toList());
    }

    // ---------------------------------------------------------------- mapFirst advance (DESIGN simplification)

    @Test
    public void testMapFirstIteratorAdvance() {
        final AtomicInteger calls = new AtomicInteger();

        ObjIteratorEx<Integer> it = range().mapFirst(x -> {
            calls.incrementAndGet();
            return x + 100;
        }).iteratorEx();

        it.advance(0);
        it.advance(-3);
        assertEquals(0, calls.get());
        assertEquals(1, it.next() - 100);
        assertEquals(1, calls.get());

        it.advance(2); // skips 2, 5
        assertEquals(3, it.next());
        it.advance(Long.MAX_VALUE);
        assertFalse(it.hasNext());
        it.advance(1);
        assertFalse(it.hasNext());
        assertEquals(1, calls.get());

        calls.set(0);
        it = range().mapFirst(x -> {
            calls.incrementAndGet();
            return x + 100;
        }).iteratorEx();
        it.advance(2); // the first element is skipped, but its mapper still runs once, as next() would run it
        assertEquals(1, calls.get());
        assertEquals(5, it.next());

        for (int n = 1; n <= 7; n++) {
            final ObjIteratorEx<Integer> iter = range().mapFirst(x -> x + 100).iteratorEx();
            iter.advance(n);
            final List<Integer> rest = iter.toList();
            assertEquals(Arrays.asList(1, 2, 5, 3, 1, 4).subList(Math.min(n, 6), 6), rest, "n=" + n);
        }

        it = range().mapFirst(x -> x + 100).iteratorEx();
        it.advance(1);
        assertEquals(5, it.count());
        assertEquals(6, range().mapFirst(x -> x + 100).count());
    }

    // ---------------------------------------------------------------- constructor (DESIGN: redundant try/catch removed)

    @Test
    public void testRangeConstructorFailureRunsCloseHandlersOnce() {
        final AtomicInteger closed = new AtomicInteger();

        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayStream<>(padded(), 3, 2, handler(closed)));
        assertEquals(1, closed.get());

        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayStream<>(padded(), -1, 2, false, null, handler(closed)));
        assertEquals(2, closed.get());

        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayStream<>((Integer[]) null, 0, 1, handler(closed)));
        assertEquals(3, closed.get());

        // a null array is treated as having length zero
        assertEquals(0, new ArrayStream<>((Integer[]) null, 0, 0).count());

        try (Stream<Integer> s = new ArrayStream<>(padded(), 1, 3, handler(closed))) {
            assertEquals(Arrays.asList(1, 2), s.toList());
        }

        assertEquals(4, closed.get());
    }

    /** LocalRunnable.wrap is one-shot, so every stream gets its own wrapper. */
    private static List<LocalRunnable> handler(final AtomicInteger closed) {
        return Collections.singletonList(LocalRunnable.wrap((Runnable) closed::incrementAndGet));
    }
}
