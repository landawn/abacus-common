package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serial;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Seq;

@Tag("unit")
@Timeout(30)
class StreamConcatDepthTest {
    private static final int DEPTH = 12_000;

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> void checkDepth(final Function<Runnable, S> source, final BinaryOperator<S> concat,
            final ToLongFunction<S> terminal, final long expected) {
        final AtomicInteger closes = new AtomicInteger();
        final Runnable onClose = closes::incrementAndGet;
        S stream = source.apply(onClose);
        for (int i = 1; i < DEPTH; i++) {
            stream = concat.apply(stream, source.apply(onClose));
        }
        assertEquals(0, closes.get());
        assertEquals(expected, terminal.applyAsLong(stream));
        assertEquals(DEPTH, closes.get());
        stream.close();
        assertEquals(DEPTH, closes.get());
    }

    @Test
    void nestedObjectSourcesCanBeClosedOrConsumedWithoutRecursion() {
        checkDepth(r -> Stream.just(1).onClose(r), Stream::concat, stream -> {
            stream.close();
            return 0;
        }, 0);
        checkDepth(r -> Stream.just(1).onClose(r), Stream::concat, stream -> stream.first().get(), 1);
        checkDepth(r -> Stream.just(1).onClose(r), Stream::concat, Stream::count, DEPTH);
        checkDepth(r -> Stream.just(1).onClose(r), (left, right) -> Stream.concat(right, left), stream -> stream.toList().size(), DEPTH);
    }

    private static long closeWithoutReading(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
        stream.close();
        return 0;
    }

    @Test
    void deepZipMergeAndTransformCloseEveryUnopenedSource() {
        checkDepth(r -> Stream.just(1).onClose(r), (a, b) -> Stream.zip(a, b, Integer::sum), StreamConcatDepthTest::closeWithoutReading, 0);
        checkDepth(r -> Stream.just(1).onClose(r), (a, b) -> Stream.merge(b, a, (x, y) -> MergeResult.TAKE_FIRST), StreamConcatDepthTest::closeWithoutReading,
                0);
        checkDepth(r -> IntStream.of(1).onClose(r), (a, b) -> IntStream.zip(b, a, Integer::sum), StreamConcatDepthTest::closeWithoutReading, 0);
        checkDepth(r -> Stream.just(1).onClose(r), (a, b) -> a.transform(ignored -> b), StreamConcatDepthTest::closeWithoutReading, 0);
        checkDepth(r -> Stream.of(List.of(1).iterator()).onClose(r), (a, b) -> a.transform(ignored -> b), StreamConcatDepthTest::closeWithoutReading, 0);
    }

    @Test
    void deepParallelSourcesAndEntryWrappersAreClosedOnTheSameStack() {
        checkDepth(r -> Stream.just(1).onClose(r).parallel(1), (a, b) -> Stream.zip(a, b, Integer::sum).parallel(1), StreamConcatDepthTest::closeWithoutReading,
                0);
        checkDepth(r -> EntryStream.of(1, 2).onClose(r), (a, b) -> a.transform(ignored -> b), StreamConcatDepthTest::closeWithoutReading, 0);

        // Unlike inherited snapshots, links added to the parent or its cached view later
        // are reached only when that stream itself closes.
        final AtomicInteger closes = new AtomicInteger();
        Stream<Integer> stream = Stream.just(1).onClose(closes::incrementAndGet);
        for (int i = 1; i < DEPTH; i++) {
            final Stream<Integer> parent = Stream.just(2).parallel(1);
            final Stream<Integer> child = parent.map(x -> x);
            stream.transform(ignored -> parent.sequential().onClose(closes::incrementAndGet));
            stream = child;
        }
        stream.close();
        assertEquals(DEPTH, closes.get());
    }

    // A null-cause wrapper is propagated unchanged. Its getter exposes each conversion
    // boundary without installing a global exception mapper for the test.
    private static final class MappedFailure extends UndeclaredThrowableException {
        @Serial
        private static final long serialVersionUID = 1L;

        int conversions;

        MappedFailure() {
            super(null);
        }

        @Override
        public Throwable getCause() {
            conversions++;
            return null;
        }
    }

    @Test
    void singleLinksPropagateDirectlyAndPairsKeepTheirOwnFailureBoundary() {
        final MappedFailure first = new MappedFailure();
        final Stream<Integer> source = Stream.just(1).onClose(() -> {
            throw first;
        });
        final Stream<Integer> transfer = source.transform(ignored -> Stream.just(2));
        assertSame(first, assertThrows(MappedFailure.class, transfer::close));
        assertEquals(4, first.conversions); // handlers and owner of the source, then handlers and owner of the result

        final List<Integer> order = new ArrayList<>();
        final MappedFailure primary = new MappedFailure();
        final RuntimeException secondary = new IllegalArgumentException();
        final AssertionError later = new AssertionError();
        primary.addSuppressed(secondary);
        final Stream<Integer> left = Stream.of(List.of(1).iterator()).onClose(() -> {
            order.add(1);
            throw primary;
        });
        final Stream<Integer> right = Stream.just(2).onClose(() -> {
            order.add(2);
            throw secondary;
        });
        final Stream<Integer> result = Stream.zip(left, right, Integer::sum).onClose(() -> {
            order.add(3);
            throw later;
        });

        assertSame(primary, assertThrows(MappedFailure.class, result::close));
        assertEquals(5, primary.conversions); // the pair adds a conversion before the result's remaining handlers
        assertEquals(List.of(1, 2, 3), order);
        assertEquals(List.of(secondary, later), List.of(primary.getSuppressed()));
        result.close();
        assertEquals(3, order.size());
    }

    @Test
    void parallelLinkFinishesItsViewBeforeVisitingTheSibling() {
        final List<Integer> order = new ArrayList<>();
        final MappedFailure parentFailure = new MappedFailure();
        final MappedFailure viewFailure = new MappedFailure();
        final Stream<Integer> parent = Stream.just(1).parallel(1);
        parent.sequential().onClose(() -> {
            order.add(2);
            throw viewFailure;
        });
        parent.onClose(() -> {
            order.add(1);
            throw parentFailure;
        });
        final Stream<Integer> sibling = Stream.just(2).onClose(() -> order.add(3));
        final Stream<Integer> result = Stream.zip(parent, sibling, Integer::sum);

        assertSame(parentFailure, assertThrows(MappedFailure.class, result::close));
        assertEquals(List.of(1, 2, 3), order);
        assertEquals(List.of(viewFailure), List.of(parentFailure.getSuppressed()));
        assertEquals(5, parentFailure.conversions);
        assertEquals(2, viewFailure.conversions);
    }

    @Test
    void pairedSourcesRetainCustomCloseDispatchAndSharedOwnership() {
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> custom = new IteratorStream<Integer>(List.of(3).iterator()) {
            @Override
            public void close() {
                calls.incrementAndGet();
                super.close();
            }
        };
        final AtomicInteger sharedCloses = new AtomicInteger();
        final Stream<Integer> shared = Stream.just(1).onClose(sharedCloses::incrementAndGet);
        Stream.zip(Stream.zip(shared, shared, Integer::sum), custom, Integer::sum).close();
        assertEquals(1, calls.get());
        assertEquals(1, sharedCloses.get());
    }

    @Test
    void primitiveBulkOperationsAndEarlyTerminationShareTheNestedCursor() {
        checkDepth(r -> ByteStream.of((byte) 1).onClose(r), ByteStream::concat, stream -> stream.toArray().length, DEPTH);
        checkDepth(r -> CharStream.of('a').onClose(r), CharStream::concat, stream -> stream.first().get(), 'a');
        checkDepth(r -> ShortStream.of((short) 1).onClose(r), ShortStream::concat, ShortStream::count, DEPTH);
        checkDepth(r -> IntStream.of(1).onClose(r), IntStream::concat, stream -> stream.first().get(), 1);
        checkDepth(r -> LongStream.of(1).onClose(r), LongStream::concat, stream -> stream.toArray().length, DEPTH);
        checkDepth(r -> FloatStream.of(1).onClose(r), FloatStream::concat, FloatStream::count, DEPTH);
        checkDepth(r -> DoubleStream.of(1).onClose(r), DoubleStream::concat, stream -> stream.toArray().length, DEPTH);
    }

    @Test
    void countingNestedRepeatsKeepsExactSizesAndChecksOverflow() {
        assertEquals(Long.MAX_VALUE, IntStream.concat(IntStream.of(1), IntStream.concat(IntStream.empty(), IntStream.repeat(2, Long.MAX_VALUE - 1))).count());
        final IntStream overflow = IntStream.concat(IntStream.repeat(2, Long.MAX_VALUE), IntStream.of(1));
        assertThrows(ArithmeticException.class, overflow::count);
        final Stream<Integer> shifted = Stream.concat(Stream.concat(Stream.repeat(1, Long.MAX_VALUE), Stream.just(2)), Stream.just(3));
        assertEquals(Long.MAX_VALUE, shifted.skip(2).count());
    }

    @Test
    void recursiveFactoriesResumeEveryPartlyConsumedIteratorInOrder() {
        final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
        final Iterable<Integer> outer = () -> {
            assertEquals(10, active.get().next());
            return List.of(1).iterator();
        };
        final Iterable<Integer> inner = () -> {
            assertEquals(20, active.get().next());
            return List.of(10, 11).iterator();
        };

        try (Stream<Integer> stream = Stream.concatIterables(List.of(outer, inner, List.of(20, 21, 22), List.of(30)))) {
            active.set(stream.iteratorEx());
            assertEquals(List.of(1, 11, 21, 22, 30), stream.toList());
        }
    }

    @Test
    void openingAnIterablePreservesANestedSuccessfulProbeEvenIfTheFactoryFails() {
        for (final boolean fail : new boolean[] { false, true }) {
            final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
            final IllegalStateException failure = new IllegalStateException();
            final Iterable<Integer> first = () -> {
                assertTrue(active.get().hasNext());
                if (fail) {
                    throw failure;
                }
                return List.of(1).iterator();
            };
            final Iterable<Integer> second = () -> new Iterator<>() {
                private int probes;
                private boolean consumed;

                @Override
                public boolean hasNext() {
                    if (consumed) {
                        return false;
                    }
                    assertEquals(1, ++probes);
                    return true;
                }

                @Override
                public Integer next() {
                    consumed = true;
                    return 2;
                }
            };

            try (Stream<Integer> stream = Stream.concatIterables(List.of(first, second, List.of(3)))) {
                final Iterator<Integer> iterator = stream.iteratorEx();
                active.set(iterator);
                if (fail) {
                    assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
                } else {
                    assertEquals(1, iterator.next());
                }
                assertEquals(2, iterator.next());
                assertEquals(3, iterator.next());
                assertFalse(iterator.hasNext());
            }
        }
    }

    private static int number(final Object value) {
        return value instanceof Character c ? c : ((Number) value).intValue();
    }

    private static final class ReentrantEnd implements Iterator<Integer> {
        private Iterator<?> active;
        private boolean nested;
        private boolean first;
        private final boolean staleResult;

        ReentrantEnd(final boolean staleResult) {
            this.staleResult = staleResult;
        }

        @Override
        public boolean hasNext() {
            if (first) {
                return true;
            }
            if (nested) {
                return false;
            }

            nested = true;
            assertEquals(2, number(active.next()));
            // The inner read moved the concat to another input. Neither return value applies to it.
            return staleResult;
        }

        @Override
        public Integer next() {
            if (!first) {
                throw new NoSuchElementException();
            }
            first = false;
            return 1;
        }

        void check(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            check(stream, false);
        }

        @SuppressWarnings("deprecation")
        void check(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream, final boolean startWithValue) {
            try (stream) {
                nested = false;
                active = stream.iterator();
                first = startWithValue;
                if (first) {
                    assertEquals(1, number(active.next()));
                }
                if (!staleResult) {
                    assertEquals(3, number(active.next()));
                }
                assertFalse(active.hasNext());
                assertThrows(NoSuchElementException.class, active::next);
            }
        }
    }

    @Test
    void recursiveSourceProbeCanAdvanceToAnotherIterator() {
        for (final boolean stale : new boolean[] { false, true }) {
            final ReentrantEnd end = new ReentrantEnd(stale);
            final List<Integer> tail = stale ? List.of(2) : List.of(2, 3);
            end.check(Stream.concatIterators(List.of(end, tail.iterator())));
            end.check(Stream.concatIterables(List.<Iterable<Integer>> of(() -> end, tail)));
            end.check(ByteStream.concatIterators(
                    List.of(Stream.of(end).mapToByte(Integer::byteValue).iteratorEx(), Stream.of(tail).mapToByte(Integer::byteValue).iteratorEx())));
            end.check(CharStream.concatIterators(
                    List.of(Stream.of(end).mapToChar(i -> (char) (int) i).iteratorEx(), Stream.of(tail).mapToChar(i -> (char) (int) i).iteratorEx())));
            end.check(ShortStream.concatIterators(
                    List.of(Stream.of(end).mapToShort(Integer::shortValue).iteratorEx(), Stream.of(tail).mapToShort(Integer::shortValue).iteratorEx())));
            end.check(IntStream.concatIterators(
                    List.of(Stream.of(end).mapToInt(Integer::intValue).iteratorEx(), Stream.of(tail).mapToInt(Integer::intValue).iteratorEx())));
            end.check(LongStream.concatIterators(
                    List.of(Stream.of(end).mapToLong(Integer::longValue).iteratorEx(), Stream.of(tail).mapToLong(Integer::longValue).iteratorEx())));
            end.check(FloatStream.concatIterators(
                    List.of(Stream.of(end).mapToFloat(Integer::floatValue).iteratorEx(), Stream.of(tail).mapToFloat(Integer::floatValue).iteratorEx())));
            end.check(DoubleStream.concatIterators(
                    List.of(Stream.of(end).mapToDouble(Integer::doubleValue).iteratorEx(), Stream.of(tail).mapToDouble(Integer::doubleValue).iteratorEx())));
        }
    }

    @Test
    void aSharedLeafCanBeDrainedBetweenAProbeAndTheNextRead() {
        final Iterator<Integer> input = new ArrayList<>(List.of(1, 2)).iterator();
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> first = Stream.of(input).onClose(closes::incrementAndGet);

        try (Stream<Integer> stream = Stream.concat(Stream.concat(first, Stream.empty()), Stream.just(3))) {
            final Iterator<Integer> joined = stream.iteratorEx();
            assertEquals(1, joined.next());
            assertTrue(joined.hasNext());
            assertEquals(2, input.next());
            assertEquals(0, closes.get());
            assertEquals(3, joined.next());
            assertEquals(1, closes.get());
            assertFalse(joined.hasNext());
        }
        assertEquals(1, closes.get());

        final Iterator<Integer> list = List.of(1, 2).iterator();
        checkSharedLeaf(list, Stream.concatIterables(List.<Iterable<Integer>> of(() -> list, List.of(3))));
        final Iterator<Integer> array = ObjIteratorEx.of(1, 2);
        checkSharedLeaf(array, Stream.concatIterators(List.of(array, List.of(3).iterator())));
        final IntStream range = IntStream.range(1, 3);
        checkSharedLeaf(range.iteratorEx(), LongStream.concat(range.asLongStream(), LongStream.of(3)));
        final IntStream ordered = IntStream.rangeClosed(2, 1, -1).reversed();
        checkSharedLeaf(ordered.iteratorEx(), IntStream.concat(ordered, IntStream.of(3)));
        final IntIteratorEx unboxed = IntIteratorEx.from(ObjIteratorEx.of(1, 2));
        checkSharedLeaf(unboxed, IntStream.concat(IntStream.of(unboxed), IntStream.of(3)));
        final IntIteratorEx converted = IntIteratorEx.from(List.of(1, 2).iterator());
        checkSharedLeaf(converted, Stream.concat(Stream.of(converted), Stream.just(3)));
    }

    @Test
    void borrowedAndOwnedPrimitiveCursorsRecheckSharedArrayPositions() {
        for (final boolean borrowed : new boolean[] { false, true }) {
            final ByteIteratorEx bytes = ByteIteratorEx.of((byte) 1, (byte) 2);
            checkSharedLeaf(bytes, borrowed ? ByteStream.concatIterators(List.of(bytes, ByteIteratorEx.of((byte) 3)))
                    : ByteStream.concat(ByteStream.of(bytes), ByteStream.of((byte) 3)));

            final CharIteratorEx chars = CharIteratorEx.of((char) 1, (char) 2);
            checkSharedLeaf(chars, borrowed ? CharStream.concatIterators(List.of(chars, CharIteratorEx.of((char) 3)))
                    : CharStream.concat(CharStream.of(chars), CharStream.of((char) 3)));

            final ShortIteratorEx shorts = ShortIteratorEx.of((short) 1, (short) 2);
            checkSharedLeaf(shorts, borrowed ? ShortStream.concatIterators(List.of(shorts, ShortIteratorEx.of((short) 3)))
                    : ShortStream.concat(ShortStream.of(shorts), ShortStream.of((short) 3)));

            final IntIteratorEx ints = IntIteratorEx.of(1, 2);
            checkSharedLeaf(ints,
                    borrowed ? IntStream.concatIterators(List.of(ints, IntIteratorEx.of(3))) : IntStream.concat(IntStream.of(ints), IntStream.of(3)));

            final LongIteratorEx longs = LongIteratorEx.of(1, 2);
            checkSharedLeaf(longs,
                    borrowed ? LongStream.concatIterators(List.of(longs, LongIteratorEx.of(3))) : LongStream.concat(LongStream.of(longs), LongStream.of(3)));

            final FloatIteratorEx floats = FloatIteratorEx.of(1, 2);
            checkSharedLeaf(floats, borrowed ? FloatStream.concatIterators(List.of(floats, FloatIteratorEx.of(3)))
                    : FloatStream.concat(FloatStream.of(floats), FloatStream.of(3)));

            final DoubleIteratorEx doubles = DoubleIteratorEx.of(1, 2);
            checkSharedLeaf(doubles, borrowed ? DoubleStream.concatIterators(List.of(doubles, DoubleIteratorEx.of(3)))
                    : DoubleStream.concat(DoubleStream.of(doubles), DoubleStream.of(3)));
        }
    }

    @SuppressWarnings("deprecation")
    private static void checkSharedLeaf(final Iterator<?> alias, final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
        try (stream) {
            final Iterator<?> joined = stream.iterator();
            assertEquals(1, number(joined.next()));
            assertTrue(joined.hasNext());
            assertEquals(2, number(alias.next()));
            assertTrue(joined.hasNext());
            assertEquals(3, number(joined.next()));
            assertFalse(joined.hasNext());
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    void aCustomProbeStaysReservedAndItsReadFailureIsNotSwallowed() {
        for (int kind = 0; kind < 3; kind++) {
            final NoSuchElementException failure = new NoSuchElementException("read failed");
            final Iterator<Integer> input = new Iterator<>() {
                private boolean pending;
                private boolean done;

                @Override
                public boolean hasNext() {
                    assertFalse(pending, "do not repeat a successful custom probe");
                    pending = !done;
                    return pending;
                }

                @Override
                public Integer next() {
                    assertTrue(pending);
                    pending = false;
                    done = true;
                    throw failure;
                }
            };

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream = switch (kind) {
                case 0 -> Stream.concat(Stream.of(input), Stream.just(3));
                case 1 -> Stream.concatIterators(List.of(input, List.of(3).iterator()));
                default -> IntStream.concatIterators(List.of(IntIteratorEx.from(input), IntIteratorEx.of(3)));
            };
            try (stream) {
                final Iterator<?> joined = stream.iterator();
                assertTrue(joined.hasNext());
                assertTrue(joined.hasNext());
                assertSame(failure, assertThrows(NoSuchElementException.class, joined::next));
                assertEquals(3, joined.next());
                assertFalse(joined.hasNext());
            }
        }
    }

    @Test
    void retainedConcatCursorsCanAlternateAcrossASiblingBoundary() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> first = Stream.concat(Stream.of(1), Stream.of(2, 3));
        final Stream<Integer> middle = Stream.concat(first, Stream.of(4, 5).onClose(closes::incrementAndGet));
        try (Stream<Integer> pipeline = Stream.concat(middle, Stream.of(6))) {
            final Iterator<Integer> inner = middle.iteratorEx();
            final Iterator<Integer> outer = pipeline.iteratorEx();
            assertEquals(1, outer.next());
            assertEquals(2, inner.next());
            assertEquals(3, outer.next());
            assertEquals(4, inner.next());
            assertTrue(outer.hasNext());
            assertEquals(0, closes.get());
            assertEquals(5, outer.next());
            assertFalse(inner.hasNext());
            assertEquals(1, closes.get());
            assertEquals(6, outer.next());
            assertFalse(outer.hasNext());
        }
        assertEquals(1, closes.get());
    }

    @Test
    void anExhaustedIntermediateConcatIsNotClosedThroughAnEmptySlot() {
        final Stream<Integer> middle = Stream.concat(Stream.concat(Stream.of(1), Stream.of(2)), Stream.of(3));
        try (Stream<Integer> pipeline = Stream.concat(middle, Stream.of(4))) {
            final Iterator<Integer> inner = middle.iteratorEx();
            final Iterator<Integer> outer = pipeline.iteratorEx();
            assertEquals(1, outer.next());
            assertEquals(2, inner.next());
            assertEquals(3, inner.next());
            assertFalse(inner.hasNext());
            assertEquals(4, outer.next());
            assertFalse(outer.hasNext());
        }
    }

    @Test
    void closingAChildCanAdvanceAnIntermediateConcat() {
        final AtomicReference<IntIteratorEx> alias = new AtomicReference<>();
        final IntStream first = IntStream.concat(IntStream.of(1), IntStream.of(2).onClose(() -> assertEquals(3, alias.get().nextInt())));
        final IntStream middle = IntStream.concat(first, IntStream.of(3, 4));
        try (IntStream pipeline = IntStream.concat(middle, IntStream.of(5))) {
            alias.set(middle.iteratorEx());
            final IntIteratorEx outer = pipeline.iteratorEx();
            assertEquals(1, outer.nextInt());
            assertEquals(2, outer.nextInt());
            assertEquals(4, outer.nextInt());
            assertEquals(5, outer.nextInt());
            assertFalse(outer.hasNext());
        }
    }

    @Test
    void recursiveSourceProbeCanAdvanceOutOfANestedStream() {
        for (final boolean stale : new boolean[] { false, true }) {
            final ReentrantEnd end = new ReentrantEnd(stale);
            final List<Integer> tail = stale ? List.of(2) : List.of(2, 3);
            end.check(Stream.concat(Stream.of(end), Stream.of(tail)));
            end.check(Stream.concat(Stream.of(end), Stream.of(tail)), true);
            end.check(Seq.concat(Seq.of(end), Seq.of(tail)).stream(), true);
            end.check(Stream.concat(Stream.concat(Stream.<Integer> empty(), Stream.of(end)), Stream.of(tail)));
            end.check(IntStream.concat(Stream.of(end).mapToInt(Integer::intValue), Stream.of(tail).mapToInt(Integer::intValue)));
            end.check(Seq.concat(Seq.of(end), Seq.of(tail)).stream());
            end.check(Seq.concat(Seq.concat(Seq.<Integer, RuntimeException> empty(), Seq.of(end)), Seq.of(tail)).stream());
        }
    }

    @Test
    void returningTheConcatenationAsItsOwnIteratorFailsAndLeavesLaterInputsReadable() {
        final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
        final Iterable<Integer> self = active::get;
        try (Stream<Integer> stream = Stream.concatIterables(List.of(self, List.of(4)))) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            active.set(iterator);
            assertThrows(IllegalStateException.class, iterator::hasNext);
            assertEquals(4, iterator.next());
            assertFalse(iterator.hasNext());
        }
    }

    @Test
    void recursiveReadDuringVarargsIterableAcquisitionCannotStealAnotherInput() {
        final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
        final Iterable<Integer> first = () -> {
            active.get().next();
            return List.of(1).iterator();
        };
        try (Stream<Integer> stream = Stream.concat(first, List.of(2, 3))) {
            final Iterator<Integer> iterator = stream.iteratorEx();
            active.set(iterator);
            assertThrows(IllegalStateException.class, iterator::hasNext);
            assertEquals(2, iterator.next());
            assertEquals(3, iterator.next());
            assertFalse(iterator.hasNext());
        }
    }

    @Test
    void recursiveReadDuringStreamAcquisitionCannotCloseTheSourceBeingOpened() {
        final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> first = new IteratorStream<Integer>(List.of(1).iterator()) {
            @Override
            ObjIteratorEx<Integer> iteratorEx() {
                assertThrows(IllegalStateException.class, active.get()::hasNext);
                assertEquals(0, closed.get());
                return super.iteratorEx();
            }
        }.onClose(closed::incrementAndGet);

        try (Stream<Integer> stream = Stream.concat(first, Stream.of(2, 3))) {
            active.set(stream.iteratorEx());
            assertEquals(List.of(1, 2, 3), stream.toList());
        }
        assertEquals(1, closed.get());
    }

    @Test
    void failedActivationIsReleasedBeforeARetryMovesToTheNextSource() {
        final IllegalStateException failure = new IllegalStateException();
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> broken = new IteratorStream<Integer>(ObjIteratorEx.empty()) {
            @Override
            ObjIteratorEx<Integer> iteratorEx() {
                throw failure;
            }
        }.onClose(closes::incrementAndGet);

        try (Stream<Integer> combined = Stream.concat(Stream.concat(broken, Stream.just(2)), Stream.just(3))) {
            final ObjIteratorEx<Integer> input = combined.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, input::hasNext));
            assertEquals(2, input.next());
            assertEquals(1, closes.get());
            assertEquals(3, input.next());
        }
        assertEquals(1, closes.get());
    }

    @Test
    void repeatedPrimaryCanCarryAnAdditionalSuppressedFailure() {
        final IllegalStateException first = new IllegalStateException();
        final IllegalArgumentException second = new IllegalArgumentException();
        final AssertionError third = new AssertionError();
        final Runnable a = () -> {
            throw first;
        };
        final Runnable b = () -> {
            throw second;
        };
        final Runnable c = () -> {
            throw third;
        };

        final Stream<Integer> combined = Stream.concat(Stream.just(1).onClose(a), Stream.just(2).onClose(b), Stream.just(3).onClose(a).onClose(c),
                Stream.just(4).onClose(c));
        assertSame(first, assertThrows(IllegalStateException.class, combined::close));
        assertEquals(List.of(second, third), List.of(first.getSuppressed()));
    }

    @Test
    void handlersSeeCompletedSourceFailuresBeforeClosingTheNextInput() {
        final IllegalStateException first = new IllegalStateException();
        final AssertionError second = new AssertionError();
        final AtomicInteger observed = new AtomicInteger();
        final Stream<Integer> a = Stream.just(1).onClose(() -> {
            throw first;
        });
        final Stream<Integer> b = Stream.just(2).onClose(() -> {
            throw second;
        });
        final Stream<Integer> c = Stream.just(3).onClose(() -> {
            assertEquals(List.of(second), List.of(first.getSuppressed()));
            observed.incrementAndGet();
            throw second;
        });
        final Stream<Integer> combined = Stream.concat(Stream.concat(a, b), c);
        assertSame(first, assertThrows(IllegalStateException.class, combined::close));
        assertEquals(1, observed.get());
        assertEquals(List.of(second), List.of(first.getSuppressed()));
    }
}
