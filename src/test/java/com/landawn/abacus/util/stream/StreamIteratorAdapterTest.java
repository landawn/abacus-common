package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StreamIteratorAdapterTest {
    private static final class FailingIterator<T> implements Iterator<T> {
        private final List<T> values;
        private final RuntimeException failure = new IllegalStateException("transient read failure");
        private int index;
        private boolean failed;

        FailingIterator(final List<T> values) {
            this.values = values;
        }

        @Override
        public boolean hasNext() {
            return index < values.size();
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            if (!failed && index == 2) {
                failed = true;
                throw failure;
            }

            return values.get(index++);
        }
    }

    private static <T> void verifyStep(final List<T> values, final Function<Iterator<T>, IteratorEx<T>> adapter) {
        final FailingIterator<T> source = new FailingIterator<>(values);
        try (Stream<T> stream = Stream.of(adapter.apply(source)).step(3)) {
            final Iterator<T> iter = stream.iteratorEx();
            assertEquals(values.get(0), iter.next());
            assertSame(source.failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertEquals(values.get(3), iter.next());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void primitiveIteratorsKeepTheirStepProgressWhenUsedAsObjectSources() {
        verifyStep(List.of((byte) 1, (byte) 2, (byte) 3, (byte) 4), ByteIteratorEx::from);
        verifyStep(List.of('a', 'b', 'c', 'd'), CharIteratorEx::from);
        verifyStep(List.of((short) 1, (short) 2, (short) 3, (short) 4), ShortIteratorEx::from);
        verifyStep(List.of(1, 2, 3, 4), IntIteratorEx::from);
        verifyStep(List.of(1L, 2L, 3L, 4L), LongIteratorEx::from);
        verifyStep(List.of(1f, 2f, 3f, 4f), FloatIteratorEx::from);
        verifyStep(List.of(1d, 2d, 3d, 4d), DoubleIteratorEx::from);
    }

    @Test
    void deferredPrimitiveSourceResumesTheUnfinishedGap() {
        verifyStep(List.of(1, 2, 3, 4), it -> ObjIteratorEx.defer(() -> IntIteratorEx.from(it)));
    }

    @Test
    void collectionIteratorPreservesResumableSkip() {
        verifyStep(List.of(1, 2, 3, 4), it -> ObjIteratorEx.of(new SourceCollection(() -> ObjIteratorEx.of(it))));
        verifyStep(List.of(1, 2, 3, 4), it -> ObjIteratorEx.of(new SourceCollection(() -> IntIteratorEx.from(it))));
    }

    @Test
    void countingSelectionsConsumesTheLiveListCursorAndRespectsPendingGaps() {
        final List<Integer> data = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        for (final List<Integer> values : List.of(data, new ArrayList<>(data), Arrays.asList(data.toArray(Integer[]::new)))) {
            final Iterator<Integer> source = values.iterator();
            try (Stream<Integer> selection = Stream.of(source).step(2).step(2).intersperse(0)) {
                final ObjIteratorEx<Integer> cursor = selection.iteratorEx();
                assertEquals(1, cursor.next());
                assertEquals(2, cursor.count()); // delimiter, then 5
                assertFalse(source.hasNext());
                assertFalse(cursor.hasNext());
                assertEquals(0, cursor.count());
            }

            final Iterator<Integer> shared = values.iterator();
            try (Stream<Integer> selection = Stream.of(shared).step(3)) {
                final ObjIteratorEx<Integer> cursor = selection.iteratorEx();
                assertEquals(1, cursor.next());
                assertEquals(2, shared.next());
                assertTrue(cursor.hasNext()); // consume the gap before counting
                assertEquals(2, cursor.count());
                assertFalse(shared.hasNext());
            }
        }
    }

    @Test
    void aNestedStepSeeksOnceTheFirstBatchRevealsTheRemainingSize() {
        final class LateSize extends ObjIteratorEx<Long> {
            long position;
            int advances;

            @Override
            public boolean hasNext() {
                return position < Long.MAX_VALUE;
            }

            @Override
            public Long next() {
                return position++;
            }

            @Override
            public void advance(final long n) {
                advances++;
                position += Math.min(n, Long.MAX_VALUE - position);
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return position >= 40;
            }

            @Override
            long remainingForCount() {
                return supportsFailureAtomicAdvance() ? Long.MAX_VALUE - position : -1;
            }
        }
        final LateSize source = new LateSize();
        final long stride = 1L << 40;
        try (Stream<Long> steps = Stream.of(source).step(40).step(stride)) {
            final var cursor = steps.iteratorEx();
            assertEquals(0L, cursor.next());
            assertEquals(40 * stride, cursor.next());
            assertEquals(40 * stride + 1, source.position);
            assertTrue(source.advances < 32, "seeks after the first batch " + source.advances);
        }
    }

    @Test
    void countingAListSelectionRetainsTheOriginalFailFastCheck() {
        final List<Integer> values = new ArrayList<>(List.of(1, 2, 3));
        try (Stream<Integer> step = Stream.of(values.iterator()).step(2)) {
            assertEquals(1, step.iteratorEx().next());
            values.add(4);
            assertThrows(ConcurrentModificationException.class, step::count);
        }
    }

    @Test
    void aStepCanReduceAnOversizedSequenceOfDelimitersToAFiniteCount() {
        // Starting at two values, each intersperse doubles the number of gaps.
        // 2^63 gaps overflow a long, but selecting every third value fits.
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (int mode = 0; mode < 3; mode++) {
                final Iterator<Integer> input = List.of(1, 2).iterator();
                Stream<Integer> values = Stream.of(input);
                for (int i = 0; i < 63; i++) {
                    values = values.intersperse(0);
                }
                try (Stream<Integer> expanded = values) {
                    switch (mode) {
                        case 0 -> assertThrows(ArithmeticException.class, expanded::count);
                        case 1 -> assertEquals(Long.MAX_VALUE / 3 + 1, expanded.step(3).count());
                        default -> assertEquals(Long.MAX_VALUE, expanded.iteratorEx().countForTerminal(2));
                    }
                    assertFalse(input.hasNext());
                }
            }
        });
    }

    private static Stream<Integer> insertDelimiters(Stream<Integer> values, final int layers) {
        for (int i = 1; i <= layers; i++) {
            values = values.intersperse(-i);
        }
        return values;
    }

    @Test
    void sizeAndPositionFollowALiveInnerDelimiterCursor() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            final Stream<Integer> first = Stream.of(1, 2).intersperse(0);
            final ObjIteratorEx<Integer> inner = first.iteratorEx();
            try (Stream<Integer> rest = insertDelimiters(first, 54)) {
                final ObjIteratorEx<Integer> values = rest.iteratorEx();
                assertTrue(values.hasNext());
                assertEquals((1L << 55) + 1, values.remainingForCount());
                assertEquals(1, inner.next());
                assertEquals((1L << 54) + 1, values.remainingForCount());
                values.advance(1L << 54);
                assertEquals(2, values.next());
                assertFalse(inner.hasNext());
            }
        });
    }

    @Test
    void countingAndSkippingNestedDelimitersUsesOnlyTheRequiredListElements() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (final List<Integer> values : List.of(List.of(5, 7), Arrays.asList(5, 7), new ArrayList<>(List.of(5, 7)))) {
                assertEquals((1L << 62) + 1, insertDelimiters(Stream.of(values), 63).step(2).count());

                final Iterator<Integer> source = values.iterator();
                assertEquals(List.of(5, -34), insertDelimiters(Stream.of(source), 74).step(1L << 40).limit(2).toList());
                assertEquals(7, source.next()); // only delimiters separated the selected values
            }
        });
    }

    @Test
    void deeplyNestedDelimitersCanBeReadOrCountedWithoutRecursion() {
        final int layers = 10_000;
        assertEquals(List.of(7, -layers, 1 - layers, -layers), insertDelimiters(Stream.repeat(7, 2), layers).limit(4).toList());
        try (Stream<Integer> values = insertDelimiters(Stream.of(1, 2), layers)) {
            assertThrows(ArithmeticException.class, values.step(1L << 32).step(1L << 32)::count);
        }
    }

    @Test
    void nestedDelimitersDoNotHideOrCommitAFailedCustomProbe() {
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            private final Iterator<Integer> values = List.of(10, 20).iterator();

            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 3) {
                    throw new IllegalStateException("third probe");
                }
                return values.hasNext();
            }

            @Override
            public Integer next() {
                return values.next();
            }
        };
        try (Stream<Integer> result = insertDelimiters(Stream.of(source), 3)) {
            assertThrows(IllegalStateException.class, result.iteratorEx()::next);
            assertEquals(List.of(10, -3, -2, -3, -1, -3, -2, -3, 20), result.toList());
        }
    }

    @Test
    void countingAStepCanResumeAfterAnUpstreamFailureInsideAGap() {
        final FailingIterator<Integer> source = new FailingIterator<>(List.of(1, 2, 3, 4, 5, 6, 7));
        try (Stream<Integer> stream = Stream.of(source).step(3)) {
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            assertSame(source.failure, assertThrows(IllegalStateException.class, cursor::count));
            assertEquals(4, cursor.next());
            assertEquals(1, cursor.count());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void stepStopsAtTheFirstEndSignalInsideTheGap() {
        final Iterator<Integer> source = new Iterator<>() {
            private final Iterator<Integer> values = List.of(1, 2).iterator();
            private boolean finished;

            @Override
            public boolean hasNext() {
                assertFalse(finished, "source already released");
                finished = !values.hasNext();
                return !finished;
            }

            @Override
            public Integer next() {
                return values.next();
            }
        };
        try (Stream<Integer> stream = Stream.of(IntIteratorEx.from(source)).step(3)) {
            final Iterator<Integer> iter = stream.iteratorEx();
            assertEquals(1, iter.next());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    // An iterator can inherit a faster advance from an interface as well as from a superclass.
    private interface SkippingIterator extends IteratorEx<Integer> {
        void skipOne();

        @Override
        default void advance(long n) {
            while (n-- > 0 && hasNext()) {
                skipOne();
            }
        }
    }

    @Test
    void stepUsesTheAdvanceInheritedFromAnInterface() {
        final SkippingIterator source = new SkippingIterator() {
            private final Iterator<Integer> values = List.of(0, 1, 2, 3, 4, 5).iterator();

            @Override
            public void skipOne() {
                values.next();
            }

            @Override
            public boolean hasNext() {
                return values.hasNext();
            }

            @Override
            public Integer next() {
                final int value = values.next();
                assertEquals(0, value % 3, "step should delegate the gap to advance");
                return value;
            }
        };
        assertEquals(List.of(0, 3), Stream.of(source).step(3).toList());
    }

    private static final class SourceCollection extends AbstractCollection<Integer> {
        private final Supplier<Iterator<Integer>> supplier;
        private int sizeRequests;

        SourceCollection(final Supplier<Iterator<Integer>> supplier) {
            this.supplier = supplier;
        }

        @Override
        public int size() {
            sizeRequests++;
            return 4;
        }

        @Override
        public Iterator<Integer> iterator() {
            return supplier.get();
        }
    }

    @Test
    void shortCircuitChecksCollectionEmptinessOnlyOnce() {
        final SourceCollection source = new SourceCollection(() -> List.of(1, 2, 3, 4).iterator());
        assertTrue(Stream.of(source).first().isPresent());
        assertEquals(1, source.sizeRequests);
    }

    private static <T> void verifySingleScan(final T value, final Function<Collection<T>, T> first) {
        final AtomicInteger sizeRequests = new AtomicInteger();
        final Collection<T> source = new AbstractCollection<>() {
            @Override
            public Iterator<T> iterator() {
                return List.of(value).iterator();
            }

            @Override
            public int size() {
                sizeRequests.incrementAndGet();
                return 1;
            }
        };
        assertEquals(value, first.apply(source));
        assertEquals(1, sizeRequests.get());
    }

    @Test
    void primitiveFactoriesAvoidRescanningCollectionViews() {
        verifySingleScan((byte) 1, c -> ByteStream.of(c).first().orElseThrow());
        verifySingleScan('a', c -> CharStream.of(c).first().orElseThrow());
        verifySingleScan((short) 2, c -> ShortStream.of(c).first().orElseThrow());
        verifySingleScan(3, c -> IntStream.of(c).first().orElseThrow());
        verifySingleScan(4L, c -> LongStream.of(c).first().orElseThrow());
        verifySingleScan(5f, c -> FloatStream.of(c).first().orElseThrow());
        verifySingleScan(6d, c -> DoubleStream.of(c).first().orElseThrow());
    }

    @Test
    void appendAndPrependAvoidRescanningCollectionViews() {
        verifySingleScan(1, c -> Stream.<Integer> empty().append(c).first().orElseThrow());
        verifySingleScan(1, c -> Stream.of(2).prepend(c).first().orElseThrow());
    }

    @Test
    void mapFactoriesAvoidRepeatedSizeChecksOnTheMapAndItsViews() {
        final AtomicInteger sizeRequests = new AtomicInteger();
        final Map<Integer, Integer> map = new AbstractMap<>() {
            @Override
            public Set<Entry<Integer, Integer>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public Iterator<Entry<Integer, Integer>> iterator() {
                        return List.of(Map.entry(1, 2)).iterator();
                    }

                    @Override
                    public int size() {
                        sizeRequests.incrementAndGet();
                        return 1;
                    }
                };
            }
        };

        assertTrue(Stream.of(map).first().isPresent());
        assertEquals(1, sizeRequests.getAndSet(0));
        assertTrue(EntryStream.of(map).first().isPresent());
        assertEquals(1, sizeRequests.getAndSet(0));
        assertTrue(Stream.ofKeys(map).first().isPresent());
        assertEquals(1, sizeRequests.getAndSet(0));
        assertTrue(Stream.ofValues(map).first().isPresent());
        assertEquals(1, sizeRequests.getAndSet(0));
        assertTrue(Stream.ofKeys(map, v -> true).first().isPresent());
        assertEquals(1, sizeRequests.getAndSet(0));
        assertTrue(Stream.ofValues(map, (k, v) -> true).first().isPresent());
        assertEquals(1, sizeRequests.get());
    }
}
