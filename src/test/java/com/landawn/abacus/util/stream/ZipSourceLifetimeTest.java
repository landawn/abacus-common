package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.AbstractCollection;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.function.IntBiFunction;

@Tag("unit")
class ZipSourceLifetimeTest {

    private enum Inputs {
        OBJECT, SEQUENCE, PRIMITIVE, BOXED, ITERATORS, STREAMS
    }

    private enum Stage {
        PROBE, BEFORE_READ, AFTER_READ
    }

    private static final class ZipInput extends IntIteratorEx {
        private final Iterator<Integer> values;
        Stage stage;
        Runnable callback;

        ZipInput(final int base) {
            values = List.of(base + 1, base + 2, base + 3).iterator();
        }

        ZipInput(final Iterator<Integer> values) {
            this.values = values;
        }

        private void check(final Stage position) {
            if (stage == position && callback != null) {
                final Runnable action = callback;
                callback = null;
                action.run();
            }
        }

        @Override
        public boolean hasNext() {
            check(Stage.PROBE);
            return values.hasNext();
        }

        @Override
        public int nextInt() {
            check(Stage.BEFORE_READ);
            final int result = values.next();
            check(Stage.AFTER_READ);
            return result;
        }
    }

    private static BaseStream<?, ?, ?, ?, ?, ?, ?, ?> buildZip(final Inputs kind, final boolean pad, final ZipInput[] inputs, final boolean triple) {
        final ZipInput a = inputs[0], b = inputs[1], c = inputs[2];
        final Iterator<Integer> first = a, second = b, third = c;
        return switch (kind) {
            case OBJECT -> {
                if (triple) {
                    yield pad ? Stream.zip(first, second, third, 0, 0, 0, (x, y, z) -> x + y + z) : Stream.zip(first, second, third, (x, y, z) -> x + y + z);
                }
                yield pad ? Stream.zip(first, second, 0, 0, Integer::sum) : Stream.zip(first, second, Integer::sum);
            }
            case SEQUENCE -> {
                if (triple) {
                    yield (pad ? Seq.zip(first, second, third, 0, 0, 0, (x, y, z) -> x + y + z) : Seq.zip(first, second, third, (x, y, z) -> x + y + z))
                            .stream();
                }
                yield (pad ? Seq.zip(first, second, 0, 0, Integer::sum) : Seq.zip(first, second, Integer::sum)).stream();
            }
            case PRIMITIVE -> {
                if (triple) {
                    yield pad ? IntStream.zip(a, b, c, 0, 0, 0, (x, y, z) -> x + y + z) : IntStream.zip(a, b, c, (x, y, z) -> x + y + z);
                }
                yield pad ? IntStream.zip(a, b, 0, 0, Integer::sum) : IntStream.zip(a, b, Integer::sum);
            }
            case BOXED -> {
                if (triple) {
                    yield pad ? Stream.zip(a, b, c, 0, 0, 0, (int x, int y, int z) -> x + y + z) : Stream.zip(a, b, c, (int x, int y, int z) -> x + y + z);
                }
                yield pad ? Stream.zip(a, b, 0, 0, (int x, int y) -> x + y) : Stream.zip(a, b, (int x, int y) -> x + y);
            }
            case ITERATORS -> {
                final List<Iterator<Integer>> rows = triple ? List.of(first, second, third) : List.of(first, second);
                yield pad ? Stream.zipIterators(rows, triple ? List.of(0, 0, 0) : List.of(0, 0), row -> row.stream().mapToInt(i -> i).sum())
                        : Stream.zipIterators(rows, row -> row.stream().mapToInt(i -> i).sum());
            }
            case STREAMS -> {
                final List<IntStream> rows = triple ? List.of(IntStream.of(a), IntStream.of(b), IntStream.of(c)) : List.of(IntStream.of(a), IntStream.of(b));
                yield pad ? IntStream.zip(rows, new int[rows.size()], row -> Arrays.stream(row).sum()) : IntStream.zip(rows, row -> Arrays.stream(row).sum());
            }
        };
    }

    private static void checkZip(final Inputs kind, final boolean padded, final boolean triple, final int i, final Stage stage) {
        final ZipInput[] inputs = { new ZipInput(0), new ZipInput(10), new ZipInput(20) };
        final ZipInput target = inputs[i];
        final String label = kind + " " + padded + " " + triple + " " + i + " " + stage;
        try (var stream = buildZip(kind, padded, inputs, triple)) {
            final IteratorEx<?> view = (IteratorEx<?>) stream.iterator();
            target.stage = stage;
            target.callback = () -> {
                assertThrows(IllegalStateException.class, view::hasNext, label);
                assertThrows(IllegalStateException.class, view::next, label);
                assertThrows(IllegalStateException.class, view::count, label);
                if (stage != Stage.AFTER_READ) {
                    view.next(); // Let the failure escape before the source advances.
                }
            };

            if (stage != Stage.AFTER_READ) {
                assertThrows(IllegalStateException.class, view::next, label);
            }
            assertEquals(triple ? 33 : 12, view.next(), label);
            assertEquals(triple ? 36 : 14, view.next(), label);
            assertEquals(triple ? 39 : 16, view.next(), label);
            assertFalse(view.hasNext(), label);
            assertNull(target.callback, label);
        }
    }

    @Test
    void recursiveInputReadsCannotInterleaveUnfinishedZipRows() {
        for (final Inputs kind : Inputs.values()) {
            for (final boolean padded : List.of(false, true)) {
                for (final boolean triple : List.of(false, true)) {
                    for (int i = 0; i < (triple ? 3 : 2); i++) {
                        for (final Stage stage : Stage.values()) {
                            checkZip(kind, padded, triple, i, stage);
                        }
                    }
                }
            }
        }
    }

    @Test
    void zipFunctionMayReadTheNextCompletedRow() {
        for (final boolean padded : List.of(false, true)) {
            final Iterator<?>[] view = new Iterator<?>[1];
            final BiFunction<Integer, Integer, Integer> add = (x, y) -> {
                if (x == 1) {
                    assertEquals(14, view[0].next());
                }
                return x + y;
            };
            try (var stream = padded ? Stream.zip(source(1, 2, 3), source(11, 12, 13), 0, 0, add) : Stream.zip(source(1, 2, 3), source(11, 12, 13), add)) {
                view[0] = stream.iteratorEx();
                assertEquals(12, view[0].next());
                assertEquals(16, view[0].next());
                assertFalse(view[0].hasNext());
            }
        }
    }

    @Test
    void inputThatAdvancesBeforeThrowingKeepsItsNewPositionOnRetry() {
        for (final boolean padded : List.of(false, true)) {
            for (final boolean sequence : List.of(false, true)) {
                final Iterator<Integer> first = source(null, 2, 3);
                final ZipInput moving = new ZipInput(10);
                final Iterator<Integer> second = moving;
                final BiFunction<Integer, Integer, String> join = (x, y) -> x + "/" + y;
                final Stream<String> zipped;

                if (sequence) {
                    zipped = (padded ? Seq.zip(first, second, 0, 0, join::apply) : Seq.zip(first, second, join::apply)).stream();
                } else {
                    zipped = padded ? Stream.zip(first, second, 0, 0, join) : Stream.zip(first, second, join);
                }

                try (zipped) {
                    final Iterator<String> view = zipped.iteratorEx();
                    moving.stage = Stage.AFTER_READ;
                    moving.callback = view::next;
                    assertThrows(IllegalStateException.class, view::next); // The second input already consumed 11.
                    assertEquals("null/12", view.next());
                    assertEquals("2/13", view.next());
                    if (padded) {
                        assertEquals("3/0", view.next());
                    }
                    assertFalse(view.hasNext());
                }
            }
        }
    }

    // Some sources release their backing resource the first time they report exhaustion.
    private static Iterator<Integer> source(final Integer... values) {
        return new Iterator<>() {
            private final Iterator<Integer> delegate = Arrays.asList(values).iterator();
            private boolean finished;

            @Override
            public boolean hasNext() {
                assertFalse(finished, "polled a released input");
                finished = !delegate.hasNext();
                return !finished;
            }

            @Override
            public Integer next() {
                return delegate.next();
            }
        };
    }

    @Test
    void iterableZipPreservesOneShotCursorsAndStillOpensEveryReusableInput() {
        final List<Integer> values = List.of(1, 2, 3);
        assertEquals(List.of(2, 4, 6), Stream.zip(values, values, Integer::sum).toList());
        assertEquals(List.of(List.of(1, 1), List.of(2, 2), List.of(3, 3)), Stream.zipIterables(List.of(values, values), row -> row).toList());

        final AtomicInteger opens = new AtomicInteger();
        final Iterator<Integer> shared = source(1, 2, 3);
        final Iterable<Integer> oneShot = () -> {
            opens.incrementAndGet();
            return shared;
        };

        try (Stream<Integer> result = Stream.zip(oneShot, oneShot, Integer::sum)) {
            assertEquals(2, opens.get());
            assertEquals(List.of(3), result.toList());
        }

        final Iterator<Integer> raw = source(1, 2, 3);
        final Iterable<Integer> repeated = () -> raw;
        final Iterator<Integer> other = source(10, 20, 30);
        assertEquals(List.of(13), Stream.zip(repeated, () -> other, repeated, (a, b, c) -> a + b + c).toList());
        assertEquals(20, other.next());
    }

    @Test
    void sequentialAndParallelIterableRowsShareOneEndSignal() {
        for (final int workers : new int[] { 1, 3 }) {
            final Iterator<Integer> shared = source(1, 2, 3);
            final Iterable<Integer> repeated = () -> shared;
            assertEquals(List.of(3), Stream.parallelZip(repeated, repeated, Integer::sum, workers).toList());

            final Iterator<Integer> other = source(1, 2, 3);
            final Iterable<Integer> oneShot = () -> other;
            final var padded = Stream.parallelZip(oneShot, oneShot, 0, 5, Integer::sum, workers).toList();
            Collections.sort(padded);
            assertEquals(List.of(3, 8), padded);

            for (final boolean parallel : List.of(false, true)) {
                final Iterator<Integer> raw = source(1, 2, 3);
                final Iterable<Integer> column = () -> raw;
                final var columns = List.of(column, List.of(10, 20, 30), column);
                final var defaults = List.of(0, 0, 5);
                final var rows = parallel ? Stream.parallelZipIterables(columns, defaults, row -> row, workers).toList()
                        : Stream.zipIterables(columns, defaults, row -> row).toList();

                rows.sort((a, b) -> Integer.compare(a.get(1), b.get(1)));
                assertEquals(List.of(List.of(1, 10, 2), List.of(3, 20, 5), List.of(0, 30, 5)), rows);
            }
        }
    }

    @Test
    void iterableSnapshotsUseTheActualColumnCountAndHandleNulls() {
        for (final int hint : new int[] { 0, 1, 5 }) {
            final var inputs = new AbstractCollection<Iterable<Integer>>() {
                @Override
                public int size() {
                    return hint;
                }

                @Override
                public Iterator<Iterable<Integer>> iterator() {
                    return List.<Iterable<Integer>> of(List.of(1, 2), List.of(10, 20)).iterator();
                }
            };
            assertEquals(List.of(List.of(1, 10), List.of(2, 20)), Stream.zipIterables(inputs, row -> row).toList());
        }

        final Iterable<Integer> missing = () -> null;
        assertEquals(List.of(List.of(1, 20, 30)), Stream.zipIterables(Arrays.asList(List.of(1), null, missing), List.of(10, 20, 30), row -> row).toList());
    }

    @Test
    void absentStreamDoesNotConsumeAnEarlierRepeatedIterator() {
        for (int mode = 0; mode < 4; mode++) {
            final Iterator<Integer> raw = source(1, 2, 3);
            final ObjIteratorEx<Integer> shared = ObjIteratorEx.of(raw);
            final List<Integer> closed = new CopyOnWriteArrayList<>();
            final Stream<Integer> left = Stream.of(shared).onClose(() -> closed.add(1));
            final Stream<Integer> right = Stream.of(shared).onClose(() -> closed.add(2));
            final List<Stream<Integer>> inputs = Arrays.asList(left, right, null);
            try (Stream<Integer> rows = switch (mode) {
                case 0 -> Stream.zip(left, right, (Stream<Integer>) null, (a, b, c) -> a);
                case 1 -> Stream.parallelZip(left, right, (Stream<Integer>) null, (a, b, c) -> a, 2);
                case 2 -> Stream.zip(inputs, row -> row.get(0));
                default -> Stream.parallelZip(inputs, row -> row.get(0), 2);
            }) {
                inputs.set(2, left);
                assertFalse(rows.first().isPresent());
            }
            assertEquals(List.of(1, 2), closed);
            assertEquals(1, raw.next(), "mode " + mode);
        }
    }

    @Test
    void absentPrimitiveStreamDoesNotConsumeAnEarlierRepeatedIterator() {
        checkMissingColumn(ByteIteratorEx.of(new byte[] { 1, 2 }), ByteStream::of, inputs -> Stream.zip(inputs, row -> row[0]),
                inputs -> Stream.zip(inputs, new byte[] { 0, 0, 3 }, row -> row[0] + row[1] + row[2]));
        checkMissingColumn(CharIteratorEx.of(new char[] { 1, 2 }), CharStream::of, inputs -> Stream.zip(inputs, row -> row[0]),
                inputs -> Stream.zip(inputs, new char[] { 0, 0, 3 }, row -> row[0] + row[1] + row[2]));
        checkMissingColumn(ShortIteratorEx.of(new short[] { 1, 2 }), ShortStream::of, inputs -> Stream.zip(inputs, row -> row[0]),
                inputs -> Stream.zip(inputs, new short[] { 0, 0, 3 }, row -> row[0] + row[1] + row[2]));
        checkMissingColumn(IntIteratorEx.of(new int[] { 1, 2 }), IntStream::of, inputs -> Stream.zip(inputs, row -> row[0]),
                inputs -> Stream.zip(inputs, new int[] { 0, 0, 3 }, row -> row[0] + row[1] + row[2]));
        checkMissingColumn(LongIteratorEx.of(new long[] { 1, 2 }), LongStream::of, inputs -> Stream.zip(inputs, row -> row[0]),
                inputs -> Stream.zip(inputs, new long[] { 0, 0, 3 }, row -> (int) (row[0] + row[1] + row[2])));
        checkMissingColumn(FloatIteratorEx.of(new float[] { 1, 2 }), FloatStream::of, inputs -> Stream.zip(inputs, row -> row[0]),
                inputs -> Stream.zip(inputs, new float[] { 0, 0, 3 }, row -> (int) (row[0] + row[1] + row[2])));
        checkMissingColumn(DoubleIteratorEx.of(new double[] { 1, 2 }), DoubleStream::of, inputs -> Stream.zip(inputs, row -> row[0]),
                inputs -> Stream.zip(inputs, new double[] { 0, 0, 3 }, row -> (int) (row[0] + row[1] + row[2])));
    }

    private static <I extends Iterator<?>, S> void checkMissingColumn(final I shared, final Function<I, S> open, final Function<List<S>, Stream<?>> shortest,
            final Function<List<S>, Stream<Integer>> padded) {
        assertFalse(shortest.apply(Arrays.asList(open.apply(shared), open.apply(shared), null)).first().isPresent());
        // Both original values must still be available. Only the missing column receives its default.
        assertEquals(List.of(6), padded.apply(Arrays.asList(open.apply(shared), open.apply(shared), null)).toList());
    }

    @Test
    void oversizedZipWidthsAreRejectedBeforeOpeningStreamsOrAllocatingAnArray() {
        final int width = Integer.MAX_VALUE;
        final AtomicInteger closes = new AtomicInteger();
        try (Stream<Integer> stream = Stream.just(1).onClose(closes::incrementAndGet);
             IntStream ints = IntStream.of(2)) {
            final var columns = Collections.nCopies(width, stream);
            final var defaults = Collections.nCopies(width, 0);
            final var iterators = Collections.nCopies(width, List.of(3).iterator());
            assertThrows(IllegalStateException.class, () -> Stream.zip(columns, row -> row));
            assertThrows(IllegalStateException.class, () -> Stream.zip(ImmutableList.wrap(columns), row -> row));
            assertThrows(IllegalStateException.class, () -> Stream.parallelZip(columns, defaults, row -> row, 2));
            assertThrows(IllegalStateException.class, () -> IntStream.zip(Collections.nCopies(width, ints), row -> row[0]));
            assertThrows(IllegalStateException.class, () -> Stream.zipIterators(iterators, row -> row));
            assertThrows(IllegalStateException.class, () -> Stream.parallelZipIterators(List.of(), defaults, row -> row, 2));
            assertThrows(ArithmeticException.class, () -> Stream.zipIterables(Collections.nCopies(width, List.of(4)), row -> row));
            assertEquals(0, closes.get());
            assertEquals(1, stream.first().get());
            assertEquals(2, ints.first().get());
        }
        assertEquals(1, closes.get());
    }

    @Test
    void aRepeatedInputProducesOnlyCompleteTuplesWithoutReadingAnUnrelatedColumn() {
        for (final Inputs kind : List.of(Inputs.OBJECT, Inputs.PRIMITIVE, Inputs.BOXED, Inputs.ITERATORS, Inputs.STREAMS)) {
            for (int independent = 0; independent < 3; independent++) {
                final ZipInput shared = new ZipInput(source(1, 2, 3));
                final ZipInput other = new ZipInput(source(10, 20, 30));
                final ZipInput[] inputs = { shared, shared, shared };
                inputs[independent] = other;

                try (var stream = buildZip(kind, false, inputs, true)) {
                    final Iterator<?> cursor = stream.iterator();
                    assertTrue(cursor.hasNext());
                    assertTrue(cursor.hasNext());
                    assertEquals(13, cursor.next());
                    assertFalse(cursor.hasNext(), kind + " independent column " + independent);
                    assertThrows(NoSuchElementException.class, cursor::next);
                    assertEquals(20, other.nextInt());
                }
            }

            final ZipInput shared = new ZipInput(source(1, 2, 3, 4, 5));
            try (var stream = buildZip(kind, false, new ZipInput[] { shared, shared, shared }, true)) {
                final Iterator<?> cursor = stream.iterator();
                assertEquals(6, cursor.next());
                assertThrows(NoSuchElementException.class, cursor::next);
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    void paddedInputsShareOneEndSignalAndKeepEarlierValuesFromTheFinalRow() {
        for (final Inputs kind : List.of(Inputs.OBJECT, Inputs.PRIMITIVE, Inputs.BOXED, Inputs.ITERATORS, Inputs.STREAMS)) {
            for (final boolean triple : List.of(false, true)) {
                final ZipInput shared = new ZipInput(source(1, 2, 3));
                final ZipInput[] inputs = { shared, triple ? new ZipInput(source(10, 20, 30)) : shared, shared };
                try (var stream = buildZip(kind, true, inputs, triple)) {
                    final Iterator<?> cursor = stream.iterator();
                    assertEquals(triple ? 13 : 3, cursor.next());
                    assertTrue(cursor.hasNext());
                    assertEquals(triple ? 23 : 3, cursor.next());
                    if (triple) {
                        assertEquals(30, cursor.next());
                    }
                    assertFalse(cursor.hasNext());
                    assertThrows(NoSuchElementException.class, cursor::next);
                }
            }
        }
    }

    @Test
    void aFailedReadOfTheSameIteratorRetriesOnlyTheUnfinishedColumns() {
        for (final Inputs kind : List.of(Inputs.OBJECT, Inputs.PRIMITIVE, Inputs.BOXED, Inputs.ITERATORS, Inputs.STREAMS)) {
            for (final boolean padded : List.of(false, true)) {
                for (final Stage failure : Stage.values()) {
                    final ZipInput shared = new ZipInput(source(1, 2, 3));
                    // Make the second occurrence fail, once, before or after advancing.
                    shared.stage = Stage.AFTER_READ;
                    shared.callback = () -> {
                        shared.stage = failure;
                        shared.callback = () -> {
                            throw new IllegalStateException("interrupted input");
                        };
                    };

                    try (var stream = buildZip(kind, padded, new ZipInput[] { shared, shared, null }, false)) {
                        final Iterator<?> cursor = stream.iterator();
                        assertEquals("interrupted input", assertThrows(IllegalStateException.class, cursor::next).getMessage());
                        assertTrue(cursor.hasNext());
                        assertEquals(failure == Stage.AFTER_READ ? 4 : 3, cursor.next());
                        if (padded && failure != Stage.AFTER_READ) {
                            assertEquals(3, cursor.next());
                        }
                        assertFalse(cursor.hasNext());
                    }
                }
            }
        }
    }

    @Test
    void aFailedProbeKeepsTheLookaheadAndNullIsARealValue() {
        final Iterator<Integer> shared = source(null, 2, 3, 4, 5);
        final ZipInput middle = new ZipInput(source(10, 20, 30));
        middle.stage = Stage.PROBE;
        middle.callback = () -> {
            throw new IllegalStateException("probe");
        };

        try (Stream<String> stream = Stream.zip(shared, middle, shared, (a, b, c) -> a + "/" + b + "/" + c)) {
            final Iterator<String> cursor = stream.iteratorEx();
            assertThrows(IllegalStateException.class, cursor::hasNext);
            assertEquals("null/10/2", cursor.next());
            assertEquals("3/20/4", cursor.next());
            assertFalse(cursor.hasNext());
            assertEquals(30, middle.nextInt());
        }

        final Iterator<Integer> first = source(1, 2, 3);
        final Iterator<Integer> absent = null;
        assertFalse(Stream.zip(first, first, absent, (a, b, c) -> a).first().isPresent());
        assertEquals(1, first.next());
        assertFalse(Stream.zipIterators(Arrays.asList(first, first, absent), List::size).first().isPresent());
        assertEquals(2, first.next());
    }

    @Test
    void wideRowsDistinguishSeveralGroupsOfRepeatedIterators() {
        for (final boolean padded : List.of(false, true)) {
            final Iterator<Integer> a = source(1, 2, 3, 4, 5, 6);
            final Iterator<Integer> b = source(10, 20, 30, 40, 50);
            final List<Iterator<Integer>> inputs = List.of(a, b, a, a, b, b, a, b, a);
            final List<Integer> row = List.of(1, 10, 2, 3, 20, 30, 4, 40, 5);
            if (padded) {
                final List<Integer> defaults = List.of(-1, -2, -3, -4, -5, -6, -7, -8, -9);
                assertEquals(List.of(row, List.of(6, 50, -3, -4, -5, -6, -7, -8, -9)), Stream.zipIterators(inputs, defaults, List::copyOf).toList());
            } else {
                assertEquals(List.of(row), Stream.zipIterators(inputs, List::copyOf).toList());
            }
        }
    }

    @Test
    @Timeout(30)
    void parallelRowsDrawSuccessiveValuesFromEachRepeatedIterator() {
        for (final int workers : List.of(1, 3)) {
            final Iterator<Integer> pair = source(1, 2, 3, 4, 5);
            assertEquals(List.of(12, 34), Stream.parallelZip(pair, pair, (a, b) -> a * 10 + b, workers).sorted().toList());

            final Iterator<Integer> paddedPair = source(1, 2, 3);
            assertEquals(List.of(12, 39), Stream.parallelZip(paddedPair, paddedPair, 8, 9, (a, b) -> a * 10 + b, workers).sorted().toList());

            final Iterator<Integer> triple = source(1, 2, 3, 4, 5);
            assertEquals(List.of(123), Stream.parallelZip(triple, triple, triple, (a, b, c) -> a * 100 + b * 10 + c, workers).toList());

            final Iterator<Integer> paddedTriple = source(1, 2, 3, 4, 5);
            assertEquals(List.of(123, 459),
                    Stream.parallelZip(paddedTriple, paddedTriple, paddedTriple, 7, 8, 9, (a, b, c) -> a * 100 + b * 10 + c, workers).sorted().toList());

            final Iterator<Integer> many = source(1, 2, 3);
            assertEquals(List.of(3), Stream.parallelZipIterators(List.of(many, many), row -> row.get(0) + row.get(1), workers).toList());

            final Iterator<Integer> paddedMany = source(1, 2, 3);
            assertEquals(List.of(3, 12),
                    Stream.parallelZipIterators(List.of(paddedMany, paddedMany), List.of(8, 9), row -> row.get(0) + row.get(1), workers).sorted().toList());
        }
    }

    @Test
    @Timeout(30)
    void openedStreamsCanShareOneCursorAndStillOwnTheirSeparateCloseHandlers() {
        for (final boolean padded : List.of(false, true)) {
            for (final int workers : List.of(1, 2)) {
                final AtomicInteger closed = new AtomicInteger();
                final ObjIteratorEx<Integer> shared = ObjIteratorEx.of(source(1, 2, 3));
                final List<Stream<Integer>> inputs = List.of(Stream.of(shared).onClose(closed::incrementAndGet),
                        Stream.of(shared).onClose(closed::incrementAndGet));
                if (padded) {
                    assertEquals(List.of(12, 39), Stream.parallelZip(inputs, List.of(8, 9), row -> row.get(0) * 10 + row.get(1), workers).sorted().toList());
                } else {
                    assertEquals(List.of(12), Stream.parallelZip(inputs, row -> row.get(0) * 10 + row.get(1), workers).toList());
                }
                assertEquals(2, closed.get());
            }
        }
    }

    @Test
    void everyPrimitiveZipHandlesAnIncompleteFinalPair() {
        final ByteIterator pairsByte = ByteIterator.of(new byte[] { 1, 2, 3 });
        assertEquals(1, ByteStream.zip(pairsByte, pairsByte, (a, b) -> a).count());
        final ByteIterator paddedByte = ByteIterator.of(new byte[] { 1, 2, 3 });
        assertEquals(List.of(12, 39), Stream.zip(paddedByte, paddedByte, (byte) 8, (byte) 9, (byte a, byte b) -> (int) (a * 10 + b)).toList());

        final CharIterator pairsChar = CharIterator.of(new char[] { 1, 2, 3 });
        assertEquals(1, CharStream.zip(pairsChar, pairsChar, (a, b) -> a).count());
        final CharIterator paddedChar = CharIterator.of(new char[] { 1, 2, 3 });
        assertEquals(List.of(12, 39), Stream.zip(paddedChar, paddedChar, (char) 8, (char) 9, (char a, char b) -> (int) (a * 10 + b)).toList());

        final ShortIterator pairsShort = ShortIterator.of(new short[] { 1, 2, 3 });
        assertEquals(1, ShortStream.zip(pairsShort, pairsShort, (a, b) -> a).count());
        final ShortIterator paddedShort = ShortIterator.of(new short[] { 1, 2, 3 });
        assertEquals(List.of(12, 39), Stream.zip(paddedShort, paddedShort, (short) 8, (short) 9, (short a, short b) -> (int) (a * 10 + b)).toList());

        final IntIterator pairsInt = IntIterator.of(new int[] { 1, 2, 3 });
        assertEquals(1, IntStream.zip(pairsInt, pairsInt, (a, b) -> a).count());
        final IntIterator paddedInt = IntIterator.of(new int[] { 1, 2, 3 });
        assertEquals(List.of(12, 39), Stream.zip(paddedInt, paddedInt, 8, 9, (int a, int b) -> (int) (a * 10 + b)).toList());

        final LongIterator pairsLong = LongIterator.of(new long[] { 1, 2, 3 });
        assertEquals(1, LongStream.zip(pairsLong, pairsLong, (a, b) -> a).count());
        final LongIterator paddedLong = LongIterator.of(new long[] { 1, 2, 3 });
        assertEquals(List.of(12, 39), Stream.zip(paddedLong, paddedLong, 8, 9, (long a, long b) -> (int) (a * 10 + b)).toList());

        final FloatIterator pairsFloat = FloatIterator.of(new float[] { 1, 2, 3 });
        assertEquals(1, FloatStream.zip(pairsFloat, pairsFloat, (a, b) -> a).count());
        final FloatIterator paddedFloat = FloatIterator.of(new float[] { 1, 2, 3 });
        assertEquals(List.of(12, 39), Stream.zip(paddedFloat, paddedFloat, 8, 9, (float a, float b) -> (int) (a * 10 + b)).toList());

        final DoubleIterator pairsDouble = DoubleIterator.of(new double[] { 1, 2, 3 });
        assertEquals(1, DoubleStream.zip(pairsDouble, pairsDouble, (a, b) -> a).count());
        final DoubleIterator paddedDouble = DoubleIterator.of(new double[] { 1, 2, 3 });
        assertEquals(List.of(12, 39), Stream.zip(paddedDouble, paddedDouble, 8, 9, (double a, double b) -> (int) (a * 10 + b)).toList());
    }

    @Test
    void parallelPairsUsePaddingAfterTheFirstEndSignal() {
        assertEquals(List.of("1/10", "2/0", "3/0"), Stream.parallelZip(source(1, 2, 3), source(10), 0, 0, (a, b) -> a + "/" + b, 3).sorted().toList());
        assertEquals(List.of("null/1", "null/2"), Stream.parallelZip(source(), source(1, 2), null, 0, (a, b) -> a + "/" + b, 2).sorted().toList());
    }

    @Test
    void parallelTriplesTrackTheEndOfEachInputIndependently() {
        assertEquals(List.of("1/10/null", "2/0/30", "3/0/-1"),
                Stream.parallelZip(source(1, 2, 3), source(10), source(null, 30), 0, 0, -1, (a, b, c) -> a + "/" + b + "/" + c, 3).sorted().toList());
        assertEquals(List.of("-1/1/0", "-1/2/0"),
                Stream.parallelZip(source(), source(1, 2), source(), -1, -1, 0, (a, b, c) -> a + "/" + b + "/" + c, 2).sorted().toList());
    }

    @Test
    @Timeout(30)
    void parallelZipWithAnUnboundedPartnerRespectsFiniteInputBoundaries() {
        final AtomicInteger pulls = new AtomicInteger();
        try (Stream<Integer> infinite = Stream.generate(pulls::incrementAndGet)) {
            assertEquals(List.of(11, 22), Stream.parallelZip(infinite, Stream.of(source(10, 20)), Integer::sum, 3).sorted().toList());
        }
        assertEquals(2, pulls.get());

        // A padded zip may prefetch from the unbounded input. The shorter one is never re-opened.
        try (Stream<Integer> infinite = Stream.generate(() -> 1)) {
            assertEquals(List.of(1, 1, 1, 1), Stream.parallelZip(infinite, Stream.of(source()), 0, 0, Integer::sum, 3).limit(4).toList());
        }
    }

    @Test
    @Timeout(30)
    void closingParallelZipStopsWorkersWaitingToClaimTheNextTuple() throws Exception {
        for (int overload = 0; overload < 5; overload++) {
            checkWaitingWorker(overload, false);
        }
    }

    @Test
    @Timeout(30)
    void rejectedParallelZipStartupStopsReadersBeforeCancellingThem() throws Exception {
        checkWaitingWorker(0, true);
    }

    private static void awaitBlockedWorker(final CountDownLatch reading, final List<Thread> workers) {
        await(reading);
        // One worker holds the tuple lock while inside next(). Let the other reach that lock.
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (workers.stream().noneMatch(t -> t.getState() == Thread.State.BLOCKED) && System.nanoTime() - deadline < 0) {
            LockSupport.parkNanos(200_000);
        }
        assertTrue(workers.stream().anyMatch(t -> t.getState() == Thread.State.BLOCKED));
    }

    private static void await(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(8, TimeUnit.SECONDS));
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static void checkWaitingWorker(final int overload, final boolean reject) throws Exception {
        final List<Thread> workers = new CopyOnWriteArrayList<>();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger pulls = new AtomicInteger();
        final Iterator<Integer> first = new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (overload == 4) {
                    // The earlier occurrence of the same iterator may need to read ahead.
                    reading.countDown();
                    await(release);
                }
                return true;
            }

            @Override
            public Integer next() {
                final int value = pulls.incrementAndGet();
                reading.countDown();
                await(release);
                return value;
            }
        };

        try (ExecutorService caller = Executors.newSingleThreadExecutor();
             ExecutorService pool = Executors.newFixedThreadPool(2, command -> {
                 final Thread worker = new Thread(command);
                 workers.add(worker);
                 return worker;
             })) {
            final Iterator<Integer> second = source(1, 2, 3);
            if (reject) {
                final CountDownLatch finished = new CountDownLatch(2);
                final AsyncExecutor rejecting = new AsyncExecutor(pool) {
                    private int count;

                    @Override
                    public <R> ContinuableFuture<R> execute(final Callable<? extends R> command) {
                        if (++count == 3) {
                            awaitBlockedWorker(reading, workers);
                            throw new RejectedExecutionException();
                        }

                        final FutureTask<R> task = new FutureTask<>(command::call) {
                            @Override
                            public boolean cancel(final boolean interrupt) {
                                // Make cancellation wait for both readers. A late stop signal would
                                // let the worker waiting for the tuple lock read another pair.
                                release.countDown();
                                await(finished);
                                return false;
                            }
                        };
                        pool.execute(() -> {
                            try {
                                task.run();
                            } finally {
                                finished.countDown();
                            }
                        });
                        return ContinuableFuture.wrap(task);
                    }
                };

                try (Stream<Integer> zip = Stream.parallelZip(first, second, Integer::sum, 3, true, rejecting)) {
                    assertThrows(RejectedExecutionException.class, zip.iteratorEx()::hasNext);
                    assertEquals(1, pulls.get(), "a waiting worker read another tuple during rollback");
                } finally {
                    release.countDown();
                }
                return;
            }

            final AsyncExecutor executor = new AsyncExecutor(pool);
            final Iterator<Integer> third = source(4, 5, 6);
            final Stream<Integer> zip = switch (overload) {
                case 0 -> Stream.parallelZip(first, second, Integer::sum, 2, executor);
                case 1 -> Stream.parallelZip(first, second, third, (a, b, c) -> a + b + c, 2, executor);
                case 2 -> Stream.parallelZip(first, second, 0, 0, Integer::sum, 2, executor);
                case 4 -> Stream.parallelZip(first, first, Integer::sum, 2, executor);
                default -> Stream.parallelZip(first, second, third, 0, 0, 0, (a, b, c) -> a + b + c, 2, executor);
            };

            final Future<Boolean> pending = caller.submit(zip.iteratorEx()::hasNext);
            try (zip) {
                awaitBlockedWorker(reading, workers);
            } finally {
                release.countDown();
            }

            assertFalse(pending.get(5, TimeUnit.SECONDS));
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
            assertEquals(overload == 4 ? 0 : 1, pulls.get(), "a waiting worker read another tuple after close");
        }
    }

    // Include inherited state and compiler-generated captures, without depending on GC timing.
    private static void assertDetached(final Object owner, final Object source) throws IllegalAccessException {
        for (Class<?> type = owner.getClass(); type.getPackageName().equals(Stream.class.getPackageName()); type = type.getSuperclass()) {
            for (final Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                final Object value = field.get(owner);
                assertNotSame(source, value, field::toString);
                if (value instanceof Iterator<?>[] inputs) {
                    for (final Iterator<?> input : inputs) {
                        assertNotSame(source, input, field::toString);
                    }
                } else if (value != null && value.getClass().getEnclosingClass() == StreamBase.class) {
                    assertDetached(value, source);
                }
            }
        }
    }

    @Test
    void exhaustedPairsAndTriplesReleaseCallbacksAndPadding() throws IllegalAccessException {
        final Object padding = new Object();
        final BiFunction<Object, Object, Object> combine = (a, b) -> b;
        for (final boolean padded : List.of(false, true)) {
            final Iterator<Integer> first = source(1);
            final Iterator<Integer> second = source(2);
            try (Stream<Object> stream = padded ? Stream.zip(first, second, padding, padding, combine) : Stream.zip(first, second, combine)) {
                final Iterator<?> cursor = stream.iteratorEx();
                assertEquals(2, cursor.next());
                assertFalse(cursor.hasNext());
                assertDetached(cursor, padding);
                assertDetached(cursor, combine);
            }

            final IntBiFunction<Integer> add = Integer::sum;
            try (Stream<Integer> stream = padded ? Stream.zip(IntIterator.of(1), IntIterator.of(2), 0, 0, add)
                    : Stream.zip(IntIterator.of(1), IntIterator.of(2), add)) {
                final Iterator<?> cursor = stream.iteratorEx();
                assertEquals(3, cursor.next());
                assertThrows(NoSuchElementException.class, cursor::next);
                assertDetached(cursor, add);
            }
        }

        try (Stream<Object> stream = Stream.zip(source(1), source(), source(3), padding, padding, padding, (a, b, c) -> b)) {
            final Iterator<?> cursor = stream.iteratorEx();
            assertEquals(padding, cursor.next());
            assertThrows(NoSuchElementException.class, cursor::next);
            assertDetached(cursor, padding);
        }
    }

    @Test
    void indexedZipCommitsBeforeCallbacksAndReadsLiveArrayValues() {
        final Integer[] values = { 1, 2, 3 };
        final Iterator<?>[] cursor = new Iterator<?>[1];
        try (Stream<Integer> stream = Stream.zip(values, new Integer[] { 10, 20, 30, 40 }, (a, b) -> {
            if (a == 1) {
                values[1] = 9;
                assertEquals(29, cursor[0].next());
                throw new IllegalStateException("row consumed");
            }
            return a + b;
        })) {
            cursor[0] = stream.iteratorEx();
            assertThrows(IllegalStateException.class, cursor[0]::next);
            assertEquals(33, cursor[0].next());
            assertFalse(cursor[0].hasNext());
        }

        final AtomicInteger calls = new AtomicInteger();
        assertEquals(2, Stream.zip(new int[] { 1, 2 }, new int[] { 3, 4 }, new int[] { 5, 6 }, (a, b, c) -> calls.incrementAndGet()).count());
        assertEquals(2, calls.get());
    }

    private static void checkShortest(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream, final Iterator<?> longer) throws IllegalAccessException {
        try (stream) {
            final Iterator<?> zip = stream.iterator();
            assertEquals(11, zip.next());
            assertFalse(zip.hasNext());
            assertThrows(NoSuchElementException.class, zip::next);
            assertDetached(zip, longer);
            assertEquals(2, longer.next(), "the longer source must still be at the first unused value");
        }
    }

    @Test
    void shortestZipReleasesAnUnfinishedIteratorWithoutConsumingIt() throws IllegalAccessException {
        final Iterator<Integer> pair = source(1, 2);
        checkShortest(Stream.zip(pair, source(10), Integer::sum), pair);
        final Iterator<Integer> triple = source(1, 2);
        checkShortest(Stream.zip(source(4), source(6), triple, (a, b, c) -> a + b + c), triple);
        final Iterator<Integer> many = source(1, 2);
        checkShortest(Stream.zipIterators(List.of(many, source(4), source(6)), row -> row.get(0) + row.get(1) + row.get(2)), many);
    }

    @Test
    void shortestPrimitiveZipReleasesAnUnfinishedIteratorWithoutConsumingIt() throws IllegalAccessException {
        final IntIterator pair = IntIterator.of(1, 2);
        checkShortest(IntStream.zip(pair, IntIterator.of(10), Integer::sum), pair);
        final IntIterator triple = IntIterator.of(1, 2);
        checkShortest(IntStream.zip(IntIterator.of(4), IntIterator.of(6), triple, (a, b, c) -> a + b + c), triple);
        final IntIterator boxed = IntIterator.of(1, 2);
        checkShortest(Stream.zip(boxed, IntIterator.of(10), (int a, int b) -> a + b), boxed);
    }

    private static void verifyReleased(final Iterator<Integer> zip, final Iterator<Integer> finished) throws IllegalAccessException {
        assertEquals(11, zip.next());
        assertEquals(2, zip.next());
        assertTrue(zip.hasNext());
        assertDetached(zip, finished);
        assertEquals(3, zip.next());
        assertFalse(zip.hasNext());
    }

    private static void assertRowStorageReleased(final Iterator<?> rows) throws IllegalAccessException {
        for (Class<?> type = rows.getClass(); type != ObjIteratorEx.class; type = type.getSuperclass()) {
            for (final Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                final Object value = field.get(rows);
                assertFalse(value != null && value.getClass().isArray(), field::toString);
            }
        }
    }

    @Test
    void completedMultiInputZipsReleaseSnapshotsAndReturnIndependentRows() throws IllegalAccessException {
        for (final boolean padded : List.of(false, true)) {
            final List<Iterator<Integer>> inputs = List.of(source(1, 2), source(10, 20));
            try (Stream<List<Integer>> zip = padded ? Stream.zipIterators(inputs, List.of(7, 8), row -> row) : Stream.zipIterators(inputs, row -> row)) {
                final Iterator<List<Integer>> rows = zip.iteratorEx();
                final List<Integer> first = rows.next();
                assertEquals(List.of(2, 20), rows.next());
                assertFalse(rows.hasNext());
                assertEquals(List.of(1, 10), first);
                assertRowStorageReleased(rows);
                assertThrows(NoSuchElementException.class, rows::next);
            }
        }
    }

    @Test
    void exhaustedPrimitiveZipReleasesDefaultsEvenWithDirectNextCalls() throws IllegalAccessException {
        final int[] defaults = { 7, 8 };
        try (Stream<int[]> zip = Stream.zip(List.of(IntStream.empty(), IntStream.of(10, 20)), defaults, row -> row)) {
            final Iterator<int[]> rows = zip.iteratorEx();
            defaults[0] = -1;
            final int[] first = rows.next();
            assertEquals(7, first[0]);
            first[0] = -2;
            final int[] second = rows.next();
            assertEquals(7, second[0]);
            assertEquals(10, first[1]);
            assertEquals(20, second[1]);
            assertThrows(NoSuchElementException.class, rows::next);
            assertFalse(rows.hasNext());
            assertRowStorageReleased(rows);
        }
    }

    @Test
    void failedReadAfterPaddingNeedsARealValueToCompleteTheRow() {
        for (final boolean hasValue : List.of(false, true)) {
            final ZipInput last = new ZipInput(10);
            last.nextInt();
            last.nextInt();
            last.stage = Stage.AFTER_READ;
            last.callback = () -> {
                throw new IllegalStateException("last element consumed");
            };

            final Iterator<Integer> first = hasValue ? source((Integer) null) : source();
            try (Stream<List<Integer>> zip = Stream.zipIterators(List.of(source(), first, last), List.of(7, 8, 9), row -> row)) {
                final Iterator<List<Integer>> rows = zip.iteratorEx();
                assertThrows(IllegalStateException.class, rows::next);
                assertEquals(hasValue, rows.hasNext());
                if (hasValue) {
                    assertEquals(Arrays.asList(7, null, 9), rows.next());
                }
                assertFalse(rows.hasNext());
                assertThrows(NoSuchElementException.class, rows::next);
            }
        }
    }

    @Test
    void paddedObjectZipReleasesShorterSourceWhileDrainingLongerInput() throws IllegalAccessException {
        final Iterator<Integer> shortInput = source(10);
        try (Stream<Integer> zip = Stream.zip(source(1, 2, 3), shortInput, 0, 0, Integer::sum)) {
            verifyReleased(zip.iteratorEx(), shortInput);
        }
    }

    @Test
    void paddedPrimitiveZipReleasesShorterSourceWhileDrainingLongerInput() throws IllegalAccessException {
        final IntIterator shortInput = IntIterator.of(10);
        try (IntStream zip = IntStream.zip(shortInput, IntIterator.of(1, 2, 3), IntIterator.empty(), 0, 0, 0, (a, b, c) -> a + b + c)) {
            verifyReleased(zip.iteratorEx(), shortInput);
        }
    }

    @Test
    void paddedPrimitiveToObjectZipReleasesShorterSourceWhileDrainingLongerInput() throws IllegalAccessException {
        final IntIterator shortInput = IntIterator.of(10);
        try (Stream<Integer> zip = Stream.zip(IntIterator.of(1, 2, 3), shortInput, 0, 0, (int a, int b) -> a + b)) {
            verifyReleased(zip.iteratorEx(), shortInput);
        }
    }
}
