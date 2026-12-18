package com.landawn.abacus.util;

import static java.lang.Long.MAX_VALUE;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.UncheckedException;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
class SeqBoundariesAndRetentionTest {
    @Test
    void mapMultiReleasesTheSourceAndMapperOnCloseOrExhaustion() throws Exception {
        for (final boolean consume : List.of(false, true)) {
            final Seq<Integer, RuntimeException> source = Seq.of(1, 2);
            final var input = source.iteratorEx();
            final Throwables.BiConsumer<Integer, Consumer<Integer>, RuntimeException> mapper = (n, out) -> {
                out.accept(n);
                out.accept(-n);
            };

            try (Seq<Integer, RuntimeException> mapped = source.mapMulti(mapper)) {
                final var output = mapped.iteratorEx();
                assertEquals(1, output.next());
                if (consume) {
                    assertEquals(List.of(-1, 2, -2), output.toList());
                } else {
                    mapped.close();
                }
                assertReleased(output, input);
                assertReleased(output, mapper);
                assertFalse(output.hasNext());
            }
        }
    }

    @Test
    void rejectedExpansionReleasesPartialOutputBeforeTheNextInput() throws Exception {
        final InternalUtil.ExpansionBuffer<Object> buffer = new InternalUtil.ExpansionBuffer<>();
        final Object value = new Object();

        assertTrue(buffer.beginFill());
        assertFalse(buffer.publish());
        buffer.accept(value);
        assertFalse(buffer.hasNext());
        assertThrows(NoSuchElementException.class, buffer::next);
        assertThrows(IllegalStateException.class, buffer::beginFill);
        buffer.reset();

        final Field field = InternalUtil.ExpansionBuffer.class.getDeclaredField("values");
        field.setAccessible(true);
        final AtomicReference<?> storage = (AtomicReference<?>) field.get(buffer);
        assertNull(((Object[]) storage.get())[0]);

        assertTrue(buffer.beginFill());
        buffer.accept(null);
        assertTrue(buffer.publish());
        assertNull(buffer.next());
        assertFalse(buffer.hasNext());

        assertTrue(buffer.beginFill());
        for (int i = 0; i < 50_000; i++) {
            buffer.accept(value);
        }
        buffer.reset();
        assertEquals(0, ((Object[]) storage.get()).length);
        assertTrue(buffer.beginFill());
        buffer.close();
        assertFalse(buffer.publish());
        assertFalse(buffer.beginFill());
        assertNull(storage.get());
    }

    @Test
    void repeatedListViewsPreserveExactSizeAndPartialTraversalInBothDirections() throws Exception {
        final Object item = new Object();
        final int size = Integer.MAX_VALUE;
        final List<Object> copies = Collections.nCopies(size, item);
        for (final List<Object> values : List.of(copies, ImmutableList.wrap(copies), ImmutableList.copyOf(copies).reversed())) {
            for (final boolean reversed : List.of(false, true)) {
                try (Seq<Object, Exception> seq = reversed ? Seq.ofReversed(values) : Seq.of(values)) {
                    final var input = seq.iteratorEx();
                    assertEquals(size, input.remainingForCount());
                    assertThrows(IllegalStateException.class, input::toList);
                    assertThrows(IllegalStateException.class, input::toArray);
                    assertSame(item, input.next());
                    assertEquals(size - 1, input.count());
                }
                final Seq<Object, Exception> partial = reversed ? Seq.ofReversed(values) : Seq.of(values);
                assertEquals(List.of(item, item), partial.skip(size - 3L).limit(2).toList());
                assertEquals(0, (reversed ? Seq.ofReversed(values) : Seq.of(values)).limit(0).count());
                assertEquals(size - 2, (reversed ? Seq.ofReversed(values) : Seq.of(values)).skip(2).limit(MAX_VALUE).count());
                assertThrows(IllegalStateException.class, () -> (reversed ? Seq.ofReversed(values) : Seq.of(values)).skip(1).limit(size - 2L).toArray());
            }
        }
        final List<String> nulls = Collections.nCopies(3, null);
        assertEquals(nulls, Seq.ofReversed(nulls).toList());
        assertEquals(nulls, Arrays.asList(Seq.of(nulls).toArray(String[]::new)));
        assertEquals(0, Seq.ofReversed(Collections.nCopies(0, item)).count());
        assertEquals(0, Seq.of(Collections.nCopies(0, item)).count());
    }

    @Test
    void borrowedQueueMarkersAreOrdinaryDataInLaterSequences() throws Exception {
        final AtomicReference<Object> observed = new AtomicReference<>();
        final ArrayBlockingQueue<Object> queue = new ArrayBlockingQueue<>(8) {
            @Override
            public boolean offer(final Object item) {
                observed.compareAndSet(null, item);
                return super.offer(item);
            }
        };
        assertEquals(Collections.singletonList(null), Seq.of(new Object[] { null }).buffered(queue).toList());
        final Object value = observed.get();
        assertNotNull(value);
        final Object[] input = { null, value, null, value };
        assertEquals(Arrays.asList(null, value), Seq.of(input).distinct().toList());
        assertEquals(Arrays.asList(input), Seq.of(input).filter(x -> true).toList());
        assertEquals(Arrays.asList(input), Seq.of(input).buffered(queue).toList());
        assertEquals(Arrays.asList(input), Seq.of(input).buffered(4).toList());
    }

    @Test
    void checkedSkipFailureConsumesItsOwnPositionOnly() throws Exception {
        final List<Integer> skipped = new ArrayList<>();
        final IOException failure = new IOException();
        try (var seq = Seq.<Integer, IOException> of(1, 2, 3).skip(2, n -> {
            skipped.add(n);
            if (n == 1) {
                throw failure;
            }
        })) {
            final var iter = seq.iteratorEx();
            assertTrue(skipped.isEmpty());
            assertSame(failure, assertThrows(IOException.class, iter::next));
            assertEquals(3, iter.next());
            assertFalse(iter.hasNext());
            assertEquals(List.of(1, 2), skipped);
        }
    }

    @Test
    void indexingDoesNotMaterializeACountedCycle() {
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(MAX_VALUE, Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(8).indexed().skip(MAX_VALUE / 7).count());
        assertEquals(4, Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(MAX_VALUE).indexed().takeLast(4).count());
        assertEquals(2, closes.get());
    }

    @Test
    void indexedRetainsTheFullLongIndexAndConsumesCallbacksBeforeCounting() throws Exception {
        try (var indexed = Seq.of(6, 7).cycled().indexed().skip(MAX_VALUE)) {
            final var cursor = indexed.iteratorEx();
            final var item = cursor.next();
            assertEquals(MAX_VALUE, item.longIndex());
            assertEquals(7, item.value());
            assertThrows(ArithmeticException.class, cursor::next);
        }
        assertEquals(MAX_VALUE - 1, Seq.repeat("value", MAX_VALUE).indexed().skip(MAX_VALUE - 1).first().get().longIndex());
        final List<Integer> seen = new ArrayList<>();
        assertEquals(2, Seq.of(1, 2, 3, 4).onEach(seen::add).indexed().skip(1).limit(2).count());
        assertEquals(List.of(1, 2, 3), seen);
    }

    @Test
    void indexedManualCountTracksElementsBeforeAnInputFailure() throws IOException {
        final AtomicInteger calls = new AtomicInteger();
        final Throwables.Iterator<Integer, IOException> input = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                return calls.get() < 4;
            }

            @Override
            public Integer next() throws IOException {
                if (calls.incrementAndGet() == 3) {
                    throw new IOException("third read");
                }
                return calls.get();
            }
        };

        try (var indexed = Seq.of(input).indexed()) {
            final var cursor = indexed.iteratorEx();
            assertThrows(IOException.class, cursor::count);
            final var item = cursor.next();
            assertEquals(2, item.longIndex());
            assertEquals(4, item.value());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void streamBridgeAppliesTerminalBoundsBeforeComputingAnOversizedCycle() {
        assertEquals(MAX_VALUE, Seq.of(1, 2).cycled(MAX_VALUE).stream().skip(MAX_VALUE).count());
        assertEquals(3, Seq.of(1, 2).cycled(MAX_VALUE).stream().takeLast(3).count());
        assertEquals(MAX_VALUE, Seq.<Integer, RuntimeException> of(1, 2).cycled(MAX_VALUE).transformViaStream(in -> in).skip(MAX_VALUE).count());
        assertEquals(3, Seq.<Integer, RuntimeException> of(1, 2).cycled(MAX_VALUE).transformViaStream(in -> in).takeLast(3).count());
        assertThrows(ArithmeticException.class, () -> Seq.of(1, 2).cycled(MAX_VALUE).stream().count());
    }

    @Test
    void aBridgeDoesNotSubstituteACustomCountForRequiredElementCallbacks() {
        final AtomicInteger callbacks = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> input = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                return callbacks.get() < 4;
            }

            @Override
            public Integer next() {
                return callbacks.incrementAndGet();
            }

            @Override
            public long count() {
                throw new AssertionError("a custom count could skip required callbacks");
            }
        };
        assertEquals(3, Seq.of(input).stream().skipLast(1).count());
        assertEquals(4, callbacks.get());
    }

    @Test
    void terminalCountThroughTheBridgeDoesNotAllocateAnUnusedReplayBuffer() {
        final AtomicInteger closes = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("a known size needs no replay buffer");
            }

            @Override
            long remainingForCount() {
                return MAX_VALUE;
            }

            @Override
            public long count() {
                return MAX_VALUE;
            }
        };
        assertEquals(2, Seq.of(source).onClose(closes::incrementAndGet).cycled(2).stream().skipLast(3).takeLast(2).count());
        assertEquals(1, closes.get());
    }

    @Test
    void closingTheStreamBridgeDetachesTheOriginalSequence() throws Exception {
        final Throwables.Iterator<Integer, RuntimeException> source = Throwables.Iterator.of(1, 2);
        final Seq<Integer, RuntimeException> input = Seq.of(source);
        final Stream<Integer> stream = input.stream();
        final Iterator<Integer> iter = stream.iterator();
        try (stream) {
            assertEquals(1, iter.next());
        }
        assertReleased(iter, source);
        assertReleased(iter, input);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertThrows(IllegalStateException.class, input::count);
    }

    @Test
    void transferExaminesAStatefulCauseOnlyOnceAcrossBothRecoveryPaths() {
        final IOException first = new IOException("first");
        final IOException replacement = new IOException("replacement");
        final AtomicInteger calls = new AtomicInteger();
        final UncheckedException wrapper = new UncheckedException(replacement) {
            private static final long serialVersionUID = 1L;

            @Override
            public Throwable getCause() {
                return calls.incrementAndGet() == 1 ? replacement : null;
            }
        };
        final var seq = Seq.<Integer, IOException> just(1).peek(value -> {
            throw first;
        }).transformViaStream(in -> {
            assertThrows(RuntimeException.class, in::count);
            throw wrapper;
        }, true);
        assertSame(replacement, assertThrows(IOException.class, seq::count));
        assertEquals(1, calls.get());
    }

    @Test
    void streamTransferRestoresDirectInterruptionWithoutClearingItsStatus() {
        final InterruptedException interruption = new InterruptedException();
        try {
            final var seq = Seq.<Integer, InterruptedException> just(1).peek(value -> {
                throw interruption;
            }).transformViaStream(in -> in);
            assertSame(interruption, assertThrows(InterruptedException.class, seq::count));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void streamTransferRestoresTheSourceAndKeepsTheInnerCloseFailure() {
        for (final boolean deferred : new boolean[] { false, true }) {
            final IOException source = new IOException("source");
            final IllegalStateException cleanup = new IllegalStateException("cleanup");
            final var seq = Seq.<Integer, IOException> just(1).peek(value -> {
                throw source;
            }).transformViaStream(in -> in.onClose(() -> {
                throw cleanup;
            }), deferred);
            assertSame(source, assertThrows(IOException.class, seq::count));
            assertEquals(List.of(cleanup), List.of(source.getSuppressed()));
        }
    }

    @Test
    void streamTransferPreservesExistingAndWrapperFailuresOnceInOrder() {
        final IOException stage = new IOException("stage");
        final IllegalArgumentException existing = new IllegalArgumentException("existing");
        final IllegalStateException cleanup = new IllegalStateException("cleanup");
        stage.addSuppressed(existing);
        final UncheckedIOException wrapper = new UncheckedIOException(stage);
        wrapper.addSuppressed(existing);
        wrapper.addSuppressed(cleanup);
        final var seq = Seq.<Integer, IOException> just(1).transformViaStream(in -> in.peek(value -> {
            throw wrapper;
        }));
        assertSame(stage, assertThrows(IOException.class, seq::toList));
        assertEquals(List.of(existing, cleanup), List.of(stage.getSuppressed()));
    }

    @Test
    void failedDeferredTransferClosesItsInputWhenCauseInspectionThrows() {
        final AtomicInteger closed = new AtomicInteger();
        final IllegalStateException inspection = new IllegalStateException("inspection");
        final RuntimeException failure = new RuntimeException() {
            private static final long serialVersionUID = 1L;

            @Override
            public Throwable getCause() {
                throw inspection;
            }
        };
        final var seq = Seq.<Integer, RuntimeException> just(1).onClose(closed::incrementAndGet).transformViaStream(in -> {
            throw failure;
        }, true);
        try (seq) {
            assertSame(inspection, assertThrows(IllegalStateException.class, seq.iteratorEx()::hasNext));
            assertEquals(1, closed.get());
        }
    }

    @Test
    void closingTheRebuiltSequenceDropsTheTransferredStreamAndItsIterator() throws Exception {
        for (final boolean started : new boolean[] { false, true }) {
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer> transferred = Stream.of(1, 2).onClose(closed::incrementAndGet);
            final var seq = Seq.<Integer, RuntimeException> just(0).transformViaStream(in -> transferred);
            final var iter = seq.iteratorEx();
            try (seq) {
                if (started) {
                    assertEquals(1, iter.next());
                }
            }
            assertReleased(iter, transferred);
            assertEquals(1, closed.get());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void closedBufferDetachesItsBorrowedQueueBeforeAndAfterStartup() throws Exception {
        for (final boolean start : new boolean[] { false, true }) {
            final var queue = new ArrayBlockingQueue<Integer>(4);
            final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, null, 2).buffered(queue);
            final var iter = seq.iteratorEx();
            try (seq) {
                if (start) {
                    assertEquals(1, iter.next());
                    assertNull(iter.next());
                    assertTrue(iter.hasNext());
                }
            }
            assertReleased(iter, queue);
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    @Test
    void recursiveEntryMaterializationIsRejectedWithoutConsumingTheNextKey() {
        final AtomicReference<Throwables.Iterator<?, RuntimeException>> current = new AtomicReference<>();
        final var seq = Seq.<Integer, RuntimeException> of(1, 2).groupBy(n -> {
            assertThrows(IllegalStateException.class, current.get()::hasNext);
            return 0;
        });
        final var iter = seq.iteratorEx();
        current.set(iter);
        try (seq) {
            assertEquals(List.of(1, 2), iter.next().getValue());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void failedEntryMaterializationReleasesItsFailureAfterClose() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final var seq = Seq.<Integer, RuntimeException> just(1).groupBy(n -> {
            throw failure;
        });
        final var iter = seq.iteratorEx();
        try (seq) {
            assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
        }
        assertReleased(iter, failure);
        assertFalse(iter.hasNext());
    }

    @Test
    void closingWhileTheBoundaryIsBeingTestedDoesNotWaitOrPublishATail() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicReference<Seq<Seq<Integer, RuntimeException>, RuntimeException>> current = new AtomicReference<>();
        final Seq<Integer, RuntimeException> source = Seq.of(List.of(1, 2, 3).iterator());
        current.set(source.onClose(closed::incrementAndGet).splitAt(element -> {
            assertDoesNotThrow(() -> CompletableFuture.runAsync(current.get()::close).get(10, TimeUnit.SECONDS));
            return true;
        }));
        final var parts = current.get().iteratorEx();
        assertEquals(List.of(), parts.next().toList());
        assertFalse(parts.hasNext());
        assertEquals(1, closed.get());
    }

    @Test
    void closingFromAnotherThreadAfterHandoffLeavesTheSourceWithTheTail() throws Exception {
        for (final boolean byPosition : new boolean[] { true, false }) {
            final AtomicInteger closed = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.of(List.of(1, 2, 3).iterator());
            final Seq<Integer, RuntimeException> input = source.onClose(closed::incrementAndGet);
            final Seq<Seq<Integer, RuntimeException>, RuntimeException> split = byPosition ? input.splitAt(1) : input.splitAt(n -> n == 2);
            final var parts = split.iteratorEx();
            assertEquals(List.of(1), parts.next().toList());
            try (var tail = parts.next()) {
                CompletableFuture.runAsync(split::close).get(10, TimeUnit.SECONDS);
                assertEquals(0, closed.get());
                assertEquals(List.of(2, 3), tail.toList());
            } finally {
                split.close();
            }
            assertEquals(1, closed.get());
        }
    }

    private static Iterator<Integer> failingRead(final int after, final IllegalStateException failure) {
        return new Iterator<>() {
            private int consumed;
            private boolean failed;

            @Override
            public boolean hasNext() {
                return consumed < 4;
            }

            @Override
            public Integer next() {
                if (consumed == after && !failed) {
                    failed = true;
                    throw failure;
                }
                return ++consumed;
            }
        };
    }

    @Test
    void aFailedPrefixReadPreservesTheSplitPositionAndCollectedValues() throws Exception {
        for (final boolean byPosition : new boolean[] { true, false }) {
            for (final boolean skipAfterFailure : new boolean[] { true, false }) {
                final IllegalStateException failure = new IllegalStateException();
                final Seq<Integer, RuntimeException> input = Seq.of(failingRead(2, failure));
                try (Seq<Seq<Integer, RuntimeException>, RuntimeException> split = byPosition ? input.splitAt(3) : input.splitAt(n -> n == 4)) {
                    final var parts = split.iteratorEx();
                    assertSame(failure, assertThrows(IllegalStateException.class, parts::next));
                    if (skipAfterFailure) {
                        parts.advance(1);
                    } else {
                        assertEquals(List.of(1, 2, 3), parts.next().toList());
                    }
                    assertEquals(List.of(4), parts.next().toList());
                    assertFalse(parts.hasNext());
                }
            }
        }
    }

    @Test
    void aFailedSplitPredicateRetainsTheCandidateAndEarlierElements() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> input = Seq.of(List.of(1, 2, 3, 4).iterator());
        try (Seq<Seq<Integer, RuntimeException>, RuntimeException> split = input.splitAt(n -> {
            if (calls.incrementAndGet() == 3) {
                throw failure;
            }
            return n == 3;
        })) {
            final var parts = split.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, parts::next));
            assertEquals(List.of(1, 2), parts.next().toList());
            assertEquals(List.of(3, 4), parts.next().toList());
            assertEquals(4, calls.get());
        }
    }

    @Test
    void aFailedOuterTailSkipRetainsTheBoundaryForRetry() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final Seq<Integer, RuntimeException> input = Seq.of(failingRead(1, failure));
        try (Seq<Seq<Integer, RuntimeException>, RuntimeException> split = input.splitAt(n -> true)) {
            final var parts = split.iteratorEx();
            assertTrue(parts.next().toList().isEmpty());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> parts.advance(1)));
            assertEquals(List.of(1, 2, 3, 4), parts.next().toList());
        }
    }

    @Test
    void anUnclaimedSplitBoundaryIsReleasedOnClose() throws Exception {
        final Object marker = new Object();
        final Seq<Object, RuntimeException> input = Seq.of(List.of(marker).iterator());
        final var split = input.splitAt(x -> true);
        final var parts = split.iteratorEx();
        try (split) {
            assertTrue(parts.next().toList().isEmpty());
        }
        for (final Field field : parts.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            final Object value = field.get(parts);
            assertNotSame(marker, value, field::getName);
            if (value instanceof InternalUtil.SplitPrefix<?> state) {
                assertFalse(state.hasBoundary());
                assertNotSame(marker, state.boundary());
            }
        }
        assertFalse(parts.hasNext());
    }

    @Test
    void closingPredicateSplitDetachesBoundaryAndFailedGroupBeforeAnotherProbe() throws Exception {
        final Object first = new Object();
        final Object boundary = new Object();
        final Seq<List<Object>, RuntimeException> split = Seq.<Object, RuntimeException> of(first, boundary).split(element -> element == first);
        final var iter = split.iteratorEx();
        try (split) {
            assertEquals(List.of(first), iter.next());
        }
        assertReleased(iter, boundary);
        assertFalse(iter.hasNext());

        final IllegalStateException failure = new IllegalStateException();
        final List<Object> group = new ArrayList<>();
        final Seq<List<Object>, RuntimeException> failed = Seq.<Object, RuntimeException> of(first, boundary).split(element -> {
            if (element == boundary) {
                throw failure;
            }
            return true;
        }, () -> group);
        final var incomplete = failed.iteratorEx();
        try (failed) {
            assertSame(failure, assertThrows(IllegalStateException.class, incomplete::next));
        }
        assertReleased(incomplete, group);
        assertReleased(incomplete, boundary);
        assertFalse(incomplete.hasNext());
    }

    @Test
    void retryingAnEmptyCollectionFallbackDoesNotReprobeTheExhaustedSource() throws Exception {
        final AtomicInteger probes = new AtomicInteger();
        final AtomicInteger attempts = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException();
        final var values = new AbstractCollection<Integer>() {
            @Override
            public Iterator<Integer> iterator() {
                if (attempts.getAndIncrement() == 0) {
                    throw failure;
                }
                return List.of(9).iterator();
            }

            @Override
            public int size() {
                return 1;
            }
        };
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                assertEquals(1, probes.incrementAndGet());
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(source).appendIfEmpty(values)) {
            final var iter = seq.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertEquals(9, iter.next());
            assertFalse(iter.hasNext());
            assertEquals(2, attempts.get());
            assertReleased(iter, values);
        }
    }

    @Test
    void fallbackReleasesUnusedCallbacksAndCachedFailures() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final Supplier<Seq<Integer, RuntimeException>> supplier = () -> {
            throw failure;
        };
        final Seq<Integer, RuntimeException> empty = Seq.<Integer, RuntimeException> empty().appendIfEmpty(supplier);
        final var iter = empty.iteratorEx();
        try (empty) {
            assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
            assertReleased(iter, supplier);
        }
        assertReleased(iter, failure);
        assertFalse(iter.hasNext());
        final Throwables.Runnable<RuntimeException> action = () -> {
            throw failure;
        };
        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> just(1).ifEmpty(action)) {
            final var active = seq.iteratorEx();
            assertTrue(active.hasNext());
            assertReleased(active, action);
        }
    }

    @Test
    void symmetricDifferenceRejectsRecursiveReadsDuringFrequencyLookup() {
        final AtomicReference<Runnable> duringLookup = new AtomicReference<>();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                final Runnable callback = duringLookup.getAndSet(null);
                if (callback != null) {
                    callback.run();
                }
                return 1;
            }
        };

        try (var seq = Seq.<Object, RuntimeException> of(key, null, "left").symmetricDifference(List.of(key, "right"))) {
            final var it = seq.iteratorEx();
            duringLookup.set(() -> {
                assertThrows(IllegalStateException.class, it::hasNext);
                assertThrows(IllegalStateException.class, it::next);
            });
            assertTrue(it.hasNext());
            assertNull(duringLookup.get());
            assertNull(it.next());
            assertEquals("left", it.next());
            assertEquals("right", it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void symmetricDifferenceRetriesOpeningOnlyTheUnmatchedSide() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final AtomicInteger requests = new AtomicInteger();
        final var right = new AbstractCollection<Integer>() {
            @Override
            public Iterator<Integer> iterator() {
                if (requests.incrementAndGet() == 2) {
                    throw failure;
                }
                return List.of(2, 3).iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
        final Iterator<Integer> left = new Iterator<>() {
            private int value;
            private boolean exhausted;

            @Override
            public boolean hasNext() {
                assertFalse(exhausted, "probed the exhausted left side again");
                exhausted = value == 2;
                return !exhausted;
            }

            @Override
            public Integer next() {
                return ++value;
            }
        };

        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(left).symmetricDifference(right)) {
            final var iter = seq.iteratorEx();
            assertEquals(1, iter.next());
            assertSame(failure, assertThrows(IllegalStateException.class, iter::hasNext));
            assertTrue(iter.hasNext());
            assertEquals(3, iter.next());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertEquals(3, requests.get());
            assertReleased(iter, right);
        }
    }

    @Test
    void symmetricDifferenceDropsCountMapAndPendingInputOnClose() throws Exception {
        final Object first = new Object();
        final List<Object> unmatched = List.of(new Object());
        final Seq<Object, RuntimeException> seq = Seq.<Object, RuntimeException> just(first).symmetricDifference(unmatched);
        final var iter = seq.iteratorEx();
        try (seq) {
            assertTrue(iter.hasNext());
        }
        assertReleased(iter, first);
        assertReleased(iter, unmatched);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    void closingASlidingMapReleasesOverlapAndPrefetchWithoutAnotherProbe() throws Exception {
        for (final boolean pair : new boolean[] { true, false }) {
            for (final boolean prefetch : new boolean[] { true, false }) {
                final Object first = new Object();
                final Object second = new Object();
                final Object third = new Object();
                final Seq<Object, RuntimeException> source = Seq.of(first, second, third);
                final Seq<Integer, RuntimeException> seq = pair ? source.slidingMap(1, prefetch, (a, b) -> 2) : source.slidingMap(1, prefetch, (a, b, c) -> 3);
                final var iter = seq.iteratorEx();
                try (seq) {
                    assertTrue(iter.hasNext());
                    if (!prefetch) {
                        assertEquals(pair ? 2 : 3, iter.next());
                    }
                }
                assertReleased(iter, first);
                assertReleased(iter, second);
                assertReleased(iter, third);
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::next);
            }
        }
    }

    @Test
    void closingFromAPrimitiveOptionalMapperDiscardsItsResult() {
        for (int op = 0; op < 3; op++) {
            final AtomicReference<Seq<?, RuntimeException>> current = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final Seq<Integer, RuntimeException> input = Seq.of(1, 2, 3);
            current.set(switch (op) {
                case 0 -> input.mapPartialToInt(value -> {
                    calls.incrementAndGet();
                    current.get().close();
                    return u.OptionalInt.of(value);
                });
                case 1 -> input.mapPartialToLong(value -> {
                    calls.incrementAndGet();
                    current.get().close();
                    return u.OptionalLong.empty();
                });
                default -> input.mapPartialToDouble(value -> {
                    calls.incrementAndGet();
                    current.get().close();
                    return u.OptionalDouble.of(value);
                });
            });
            assertEquals(List.of(), current.get().toList());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void partialMappingCanRetryAndReleasesTheMapperAndInput() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        final IllegalArgumentException failure = new IllegalArgumentException("mapper");
        final Throwables.Function<Integer, u.OptionalLong, RuntimeException> mapper = value -> {
            calls.incrementAndGet();
            if (value == 1) {
                throw failure;
            }
            return value == 2 ? u.OptionalLong.empty() : u.OptionalLong.of(value.longValue());
        };
        final Seq<Integer, RuntimeException> source = Seq.of(1, 2, 3);
        final var input = source.iteratorEx();
        try (Seq<Long, RuntimeException> mapped = source.mapPartialToLong(mapper)) {
            final var iterator = mapped.iteratorEx();
            assertSame(failure, assertThrows(IllegalArgumentException.class, iterator::hasNext));
            assertTrue(iterator.hasNext());
            assertTrue(iterator.hasNext());
            assertEquals(3L, iterator.next());
            assertFalse(iterator.hasNext());
            assertEquals(3, calls.get());
            assertReleased(iterator, input);
            assertReleased(iterator, mapper);
        }
    }

    @Test
    void closingAPredicateStageDiscardsAPrefetchedValue() throws Exception {
        final Object value = new Object();
        for (final Seq<Object, RuntimeException> seq : List.of(Seq.<Object, RuntimeException> just(value).filter(x -> true),
                Seq.<Object, RuntimeException> just(value).takeWhile(x -> true), Seq.<Object, RuntimeException> just(value).dropWhile(x -> false))) {
            final var iterator = seq.iteratorEx();
            try (seq) {
                assertTrue(iterator.hasNext());
            }
            assertReleased(iterator, value);
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
        }
    }

    @Test
    void predicateCloseStopsBeforeAnotherReadOrEmission() {
        for (int op = 0; op < 3; op++) {
            for (final boolean accept : new boolean[] { true, false }) {
                final AtomicReference<Seq<Integer, RuntimeException>> current = new AtomicReference<>();
                final AtomicInteger reads = new AtomicInteger();
                final Seq<Integer, RuntimeException> input = Seq.<Integer, RuntimeException> of(1, 2, 3).onEach(x -> reads.incrementAndGet());
                final Throwables.Predicate<Integer, RuntimeException> predicate = value -> {
                    current.get().close();
                    return accept;
                };
                current.set(switch (op) {
                    case 0 -> input.filter(predicate);
                    case 1 -> input.takeWhile(predicate);
                    default -> input.dropWhile(predicate);
                });
                assertEquals(List.of(), current.get().toList());
                assertEquals(1, reads.get());
            }
        }
    }

    @Test
    void predicateStagesNeverPullAnInputThatClosedDuringItsProbe() {
        for (int op = 0; op < 3; op++) {
            final AtomicReference<Seq<Integer, RuntimeException>> current = new AtomicReference<>();
            final Seq<Integer, RuntimeException> input = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
                @Override
                public boolean hasNext() {
                    current.get().close();
                    return true;
                }

                @Override
                public Integer next() {
                    throw new AssertionError("closed input");
                }
            });
            current.set(switch (op) {
                case 0 -> input.filter(value -> true);
                case 1 -> input.takeWhile(value -> true);
                default -> input.dropWhile(value -> false);
            });
            assertEquals(0L, current.get().count());
        }
    }

    private static Seq<Integer, RuntimeException> reorder(final Seq<Integer, RuntimeException> input, final String order) {
        return switch (order) {
            case "rotate" -> input.rotated(2);
            case "reverse" -> input.reversed();
            case "sort" -> input.sorted();
            case "shuffle" -> input.shuffled(new Random(13));
            default -> throw new AssertionError(order);
        };
    }

    @Test
    void reorderedSnapshotsReleaseConsumedAndSkippedPositionsAndDetachBeforeArrayGeneration() throws Exception {
        for (final String order : List.of("rotate", "reverse", "sort", "shuffle")) {
            final Integer[] original = { 5, 3, 2, 4, 1 };
            final List<Integer> expected = reorder(Seq.of(original), order).toList();
            try (var result = reorder(Seq.of(original), order)) {
                final var it = result.iteratorEx();
                assertEquals(expected.get(0), it.next());
                it.advance(2);
                final Field field = it.getClass().getDeclaredField("aar");
                field.setAccessible(true);
                final Object[] stored = (Object[]) field.get(it);
                assertEquals(2, Arrays.stream(stored).filter(java.util.Objects::nonNull).count(), order);

                final Integer[] output = { 99, 99, 99, 99 };
                assertSame(output, result.toArray(length -> {
                    assertEquals(2, length);
                    assertFalse(it.hasNext());
                    return output;
                }));
                assertEquals(List.of(expected.get(3), expected.get(4), 99, 99), Arrays.asList(output));
                assertNull(field.get(it));
            }
            assertEquals(List.of(5, 3, 2, 4, 1), Arrays.asList(original));
        }
    }

    @Test
    void reorderingDoesNotModifyABorrowedArrayFromACustomBulkIterator() {
        for (final String order : List.of("rotate", "reverse", "sort", "shuffle")) {
            final Integer[] borrowed = { 5, 3, 2, 4, 1 };
            final List<Integer> expected = reorder(Seq.of(borrowed.clone()), order).toList();
            for (final var source : List.of(borrowedSource(borrowed), Seq.<Integer, RuntimeException> defer(() -> borrowedSource(borrowed)),
                    borrowedSource(borrowed, true).skip(1))) {
                try (var result = reorder(source, order)) {
                    final var it = result.iteratorEx();
                    assertEquals(expected.get(0), it.next());
                    it.advance(1);
                    assertEquals(expected.subList(2, expected.size()), it.toList());
                }
                assertEquals(List.of(5, 3, 2, 4, 1), Arrays.asList(borrowed), order);
            }
        }
    }

    @Test
    void aPrivateSortSnapshotDoesNotMutateOrReuseAnArrayAfterItsSourceCloses() throws Exception {
        final Integer[] borrowed = { 5, 3, 2, 4, 1 };
        assertEquals(Seq.of(borrowed.clone()).percentiles(), borrowedSource(borrowed).percentiles());
        assertEquals(List.of(5, 3, 2, 4, 1), Arrays.asList(borrowed));
        final var source = borrowedSource(borrowed).onClose(() -> Arrays.fill(borrowed, -1));
        assertEquals(List.of(1, 2, 3, 4, 5), source.sorted().toList());
        assertEquals(Collections.nCopies(5, -1), Arrays.asList(borrowed));
    }

    private static Seq<Integer, RuntimeException> borrowedSource(final Integer[] borrowed) {
        return borrowedSource(borrowed, false);
    }

    private static Seq<Integer, RuntimeException> borrowedSource(final Integer[] borrowed, final boolean prefix) {
        return Seq.of(new Throwables.Iterator<>() {
            private int position = prefix ? -1 : 0;

            @Override
            public boolean hasNext() {
                return position < borrowed.length;
            }

            @Override
            public Integer next() {
                return position < 0 ? position++ : borrowed[position++];
            }

            @Override
            public Object[] toArray() {
                position = borrowed.length;
                return borrowed;
            }
        });
    }

    @Test
    void reverseTraversalOfASnapshotDoesNotRetainTheLiveList() throws Exception {
        final List<Integer> list = new CopyOnWriteArrayList<>(List.of(1, 2, 3));
        try (Seq<Integer, RuntimeException> seq = Seq.ofReversed(list)) {
            list.clear();
            list.add(4);
            final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
            assertReleased(iter, list);
            iter.advance(1);
            assertEquals(List.of(2, 1), iter.toList());
        }
    }

    @Test
    void largeJumpsReleaseTheWholeSnapshotAndRetainTheSuffixInOrder() throws Exception {
        final Integer[] original = new Integer[257];
        Arrays.setAll(original, i -> i);
        for (final String order : List.of("rotate", "reverse", "sort", "shuffle")) {
            final List<Integer> expected = reorder(Seq.of(original), order).toList();
            try (var result = reorder(Seq.of(original), order)) {
                final var it = result.iteratorEx();
                assertEquals(expected.get(0), it.next());
                it.advance(250);
                final Field field = it.getClass().getDeclaredField("aar");
                field.setAccessible(true);
                assertEquals(6, ((Object[]) field.get(it)).length);
                assertEquals(expected.subList(251, 257), Arrays.asList(it.toArray()), order);
                assertFalse(it.hasNext());
            }
        }
        for (final int distance : new int[] { 1, -1, 128, 129, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
            final List<Integer> expected = new ArrayList<>(Arrays.asList(original));
            Collections.rotate(expected, distance);
            assertEquals(expected, Arrays.asList(Seq.of(original).rotated(distance).toArray()));
        }
    }

    @Test
    void closingDuringADeferredProbeDoesNotAdvertiseAnUnavailableElement() throws Exception {
        final AtomicReference<Seq<Integer, RuntimeException>> self = new AtomicReference<>();
        final Throwables.Iterator<Integer, RuntimeException> input = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                self.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("closed input");
            }
        };
        final Seq<Integer, RuntimeException> deferred = Seq.defer(() -> Seq.of(input));
        self.set(deferred);
        final Throwables.Iterator<Integer, RuntimeException> iterator = deferred.iteratorEx();
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
        assertReleased(iterator, input);
    }

    @Test
    void closingADeferredSequenceReleasesItsIteratorAndInitializationFailure() throws Exception {
        final Seq<Integer, RuntimeException> source = Seq.of(1, 2);
        final Throwables.Iterator<Integer, RuntimeException> input = source.iteratorEx();
        final Seq<Integer, RuntimeException> deferred = Seq.defer(() -> source);
        final Throwables.Iterator<Integer, RuntimeException> iterator = deferred.iteratorEx();
        assertTrue(iterator.hasNext());
        deferred.close();
        assertReleased(iterator, input);

        final IllegalStateException failure = new IllegalStateException();
        final Seq<Integer, RuntimeException> failing = Seq.defer(() -> {
            throw failure;
        });
        final Throwables.Iterator<Integer, RuntimeException> failed = failing.iteratorEx();
        assertSame(failure, assertThrows(IllegalStateException.class, failed::hasNext));
        assertSame(failure, assertThrows(IllegalStateException.class, failed::next));
        failing.close();
        assertReleased(failed, failure);
        assertFalse(failed.hasNext());
    }

    @Test
    void aLargeCycleSkipRecordsOnlyValuesReadThroughTheCycle() {
        final int length = 2_000_000;
        for (final boolean endless : List.of(false, true)) {
            final var source = Seq.<RuntimeException> range(length, 0, -1);
            final var raw = source.iteratorEx();
            try (var cycle = endless ? source.cycled() : source.cycled(2)) {
                final var cursor = cycle.iteratorEx();
                final Integer head = cursor.next();
                cursor.advance(4_095);
                final Integer first = cursor.next();
                assertEquals(length - 4_096, first);
                assertEquals(length - 4_097, raw.next());
                final Integer second = cursor.next();
                assertEquals(length - 4_098, second);
                cursor.advance(length - 4_099);
                assertFalse(raw.hasNext());

                assertSame(head, cursor.next());
                cursor.advance(4_095);
                assertSame(first, cursor.next());
                assertSame(second, cursor.next());
                cursor.advance(length - 4_099);
                assertEquals(endless, cursor.hasNext());
            }
        }
    }

    @Test
    void aRetainedCycleResumesAfterAPrefixWiderThanAnArray() {
        final long length = 1L << 32;
        final var source = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE);
        final var raw = source.iteratorEx();
        final var cycle = source.cycled(2);
        final var cursor = cycle.iteratorEx();
        assertEquals(3, cycle.skip(length - 5).limit(3).count());
        assertEquals(2, raw.remainingForCount());

        final Integer penultimate = cursor.next();
        assertEquals(Integer.MAX_VALUE - 1, penultimate);
        assertEquals(Integer.MAX_VALUE, raw.next());
        assertEquals(Integer.MIN_VALUE, cursor.next());
        cursor.advance(length - 5);
        assertEquals(3, cursor.remainingForCount());
        final Integer[] dest = { 1, 2, 3, 4, 5 };
        assertSame(dest, cursor.toArray(dest));
        assertEquals(Arrays.asList(Integer.MAX_VALUE - 3, Integer.MAX_VALUE - 2, penultimate, null, 5), Arrays.asList(dest));
        assertSame(penultimate, dest[2]);
        assertThrows(NoSuchElementException.class, cursor::next);
    }

    @Test
    void aRetainedCyclePreservesLookaheadEvenIfAnAliasAdvancesAfterTheCount() {
        final var source = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE);
        final var raw = source.iteratorEx();
        try (var tail = source.cycled(2).skipLast(3)) {
            final var cursor = tail.iteratorEx();
            assertEquals(5, cursor.tryCountCyclePrefix(1L << 31, 5));
            assertEquals(8, raw.next());
            assertEquals(5, cursor.next());
            assertEquals(6, cursor.next());
            assertEquals(7, cursor.next());
            assertEquals(9, cursor.next());
        }
    }

    @Test
    void aCompactCycleChecksOverflowBeforeConsumingEitherCursor() {
        final Object item = new Object();
        final var source = Seq.<Object, RuntimeException> repeat(item, MAX_VALUE);
        final var raw = source.iteratorEx();
        final var cycle = source.cycled(2);
        final var cursor = cycle.iteratorEx();
        // Fail before an accidental attempt to allocate a Long.MAX_VALUE-sized cache.
        assertTrue(cursor.supportsFailureAtomicAdvance());
        cursor.advance(MAX_VALUE - 2);
        assertThrows(ArithmeticException.class, cursor::count);
        assertThrows(IllegalStateException.class, cursor::toArray);
        assertEquals(2, raw.remainingForCount());
        assertSame(item, cursor.next());
        cursor.advance(MAX_VALUE - 2);
        assertEquals(3, cursor.remainingForCount());
        assertEquals(List.of(item, item, item), Arrays.asList(cycle.toArray(n -> {
            assertEquals(3, n);
            assertFalse(cursor.hasNext());
            return new Object[n];
        })));
        assertFalse(raw.hasNext());
    }

    @Test
    void countingGroupsAndMappingTheLastElementAfterACompactCycleSeek() {
        final var cycle = Seq.<Integer, RuntimeException> repeat(7, MAX_VALUE).cycled(3);
        final var cursor = cycle.iteratorEx();
        assertTrue(cursor.supportsFailureAtomicAdvance());
        cursor.advance(MAX_VALUE);
        assertEquals(MAX_VALUE, cycle.step(2).count());
        assertFalse(cursor.hasNext());

        final AtomicInteger seen = new AtomicInteger();
        final var range = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).cycled(MAX_VALUE);
        final var values = range.iteratorEx();
        assertTrue(values.supportsFailureAtomicAdvance());
        values.advance(MAX_VALUE);
        assertEquals(2, range.onLast(seen::set).splitAt(0).count());
        assertEquals(Integer.MAX_VALUE, seen.get());
        assertFalse(values.hasNext());
    }

    @Test
    void anEndlessCycleKeepsItsFirstCallbackAndDiscardsUnselectedValues() {
        final AtomicInteger calls = new AtomicInteger();
        final var source = Seq.<Integer, RuntimeException> defer(() -> Seq.range(0, 2_000_000));
        try (var cycle = source.mapFirst(x -> -calls.incrementAndGet()).cycled()) {
            final var cursor = cycle.iteratorEx();
            cursor.advance(4_096);
            assertEquals(1, calls.get());
            assertTrue(cursor.supportsFailureAtomicAdvance());
            source.close();
            assertEquals(-1, cursor.next());
            cursor.advance(MAX_VALUE);
            assertEquals(-1, cursor.next());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void repeatedAndNullValuesRetainTheirIdentityAcrossHugeCycleSkips() {
        final Object value = new Object();
        final var repeated = Throwables.Iterator.<Object, RuntimeException> of(Collections.nCopies(Integer.MAX_VALUE, value));
        try (var cycle = Seq.of(repeated).cycled()) {
            final var cursor = cycle.iteratorEx();
            assertTrue(cursor.supportsFailureAtomicAdvance());
            cursor.advance(MAX_VALUE);
            assertSame(value, cursor.next());
            assertFalse(repeated.hasNext());
        }

        final var nulls = Seq.<Integer, RuntimeException> repeat(null, MAX_VALUE).cycled();
        assertTrue(nulls.iteratorEx().supportsFailureAtomicAdvance());
        assertEquals(Arrays.asList(null, null), nulls.skip(MAX_VALUE).limit(2).toList());
    }

    @Test
    void copyingACompactCycleSuffixPreservesItsDisjointRunsAndWrapperIdentities() {
        final var source = Seq.<RuntimeException> range(1_000, 2_001_000);
        final var raw = source.iteratorEx();
        final var cycle = source.cycled(3);
        final var cursor = cycle.iteratorEx();
        final Integer first = cursor.next();
        cursor.advance(4_096);
        final Integer beforeGap = cursor.next();
        raw.advance(500);
        cursor.advance(2_048);
        final Integer afterGap = cursor.next();
        raw.advance(raw.remainingForCount() - 3);

        final Object[] values = cycle.toArray();
        final int period = 6_150;
        assertEquals(3 + 2 * period, values.length);
        assertEquals(2_000_997, values[0]);
        assertSame(first, values[3]);
        assertSame(beforeGap, values[3 + 4_097]);
        assertEquals(5_598, values[3 + 4_098]);
        assertSame(afterGap, values[3 + 6_146]);
        for (int i = 0; i < values.length - period; i++) {
            assertSame(values[i], values[i + period]);
        }
        assertFalse(raw.hasNext());
        assertFalse(cursor.hasNext());
    }

    @Test
    void failingToStoreACycledValueConsumesTheDetachedPeriod() {
        final var source = Seq.<RuntimeException> range(0, 2_000_000);
        try (var cycle = source.cycled(2)) {
            final var cursor = cycle.iteratorEx();
            cursor.advance(3_999_997);
            assertThrows(ArrayStoreException.class, () -> cursor.toArray(new String[3]));
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void aLimitedCycleCountAvoidsReplayAndHonorsThePrefix() {
        final var source = knownLongSize();
        assertEquals(3, Seq.of(source).cycled().skipAndLimit(2, 3).count());
        assertEquals(MAX_VALUE / 7 - 5, source.remainingForCount());
        assertEquals(MAX_VALUE, Seq.of(knownLongSize()).cycled(8).skip(MAX_VALUE / 7).limit(MAX_VALUE).count());
        assertEquals(MAX_VALUE - 1, Seq.of(knownLongSize()).cycled().limit(MAX_VALUE).skip(1).count());
        assertEquals(MAX_VALUE, Seq.of(knownLongSize()).cycled(8).indexed().limit(MAX_VALUE).count());
        assertEquals(MAX_VALUE, Seq.of(knownLongSize()).cycled().stream().skip(MAX_VALUE).limit(MAX_VALUE).count());
        assertEquals(MAX_VALUE, Seq.of(knownLongSize()).cycled(8).transformViaStream(in -> in).limit(MAX_VALUE).count());

        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final InterruptedException failure = new InterruptedException("source");
        final var cycle = Seq.<Integer, InterruptedException> of(1, 2, 3, 4).onEach(value -> {
            if (reads.incrementAndGet() == 3) {
                throw failure;
            }
        }).onClose(closes::incrementAndGet).cycled(MAX_VALUE).limit(3);
        assertSame(failure, assertThrows(InterruptedException.class, cycle::count));
        assertEquals(1, closes.get());
        assertEquals(3, reads.get());
    }

    @Test
    void prefixAndTailCycleCountsDoNotMaterializeAnOversizedPeriod() {
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(MAX_VALUE, Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(8).skip(MAX_VALUE / 7).count());
        assertEquals(0, Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(6).skip(MAX_VALUE).count());
        assertEquals(4, Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(MAX_VALUE).takeLast(4).count());
        assertEquals(3, Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(MAX_VALUE).skip(MAX_VALUE).takeLast(3).count());
        assertThrows(ArithmeticException.class, () -> Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(8).skip(MAX_VALUE / 7 - 1).count());
        assertEquals(5, closes.get());
    }

    @Test
    void aCyclePrefixCountStopsWhenAReadClosesThePipeline() {
        final AtomicReference<Seq<Integer, RuntimeException>> pipeline = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        pipeline.set(Seq.<Integer, RuntimeException> repeat(1, MAX_VALUE).onEach(value -> {
            final int n = reads.incrementAndGet();
            if (n == 1) {
                pipeline.get().close();
            }
            if (n > 1024) {
                throw new AssertionError("continued a long skip after close");
            }
        }).onClose(closes::incrementAndGet).cycled(2).skip(MAX_VALUE));
        assertEquals(0, pipeline.get().count());
        assertTrue(reads.get() > 0 && reads.get() <= 1024);
        assertEquals(1, closes.get());
    }

    @Test
    void countingAFreshCycleDoesNotRequireAReplayCache() {
        final Throwables.Iterator<Integer, RuntimeException> source = knownLongSize();
        assertEquals(MAX_VALUE, Seq.of(source).cycled(7).count());
        assertFalse(source.hasNext());
    }

    private static Throwables.Iterator<Integer, RuntimeException> knownLongSize() {
        return new Throwables.Iterator<>() {
            private long remaining = MAX_VALUE / 7;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                throw new AssertionError("a terminal count must not materialize the first round");
            }

            @Override
            public void advance(final long n) {
                remaining -= Math.min(n, remaining);
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public long count() {
                final long size = remaining;
                remaining = 0;
                return size;
            }
        };
    }

    @Test
    void oversizedCycleArraysRejectKnownSizesBeforeTheFirstRead() {
        final AtomicInteger closes = new AtomicInteger();
        final String tooLong = "Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE";
        final String tooLarge = "Cannot create array larger than MAX_ARRAY_SIZE: " + MAX_VALUE;
        assertEquals(tooLarge,
                assertThrows(IllegalStateException.class, () -> Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(7).toList()).getMessage());
        assertEquals(tooLong,
                assertThrows(IllegalStateException.class, () -> Seq.of(knownLongSize()).onClose(closes::incrementAndGet).cycled(8).toArray(Integer[]::new))
                        .getMessage());
        assertEquals(2, closes.get());
    }

    @Test
    void cycleCountsPreserveCheckedInterruptionAndCloseHandlers() {
        final InterruptedException interruption = new InterruptedException("stop");
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, InterruptedException> cycle = Seq.<Integer, InterruptedException> of(1, 2, 3).onEach(value -> {
            if (reads.incrementAndGet() == 2) {
                throw interruption;
            }
        }).onClose(closes::incrementAndGet).cycled(MAX_VALUE);

        assertSame(interruption, assertThrows(InterruptedException.class, cycle::count));
        assertEquals(2, reads.get());
        assertEquals(1, closes.get());
    }

    @Test
    void cycleCountsKeepDownstreamLimitsLazyAndCheckForOverflow() throws Exception {
        final AtomicInteger visits = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(2, Seq.of(1, 2, 3).onEach(x -> visits.incrementAndGet()).onClose(closes::incrementAndGet).cycled(MAX_VALUE).limit(2).count());
        assertEquals(2, visits.get());
        assertThrows(ArithmeticException.class,
                () -> Seq.of(1, 2, 3).onEach(x -> visits.incrementAndGet()).onClose(closes::incrementAndGet).cycled(MAX_VALUE).count());
        assertEquals(5, visits.get());
        assertEquals(2, closes.get());
    }

    @Test
    void appliesTailBoundsBeforeCountingHugeCycles() throws Exception {
        final long rounds = 1L << 62;
        assertEquals(5, Seq.of(1, 2).cycled(rounds).takeLast(5).count());
        assertEquals(5, Seq.of(1, 2).cycled(MAX_VALUE).skip(7).takeLast(5).count());
        assertEquals(MAX_VALUE, Seq.of(1, 2).cycled(rounds).skipLast(1).count());
        assertEquals(MAX_VALUE, Seq.of(1, 2).cycled(rounds + 1).skipLast(2).skip(1).count());
        assertEquals(MAX_VALUE - 1, Seq.of(1, 2).cycled(MAX_VALUE).skipLast(1).skip(MAX_VALUE).count());
        assertThrows(ArithmeticException.class, () -> Seq.of(1, 2).cycled(rounds + 1).skipLast(2).count());
    }

    @Test
    void overflowingSkipsDoNotMaterializeAnUntouchedTail() throws Exception {
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            private int remaining = 5;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                throw new AssertionError("the remaining count is already known");
            }

            @Override
            public long count() {
                final int total = remaining;
                remaining = 0;
                return total;
            }
        };
        assertEquals(0, Seq.of(source).takeLast(4).skip(1).skip(MAX_VALUE).count());
        assertFalse(source.hasNext());
        assertEquals(0, Seq.defer(() -> Seq.of(1, 2).cycled(MAX_VALUE).takeLast(4)).skipLast(1).skip(MAX_VALUE).count());
        assertEquals(0, Seq.of(1, 2).cycled(MAX_VALUE).takeLast(4).skip(MAX_VALUE).skip(1).count());

        final AtomicInteger callbacks = new AtomicInteger();
        assertEquals(0, Seq.of(1, 2, 3).onEach(i -> callbacks.incrementAndGet()).takeLast(2).skip(1).skip(MAX_VALUE).count());
        assertEquals(3, callbacks.get());
    }

    @Test
    void nestedTailBoundsAlsoPreserveCallbacksAndOverflowChecks() throws Exception {
        final AtomicInteger seen = new AtomicInteger();
        assertEquals(5, Seq.of(1, 2).cycled(MAX_VALUE).skipLast(2).takeLast(5).count());
        assertEquals(5, Seq.defer(() -> Seq.of(1, 2).cycled(MAX_VALUE)).skipLast(2).takeLast(5).count());
        assertEquals(5, Seq.of(1, 2).cycled(MAX_VALUE).mapFirst(x -> seen.incrementAndGet()).takeLast(5).count());
        assertEquals(1, seen.get());
        assertEquals(5, Seq.concat(Seq.repeat(1, MAX_VALUE), Seq.repeat(2, 1)).takeLast(5).count());
        assertEquals(MAX_VALUE, Seq.concat(Seq.just(0), Seq.concat(Seq.repeat(1, MAX_VALUE), Seq.just(2))).skip(2).count());
        assertThrows(ArithmeticException.class, () -> Seq.concat(Seq.repeat(1, MAX_VALUE), Seq.repeat(2, 1)).count());
    }

    @Test
    void reentrantCloseResumesTheEnclosingHandlerGroupAndPreservesSuppressedFailures() {
        final List<String> calls = new ArrayList<>();
        final RuntimeException first = new IllegalStateException("first");
        final RuntimeException second = new IllegalArgumentException("second");
        final Seq<Integer, RuntimeException> source = Seq.of(1);
        source.onClose(() -> {
            calls.add("source");
            source.close();
        });
        final Seq<Integer, RuntimeException> middle = source.map(x -> x).onClose(() -> {
            calls.add("middle");
            throw first;
        });
        final Seq<Integer, RuntimeException> terminal = middle.map(x -> x).onClose(() -> {
            calls.add("terminal");
            throw second;
        });

        assertSame(first, assertThrows(RuntimeException.class, terminal::close));
        assertEquals(List.of(second), List.of(first.getSuppressed()));
        middle.close();
        source.close();
        terminal.close();
        assertEquals(List.of("source", "middle", "terminal"), calls);
    }

    @Test
    void skippedCycleChecksOnlyTheRemainingCountForOverflow() throws Exception {
        assertEquals(MAX_VALUE, Seq.of(1, 2).cycled(1L << 62).skip(1).count());
        assertEquals(MAX_VALUE, Seq.of(1, 2, 3).cycled(MAX_VALUE).skip(MAX_VALUE).skip(MAX_VALUE).count());
        assertEquals(MAX_VALUE, Seq.of(1, 2, 3).cycled(MAX_VALUE).skip(MAX_VALUE - 1).skip(MAX_VALUE).skip(1).count());
        assertThrows(ArithmeticException.class, () -> Seq.of(1, 2).cycled(MAX_VALUE).skip(MAX_VALUE - 1).count());
    }

    @Test
    void skippedCycleStillVisitsTheFirstElementOnceAndCloses() throws Exception {
        final AtomicInteger visits = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        assertEquals(MAX_VALUE, Seq.of(1, 2).cycled(1L << 62).onFirst(x -> visits.incrementAndGet()).onClose(closed::incrementAndGet).skip(1).count());
        assertEquals(MAX_VALUE, Seq.of(1, 2).cycled(1L << 62).mapFirst(x -> visits.incrementAndGet()).onClose(closed::incrementAndGet).skip(1).count());
        assertEquals(2, visits.get());
        assertEquals(2, closed.get());
    }

    @Test
    void skippedConcatenationAppliesThePrefixBeforeAddingSizes() throws Exception {
        final AtomicInteger closed = new AtomicInteger();
        assertEquals(MAX_VALUE, Seq.concat(Seq.repeat(1, MAX_VALUE).onClose(closed::incrementAndGet), Seq.just(2)).skip(1).count());
        assertEquals(MAX_VALUE, Seq.concat(Seq.repeat(1, MAX_VALUE), Seq.repeat(2, MAX_VALUE)).skip(MAX_VALUE).count());
        assertThrows(ArithmeticException.class, () -> Seq.concat(Seq.repeat(1, MAX_VALUE), Seq.of(2, 3)).skip(1).count());
        assertEquals(1, closed.get());
    }

    @Test
    void limitedCountsDoNotMaterializeOrWalkRepeatedValues() throws Exception {
        assertEquals(MAX_VALUE, Seq.repeat(1, MAX_VALUE).limit(MAX_VALUE).count());
        assertEquals(4_294_967_296L, Seq.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).limit(MAX_VALUE).count());
        assertEquals(MAX_VALUE, Seq.of(1, 2).cycled(MAX_VALUE).limit(MAX_VALUE).count());
        assertEquals(MAX_VALUE - 3, Seq.of(1, 2).cycled().skip(MAX_VALUE).limit(MAX_VALUE).skip(3).count());
        assertEquals(MAX_VALUE - 1, Seq.of(1, 2).cycled(MAX_VALUE).skip(1).limit(MAX_VALUE).limit(MAX_VALUE - 1).count());
        assertEquals(MAX_VALUE, Seq.defer(() -> Seq.repeat(3, MAX_VALUE)).limit(MAX_VALUE).count());
        assertEquals(0L, Seq.empty().cycled().limit(MAX_VALUE).count());
    }

    @Test
    void limitedCountsPreserveCallbackBoundariesAndRetryProgress() throws Exception {
        final AtomicInteger reads = new AtomicInteger();
        assertEquals(2, Seq.of(1, 2, 3).onEach(x -> reads.incrementAndGet()).cycled(MAX_VALUE).limit(2).count());
        assertEquals(2, reads.get());

        reads.set(0);
        assertEquals(MAX_VALUE, Seq.of(1, 2, 3).onEach(x -> reads.incrementAndGet()).cycled().limit(MAX_VALUE).count());
        assertEquals(3, reads.get());

        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).map(x -> {
            if (x == 3) {
                throw new IllegalStateException();
            }
            return x;
        }).limit(3)) {
            final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
            assertThrows(IllegalStateException.class, iter::count);
            assertEquals(1, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void paddedArrayZipKeepsItsPositionWhenMappingFails() throws Exception {
        final Integer[] left = { 3 };
        final Integer[] right = { 5, 7, 11 };

        try (Seq<Integer, RuntimeException> seq = Seq.zip(left, right, new Integer[] { 2, 4 }, 0, 0, 1, (x, y, z) -> {
            if (x == 3) {
                throw new IllegalStateException();
            }
            return x + y + z;
        })) {
            final Throwables.Iterator<Integer, RuntimeException> zip = seq.iteratorEx();
            assertThrows(IllegalStateException.class, zip::next);
            assertReleased(zip, left);
            assertEquals(List.of(11, 12), zip.toList());
            assertReleased(zip, right);
        }
    }

    @Test
    void closingDuringAPrefixScanStopsBeforeBuildingAnUnboundedPart() {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicReference<Seq<Seq<Integer, RuntimeException>, RuntimeException>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<RuntimeException> range(0, 5_000).onEach(x -> {
                if (reads.incrementAndGet() == 1) {
                    owner.get().close();
                }
            });

            try (Seq<Seq<Integer, RuntimeException>, RuntimeException> split = mode == 0 ? source.splitAt(5_000) : source.splitAt(x -> false)) {
                owner.set(split);
                final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> parts = split.iteratorEx();
                if (mode == 2) {
                    parts.advance(1);
                } else {
                    assertThrows(NoSuchElementException.class, parts::next);
                }
                assertTrue(reads.get() > 0 && reads.get() <= 1024);
                assertFalse(parts.hasNext());
            }
        }
    }

    @Test
    void firstOrElseChoosesTheFirstSuccessfulReadOnlyOnce() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
        final Iterator<Integer> input = new Iterator<>() {
            private int value;
            private boolean nested;

            @Override
            public boolean hasNext() {
                return value < 2;
            }

            @Override
            public Integer next() {
                if (!nested) {
                    nested = true;
                    assertEquals(10, owner.get().next());
                }
                return ++value;
            }
        };

        try (var result = Seq.<Integer, RuntimeException> of(input).mapFirstOrElse(x -> 10 * x, x -> 100 * x)) {
            owner.set(result.iteratorEx());
            assertEquals(200, owner.get().next());
            assertFalse(owner.get().hasNext());
        }
    }

    @Test
    void lastElementStagesGuardLookaheadAndReleaseExhaustedInputs() throws Exception {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
            final Iterator<Integer> input = new Iterator<>() {
                private int index;
                private boolean checked;

                @Override
                public boolean hasNext() {
                    if (index == 1 && !checked) {
                        checked = true;
                        assertThrows(IllegalStateException.class, owner.get()::next);
                    }
                    return index < 2;
                }

                @Override
                public Integer next() {
                    return ++index;
                }
            };
            final Seq<Integer, RuntimeException> source = Seq.of(input);
            final Throwables.Function<Integer, Integer, RuntimeException> mapper = value -> {
                assertFalse(owner.get().hasNext());
                return value * 10;
            };
            final List<Integer> last = new ArrayList<>();
            try (var result = mode == 0 ? source.mapLast(mapper) : mode == 1 ? source.mapLastOrElse(mapper, x -> -x) : source.onLast(last::add)) {
                final var cursor = result.iteratorEx();
                owner.set(cursor);
                assertEquals(List.of(mode == 1 ? -1 : 1, mode == 2 ? 2 : 20), cursor.toList());
                assertEquals(mode == 2 ? List.of(2) : List.of(), last);
                assertReleased(cursor, mapper);
                assertReleased(cursor, source.iteratorEx());
            }
        }
    }

    @Test
    void lastElementStagesRecheckBuiltInCursorsAfterLookahead() throws Exception {
        for (int mode = 0; mode < 3; mode++) {
            final Iterator<Integer> input = new ArrayList<>(List.of(1, 2, 3)).iterator();
            final Seq<Integer, RuntimeException> source = Seq.of(input);
            final List<Integer> last = new ArrayList<>();
            try (var result = mode == 0 ? source.mapLast(n -> 10 * n) : mode == 1 ? source.mapLastOrElse(n -> 10 * n, n -> -n) : source.onLast(last::add)) {
                final var output = result.iteratorEx();
                assertEquals(mode == 1 ? -1 : 1, output.next());
                assertEquals(2, input.next());
                assertTrue(output.hasNext());
                assertEquals(3, input.next());
                assertFalse(output.hasNext());
                assertThrows(NoSuchElementException.class, output::next);
                assertTrue(last.isEmpty());
                assertReleased(output, source.iteratorEx());
            }
        }
    }

    @Test
    void aLastElementMapperCanConsumeTheNextCandidateAfterLookahead() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
        try (var sequence = Seq.<Integer, RuntimeException> of(1, 2).mapLastOrElse(x -> 10 * x, x -> x + owner.get().next())) {
            owner.set(sequence.iteratorEx());
            assertEquals(List.of(21), owner.get().toList());
        }
    }

    @Test
    void lastElementStagesLeaveOneCandidateWhenAdvancingCompactSources() {
        final List<Integer> visited = new ArrayList<>();
        assertEquals(MAX_VALUE, Seq.<Integer, RuntimeException> repeat(7, MAX_VALUE).onLast(visited::add).count());
        assertEquals(MAX_VALUE - 1, Seq.<Integer, RuntimeException> repeat(8, MAX_VALUE).onLast(visited::add).limit(MAX_VALUE - 1).count());
        assertEquals(9, Seq.<Integer, RuntimeException> repeat(8, MAX_VALUE).mapLast(x -> x + 1).skip(MAX_VALUE - 1).first().get());
        final var pairs = Iterators.repeatElements(List.of(1, 2), MAX_VALUE);
        assertEquals(MAX_VALUE, Seq.<Integer, RuntimeException> of(pairs).onLast(visited::add).skip(MAX_VALUE).count());
        final Multiset<Integer> runs = new Multiset<>(java.util.LinkedHashMap.class);
        runs.add(null, Integer.MAX_VALUE);
        runs.add(3, Integer.MAX_VALUE);
        assertEquals(2L * Integer.MAX_VALUE, Seq.<Integer, RuntimeException> of(runs).onLast(visited::add).count());
        assertEquals(List.of(7, 2, 3), visited);

        try (var sequence = Seq.<Integer, RuntimeException> repeat(9, MAX_VALUE).onLast(visited::add)) {
            final var it = sequence.iteratorEx();
            it.advance(MAX_VALUE - 1);
            assertEquals(List.of(7, 2, 3), visited);
            assertEquals(9, it.next());
            assertEquals(List.of(7, 2, 3, 9), visited);
            assertFalse(it.hasNext());
        }
    }

    @Test
    void lastElementAdvancePreservesLookaheadOnEachJumpIntoACycledStride() {
        for (final boolean finite : List.of(false, true)) {
            final var raw = Seq.<RuntimeException> range(0, 6_000_000);
            final var cursor = raw.iteratorEx();
            final var points = raw.step(3);
            final var cycle = finite ? points.cycled(2) : points.cycled();
            cycle.iteratorEx().advance(3_000);
            try (var result = cycle.onLast(x -> {
                throw new AssertionError("Only a prefix is consumed");
            })) {
                final var it = result.iteratorEx();
                it.advance(3);
                assertEquals(9_009, cursor.next());
                it.advance(5);
                assertEquals(9_025, cursor.next());
            }
        }
    }

    @Test
    void lastElementAdvanceReservesTheCandidateAcrossLargeCycles() {
        final List<Integer> seen = new ArrayList<>();
        final var cycle = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).cycled(3);
        try (var sequence = Seq.<Integer, RuntimeException> defer(() -> cycle).onFirst(seen::add).mapLast(x -> {
            seen.add(x);
            return 9;
        })) {
            final var it = sequence.iteratorEx();
            it.advance(3L * (1L << 32) - 1);
            assertEquals(List.of(Integer.MIN_VALUE), seen);
            assertEquals(9, it.next());
            assertFalse(it.hasNext());
            assertEquals(List.of(Integer.MIN_VALUE, Integer.MAX_VALUE), seen);
        }
    }

    @Test
    void skippingLessThanTheLastCandidateKeepsTheRemainingPeriodReadable() {
        final int period = 501;
        for (final int suffix : List.of(1, 2, 3)) {
            final List<Integer> seen = new ArrayList<>();
            try (var result = Seq.<RuntimeException> range(0, period).cycled(3).onLast(seen::add)) {
                final var it = result.iteratorEx();
                assertEquals(0, it.next());
                it.advance(3L * period - 1 - suffix);
                assertTrue(seen.isEmpty());
                assertEquals(Seq.<RuntimeException> range(period - suffix, period).toList(), it.toList());
                assertEquals(List.of(period - 1), seen);
            }
        }
    }

    @Test
    void firstOnlyStagesReleaseTheirCallbackEvenAfterItThrows() throws Exception {
        final Throwables.Function<Integer, Integer, RuntimeException> callback = x -> {
            throw new IllegalArgumentException();
        };

        try (Seq<Integer, RuntimeException> mapped = Seq.<Integer, RuntimeException> of(1, 2).mapFirst(callback)) {
            final Throwables.Iterator<Integer, RuntimeException> iter = mapped.iteratorEx();
            assertThrows(IllegalArgumentException.class, iter::next);
            assertReleased(iter, callback);
            assertEquals(2, iter.next());
        }
        try (var mapped = Seq.<Integer, RuntimeException> of(1, 2).mapFirstOrElse(callback, x -> x + 3)) {
            final var iter = mapped.iteratorEx();
            assertThrows(IllegalArgumentException.class, iter::next);
            assertReleased(iter, callback);
            assertEquals(5, iter.next());
        }
    }

    @Test
    void bufferedSingleProducerDrainsTheFinalOfferIncludingNull() {
        final List<Integer> expected = java.util.Arrays.asList(1, 2, null);
        for (int i = 0; i < 20; i++) {
            assertEquals(expected, Seq.<Integer, RuntimeException> of(expected).buffered(1).toList());
        }
    }

    @Test
    void filteredKeyAndValueSourcesCheckMapEmptinessOnlyOnce() throws Exception {
        final AtomicInteger checks = new AtomicInteger();
        final Map<Integer, String> map = new AbstractMap<>() {
            @Override
            public boolean isEmpty() {
                checks.incrementAndGet();
                return false;
            }

            @Override
            public Set<Entry<Integer, String>> entrySet() {
                return Set.of(Map.entry(1, "a"));
            }
        };

        assertEquals(List.of(1), Seq.ofKeys(map, v -> true).toList());
        assertEquals(List.of(1), Seq.ofKeys(map, (k, v) -> true).toList());
        assertEquals(List.of("a"), Seq.ofValues(map, k -> true).toList());
        assertEquals(List.of("a"), Seq.ofValues(map, (k, v) -> true).toList());
        assertEquals(4, checks.get());
    }

    @Test
    void typedRangeArraysConsumeBeforeCallingTheGenerator() {
        final Seq<Integer, RuntimeException> seq = Seq.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1);
        final var input = seq.iteratorEx();
        input.advance((1L << 32) - 3);
        final Number[] dest = { 1L, 2L, 3L, 4L };
        assertSame(dest, seq.toArray(n -> {
            assertEquals(3, n);
            assertFalse(input.hasNext());
            return dest;
        }));
        assertEquals(List.of(Integer.MIN_VALUE + 2, Integer.MIN_VALUE + 1, Integer.MIN_VALUE, 4L), Arrays.asList(dest));

        final IllegalStateException tooLong = assertThrows(IllegalStateException.class,
                () -> Seq.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).toArray(Integer[]::new));
        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: 4294967296", tooLong.getMessage());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).toCollection(ArrayList::new));
        assertThrows(IllegalStateException.class, () -> Seq.repeat("a", MAX_VALUE).toCollection(ArrayList::new));
        final Seq<Integer, RuntimeException> remaining = Seq.range(1, 10);
        final var iter = remaining.iteratorEx();
        assertThrows(NullPointerException.class, () -> remaining.toArray(n -> null));
        assertFalse(iter.hasNext());
    }

    @Test
    void repeatedElementsFillTheGeneratedArrayAfterDetachingTheSource() {
        final Object value = new Object();
        final Object tail = new Object();
        final Object[] target = { null, null, tail };
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Object, RuntimeException> seq = Seq.repeat(value, 3);
        final var source = seq.iteratorEx();
        assertSame(value, source.next());
        assertSame(target, seq.toArray(n -> {
            assertEquals(2, n);
            assertFalse(source.hasNext());
            calls.incrementAndGet();
            return target;
        }));
        assertSame(value, target[0]);
        assertSame(value, target[1]);
        assertSame(tail, target[2]);

        final Stream<String> stream = Stream.repeat(null, 3);
        final Iterator<String> iterator = stream.iterator();
        assertNull(iterator.next());
        assertSame(target, stream.toArray(n -> {
            assertEquals(2, n);
            assertFalse(iterator.hasNext());
            calls.incrementAndGet();
            return target;
        }));
        assertNull(target[0]);
        assertNull(target[1]);
        assertSame(tail, target[2]);
        assertEquals(2, calls.get());

        assertEquals(List.of("x", "x"), Arrays.asList(Seq.<String, RuntimeException> repeat("x", 2).toArray(n -> new String[0])));
        assertEquals(List.of("x", "x"), Arrays.asList(Stream.repeat("x", 2).toArray(n -> new String[1])));
    }

    @Test
    void generatedRepeatArraysValidateBeforeFillingAndAlwaysClose() {
        final AtomicInteger closed = new AtomicInteger();
        final String message = "Cannot create array larger than MAX_ARRAY_SIZE: " + MAX_VALUE;
        assertEquals(message, assertThrows(IllegalStateException.class, () -> Seq.repeat("x", MAX_VALUE).onClose(closed::incrementAndGet).toArray(n -> {
            throw new AssertionError("oversize generator");
        })).getMessage());
        assertEquals(message, assertThrows(IllegalStateException.class, () -> Stream.repeat("x", MAX_VALUE).onClose(closed::incrementAndGet).toArray(n -> {
            throw new AssertionError("oversize generator");
        })).getMessage());
        assertThrows(NullPointerException.class, () -> Seq.repeat("x", 1).onClose(closed::incrementAndGet).toArray(n -> null));
        assertThrows(NullPointerException.class, () -> Stream.repeat("x", 1).onClose(closed::incrementAndGet).toArray(n -> null));
        assertEquals(4, closed.get());

        final RuntimeException cleanup = new RuntimeException("cleanup");
        final Runnable close = () -> {
            throw cleanup;
        };
        final ArrayStoreException seqFailure = assertThrows(ArrayStoreException.class, () -> Seq.repeat("x", 1).onClose(close).toArray(Integer[]::new));
        final ArrayStoreException streamFailure = assertThrows(ArrayStoreException.class, () -> Stream.repeat("x", 1).onClose(close).toArray(Integer[]::new));
        assertEquals(List.of(cleanup), Arrays.asList(seqFailure.getSuppressed()));
        assertEquals(List.of(cleanup), Arrays.asList(streamFailure.getSuppressed()));
    }

    @Test
    void repeatReleasesItsValueOnEachExhaustionPath() throws Exception {
        for (int mode = 0; mode < 5; mode++) {
            final Object value = new Object();

            try (Seq<Object, RuntimeException> seq = Seq.repeat(value, 1)) {
                final Throwables.Iterator<Object, RuntimeException> iterator = seq.iteratorEx();

                switch (mode) {
                    case 0 -> assertSame(value, iterator.next());
                    case 1 -> iterator.advance(MAX_VALUE);
                    case 2 -> assertEquals(1, iterator.count());
                    case 3 -> assertSame(value, iterator.toArray()[0]);
                    case 4 -> assertSame(value, iterator.toList().get(0));
                    default -> throw new AssertionError();
                }

                assertFalse(iterator.hasNext());
                assertReleased(iterator, value);
            }
        }
    }

    @Test
    void multiMappingAnEmptySequenceStopsPollingItsResource() {
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> input = new Iterator<>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(input).mapMulti((x, out) -> out.accept(x))) {
            final var iter = seq.iteratorEx();
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
            assertEquals(1, probes.get());
        }
    }

    @Test
    void partialMappingsReleasePrefetchedResultsOnClose() throws Exception {
        final Object value = new Object();
        final Seq<Object, RuntimeException> seq = Seq.<Object, RuntimeException> of(value).mapPartial(u.Optional::of);
        final Throwables.Iterator<Object, RuntimeException> iter = seq.iteratorEx();
        try (seq) {
            assertTrue(iter.hasNext());
        }
        assertReleased(iter, value);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    void aPartialMapperCanCloseItsSequenceWithoutPublishingAnotherValue() {
        final AtomicReference<Seq<Integer, RuntimeException>> current = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2).mapPartial(value -> {
            calls.incrementAndGet();
            current.get().close();
            return u.Optional.of(value);
        })) {
            current.set(seq);
            final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void distinctByReleasesAnUnconsumedValueOnClose() throws Exception {
        final Object value = new Object();
        final Seq<Object, RuntimeException> seq = Seq.<Object, RuntimeException> of(value, value).distinctBy(x -> 1);
        final Throwables.Iterator<Object, RuntimeException> iterator = seq.iteratorEx();
        try (seq) {
            assertTrue(iterator.hasNext());
        }
        assertReleased(iterator, value);
        assertFalse(iterator.hasNext());
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    @Test
    void distinctByReleasesEachEmittedObjectWhileRememberingItsKey() throws Exception {
        final Object value = new Object();
        try (Seq<Object, RuntimeException> seq = Seq.<Object, RuntimeException> of(value, value).distinctBy(x -> 3)) {
            final Throwables.Iterator<Object, RuntimeException> iterator = seq.iteratorEx();
            assertSame(value, iterator.next());
            assertReleased(iterator, value);
            assertFalse(iterator.hasNext());
        }
    }

    @Test
    void paddedZipReleasesConsumedArraysAndFinishedIterators() throws Exception {
        final Integer[] left = { 3 };
        final Integer[] right = { 5, 7, 11 };

        try (Seq<Integer, RuntimeException> seq = Seq.zip(left, right, 0, 0, Integer::sum)) {
            final Throwables.Iterator<Integer, RuntimeException> zip = seq.iteratorEx();
            assertEquals(8, zip.next());
            assertReleased(zip, left);
            assertEquals(List.of(7, 11), zip.toList());
            assertReleased(zip, right);
        }

        final Seq<Integer, RuntimeException> first = Seq.of(left);
        final Throwables.Iterator<Integer, RuntimeException> source = first.iteratorEx();
        try (Seq<Integer, RuntimeException> seq = Seq.zip(first, Seq.of(right), Seq.just(1), 0, 0, 0, (a, b, c) -> a + b + c)) {
            final Throwables.Iterator<Integer, RuntimeException> zip = seq.iteratorEx();
            assertEquals(9, zip.next());
            assertEquals(7, zip.next());
            assertReleased(zip, source);
            assertEquals(11, zip.next());
        }
    }

    // Include captured constructor arguments. Clearing a field alone does not release an anonymous class's capture.
    private static void assertReleased(final Object owner, final Object value) throws IllegalAccessException {
        Class<?> type = owner.getClass();
        do {
            for (final Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    field.setAccessible(true);
                    assertNotSame(value, field.get(owner), field::getName);
                }
            }
            // Lazy iterators share the selected input and remembered failure in their superclass.
            type = type.getSuperclass();
        } while (type != null && Throwables.Iterator.class.isAssignableFrom(type));
    }
}
