package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.TriFunction;

/**
 * Deep review 2026-11-30, group G15 (IteratorStream): mapFirst count/skip, mapLast/mapLastOrElse/onLast, slidingMap and
 * split(Predicate, ..) after a failing source or callback (manual iteration that retries), takeLast(n).count().
 */
public class DeepReview20261130G15Test extends TestBase {

    /** A source whose hasNext() (mode 0) or next() (mode 1) throws once, on its {@code failAt}-th call, without consuming anything. */
    private static final class FlakySource<T> implements Iterator<T> {
        private final Iterator<T> iter;
        private final int mode;
        private final int failAt;
        private int hasNextCalls = 0;
        private int nextCalls = 0;
        private boolean thrown = false;

        FlakySource(final List<T> list, final int mode, final int failAt) {
            this.iter = list.iterator();
            this.mode = mode;
            this.failAt = failAt;
        }

        @Override
        public boolean hasNext() {
            if (mode == 0 && hasNextCalls++ == failAt && !thrown) {
                thrown = true;
                throw new IllegalStateException("flaky hasNext");
            }

            return iter.hasNext();
        }

        @Override
        public T next() {
            if (mode == 1 && nextCalls++ == failAt && !thrown) {
                thrown = true;
                throw new IllegalStateException("flaky next");
            }

            return iter.next();
        }
    }

    /** Reads the iterator to its end; a call that fails with the injected IllegalStateException is simply made again. */
    private static List<Object> drainWithRetry(final Iterator<?> iter) {
        final List<Object> result = new ArrayList<>();
        int failures = 0;

        while (true) {
            final boolean hasNext;

            try {
                hasNext = iter.hasNext();
            } catch (final IllegalStateException e) {
                assertTrue(++failures <= 2, "the injected failure must surface at most once");
                continue;
            }

            if (!hasNext) {
                break;
            }

            try {
                result.add(iter.next());
            } catch (final IllegalStateException e) {
                assertTrue(++failures <= 2, "the injected failure must surface at most once");
            }
        }

        return result;
    }

    private static List<Integer> range(final int len) {
        final List<Integer> list = new ArrayList<>();

        for (int i = 0; i < len; i++) {
            list.add(i);
        }

        return list;
    }

    /**
     * For every source length 0..7 and every position of a single source failure: the stage, read with retries, yields
     * what it yields without any failure.
     */
    private static void assertRetrySafe(final String name, final Function<Stream<Integer>, Stream<?>> op) {
        for (int len = 0; len <= 7; len++) {
            final List<Integer> in = range(len);
            final List<Object> expected = new ArrayList<>(op.apply(new IteratorStream<>(in.iterator())).toList());

            for (int mode = 0; mode < 2; mode++) {
                for (int failAt = 0; failAt <= 2 * len + 3; failAt++) {
                    try (Stream<?> s = op.apply(new IteratorStream<>(new FlakySource<>(in, mode, failAt)))) {
                        assertEquals(expected, drainWithRetry(s.iteratorEx()),
                                name + ": in=" + in + ", " + (mode == 0 ? "hasNext" : "next") + " call " + failAt + " fails once");
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // mapFirst / onFirst
    // ---------------------------------------------------------------------------------------------------------------

    // G15-1: the remaining count of Long.MAX_VALUE plus the first element wrapped to Long.MIN_VALUE.
    @Test
    public void testMapFirstCountThatDoesNotFitThrowsArithmeticException() {
        assertThrows(ArithmeticException.class, () -> Stream.of(1, 2).cycled(1L << 62).mapFirst(x -> x).count());
        assertThrows(ArithmeticException.class, () -> Stream.of(1, 2).cycled(1L << 62).onFirst(x -> {
        }).count());

        // the largest count that fits is still returned
        assertEquals(Long.MAX_VALUE, Stream.of(1).cycled(Long.MAX_VALUE).mapFirst(x -> x).count());
    }

    // G15-1: skip(n) in front of count() is applied before the total is computed, as without mapFirst (the wrapped
    // total made it 0).
    @Test
    public void testMapFirstSkipCountOfHugeCycle() {
        assertEquals(Long.MAX_VALUE - 4, Stream.of(1, 2).cycled(1L << 62).mapFirst(x -> x).skip(5).count());
        assertEquals(Long.MAX_VALUE - 4, Stream.of(1, 2).cycled(1L << 62).skip(5).count());
        assertEquals(Long.MAX_VALUE, Stream.of(1, 2).cycled(1L << 62).mapFirst(x -> x).skip(1).count());
        assertEquals(Long.MAX_VALUE - 6, Stream.of(1, 2).cycled(1L << 62).mapFirst(x -> x).skip(3).skip(4).count());
    }

    @Test
    public void testMapFirstCountAndSkipApplyMapperExactlyOnce() {
        for (int len = 0; len <= 6; len++) {
            final List<Integer> in = range(len);

            for (int kind = 0; kind < 2; kind++) {
                for (int skip = 0; skip <= len + 1; skip++) {
                    final AtomicInteger mapped = new AtomicInteger();
                    final Function<Integer, Integer> mapper = x -> {
                        mapped.incrementAndGet();
                        return x + 100;
                    };

                    final List<Integer> expected = new ArrayList<>(in);

                    if (len > 0) {
                        expected.set(0, 100);
                    }

                    final List<Integer> expectedRest = expected.subList(Math.min(skip, len), len);

                    assertEquals(expectedRest, source(in, kind).mapFirst(mapper).skip(skip).toList());
                    assertEquals(len == 0 ? 0 : 1, mapped.getAndSet(0), "toList, len=" + len + ", skip=" + skip);

                    assertEquals(expectedRest.size(), source(in, kind).mapFirst(mapper).skip(skip).count());
                    assertEquals(len == 0 ? 0 : 1, mapped.getAndSet(0), "count, len=" + len + ", skip=" + skip);

                    assertEquals(len, source(in, kind).mapFirst(mapper).count());
                    assertEquals(len == 0 ? 0 : 1, mapped.getAndSet(0));

                    // a terminal count behind skipLast is passed on as a terminal count
                    assertEquals(Math.max(0, len - 2), source(in, kind).skipLast(2).mapFirst(mapper).count());
                    assertEquals(len <= 2 ? 0 : 1, mapped.getAndSet(0));
                    assertEquals(Math.max(0, Math.max(0, len - 2) - skip), source(in, kind).skipLast(2).mapFirst(mapper).skip(skip).count());
                    mapped.set(0);
                }
            }
        }
    }

    private static Stream<Integer> source(final List<Integer> in, final int kind) {
        return kind == 0 ? new IteratorStream<>(new ArrayList<>(in).iterator()) : new IteratorStream<>(ObjIteratorEx.of(in.toArray(new Integer[0])));
    }

    // G15-2: after the first element, mapFirst's advance is the upstream's, so skip(n) no longer walks an array-backed
    // (failure-atomic) source element by element.
    @Test
    public void testMapFirstSkipUsesBulkAdvanceAfterTheFirstElement() {
        final Integer[] a = new Integer[10_000];
        Arrays.setAll(a, i -> i);

        final AtomicInteger reads = new AtomicInteger();
        final ObjIteratorEx<Integer> array = ObjIteratorEx.of(a);
        final ObjIteratorEx<Integer> counting = new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return array.hasNext();
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return array.next();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                array.advance(n);
            }
        };

        final AtomicInteger mapped = new AtomicInteger();

        assertEquals(Arrays.asList(9_997, 9_998, 9_999), new IteratorStream<>(counting).mapFirst(x -> {
            mapped.incrementAndGet();
            return x;
        }).skip(9_997).toList());
        assertEquals(1, mapped.get());
        // the first element, at most 1024 more until skip re-checks, and the 3 emitted ones
        assertTrue(reads.get() <= 1 + 1024 + 3, "source reads: " + reads.get());

        try (Stream<Integer> s = new IteratorStream<>(ObjIteratorEx.of(a)).mapFirst(x -> x)) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();
            assertFalse(iter.supportsFailureAtomicAdvance()); // the first element still has to go through the mapper
            assertEquals(0, iter.next());
            assertTrue(iter.supportsFailureAtomicAdvance());
        }

        try (Stream<Integer> s = new IteratorStream<>(Arrays.asList(a).iterator()).mapFirst(x -> x)) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();
            iter.next();
            assertFalse(iter.supportsFailureAtomicAdvance()); // a plain iterator is not failure-atomic
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // mapLast / mapLastOrElse / onLast
    // ---------------------------------------------------------------------------------------------------------------

    // G15-3: the element pulled by next() was dropped when the look-ahead hasNext() of the source failed.
    @Test
    public void testMapLastKeepsThePulledElementWhenTheLookAheadFails() {
        assertRetrySafe("mapLast", s -> s.mapLast(x -> x + 100));
        assertRetrySafe("mapLastOrElse", s -> s.mapLastOrElse(x -> x + 100, x -> x - 100));
        assertRetrySafe("onLast", s -> s.onLast(x -> {
        }));

        // the documented example of the defect: one element, the look-ahead after it fails once
        try (Stream<Integer> s = new IteratorStream<>(new FlakySource<>(Arrays.asList(7), 0, 1)).mapLast(x -> x + 100)) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            assertThrows(IllegalStateException.class, iter::next);
            assertTrue(iter.hasNext());
            assertEquals(107, iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    public void testMapLastResultsAndCallbacks() {
        for (int len = 0; len <= 5; len++) {
            final List<Integer> in = range(len);
            final List<Integer> expected = new ArrayList<>(in);
            final List<String> expectedOrElse = new ArrayList<>();

            for (int i = 0; i < len; i++) {
                expectedOrElse.add((i == len - 1 ? "last" : "else") + i);
            }

            if (len > 0) {
                expected.set(len - 1, len - 1 + 100);
            }

            final AtomicInteger lastCalls = new AtomicInteger();

            assertEquals(expected, new IteratorStream<>(in.iterator()).mapLast(x -> {
                lastCalls.incrementAndGet();
                return x + 100;
            }).toList());
            assertEquals(len == 0 ? 0 : 1, lastCalls.get());
            assertEquals(expectedOrElse, new IteratorStream<>(in.iterator()).mapLastOrElse(x -> "last" + x, x -> "else" + x).toList());
            assertEquals(len, new IteratorStream<>(in.iterator()).mapLast(x -> x + 100).count());

            // next() without hasNext()
            try (Stream<Integer> s = new IteratorStream<>(in.iterator()).mapLast(x -> x + 100)) {
                final ObjIteratorEx<Integer> iter = s.iteratorEx();

                for (int i = 0; i < len; i++) {
                    assertEquals(expected.get(i), iter.next());
                }

                assertThrows(NoSuchElementException.class, iter::next);
                assertFalse(iter.hasNext());
            }
        }

        // null elements, also as the last one
        assertEquals(Arrays.asList(null, 1, "last:null"),
                new IteratorStream<Object>(Arrays.<Object> asList(null, 1, null).iterator()).mapLast(x -> "last:" + x).toList());
        assertEquals(Arrays.asList("else:null", "last:null"),
                new IteratorStream<Object>(Arrays.<Object> asList(null, null).iterator()).mapLastOrElse(x -> "last:" + x, x -> "else:" + x).toList());
    }

    // a failing mapper consumes its element, as before: the traversal continues with the next one / reports the end
    @Test
    public void testMapLastMapperFailure() {
        try (Stream<Integer> s = new IteratorStream<>(Arrays.asList(1, 2).iterator()).mapLast(x -> {
            throw new UnsupportedOperationException("last");
        })) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();
            assertEquals(1, iter.next());
            assertTrue(iter.hasNext());
            assertThrows(UnsupportedOperationException.class, iter::next);
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }

        try (Stream<String> s = new IteratorStream<>(Arrays.asList(1, 2, 3).iterator()).mapLastOrElse(x -> "last" + x, x -> {
            if (x == 1) {
                throw new UnsupportedOperationException("else");
            }

            return "else" + x;
        })) {
            final ObjIteratorEx<String> iter = s.iteratorEx();
            assertThrows(UnsupportedOperationException.class, iter::next);
            assertEquals("else2", iter.next());
            assertEquals("last3", iter.next());
            assertFalse(iter.hasNext());
        }
    }

    // G15-3: the look-ahead result is reused, so the source's hasNext() runs once per element (it ran twice).
    @Test
    public void testMapLastAsksTheSourceOncePerElement() {
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final Iterator<Integer> list = range(100).iterator();
        final Iterator<Integer> counting = new Iterator<>() {
            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                return list.hasNext();
            }

            @Override
            public Integer next() {
                return list.next();
            }
        };

        final List<Integer> result = new ArrayList<>();

        try (Stream<Integer> s = new IteratorStream<>(counting).mapLast(x -> -x)) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();

            while (iter.hasNext()) {
                result.add(iter.next());
            }

            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
        }

        assertEquals(100, result.size());
        assertEquals(-99, result.get(99));
        assertEquals(101, hasNextCalls.get()); // one per element and the one that reported the end
    }

    // ---------------------------------------------------------------------------------------------------------------
    // slidingMap
    // ---------------------------------------------------------------------------------------------------------------

    // G15-4: without ignoreNotPaired, the first element(s) of a window were dropped when a later read of the same window
    // failed, so the retried next() returned a shifted window.
    @Test
    public void testSlidingMapKeepsTheElementsAlreadyReadWhenTheSourceFails() {
        for (int increment = 1; increment <= 5; increment++) {
            final int inc = increment;

            for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                assertRetrySafe("slidingMap(" + inc + ", " + ignoreNotPaired + ", BiFunction)", s -> s.slidingMap(inc, ignoreNotPaired, (a, b) -> a + "," + b));
                assertRetrySafe("slidingMap(" + inc + ", " + ignoreNotPaired + ", TriFunction)",
                        s -> s.slidingMap(inc, ignoreNotPaired, (a, b, c) -> a + "," + b + "," + c));
            }
        }

        try (Stream<String> s = new IteratorStream<>(new FlakySource<>(Arrays.asList(1, 2, 3, 4), 1, 1)).slidingMap(2, false, (a, b) -> a + "," + b)) {
            final ObjIteratorEx<String> iter = s.iteratorEx();
            assertThrows(IllegalStateException.class, iter::next); // 1 was read, reading 2 failed
            assertTrue(iter.hasNext());
            assertEquals("1,2", iter.next());
            assertEquals("3,4", iter.next());
            assertFalse(iter.hasNext());
        }
    }

    // the results (also for null elements, which the window buffers must not confuse with "nothing read")
    @Test
    public void testSlidingMapResults() {
        final List<Integer> in = Arrays.asList(null, 1, null, null, 4);

        final BiFunction<Integer, Integer, String> pair = (a, b) -> a + "," + b;
        final TriFunction<Integer, Integer, Integer, String> triple = (a, b, c) -> a + "," + b + "," + c;

        assertEquals(Arrays.asList("null,1", "1,null", "null,null", "null,4"), new IteratorStream<>(in.iterator()).slidingMap(1, false, pair).toList());
        assertEquals(Arrays.asList("null,1", "null,null", "4,null"), new IteratorStream<>(in.iterator()).slidingMap(2, false, pair).toList());
        assertEquals(Arrays.asList("null,1", "null,4"), new IteratorStream<>(in.iterator()).slidingMap(3, false, pair).toList());
        assertEquals(Arrays.asList("null,1,null", "1,null,null", "null,null,4"), new IteratorStream<>(in.iterator()).slidingMap(1, false, triple).toList());
        assertEquals(Arrays.asList("null,1,null", "null,null,4"), new IteratorStream<>(in.iterator()).slidingMap(2, false, triple).toList());
        assertEquals(Arrays.asList("null,1,null", "null,4,null"), new IteratorStream<>(in.iterator()).slidingMap(3, false, triple).toList());
        assertEquals(Arrays.asList("null,1,null", "4,null,null"), new IteratorStream<>(in.iterator()).slidingMap(4, false, triple).toList());
        assertEquals(Arrays.asList("null,null,null"),
                new IteratorStream<>(Collections.<Integer> singletonList(null).iterator()).slidingMap(1, false, triple).toList());
        assertEquals(Arrays.asList("null,null"),
                new IteratorStream<>(Collections.<Integer> singletonList(null).iterator()).slidingMap(1, false, pair).toList());

        // a failing mapper consumes its window, as before
        try (Stream<String> s = new IteratorStream<>(Arrays.asList(1, 2, 3).iterator()).slidingMap(1, false, (a, b) -> {
            if (a == 1) {
                throw new UnsupportedOperationException();
            }

            return a + "," + b;
        })) {
            final ObjIteratorEx<String> iter = s.iteratorEx();
            assertThrows(UnsupportedOperationException.class, iter::next);
            assertEquals("2,3", iter.next());
            assertFalse(iter.hasNext());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // split(Predicate, ..)
    // ---------------------------------------------------------------------------------------------------------------

    // G15-5: a group in progress was a local of next(), so a source failure in the middle of it lost the elements
    // already read: the retried next() returned a truncated group.
    @Test
    public void testSplitByPredicateContinuesTheGroupAfterASourceFailure() {
        assertRetrySafe("split(Predicate)", s -> s.split(x -> x % 3 == 0));
        assertRetrySafe("split(Predicate) pairs", s -> s.split(x -> x / 2 % 2 == 0));
        assertRetrySafe("split(Predicate, Supplier)", s -> s.split(x -> x / 3 % 2 == 0, () -> new ArrayList<>()));
        assertRetrySafe("split(Predicate, Collector)", s -> s.split(x -> x / 2 % 2 == 0, Collectors.toList()));
        assertRetrySafe("split(Predicate, Collector) joining", s -> s.split(x -> x / 3 % 2 == 0, Collectors.mapping(String::valueOf, Collectors.joining("-"))));

        try (Stream<List<Integer>> s = new IteratorStream<>(new FlakySource<>(Arrays.asList(0, 1, 2), 0, 3)).split(x -> x % 3 == 0)) {
            final ObjIteratorEx<List<Integer>> iter = s.iteratorEx();
            assertEquals(Arrays.asList(0), iter.next());
            assertThrows(IllegalStateException.class, iter::next); // 1 and 2 were read, the hasNext() after them failed
            assertTrue(iter.hasNext());
            assertEquals(Arrays.asList(1, 2), iter.next());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    // G15-5: also after a failing predicate or accumulation; the predicate is still evaluated once per element when it
    // does not fail, and an element whose test failed is tested again, not skipped.
    @Test
    public void testSplitByPredicateContinuesTheGroupAfterACallbackFailure() {
        for (int len = 0; len <= 7; len++) {
            final List<Integer> in = range(len);
            final List<List<Integer>> expected = new IteratorStream<>(in.iterator()).split(x -> x / 2 % 2 == 0).toList();

            for (int failAt = 0; failAt < len; failAt++) {
                final int fail = failAt;

                // the predicate fails once, for element failAt
                final boolean[] thrown = { false };
                final List<Integer> tested = new ArrayList<>();

                try (Stream<List<Integer>> s = new IteratorStream<>(in.iterator()).split(x -> {
                    if (x == fail && !thrown[0]) {
                        thrown[0] = true;
                        throw new IllegalStateException("flaky predicate");
                    }

                    tested.add(x);
                    return x / 2 % 2 == 0;
                })) {
                    assertEquals(expected, drainWithRetry(s.iteratorEx()), "predicate fails for " + fail + " of " + in);
                    assertEquals(in, tested);
                }

                // the same through a collector
                thrown[0] = false;

                try (Stream<List<Integer>> s = new IteratorStream<>(in.iterator()).split(x -> {
                    if (x == fail && !thrown[0]) {
                        thrown[0] = true;
                        throw new IllegalStateException("flaky predicate");
                    }

                    return x / 2 % 2 == 0;
                }, Collectors.toList())) {
                    assertEquals(expected, drainWithRetry(s.iteratorEx()), "predicate fails for " + fail + " of " + in);
                }

                // adding element failAt to its group fails once: the element is added by the retry, once
                thrown[0] = false;

                try (Stream<ArrayList<Integer>> s = new IteratorStream<>(in.iterator()).split(x -> x / 2 % 2 == 0, () -> new ArrayList<Integer>() {
                    private static final long serialVersionUID = 1L;

                    @Override
                    public boolean add(final Integer e) {
                        if (e == fail && !thrown[0]) {
                            thrown[0] = true;
                            throw new IllegalStateException("flaky add");
                        }

                        return super.add(e);
                    }
                })) {
                    assertEquals(expected, drainWithRetry(s.iteratorEx()), "add fails for " + fail + " of " + in);
                }
            }
        }
    }

    @Test
    public void testSplitByPredicateResults() {
        assertEquals(Arrays.asList(Arrays.asList(1, 3, 5), Arrays.asList(2, 4, 6), Arrays.asList(7, 9)),
                new IteratorStream<>(Arrays.asList(1, 3, 5, 2, 4, 6, 7, 9).iterator()).split(x -> x % 2 == 0).toList());
        assertEquals(Arrays.asList("1,3,5", "2,4,6", "7,9"),
                new IteratorStream<>(Arrays.asList("1", "3", "5", "2", "4", "6", "7", "9").iterator())
                        .split(x -> Integer.parseInt(x) % 2 == 0, Collectors.joining(","))
                        .toList());
        assertEquals(Arrays.asList(Arrays.asList((Integer) null), Arrays.asList(1, 2), Arrays.asList(null, null)),
                new IteratorStream<>(Arrays.asList(null, 1, 2, null, null).iterator()).split(x -> x == null).toList());
        assertEquals(0, new IteratorStream<>(Collections.<Integer> emptyIterator()).split(x -> true).count());

        // the predicate runs exactly once per element, in encounter order
        final List<Integer> tested = new ArrayList<>();
        assertEquals(4, new IteratorStream<>(range(7).iterator()).split(x -> {
            tested.add(x);
            return x / 2 % 2 == 0;
        }).count());
        assertEquals(range(7), tested);

        // a null container supplied by a collector is a container like any other
        assertEquals(Arrays.asList("done", "done"),
                new IteratorStream<>(Arrays.asList(1, 2).iterator()).split(x -> x == 1, java.util.stream.Collector.of(() -> null, (c, x) -> {
                }, (a, b) -> a, c -> "done")).toList());

        // a supplier returning null fails each time it is asked, without consuming the source
        try (Stream<List<Integer>> s = new IteratorStream<>(Arrays.asList(1, 2).iterator()).split(x -> x == 1, () -> null)) {
            final ObjIteratorEx<List<Integer>> iter = s.iteratorEx();
            assertThrows(NullPointerException.class, iter::next);
            assertTrue(iter.hasNext());
            assertThrows(NullPointerException.class, iter::next);
        }
    }

    // a group whose finisher throws is dropped, as before: the next call returns the following group
    @Test
    public void testSplitByPredicateFinisherFailureDropsTheGroup() {
        final boolean[] thrown = { false };

        try (Stream<String> s = new IteratorStream<>(Arrays.asList(1, 1, 2, 2, 3).iterator()).split(x -> x % 2 == 0,
                Collectors.collectingAndThen(Collectors.toList(), l -> {
                    if (!thrown[0]) {
                        thrown[0] = true;
                        throw new UnsupportedOperationException("finisher");
                    }

                    return l.toString();
                }))) {
            final ObjIteratorEx<String> iter = s.iteratorEx();
            assertThrows(UnsupportedOperationException.class, iter::next);
            assertEquals("[2, 2]", iter.next());
            assertEquals("[3]", iter.next());
            assertFalse(iter.hasNext());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // takeLast(n).count()
    // ---------------------------------------------------------------------------------------------------------------

    // G15-6: a terminal count no longer reads the tail into the ring buffer: a source that knows its size is not read.
    @Test
    public void testTakeLastTerminalCountDoesNotBufferTheTail() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger counts = new AtomicInteger();
        final ObjIteratorEx<Integer> array = ObjIteratorEx.of(range(1000).toArray(new Integer[0]));
        final ObjIteratorEx<Integer> sized = new ObjIteratorEx<>() {
            @Override
            public boolean hasNext() {
                return array.hasNext();
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return array.next();
            }

            @Override
            public long count() {
                counts.incrementAndGet();
                return array.count();
            }
        };

        assertEquals(300, new IteratorStream<>(sized).takeLast(300).count());
        assertEquals(0, reads.get());
        assertEquals(1, counts.get());
    }

    @Test
    public void testTakeLastCount() {
        for (int len = 0; len <= 8; len++) {
            final List<Integer> in = range(len);

            for (int n = 0; n <= 10; n++) {
                final int expected = Math.min(n, len);

                for (int kind = 0; kind < 2; kind++) {
                    assertEquals(expected, source(in, kind).takeLast(n).count(), "len=" + len + ", n=" + n);
                    assertEquals(in.subList(len - expected, len), source(in, kind).takeLast(n).toList());
                    assertEquals(Math.max(0, expected - 2), source(in, kind).takeLast(n).skip(2).count());
                    assertEquals(Math.max(0, expected - 1), source(in, kind).takeLast(n).skipLast(1).count());
                    assertEquals(expected, source(in, kind).takeLast(n).onFirst(x -> {
                    }).count());
                    assertEquals(Math.min(n, Math.max(0, len - 3)), source(in, kind).skip(3).takeLast(n).count());

                    // upstream side effects still happen for every element
                    final AtomicInteger seen = new AtomicInteger();
                    assertEquals(expected, source(in, kind).onEach(x -> seen.incrementAndGet()).takeLast(n).count());
                    assertEquals(n == 0 ? 0 : len, seen.get());
                }
            }
        }
    }

    // an iterator that was already read keeps counting what is left of the buffered tail
    @Test
    public void testTakeLastCountAfterPartialRead() {
        try (Stream<Integer> s = new IteratorStream<>(range(10).iterator()).takeLast(4)) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();
            assertEquals(6, iter.next());
            assertEquals(3, iter.countForTerminal());
            assertFalse(iter.hasNext());
        }

        try (Stream<Integer> s = new IteratorStream<>(range(10).iterator()).takeLast(4)) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();
            assertEquals(4, iter.countForTerminal());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
            assertEquals(0, iter.count());
        }

        // the ordinary count() of the iterator still goes through the buffered tail
        try (Stream<Integer> s = new IteratorStream<>(range(10).iterator()).takeLast(4)) {
            assertEquals(4, s.iteratorEx().count());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // appendIfEmpty(Supplier) re-entered from an upstream callback
    // ---------------------------------------------------------------------------------------------------------------

    // G15-8: an upstream callback (here an ifEmpty action) that re-enters the appendIfEmpty iterator while it asks the
    // source whether it is empty made the supplier run twice; the stream supplied first was replaced and never closed.
    @Test
    public void testAppendIfEmptySupplierRunsOnceWhenAnUpstreamCallbackReentersTheIterator() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbacksClosed = new AtomicInteger();
        final ObjIteratorEx<?>[] ref = new ObjIteratorEx<?>[1];

        final Stream<Integer> s = new IteratorStream<>(Collections.<Integer> emptyIterator()).ifEmpty(() -> {
            if (ref[0] != null) {
                ref[0].hasNext();
            }
        }).appendIfEmpty(() -> Stream.of(supplierCalls.incrementAndGet() * 10).onClose(fallbacksClosed::incrementAndGet));

        final ObjIteratorEx<Integer> iter = s.iteratorEx();
        ref[0] = iter;

        final List<Integer> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(Arrays.asList(10), result);
        assertEquals(1, supplierCalls.get());
        assertEquals(0, fallbacksClosed.get());

        s.close();

        assertEquals(1, supplierCalls.get());
        assertEquals(1, fallbacksClosed.get());
    }

    // G15-8: and a supplier failure seen by the re-entrant call stays the cached failure of the outer call (the outer
    // call asked the supplier again).
    @Test
    public void testAppendIfEmptySupplierFailureIsKeptWhenAnUpstreamCallbackReentersTheIterator() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ObjIteratorEx<?>[] ref = new ObjIteratorEx<?>[1];
        final Throwable[] seenByCallback = new Throwable[1];

        try (Stream<Integer> s = new IteratorStream<>(Collections.<Integer> emptyIterator()).ifEmpty(() -> {
            if (ref[0] != null) {
                try {
                    ref[0].hasNext();
                } catch (final UnsupportedOperationException e) {
                    seenByCallback[0] = e;
                }
            }
        }).appendIfEmpty(() -> {
            if (supplierCalls.incrementAndGet() == 1) {
                throw new UnsupportedOperationException("first call");
            }

            return Stream.of(1);
        })) {
            final ObjIteratorEx<Integer> iter = s.iteratorEx();
            ref[0] = iter;

            final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, iter::hasNext);
            assertSame(seenByCallback[0], e);
            assertEquals(1, supplierCalls.get());
            assertSame(e, assertThrows(UnsupportedOperationException.class, iter::hasNext));
            assertEquals(1, supplierCalls.get());
        }
    }

    // without re-entry nothing changes: the supplier runs once for an empty stream and not at all otherwise
    @Test
    public void testAppendIfEmptySupplierBasics() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger fallbacksClosed = new AtomicInteger();

        assertEquals(Arrays.asList(7, 8), new IteratorStream<>(Collections.<Integer> emptyIterator()).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return Stream.of(7, 8).onClose(fallbacksClosed::incrementAndGet);
        }).toList());
        assertEquals(1, supplierCalls.get());
        assertEquals(1, fallbacksClosed.get());

        assertEquals(Arrays.asList(1, 2), new IteratorStream<>(Arrays.asList(1, 2).iterator()).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return Stream.of(7, 8);
        }).toList());
        assertEquals(1, supplierCalls.get());

        assertEquals(0, new IteratorStream<>(Collections.<Integer> emptyIterator()).appendIfEmpty(() -> null).count());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // slidingMap / sliding: the gap skip (increment > window size) after close()
    // ---------------------------------------------------------------------------------------------------------------

    // G15-9: the gap skip had no stop check, so an iterator pulled after close() (by the pool worker of a parallel
    // downstream stage, say) kept reading the closed source for the rest of the gap - up to Integer.MAX_VALUE elements.
    @Test
    public void testGapSkipStopsAfterClose() {
        final int increment = 1_000_000;

        for (int kind = 0; kind < 6; kind++) {
            final AtomicInteger reads = new AtomicInteger();
            final Iterator<Integer> infinite = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    return reads.incrementAndGet();
                }
            };

            final Stream<Integer> src = new IteratorStream<>(infinite);
            final Stream<?> s;

            switch (kind) {
                case 0:
                    s = src.slidingMap(increment, false, (a, b) -> a);
                    break;
                case 1:
                    s = src.slidingMap(increment, true, (a, b) -> a);
                    break;
                case 2:
                    s = src.slidingMap(increment, false, (a, b, c) -> a);
                    break;
                case 3:
                    s = src.slidingMap(increment, true, (a, b, c) -> a);
                    break;
                case 4:
                    s = src.sliding(2, increment);
                    break;
                default:
                    s = src.sliding(2, increment, Collectors.toList());
                    break;
            }

            final ObjIteratorEx<?> iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            iter.next();
            final int readsBeforeClose = reads.get();
            assertTrue(readsBeforeClose <= 4);

            s.close();

            assertFalse(iter.hasNext(), "kind " + kind);
            assertTrue(reads.get() - readsBeforeClose <= 1024, "kind " + kind + ": " + (reads.get() - readsBeforeClose) + " reads after close()");
        }
    }

    // gaps longer than the check interval, and gaps that end exactly on it, give the windows the array-backed stream gives
    @Test
    public void testLargeGapResults() {
        final BiFunction<Integer, Integer, String> pair = (a, b) -> a + "," + b;
        final TriFunction<Integer, Integer, Integer, String> triple = (a, b, c) -> a + "," + b + "," + c;

        for (final int len : new int[] { 0, 1, 2, 1024, 1026, 1027, 2052, 2054, 5000 }) {
            final List<Integer> in = range(len);
            final Integer[] a = in.toArray(new Integer[0]);

            for (final int increment : new int[] { 1025, 1026, 1027, 1028, 2050, 2051, 3000 }) {
                final String msg = "len=" + len + ", increment=" + increment;

                for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                    assertEquals(Stream.of(a).slidingMap(increment, ignoreNotPaired, pair).toList(),
                            new IteratorStream<>(in.iterator()).slidingMap(increment, ignoreNotPaired, pair).toList(), msg);
                    assertEquals(Stream.of(a).slidingMap(increment, ignoreNotPaired, triple).toList(),
                            new IteratorStream<>(in.iterator()).slidingMap(increment, ignoreNotPaired, triple).toList(), msg);
                }

                assertEquals(Stream.of(a).sliding(2, increment).toList(), new IteratorStream<>(in.iterator()).sliding(2, increment).toList(), msg);
                assertEquals(Stream.of(a).sliding(3, increment, Collectors.toList()).toList(),
                        new IteratorStream<>(in.iterator()).sliding(3, increment, Collectors.toList()).toList(), msg);
                assertEquals(Stream.of(a).sliding(2, increment).count(), new IteratorStream<>(in.iterator()).sliding(2, increment).count(), msg);
                assertEquals(Stream.of(a).sliding(2, increment).skip(1).toList(), new IteratorStream<>(in.iterator()).sliding(2, increment).skip(1).toList(),
                        msg);
            }
        }

        assertEquals(Arrays.asList("0,1", "3000,3001", "6000,6001", "9000,9001"),
                new IteratorStream<>(range(10_000).iterator()).slidingMap(3000, false, pair).toList());
    }
}
