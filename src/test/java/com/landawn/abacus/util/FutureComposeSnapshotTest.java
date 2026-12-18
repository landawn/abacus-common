package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

@Tag("unit")
public class FutureComposeSnapshotTest extends TestBase {
    @Test
    void arrayAndListAggregatesCaptureTheOriginalHandles() throws Exception {
        for (int size = 1; size <= 3; size++) {
            for (int mode = 0; mode < 3; mode++) {
                final List<CompletableFuture<Integer>> inputs = new ArrayList<>();
                for (int i = 0; i < size; i++) {
                    inputs.add(new CompletableFuture<>());
                }
                @SuppressWarnings("unchecked")
                final Future<Integer>[] array = inputs.toArray(Future[]::new);
                final List<Future<Integer>> handles = mode == 2 ? new ArrayList<>(inputs) : Arrays.asList(array);
                final ContinuableFuture<List<Integer>> all = mode == 0 ? Futures.allOf(array) : Futures.allOf(handles);
                final ContinuableFuture<Integer> any = mode == 0 ? Futures.anyOf(array) : Futures.anyOf(handles);
                final ObjIterator<Integer> iterator = mode == 0 ? Futures.iterate(array) : Futures.iterate(handles);

                Collections.fill(handles, CompletableFuture.completedFuture(-1));
                assertFalse(all.isDone());
                assertFalse(any.isDone());
                inputs.getLast().complete(size);
                assertEquals(size, any.get(5, TimeUnit.SECONDS));
                for (int i = size - 2; i >= 0; i--) {
                    inputs.get(i).complete(i + 1);
                }
                assertEquals(List.of(1, 2, 3).subList(0, size), all.get(5, TimeUnit.SECONDS));
                assertEquals(List.of(3, 2, 1).subList(3 - size, 3), iterator.toList());
            }
        }
    }

    @Test
    void smallSnapshotsRejectNullsBeforeObservingAnyHandle() {
        final CompletableFuture<Integer> input = new CompletableFuture<>();
        for (int size = 1; size <= 3; size++) {
            final List<Future<Integer>> values = new ArrayList<>(Collections.nCopies(size, input));
            values.set(size - 1, null);
            @SuppressWarnings("unchecked")
            final Future<Integer>[] array = values.toArray(Future[]::new);
            assertThrows(NullPointerException.class, () -> Futures.allOf(array));
            assertThrows(NullPointerException.class, () -> Futures.anyOf(array));
            assertThrows(NullPointerException.class, () -> Futures.iterate(array));
            for (final List<Future<Integer>> list : List.of(values, Arrays.asList(array))) {
                assertThrows(NullPointerException.class, () -> Futures.allOf(list));
                assertThrows(NullPointerException.class, () -> Futures.anyOf(list));
                assertThrows(NullPointerException.class, () -> Futures.iterate(list));
            }
            assertEquals(0, input.getNumberOfDependents());
            assertFalse(input.isDone());
        }
    }

    @Test
    void timedComposePreservesViewIdentityForEachInputPosition() throws Exception {
        final Future<Integer> input = CompletableFuture.completedFuture(42);
        for (final int size : new int[] { 2, 32, 33, 129, 65536 }) {
            final List<Future<Integer>> copies = Collections.nCopies(size, input);
            final ContinuableFuture<List<Future<? extends Integer>>> composed = Futures.compose(copies, handles -> handles);
            final List<Future<? extends Integer>> timed = composed.get(1, TimeUnit.SECONDS);
            assertSame(input, composed.get().getLast());
            assertNotSame(input, timed.getFirst());
            assertNotSame(timed.getFirst(), timed.getLast());
            assertNotSame(timed.getLast(), composed.get(1, TimeUnit.SECONDS).getLast());
            assertSame(timed.getFirst(), timed.get(0));
            assertSame(timed.getLast(), timed.get(size - 1));
            assertEquals(42, timed.getLast().get());
            assertThrows(IndexOutOfBoundsException.class, () -> timed.get(size));
            assertThrows(UnsupportedOperationException.class, timed::clear);
        }
    }

    @Test
    void concurrentReadersShareTheTimedViewAtEveryIndex() throws Exception {
        final List<Future<Integer>> inputs = Collections.nCopies(257, CompletableFuture.completedFuture(5));
        final List<Future<? extends Integer>> snapshot = Futures.compose(inputs, futures -> futures).get(1, TimeUnit.SECONDS);
        try (var executor = Executors.newFixedThreadPool(3)) {
            final List<Future<List<Future<? extends Integer>>>> results = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                final int step = i + 1;
                results.add(executor.submit(() -> {
                    final List<Future<? extends Integer>> read = new ArrayList<>(Collections.nCopies(snapshot.size(), null));
                    // Each stride visits every position in a different order since the size is prime.
                    for (int j = 0; j < snapshot.size(); j++) {
                        final int index = j * step % snapshot.size();
                        read.set(index, snapshot.get(index));
                    }
                    return read;
                }));
            }
            for (final Future<List<Future<? extends Integer>>> result : results) {
                final List<Future<? extends Integer>> read = result.get(10, TimeUnit.SECONDS);
                for (int i = 0; i < read.size(); i++) {
                    assertSame(snapshot.get(i), read.get(i));
                    assertNotSame(snapshot.get((i + 1) % read.size()), read.get(i));
                }
            }
        }
    }

    @Test
    void repeatedHandlesStayCompactForBothZipFunctions() throws Exception {
        final CompletableFuture<Integer> input = CompletableFuture.completedFuture(42);
        final List<Future<Integer>> copies = Collections.nCopies(Integer.MAX_VALUE, input);
        for (final Collection<Future<Integer>> source : List.of(copies, ImmutableCollection.wrap(copies))) {
            final ContinuableFuture<Integer> composed = Futures.compose(source, snapshot -> {
                assertEquals(Integer.MAX_VALUE, snapshot.size());
                assertThrows(UnsupportedOperationException.class, () -> snapshot.set(0, input));
                return snapshot.getLast().get();
            });
            assertEquals(42, composed.get());
            assertEquals(42, composed.get(1, TimeUnit.SECONDS));
        }
    }

    @Test
    void sourceAndCallbackMutationsCannotChangeCapturedMembership() throws Exception {
        CompletableFuture<Integer> first = CompletableFuture.completedFuture(7);
        CompletableFuture<Integer> replacement = new CompletableFuture<>();
        List<Future<Integer>> source = new ArrayList<>(List.of(first, first));
        AtomicInteger callbacks = new AtomicInteger();
        ContinuableFuture<Integer> composed = Futures.compose(source, snapshot -> {
            callbacks.incrementAndGet();
            assertEquals(2, snapshot.size());
            assertSame(first, snapshot.get(0));
            assertSame(first, snapshot.get(1));
            assertThrows(UnsupportedOperationException.class, snapshot::clear);
            return snapshot.get(0).get();
        }, tuple -> {
            assertThrows(UnsupportedOperationException.class, () -> tuple._1.set(0, replacement));
            return tuple._1.get(1).get(tuple._2, tuple._3);
        });
        assertTrue(composed.isDone());
        assertEquals(7, composed.get());
        source.clear();
        source.add(replacement);
        assertTrue(composed.isDone());
        assertEquals(7, composed.get(1, TimeUnit.SECONDS));
        assertEquals(7, composed.get());
        assertEquals(2, callbacks.get(), "zip computation remains lazy per get");
        assertFalse(replacement.isDone());
    }

    @Test
    void cancellationTargetsOriginalHandlesIncludingDuplicates() {
        AtomicInteger cancellations = new AtomicInteger();
        FutureTask<Integer> first = new FutureTask<>(() -> 1) {
            @Override
            public boolean cancel(boolean interrupt) {
                cancellations.incrementAndGet();
                return super.cancel(interrupt);
            }
        };
        CompletableFuture<Integer> second = new CompletableFuture<>();
        List<Future<Integer>> source = new ArrayList<>(List.of(first, first));
        ContinuableFuture<Integer> composed = Futures.compose(source, snapshot -> 1);
        source.clear();
        source.add(second);
        composed.cancel(true);
        assertEquals(2, cancellations.get());
        assertTrue(first.isCancelled());
        assertFalse(second.isCancelled());
    }

    @Test
    void cancellationKeepsEveryNullPositionInOrder() {
        final List<Future<Integer>> source = Collections.nCopies(256, null);
        final ContinuableFuture<Integer> composed = Futures.compose(source, snapshot -> 1);
        final NullPointerException error = assertThrows(NullPointerException.class, () -> composed.cancel(false));
        final Throwable[] suppressed = error.getSuppressed();
        assertEquals("futures[0]", error.getMessage());
        assertEquals(source.size() - 1, suppressed.length);
        for (int i = 0; i < suppressed.length; i++) {
            assertEquals("futures[" + (i + 1) + "]", suppressed[i].getMessage());
        }
    }

    @Test
    void nullHandlesReportTheirPositionsWithoutInterruptingCancellation() throws Exception {
        for (int size : new int[] { 4, 10 }) {
            CompletableFuture<Integer> first = new CompletableFuture<>();
            CompletableFuture<Integer> last = new CompletableFuture<>();
            List<Future<Integer>> source = new ArrayList<>(Collections.nCopies(size, first));
            source.set(1, null);
            source.set(2, null);
            source.set(size - 1, last);
            ContinuableFuture<Integer> composed = Futures.compose(source, snapshot -> snapshot.get(1) == null ? 7 : 0);

            NullPointerException failure = assertThrows(NullPointerException.class, () -> composed.cancel(true));
            assertEquals("futures[1]", failure.getMessage());
            assertEquals(1, failure.getSuppressed().length);
            assertEquals("futures[2]", failure.getSuppressed()[0].getMessage());
            assertTrue(first.isCancelled());
            assertTrue(last.isCancelled());
            assertFalse(composed.isCancelled());
            assertEquals(7, composed.get());
        }
    }

    @Test
    void nullEntriesFixedArityAndValidationRetainTheirContracts() throws Exception {
        List<Future<Integer>> source = new ArrayList<>(Collections.singletonList(null));
        ContinuableFuture<Integer> nullable = Futures.compose(source, snapshot -> snapshot.get(0) == null ? 9 : 0);
        source.clear();
        assertEquals(9, nullable.get());
        assertThrows(NullPointerException.class, nullable::isDone);
        assertThrows(IllegalArgumentException.class, () -> Futures.compose(Collections.<Future<Integer>> emptyList(), snapshot -> 0));
        assertThrows(IllegalArgumentException.class, () -> Futures.compose((Collection<Future<Integer>>) null, snapshot -> 0));
        CompletableFuture<Integer> one = CompletableFuture.completedFuture(1);
        assertEquals(2, Futures.compose(one, one, (a, b) -> a.get() + b.get()).get());
        assertEquals(3, Futures.compose(one, one, one, (a, b, c) -> a.get() + b.get() + c.get()).get());
    }
}
