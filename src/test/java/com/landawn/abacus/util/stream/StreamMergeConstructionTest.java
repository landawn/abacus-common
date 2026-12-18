package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Seq;

@Tag("unit")
class StreamMergeConstructionTest {
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException unchecked(final Throwable failure) throws E {
        throw (E) failure;
    }

    private static <S> List<S> broken(final List<S> prefix, final int size, final Throwable failure) {
        return new AbstractList<>() {
            @Override
            public int size() {
                return size;
            }

            @Override
            public S get(final int index) {
                if (index == prefix.size()) {
                    throw unchecked(failure);
                }
                return prefix.get(index);
            }
        };
    }

    private static <S> void checkPrefix(final Function<Runnable, S> source, final Function<List<S>, S> merge) {
        for (int index = 0; index < 8; index++) {
            final IOException failure = new IOException("read");
            final List<Integer> closed = new ArrayList<>();
            final List<S> prefix = new ArrayList<>();
            for (int i = 0; i < index; i++) {
                final int id = i;
                prefix.add(source.apply(() -> closed.add(id)));
            }
            assertSame(failure, assertThrows(IOException.class, () -> merge.apply(broken(prefix, 9, failure))));

            // A source awaiting its partner closes first. Fully built pairs follow in reverse
            // construction order, with their two members closed in encounter order.
            final List<Integer> expected = new ArrayList<>();
            if ((index & 1) != 0) {
                expected.add(index - 1);
            }
            for (int i = (index & ~1) - 2; i >= 0; i -= 2) {
                expected.add(i);
                expected.add(i + 1);
            }
            assertEquals(expected, closed);
        }
    }

    private static final class ArrayMerge {
        final MergeResult choice;
        final int nestedCount;
        final List<Integer> nested = new ArrayList<>();
        ObjIteratorEx<Integer> source;
        boolean called;

        ArrayMerge(final MergeResult choice, final int nestedCount) {
            this.choice = choice;
            this.nestedCount = nestedCount;
        }

        MergeResult select(final int left, final int right) {
            if (!called) {
                called = true;
                while (nested.size() < nestedCount && source.hasNext()) {
                    nested.add(source.next());
                }
            }
            return choice;
        }

        void check(final boolean sequence) {
            final Integer[] left = { 1, 2, 3 };
            final Integer[] right = { 4, 5, 6 };
            final List<Integer> order = choice == MergeResult.TAKE_FIRST ? List.of(1, 2, 3, 4, 5, 6) : List.of(4, 5, 6, 1, 2, 3);

            try (var stream = sequence ? Seq.<Integer, RuntimeException> merge(left, right, this::select).stream() : Stream.merge(left, right, this::select)) {
                source = stream.iteratorEx();
                final int consumed = Math.min(nestedCount, order.size());
                // A drained input contributes the value already passed to the current selector.
                assertEquals(order.get(consumed < 3 ? consumed : 0), source.next());
                assertEquals(order.subList(0, consumed), nested);
                assertEquals(order.subList(consumed < 3 ? consumed + 1 : consumed, order.size()), source.toList());
                assertFalse(source.hasNext());
            }
        }
    }

    @Test
    void arrayMergeConsumesTheNextUnreadValueAfterPartialRecursiveSelection() {
        for (final MergeResult choice : List.of(MergeResult.TAKE_FIRST, MergeResult.TAKE_SECOND)) {
            for (int n = 0; n < 3; n++) {
                new ArrayMerge(choice, n).check(false);
                new ArrayMerge(choice, n).check(true);
            }
        }
    }

    @Test
    void arrayMergeCannotReadPastAnInputExhaustedByItsSelector() {
        for (final MergeResult choice : List.of(MergeResult.TAKE_FIRST, MergeResult.TAKE_SECOND)) {
            for (int n = 3; n <= 7; n++) {
                new ArrayMerge(choice, n).check(false);
                new ArrayMerge(choice, n).check(true);
            }
        }
    }

    private static final class CountSelector {
        int comparisons;
        final MergeResult choice;

        CountSelector(final MergeResult choice) {
            this.choice = choice;
        }

        MergeResult choose(final double a, final double b) {
            comparisons++;
            return choice;
        }

        void check(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            try (stream) {
                comparisons = 0;
                final IteratorEx<?> iter = (IteratorEx<?>) stream.iterator();
                iter.next();
                assertEquals(4, iter.count());
                assertEquals(0, iter.count());
                assertFalse(iter.hasNext());
                assertEquals(choice == MergeResult.TAKE_FIRST ? 2 : 3, comparisons);
            }
        }
    }

    @Test
    void countRunsTheArrayMergeSelectorUntilOneInputEnds() {
        for (final MergeResult choice : List.of(MergeResult.TAKE_FIRST, MergeResult.TAKE_SECOND)) {
            final CountSelector s = new CountSelector(choice);
            s.check(Stream.<Integer> merge(new Integer[] { 1, 2 }, new Integer[] { 3, 4, 5 }, s::choose));
            s.check(Seq.<Integer, RuntimeException> merge(new Integer[] { 1, 2 }, new Integer[] { 3, 4, 5 }, s::choose).stream());
            s.check(ByteStream.merge(new byte[] { 1, 2 }, new byte[] { 3, 4, 5 }, s::choose));
            s.check(CharStream.merge(new char[] { 1, 2 }, new char[] { 3, 4, 5 }, s::choose));
            s.check(ShortStream.merge(new short[] { 1, 2 }, new short[] { 3, 4, 5 }, s::choose));
            s.check(IntStream.merge(new int[] { 1, 2 }, new int[] { 3, 4, 5 }, s::choose));
            s.check(LongStream.merge(new long[] { 1, 2 }, new long[] { 3, 4, 5 }, s::choose));
            s.check(FloatStream.merge(new float[] { 1, 2 }, new float[] { 3, 4, 5 }, s::choose));
            s.check(DoubleStream.merge(new double[] { 1, 2 }, new double[] { 3, 4, 5 }, s::choose));
        }
    }

    @Test
    void countingAfterRecursiveArrayMergeSelectionUsesTheUpdatedCursors() {
        for (final boolean sequence : List.of(true, false)) {
            final Integer[] left = { 1, 2, 3 };
            final Integer[] right = { 4, 5, 6 };
            for (final int drain : List.of(1, 2, 3, 6)) {
                final var p = new ArrayMerge(MergeResult.TAKE_FIRST, drain);
                try (var stream = sequence ? Seq.<Integer, RuntimeException> merge(left, right, p::select).stream() : Stream.merge(left, right, p::select)) {
                    p.source = stream.iteratorEx();
                    assertEquals(6 - drain + (drain >= 3 ? 1 : 0), p.source.count());
                    assertFalse(p.source.hasNext());
                }
            }
        }
    }

    @Test
    void failureDuringCollectionIterationClosesOnlyAcquiredSources() {
        checkPrefix(r -> Stream.just(1).onClose(r), sources -> Stream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
        checkPrefix(r -> ByteStream.of((byte) 1).onClose(r), sources -> ByteStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
        checkPrefix(r -> CharStream.of('a').onClose(r), sources -> CharStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
        checkPrefix(r -> ShortStream.of((short) 1).onClose(r), sources -> ShortStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
        checkPrefix(r -> IntStream.of(1).onClose(r), sources -> IntStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
        checkPrefix(r -> LongStream.of(1L).onClose(r), sources -> LongStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
        checkPrefix(r -> FloatStream.of(1f).onClose(r), sources -> FloatStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
        checkPrefix(r -> DoubleStream.of(1d).onClose(r), sources -> DoubleStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST));
    }

    @Test
    void repeatedCleanupFailureIsSuppressedOnlyOnce() {
        final IllegalArgumentException failure = new IllegalArgumentException("read");
        final IllegalStateException close = new IllegalStateException("close");
        final AtomicInteger calls = new AtomicInteger();
        final List<Stream<Integer>> prefix = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            prefix.add(Stream.just(i).onClose(() -> {
                calls.incrementAndGet();
                throw close;
            }));
        }
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> Stream.merge(broken(prefix, 8, failure), (a, b) -> MergeResult.TAKE_FIRST)));
        assertEquals(7, calls.get());
        assertArrayEquals(new Throwable[] { close }, failure.getSuppressed());
    }

    @Test
    void bothZipFactoriesCloseTheirAcquiredInputsAfterAnUnexpectedDefaultsFailure() {
        for (final int workers : new int[] { 0, 1, 3 }) {
            final IOException failure = new IOException("defaults");
            final IllegalStateException close = new IllegalStateException("close");
            final List<Integer> order = new ArrayList<>();
            final List<Stream<Integer>> sources = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                final int index = i;
                sources.add(Stream.just(i).onClose(() -> {
                    order.add(index);
                    throw close;
                }));
            }
            final List<Integer> defaults = broken(List.of(0), 3, failure);
            assertSame(failure, assertThrows(IOException.class, () -> {
                if (workers == 0) {
                    Stream.zip(sources, defaults, List::size);
                } else {
                    Stream.parallelZip(sources, defaults, List::size, workers);
                }
            }));
            assertEquals(List.of(0, 1, 2), order);
            assertArrayEquals(new Throwable[] { close }, failure.getSuppressed());
        }
    }

    @Test
    void zipAndMergeRollbackRespectAnAlreadySuppressedFailure() {
        for (final boolean zip : new boolean[] { false, true }) {
            final IllegalStateException failure = new IllegalStateException("open");
            final IllegalArgumentException close = new IllegalArgumentException("close");
            failure.addSuppressed(close);
            final Runnable handler = () -> {
                throw close;
            };
            final var a = Stream.just(1).onClose(handler);
            final var b = Stream.just(2).onClose(handler);
            final Stream<Integer> c = new IteratorStream<>(List.of(3).iterator()) {
                @Override
                ObjIteratorEx<Integer> iteratorEx() {
                    throw failure;
                }
            };
            try (c) {
                assertSame(failure, assertThrows(IllegalStateException.class, () -> {
                    if (zip) {
                        Stream.zip(List.of(a, b, c), List::size);
                    } else {
                        Stream.merge(a, b, c, (left, right) -> MergeResult.TAKE_FIRST);
                    }
                }));
                assertFalse(c.isClosed());
                assertArrayEquals(new Throwable[] { close }, failure.getSuppressed());
            }
        }
    }

    @Test
    void exhaustingOneInputReleasesTheSelectorWhileTheOtherStillHasElements() throws IllegalAccessException {
        final BiFunction<Integer, Integer, MergeResult> choose = (a, b) -> MergeResult.TAKE_FIRST;
        try (Stream<Integer> merged = Stream.merge(List.of(1).iterator(), List.of(2, 3).iterator(), choose)) {
            final ObjIteratorEx<Integer> iterator = merged.iteratorEx();
            assertEquals(1, iterator.next());
            assertEquals(2, iterator.next());
            for (final var field : iterator.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    field.setAccessible(true);
                    assertNotSame(choose, field.get(iterator));
                }
            }
            assertEquals(List.of(3), iterator.toList());
        }
    }

    @Test
    void compactMissingInputsDoNotBuildAMergeTree() {
        final List<Iterator<Integer>> missing = Collections.nCopies(4096, null);
        try (Stream<Integer> merged = Stream.mergeIterators(missing, (a, b) -> MergeResult.TAKE_FIRST)) {
            assertEquals(0, merged.iteratorEx().remainingForCount());
        }
        assertEquals(0, Stream.parallelMergeIterators(missing, (a, b) -> MergeResult.TAKE_FIRST, 2).count());
        assertEquals(0, IntStream.merge(Collections.nCopies(4096, null), (a, b) -> MergeResult.TAKE_FIRST).count());
    }

    @Test
    void parallelMergeRejectsAnImpossibleSnapshotBeforeAllocatingIt() {
        final List<Iterator<Integer>> inputs = new AbstractList<>() {
            @Override
            public Iterator<Integer> get(final int index) {
                throw new AssertionError("unexpected read");
            }

            @Override
            public Object[] toArray() {
                throw new AssertionError("unexpected snapshot");
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        assertThrows(IllegalStateException.class, () -> Stream.parallelMergeIterators(inputs, (a, b) -> MergeResult.TAKE_FIRST, 2));
    }

    @Test
    void recursiveIteratorSelectionCannotConsumeTheSameHeadTwice() {
        checkRecursiveMerge(choose -> Stream.merge(List.of(1).iterator(), List.of(2).iterator(), (a, b) -> choose.get()), 1, 2);
        checkRecursiveMerge(choose -> CharStream.merge(CharStream.of('a'), CharStream.of('b'), (a, b) -> choose.get()), 'a', 'b');
        checkRecursiveMerge(choose -> ByteStream.merge(ByteStream.of((byte) 1), ByteStream.of((byte) 2), (a, b) -> choose.get()), (byte) 1, (byte) 2);
        checkRecursiveMerge(choose -> ShortStream.merge(ShortStream.of((short) 1), ShortStream.of((short) 2), (a, b) -> choose.get()), (short) 1, (short) 2);
        checkRecursiveMerge(choose -> IntStream.merge(IntStream.of(1), IntStream.of(2), (a, b) -> choose.get()), 1, 2);
        checkRecursiveMerge(choose -> LongStream.merge(LongStream.of(1), LongStream.of(2), (a, b) -> choose.get()), 1L, 2L);
        checkRecursiveMerge(choose -> FloatStream.merge(FloatStream.of(1), FloatStream.of(2), (a, b) -> choose.get()), 1F, 2F);
        checkRecursiveMerge(choose -> DoubleStream.merge(DoubleStream.of(1), DoubleStream.of(2), (a, b) -> choose.get()), 1D, 2D);
    }

    private static void checkRecursiveMerge(final Function<Supplier<MergeResult>, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory, final Object left,
            final Object right) {
        final AtomicReference<Iterator<?>> cursor = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        try (var merged = factory.apply(() -> {
            if (calls.incrementAndGet() == 1) {
                assertTrue(cursor.get().hasNext()); // The pending heads already establish availability.
                cursor.get().next();
            }
            return MergeResult.TAKE_FIRST;
        })) {
            final Iterator<?> iterator = merged.iterator();
            cursor.set(iterator);
            assertThrows(IllegalStateException.class, iterator::next);
            assertEquals(left, iterator.next());
            assertEquals(right, iterator.next());
            assertFalse(iterator.hasNext());
            assertEquals(2, calls.get());
        }
    }

    @Test
    void recursiveSourceProbeLeavesTheOtherHeadPendingForRetry() {
        final AtomicReference<Iterator<?>> cursor = new AtomicReference<>();
        final Iterator<Integer> second = new Iterator<>() {
            private final Iterator<Integer> values = List.of(2).iterator();
            private boolean first = true;

            @Override
            public boolean hasNext() {
                if (first) {
                    first = false;
                    cursor.get().next();
                }
                return values.hasNext();
            }

            @Override
            public Integer next() {
                return values.next();
            }
        };
        try (Stream<Integer> merged = Stream.merge(List.of(1, 3).iterator(), second, (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)) {
            final ObjIteratorEx<Integer> iterator = merged.iteratorEx();
            cursor.set(iterator);
            assertThrows(IllegalStateException.class, iterator::next);
            assertEquals(List.of(1, 2, 3), iterator.toList());
        }

        final Iterator<Integer> shared = List.of(1, 2, 3).iterator();
        assertEquals(List.of(1, 2, 3), Stream.merge(shared, shared, (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toList());
    }

    @Test
    void hugeIteratorCollectionReachesItsFirstFailureWithoutSizingAWholeLevel() {
        final IllegalStateException failure = new IllegalStateException("read");
        final var source = List.of(1, 2).iterator();
        final List<Iterator<Integer>> iterators = broken(List.of(source), Integer.MAX_VALUE, failure);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> Stream.mergeIterators(iterators, (a, b) -> MergeResult.TAKE_FIRST)));
        assertEquals(1, source.next());
    }

    @Test
    void hugeStreamCollectionRollsBackItsShortPrefixWithoutReservingTheWholeTree() {
        final IllegalStateException failure = new IllegalStateException("read");
        final AtomicInteger closed = new AtomicInteger();
        final List<IntStream> prefix = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            prefix.add(IntStream.of(i).onClose(closed::incrementAndGet));
        }
        assertSame(failure,
                assertThrows(IllegalStateException.class, () -> IntStream.merge(broken(prefix, Integer.MAX_VALUE, failure), (a, b) -> MergeResult.TAKE_FIRST)));
        assertEquals(3, closed.get());
    }

    @Test
    void adjacentMergesPreserveOrderAcrossOddLevelsAndNullTails() {
        for (int size = 1; size <= 67; size++) {
            final List<IntStream> sources = new ArrayList<>(size);
            final List<Integer> expected = new ArrayList<>();
            final AtomicInteger closed = new AtomicInteger();
            for (int i = 0; i < size; i++) {
                if (i % 5 == 2) {
                    sources.add(null);
                } else {
                    sources.add(IntStream.of(i).onClose(closed::incrementAndGet));
                    expected.add(i);
                }
            }
            final var result = IntStream.merge(sources, (a, b) -> MergeResult.TAKE_FIRST);
            assertEquals(expected, result.boxed().toList());
            assertEquals(expected.size(), closed.get());
        }
    }

    @Test
    void oddTreeGroupsAdjacentInputsAndRetriesOnlyTheFailingSelection() {
        final List<Stream<Integer>> inputs = new ArrayList<>();
        final List<Integer> closed = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            final int id = i;
            inputs.add(Stream.just(i).onClose(() -> closed.add(id)));
        }
        final IllegalStateException failure = new IllegalStateException("selector");
        final List<String> comparisons = new ArrayList<>();
        final Stream<Integer> merged = Stream.merge(inputs, (a, b) -> {
            comparisons.add(a + "/" + b);
            if (comparisons.size() == 6) {
                throw failure;
            }
            return MergeResult.TAKE_FIRST;
        });
        try (merged) {
            final var iter = merged.iteratorEx();
            assertEquals(List.of(), comparisons);
            assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
            assertEquals(List.of("0/1", "2/3", "0/2", "4/5", "4/6", "0/4"), comparisons);
            assertEquals(0, iter.next());
            assertEquals(7, comparisons.size());
            assertEquals("0/4", comparisons.get(6));
            assertEquals(List.of(1, 2, 3, 4, 5, 6), iter.toList());
            assertFalse(iter.hasNext());
        }
        merged.close();
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6), closed);
    }

    @Test
    void duplicateInputClosesOnceEvenWhenTheLimitNeedsNoElements() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger compared = new AtomicInteger();
        final IntStream repeated = IntStream.of(1, 2).onClose(closed::incrementAndGet);
        final IntStream last = IntStream.of(3).onClose(closed::incrementAndGet);
        final IntStream merged = IntStream.merge(List.of(repeated, repeated, last), (a, b) -> {
            compared.incrementAndGet();
            return MergeResult.TAKE_FIRST;
        });
        assertEquals(0, merged.limit(0).count());
        merged.close();
        assertEquals(0, compared.get());
        assertEquals(2, closed.get());
    }
}
