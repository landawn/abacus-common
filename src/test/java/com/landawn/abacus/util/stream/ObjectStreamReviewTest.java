package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.Multiset;

class ObjectStreamReviewTest extends TestBase {
    @Test
    void predicateStagesReleaseConsumedAndRejectedValues() throws ReflectiveOperationException {
        for (final boolean matches : new boolean[] { false, true }) {
            for (int operation = 0; operation < 3; operation++) {
                final Object value = new Object();
                final AtomicInteger endProbes = new AtomicInteger();
                final Stream<Object> source = Stream.of(new Iterator<Object>() {
                    private boolean read;

                    @Override
                    public boolean hasNext() {
                        if (read) {
                            endProbes.incrementAndGet();
                        }
                        return !read;
                    }

                    @Override
                    public Object next() {
                        read = true;
                        return value;
                    }
                });
                try (Stream<Object> stage = switch (operation) {
                    case 0 -> source.filter(v -> matches);
                    case 1 -> source.takeWhile(v -> matches);
                    default -> source.dropWhile(v -> !matches);
                }) {
                    final ObjIteratorEx<Object> it = stage.iteratorEx();
                    final var pending = it.getClass().getDeclaredField("next");
                    pending.setAccessible(true);
                    if (matches) {
                        assertTrue(it.hasNext());
                        assertEquals(value, it.next());
                        assertNull(pending.get(it));
                    }
                    assertFalse(it.hasNext());
                    assertNull(pending.get(it));
                    assertFalse(it.hasNext());
                    assertThrows(NoSuchElementException.class, it::next);
                    assertEquals(operation == 1 && !matches ? 0 : 1, endProbes.get());
                }
            }
        }
    }

    // Simulate a writer adding or removing a column immediately before the atomic snapshot.
    private static List<Iterator<Integer>> changingInputs(final boolean grow) {
        final List<Iterator<Integer>> inputs = new CopyOnWriteArrayList<>() {
            @Override
            public <T> T[] toArray(final T[] destination) {
                if (grow) {
                    add(List.of(2).iterator());
                } else {
                    remove(1);
                }
                return super.toArray(destination);
            }
        };
        inputs.add(List.of(1).iterator());
        if (!grow) {
            inputs.add(List.of(2).iterator());
        }
        return inputs;
    }

    @Test
    void zipUsesTheSnapshotWidthEvenWhenTheInputCollectionChanges() {
        for (final boolean grow : new boolean[] { false, true }) {
            final List<Integer> row = grow ? List.of(1, 2) : List.of(1);
            final List<Integer> wrongSize = grow ? List.of(0) : List.of(0, 0);

            assertEquals(List.of(row), Stream.zipIterators(changingInputs(grow), values -> values).toList());
            assertEquals(List.of(row), Stream.parallelZipIterators(changingInputs(grow), values -> values, 2).toList());
            assertEquals(List.of(row), Stream.zipIterators(changingInputs(grow), row, values -> values).toList());
            assertEquals(List.of(row), Stream.parallelZipIterators(changingInputs(grow), row, values -> values, 2).toList());
            assertThrows(IllegalArgumentException.class, () -> Stream.zipIterators(changingInputs(grow), wrongSize, values -> values));
            assertThrows(IllegalArgumentException.class, () -> Stream.parallelZipIterators(changingInputs(grow), wrongSize, values -> values, 2));
        }
    }

    private static IntIterator failFirstRead(final int... values) {
        return new IntIterator() {
            private final IntIterator source = IntIterator.of(values);
            private boolean failed;

            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public int nextInt() {
                if (!failed) {
                    failed = true;
                    throw new IllegalStateException("retry");
                }
                return source.nextInt();
            }
        };
    }

    @Test
    void zipKeepsEarlierColumnsWhenALaterIteratorFails() {
        final Iterator<Integer> second = failFirstRead(1, 2);
        try (Stream<String> pairs = Stream.zip(Arrays.asList(null, "x").iterator(), second, (a, b) -> a + ":" + b)) {
            final ObjIteratorEx<String> it = pairs.iteratorEx();
            assertThrows(IllegalStateException.class, it::next);
            assertEquals(List.of("null:1", "x:2"), it.toList());
        }

        final Iterator<Integer> third = failFirstRead(3);
        try (Stream<Integer> triples = Stream.zip(List.of(1).iterator(), List.of(2).iterator(), third, (a, b, c) -> a + b + c)) {
            final ObjIteratorEx<Integer> it = triples.iteratorEx();
            assertThrows(IllegalStateException.class, it::next);
            assertTrue(it.hasNext());
            assertEquals(6, it.next());
            assertFalse(it.hasNext());
        }

        try (Stream<List<Integer>> rows = Stream.zipIterators(List.of(List.of(1, 2).iterator(), failFirstRead(3, 4)), row -> row)) {
            final ObjIteratorEx<List<Integer>> it = rows.iteratorEx();
            assertThrows(IllegalStateException.class, it::next);
            assertEquals(List.of(List.of(1, 3), List.of(2, 4)), it.toList());
        }
    }

    @Test
    void zipDiscardsPartialRowsAndStopsProbingAfterTheFirstEndSignal() throws ReflectiveOperationException {
        for (int arity = 2; arity <= 4; arity++) {
            final Iterator<Integer> last = new Iterator<>() {
                private int probes;

                @Override
                public boolean hasNext() {
                    assertTrue(probes < 2, "zip probed an exhausted input");
                    return probes++ == 0;
                }

                @Override
                public Integer next() {
                    throw new IllegalStateException("failure on the last element");
                }
            };

            final Iterator<Integer> first = List.of(1).iterator();
            try (Stream<Integer> rows = switch (arity) {
                case 2 -> Stream.zip(first, last, Integer::sum);
                case 3 -> Stream.zip(first, List.of(2).iterator(), last, (a, b, c) -> a + b + c);
                default -> Stream.zipIterators(List.of(first, List.of(2).iterator(), List.of(3).iterator(), last), List::size);
            }) {
                final ObjIteratorEx<Integer> it = rows.iteratorEx();
                assertThrows(IllegalStateException.class, it::next);
                assertFalse(it.hasNext());
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);

                final var retained = it.getClass().getDeclaredField(arity == 4 ? "pending" : "valueA");
                retained.setAccessible(true);
                assertNull(retained.get(it));
            }
        }
    }

    @Test
    void zipOfPrimitiveInputsRetriesReadsButConsumesRowsOnCombinerFailure() {
        try (Stream<Integer> triples = Stream.zip(IntIterator.of(1, 2), failFirstRead(3, 4), failFirstRead(5, 6), (int a, int b, int c) -> {
            if (a == 1) {
                throw new IllegalArgumentException("combiner");
            }
            return a + b + c;
        })) {
            final ObjIteratorEx<Integer> it = triples.iteratorEx();
            assertThrows(IllegalStateException.class, it::next);
            assertThrows(IllegalStateException.class, it::next);
            assertThrows(IllegalArgumentException.class, it::next);
            assertEquals(12, it.next());
            assertFalse(it.hasNext());
        }

        try (Stream<Integer> rows = Stream.zip(List.of(IntStream.of(1), IntStream.of(failFirstRead(2))), (int[] row) -> row[0] + row[1])) {
            final ObjIteratorEx<Integer> it = rows.iteratorEx();
            assertThrows(IllegalStateException.class, it::next);
            assertEquals(3, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void membershipTestsProcessDistinctMultisetKeysWithoutExpandingCounts() {
        final AtomicInteger hashCalls = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                hashCalls.incrementAndGet();
                return 42;
            }
        };
        final Multiset<Object> requested = new Multiset<>();
        requested.add(key, 10_000);
        requested.add(null, 100);

        assertTrue(Stream.of(key, null).containsAll(requested));
        assertFalse(Stream.of(key).containsAll(requested));
        assertTrue(Stream.of(key).containsAny(requested));
        assertTrue(Stream.of(new Object()).containsNone(requested));
        assertEquals(10_100, requested.size());
        assertTrue(hashCalls.get() < 100, "membership lookup expanded repeated occurrences");
    }

    @Test
    void closingFlatMapPermitsOnlyAnAlreadyReportedRead() {
        for (final boolean array : new boolean[] { true, false }) {
            for (final boolean pending : new boolean[] { true, false }) {
                final Stream<Integer> source = array ? Stream.of(1, 2) : Stream.of(List.of(1, 2).iterator());
                final AtomicInteger closes = new AtomicInteger();
                final Stream<Integer> result = source.flatMap(i -> Stream.of(i, i + 1, i + 2).onClose(closes::incrementAndGet));
                final Iterator<Integer> it = result.iteratorEx();

                assertEquals(1, it.next());
                if (pending) {
                    assertTrue(it.hasNext());
                }

                result.close();
                if (pending) {
                    assertEquals(2, it.next());
                }

                assertThrows(NoSuchElementException.class, it::next);
                assertFalse(it.hasNext());
                assertEquals(1, closes.get());

                final Stream<Integer> primitiveSource = array ? Stream.of(1, 2) : Stream.of(List.of(1, 2).iterator());
                final IntStream ints = primitiveSource.flatMapToInt(i -> IntStream.of(i, i + 1, i + 2));
                final IntIteratorEx intIt = ints.iteratorEx();

                assertEquals(1, intIt.nextInt());
                if (pending) {
                    assertTrue(intIt.hasNext());
                }

                ints.close();
                if (pending) {
                    assertEquals(2, intIt.nextInt());
                }

                assertThrows(NoSuchElementException.class, intIt::nextInt);
                assertFalse(intIt.hasNext());
            }
        }
    }

    @Test
    void flatMapStopsWhenTheSourceClosesThePipeline() {
        for (final boolean closeOnProbe : new boolean[] { true, false }) {
            final AtomicReference<Stream<Integer>> result = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger maps = new AtomicInteger();
            final Iterator<Integer> source = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    if (closeOnProbe) {
                        result.get().close();
                    }
                    return true;
                }

                @Override
                public Integer next() {
                    reads.incrementAndGet();
                    result.get().close();
                    return 1;
                }
            };

            result.set(Stream.of(source).flatMap(i -> {
                maps.incrementAndGet();
                return Stream.of(i);
            }));

            assertFalse(result.get().iteratorEx().hasNext());
            assertEquals(closeOnProbe ? 0 : 1, reads.get());
            assertEquals(0, maps.get());
        }
    }

    private static Iterator<Integer> singleEndSource(final int size) {
        return new Iterator<>() {
            private int cursor;
            private boolean ended;

            @Override
            public boolean hasNext() {
                assertFalse(ended, "upstream was probed again after exhaustion");
                ended = cursor >= size;
                return !ended;
            }

            @Override
            public Integer next() {
                return cursor++;
            }
        };
    }

    @Test
    void chunksAndWindowsRememberExhaustionAcrossAllIteratorOperations() {
        final List<Function<Stream<Integer>, Stream<List<Integer>>>> stages = List.of(s -> s.split(3), s -> s.split(3, Collectors.toList()),
                s -> s.sliding(3, 1), s -> s.sliding(3, 2, ArrayList::new), s -> s.sliding(3, 4, Collectors.toList()));

        for (final var stage : stages) {
            for (int size = 0; size < 10; size++) {
                for (int skip = 0; skip < 5; skip++) {
                    final List<Integer> values = java.util.stream.IntStream.range(0, size).boxed().toList();
                    final List<List<Integer>> expected = stage.apply(Stream.of(values.toArray(Integer[]::new))).skip(skip).toList();

                    try (Stream<List<Integer>> windows = stage.apply(Stream.of(singleEndSource(size)))) {
                        final ObjIteratorEx<List<Integer>> it = windows.iteratorEx();
                        it.advance(skip);
                        assertEquals(expected, it.toList());
                        assertFalse(it.hasNext());
                        it.advance(1);
                        assertEquals(0, it.count());
                        assertThrows(NoSuchElementException.class, it::next);
                    }

                    try (Stream<List<Integer>> windows = stage.apply(Stream.of(singleEndSource(size)))) {
                        final ObjIteratorEx<List<Integer>> it = windows.iteratorEx();
                        it.advance(skip);
                        assertEquals(expected.size(), it.count());
                        assertFalse(it.hasNext());
                    }
                }
            }
        }
    }

    @Test
    void closingAnIdleWindowIteratorDetachesItsBuffersWithoutAnotherRead() throws ReflectiveOperationException {
        final Stream<List<Integer>> windows = Stream.of(List.of(1, 2, 3, 4).iterator()).sliding(3, 1, ArrayList::new);
        final ObjIteratorEx<List<Integer>> it = windows.iteratorEx();
        final var overlap = it.getClass().getSuperclass().getDeclaredField("overlap");
        final var scratch = it.getClass().getDeclaredField("scratch");
        overlap.setAccessible(true);
        scratch.setAccessible(true);

        try (windows) {
            assertEquals(List.of(1, 2, 3), it.next());
            assertNotNull(overlap.get(it));
            assertNotNull(scratch.get(it));
        }

        // A further hasNext() would hide a retained buffer by observing the closed flag itself.
        assertNull(overlap.get(it));
        assertNull(scratch.get(it));
    }

    @Test
    void closingWhileSkippingLargeChunksStopsTheUpstreamWalk() {
        for (final boolean split : new boolean[] { true, false }) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicReference<Stream<List<Integer>>> result = new AtomicReference<>();
            final Stream<Integer> source = Stream.generate(() -> {
                final int index = reads.incrementAndGet();
                if (index == 5) {
                    result.get().close();
                }
                return index;
            });

            result.set(split ? source.split(100_000) : source.sliding(3, 100_000));
            final ObjIteratorEx<List<Integer>> it = result.get().iteratorEx();
            it.advance(1);
            assertTrue(reads.get() >= 5 && reads.get() <= 1024);
            assertFalse(it.hasNext());
        }
    }

    @Test
    void closingDuringALargeWindowStopsItsFillAndOverlapRefill() {
        for (final boolean skip : new boolean[] { true, false }) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicReference<Stream<List<Integer>>> result = new AtomicReference<>();
            final Stream<Integer> source = Stream.generate(() -> {
                final int index = reads.incrementAndGet();
                if (index == 5) {
                    result.get().close();
                }
                return index;
            });
            result.set(source.sliding(100_000, 1));
            final ObjIteratorEx<List<Integer>> it = result.get().iteratorEx();

            if (skip) {
                it.advance(1);
            } else {
                assertEquals(1, it.next().get(0));
            }

            assertTrue(reads.get() >= 5 && reads.get() <= 2048, "window kept pulling after cancellation");
            assertFalse(it.hasNext());
        }
    }
}
