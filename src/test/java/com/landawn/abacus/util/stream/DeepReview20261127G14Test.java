package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for the deep review 2026-11-27 of {@code IteratorStream} (group G14).
 */
public class DeepReview20261127G14Test extends TestBase {

    private static Stream<Integer> iteratorStream(final Integer... a) {
        return Stream.of(Arrays.asList(a).iterator());
    }

    /** A collector without IDENTITY_FINISH whose finisher() is null: applying it must fail. */
    private static Collector<Integer, List<Integer>, List<Integer>> noFinisherCollector() {
        return new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Integer>> supplier() {
                return ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> a;
            }

            @Override
            public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                return null;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Set.of();
            }
        };
    }

    private static boolean isSorted(final Stream<?> s) {
        return ((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) (Object) s).isSorted();
    }

    // ---- top(n, comparator): the sorted-tail path keeps the sorted state (as ArrayStream.top) ----

    @Test
    public void testTopOnSortedIteratorStreamKeepsSortedState() {
        // sorted() returns an iterator-backed stream flagged sorted, so sorted().top(n) takes the sorted-tail path of
        // IteratorStream.top.
        try (Stream<Integer> sorted = Stream.of(5, 3, 1, 4, 2).sorted()) {
            assertTrue(sorted instanceof IteratorStream);
            assertTrue(isSorted(sorted));

            final Stream<Integer> top = sorted.top(3);

            assertTrue(isSorted(top));
            // sorted() of a stream already sorted by the natural order returns the stream itself.
            assertSame(top, top.sorted());
            assertEquals(Arrays.asList(3, 4, 5), top.toList());
        }
    }

    @Test
    public void testTopSortedStateMatchesArrayStream() {
        final Integer[] a = { 1, 2, 3, 4, 5 };

        try (Stream<Integer> fromArray = new ArrayStream<>(a.clone(), true, null, null).top(2);
             Stream<Integer> fromIterator = new IteratorStream<>(Arrays.asList(a).iterator(), true, null, null).top(2)) {
            assertTrue(fromArray instanceof ArrayStream);
            assertTrue(isSorted(fromArray));
            assertEquals(isSorted(fromArray), isSorted(fromIterator));
            assertEquals(fromArray.toList(), fromIterator.toList());
        }

        // A parallel iterator-backed stream inherits IteratorStream.top: its result stays parallel and keeps the sorted state.
        try (Stream<Integer> top = new IteratorStream<>(Arrays.asList(a).iterator(), true, null, null).parallel(2).top(3)) {
            assertTrue(top.isParallel());
            assertTrue(isSorted(top));
            assertEquals(Arrays.asList(3, 4, 5), top.toList());
        }
    }

    @Test
    public void testTopHeapPathIsNotMarkedSorted() {
        // Unsorted source: heap order, not sorted.
        try (Stream<Integer> top = iteratorStream(5, 3, 1, 4, 2).top(3)) {
            assertFalse(isSorted(top));
            assertNotSame(top, top.sorted());
        }

        // Sorted source, but top(..) by another comparator: heap path, not sorted.
        try (Stream<Integer> top = Stream.of(5, 3, 1, 4, 2).sorted().top(3, Comparator.reverseOrder())) {
            assertFalse(isSorted(top));
            final List<Integer> result = top.toList();
            result.sort(null);
            assertEquals(Arrays.asList(1, 2, 3), result);
        }
    }

    @Test
    public void testTopSortedTailResultIsUsableBySortedShortcuts() {
        // min(..) of a sorted stream returns its first element; with the sorted state kept it is still the minimum.
        assertEquals(3, Stream.of(5, 3, 1, 4, 2).sorted().top(3).min(Comparator.naturalOrder()).get());
        assertEquals(4, Stream.of(5, 3, 1, 4, 2).sorted().top(3).kthLargest(2, Comparator.naturalOrder()).get());
        assertEquals(Arrays.asList(5, 4, 3), Stream.of(5, 3, 1, 4, 2).sorted().top(3).reverseSorted().toList());
        // The tail of a short sorted source: all elements, still in order.
        assertEquals(Arrays.asList(1, 2), Stream.of(2, 1).sorted().top(5).sorted().toList());
    }

    // ---- sliding(..): shared SlidingIterator (correctness of the refactored path) ----

    @Test
    public void testSlidingListSetAndCollectorAgree() {
        final List<Integer> source = Arrays.asList(1, 2, null, 4, 5, null, 7);

        for (int windowSize = 1; windowSize <= 4; windowSize++) {
            for (int increment = 1; increment <= 5; increment++) {
                final List<List<Integer>> expected = Stream.of(source.toArray(new Integer[0])).sliding(windowSize, increment).toList();

                assertEquals(expected, Stream.of(source.iterator()).sliding(windowSize, increment).toList(), windowSize + "," + increment);
                assertEquals(expected, Stream.of(source.iterator()).sliding(windowSize, increment, Collectors.toList()).toList(), windowSize + "," + increment);
                assertEquals(expected, Stream.of(source.iterator()).sliding(windowSize, increment, ArrayList::new).toList(), windowSize + "," + increment);
                assertEquals(expected.size(), Stream.of(source.iterator()).sliding(windowSize, increment).count());
                assertEquals(expected.size(), Stream.of(source.iterator()).sliding(windowSize, increment, Collectors.toList()).count());
            }
        }
    }

    @Test
    public void testSlidingExamples() {
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(2, 3, 4), Arrays.asList(3, 4, 5)),
                iteratorStream(1, 2, 3, 4, 5).sliding(3, 1).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(4, 5)), iteratorStream(1, 2, 3, 4, 5).sliding(2, 3).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, null), Arrays.asList(null, 3)), iteratorStream(1, null, 3).sliding(2, 1).toList());
        // A trailing window is emitted only when it holds an element that the previous window did not.
        assertEquals(Arrays.asList("[1, 2, 3]", "[3, 4, 5]"),
                iteratorStream(1, 2, 3, 4, 5).sliding(3, 2, Collectors.collectingAndThen(Collectors.toList(), Object::toString)).toList());
        assertEquals(Arrays.asList("[1, 2, 3]", "[3, 4, 5]", "[5, 6]"),
                iteratorStream(1, 2, 3, 4, 5, 6).sliding(3, 2, Collectors.collectingAndThen(Collectors.toList(), Object::toString)).toList());

        final List<LinkedHashSet<Integer>> sets = iteratorStream(1, 1, 2, 2, 3).sliding(2, 1, LinkedHashSet::new).toList();
        assertEquals(Arrays.asList(Set.of(1), Set.of(1, 2), Set.of(2), Set.of(2, 3)), sets);
    }

    @Test
    public void testSlidingAdvanceAndCountAfterNext() {
        for (final boolean collector : new boolean[] { false, true }) {
            try (Stream<Integer> source = iteratorStream(1, 2, 3, 4, 5, 6, 7, 8);
                 Stream<List<Integer>> windows = collector ? source.sliding(3, 2, Collectors.toList()) : source.sliding(3, 2)) {
                final ObjIteratorEx<List<Integer>> iter = windows.iteratorEx();

                assertEquals(Arrays.asList(1, 2, 3), iter.next());
                iter.advance(1); // skips [3, 4, 5]
                assertEquals(Arrays.asList(5, 6, 7), iter.next());
                assertEquals(1, iter.count()); // [7, 8]
                assertFalse(iter.hasNext());
            }

            try (Stream<Integer> source = iteratorStream(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
                 Stream<List<Integer>> windows = collector ? source.sliding(2, 4, Collectors.toList()) : source.sliding(2, 4)) {
                final ObjIteratorEx<List<Integer>> iter = windows.iteratorEx();

                assertEquals(Arrays.asList(1, 2), iter.next());
                iter.advance(1); // skips [5, 6]
                assertEquals(Arrays.asList(9, 10), iter.next());
                assertFalse(iter.hasNext());
            }
        }
    }

    @Test
    public void testSlidingCallbackFailures() {
        // A collectionSupplier returning null fails with NullPointerException.
        try (Stream<List<Integer>> windows = iteratorStream(1, 2, 3).sliding(2, 1, size -> null)) {
            final NullPointerException e = assertThrows(NullPointerException.class, windows::toList);
            assertEquals("collectionSupplier returned null", e.getMessage());
        }

        // A collector whose finisher() is null (and is not IDENTITY_FINISH) fails when a window is finished.
        final Collector<Integer, List<Integer>, List<Integer>> noFinisher = noFinisherCollector();
        try (Stream<List<Integer>> windows = iteratorStream(1, 2, 3).sliding(2, 1, noFinisher)) {
            assertThrows(NullPointerException.class, windows::toList);
        }

        // A failing accumulator propagates its failure from next().
        final AtomicInteger calls = new AtomicInteger();
        final Collector<Integer, List<Integer>, List<Integer>> failing = Collector.of(ArrayList::new, (list, e) -> {
            if (calls.incrementAndGet() == 3) {
                throw new IllegalStateException("acc");
            }
            list.add(e);
        }, (a, b) -> a, Collector.Characteristics.IDENTITY_FINISH);

        try (Stream<List<Integer>> windows = iteratorStream(1, 2, 3, 4, 5, 6).sliding(2, 2, failing)) {
            final ObjIteratorEx<List<Integer>> iter = windows.iteratorEx();
            assertEquals(Arrays.asList(1, 2), iter.next());
            assertEquals("acc", assertThrows(IllegalStateException.class, iter::next).getMessage());
        }
    }

    // ---- split(Predicate, ..): shared PredicateSplitIterator (correctness of the refactored path) ----

    @Test
    public void testSplitByPredicateSupplierAndCollectorAgree() {
        final List<Integer> source = Arrays.asList(1, 2, null, 4, 5, 6, null, 8, 9);
        final List<List<Integer>> expected = Stream.of(source.toArray(new Integer[0])).split(x -> x != null && x % 2 == 0).toList();

        assertEquals(Arrays.asList(Arrays.asList(1), Arrays.asList(2), Collections.singletonList(null), Arrays.asList(4), Arrays.asList(5), Arrays.asList(6),
                Collections.singletonList(null), Arrays.asList(8), Arrays.asList(9)), expected);
        assertEquals(expected, Stream.of(source.iterator()).split(x -> x != null && x % 2 == 0).toList());
        assertEquals(expected, Stream.of(source.iterator()).split(x -> x != null && x % 2 == 0, ArrayList::new).toList());
        assertEquals(expected, Stream.of(source.iterator()).split(x -> x != null && x % 2 == 0, Collectors.toList()).toList());

        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(1)), iteratorStream(1, 2, 3, 4, 1).split(x -> x < 3).toList());
        assertEquals(Arrays.asList("[1, 2]", "[3, 4]"),
                iteratorStream(1, 2, 3, 4).split(x -> x < 3, Collectors.collectingAndThen(Collectors.toList(), Object::toString)).toList());
        assertEquals(3, iteratorStream(1, 2, 3, 4, 1).split(x -> x < 3).count());
        assertEquals(0, iteratorStream().split(x -> x < 3).count());
    }

    @Test
    public void testSplitByPredicateTestsEachElementOnce() {
        final AtomicInteger tests = new AtomicInteger();

        for (final boolean collector : new boolean[] { false, true }) {
            tests.set(0);
            try (Stream<Integer> source = iteratorStream(1, 2, 3, 4, 5, 6, 7)) {
                final List<?> groups = collector ? source.split(x -> {
                    tests.incrementAndGet();
                    return x % 3 == 0;
                }, Collectors.toList()).toList() : source.split(x -> {
                    tests.incrementAndGet();
                    return x % 3 == 0;
                }).toList();

                assertEquals(5, groups.size());
                assertEquals(7, tests.get());
            }
        }
    }

    @Test
    public void testSplitByPredicateCallbackFailures() {
        try (Stream<List<Integer>> groups = iteratorStream(1, 2, 3).split(x -> x < 2, () -> null)) {
            final NullPointerException e = assertThrows(NullPointerException.class, groups::toList);
            assertEquals("collectionSupplier returned null", e.getMessage());
        }

        final Collector<Integer, List<Integer>, List<Integer>> noFinisher = noFinisherCollector();
        try (Stream<List<Integer>> groups = iteratorStream(1, 2, 3).split(x -> x < 2, noFinisher)) {
            assertThrows(NullPointerException.class, groups::toList);
        }

        // Collector setup failures close this stream.
        final AtomicInteger closed = new AtomicInteger();
        final Collector<Integer, List<Integer>, List<Integer>> badSetup = new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Integer>> supplier() {
                throw new IllegalStateException("supplier()");
            }

            @Override
            public java.util.function.BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Integer>> combiner() {
                return (a, b) -> a;
            }

            @Override
            public java.util.function.Function<List<Integer>, List<Integer>> finisher() {
                return a -> a;
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Set.of();
            }
        };

        final Stream<Integer> source = iteratorStream(1, 2, 3).onClose(closed::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> source.split(x -> x < 2, badSetup));
        assertEquals(1, closed.get());

        final Stream<Integer> source2 = iteratorStream(1, 2, 3).onClose(closed::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> source2.sliding(2, 1, badSetup));
        assertEquals(2, closed.get());
    }

    // ---- ifEmpty / appendIfEmpty: an iterator obtained before close() reports no further elements ----

    @Test
    public void testIfEmptyIteratorStopsAfterClose() {
        final AtomicInteger actions = new AtomicInteger();
        final Stream<Integer> s = iteratorStream(1, 2, 3).ifEmpty(actions::incrementAndGet);
        final ObjIteratorEx<Integer> iter = s.iteratorEx();

        assertEquals(1, iter.next());
        s.close();

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        assertEquals(0, iter.toList().size());
        assertEquals(0, actions.get());
    }

    @Test
    public void testIfEmptyActionNotRunAfterClose() {
        final AtomicInteger actions = new AtomicInteger();
        final Stream<Integer> s = iteratorStream().ifEmpty(actions::incrementAndGet);
        final ObjIteratorEx<Integer> iter = s.iteratorEx();

        s.close();

        assertFalse(iter.hasNext());
        assertEquals(0, actions.get());
    }

    @Test
    public void testIfEmptyUnchangedResults() {
        final AtomicInteger runs = new AtomicInteger();

        assertEquals(Collections.emptyList(), iteratorStream().ifEmpty(runs::incrementAndGet).toList());
        assertEquals(1, runs.get());
        assertEquals(Arrays.asList(1, 2), iteratorStream(1, 2).ifEmpty(runs::incrementAndGet).toList());
        assertEquals(1, runs.get());
        assertEquals(0, iteratorStream().ifEmpty(runs::incrementAndGet).count());
        assertEquals(2, runs.get());
        assertEquals(Arrays.asList(2, 3), iteratorStream(1, 2, 3).ifEmpty(runs::incrementAndGet).skip(1).toList());
        assertEquals(2, runs.get());

        // The sorted state is kept, and the upstream handlers still run on close.
        final AtomicInteger closed = new AtomicInteger();
        try (Stream<Integer> s = Stream.of(3, 1, 2).sorted().onClose(closed::incrementAndGet).ifEmpty(runs::incrementAndGet)) {
            assertTrue(isSorted(s));
            assertEquals(Arrays.asList(1, 2, 3), s.toList());
        }
        assertEquals(1, closed.get());
    }

    @Test
    public void testAppendIfEmptyCollectionIteratorStopsAfterClose() {
        Stream<Integer> s = iteratorStream().appendIfEmpty(Arrays.asList(7, 8, 9));
        ObjIteratorEx<Integer> iter = s.iteratorEx();

        assertEquals(7, iter.next());
        s.close();

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());

        s = iteratorStream(1, 2).appendIfEmpty(Arrays.asList(7));
        iter = s.iteratorEx();

        assertEquals(1, iter.next());
        s.close();

        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());

        // Closed before the first read: neither the source nor the collection is read.
        s = iteratorStream().appendIfEmpty(Arrays.asList(7));
        iter = s.iteratorEx();
        s.close();
        assertFalse(iter.hasNext());
    }

    @Test
    public void testAppendIfEmptyCollectionUnchangedResults() {
        assertEquals(Arrays.asList(7, 8), iteratorStream().appendIfEmpty(Arrays.asList(7, 8)).toList());
        assertEquals(Arrays.asList(1), iteratorStream(1).appendIfEmpty(Arrays.asList(7, 8)).toList());
        assertEquals(Arrays.asList(1), iteratorStream(1).appendIfEmpty(Collections.emptyList()).toList());
        assertEquals(2, iteratorStream().appendIfEmpty(Arrays.asList(7, 8)).count());
        assertEquals(3, iteratorStream(1, 2, 3).appendIfEmpty(Arrays.asList(7, 8)).count());
        assertEquals(Arrays.asList(8), iteratorStream().appendIfEmpty(Arrays.asList(7, 8)).skip(1).toList());
        assertEquals(Arrays.asList(3), iteratorStream(1, 2, 3).appendIfEmpty(Arrays.asList(7, 8)).skip(2).toList());

        final AtomicInteger closed = new AtomicInteger();
        iteratorStream().onClose(closed::incrementAndGet).appendIfEmpty(Arrays.asList(7)).toList();
        assertEquals(1, closed.get());
    }

    @Test
    public void testAppendIfEmptySupplierIteratorStopsAfterClose() {
        final AtomicInteger suppliedClosed = new AtomicInteger();
        Stream<Integer> s = iteratorStream().appendIfEmpty(() -> Stream.of(7, 8, 9).onClose(suppliedClosed::incrementAndGet));
        ObjIteratorEx<Integer> iter = s.iteratorEx();

        assertEquals(7, iter.next());
        s.close();

        assertEquals(1, suppliedClosed.get());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        assertEquals(0, iter.toList().size());
        assertEquals(0, iter.toArray().length);

        s = iteratorStream(1, 2).appendIfEmpty(() -> Stream.of(7));
        iter = s.iteratorEx();

        assertEquals(1, iter.next());
        s.close();

        assertFalse(iter.hasNext());
        final Integer[] out = { 5, 5 };
        assertSame(out, iter.toArray(out));
        assertEquals(null, out[0]);
    }

    @Test
    public void testAppendIfEmptySupplierUnchangedResults() {
        assertEquals(Arrays.asList(7, 8), iteratorStream().appendIfEmpty(() -> Stream.of(7, 8)).toList());
        assertEquals(Arrays.asList(1), iteratorStream(1).appendIfEmpty(() -> Stream.of(7, 8)).toList());
        assertEquals(Collections.emptyList(), iteratorStream().appendIfEmpty(() -> null).toList());
        assertEquals(2, iteratorStream().appendIfEmpty(() -> Stream.of(7, 8)).count());

        // Child first: the supplied stream is closed before the upstream onClose handlers.
        final List<String> order = new ArrayList<>();
        iteratorStream().onClose(() -> order.add("upstream")).appendIfEmpty(() -> Stream.of(7).onClose(() -> order.add("supplied"))).toList();
        assertEquals(Arrays.asList("supplied", "upstream"), order);
    }

    // ---- flatMap / flatMapTo*: an iterator obtained before close() does not emit the rest of the current mapped stream ----

    @Test
    public void testFlatMapIteratorStopsAfterClose() {
        final AtomicInteger childClosed = new AtomicInteger();
        final Stream<Integer> s = iteratorStream(1, 2).flatMap(i -> Stream.of(i, i * 10).onClose(childClosed::incrementAndGet));
        final ObjIteratorEx<Integer> iter = s.iteratorEx();

        assertEquals(1, iter.next());
        s.close();

        assertEquals(1, childClosed.get());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
    }

    @Test
    public void testFlatMapStopsWhenDownstreamActionCloses() {
        final List<Integer> seen = new ArrayList<>();
        final Stream<?>[] ref = new Stream<?>[1];
        final Stream<Integer> s = iteratorStream(1, 2).flatMap(i -> Stream.of(i, i * 10));
        ref[0] = s;

        s.forEach(x -> {
            seen.add(x);

            if (x == 1) {
                ref[0].close();
            }
        });

        assertEquals(Arrays.asList(1), seen);
    }

    @Test
    public void testFlatMapUnchangedWithoutClose() {
        assertEquals(Arrays.asList(1, 10, 2, 20), iteratorStream(1, 2).flatMap(i -> Stream.of(i, i * 10)).toList());
        assertEquals(Arrays.asList(1, 2), iteratorStream(1, null, 2).flatMap(i -> i == null ? null : Stream.of(i)).toList());
        assertEquals(4, iteratorStream(1, 2).flatMap(i -> Stream.of(i, i * 10)).count());
        assertEquals("a1A1a2A2",
                iteratorStream(1, 2).flatMapToChar(i -> CharStream.of('a', (char) ('0' + i), 'A', (char) ('0' + i))).boxed().map(String::valueOf).join(""));
        assertEquals(Arrays.asList(1, 10, 2, 20), iteratorStream(1, 2).flatMapToInt(i -> IntStream.of(i, i * 10)).boxed().toList());
        assertEquals(Arrays.asList(1L, 10L, 2L, 20L), iteratorStream(1, 2).flatMapToLong(i -> LongStream.of(i, i * 10)).boxed().toList());
        assertEquals(Arrays.asList(1d, 10d, 2d, 20d), iteratorStream(1, 2).flatMapToDouble(i -> DoubleStream.of(i, i * 10)).boxed().toList());
    }

    @Test
    public void testPrimitiveFlatMapIteratorsStopAfterClose() {
        final AtomicInteger childClosed = new AtomicInteger();

        {
            final CharStream s = iteratorStream(1, 2).flatMapToChar(i -> CharStream.of('a', 'b').onClose(childClosed::incrementAndGet));
            final CharIteratorEx iter = s.iteratorEx();
            assertEquals('a', iter.nextChar());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextChar);
        }
        {
            final ByteStream s = iteratorStream(1, 2).flatMapToByte(i -> ByteStream.of((byte) 1, (byte) 2).onClose(childClosed::incrementAndGet));
            final ByteIteratorEx iter = s.iteratorEx();
            assertEquals(1, iter.nextByte());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextByte);
        }
        {
            final ShortStream s = iteratorStream(1, 2).flatMapToShort(i -> ShortStream.of((short) 1, (short) 2).onClose(childClosed::incrementAndGet));
            final ShortIteratorEx iter = s.iteratorEx();
            assertEquals(1, iter.nextShort());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextShort);
        }
        {
            final IntStream s = iteratorStream(1, 2).flatMapToInt(i -> IntStream.of(i, i * 10).onClose(childClosed::incrementAndGet));
            final IntIteratorEx iter = s.iteratorEx();
            assertEquals(1, iter.nextInt());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextInt);
        }
        {
            final LongStream s = iteratorStream(1, 2).flatMapToLong(i -> LongStream.of(i, i * 10).onClose(childClosed::incrementAndGet));
            final LongIteratorEx iter = s.iteratorEx();
            assertEquals(1, iter.nextLong());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextLong);
        }
        {
            final FloatStream s = iteratorStream(1, 2).flatMapToFloat(i -> FloatStream.of(i, i * 10).onClose(childClosed::incrementAndGet));
            final FloatIteratorEx iter = s.iteratorEx();
            assertEquals(1f, iter.nextFloat());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextFloat);
        }
        {
            final DoubleStream s = iteratorStream(1, 2).flatMapToDouble(i -> DoubleStream.of(i, i * 10).onClose(childClosed::incrementAndGet));
            final DoubleIteratorEx iter = s.iteratorEx();
            assertEquals(1d, iter.nextDouble());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextDouble);
        }

        // Each current child stream was closed exactly once, by close().
        assertEquals(7, childClosed.get());
    }

    @Test
    public void testPrimitiveFlatMapStopsWhenDownstreamActionCloses() {
        final List<Integer> seen = new ArrayList<>();
        final IntStream[] ref = new IntStream[1];
        ref[0] = iteratorStream(1, 2).flatMapToInt(i -> IntStream.of(i, i * 10));

        ref[0].forEach(x -> {
            seen.add(x);

            if (x == 1) {
                ref[0].close();
            }
        });

        assertEquals(Arrays.asList(1), seen);
    }
}
