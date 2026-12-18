package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multiset;

class PrimitiveStreamReviewTest extends TestBase {
    @Test
    void immutableListsCheckTheResultSizeAfterPrimitiveStepsAndLimits() {
        final long size = 2L * Integer.MAX_VALUE;
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, size).step(2).toImmutableList());
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, size).limit(Integer.MAX_VALUE).toImmutableList());
        assertEquals(List.of(0L, 2L, 4L), LongStream.range(0, size).step(2).limit(3).toImmutableList());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void distinctRejectsRecursiveSelectionWithoutLosingACandidate(final boolean sorted) {
        for (final boolean duringProbe : new boolean[] { false, true }) {
            final IntIteratorEx[] owner = new IntIteratorEx[1];
            final IntIterator source = new IntIterator() {
                private int position;
                private boolean tried;

                private void reenter(final boolean probing) {
                    if (!tried && position == 1 && probing == duringProbe) {
                        tried = true;
                        assertThrows(IllegalStateException.class, owner[0]::hasNext);
                        assertThrows(IllegalStateException.class, owner[0]::nextInt);
                        assertThrows(IllegalStateException.class, owner[0]::count);
                        assertThrows(IllegalStateException.class, () -> owner[0].advance(1));
                    }
                }

                @Override
                public boolean hasNext() {
                    reenter(true);
                    return position < 8;
                }

                @Override
                public int nextInt() {
                    reenter(false);
                    return position++ / 2;
                }
            };

            try (IntStream unique = new IteratorIntStream(source, sorted, null).distinct()) {
                owner[0] = unique.iteratorEx();
                assertArrayEquals(new int[] { 0, 1, 2, 3 }, owner[0].toArray());
            }
        }
    }

    @Test
    void aFailedDistinctProbeCanRetryTheSameCandidate() {
        final DoubleIteratorEx[] owner = new DoubleIteratorEx[1];
        final DoubleIteratorEx source = new DoubleIteratorEx() {
            private boolean first = true;
            private int position;

            @Override
            public boolean hasNext() {
                if (first) {
                    first = false;
                    return owner[0].hasNext();
                }
                return position < 3;
            }

            @Override
            public double nextDouble() {
                return ++position;
            }
        };

        try (DoubleStream distinct = DoubleStream.of(source).distinct()) {
            owner[0] = distinct.iteratorEx();
            assertThrows(IllegalStateException.class, owner[0]::hasNext);
            assertArrayEquals(new double[] { 1, 2, 3 }, owner[0].toArray());
        }
    }

    @Test
    void distinctStopsAtTheLastPossibleCharOrShortAndReleasesItsStorage() throws ReflectiveOperationException {
        final int domain = 1 << Character.SIZE;
        final char[] chars = new char[domain + 1];
        final short[] shorts = new short[domain + 1];
        for (int i = 0; i <= domain; i++) {
            chars[i] = (char) (i * 251);
            shorts[i] = (short) (i * 251);
        }

        final AtomicInteger reads = new AtomicInteger();
        assertEquals(domain, CharStream.of(chars).onEach(v -> reads.incrementAndGet()).distinct().count());
        assertEquals(domain, reads.get());
        reads.set(0);
        assertEquals(domain, ShortStream.of(shorts).onEach(v -> reads.incrementAndGet()).distinct().count());
        assertEquals(domain, reads.get());

        try (CharStream uniqueChars = CharStream.of(chars).distinct();
             ShortStream uniqueShorts = ShortStream.of(shorts).distinct()) {
            for (final IteratorEx<?> iter : new IteratorEx<?>[] { uniqueChars.iteratorEx(), uniqueShorts.iteratorEx() }) {
                iter.advance(domain);
                final var seen = iter.getClass().getDeclaredField("seen");
                seen.setAccessible(true);
                assertNull(seen.get(iter));
                assertFalse(iter.hasNext());
            }
        }
    }

    private static IntIterator failFirstRead(final int... values) {
        return new IntIterator() {
            private int index;
            private boolean fail = true;

            @Override
            public boolean hasNext() {
                return index < values.length;
            }

            @Override
            public int nextInt() {
                if (fail) {
                    fail = false;
                    throw new IllegalStateException();
                }
                return values[index++];
            }
        };
    }

    @Test
    void zipRetriesTheFailedInputWithoutShiftingTheTuple() {
        try (IntStream pairs = IntStream.zip(IntIterator.of(1, 2), failFirstRead(10, 20), Integer::sum)) {
            final IntIteratorEx iter = pairs.iteratorEx();
            assertThrows(IllegalStateException.class, iter::nextInt);
            assertTrue(iter.hasNext());
            assertArrayEquals(new int[] { 11, 22 }, iter.toArray());
        }

        try (IntStream triples = IntStream.zip(IntIterator.of(1, 2), failFirstRead(10, 20), failFirstRead(100, 200), (a, b, c) -> a + b + c)) {
            final IntIteratorEx iter = triples.iteratorEx();
            assertThrows(IllegalStateException.class, iter::nextInt);
            assertThrows(IllegalStateException.class, iter::nextInt);
            assertArrayEquals(new int[] { 111, 222 }, iter.toArray());
        }
    }

    @Test
    void zipDoesNotProbeAnExhaustedPartnerAgain() {
        for (final boolean triple : new boolean[] { false, true }) {
            final AtomicInteger probes = new AtomicInteger();
            final IntIterator empty = new IntIterator() {
                @Override
                public boolean hasNext() {
                    probes.incrementAndGet();
                    return false;
                }

                @Override
                public int nextInt() {
                    throw new AssertionError();
                }
            };
            try (IntStream rows = triple ? IntStream.zip(IntIterator.of(1), IntIterator.of(2), empty, (a, b, c) -> a + b + c)
                    : IntStream.zip(IntIterator.of(1), empty, Integer::sum)) {
                final IntIteratorEx it = rows.iteratorEx();
                assertFalse(it.hasNext());
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::nextInt);
                assertEquals(1, probes.get());
            }
        }
    }

    @Test
    void zipFunctionFailureConsumesTheCompleteTuple() {
        try (IntStream pairs = IntStream.zip(IntIterator.of(1, 2), IntIterator.of(10, 20), (a, b) -> {
            if (a == 1) {
                throw new IllegalStateException();
            }
            return a + b;
        })) {
            final IntIteratorEx iter = pairs.iteratorEx();
            assertThrows(IllegalStateException.class, iter::nextInt);
            assertEquals(22, iter.nextInt());
            assertFalse(iter.hasNext());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void directNextAfterCloseOnlyReturnsAnAlreadyReportedValue(final boolean probeBeforeClose) {
        checkClose(ByteStream.of((byte) 1).flatMapToInt(v -> IntStream.of(1, 2, 3)), probeBeforeClose);
        checkClose(CharStream.of('a').map(v -> v).flatMap(v -> CharStream.of('a', 'b', 'c')), probeBeforeClose);
        checkClose(ShortStream.of((short) 1).flatMapToObj(v -> Stream.of(1, 2, 3)), probeBeforeClose);
        checkClose(IntStream.of(1).flatMap(v -> IntStream.of(1, 2, 3)), probeBeforeClose);
        checkClose(LongStream.of(1L).map(v -> v).flatMapToDouble(v -> DoubleStream.of(1, 2, 3)), probeBeforeClose);
        checkClose(FloatStream.of(1f).map(v -> v).flatMapToObj(v -> Stream.of(1, 2, 3)), probeBeforeClose);
        checkClose(DoubleStream.of(1d).flatMapToLong(v -> LongStream.of(1, 2, 3)), probeBeforeClose);
    }

    @SuppressWarnings("deprecation")
    private static void checkClose(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream, final boolean probeBeforeClose) {
        final Iterator<?> iterator;
        try (stream) {
            iterator = stream.iterator();
            iterator.next();
            if (probeBeforeClose) {
                assertTrue(iterator.hasNext());
                assertTrue(iterator.hasNext());
            }
        }
        if (probeBeforeClose) {
            iterator.next();
        }
        assertThrows(NoSuchElementException.class, iterator::next);
        assertFalse(iterator.hasNext());
    }

    @Test
    void upstreamProbeCanCloseBeforeTheFirstPull() {
        final IntStream[] pipeline = new IntStream[1];
        final IntIterator source = new IntIterator() {
            @Override
            public boolean hasNext() {
                pipeline[0].close();
                return true;
            }

            @Override
            public int nextInt() {
                throw new AssertionError("pulled after close");
            }
        };

        pipeline[0] = IntStream.of(source).flatMap(v -> IntStream.of(v));
        assertFalse(pipeline[0].iteratorEx().hasNext());
    }

    @Test
    void upstreamReadCanCloseBeforeMapping() {
        final Stream<?>[] pipeline = new Stream<?>[1];
        pipeline[0] = LongStream.of(1, 2).onEach(v -> pipeline[0].close()).flatMapToObj(v -> {
            throw new AssertionError("mapped after close");
        });
        assertFalse(pipeline[0].iteratorEx().hasNext());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void collectionCallbacksCanCloseAnArrayPipeline(final boolean closeInIsEmpty) {
        final IntStream[] pipeline = new IntStream[1];
        final var collection = new AbstractCollection<Integer>() {
            @Override
            public int size() {
                if (closeInIsEmpty) {
                    pipeline[0].close();
                }
                return 1;
            }

            @Override
            public Iterator<Integer> iterator() {
                if (closeInIsEmpty) {
                    throw new AssertionError("opened iterator after close");
                }
                pipeline[0].close();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        throw new AssertionError("probed iterator after close");
                    }

                    @Override
                    public Integer next() {
                        throw new AssertionError("read after close");
                    }
                };
            }
        };
        pipeline[0] = IntStream.of(1).flatmap(v -> collection);
        assertFalse(pipeline[0].iteratorEx().hasNext());
    }

    @Test
    void closeDropsPartiallyConsumedMappedArray() throws ReflectiveOperationException {
        final String[] values = { "a", "b" };
        final Stream<String> pipeline = IntStream.of(1).flatMapArrayToObj(v -> values);
        final var iter = pipeline.iteratorEx();
        assertEquals("a", iter.next());
        final var currentArray = iter.getClass().getDeclaredField("cur");
        currentArray.setAccessible(true);
        assertSame(values, currentArray.get(iter));
        pipeline.close();
        assertNull(currentArray.get(iter));
        for (final String field : new String[] { "mapper", "input" }) {
            final var retained = iter.getClass().getDeclaredField(field);
            retained.setAccessible(true);
            assertNull(retained.get(iter));
        }
        assertFalse(iter.hasNext());
    }

    @Test
    void cycleRetriesOnlyTheCachedSuffixAfterABulkReadFailure() {
        final AtomicInteger calls = new AtomicInteger();
        try (IntStream stream = IntStream.of(1, 2, 3, 4).map(v -> {
            if (calls.incrementAndGet() == 3) {
                throw new IllegalStateException();
            }
            return v;
        }).cycled(2)) {
            final IntIteratorEx iterator = stream.iteratorEx();
            assertEquals(1, iterator.nextInt());
            assertThrows(IllegalStateException.class, iterator::count);
            assertArrayEquals(new int[] { 2, 4, 1, 2, 4 }, iterator.toArray());
            assertEquals(4, calls.get());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 513, 4097 })
    void selectionDoesNotProbeTwiceBeforeReadingARank(final int rank) {
        final ShortIteratorEx input = new ShortIteratorEx() {
            private int cursor;
            private boolean ready;

            @Override
            public boolean hasNext() {
                assertFalse(ready, () -> "duplicate probe at " + cursor);
                ready = cursor < 4097;
                return ready;
            }

            @Override
            public short nextShort() {
                assertTrue(ready);
                ready = false;
                return (short) Math.min(cursor++, 3000);
            }
        };

        // Rank 1 exercises sorted max. Larger ranks exercise the heap and the handoff to a histogram.
        assertEquals(Math.min(4097 - rank, 3000), new IteratorShortStream(input, rank == 1, null).kthLargest(rank).get());
    }

    @Test
    void sortedSelectionSkipsOnlyUnobservableItemsAndConsumesTheRemainingView() {
        final int size = 100_000;
        final IntIteratorEx input = tailWithReadBudget(size, 1);
        assertEquals(size - 10, new IteratorIntStream(input, true, null).skip(3).limit(size - 6).kthLargest(7).get());
        assertEquals(3, input.remainingForCount());

        assertEquals(size - 1, new IteratorIntStream(tailWithReadBudget(size, 1), true, null).max().get());
        assertEquals(size - 1, new IteratorIntStream(tailWithReadBudget(size, 1), false, null).last().get());

        final IntIteratorEx tooShort = tailWithReadBudget(size, 0);
        assertFalse(new IteratorIntStream(tooShort, true, null).kthLargest(size + 1).isPresent());
        assertFalse(tooShort.hasNext());

        final AtomicInteger reads = new AtomicInteger();
        assertEquals(17, IntStream.range(0, 20).onEach(v -> reads.incrementAndGet()).kthLargest(3).get());
        assertEquals(20, reads.get());
    }

    @Test
    void topDelaysTheSeekAndKeepsTheFinalWindowInOrder() {
        final IntIteratorEx input = tailWithReadBudget(100_000, 3);
        try (IntStream result = new IteratorIntStream(input, true, null).top(3)) {
            assertEquals(100_000, input.remainingForCount());
            assertArrayEquals(new int[] { 99_997, 99_998, 99_999 }, result.toArray());
        }
        assertFalse(input.hasNext());
    }

    private static IntIteratorEx tailWithReadBudget(final int size, final int budget) {
        return new IntIteratorEx() {
            private int cursor;
            private int reads;

            @Override
            public boolean hasNext() {
                return cursor < size;
            }

            @Override
            public int nextInt() {
                if (++reads > budget) {
                    throw new AssertionError("walked the prefix or suffix instead of advancing");
                }
                return cursor++;
            }

            @Override
            long remainingForCount() {
                return size - cursor;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                cursor += (int) Math.min(size - cursor, n);
            }
        };
    }

    @Test
    void selectionHandlesACappedLongRangeAndGrowthAtTheArrayLimit() {
        try (LongStream range = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).skip(3)) {
            final LongIteratorEx iter = range.iteratorEx();
            assertEquals(2, StreamBase.skipToTail(iter, 2));
            assertArrayEquals(new long[] { Long.MAX_VALUE - 1, Long.MAX_VALUE }, iter.toArray());
        }

        assertEquals(Integer.MAX_VALUE - 8, StreamBase.nextSelectionCapacity(1 << 30, Integer.MAX_VALUE));
        assertThrows(OutOfMemoryError.class, () -> StreamBase.nextSelectionCapacity(Integer.MAX_VALUE - 8, Integer.MAX_VALUE));
    }

    @Test
    void ifEmptyChainsUseOneProbeAndLetGoOfTheActionAndInput() throws ReflectiveOperationException {
        final AtomicInteger probes = new AtomicInteger();
        IntStream stage = IntStream.of(new IntIterator() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return true;
            }

            @Override
            public int nextInt() {
                return 7;
            }
        });
        for (int i = 0; i < 20_000; i++) {
            stage = stage.ifEmpty(() -> {
                throw new AssertionError();
            });
        }

        final IntIteratorEx cursor;
        try (IntStream stream = stage) {
            cursor = stream.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(1, probes.get());
            assertEquals(7, cursor.nextInt());
            final Object state = ((StreamBase.EmptyActionCursor<?>) cursor).emptyAction();
            final var callback = state.getClass().getDeclaredField("action");
            callback.setAccessible(true);
            assertNull(callback.get(state));
        }
        assertFalse(cursor.hasNext());
        assertThrows(NoSuchElementException.class, cursor::nextInt);
        assertEquals(1, probes.get());
        assertSame(IntIteratorEx.empty(), ((StreamBase.EmptyActionCursor<?>) cursor).selectedInput());
    }

    @Test
    void ifEmptyKeepsCompactCountsAndAPartialCyclePosition() {
        final AtomicInteger calls = new AtomicInteger();
        final IntIteratorEx input = tailWithReadBudget(200_000, 0);
        assertEquals(100_000, IntStream.of(input).ifEmpty(calls::incrementAndGet).limit(100_000).count());
        assertEquals(100_000, input.remainingForCount());

        final IntStream cycle = IntStream.of(10, 11, 12).cycled(Long.MAX_VALUE);
        final IntIteratorEx retained = cycle.iteratorEx();
        try (IntStream view = cycle.ifEmpty(calls::incrementAndGet)) {
            final IntIteratorEx cursor = view.iteratorEx();
            assertEquals(Long.MAX_VALUE, cursor.remainingForCount());
            assertEquals(Long.MAX_VALUE, view.skip(Long.MAX_VALUE).limit(Long.MAX_VALUE).count());
            assertEquals(12, retained.nextInt());
            assertFalse(cursor.hasNext());
        }
        final IntStream repeated = IntStream.repeat(42, 100_000).ifEmpty(calls::incrementAndGet);
        assertNotNull(repeated.iteratorEx().repeatedSource());
        assertEquals(100_000, repeated.toMultiset().count(42));
        assertEquals(0, IntStream.empty().ifEmpty(calls::incrementAndGet).limit(0).count());
        assertEquals(0, calls.get());
    }

    @Test
    void ifEmptyRetriesFailedSourceProbesAndStopsOnCloseDuringALaterProbe() {
        final AtomicInteger calls = new AtomicInteger();
        final IntIteratorEx[] owner = new IntIteratorEx[1];
        final IntIteratorEx input = new IntIteratorEx() {
            private int probes;

            @Override
            public boolean hasNext() {
                if (++probes == 1) {
                    throw new IllegalArgumentException();
                }
                if (probes == 3) {
                    owner[0].closeResource();
                }
                return true;
            }

            @Override
            public int nextInt() {
                return 42;
            }
        };

        try (IntStream stream = IntStream.of(input).ifEmpty(calls::incrementAndGet)) {
            owner[0] = stream.iteratorEx();
            assertThrows(IllegalArgumentException.class, owner[0]::hasNext);
            assertTrue(owner[0].hasNext());
            assertEquals(42, owner[0].nextInt());
            assertFalse(owner[0].hasNext());
            assertThrows(NoSuchElementException.class, owner[0]::nextInt);
        }
        assertEquals(0, calls.get());
    }

    @Test
    void occurrenceViewKeepsIdentityRunsAndPreventsMutation() {
        assertNull(InternalUtil.occurrenceEntries(null));
        assertNull(InternalUtil.occurrenceEntries(List.of(1, 2)));
        assertTrue(InternalUtil.occurrenceEntries(Collections.nCopies(0, null)).isEmpty());

        final Multiset<String> values = new Multiset<>(IdentityHashMap.class);
        final String first = new String("same");
        final String second = new String("same");
        values.add(first, 3);
        values.add(second, 3);
        final var entries = InternalUtil.occurrenceEntries(ImmutableCollection.wrap(values));
        assertEquals(2, entries.size());
        assertEquals(6, entries.stream().mapToInt(Multiset.Entry::count).sum());
        assertThrows(UnsupportedOperationException.class, entries::clear);
        values.add(first);
        assertEquals(7, entries.stream().mapToInt(Multiset.Entry::count).sum());

        final var copies = InternalUtil.occurrenceEntries(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, second)));
        assertEquals(1, copies.size());
        assertSame(second, copies.iterator().next().element());
        assertEquals(Integer.MAX_VALUE, copies.iterator().next().count());
    }

    @Test
    void finalUnmatchedRunReleasesItsInputsAndRetainsOnlyTheValueAndCount() throws ReflectiveOperationException {
        final Multiset<Integer> multiset = new Multiset<>();
        multiset.add(2, 12);
        for (final var right : List.of(ImmutableCollection.wrap(multiset), ImmutableCollection.wrap(Collections.nCopies(12, 2)))) {
            try (IntStream rows = IntStream.of(1, 2).symmetricDifference(right)) {
                final IntIteratorEx cursor = rows.iteratorEx();
                assertEquals(1, cursor.nextInt());
                assertTrue(cursor.hasNext());
                for (final String name : new String[] { "ownerStream", "rightIter", "rightEntryIter", "remainingCounts" }) {
                    final var field = cursor.getClass().getDeclaredField(name);
                    field.setAccessible(true);
                    assertNull(field.get(cursor), name);
                }
                assertEquals(11, cursor.remainingForCount());
                cursor.advance(7);
                assertEquals(2, cursor.nextInt());
                assertEquals(3, cursor.count());
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void compactOccurrenceOperationsHandleMoreThanAnIntOfWrappedValues() {
        final int size = Integer.MAX_VALUE;
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(2, size);
        counts.add(null, size);
        counts.add(3, 2);
        final var right = ImmutableCollection.wrap(counts);
        assertArrayEquals(new int[] { 2, 3, 2 }, IntStream.of(0, 2, 3, 2).intersection(right).toArray());
        assertArrayEquals(new int[] { 0 }, IntStream.of(0, 2, 3, 2).difference(right).toArray());
        assertEquals(2L * size, IntStream.of(0, 2, 3, 2).symmetricDifference(right).count());
        assertEquals(size + 4L, IntStream.of(2).symmetricDifference(right).limit(size + 4L).count());
        assertArrayEquals(new int[] { 2, 0, 0 }, IntStream.of(2).symmetricDifference(right).skip(size - 2L).limit(3).toArray());
        assertArrayEquals(new int[] { 0, 3, 3 }, IntStream.of(2).symmetricDifference(right).skip(2L * size - 2).toArray());

        assertEquals(size - 1L, ByteStream.of((byte) 7).symmetricDifference(ImmutableCollection.wrap(Collections.nCopies(size, (byte) 7))).count());
        assertEquals(size + 1L, CharStream.of('z').symmetricDifference(ImmutableCollection.wrap(Collections.nCopies(size, 'a'))).count());
        assertEquals(size, ShortStream.empty().symmetricDifference(ImmutableCollection.wrap(Collections.nCopies(size, (Short) null))).count());
        assertEquals(1, LongStream.of(5, 6).difference(ImmutableCollection.wrap(Collections.nCopies(size, 5L))).count());
        assertEquals(1, FloatStream.of(-0f, 0f).intersection(ImmutableCollection.wrap(Collections.nCopies(size, -0f))).count());
        assertEquals(size - 1L, DoubleStream.of(Double.NaN).symmetricDifference(ImmutableCollection.wrap(Collections.nCopies(size, Double.NaN))).count());
    }

    @Test
    void symmetricDifferenceResumesASkipAfterAFailedRightProbe() {
        final var right = new AbstractCollection<Integer>() {
            private int openings;

            @Override
            public int size() {
                return 4;
            }

            @Override
            public Iterator<Integer> iterator() {
                if (++openings == 1) {
                    return List.of(1, 2, 3, 4).iterator();
                }

                return new Iterator<>() {
                    private int last;
                    private boolean failed;

                    @Override
                    public boolean hasNext() {
                        if (!failed && last == 1) {
                            failed = true;
                            throw new IllegalArgumentException();
                        }
                        return last < 4;
                    }

                    @Override
                    public Integer next() {
                        return ++last;
                    }
                };
            }
        };

        try (IntStream rows = IntStream.of(5).symmetricDifference(right)) {
            final IntIteratorEx cursor = rows.iteratorEx();
            final long[] left = { 4 };
            assertThrows(IllegalArgumentException.class, () -> cursor.advanceResumably(4, left));
            assertEquals(2, left[0]);
            cursor.advanceResumably(left[0], left);
            assertEquals(4, cursor.nextInt());
            cursor.advanceResumably(1, left);
            assertEquals(ObjIteratorEx.END_OF_SOURCE, left[0]);
            assertFalse(cursor.hasNext());
        }
    }
}
