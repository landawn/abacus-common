package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class TransformChainTest {
    @Test
    void adjacentMapAndPeekStagesHandleDeepReadsAndBulkOperations() throws Exception {
        final AtomicInteger seen = new AtomicInteger();
        verify(Stream.of(1, 2, 3), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), Stream::iteratorEx, seen, 1);
        verify(ByteStream.of((byte) 1, (byte) 2, (byte) 3), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), ByteStream::iteratorEx, seen, (byte) 1);
        verify(CharStream.of('a', 'b', 'c'), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), CharStream::iteratorEx, seen, 'a');
        verify(ShortStream.of((short) 1, (short) 2, (short) 3), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), ShortStream::iteratorEx, seen, (short) 1);
        verify(IntStream.of(1, 2, 3), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), IntStream::iteratorEx, seen, 1);
        verify(LongStream.of(1L, 2L, 3L), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), LongStream::iteratorEx, seen, 1L);
        verify(FloatStream.of(1f, 2f, 3f), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), FloatStream::iteratorEx, seen, 1f);
        verify(DoubleStream.of(1d, 2d, 3d), s -> s.map(v -> v).peek(v -> seen.incrementAndGet()), DoubleStream::iteratorEx, seen, 1d);
    }

    private static <T, S extends AutoCloseable> void verify(S stream, final UnaryOperator<S> pair, final Function<S, ? extends IteratorEx<T>> iterator,
            final AtomicInteger seen, final T first) throws Exception {
        verify(stream, pair, iterator, seen, first, 16_384);
    }

    private static <T, S extends AutoCloseable> void verify(S stream, final UnaryOperator<S> pair, final Function<S, ? extends IteratorEx<T>> iterator,
            final AtomicInteger seen, final T first, final int depth) throws Exception {
        seen.set(0);
        for (int i = 0; i < depth; i++) {
            stream = pair.apply(stream);
        }

        try (S result = stream) {
            final IteratorEx<T> cursor = iterator.apply(result);
            assertTrue(cursor.hasNext());
            assertTrue(cursor.hasNext());
            assertEquals(0, seen.get());
            assertEquals(first, cursor.next());
            assertEquals(depth, seen.get());
            cursor.advance(1);
            assertEquals(2 * depth, seen.get());
            assertEquals(1, cursor.count());
            assertEquals(3 * depth, seen.get());
            assertFalse(cursor.hasNext());
            assertThrows(NoSuchElementException.class, cursor::next);
            assertEquals(3 * depth, seen.get());
        }
    }

    @Test
    void lazyBoundariesBetweenMapsPreserveProbesAndPrimitiveReads() throws Exception {
        final AtomicInteger seen = new AtomicInteger();
        verify(Stream.of(1, 2, 3), s -> Stream.defer(() -> s).appendIfEmpty(9).map(v -> v).peek(v -> seen.incrementAndGet()), Stream::iteratorEx, seen, 1,
                4_096);
        verify(ByteStream.of((byte) 1, (byte) 2, (byte) 3),
                s -> ByteStream.defer(() -> s).appendIfEmpty((byte) 9).map(v -> v).peek(v -> seen.incrementAndGet()), ByteStream::iteratorEx, seen, (byte) 1,
                4_096);
        verify(CharStream.of('a', 'b', 'c'), s -> CharStream.defer(() -> s).appendIfEmpty('x').map(v -> v).peek(v -> seen.incrementAndGet()),
                CharStream::iteratorEx, seen, 'a', 4_096);
        verify(ShortStream.of((short) 1, (short) 2, (short) 3),
                s -> ShortStream.defer(() -> s).appendIfEmpty((short) 9).map(v -> v).peek(v -> seen.incrementAndGet()), ShortStream::iteratorEx, seen,
                (short) 1, 4_096);
        verify(IntStream.of(1, 2, 3), s -> IntStream.defer(() -> s).appendIfEmpty(9).map(v -> v).peek(v -> seen.incrementAndGet()), IntStream::iteratorEx, seen,
                1, 4_096);
        verify(LongStream.of(1L, 2L, 3L), s -> LongStream.defer(() -> s).appendIfEmpty(9L).map(v -> v).peek(v -> seen.incrementAndGet()),
                LongStream::iteratorEx, seen, 1L, 4_096);
        verify(FloatStream.of(1f, 2f, 3f), s -> FloatStream.defer(() -> s).appendIfEmpty(9f).map(v -> v).peek(v -> seen.incrementAndGet()),
                FloatStream::iteratorEx, seen, 1f, 4_096);
        verify(DoubleStream.of(1d, 2d, 3d), s -> DoubleStream.defer(() -> s).appendIfEmpty(9d).map(v -> v).peek(v -> seen.incrementAndGet()),
                DoubleStream::iteratorEx, seen, 1d, 4_096);
    }

    @Test
    void deepFallbackSuppliersCloseTheirAcceptedChildrenAfterReading() {
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final int depth = 8_192;
        Stream<Integer> result = Stream.of(3, 7).onClose(closed::incrementAndGet);

        for (int i = 0; i < depth; i++) {
            final Stream<Integer> previous = result;
            result = Stream.<Integer> empty().appendIfEmpty(() -> {
                opened.incrementAndGet();
                return previous;
            }).map(v -> v + 1).onClose(closed::incrementAndGet);
        }

        assertEquals(0, opened.get());
        try (Stream<Integer> view = result) {
            final ObjIteratorEx<Integer> it = view.iteratorEx();
            assertEquals(3 + depth, it.next());
            assertEquals(depth, opened.get());
            assertEquals(7 + depth, it.next());
            assertFalse(it.hasNext());
            assertEquals(0, closed.get());
        }
        assertEquals(depth + 1, closed.get());
    }

    @Test
    void closingAnInnerDeferDuringItsProbeChangesTheNextFallbackChoice() {
        final AtomicInteger probes = new AtomicInteger();
        final AtomicReference<Stream<Integer>> inner = new AtomicReference<>();
        final Stream<Integer> source = Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                inner.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("Stopped input must not be read");
            }
        });
        inner.set(Stream.defer(() -> source.map(v -> v)));
        final Stream<Integer> chosen = inner.get().map(v -> v + 1).appendIfEmpty(5);
        try (Stream<Integer> view = Stream.defer(() -> chosen.map(v -> v + 1)).map(v -> v + 1).appendIfEmpty(12)) {
            assertEquals(List.of(12), view.toList());
        }
        assertEquals(1, probes.get());
    }

    @Test
    void aBackEdgeAfterARealPrefixFailsOnceAndClosesOwnedSources() {
        final AtomicReference<Stream<Integer>> parent = new AtomicReference<>();
        final List<String> closed = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> view = Stream.<Integer> empty().appendIfEmpty(() -> {
            final Stream<Integer> late = Stream.<Integer> defer(() -> {
                calls.incrementAndGet();
                return parent.get().map(v -> v + 1);
            }).onClose(() -> closed.add("late"));
            return Stream.concat(Stream.of(13), late).onClose(() -> closed.add("concat"));
        }).onClose(() -> closed.add("view"));
        parent.set(view);

        try (view) {
            final ObjIteratorEx<Integer> it = view.iteratorEx();
            assertEquals(13, it.next());
            assertEquals(0, calls.get());
            final IllegalStateException failure = assertThrows(IllegalStateException.class, it::hasNext);
            assertSame(failure, assertThrows(IllegalStateException.class, it::next));
            assertSame(failure, assertThrows(IllegalStateException.class, it::count));
            assertEquals(1, calls.get());
        }
        // The deferred child points back to the original view. Its recorded close
        // runs once when that link is unwound, before the child and concat actions.
        assertEquals(List.of("view", "late", "concat"), closed);
    }

    @Test
    void inFlightSkipsCannotHideRecursiveSupplierInputs() {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<Stream<Integer>> root = new AtomicReference<>();
        try (Stream<Integer> view = Stream.<Integer> empty().appendIfEmpty(() -> {
            calls.incrementAndGet();
            return Stream.<Integer> empty().appendIfEmpty(() -> {
                calls.incrementAndGet();
                return root.get().skip(1);
            }).skip(1);
        })) {
            root.set(view);
            final ObjIteratorEx<Integer> it = view.iteratorEx();
            final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> it.advance(1));
            assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext));
            assertEquals(2, calls.get());
        }

        final AtomicReference<IntStream> primitive = new AtomicReference<>();
        final IntStream selected = IntStream.empty().appendIfEmpty(() -> IntStream.empty().appendIfEmpty(() -> primitive.get().skip(1)).skip(1));
        primitive.set(selected);
        assertThrows(IllegalStateException.class, () -> selected.skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).count());
        selected.close();
    }

    @Test
    void distinctTypesNullsAndEarlierViewsPreserveEncounterOrder() {
        final List<String> words = new ArrayList<>();
        final List<Integer> lengths = new ArrayList<>();
        final Stream<Integer> input = Stream.of(Arrays.asList(1, null, 22, 333).iterator());
        final Stream<String> strings = input.map(v -> v == null ? null : v.toString()).onEach(words::add);
        final ObjIteratorEx<String> alias = strings.iteratorEx();

        try (Stream<Long> output = strings.map(v -> v == null ? -1 : v.length()).peek(lengths::add).map(Integer::longValue).map(v -> 10L * v).map(v -> v + 1)) {
            final ObjIteratorEx<Long> cursor = output.iteratorEx();
            assertEquals(11L, cursor.next());
            assertEquals(-9L, cursor.next());
            assertEquals("22", alias.next());
            assertEquals(31L, cursor.next());
            assertFalse(cursor.hasNext());
        }

        assertEquals(Arrays.asList("1", null, "22", "333"), words);
        assertEquals(List.of(1, -1, 3), lengths);
    }

    @Test
    void probesAndDirectReadsReachTheSourceExactlyOnce() {
        final AtomicInteger probes = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        Stream<Integer> current = Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return reads.get() < 2;
            }

            @Override
            public Integer next() {
                if (reads.get() >= 2) {
                    throw new NoSuchElementException();
                }
                return reads.incrementAndGet();
            }
        });

        for (int i = 1; i <= 93; i++) {
            final int offset = i;
            current = current.map(v -> v + offset);
        }

        try (Stream<Integer> result = current) {
            final ObjIteratorEx<Integer> cursor = result.iteratorEx();
            assertEquals(0, probes.get());
            assertEquals(1 + 93 * 94 / 2, cursor.next());
            assertEquals(0, probes.get());
            assertTrue(cursor.hasNext());
            assertEquals(1, probes.get());
            assertEquals(2 + 93 * 94 / 2, cursor.next());
            assertEquals(2, reads.get());
            assertFalse(cursor.hasNext());
            assertEquals(2, probes.get());
        }
    }

    @Test
    void nestedReadsAndCallbackFailureRetainTheRemainingSource() {
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<IntIteratorEx> active = new AtomicReference<>();
        final List<Integer> emitted = new ArrayList<>();
        final IllegalArgumentException failure = new IllegalArgumentException();
        final IntStream source = IntStream.of(IntIteratorEx.of(1, 2, 3, 4, 5)).onClose(closes::incrementAndGet);
        final IntStream prefix = source.map(v -> v * 10);
        final IntIteratorEx alias = prefix.iteratorEx();

        try (IntStream result = prefix.map(v -> {
            if (v == 10) {
                assertEquals(20, alias.nextInt());
                assertEquals(31, active.get().nextInt());
            } else if (v == 40) {
                throw failure;
            }
            return v + 1;
        }).peek(emitted::add)) {
            final IntIteratorEx cursor = result.iteratorEx();
            active.set(cursor);
            assertEquals(11, cursor.nextInt());
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::nextInt));
            assertEquals(51, cursor.nextInt());
            assertFalse(cursor.hasNext());
            assertEquals(List.of(31, 11, 51), emitted);
            assertEquals(0, closes.get());
        }

        assertEquals(1, closes.get());
    }
}
