package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.If.OrElse;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Collectors;

public class SeqRateTest extends SeqTestSupport {

    @Test
    void deepStepsCannotReviveAnExhaustedInnerCursor() {
        final var inner = Seq.<Integer, RuntimeException> of(1, 2).step(3);
        final var cursor = inner.iteratorEx();
        final var outer = alternatingSelections(inner, 0).intersperse(-1);
        assertEquals(1, cursor.next());
        assertFalse(cursor.hasNext());
        assertEquals(0, outer.count());
    }

    @Test
    void deepStepsCheckSizesBeforeConsumingAKnownInput() {
        final long max = Long.MAX_VALUE;
        final var source = Seq.<Integer, RuntimeException> repeat(7, max);
        final var raw = source.iteratorEx();
        try (var selected = alternatingSelections(source.intersperse(3), 0)) {
            final var cursor = selected.iteratorEx();
            assertThrows(ArithmeticException.class, cursor::count);
            assertThrows(IllegalStateException.class, cursor::toList);
            assertThrows(IllegalStateException.class, cursor::toArray);
            assertEquals(max, raw.remainingForCount());
            assertEquals(7, cursor.next());
            assertEquals(3, cursor.next());
        }
    }

    @Test
    void limitBoundsTheTailSeekAndPreservesSourceCallbacks() {
        final long max = Long.MAX_VALUE;
        assertEquals(3, Seq.<Integer, RuntimeException> repeat(7, max).intersperse(3).limit(max - 1).last().get());
        assertEquals(1, Seq.<Integer, RuntimeException> of(1, 2, 3).cycled().limit(max).last().get());

        final List<Integer> seen = new ArrayList<>();
        final var values = Seq.<RuntimeException> range(0, 10).peek(seen::add).limit(3);
        assertEquals(2, values.last().get());
        assertEquals(List.of(0, 1, 2), seen);
    }

    @Test
    void delimiterCountsRecheckTheSizeWhenASkipOrFirstCallbackRevealsTheSource() {
        final long max = Long.MAX_VALUE;
        // Each remaining gap expands to 2^63 positions. The last step reduces
        // the count to a long, even though counting one long-sized batch at a time is impractical.
        assertEquals(max - 1, separators(Seq.<Integer, RuntimeException> repeat(7, max).skip(1), 63).step(max).count());
        final List<Integer> seen = new ArrayList<>();
        final var source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onFirst(seen::add);
        assertEquals(4, separators(source, 63).step(max).count());
        assertEquals(List.of(1), seen);
    }

    @Test
    void skippingSeparatorsPreservesTheFinalReadAndStopsAtTheLimit() {
        final long max = Long.MAX_VALUE;
        final List<Integer> seen = new ArrayList<>();
        assertEquals(max, Seq.<Integer, RuntimeException> repeat(7, max).onLast(seen::add).intersperse(0).step(2).count());
        assertEquals(List.of(7), seen);
        seen.clear();
        assertEquals(0, Seq.<Integer, RuntimeException> repeat(7, max).onLast(seen::add).intersperse(0).limit(max - 1).last().get());
        assertTrue(seen.isEmpty());

        final var values = Seq.<Integer, RuntimeException> of(1, 2, 3).peek(seen::add);
        assertEquals(3, separators(values, 63).step(max).count());
        assertEquals(List.of(1, 2, 3), seen);
    }

    @Test
    void aLimitBeforeTheDelimitersKeepsItsOwnArrayOrListPosition() {
        assertEquals(3, separators(Seq.<Integer, RuntimeException> of(1, 2, 3, 4).limit(3), 63).last().get());
        final var raw = new ArrayList<>(List.of(1, 2, 3, 4, 5)).iterator();
        final var prefix = Seq.<Integer, RuntimeException> of(raw).skip(1).limit(3);
        assertEquals(3, separators(prefix, 63).step(Long.MAX_VALUE).count());
        assertEquals(5, raw.next());

        final List<Integer> mutable = new ArrayList<>(List.of(1, 2, 3, 4));
        final var bounded = Seq.<Integer, RuntimeException> of(mutable.iterator()).skip(1).limit(3);
        try (var selected = separators(bounded, 63).step(Long.MAX_VALUE)) {
            final var cursor = selected.iteratorEx();
            assertEquals(2, cursor.next());
            mutable.add(5);
            assertThrows(ConcurrentModificationException.class, cursor::count);
        }
    }

    @Test
    void deepListStepsSkipPendingDelimitersWithoutReadingPastTheLimit() {
        final var raw = new ArrayList<>(List.of(1, 2, 3)).iterator();
        final long max = Long.MAX_VALUE;
        assertEquals(max, alternatingSelections(separators(Seq.of(raw), 128), -1).limit(max).count());
        assertEquals(2, raw.next());
        assertEquals(3, alternatingSelections(separators(Seq.of(List.of(1, 2, 3).iterator()), 128), -1).last().get());
    }

    private static <T> Seq<T, RuntimeException> alternatingSelections(Seq<T, RuntimeException> values, final T delimiter) {
        for (int i = 0; i < 8_192; i++) {
            values = values.intersperse(delimiter).step(2);
        }
        return values;
    }

    @Test
    void deepAlternatingStepsPreserveElementsAndListIteratorChecks() {
        final List<Integer> expected = List.of(1, 2, 3, 4, 5);
        assertEquals(0, alternatingSelections(Seq.empty(), 0).count());
        assertEquals(5, alternatingSelections(Seq.of(1, 2, 3, 4, 5), -1).count());
        assertEquals(expected, alternatingSelections(Seq.of(new ArrayList<>(expected)), null).toList());
        assertEquals(1, alternatingSelections(Seq.of(expected.iterator()), -1).first().get());
        assertEquals(5, alternatingSelections(Seq.of(expected), -1).last().get());
        assertEquals(expected, alternatingSelections(Seq.of(1, 2, 3, 4, 5), -1).toList());

        final var delimited = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).intersperse(0);
        final var inner = delimited.iteratorEx();
        try (var result = alternatingSelections(delimited.step(2), -1)) {
            assertEquals(1, result.iteratorEx().next());
            assertEquals(0, inner.next());
            assertEquals(List.of(0, 0, 0), result.toList());
        }

        final List<Integer> mutable = new ArrayList<>(expected);
        try (Seq<Integer, RuntimeException> result = alternatingSelections(Seq.of(mutable.iterator()), -1)) {
            final Throwables.Iterator<Integer, RuntimeException> cursor = result.iteratorEx();
            assertTrue(cursor.hasNext());
            mutable.add(6);
            assertThrows(ConcurrentModificationException.class, cursor::next);
        }
    }

    @Test
    void deepStepsRespectAReadThroughTheRetainedDelimiterIterator() {
        final Seq<Integer, RuntimeException> base = Seq.of(1, 2, 3, 4, 5);
        final Throwables.Iterator<Integer, RuntimeException> raw = base.iteratorEx();
        final Seq<Integer, RuntimeException> delimited = base.intersperse(0);
        final Throwables.Iterator<Integer, RuntimeException> inner = delimited.iteratorEx();
        try (Seq<Integer, RuntimeException> result = alternatingSelections(delimited.step(2), -1)) {
            final Throwables.Iterator<Integer, RuntimeException> outer = result.iteratorEx();
            assertEquals(1, outer.next());
            assertEquals(0, inner.next());
            // Advancing the delimiter cursor changes the parity of the inner step.
            assertEquals(0, outer.next());
            assertEquals(3, raw.next());
            assertEquals(0, outer.next());
            assertEquals(5, raw.next());
            assertFalse(outer.hasNext());
            assertThrows(NoSuchElementException.class, outer::next);
        }
    }

    @Test
    void deepStepsKeepWideIntermediateSizesExact() {
        final long max = Long.MAX_VALUE;
        assertEquals(max, alternatingSelections(Seq.repeat(7, max), 0).count());
        assertEquals(6_148_914_691_236_517_205L, alternatingSelections(Seq.repeat(7, max), 0).intersperse(6).step(3).count());
        assertThrows(ArithmeticException.class, () -> alternatingSelections(Seq.repeat(7, max), 0).intersperse(6).count());
        assertEquals(7, alternatingSelections(Seq.repeat(7, max), 0).skip(max - 1).first().get());
        assertEquals(Integer.MAX_VALUE, alternatingSelections(Seq.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE), 0).last().get());

        // The two strides together exceed long. The first selected gap is odd,
        // and the next is twice an odd number, so different layers supply them.
        assertEquals(List.of(-1, 126, 125), separators(Seq.of(-1, -2, -3), 126).step(max).step(max).toList());
    }

    @Test
    void deepStepsLeaveTheGapUnreadUntilTheNextProbe() {
        Seq<Integer, RuntimeException> values = Seq.of(1, 2, 3);
        final Throwables.Iterator<Integer, RuntimeException> raw = values.iteratorEx();
        for (int i = 0; i < 8_192; i++) {
            values = values.step(Long.MAX_VALUE);
        }
        try (Seq<Integer, RuntimeException> result = values) {
            final Throwables.Iterator<Integer, RuntimeException> outer = result.iteratorEx();
            assertEquals(1, outer.next());
            assertTrue(raw.hasNext());
            assertFalse(outer.hasNext());
            assertFalse(raw.hasNext());
        }
    }

    @Test
    public void testApplyAndAcceptIfNotEmpty() throws Exception {
        assertEquals(Optional.of(3L), Seq.of(1, 2, 3).applyIfNotEmpty(Seq::count));
        assertTrue(Seq.<Integer, Exception> empty().applyIfNotEmpty(Seq::count).isEmpty());
        List<Integer> holder = new ArrayList<>();
        assertSame(OrElse.TRUE, Seq.of(1, 2, 3).acceptIfNotEmpty(s -> s.forEach(holder::add)));
        assertEquals(Arrays.asList(1, 2, 3), holder);
        assertSame(OrElse.FALSE, Seq.<Integer, Exception> empty().acceptIfNotEmpty(s -> holder.add(9)));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).applyIfNotEmpty(null));
    }

    @Test
    public void testAsyncTerminalWrappersCloseSeqWhenSchedulingIsRejected() {
        final RejectedExecutionException rejection = new RejectedExecutionException("expected");
        final AtomicInteger closeCount = new AtomicInteger();
        final Seq<Integer, RuntimeException> runSource = Seq.<Integer, RuntimeException> of(1).onClose(closeCount::incrementAndGet);

        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> runSource.runAsync(s -> s.count(), command -> {
            throw rejection;
        })));
        assertEquals(1, closeCount.get());
        assertThrows(IllegalStateException.class, runSource::count);

        final Seq<Integer, RuntimeException> callSource = Seq.<Integer, RuntimeException> of(1).onClose(closeCount::incrementAndGet);
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> callSource.callAsync(s -> s.count(), command -> {
            throw rejection;
        })));
        assertEquals(2, closeCount.get());
        assertThrows(IllegalStateException.class, callSource::count);

        final IllegalStateException closeFailure = new IllegalStateException("close failed");
        final Seq<Integer, RuntimeException> closeFailingSource = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
            throw closeFailure;
        });
        final RejectedExecutionException thrown = assertThrows(RejectedExecutionException.class, () -> closeFailingSource.runAsync(s -> s.count(), command -> {
            throw rejection;
        }));

        assertSame(rejection, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(closeFailure, thrown.getSuppressed()[0]);
        assertThrows(IllegalStateException.class, closeFailingSource::count);
    }

    @Test
    public void testAsyncTerminalWrappersPreserveErrorsAndHandleCloseOnlyOrRepeatedFailure() throws Exception {
        for (final boolean call : new boolean[] { false, true }) {
            for (final boolean customExecutor : new boolean[] { false, true }) {
                for (int scenario = 0; scenario < 3; scenario++) {
                    final IllegalStateException closeFailure = new IllegalStateException("close failed");
                    final Throwable taskFailure = scenario == 0 ? new AssertionError("task failed") : scenario == 1 ? closeFailure : null;
                    final AtomicInteger closeCount = new AtomicInteger();
                    final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
                        closeCount.incrementAndGet();
                        throw closeFailure;
                    });
                    final Throwables.Function<Seq<Integer, RuntimeException>, String, Exception> action = s -> {
                        if (taskFailure instanceof Error error) {
                            throw error;
                        } else if (taskFailure instanceof RuntimeException exception) {
                            throw exception;
                        }
                        return "done";
                    };
                    final ContinuableFuture<?> future = call ? customExecutor ? source.callAsync(action, Runnable::run) : source.callAsync(action)
                            : customExecutor ? source.runAsync(s -> action.apply(s), Runnable::run) : source.runAsync(s -> action.apply(s));
                    final ExecutionException thrown = assertThrows(ExecutionException.class, () -> future.get(10, TimeUnit.SECONDS));
                    assertSame(taskFailure == null ? closeFailure : taskFailure, thrown.getCause());
                    assertArrayEquals(scenario == 0 ? new Throwable[] { closeFailure } : new Throwable[0], thrown.getCause().getSuppressed());
                    assertEquals(1, closeCount.get());
                    assertThrows(IllegalStateException.class, source::count);
                }
            }
        }
    }

    @Test
    public void testAsyncTerminalWrappersPreserveTaskFailureWhenCloseFails() throws Exception {
        for (final boolean call : new boolean[] { false, true }) {
            for (final boolean customExecutor : new boolean[] { false, true }) {
                final IOException taskFailure = new IOException("task failed");
                final IllegalStateException closeFailure = new IllegalStateException("close failed");
                final AtomicInteger closeCount = new AtomicInteger();
                final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
                    closeCount.incrementAndGet();
                    throw closeFailure;
                });
                final ContinuableFuture<?> future;

                if (call) {
                    future = customExecutor ? source.callAsync(s -> {
                        throw taskFailure;
                    }, Runnable::run) : source.callAsync(s -> {
                        throw taskFailure;
                    });
                } else {
                    future = customExecutor ? source.runAsync(s -> {
                        throw taskFailure;
                    }, Runnable::run) : source.runAsync(s -> {
                        throw taskFailure;
                    });
                }

                final ExecutionException thrown = assertThrows(ExecutionException.class, () -> future.get(10, TimeUnit.SECONDS));

                assertSame(taskFailure, thrown.getCause());
                assertArrayEquals(new Throwable[] { closeFailure }, taskFailure.getSuppressed());
                assertEquals(1, closeCount.get());
                assertThrows(IllegalStateException.class, source::count);
            }
        }
    }

    @Test
    public void testAverageLongDoesNotOverflowIntegralSum() throws Exception {
        assertEquals(Long.MAX_VALUE, Seq.of(Long.MAX_VALUE, Long.MAX_VALUE).averageLong(Long::longValue).getAsDouble());
        assertEquals(Long.MIN_VALUE, Seq.of(Long.MIN_VALUE, Long.MIN_VALUE).averageLong(Long::longValue).getAsDouble());
        assertEquals(-0.5d, Seq.of(Long.MAX_VALUE, Long.MIN_VALUE).averageLong(Long::longValue).getAsDouble());
    }

    // buffered

    @Test
    public void testBuffered() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).buffered().toList());
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).buffered(8).toList());
    }

    @Test
    public void testBufferedClosesSourceWhenClosedWithoutConsumption() throws Exception {
        // regression: buffered() attached the source's close handlers only to the lazily created inner
        // sequence, so closing the result before pulling any element leaked the source's resources
        final AtomicBoolean closed = new AtomicBoolean(false);
        final Seq<Integer, Exception> buf = Seq.<Integer, Exception> of(1, 2, 3).onClose(() -> closed.set(true)).buffered();
        buf.close();
        assertTrue(closed.get());

        // normal consumption still yields all elements and closes exactly once
        final AtomicInteger closeCount = new AtomicInteger();
        final List<Integer> result = Seq.<Integer, Exception> of(1, 2, 3).onClose(closeCount::incrementAndGet).buffered().toList();
        assertEquals(CommonUtil.asList(1, 2, 3), result);
        assertEquals(1, closeCount.get());
    }

    @Test
    public void testBufferedRelaysProducerError() {
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3).map(i -> {
            if (i == 2) {
                throw new AssertionError("boom");
            }

            return i;
        });

        // 2026-11-29 alignment with Stream: the producer's Error reaches the caller as that Error (r168: wrapped in a
        // RuntimeException).
        final AssertionError thrown = assertThrows(AssertionError.class, () -> seq.buffered(1).toList());
        assertEquals("boom", thrown.getMessage());
    }

    @Test
    public void testBufferedRestoresCheckedException() {
        // regression: a checked exception from the source was rethrown by the buffered consumer as a
        // RuntimeException wrapper, breaking the declared "throws E" contract of the pipeline
        final Seq<Integer, IOException> seq = Seq.<Integer, IOException> of(1, 2, 3).map(i -> {
            if (i == 2) {
                throw new IOException("boom");
            }

            return i;
        });

        assertThrows(IOException.class, () -> seq.buffered().toList());
    }

    // callAsync

    @Test
    public void testcallAsync() throws Exception {
        ContinuableFuture<List<Integer>> future = Seq.of(1, 2, 3).callAsync(seq -> seq.toList());
        List<Integer> result = future.get();
        assertEquals(Arrays.asList(1, 2, 3), result);
    }

    @Test
    public void testcallAsyncClosesSeqOnCompletionAndFailure() throws Exception {
        AtomicInteger closeCount = new AtomicInteger();

        assertEquals("done", Seq.of(1).onClose(closeCount::incrementAndGet).callAsync(s -> "done").get());
        assertEquals(1, closeCount.get());

        ContinuableFuture<String> failed = Seq.of(1).onClose(closeCount::incrementAndGet).callAsync(s -> {
            throw new IllegalStateException("boom");
        });

        assertThrows(Exception.class, failed::get);
        assertEquals(2, closeCount.get());

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            assertEquals("done", Seq.of(1).onClose(closeCount::incrementAndGet).callAsync(s -> "done", executor).get());
            assertEquals(3, closeCount.get());

            failed = Seq.of(1).onClose(closeCount::incrementAndGet).callAsync(s -> {
                throw new IllegalStateException("boom");
            }, executor);

            assertThrows(Exception.class, failed::get);
            assertEquals(4, closeCount.get());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    public void testcallAsyncWithExecutor() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            List<String> data = Arrays.asList("hello", "world");
            Seq<String, Exception> seq = Seq.of(data);

            ContinuableFuture<String> future = seq.callAsync(s -> s.join(" "), executor);

            String result = future.get();
            assertEquals("hello world", result);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    public void testcallAsyncWithNullAction() {
        Seq<String, RuntimeException> seq = Seq.of("test");

        assertThrows(IllegalArgumentException.class, () -> seq.callAsync(null));
    }

    @Test
    public void testClose() throws Exception {
        AtomicInteger closed = new AtomicInteger();
        Seq.of(1, 2, 3).onClose(closed::incrementAndGet).toList();
        assertEquals(1, closed.get());
        Seq<Integer, Exception> seq = Seq.of(1).onClose(closed::incrementAndGet);
        seq.close();
        seq.close();
        assertEquals(2, closed.get());
    }

    @Test
    public void testCountSumAverageReduceCollect() throws Exception {
        assertEquals(3, Seq.of(1, 2, 3).count());
        assertEquals(0, Seq.empty().count());
        assertEquals(6L, Seq.of(1, 2, 3).sumInt(Integer::intValue));
        assertEquals(6L, Seq.of(1, 2, 3).sumLong(Integer::longValue));
        assertEquals(6.0, Seq.of(1, 2, 3).sumDouble(Integer::doubleValue));
        assertEquals(2.0, Seq.of(1, 2, 3).averageInt(Integer::intValue).orElseThrow());
        assertEquals(2.0, Seq.of(1, 2, 3).averageLong(Integer::longValue).orElseThrow());
        assertEquals(2.0, Seq.of(1, 2, 3).averageDouble(Integer::doubleValue).orElseThrow());
        assertTrue(Seq.<Integer, Exception> empty().averageInt(Integer::intValue).isEmpty());
        assertEquals(Nullable.of(6), Seq.of(1, 2, 3).reduce(Integer::sum));
        assertEquals(Integer.valueOf(6), Seq.of(1, 2, 3).reduce(0, Integer::sum));
        assertEquals(Integer.valueOf(42), Seq.<Integer, Exception> empty().reduce(42, Integer::sum));
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).collect(ArrayList::new, ArrayList::add));
        assertEquals(new HashSet<>(Arrays.asList(1, 2, 3)), Seq.of(1, 2, 3).collect(Collectors.toSet()));
        assertEquals(3, Seq.of(1, 2, 3).collectThenApply(Collectors.toList(), List::size).intValue());
        AtomicInteger size = new AtomicInteger();
        Seq.of(1, 2, 3).collectThenAccept(Collectors.toList(), list -> size.set(list.size()));
        assertEquals(3, size.get());
    }

    @Test
    public void testRepeatIteratorOptimizedCountAndExhaustion() throws Exception {
        final Throwables.Iterator<String, RuntimeException> iter = Seq.<String, RuntimeException> repeat("x", Long.MAX_VALUE).iteratorEx();

        iter.advance(Long.MAX_VALUE - 2);
        assertEquals("x", iter.next());
        assertEquals(1L, iter.count());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    // debounce

    @Test
    public void callbacksCannotReadAnIncompleteDebounceOrDelimiterDecision() {
        for (final boolean debounce : List.of(false, true)) {
            final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> cursor = new AtomicReference<>();
            final AtomicInteger visits = new AtomicInteger();
            final var source = Seq.<Integer, RuntimeException> of(1, 2, 3).onEach(n -> {
                visits.incrementAndGet();
                assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                assertThrows(IllegalStateException.class, cursor.get()::next);
            });
            try (var result = debounce ? source.debounce(Duration.ofMillis(Long.MAX_VALUE)) : source.intersperse(0)) {
                cursor.set(result.iteratorEx());
                assertEquals(debounce ? List.of(3) : List.of(1, 0, 2, 0, 3), result.toList());
                assertEquals(3, visits.get());
            }
        }
    }

    @Test
    public void aFailedProbeLeavesThePendingValueOrDelimiterAvailableForRetry() throws Exception {
        for (final boolean debounce : List.of(false, true)) {
            final IOException failure = new IOException("probe");
            final var source = Seq.of(new Throwables.Iterator<Integer, IOException>() {
                int index;
                boolean failed;

                @Override
                public boolean hasNext() throws IOException {
                    if (index == 1 && !failed) {
                        failed = true;
                        throw failure;
                    }
                    return index < (debounce ? 1 : 2);
                }

                @Override
                public Integer next() {
                    index++;
                    return index == 1 ? null : 2;
                }
            });
            try (var values = debounce ? source.debounce(Duration.ofMillis(Long.MAX_VALUE)) : source.intersperse(0)) {
                final var it = values.iteratorEx();
                if (!debounce) {
                    assertNull(it.next());
                }
                assertSame(failure, assertThrows(IOException.class, it::hasNext));
                assertEquals(debounce ? Collections.singletonList(null) : List.of(0, 2), it.toList());
                assertFalse(it.hasNext());
            }
        }
    }

    @Test
    public void closingAnIncompleteBurstOrDelimiterReleasesTheSourceAndPendingData() {
        for (final boolean debounce : List.of(false, true)) {
            final Object value = new Object();
            final AtomicInteger closed = new AtomicInteger();
            final var source = Seq.<Object, RuntimeException> of(value, new Object()).onClose(closed::incrementAndGet);
            final var values = debounce ? source.debounce(Duration.ofMillis(Long.MAX_VALUE)) : source.intersperse(value);
            final var it = values.iteratorEx();
            if (debounce) {
                assertTrue(it.hasNext());
            } else {
                assertSame(value, it.next());
            }
            values.close();
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(1, closed.get());
        }
    }

    @Test
    public void aTailSeekCarriesPendingDelimitersAcrossLongBoundaries() {
        final int depth = 258;
        Seq<Integer, RuntimeException> stream = Seq.of(1, 2, 3);
        for (int i = 1; i <= depth; i++) {
            stream = stream.intersperse(-i);
        }

        try (Seq<Integer, RuntimeException> result = stream) {
            final var cursor = result.iteratorEx();
            assertEquals(1, cursor.next());
            cursor.advance(Long.MAX_VALUE);
            assertEquals(List.of(2 - depth, -depth, 1 - depth, -depth, 3), result.takeLast(5).toList());
        }
    }

    @Test
    public void hugeInterspersedRunsPreserveTheRawCursorAndCheckOnlyTheFinalCount() {
        final long max = Long.MAX_VALUE;
        final var source = Seq.<Integer, RuntimeException> repeat(7, max);
        final var raw = source.iteratorEx();
        try (var values = source.intersperse(3)) {
            final var it = values.iteratorEx();
            assertTrue(it.supportsFailureAtomicAdvance());
            assertThrows(ArithmeticException.class, it::count);
            assertThrows(IllegalStateException.class, it::toList);
            assertThrows(IllegalStateException.class, it::toArray);
            assertEquals(max, raw.remainingForCount());
            it.advance(max);
            assertEquals(max / 2, raw.remainingForCount());
            assertEquals(3, it.next());
            assertEquals(7, it.next());
            assertEquals(max - 3, it.count());
            assertFalse(raw.hasNext());
        }
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).intersperse(3).toCollection(ArrayList::new));
        assertThrows(IllegalStateException.class, () -> Seq.repeat(7, max).intersperse(3).limit(max).toArray(Integer[]::new));
        assertEquals(max, Seq.<Integer, RuntimeException> repeat(7, max).intersperse(3).step(2).count());
        assertEquals(max - 1, Seq.<Integer, RuntimeException> repeat(7, max).intersperse(3).skip(max).count());
    }

    @Test
    public void nestedDelimitersUseTheFinalCountAndPreserveRetainedCursors() {
        final long max = Long.MAX_VALUE;
        final var source = Seq.<Integer, RuntimeException> repeat(7, max);
        final var raw = source.iteratorEx();
        try (var values = source.intersperse(3).intersperse(2)) {
            final var it = values.iteratorEx();
            assertTrue(it.supportsFailureAtomicAdvance());
            assertThrows(ArithmeticException.class, it::count);
            assertThrows(IllegalStateException.class, it::toList);
            assertEquals(max, raw.remainingForCount());
            it.advance(max);
            assertEquals(max - (1L << 61), raw.remainingForCount());
            assertEquals(2, it.next());
            assertEquals(7, it.next());
        }
        assertThrows(ArithmeticException.class, () -> Seq.repeat(7, max).intersperse(3).intersperse(2).step(3).count());
        assertEquals(max, Seq.<Integer, RuntimeException> repeat(7, max).intersperse(3).intersperse(2).step(4).count());
        assertEquals(max / 3, Seq.<Integer, RuntimeException> repeat(7, max).intersperse(3).intersperse(2).step(3).skip(max).count());

        final AtomicInteger calls = new AtomicInteger();
        final var deferred = Seq.<Integer, RuntimeException> defer(() -> Seq.<Integer, RuntimeException> repeat(7, max).onFirst(v -> calls.incrementAndGet()));
        assertEquals(max, deferred.intersperse(3).step(2).count());
        assertEquals(1, calls.get());

        final var stepped = Seq.<RuntimeException> range(0, 15);
        final var base = stepped.iteratorEx();
        try (var values = stepped.step(4).intersperse(8).intersperse(9)) {
            final var it = values.iteratorEx();
            it.advance(2); // 0 then 9, whose probe must move over 1, 2 and 3
            assertEquals(11, base.remainingForCount());
            assertEquals(8, it.next());
            assertEquals(10, it.count());
            assertFalse(base.hasNext());
        }
    }

    @Test
    public void adjacentDelimiterStagesCanExceedTheLongDomainEvenOnTwoInputs() {
        final long max = Long.MAX_VALUE;
        final var source = Seq.<Integer, RuntimeException> of(1, 2);
        final var raw = source.iteratorEx();
        try (var values = separators(source, 63)) {
            final var it = values.iteratorEx();
            assertThrows(ArithmeticException.class, it::count);
            assertEquals(2, raw.remainingForCount());
            it.advance(max);
            assertEquals(1, raw.remainingForCount());
            assertEquals(63, it.next());
            assertEquals(2, it.next());
            assertFalse(raw.hasNext());
        }
        for (final List<Integer> list : List.of(List.of(1, 2), Arrays.asList(1, 2), new ArrayList<>(List.of(1, 2)))) {
            assertEquals(max / 2 + 2, separators(Seq.of(list), 63).step(2).count());
            try (var values = separators(Seq.of(list), 63)) {
                final var it = values.iteratorEx();
                it.advance(max);
                assertEquals(List.of(63, 2), it.toList());
            }
        }
        final List<Integer> changed = new ArrayList<>(List.of(1, 2));
        try (var values = separators(Seq.of(changed), 63)) {
            changed.add(3);
            assertThrows(java.util.ConcurrentModificationException.class, values::count);
        }
        try (var values = separators(Seq.of(1, 2), 10_000)) {
            final var it = values.iteratorEx();
            assertThrows(ArithmeticException.class, it::count);
            assertEquals(1, it.next());
            it.advance(max - 1);
            assertEquals(10_000, it.next());
            assertEquals(10_000 - 63, it.next());
        }
    }

    @Test
    public void deepDelimitersProbeReorderedSourcesBeforeCheckingTheCount() {
        final var source = Seq.<RuntimeException> range(1, 3).reversed();
        final var input = source.iteratorEx();
        try (var values = separators(source, 10_000)) {
            final var cursor = values.iteratorEx();
            assertThrows(ArithmeticException.class, cursor::count);
            assertEquals(2, input.remainingForCount()); // overflow leaves the ordered cursor available
            assertEquals(2, cursor.next());
            cursor.advance(Long.MAX_VALUE - 1);
            assertEquals(10_000, cursor.next());
            assertEquals(10_000 - 63, cursor.next());
            assertEquals(1, input.next());
            assertFalse(cursor.hasNext());
        }

        try (var values = separators(Seq.of(new ArrayList<>(List.of(7, 8))), 10_000)) {
            final var cursor = values.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(7, cursor.next());
            assertEquals(10_000, cursor.next());
            assertEquals(9_999, cursor.next());
        }
    }

    @Test
    public void deepDelimitersKeepProbeCountsAndRetryAnInterruptedSelection() {
        final AtomicInteger probes = new AtomicInteger();
        final RuntimeException failure = new RuntimeException("probe");
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> outer = new AtomicReference<>();
        final var source = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
            private int position;

            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 4) {
                    assertThrows(IllegalStateException.class, outer.get()::hasNext);
                    throw failure;
                }
                return position < 2;
            }

            @Override
            public Integer next() {
                return position++ == 0 ? null : 2;
            }
        });
        try (var values = separators(source, 10_000)) {
            final var cursor = values.iteratorEx();
            outer.set(cursor);
            assertSame(failure, assertThrows(RuntimeException.class, cursor::next));
            assertNull(cursor.next());
            assertEquals(10_004, probes.get());
            assertEquals(10_000, cursor.next());
            assertEquals(9_999, cursor.next());
            assertEquals(10_007, probes.get());
        }
    }

    @Test
    public void deepDelimiterCloseStopsAnIncompleteProbeButAllowsAnInFlightValue() {
        for (final boolean onProbe : List.of(true, false)) {
            final AtomicInteger pulls = new AtomicInteger();
            final AtomicReference<Seq<Integer, RuntimeException>> middle = new AtomicReference<>();
            final var source = Seq.of(new Throwables.Iterator<Integer, RuntimeException>() {
                @Override
                public boolean hasNext() {
                    if (onProbe) {
                        middle.get().close();
                    }
                    return true;
                }

                @Override
                public Integer next() {
                    middle.get().close();
                    return pulls.incrementAndGet();
                }
            });
            middle.set(separators(source, 5_000));
            try (var values = separators(middle.get(), 5_000)) {
                final var cursor = values.iteratorEx();
                if (onProbe) {
                    assertFalse(cursor.hasNext());
                    assertEquals(0, pulls.get());
                } else {
                    assertEquals(1, cursor.next());
                }
                assertFalse(cursor.hasNext());
                assertThrows(NoSuchElementException.class, cursor::next);
            }
        }
    }

    @Test
    public void nestedSeparatorsRejectAReadThroughAnActiveInnerAlias() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> outer = new AtomicReference<>();
        final var source = Seq.<RuntimeException> range(0, 3).onFirst(value -> assertThrows(IllegalStateException.class, outer.get()::count));
        final var first = source.intersperse(4);
        final var inner = first.iteratorEx();
        try (var values = first.intersperse(5)) {
            outer.set(values.iteratorEx());
            assertEquals(0, inner.next());
            assertEquals(List.of(4, 5, 1, 5, 4, 5, 2), outer.get().toList());
        }
    }

    private static Seq<Integer, RuntimeException> separators(Seq<Integer, RuntimeException> values, final int depth) {
        for (int i = 1; i <= depth; i++) {
            values = values.intersperse(i);
        }
        return values;
    }

    @Test
    public void testDebounce_coldStreamEmitsOnlyLastElement() throws Exception {
        assertEquals(CommonUtil.asList(5), Seq.of(1, 2, 3, 4, 5).debounce(Duration.ofSeconds(1)).toList());
    }

    @Test
    public void testDebounce_emptyEmitsNothing() throws Exception {
        assertTrue(Seq.<Integer, RuntimeException> empty().debounce(Duration.ofSeconds(1)).toList().isEmpty());
    }

    @Test
    public void testDebounce_invalidDurationThrows() {
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).debounce((Duration) null).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).debounce(Duration.ofMillis(0)).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).debounce(Duration.ofMillis(-100)).toList());
    }

    @Test
    public void testDebounce_singleElementSurvives() throws Exception {
        assertEquals(CommonUtil.asList(42), Seq.of(42).debounce(Duration.ofSeconds(1)).toList());
    }

    @Test
    public void testDebounce_slowSourceAllSurviveWhenGapAtLeastDuration() throws Exception {
        assertEquals(CommonUtil.asList(1, 2, 3), Seq.of(1, 2, 3).delay(Duration.ofMillis(60)).debounce(Duration.ofMillis(20)).toList());
    }

    // defer

    @Test
    public void testDefer_rejectsNullSupplier() {
        assertThrows(IllegalArgumentException.class, () -> Seq.defer(null));
    }

    @Test
    public void testDefer_supplierNotInvokedWhenClosedWithoutTraversal() {
        final AtomicInteger calls = new AtomicInteger();

        final Seq<Integer, Exception> seq = Seq.defer(() -> {
            calls.incrementAndGet();
            return Seq.of(1, 2, 3);
        });
        seq.close();

        assertEquals(0, calls.get());
    }

    @Test
    public void testDefer_untraversedCloseDoesNotCreateTheSuppliedSequence() {
        final MutableBoolean closed = MutableBoolean.of(false);

        final Seq<Integer, Exception> seq = Seq.defer(() -> Seq.<Integer, Exception> of(1, 2).onClose(closed::setTrue));
        seq.close();

        assertFalse(closed.value(), "the supplied sequence was never created, so there is nothing to close");
    }

    @Test
    public void testDefer_closesTheSuppliedSequence() throws Exception {
        final MutableBoolean closed = MutableBoolean.of(false);

        Seq.<Integer, Exception> defer(() -> Seq.<Integer, Exception> of(1, 2).onClose(closed::setTrue)).toList();

        assertTrue(closed.value());
    }

    @Test
    public void testDefer_nullResultIsTreatedAsEmpty() throws Exception {
        assertEquals(CommonUtil.emptyList(), Seq.<Integer, Exception> defer(() -> null).toList());
    }

    @Test
    public void testDefer_supplierInvokedExactlyOnceWhenTraversed() throws Exception {
        final AtomicInteger calls = new AtomicInteger();

        final List<Integer> result = Seq.<Integer, Exception> defer(() -> {
            calls.incrementAndGet();
            return Seq.of(1, 2, 3);
        }).toList();

        assertEquals(CommonUtil.asList(1, 2, 3), result);
        assertEquals(1, calls.get());
    }

    @Test
    public void testDefer_supplierThatRefusesASecondCallStillWorks() throws Exception {
        final AtomicInteger calls = new AtomicInteger();

        final List<Integer> result = Seq.<Integer, Exception> defer(() -> {
            if (calls.incrementAndGet() > 1) {
                throw new IllegalStateException("supplier must only be called once");
            }
            return Seq.of(1, 2, 3);
        }).toList();

        assertEquals(CommonUtil.asList(1, 2, 3), result);
    }

    @Test
    public void testDelay() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).delay(Duration.ofMillis(0)).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).delay((Duration) null));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).delay(Duration.ofMillis(-1)));
    }

    @Test
    public void testDifferenceWithMapper_appliesMapperToEveryElement() throws Exception {
        final AtomicInteger differenceCalls = new AtomicInteger();
        final List<Integer> difference = Seq.of(1, 2, 3, 4, 5).difference(x -> {
            differenceCalls.incrementAndGet();
            return x;
        }, CommonUtil.asList(1)).toList();

        final AtomicInteger intersectionCalls = new AtomicInteger();
        Seq.of(1, 2, 3, 4, 5).intersection(x -> {
            intersectionCalls.incrementAndGet();
            return x;
        }, CommonUtil.asList(1)).toList();

        assertEquals(CommonUtil.asList(2, 3, 4, 5), difference);
        assertEquals(5, differenceCalls.get());
        assertEquals(intersectionCalls.get(), differenceCalls.get());
    }

    @Test
    public void testDifferenceWithMapper_multisetSemanticsUnchanged() throws Exception {
        assertEquals(CommonUtil.asList("Alice30", "Bob35"),
                Seq.of("Alice25", "Alice30", "Bob35").difference(s -> s.substring(0, s.length() - 2), CommonUtil.asList("Alice", "Charlie")).toList());
        assertEquals(CommonUtil.asList(1, 2), Seq.of(1, 2).difference(x -> x, CommonUtil.<Integer> emptyList()).toList());
    }

    @Test
    public void testDistinct_staysLazyAndShortCircuits() throws Exception {
        // distinct() only retains the keys seen so far - it must not have to drain the source first.
        final AtomicInteger pulls = new AtomicInteger();
        assertEquals(Nullable.of(1), Seq.<Integer, Exception> of(1, 2, 3, 4, 5).onEach(x -> pulls.incrementAndGet()).distinct().first());
        assertEquals(1, pulls.get());

        pulls.set(0);
        assertEquals(Nullable.of(1), Seq.<Integer, Exception> of(1, 2, 3, 4, 5).onEach(x -> pulls.incrementAndGet()).distinctBy(x -> x).first());
        assertEquals(1, pulls.get());
    }

    @Test
    public void testDownstreamCollectorOperationsStillWork() throws Exception {
        assertEquals(CommonUtil.asList("1=1", "2=1"), Seq.of(1, 2).groupBy(x -> x, Collectors.countingToInt()).map(String::valueOf).toList());
        assertEquals(CommonUtil.asList("false=[1]", "true=[2, 3]"), Seq.of(1, 2, 3).partitionBy(x -> x > 1).map(String::valueOf).toList());
        assertEquals(2, Seq.of(1, 2).groupTo(x -> x, Collectors.countingToInt()).size());
    }

    @Test
    public void testHasMatchCountBetween_argumentValidationOrder() {
        final IllegalArgumentException negativeAtMost = assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2).hasMatchCountBetween(0, -1, x -> true));
        assertTrue(negativeAtMost.getMessage().contains("atMost"), negativeAtMost.getMessage());

        final IllegalArgumentException inverted = assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2).hasMatchCountBetween(3, 1, x -> true));
        assertTrue(inverted.getMessage().contains("must be <="), inverted.getMessage());

        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2).hasMatchCountBetween(-1, 1, x -> true));
    }

    @Test
    public void testHasMatchCountBetween_stillMatches() throws Exception {
        assertTrue(Seq.of(1, 2, 3).hasMatchCountBetween(1, 2, x -> x > 1));
        assertTrue(Seq.of(1, 2, 3).hasMatchCountBetween(0, 0, x -> x > 9));
        assertFalse(Seq.of(1, 2, 3).hasMatchCountBetween(3, 3, x -> x > 1));
    }

    @Test
    public void testIndexed() throws Exception {
        List<Indexed<String>> indexed = Seq.of("a", "b").indexed().toList();
        assertEquals(Indexed.of("a", 0L), indexed.get(0));
        assertEquals(Indexed.of("b", 1L), indexed.get(1));
    }

    @Test
    public void testIntersperse() throws Exception {
        assertEquals(Arrays.asList(1, 0, 2, 0, 3), Seq.of(1, 2, 3).intersperse(0).toList());
        assertTrue(Seq.<Integer, Exception> empty().intersperse(0).toList().isEmpty());
        assertEquals(Collections.singletonList(1), Seq.of(1).intersperse(0).toList());
    }

    @Test
    public void testJoinCastStreamSps() throws Exception {
        assertEquals("1, 2, 3", Seq.of(1, 2, 3).join(", "));
        assertEquals("[1, 2, 3]", Seq.of(1, 2, 3).join(", ", "[", "]"));
        Joiner joiner = Joiner.with(", ", "[", "]");
        Seq.of("a", "b", "c").joinTo(joiner);
        assertEquals("[a, b, c]", joiner.toString());
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        System.setOut(new PrintStream(baos));
        try {
            Seq.of(1, "hello", 3.0).println();
            assertEquals("[1, hello, 3.0]" + IOUtil.LINE_SEPARATOR, baos.toString());
        } finally {
            System.setOut(originalOut);
        }
        assertEquals(Arrays.asList(1, 2, 3), Seq.<Number, RuntimeException> of(Arrays.asList(1, 2, 3)).cast().toList());
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).stream().toList());
        assertEquals(new HashSet<>(Arrays.asList(2, 4, 6)), new HashSet<>(Seq.of(1, 2, 3).sps(s -> s.map(x -> x * 2)).toList()));
        // 2026-11-29 alignment with Stream: 0 means the default thread count (r168: IllegalArgumentException).
        assertEquals(Arrays.asList(1), Seq.of(1).sps(0, s -> s).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).sps(-1, s -> s));
    }

    @Test
    public void testKthLargestAndPercentiles() throws Exception {
        assertEquals(Nullable.of(4), Seq.of(1, 5, 3, 4, 2).kthLargest(2, Comparator.naturalOrder()));
        assertTrue(Seq.of(1, 2).kthLargest(5, Comparator.naturalOrder()).isEmpty());
        assertTrue(Seq.<Integer, Exception> empty().kthLargest(1, Comparator.naturalOrder()).isEmpty());
        assertTrue(Seq.of(1, 2, 3, 4, 5).percentiles().isPresent());
        assertTrue(Seq.<Integer, Exception> empty().percentiles().isEmpty());
    }

    // listFiles

    @Test
    public void recursiveListingRetriesDirectoryAndEntryFailuresWithoutChangingOrder() throws Exception {
        final AtomicReference<Throwables.Iterator<File, IOException>> cursor = new AtomicReference<>();
        final AtomicInteger listings = new AtomicInteger();
        final AtomicInteger inspections = new AtomicInteger();
        final IllegalStateException unavailable = new IllegalStateException("temporary");
        final File leaf = tempDir.resolve("leaf").toFile();
        final File sibling = tempDir.resolve("sibling").toFile();
        final File directory = new File(tempDir.toFile(), "nested") {
            @Override
            public boolean isDirectory() {
                if (inspections.incrementAndGet() == 1) {
                    throw unavailable;
                }
                assertThrows(IllegalStateException.class, cursor.get()::next);
                return true;
            }

            @Override
            public File[] listFiles() {
                return new File[] { leaf };
            }
        };
        final File root = new File(tempDir.toString()) {
            @Override
            public File[] listFiles() {
                if (listings.incrementAndGet() == 1) {
                    throw unavailable;
                }
                assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                return new File[] { directory, sibling };
            }
        };

        try (var sequence = Seq.listFiles(root, true)) {
            final var input = sequence.iteratorEx();
            cursor.set(input);
            assertSame(unavailable, assertThrows(IllegalStateException.class, input::hasNext));
            assertSame(unavailable, assertThrows(IllegalStateException.class, input::next));
            assertEquals(List.of(directory, sibling, leaf), input.toList());
            assertFalse(input.hasNext());
        }
        assertEquals(2, listings.get());
        assertEquals(2, inspections.get());
    }

    @Test
    public void earlyCloseReleasesTheListingWithoutVisitingAnotherEntry() throws Exception {
        final AtomicInteger listings = new AtomicInteger();
        final File first = tempDir.resolve("first").toFile();
        final File root = new File(tempDir.toString()) {
            @Override
            public File[] listFiles() {
                listings.incrementAndGet();
                return new File[] { first, new File(tempDir.toFile(), "last") };
            }
        };
        Seq.listFiles(root, true).close();
        assertEquals(0, listings.get());
        final var sequence = Seq.listFiles(root, true);
        final var cursor = sequence.iteratorEx();
        assertEquals(first, cursor.next());
        sequence.close();
        assertFalse(cursor.hasNext());
        assertThrows(NoSuchElementException.class, cursor::next);
        assertEquals(1, listings.get());
    }

    @Test
    public void closingDuringDirectoryAccessPreventsALateListing() {
        final AtomicReference<InternalUtil.DirectoryIterator> owner = new AtomicReference<>();
        final File root = new File(tempDir.toString()) {
            @Override
            public File[] listFiles() {
                owner.get().close();
                return new File[] { tempDir.resolve("late").toFile() };
            }
        };
        try (var directories = new InternalUtil.DirectoryIterator(root)) {
            owner.set(directories);
            assertFalse(directories.hasNext());
            assertThrows(NoSuchElementException.class, directories::next);
        }
    }

    @Test
    public void testListFiles_nonRecursiveAndRecursiveStillList() throws Exception {
        final Path root = tempDir.resolve("listfiles-plain");
        final Path sub = root.resolve("sub");
        Files.createDirectories(sub);
        Files.write(root.resolve("a.txt"), CommonUtil.asList("a"));
        Files.write(sub.resolve("b.txt"), CommonUtil.asList("b"));

        assertEquals(CommonUtil.asSet("a.txt", "sub"), CommonUtil.newHashSet(Seq.listFiles(root.toFile()).map(File::getName).toList()));
        assertEquals(CommonUtil.asSet("a.txt", "sub", "b.txt"), CommonUtil.newHashSet(Seq.listFiles(root.toFile(), true).map(File::getName).toList()));
        assertEquals(0, Seq.listFiles(root.resolve("missing").toFile(), true).count());
    }

    @Test
    public void testListFiles_recursiveDoesNotFollowDirectorySymlinks() throws Exception {
        final Path root = tempDir.resolve("symlink-root");
        final Path child = root.resolve("child");
        Files.createDirectories(child);
        Files.write(child.resolve("leaf.txt"), CommonUtil.asList("x"));

        try {
            // A link that points back at its own ancestor: following it would loop forever.
            Files.createSymbolicLink(child.resolve("loop"), root);
        } catch (final UnsupportedOperationException | IOException | SecurityException e) {
            // Creating symlinks needs a privilege that may be unavailable (typically on Windows).
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "symbolic links are not available here: " + e);
        }

        final List<String> names = Seq.listFiles(root.toFile(), true).map(File::getName).toList();

        // The link itself is reported, but the traversal terminates instead of descending through it.
        assertTrue(names.contains("child"));
        assertTrue(names.contains("leaf.txt"));
        assertTrue(names.contains("loop"));
        assertEquals(3, names.size(), "unexpected entries: " + names);
    }

    @Test
    public void testListFiles_rejectsNullParentPathWithIAE() {
        assertThrows(IllegalArgumentException.class, () -> Seq.listFiles(null));
        assertThrows(IllegalArgumentException.class, () -> Seq.listFiles(null, true));
        assertThrows(IllegalArgumentException.class, () -> Seq.listFiles(null, false));
    }

    @Test
    public void testMatchAndFind() throws Exception {
        assertTrue(Seq.of(1, 2, 3).anyMatch(x -> x == 2));
        assertFalse(Seq.of(1, 2, 3).anyMatch(x -> x == 9));
        assertTrue(Seq.of(2, 4, 6).allMatch(x -> x % 2 == 0));
        assertTrue(Seq.of(1, 3, 5).noneMatch(x -> x % 2 == 0));
        assertEquals(Nullable.of(2), Seq.of(1, 2, 3).findFirst(x -> x > 1));
        assertEquals(Nullable.of(2), Seq.of(1, 2, 3).findAny(x -> x > 1));
        assertEquals(Nullable.of(3), Seq.of(1, 2, 3).findLast(x -> x > 1));
        assertTrue(Seq.of(1, 2, 3).findFirst(x -> x > 9).isEmpty());
        assertEquals(Nullable.of(1), Seq.of(1, 2, 3).first());
        assertEquals(Nullable.of(1), Seq.of(1, 2, 3).findFirst());
        assertEquals(Nullable.of(1), Seq.of(1, 2, 3).findAny());
        assertEquals(Nullable.of(2), Seq.of(1, 2, 3).elementAt(1));
        assertTrue(Seq.of(1, 2, 3).elementAt(9).isEmpty());
        assertEquals(Nullable.of(1), Seq.of(1).onlyOne());
        assertTrue(Seq.<Integer, Exception> empty().onlyOne().isEmpty());
        assertThrows(TooManyElementsException.class, () -> Seq.of(1, 2).onlyOne());
    }

    @Test
    public void testMaterializingIntermediatesStillProduceTheRightElements() throws Exception {
        assertEquals(CommonUtil.asList(4, 5), Seq.of(1, 2, 3, 4, 5).takeLast(2).toList());
        assertEquals(CommonUtil.asList(4, 5), Seq.of(1, 2, 3, 4, 5).last(2).toList());
        assertEquals(CommonUtil.asList(1, 2, 3), Seq.of(1, 2, 3, 4, 5).skipLast(2).toList());
        assertEquals(CommonUtil.asSet(3, 4, 5), CommonUtil.newHashSet(Seq.of(5, 1, 4, 2, 3).top(3).toList()));
        assertEquals(CommonUtil.asSet(4, 5), CommonUtil.newHashSet(Seq.of(5, 1, 4, 2, 3).top(2, Comparators.naturalOrder()).toList()));
    }

    @Test
    public void testMinMax() throws Exception {
        assertEquals(Nullable.of(1), Seq.of(3, 1, 2).min(Comparator.naturalOrder()));
        assertEquals(Nullable.of(3), Seq.of(3, 1, 2).max(Comparator.naturalOrder()));
        assertEquals(Nullable.of(3), Seq.of(3, 1, 2).min(Comparator.reverseOrder()));
        assertEquals(Nullable.of(1), Seq.of(3, 1, 2).max(Comparator.reverseOrder()));
        assertTrue(Seq.<Integer, Exception> empty().min(Comparator.naturalOrder()).isEmpty());
        assertTrue(Seq.<Integer, Exception> empty().max(Comparator.naturalOrder()).isEmpty());
        assertEquals(Nullable.of("a"), Seq.of("bb", "a", "ccc").minBy(String::length));
        assertEquals(Nullable.of("ccc"), Seq.of("bb", "a", "ccc").maxBy(String::length));
        assertEquals(Nullable.of(1), Seq.of(3, 1, 2).sorted().min(Comparator.naturalOrder()));
        assertEquals(Nullable.of(3), Seq.of(3, 1, 2).sorted().max(Comparator.naturalOrder()));
    }

    @Test
    public void testMinMax_nullExtremeIsAPresentNull() throws Exception {
        // A null winner is a PRESENT Nullable holding null; empty is reserved for "no element" (Seq rule, 2026-09-20).
        assertTrue(Seq.of((Integer) null, 1, 2).min(Comparators.nullsFirst()).isNull());
        assertTrue(Seq.of((Integer) null, 1, 2).max(Comparators.nullsLast()).isNull());
        assertTrue(Seq.of((Integer) null, (Integer) null).minBy(x -> (Comparable) x).isNull());
        assertTrue(Seq.of((Integer) null, (Integer) null).maxBy(x -> (Comparable) x).isNull());
    }

    @Test
    public void testMinByMaxBy_nullsAreOrderedOutOfTheWay() throws Exception {
        assertEquals(Nullable.of(1), Seq.of((Integer) null, 1, 2).minBy(x -> (Comparable) x));
        assertEquals(Nullable.of(2), Seq.of((Integer) null, 1, 2).maxBy(x -> (Comparable) x));
    }

    @Test
    public void testNullDownstreamCollectorClosesTheSequence() {
        final MutableBoolean closed = MutableBoolean.of(false);
        final Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(1, 2).onClose(closed::setTrue);

        assertThrows(IllegalArgumentException.class, () -> seq.groupBy(x -> x, (Collector<Integer, ?, Long>) null));
        assertTrue(closed.value());
    }

    @Test
    public void testNullDownstreamCollectorRejectedEagerly() {
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).groupBy(x -> x, (Collector<Integer, ?, Long>) null));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).groupBy(x -> x, (Collector<Integer, ?, Long>) null, Suppliers.ofMap()));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).groupBy(x -> x, x -> x, (Collector<Integer, ?, Long>) null));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).groupBy(x -> x, x -> x, (Collector<Integer, ?, Long>) null, Suppliers.ofMap()));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).partitionBy(x -> x > 1, (Collector<Integer, ?, Long>) null));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).groupTo(x -> x, (Collector<Integer, ?, Long>) null));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).groupTo(x -> x, (Collector<Integer, ?, Long>) null, Suppliers.ofMap()));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).groupTo(x -> x, x -> x, (Collector<Integer, ?, Long>) null));
    }

    // onlyOne

    @Test
    public void testOnlyOne_abbreviatesHugeElementsInTheMessage() {
        final String big = Strings.repeat("x", 5000);

        final TooManyElementsException ex = assertThrows(TooManyElementsException.class, () -> Seq.of(big, big + "y").onlyOne());
        assertTrue(ex.getMessage().length() < 400, "message length was " + ex.getMessage().length());
    }

    @Test
    public void testOnlyOne_handlesANullSecondElement() {
        final TooManyElementsException ex = assertThrows(TooManyElementsException.class, () -> Seq.of("a", (String) null).onlyOne());
        assertEquals("There are at least two elements: a, null", ex.getMessage());
    }

    @Test
    public void testOnlyOne_shortMessageIsUnchanged() throws Exception {
        final TooManyElementsException ex = assertThrows(TooManyElementsException.class, () -> Seq.of("a", "b").onlyOne());
        assertEquals("There are at least two elements: a, b", ex.getMessage());

        assertEquals(Nullable.of("a"), Seq.of("a").onlyOne());
        assertEquals(Nullable.empty(), Seq.<String, Exception> empty().onlyOne());
    }

    @Test
    public void testPartitionTo() throws Exception {
        Map<Boolean, List<Integer>> parts = Seq.of(1, 2, 3, 4).partitionTo(x -> x % 2 == 0);
        assertEquals(Arrays.asList(2, 4), parts.get(true));
        assertEquals(Arrays.asList(1, 3), parts.get(false));
    }

    @Test
    public void testPrependAppendOptional_rejectNullWithIAE() {
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2).prepend((Optional<Integer>) null));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2).append((Optional<Integer>) null));
    }

    @Test
    public void testPrependAppendOptional_stillWork() throws Exception {
        assertEquals(CommonUtil.asList(0, 1, 2), Seq.of(1, 2).prepend(Optional.of(0)).toList());
        assertEquals(CommonUtil.asList(1, 2, 3), Seq.of(1, 2).append(Optional.of(3)).toList());
        assertEquals(CommonUtil.asList(1, 2), Seq.of(1, 2).prepend(Optional.<Integer> empty()).toList());
        assertEquals(CommonUtil.asList(1, 2), Seq.of(1, 2).append(Optional.<Integer> empty()).toList());
    }

    @Test
    public void testPrintln_closesTheSequence() throws Exception {
        final Seq<Integer, Exception> seq = Seq.of(1, 2, 3);
        seq.println();

        assertThrows(IllegalStateException.class, seq::toList);
    }

    @Test
    public void testPrintln_runsTheCloseHandlers() throws Exception {
        final MutableBoolean closed = MutableBoolean.of(false);
        Seq.<Integer, Exception> of(1, 2).onClose(closed::setTrue).println();

        assertTrue(closed.value());
    }

    @Test
    public void testRateLimited() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3), Seq.of(1, 2, 3).rateLimited(1000).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).rateLimited(0.0));
    }

    @Test
    public void testRateLimitedNaNClosesSequenceOnValidationFailure() {
        final AtomicBoolean closed = new AtomicBoolean(false);
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(() -> closed.set(true));

        assertThrows(IllegalArgumentException.class, () -> seq.rateLimited(Double.NaN));
        assertTrue(closed.get());
    }

    // runAsync

    @Test
    public void testrunAsync() throws Exception {
        AtomicInteger sum = new AtomicInteger(0);
        ContinuableFuture<Void> future = Seq.of(1, 2, 3).runAsync(seq -> seq.forEach(sum::addAndGet));
        future.get();
        assertEquals(6, sum.get());
    }

    @Test
    public void testrunAsyncClosesSeqOnCompletionAndFailure() throws Exception {
        AtomicInteger closeCount = new AtomicInteger();

        Seq.of(1).onClose(closeCount::incrementAndGet).runAsync(s -> {
        }).get();
        assertEquals(1, closeCount.get());

        ContinuableFuture<Void> failed = Seq.of(1).onClose(closeCount::incrementAndGet).runAsync(s -> {
            throw new IllegalStateException("boom");
        });

        assertThrows(Exception.class, failed::get);
        assertEquals(2, closeCount.get());

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Seq.of(1).onClose(closeCount::incrementAndGet).runAsync(s -> {
            }, executor).get();
            assertEquals(3, closeCount.get());

            failed = Seq.of(1).onClose(closeCount::incrementAndGet).runAsync(s -> {
                throw new IllegalStateException("boom");
            }, executor);

            assertThrows(Exception.class, failed::get);
            assertEquals(4, closeCount.get());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    public void testrunAsyncNullAction() throws Exception {
        Seq<String, Exception> seq = Seq.of(Arrays.asList("a", "b"));

        assertThrows(IllegalArgumentException.class, () -> seq.runAsync(null));
    }

    @Test
    public void testrunAsyncWithExecutor() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            List<Integer> data = Arrays.asList(1, 2, 3, 4, 5);
            AtomicInteger sum = new AtomicInteger(0);

            Seq<Integer, Exception> seq = Seq.of(data);

            ContinuableFuture<Void> future = seq.runAsync(s -> s.forEach(sum::addAndGet), executor);

            future.get();
            assertEquals(15, sum.get());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    public void testSorted_skipsRedundantResortForEquivalentComparators() throws Exception {
        // The redundant sort is still skipped, but the result is a derived sequence rather than the receiver:
        // every intermediate operation now returns a new instance linked back to its source.
        final Seq<Integer, Exception> naturalOrdered = Seq.of(3, 1, 2).sorted(Comparators.naturalOrder());
        assertNotSame(naturalOrdered, naturalOrdered.sorted());

        final Seq<Integer, Exception> defaultSorted = Seq.of(3, 1, 2).sorted();
        assertNotSame(defaultSorted, defaultSorted.sorted(Comparators.naturalOrder()));

        assertEquals(CommonUtil.asList(1, 2, 3), Seq.of(3, 1, 2).sorted().sorted().toList());
        assertEquals(CommonUtil.asList(3, 2, 1), Seq.of(3, 1, 2).sorted().reverseSorted().toList());
        // A genuinely different comparator must still re-sort.
        assertEquals(CommonUtil.asList("a", "b", "c"), Seq.of("c", "a", "b").sorted(Comparator.comparingInt(String::length)).sorted().toList());
        // The no-op keeps the `sorted` flag, so min(..)/max(..) still take their shortcut.
        assertEquals(Nullable.of(1), Seq.of(3, 1, 2).sorted().sorted().min(Comparators.<Integer> naturalOrder()));
        assertEquals(Nullable.of(3), Seq.of(3, 1, 2).sorted().sorted().max(Comparators.<Integer> naturalOrder()));
    }

    @Test
    public void steppedCyclesKeepAliasesAndPayTheFinalGapOnDemand() {
        final int period = 1_100_000;
        for (int mode = 0; mode < 3; mode++) {
            final var range = Seq.<RuntimeException> range(3_000, 3_000 + 4 * period);
            final var source = range.iteratorEx();
            final var values = switch (mode) {
                case 0 -> range.step(4);
                case 1 -> range.step(4).limit(period);
                default -> range.limit(4 * period - 2).step(4);
            };
            try (var cycle = values.cycled(2)) {
                final var cursor = cycle.iteratorEx();
                cursor.advance(2_048);
                assertEquals(2 * period - 2_048, cursor.remainingForCount());

                // An independent read moves the next selection by one without
                // changing the number of remaining steps or the outer quota.
                assertEquals(3_000 + 4 * 2_047 + 1, source.next());
                final Integer shifted = cursor.next();
                assertEquals(3_000 + 4 * 2_048 + 1, shifted);
                cursor.advance(period - 2_049);
                assertEquals(2, source.remainingForCount());
                assertTrue(cursor.hasNext());
                assertEquals(mode == 0 ? 0 : mode == 1 ? 2 : 1, source.remainingForCount());

                assertEquals(3_000, cursor.next());
                cursor.advance(2_047);
                assertSame(shifted, cursor.next());
                cursor.advance(period - 2_050);
                assertEquals(3_000 + 4 * (period - 1) + 1, cursor.next());
                assertFalse(cursor.hasNext());
            }
        }
    }

    @Test
    public void cyclicStepSelectionPreservesRotationsAndFirstCallbacks() {
        final int length = 5_500_000;
        final int period = length / 5;
        final AtomicInteger factories = new AtomicInteger();
        final AtomicInteger visits = new AtomicInteger();
        final var source = Seq.<Integer, RuntimeException> defer(() -> {
            factories.incrementAndGet();
            return Seq.<RuntimeException> range(0, length).rotated(8).onFirst(v -> visits.incrementAndGet());
        });
        try (var cycle = source.step(5).cycled()) {
            final var cursor = cycle.iteratorEx();
            assertFalse(cursor.supportsFailureAtomicAdvance());
            assertEquals(0, factories.get());
            cursor.advance(2_048);
            assertEquals(Long.MAX_VALUE, cursor.remainingForCount());
            cursor.advance(period - 2_049);
            assertEquals(List.of(length - 13, length - 8, length - 3, 2, 7), cycle.limit(5).toList());
        }
        assertEquals(1, factories.get());
        assertEquals(1, visits.get());
    }

    @Test
    public void wideSteppedCyclesCheckFinalBoundsBeforeAdvancing() {
        final long max = Long.MAX_VALUE;
        final Object value = new Object();
        final var source = Seq.<Object, RuntimeException> repeat(value, max);
        final var input = source.iteratorEx();
        try (var cycle = source.step(2).cycled(2)) {
            final var cursor = cycle.iteratorEx();
            assertTrue(cursor.supportsFailureAtomicAdvance());
            assertThrows(ArithmeticException.class, cursor::count);
            assertThrows(IllegalStateException.class, cursor::toArray);
            assertEquals(max, input.remainingForCount());
            assertSame(value, cursor.next());
            assertEquals(max, cursor.count());
            assertEquals(0, input.remainingForCount());
        }

        assertEquals(max, Seq.<Object, RuntimeException> repeat(value, max).step(2).cycled().skip(max).limit(max).count());
        assertEquals(max, Seq.<Object, RuntimeException> repeat(value, max).step(2).cycled(2).skip(1).count());
        assertEquals(max - 1, Seq.<Object, RuntimeException> repeat(value, max).step(2).skip(1).cycled(2).count());
        assertEquals(2, Seq.<Object, RuntimeException> repeat(value, max).step(2).cycled(max).splitAt(4).count());
        assertEquals(1L << 62, Seq.<Object, RuntimeException> repeat(value, max).step(2).limit(1L << 62).step(2).cycled(2).count());
    }

    @Test
    public void steppedReplayKeepsEachCustomReadDuringTheFirstPass() {
        final AtomicInteger visits = new AtomicInteger();
        final var source = Seq.<RuntimeException> range(0, 4_098).onEach(v -> visits.incrementAndGet());
        try (var cycle = source.step(2).cycled(2)) {
            assertEquals(List.of(4_096, 0, 2, 4, 6), cycle.skip(2_048).limit(5).toList());
        }
        assertEquals(4_098, visits.get());
    }

    @Test
    public void steppedCycleDrainsAnAliasedSuffixBeforeGeneratingTheArray() {
        final int length = 4_400_000;
        final var source = Seq.<RuntimeException> range(0, length);
        final var input = source.iteratorEx();
        try (var cycle = source.step(4).cycled(2)) {
            final var cursor = cycle.iteratorEx();
            cursor.advance(2_048);
            input.advance(input.remainingForCount() - 10);
            // Only two more selected values fit. The last two raw values
            // belong to the incomplete gap at the end of the first pass.
            final Integer[] values = cycle.toArray(size -> {
                assertEquals(0, input.remainingForCount());
                return new Integer[size];
            });
            assertEquals(2_052, values.length);
            assertEquals(length - 7, values[0]);
            assertEquals(length - 3, values[1]);
            assertEquals(0, values[2]);
            assertSame(values[0], values[2_050]);
            assertSame(values[1], values[2_051]);
        }
    }

    @Test
    public void advancesOverNestedStepsChargeOnlyThePrefixThroughTheSelectedValue() {
        final var range = Seq.<RuntimeException> range(1_000, 3_000_000);
        final var raw = range.iteratorEx();
        try (var stepped = range.cycled(2).step(3).step(5)) {
            final var it = stepped.iteratorEx();
            assertTrue(it.hasNext());
            assertEquals(111_111, it.skipBuffered(111_111));
            // Leave the fourteen intervening inputs unread until the next request.
            assertEquals(1_000 + 111_110 * 15 + 1, raw.next());
            assertEquals(1_000 + 111_111 * 15 + 1, it.next());
        }

        final long max = Long.MAX_VALUE;
        final var wide = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE);
        try (var stepped = wide.cycled(max).step(3).step(5)) {
            final var it = stepped.iteratorEx();
            assertTrue(it.supportsFailureAtomicAdvance());
            it.advance(max / 2);
            // (MAX_VALUE / 2) * 15 is -15 modulo the 2^32 positions in the period.
            assertEquals(Integer.MAX_VALUE - 14, it.next());
            assertEquals(Integer.MIN_VALUE, it.next());
        }
        final List<Integer> visits = new ArrayList<>();
        assertEquals(2,
                Seq.<Integer, RuntimeException> of(1, 2, 3).cycled().onFirst(visits::add).step(max).onFirst(visits::add).step(max).skip(1).first().get());
        assertEquals(List.of(1, 1), visits);
        assertEquals(7, Seq.<Integer, RuntimeException> repeat(7, max).intersperse(0).step(2).skip(max - 1).first().get());
    }

    @Test
    public void countingAnIndexedCycleChecksOverflowBeforeDiscardingThePrefix() {
        final long max = Long.MAX_VALUE;
        try (var indexed = Seq.<Integer, RuntimeException> repeat(7, 5).cycled(max).indexed()) {
            final var it = indexed.iteratorEx();
            assertThrows(ArithmeticException.class, it::count);
            assertEquals(Indexed.of(7, 0), it.next());
        }
        try (var indexed = Seq.<Integer, RuntimeException> repeat(7, max / 2).cycled(2).indexed()) {
            final var it = indexed.iteratorEx();
            assertEquals(max - 1, it.count());
            assertFalse(it.hasNext());
        }
    }

    @Test
    public void finalSelectionsConsumeTrailingGapsAndKeepFirstAndLastCallbacks() {
        final var range = Seq.<RuntimeException> range(0, 19);
        final var raw = range.iteratorEx();
        final var values = range.step(4);
        assertTrue(values.iteratorEx().supportsFailureAtomicAdvance());
        assertEquals(16, values.last().get());
        assertFalse(raw.hasNext());

        final long max = Long.MAX_VALUE;
        final List<Integer> visits = new ArrayList<>();
        final var cycle = Seq.<Integer, RuntimeException> of(11, 22, 33, 44, 55).onEach(visits::add).cycled(max);
        assertEquals(List.of(33, 11, 44), cycle.step(3).takeLast(3).toList());
        assertEquals(List.of(11, 22, 33, 44, 55), visits);

        visits.clear();
        final var stepped = Seq.<Integer, RuntimeException> of(11, 22, 33, 44, 55).cycled(max).step(3).onLast(visits::add);
        assertEquals(2, stepped.splitAt(1).count());
        assertEquals(List.of(44), visits);
        assertTrue(Seq.<Object, RuntimeException> repeat(null, max).last().isNull());
        assertEquals(1,
                Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).kthLargest(Integer.MAX_VALUE, Comparators.naturalOrder()).get());
    }

    @Test
    public void steppedListsUseTheRemainingPositionsAndRejectImpossibleSizesBeforeReading() {
        try (var values = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).step((1L << 32) - 1)) {
            final var it = values.iteratorEx();
            assertEquals(Integer.MIN_VALUE, it.next());
            assertEquals(List.of(Integer.MAX_VALUE), it.toList());
            assertFalse(it.hasNext());
        }

        final long max = Long.MAX_VALUE;
        final var source = Seq.<Integer, RuntimeException> repeat(2, max);
        final var raw = source.iteratorEx();
        try (var values = source.step(2)) {
            final var it = values.iteratorEx();
            assertTrue(it.supportsFailureAtomicAdvance());
            assertThrows(IllegalStateException.class, it::toList);
            assertThrows(IllegalStateException.class, it::toArray);
            assertEquals(max, raw.remainingForCount());
            it.advance(max / 2 - 2);
            assertEquals(List.of(2, 2, 2), it.toList());
            assertFalse(raw.hasNext());
        }
        assertThrows(IllegalStateException.class, () -> Seq.repeat(7, max).step(2).limit(max).toArray(Integer[]::new));
        assertThrows(IllegalStateException.class, () -> Seq.repeat(7, max).step(2).toCollection(ArrayList::new));
    }

    @Test
    public void groupedCountsApplyTheStrideBeforeCheckingForOverflow() {
        final long max = Long.MAX_VALUE;
        assertEquals(max, Seq.<Integer, RuntimeException> of(1, 2).cycled(max).skip(1).step(2).count());
        assertEquals(max - 1, Seq.<Integer, RuntimeException> of(1, 2).cycled(max).skipLast(2).step(2).count());
        assertEquals(max, Seq.<Integer, RuntimeException> of(1, 2).cycled(max).skipLast(1).indexed().step(2).count());
        assertEquals(max / 2, Seq.<Integer, RuntimeException> of(1, 2).cycled(max).skipLast(2).skip(max).step(2).count());
        assertEquals(max, Seq.<RuntimeException> range(0, 4).cycled(max).indexed().skip(max).skip(max).step(2).count());
        assertThrows(ArithmeticException.class, () -> Seq.of(1, 2, 3).cycled(max).skipLast(2).step(2).count());

        final List<Integer> visits = new ArrayList<>();
        final var deferred = Seq.<Integer, RuntimeException> defer(() -> Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(max));
        assertEquals(max, deferred.onFirst(visits::add).split(3).count());
        assertEquals(1, Seq.<Integer, RuntimeException> of(9).onFirst(visits::add).step(2).count());
        assertEquals(List.of(1, 9), visits);
    }

    @Test
    public void skipsOverChunksAndLookaheadLeaveTheRightValueForTheFirstCallback() {
        final long max = Long.MAX_VALUE;
        try (var chunks = Seq.<RuntimeException> range(0, 5).cycled(max).split(3)) {
            final var it = chunks.iteratorEx();
            it.next();
            it.next(); // the second chunk reaches the cached period
            assertEquals(4_096, it.skipBuffered(4_096));
            assertEquals(List.of(4, 0, 1), it.next());
        }

        final List<List<Integer>> chunks = new ArrayList<>();
        assertEquals(max / 3 + 1, Seq.<RuntimeException> range(0, 5).cycled(max).split(3).skip(max).onFirst(chunks::add).step(2).count());
        assertEquals(List.of(List.of(1, 2, 3)), chunks);

        final var cycle = Seq.<RuntimeException> range(0, 5).cycled(max);
        final var retained = cycle.iteratorEx();
        try (var trimmed = cycle.skipLast(2)) {
            final var it = trimmed.iteratorEx();
            it.advance(5);
            assertTrue(it.supportsFailureAtomicAdvance());
            it.advance(max);
            assertEquals(4, retained.next()); // two values are already in the lookahead
            assertEquals(2, it.next());
            assertEquals(3, it.next());
            assertEquals(0, it.next());
        }
    }

    @Test
    public void groupedIndexCountsKeepCollectorCallbacksAndRetryPositions() throws IOException {
        final List<Integer> collected = new ArrayList<>();
        final var grouped = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).split(2, Collectors.mapping(x -> {
            collected.add(x);
            return x;
        }, Collectors.toList()));
        assertEquals(2, grouped.indexed().step(2).count());
        assertEquals(List.of(1, 2, 3, 4, 5), collected);

        final Throwables.Iterator<Integer, IOException> source = new Throwables.Iterator<>() {
            private int position;
            private boolean failed;

            @Override
            public boolean hasNext() {
                return position < 6;
            }

            @Override
            public Integer next() throws IOException {
                if (position == 2 && !failed) {
                    failed = true;
                    throw new IOException("count failed");
                }
                return position++;
            }
        };

        try (var groupedValues = Seq.of(source).skip(1).indexed().step(2)) {
            final var it = groupedValues.iteratorEx();
            assertThrows(IOException.class, it::count);
            assertEquals(Indexed.of(2, 1), it.next());
            assertEquals(Indexed.of(4, 3), it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    public void exhaustingAStoredLookaheadAlsoConsumesTheFinalStepGap() {
        final var source = Seq.<RuntimeException> range(0, 40);
        final var raw = source.iteratorEx();
        try (var grouped = source.step(2).skipLast(1)) {
            final var it = grouped.iteratorEx();
            assertTrue(it.hasNext());
            assertTrue(it.advanceReportingEnd(100));
            assertFalse(raw.hasNext());
        }
    }

    @Test
    public void recursiveStepSourcesCannotLoopDuringPositionChecks() {
        final var result = new AtomicReference<Seq<Integer, RuntimeException>>();
        final var deferred = Seq.<Integer, RuntimeException> defer(result::get);
        try (var stepped = deferred.step(2)) {
            result.set(stepped);
            final var it = stepped.iteratorEx();
            assertThrows(IllegalStateException.class, it::hasNext);
            assertFalse(it.supportsFailureAtomicAdvance());
            assertEquals(0, it.skipBuffered(4_096));
            assertThrows(IllegalStateException.class, it::count);
        }
    }

    @Test
    public void nestedTailsPreserveEachLookaheadAcrossAWideSkip() {
        final long max = Long.MAX_VALUE;
        try (var values = Seq.<RuntimeException> range(0, 8).cycled(max).skipLast(2).step(2).skipLast(2).step(2)) {
            final var it = values.iteratorEx();
            assertEquals(0, it.next());
            assertEquals(4, it.next());
            assertEquals(4_096, it.skipBuffered(4_096));
            assertEquals(0, it.next());
            assertEquals(4, it.next());
        }

        final List<Integer> seen = new ArrayList<>();
        final var values = Seq.<RuntimeException> range(0, 8).cycled(max).skipLast(2).step(2).skipLast(2).step(2);
        assertEquals(max / 2, values.skip(max).onFirst(seen::add).step(2).count());
        assertEquals(List.of(4), seen);
    }

    @Test
    public void skippingIndexedChunksStopsBeforeTheFirstUnrepresentableIndex() {
        final long max = Long.MAX_VALUE;
        final var indexed = Seq.<RuntimeException> range(0, 5).cycled(max).indexed();
        final var retained = indexed.iteratorEx();
        try (var chunks = indexed.split(3)) {
            final var it = chunks.iteratorEx();
            it.next();
            it.next();
            // Two valid indices remain, fewer than one full chunk.
            assertEquals(max / 3 - 2, it.skipBuffered(max));
            assertEquals(Indexed.of(1, max - 1), retained.next());
            assertEquals(Indexed.of(2, max), retained.next());
            assertThrows(ArithmeticException.class, it::next);
        }
    }

    @Test
    public void largeChunkJumpsRespectShortFinalChunksAndCustomSuppliers() {
        final var source = Seq.<RuntimeException> range(0, 13_002);
        final var raw = source.iteratorEx();
        try (var chunks = source.step(2).split(6)) {
            final var it = chunks.iteratorEx();
            assertFalse(it.advanceReportingEnd(1_084)); // 6,501 elements include a final chunk of three
            assertFalse(raw.hasNext()); // including the trailing gap
            assertFalse(it.hasNext());
        }
        final AtomicInteger supplied = new AtomicInteger();
        final var custom = Seq.<RuntimeException> range(0, 4_000).split(3, n -> {
            supplied.incrementAndGet();
            return new ArrayList<Integer>(n);
        });
        assertEquals(List.of(3_300, 3_301, 3_302), custom.skip(1_100).first().get());
        assertEquals(1_101, supplied.get());
    }

    @Test
    public void wideManualAdvancesCanStartBeforeTheSourceHasBeenOpened() {
        final long max = Long.MAX_VALUE;
        try (var indexed = Seq.<RuntimeException> range(0, 8).cycled(max).skipLast(1).step(2).indexed()) {
            final var it = indexed.iteratorEx();
            it.advance(max);
            assertEquals(Indexed.of(6, max), it.next());
            assertThrows(ArithmeticException.class, it::next);
        }

        final var repeated = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).cycled(max);
        final var raw = repeated.iteratorEx();
        try (var chunks = repeated.split(Integer.MAX_VALUE)) {
            final var it = chunks.iteratorEx();
            it.advance(max);
            // MAX_VALUE * (2^31 - 1) leaves the cursor at 2^31 + 1 modulo 2^32.
            assertEquals(1, raw.next());
            it.advance(max);
            assertEquals(Integer.MIN_VALUE + 3, raw.next());
            assertTrue(it.advanceReportingEnd(max));
            assertFalse(raw.hasNext());
        }
    }

    @Test
    public void testStep() throws Exception {
        assertEquals(Arrays.asList(1, 3, 5), Seq.of(1, 2, 3, 4, 5).step(2).toList());
        assertEquals(Arrays.asList(1, 4), Seq.of(1, 2, 3, 4, 5).step(3).toList());
    }

    @Test
    public void testStepResumesUnfinishedGapAfterSourceFailure() throws IOException {
        for (boolean failHasNext : new boolean[] { false, true }) {
            for (boolean directNext : new boolean[] { false, true }) {
                Throwables.Iterator<Integer, IOException> source = new Throwables.Iterator<>() {
                    private int index;
                    private boolean failed;

                    private void failOnce() throws IOException {
                        if (index == 2 && !failed) {
                            failed = true;
                            throw new IOException("source failed partway through the step");
                        }
                    }

                    @Override
                    public boolean hasNext() throws IOException {
                        if (failHasNext) {
                            failOnce();
                        }
                        return index < 7;
                    }

                    @Override
                    public Integer next() throws IOException {
                        if (!failHasNext) {
                            failOnce();
                        }
                        if (index >= 7) {
                            throw new java.util.NoSuchElementException();
                        }
                        return index++;
                    }
                };
                try (Seq<Integer, IOException> stepped = Seq.of(source).step(3)) {
                    Throwables.Iterator<Integer, IOException> iterator = stepped.iteratorEx();
                    assertEquals(0, iterator.next());
                    if (directNext) {
                        assertThrows(IOException.class, iterator::next);
                    } else {
                        assertThrows(IOException.class, iterator::hasNext);
                    }
                    assertEquals(3, iterator.next());
                    assertTrue(iterator.hasNext());
                    assertEquals(6, iterator.next());
                    assertFalse(iterator.hasNext());
                    assertThrows(java.util.NoSuchElementException.class, iterator::next);
                }
            }
        }
    }

    @Test
    public void testTakeLast_closesTheUpstreamBeforeEmittingItsFirstElement() throws Exception {
        final MutableBoolean sourceClosed = MutableBoolean.of(false);
        final List<Boolean> closedWhileTraversing = new ArrayList<>();

        Seq.<Integer, Exception> of(1, 2, 3, 4, 5).onClose(sourceClosed::setTrue).takeLast(2).forEach(x -> closedWhileTraversing.add(sourceClosed.value()));

        assertEquals(CommonUtil.asList(true, true), closedWhileTraversing);
    }

    @Test
    public void testTakeLastAndTopWithZero_doNotTraverseTheUpstream() throws Exception {
        final AtomicInteger pulls = new AtomicInteger();

        assertEquals(0, Seq.<Integer, Exception> of(1, 2, 3).onEach(x -> pulls.incrementAndGet()).takeLast(0).count());
        assertEquals(0, pulls.get());

        pulls.set(0);
        assertEquals(0, Seq.<Integer, Exception> of(1, 2, 3).onEach(x -> pulls.incrementAndGet()).last(0).count());
        assertEquals(0, pulls.get());

        pulls.set(0);
        assertEquals(0, Seq.<Integer, Exception> of(1, 2, 3).onEach(x -> pulls.incrementAndGet()).top(0).count());
        assertEquals(0, pulls.get());

        pulls.set(0);
        assertEquals(0, Seq.<Integer, Exception> of(1, 2, 3).onEach(x -> pulls.incrementAndGet()).top(0, Comparators.naturalOrder()).count());
        assertEquals(0, pulls.get());

        // Contrast: for n > 0 the whole upstream really is consumed.
        pulls.set(0);
        assertEquals(1, Seq.<Integer, Exception> of(1, 2, 3).onEach(x -> pulls.incrementAndGet()).takeLast(1).count());
        assertEquals(3, pulls.get());

        // The upstream is still released - by the terminal operation, or by closing the returned sequence.
        final AtomicInteger closed = new AtomicInteger();
        Seq.<Integer, Exception> of(1, 2, 3).onClose(closed::incrementAndGet).takeLast(0).count();
        assertEquals(1, closed.get());

        closed.set(0);
        final Seq<Integer, Exception> untraversed = Seq.<Integer, Exception> of(1, 2, 3).onClose(closed::incrementAndGet).takeLast(0);
        assertEquals(0, closed.get());
        untraversed.close();
        assertEquals(1, closed.get());
    }

    // top(n) for n > 0 drains and CLOSES the upstream inside its lazy init(), exactly as takeLast(..) does - its
    // javadoc used to claim "will not close the sequence", which holds only for n == 0.
    @Test
    public void testTop_closesTheUpstreamBeforeEmittingItsFirstElement() throws Exception {
        final MutableBoolean sourceClosed = MutableBoolean.of(false);
        final List<Boolean> closedWhileTraversing = new ArrayList<>();

        Seq.<Integer, Exception> of(1, 2, 3, 4, 5).onClose(sourceClosed::setTrue).top(2).forEach(x -> closedWhileTraversing.add(sourceClosed.value()));

        assertEquals(CommonUtil.asList(true, true), closedWhileTraversing);

        final MutableBoolean comparatorSourceClosed = MutableBoolean.of(false);
        final List<Boolean> comparatorClosedWhileTraversing = new ArrayList<>();

        Seq.<Integer, Exception> of(1, 2, 3, 4, 5)
                .onClose(comparatorSourceClosed::setTrue)
                .top(2, Comparators.naturalOrder())
                .forEach(x -> comparatorClosedWhileTraversing.add(comparatorSourceClosed.value()));

        assertEquals(CommonUtil.asList(true, true), comparatorClosedWhileTraversing);

        // n == 0 is the exception the javadoc calls out: nothing is drained, so nothing is closed early either.
        final MutableBoolean zeroSourceClosed = MutableBoolean.of(false);
        final Seq<Integer, Exception> zero = Seq.<Integer, Exception> of(1, 2, 3).onClose(zeroSourceClosed::setTrue).top(0);
        assertFalse(zeroSourceClosed.value());
        zero.close();
        assertTrue(zeroSourceClosed.value());
    }

    @Test
    public void testTop_materializesTheWholeUpstreamOnFirstAccess() throws Exception {
        final AtomicInteger pulls = new AtomicInteger();
        Seq.<Integer, Exception> of(1, 2, 3, 4, 5).onEach(x -> pulls.incrementAndGet()).top(2).first();
        assertEquals(5, pulls.get());

        pulls.set(0);
        Seq.<Integer, Exception> of(1, 2, 3, 4, 5).onEach(x -> pulls.incrementAndGet()).top(2, Comparators.naturalOrder()).first();
        assertEquals(5, pulls.get());

        // Contrast: skipLast(..) is genuinely lazy and must not drain the upstream to produce its first element.
        pulls.set(0);
        Seq.<Integer, Exception> of(1, 2, 3, 4, 5).onEach(x -> pulls.incrementAndGet()).skipLast(2).first();
        assertTrue(pulls.get() < 5, "skipLast should stay lazy but pulled " + pulls.get());
    }

}
