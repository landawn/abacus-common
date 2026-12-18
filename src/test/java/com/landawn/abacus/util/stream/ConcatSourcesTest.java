package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.Multiset;

class ConcatSourcesTest extends TestBase {
    @Test
    void sameInputReadDuringProbeCannotPublishAStaleResult() {
        for (int variant = 0; variant < 5; variant++) {
            checkProbe(variant, false);
            checkProbe(variant, true);
        }
    }

    private static void checkProbe(final int variant, final boolean warm) {
        final AtomicReference<Iterator<Integer>> owner = new AtomicReference<>();
        final Iterator<Integer> input = new Iterator<>() {
            private boolean beforeFirst = warm;
            private boolean nested;
            private final Iterator<Integer> actual = warm ? List.of(0, 1).iterator() : List.of(1).iterator();

            @Override
            public boolean hasNext() {
                final boolean present = actual.hasNext();
                if (!beforeFirst && !nested) {
                    nested = true;
                    assertEquals(1, owner.get().next());
                }
                return present;
            }

            @Override
            public Integer next() {
                beforeFirst = false;
                return actual.next();
            }
        };
        try (Stream<Integer> stream = switch (variant) {
            case 0 -> Stream.concat(Stream.of(input), Stream.of(2));
            case 1 -> Stream.concat(Stream.concat(Stream.<Integer> empty(), Stream.of(input)), Stream.of(2));
            case 2 -> IntStream.concat(Stream.of(input).mapToInt(Integer::intValue), IntStream.of(2)).boxed();
            case 3 -> Stream.concatIterables(List.<Iterable<Integer>> of(() -> input, List.of(2)));
            default -> Stream.concatIterators(List.of(input, List.of(2).iterator()));
        }) {
            final Iterator<Integer> cursor = stream.iteratorEx();
            owner.set(cursor);
            if (warm) {
                assertEquals(0, cursor.next());
            }
            assertTrue(cursor.hasNext());
            assertEquals(2, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void compactRunsSnapshotCountsAndKeepEveryIterableOpening() {
        final AtomicInteger calls = new AtomicInteger();
        final Iterable<Integer> input = () -> {
            final int value = calls.incrementAndGet();
            if (value == 2) {
                throw new IllegalArgumentException("second opening");
            }
            return List.of(value).iterator();
        };
        final Multiset<Iterable<Integer>> sources = new Multiset<>();
        sources.add(input, 4);
        sources.add(null, 9);
        try (Stream<Integer> stream = Stream.concatIterables(ImmutableCollection.wrap(sources))) {
            sources.clear();
            final Iterator<Integer> cursor = stream.iteratorEx();
            assertEquals(1, cursor.next());
            assertThrows(IllegalArgumentException.class, cursor::hasNext);
            assertEquals(3, cursor.next());
            assertEquals(4, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void repeatedIteratorsPreserveEveryOccurrenceOfTheSameCursor() {
        final AtomicInteger probes = new AtomicInteger();
        final IntIterator input = new IntIterator() {
            @Override
            public boolean hasNext() {
                return probes.getAndIncrement() % 2 == 0;
            }

            @Override
            public int nextInt() {
                return probes.get();
            }
        };
        assertEquals(List.of(1, 3, 5), Stream.concatIterators(Collections.nCopies(3, input)).toList());
        assertEquals(List.of(7, 9, 11), IntStream.concatIterators(Collections.nCopies(3, input)).boxed().toList());
    }

    @Test
    void repeatedStreamStillRejectsReuseAndHonorsCustomCloseDispatch() {
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> custom = new IteratorStream<Integer>(List.of(1).iterator()) {
            @Override
            public void close() {
                calls.incrementAndGet();
                super.close();
            }
        };
        try (Stream<Integer> result = Stream.concat(Collections.nCopies(4, custom))) {
            final Iterator<Integer> cursor = result.iteratorEx();
            assertEquals(1, cursor.next());
            assertThrows(IllegalStateException.class, cursor::hasNext);
            assertEquals(1, calls.get());
        }
        assertEquals(4, calls.get());

        final AtomicInteger closes = new AtomicInteger();
        final IntStream input = IntStream.of(2).onClose(closes::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> IntStream.concat(Collections.nCopies(3, input)).count());
        assertEquals(1, closes.get());
    }

    @Test
    void concatIterablesKeepsSnapshotAndInitializesSourcesLazily() {
        final AtomicInteger calls = new AtomicInteger();
        final Iterable<Integer> first = () -> {
            calls.incrementAndGet();
            return Arrays.asList(1, null).iterator();
        };
        final Iterable<Integer> second = () -> {
            calls.incrementAndGet();
            return List.of(2).iterator();
        };
        final List<Iterable<Integer>> sources = new ArrayList<>(Arrays.asList(null, List.of(), first, null, second));
        try (Stream<Integer> stream = Stream.concatIterables(sources)) {
            sources.clear();
            assertEquals(0, calls.get());
            final Iterator<Integer> iterator = stream.iteratorEx();
            assertEquals(1, iterator.next());
            assertEquals(1, calls.get());
            assertNull(iterator.next());
            assertEquals(2, iterator.next());
            assertEquals(2, calls.get());
            assertFalse(iterator.hasNext());
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
        }
    }

    @Test
    void concatIteratorsKeepsSnapshotAndNullElements() {
        final List<Iterator<Integer>> sources = new ArrayList<>(
                Arrays.asList(null, List.<Integer> of().iterator(), Arrays.asList(1, null).iterator(), null, List.of(2).iterator()));
        try (Stream<Integer> stream = Stream.concatIterators(sources)) {
            sources.clear();
            assertEquals(Arrays.asList(1, null, 2), stream.toList());
        }
    }

    @Test
    void repeatedFixedListsCanBeSkippedAsOneRun() {
        final int n = Integer.MAX_VALUE;
        final long total = (long) n * n;
        final var rows = ImmutableCollection.wrap(Collections.nCopies(n, ImmutableCollection.wrap(Collections.nCopies(n, "same"))));
        try (Stream<String> stream = Stream.concatIterables(rows)) {
            final ObjIteratorEx<String> cursor = stream.iteratorEx();
            assertEquals(0, cursor.skipBufferedResults(1));
            assertTrue(cursor.hasNext());
            assertEquals(total - 2, cursor.skipBufferedResults(total - 2));
            assertEquals("same", cursor.next());
            assertEquals(1, cursor.skipBufferedResults(Long.MAX_VALUE));
            assertFalse(cursor.hasNext());
        }

        assertEquals(total, Stream.concatIterables(rows).count());
        assertEquals(List.of("same", "same"), Stream.concatIterables(rows).skip(total - 2).toList());
        assertEquals(0, Stream.concatIterables(Collections.nCopies(n, List.of())).count());
    }

    @Test
    void repeatedListsKeepLiveElementsAndStopBeforeCustomFactories() {
        final List<Integer> pair = Arrays.asList(1, 2);
        final AtomicInteger opened = new AtomicInteger();
        final Iterable<Integer> changing = () -> List.of(opened.incrementAndGet()).iterator();
        final Multiset<Iterable<Integer>> inputs = new Multiset<>(LinkedHashMap.class);
        inputs.add(pair, 5);
        inputs.add(changing, 3);
        inputs.add(List.of(4), 2);
        try (Stream<Integer> stream = Stream.concatIterables(inputs)) {
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            inputs.clear();
            assertEquals(1, cursor.next());
            assertEquals(5, cursor.skipBufferedResults(5));
            pair.set(0, 7);
            assertEquals(7, cursor.next());
            assertEquals(3, cursor.skipBufferedResults(Long.MAX_VALUE));
            assertEquals(0, opened.get());
            assertEquals(List.of(1, 2, 3, 4, 4), cursor.toList());
            assertEquals(3, opened.get());
        }
    }

    @Test
    void compactInnerRunsStopAtTheCurrentConcatInput() {
        final Multiset<Integer> values = new Multiset<>();
        values.add(1, 17);
        for (int variant = 0; variant < 3; variant++) {
            try (Stream<Integer> stream = switch (variant) {
                case 0 -> Stream.concat(Stream.of(values), Stream.of(3));
                case 1 -> Stream.concatIterables(List.of(ImmutableCollection.wrap(Collections.nCopies(17, 1)), List.of(3)));
                default -> Stream.concatIterators(List.of(values.iterator(), List.of(3).iterator()));
            }) {
                final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
                assertEquals(0, cursor.skipBufferedResults(5));
                assertTrue(cursor.hasNext());
                assertEquals(5, cursor.skipBufferedResults(5));
                assertEquals(1, cursor.next());
                assertEquals(11, cursor.skipBufferedResults(Long.MAX_VALUE));
                assertEquals(0, cursor.skipBufferedResults(1));
                assertEquals(3, cursor.next());
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void concatIterablesContinuesAfterAnIteratorFactoryFailure() {
        final IllegalStateException failure = new IllegalStateException("iterator factory");
        final AtomicInteger attempts = new AtomicInteger();
        final Iterable<Integer> failing = () -> {
            attempts.incrementAndGet();
            throw failure;
        };

        try (Stream<Integer> stream = Stream.concatIterables(List.of(List.of(1), failing, List.of(2)))) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            assertEquals(1, iterator.next());
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertEquals(2, iterator.next());
            assertFalse(iterator.hasNext());
            assertEquals(1, attempts.get());
        }
    }

    @Test
    void concatDetachesAnExhaustedSnapshotWhileTheLastInputIsStillOpen() throws IllegalAccessException {
        try (Stream<Integer> stream = Stream.concatIterables(List.of(List.of(1), List.of(2, 3)))) {
            final Iterator<Integer> cursor = stream.iteratorEx();
            assertEquals(1, cursor.next());
            assertEquals(2, cursor.next());

            // Keeping the iterator alive for the last input should not pin every earlier slot.
            for (final var field : cursor.getClass().getDeclaredFields()) {
                if (List.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    assertNull(field.get(cursor));
                }
            }
            assertEquals(3, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void concatCopiesPartialArrayRangesRepeatsAndBoxedValuesIntoOneMutableList() {
        final Integer[] values = new Integer[776];
        Arrays.setAll(values, i -> i);
        final List<Integer> expected = new ArrayList<>(Arrays.asList(values).subList(11, 744));
        expected.addAll(Arrays.asList(null, null, null, 3, 4));
        expected.addAll(Arrays.asList(values));

        try (Stream<Integer> stream = Stream.concat(Stream.of(values, 10, 744), Stream.<Integer> repeat(null, 3), Stream.range(3, 5), Stream.of(values))) {
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            assertEquals(10, cursor.next());
            assertTrue(cursor.hasNext());
            final List<Integer> result = cursor.toList();
            assertEquals(expected, result);
            result.clear();
            assertEquals(11, values[11]);
            assertFalse(cursor.hasNext());
        }
    }
}
