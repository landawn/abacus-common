package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.PermutationIterator;

@Tag("unit")
class ObjStreamWave6CFixTest {

    // -------------------------------------------------------------------------
    // #54: Unbounded and finite cycle tryCountCyclePrefix preserve retained cursors
    // -------------------------------------------------------------------------

    @Test
    void internalStreamTraversalDoesNotExposeACycleCursor() {
        final List<Function<Stream<Integer>, Stream<?>>> operators = List.of(source -> Stream.concat(source, Stream.of(3)),
                source -> Stream.zip(source, Stream.of(3, 4), Integer::sum), source -> Stream.of(1).joinByRange(source, (left, right) -> true),
                source -> Stream.of(1).innerJoin(source, x -> x, x -> x, Integer::sum), source -> Stream.of(1).flatMap(x -> source), Stream::indexed);
        for (final Function<Stream<Integer>, Stream<?>> operator : operators) {
            try (Stream<Integer> cycle = Stream.of(List.of(1, 2).iterator()).cycled(2)) {
                try (Stream<?> result = operator.apply(cycle)) {
                    assertFalse(result.toList().isEmpty());
                }
                assertPrivateCycle(cycle);
            }
        }

        // An iterator that really escaped must still see the suffix after internal use.
        try (Stream<Integer> cycle = Stream.of(List.of(1, 2).iterator()).cycled(2)) {
            final var exposed = Stream.iteratorWithoutCloseWarning(cycle);
            assertEquals(1, cycle.indexed().limit(1).count());
            assertEquals(List.of(2, 1, 2), exposed.toList());
        }
    }

    @Test
    void nestedCyclesKeepTheInnerCursorPrivateForBothCountsAndReads() {
        for (final boolean bounded : new boolean[] { false, true }) {
            for (final boolean count : new boolean[] { false, true }) {
                try (Stream<Integer> inner = Stream.of(List.of(1, 2).iterator()).cycled(2);
                     Stream<Integer> outer = (bounded ? inner.cycled(2) : inner.cycled()).limit(5)) {
                    // A fresh count and an ordinary first-round read acquire the inner cursor separately.
                    if (count) {
                        assertEquals(5, outer.count());
                    } else {
                        assertEquals(List.of(1, 2, 1, 2, 1), outer.toList());
                    }
                    assertPrivateCycle(inner);
                }
            }
            try (Stream<Integer> inner = Stream.of(List.of(1, 2).iterator()).cycled(2)) {
                final var exposed = Stream.iteratorWithoutCloseWarning(inner);
                assertEquals(1, (bounded ? inner.cycled(2) : inner.cycled()).limit(1).count());
                assertEquals(List.of(2, 1, 2), exposed.toList());
            }
        }
    }

    @Test
    void collectionMergeAndZipKeepTheCyclePrivate() {
        final List<Integer> b = List.of(10, 20);
        final List<Integer> c = List.of(100);
        assertCycleResults(source -> source.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST), List.of(1, 2, 1, 2, 10, 20));
        assertCycleResults(source -> source.zipWith(b, Integer::sum), List.of(11, 22));
        assertCycleResults(source -> source.zipWith(b, 0, 0, Integer::sum), List.of(11, 22, 1, 2));
        assertCycleResults(source -> source.zipWith(b, c, (x, y, z) -> x + y + z), List.of(111));
        assertCycleResults(source -> source.zipWith(b, c, 0, 0, 0, (x, y, z) -> x + y + z), List.of(111, 22, 1, 2));
    }

    private static void assertCycleResults(final Function<Stream<Integer>, Stream<Integer>> operator, final List<Integer> expected) {
        try (Stream<Integer> cycle = Stream.of(List.of(1, 2).iterator()).cycled(2);
             Stream<Integer> result = operator.apply(cycle)) {
            assertEquals(expected, result.toList());
            assertPrivateCycle(cycle);
        }

        // Parallel zip workers can publish results in any order.
        try (Stream<Integer> cycle = Stream.of(List.of(1, 2).iterator()).cycled(2).parallel(2);
             Stream<Integer> result = operator.apply(cycle)) {
            assertEquals(expected.stream().sorted().toList(), result.toList().stream().sorted().toList());
            assertPrivateCycle(cycle);
        }
    }

    @Test
    void collectionMergeAndZipPreserveAnAlreadyExposedCycle() {
        final List<Function<Stream<Integer>, Stream<Integer>>> operators = List
                .of(source -> source.mergeWith(List.of(10), (x, y) -> MergeResult.TAKE_FIRST).limit(1), source -> source.zipWith(List.of(10), (x, y) -> x));
        for (final Function<Stream<Integer>, Stream<Integer>> operator : operators) {
            try (Stream<Integer> cycle = Stream.of(List.of(1, 2).iterator()).cycled(2)) {
                final var exposed = Stream.iteratorWithoutCloseWarning(cycle);
                assertEquals(List.of(1), operator.apply(cycle).toList());
                assertTrue(assertInstanceOf(AbstractStream.FiniteCycleIterator.class, exposed).retained);
                assertEquals(List.of(2, 1, 2), exposed.toList());
            }
        }
    }

    private static void assertPrivateCycle(final Stream<Integer> cycle) {
        final IteratorStream<Integer> owner = (IteratorStream<Integer>) cycle;
        assertFalse(owner.iteratorExposed);
        assertFalse(assertInstanceOf(AbstractStream.FiniteCycleIterator.class, owner.elements).retained);
    }

    @Test
    void retainedUnboundedCycleIteratorPreservesPositionAcrossFreshLimitedCounts() {
        try (Stream<Integer> cycle = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled()) {
            final ObjIteratorEx<Integer> it = cycle.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertTrue(it.hasNext());
            assertEquals(4, it.next());
            assertEquals(5, it.next());
            assertEquals(1, it.next());
            assertEquals(2, it.next());
        }

        try (Stream<Integer> cycle = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled()) {
            final ObjIteratorEx<Integer> it = cycle.iteratorEx();
            assertEquals(3L, cycle.limit(3).count());
            assertTrue(it.hasNext());
            assertEquals(4, it.next());
            assertEquals(5, it.next());
            assertEquals(1, it.next());
        }

        try (Stream<Integer> cycle = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled()) {
            final ObjIteratorEx<Integer> it = cycle.iteratorEx();
            assertEquals(3L, Stream.of(it).skip(2).limit(3).count());
            assertEquals(1, it.next());
            assertEquals(2, it.next());
        }
    }

    @Test
    void retainedFiniteCycleIteratorPreservesPositionAcrossFreshLimitedCounts() {
        try (Stream<Integer> cycle = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2)) {
            final ObjIteratorEx<Integer> it = cycle.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(List.of(4, 5, 1, 2, 3, 4, 5), it.toList());
        }

        try (Stream<Integer> cycle = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2)) {
            final ObjIteratorEx<Integer> it = cycle.iteratorEx();
            assertEquals(3L, cycle.limit(3).count());
            assertEquals(List.of(4, 5, 1, 2, 3, 4, 5), it.toList());
        }

        try (Stream<Integer> cycle = Stream.repeat(7, 12).cycled(2)) {
            final ObjIteratorEx<Integer> it = cycle.iteratorEx();
            assertEquals(4L, cycle.limit(4).count());
            assertEquals(7, it.next());
            assertEquals(19L, it.count());
        }

        try (Stream<Long> cycle = LongStream.range(0, Integer.MAX_VALUE + 10L).boxed().cycled(3)) {
            final ObjIteratorEx<Long> it = cycle.iteratorEx();
            assertEquals(1_024L, cycle.limit(1_024).count());
            assertEquals(1_024L, it.next());
        }

        try (Stream<Long> cycle = LongStream.range(0, Integer.MAX_VALUE + 10L).boxed().cycled(3)) {
            final ObjIteratorEx<Long> it = cycle.iteratorEx();
            assertEquals(2_000L, cycle.limit(2_000).count());
            assertEquals(2_000L, it.next());
        }

        try (Stream<Integer> deferred = Stream.defer(() -> Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2))) {
            final ObjIteratorEx<Integer> it = deferred.iteratorEx();
            // Count via Stream.of(it) so the deferred wrapper stays open and it can be drained afterward.
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(4, it.next());
            assertEquals(6L, it.count());
        }

        try (Stream<Integer> deferred = Stream.defer(() -> Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2))) {
            final ObjIteratorEx<Integer> it = deferred.iteratorEx();
            // Terminal count on deferred itself closes deferred (stopping DeferredIterator for subsequent count()),
            // while still preserving the inner cycle position at element 4 for next().
            assertEquals(3L, deferred.limit(3).count());
            assertEquals(4, it.next());
            assertEquals(0L, it.count());
        }
    }

    // -------------------------------------------------------------------------
    // #55: FiniteCycleIterator.coversPrefixForCount avoids OOM materialization
    // -------------------------------------------------------------------------

    @Test
    void finiteCycleCoversPrefixForCountAvoidsMaterializationOnZeroAndLargeDirectSelection() {
        assertEquals(3L, Stream.repeat("x", Long.MAX_VALUE).cycled(2).skipRange(1, 5).takeLast(3).count());
        assertEquals(999_999_990L, Stream.repeat("x", 500_000_000L).cycled(2).skipRange(0, 10).count());
        assertEquals(0L, Stream.repeat("x", 500_000_000L).cycled(2).skipRange(0, 2_000_000_000).count());
        assertEquals(0L, Stream.repeat("x", 0).cycled(2).skipRange(1, 5).takeLast(3).count());
    }

    // -------------------------------------------------------------------------
    // #56: RangeJoin implements SelectedInput/MappingCursor
    // -------------------------------------------------------------------------

    @Test
    void rangeJoinDetectsCircularDeferAndAppendIfEmptyAndCachesFailure() {
        final AtomicInteger deferCalls = new AtomicInteger();
        final AtomicReference<Stream<Integer>> deferRef = new AtomicReference<>();
        final Stream<Integer> circularDefer = Stream.defer(() -> {
            deferCalls.incrementAndGet();
            return deferRef.get().joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a);
        });
        deferRef.set(circularDefer);

        try (circularDefer) {
            final ObjIteratorEx<Integer> it = circularDefer.iteratorEx();
            final IllegalStateException failure = assertThrows(IllegalStateException.class, it::hasNext);
            assertSame(failure, assertThrows(IllegalStateException.class, it::next));
            assertSame(failure, assertThrows(IllegalStateException.class, it::count));
            assertEquals(1, deferCalls.get());
        }

        final AtomicInteger fallbackCalls = new AtomicInteger();
        final AtomicReference<Stream<Integer>> fallbackRef = new AtomicReference<>();
        final Stream<Integer> circularFallback = Stream.<Integer> empty().appendIfEmpty(() -> {
            fallbackCalls.incrementAndGet();
            return fallbackRef.get().joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a);
        });
        fallbackRef.set(circularFallback);

        try (circularFallback) {
            final ObjIteratorEx<Integer> it = circularFallback.iteratorEx();
            final IllegalStateException failure = assertThrows(IllegalStateException.class, it::hasNext);
            assertSame(failure, assertThrows(IllegalStateException.class, it::next));
            assertSame(failure, assertThrows(IllegalStateException.class, it::count));
            assertEquals(1, fallbackCalls.get());
        }
    }

    @Test
    void rangeJoinRespectsStoppedProbeFallbackAndArrayBackedAppendIfEmpty() {
        final AtomicInteger probes = new AtomicInteger();
        final AtomicReference<Stream<Integer>> innerDefer = new AtomicReference<>();
        final Stream<Integer> source = Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                innerDefer.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("Stopped input must not be read");
            }
        });
        innerDefer.set(Stream.defer(() -> source.map(v -> v)));
        final Stream<Integer> chosen = innerDefer.get()
                .joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a + 1)
                .appendIfEmpty(5);
        try (Stream<Integer> view = Stream
                .defer(() -> chosen.joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a + 1))
                .joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a + 1)
                .appendIfEmpty(12)) {
            assertEquals(List.of(12), view.toList());
        }
        assertEquals(1, probes.get());

        // Inner FallbackCursor stopped during probe wrapped in joinByRange().appendIfEmpty(fallback)
        final AtomicReference<Stream<Integer>> innerFallback = new AtomicReference<>();
        final Stream<Integer> closingSource = Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                innerFallback.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("Stopped fallback input must not be read");
            }
        });
        innerFallback.set(Stream.<Integer> empty().appendIfEmpty(() -> closingSource));
        try (Stream<Integer> outer = innerFallback.get()
                .joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a)
                .appendIfEmpty(99)) {
            assertEquals(List.of(99), outer.toList());
        }

        // ArrayStream-backed RangeJoin inside appendIfEmpty (non-empty and empty)
        assertEquals(List.of(1, 2),
                Stream.of(1, 2).joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a).appendIfEmpty(9).toList());
        assertEquals(List.of(9),
                Stream.<Integer> of(new Integer[0])
                        .joinByRange(List.<Integer> of().iterator(), (a, b) -> false, Collectors.toList(), (a, b) -> a)
                        .appendIfEmpty(9)
                        .toList());
    }

    // -------------------------------------------------------------------------
    // #57: RangeJoin overrides inputForTailCount()
    // -------------------------------------------------------------------------

    @Test
    void rangeJoinTakeLastCountStopsImmediatelyOnClose() {
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            final AtomicReference<Stream<Integer>> active = new AtomicReference<>();
            final AtomicInteger rows = new AtomicInteger();
            try (Stream<Integer> result = Stream.iterate(1, i -> i + 1)
                    .joinByRange(List.of(10, 20).iterator(), (l, r) -> false, Collectors.toList(), (l, list) -> {
                        rows.incrementAndGet();
                        active.get().close();
                        return l;
                    })
                    .takeLast(2)) {
                active.set(result);
                assertEquals(0L, result.count());
                assertEquals(1, rows.get());
            }
        });

        final AtomicReference<Stream<Integer>> arrayActive = new AtomicReference<>();
        final AtomicInteger arrayRows = new AtomicInteger();
        try (Stream<Integer> result = Stream.of(1, 2, 3).joinByRange(List.of(10).iterator(), (l, r) -> false, Collectors.toList(), (l, list) -> {
            arrayRows.incrementAndGet();
            arrayActive.get().close();
            return l;
        }).takeLast(2)) {
            arrayActive.set(result);
            assertEquals(0L, result.count());
            assertEquals(1, arrayRows.get());
        }
    }

    // -------------------------------------------------------------------------
    // #59: countWithTail preserves tail across non-wide-cycle lazy cursors
    // -------------------------------------------------------------------------

    @Test
    void countWithTailPreservesTailClosureAcrossDeferredAndFallbackMapFirst() {
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            final AtomicReference<Stream<Integer>> active = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            try (Stream<Integer> result = Stream.defer(() -> Stream.generate(reads::incrementAndGet).mapFirst(x -> {
                active.get().close();
                return x;
            })).takeLast(2)) {
                active.set(result);
                assertEquals(0L, result.count());
                assertEquals(1, reads.get());
            }
        });

        final AtomicReference<Stream<Integer>> skipLastActive = new AtomicReference<>();
        final ObjIteratorEx<Integer> sized = knownSizeIterator(1);
        try (Stream<Integer> result = Stream.defer(() -> Stream.of(sized).mapFirst(x -> {
            skipLastActive.get().close();
            return x;
        })).skipLast(1)) {
            skipLastActive.set(result);
            assertEquals(0L, result.count());
            assertEquals(4L, sized.remainingForCount());
        }

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            final AtomicReference<Stream<Integer>> fallbackActive = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            try (Stream<Integer> result = Stream.<Integer> empty().appendIfEmpty(() -> Stream.generate(reads::incrementAndGet).mapFirst(x -> {
                fallbackActive.get().close();
                return x;
            })).takeLast(2)) {
                fallbackActive.set(result);
                assertEquals(0L, result.count());
                assertEquals(1, reads.get());
            }
        });
    }

    // -------------------------------------------------------------------------
    // #60: countWithTail honors inputForTailCount() and tail closure
    // -------------------------------------------------------------------------

    @Test
    void countWithTailStopsOnCloseAfterSkipMapFirstAndDefer() {
        final AtomicReference<Stream<Integer>> ref1 = new AtomicReference<>();
        final AtomicInteger reads1 = new AtomicInteger();
        try (Stream<Integer> s = Stream.of(List.of(1, 2, 3).iterator()).onEach(x -> {
            reads1.incrementAndGet();
            ref1.get().close();
        }).skip(1).takeLast(2)) {
            ref1.set(s);
            assertEquals(0L, s.count());
            assertEquals(1, reads1.get());
        }

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            final AtomicReference<Stream<Integer>> ref2 = new AtomicReference<>();
            final AtomicInteger reads2 = new AtomicInteger();
            try (Stream<Integer> s = Stream.iterate(1, i -> i + 1).onEach(x -> {
                if (reads2.incrementAndGet() == 2) {
                    ref2.get().close();
                }
            }).mapFirst(x -> x).takeLast(2)) {
                ref2.set(s);
                assertEquals(0L, s.count());
                assertEquals(2, reads2.get());
            }
        });

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            final AtomicReference<Stream<Integer>> ref3 = new AtomicReference<>();
            final AtomicInteger reads3 = new AtomicInteger();
            try (Stream<Integer> s = Stream.iterate(1, i -> i + 1).onEach(x -> {
                if (reads3.incrementAndGet() == 2) {
                    ref3.get().close();
                }
            }).skip(1).takeLast(2)) {
                ref3.set(s);
                assertEquals(0L, s.count());
                assertEquals(2, reads3.get());
            }
        });

        final AtomicReference<Stream<Integer>> ref4 = new AtomicReference<>();
        final AtomicInteger reads4 = new AtomicInteger();
        try (Stream<Integer> s = Stream.defer(() -> Stream.of(List.of(1, 2, 3).iterator()).onEach(x -> {
            reads4.incrementAndGet();
            ref4.get().close();
        })).takeLast(2)) {
            ref4.set(s);
            assertEquals(0L, s.count());
            assertEquals(1, reads4.get());
        }

        // Plain custom Iterator closing in hasNext() after skip(1) must not have next() called.
        final AtomicReference<Stream<Integer>> ref5 = new AtomicReference<>();
        final Iterator<Integer> plain = new Iterator<>() {
            @Override
            public boolean hasNext() {
                ref5.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("next() must not be called after close in hasNext()");
            }
        };
        try (Stream<Integer> s = Stream.of(plain).skip(1).takeLast(2)) {
            ref5.set(s);
            assertEquals(0L, s.count());
        }
    }

    // -------------------------------------------------------------------------
    // #61: LimitIterator.tryCountCyclePrefix preserves remaining and outer CycleWindow
    // -------------------------------------------------------------------------

    @Test
    void limitIteratorTryCountCyclePrefixPreservesRemainingAndOuterCycleWindow() {
        // Counterexample (a): cached cycle with inner limit retained
        try (Stream<Integer> s1 = Stream.of(List.of(1, 2).iterator()).cycled(50_000).limit(50_000)) {
            final ObjIteratorEx<Integer> it1 = s1.iteratorEx();
            assertEquals(1, it1.next());
            assertEquals(2, it1.next());
            assertEquals(1, it1.next());
            assertEquals(2_000L, s1.limit(2_000).count());
            assertEquals(47_997L, it1.count());
        }

        // Counterexample (b): CycleReplay retains trailing 2 elements under inner limit
        final long period = (1L << 20) + 17;
        final long total = 2_050L * period;
        try (Stream<String> s1 = Stream.repeat("v", period).cycled(2_050).limit(total)) {
            final ObjIteratorEx<String> saved = s1.iteratorEx();
            assertEquals(5L, s1.skip(total - 7).limit(5).count());
            assertTrue(saved.hasNext());
            assertEquals(2L, saved.count());
        }

        // Counterexample (c): uncached compact cycle with retained inner limit (after hasNext and fresh)
        try (Stream<Long> s1 = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().cycled(2).limit(Long.MAX_VALUE)) {
            final ObjIteratorEx<Long> retained = s1.iteratorEx();
            assertTrue(retained.hasNext());
            assertEquals(2_000L, s1.limit(2_000).count());
            assertEquals(Long.MIN_VALUE + 2_000L, retained.next());
        }

        try (Stream<Long> s1 = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE).boxed().cycled(2).limit(Long.MAX_VALUE)) {
            final ObjIteratorEx<Long> retained = s1.iteratorEx();
            assertEquals(2_000L, s1.limit(2_000).count());
            assertEquals(Long.MIN_VALUE + 2_000L, retained.next());
        }
    }

    // -------------------------------------------------------------------------
    // #62: SkipIterator constructor checks pending() > 0 and previousPart == null
    // -------------------------------------------------------------------------

    @Test
    void skipIteratorConstructorRejectsReentrantSkipMergeAndPreservesPreviousPart() {
        final AtomicReference<Stream<Integer>> skippedRef = new AtomicReference<>();
        final AtomicBoolean reentrantChecked = new AtomicBoolean();
        final Stream<Integer> s0 = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).onEach(v -> {
            if (v == 1 && !reentrantChecked.getAndSet(true)) {
                assertThrows(IllegalStateException.class, () -> skippedRef.get().skip(1).first());
            }
        });
        try (Stream<Integer> s1 = s0.skip(3)) {
            skippedRef.set(s1);
            assertEquals(4, s1.first().get());
            assertTrue(reentrantChecked.get());
        }

        // Also ensure adding a skip after beforeLimit has set previousPart does not drop previousPart.
        final AtomicInteger reads = new AtomicInteger();
        final AtomicReference<Stream<Integer>> target = new AtomicReference<>();
        final Stream<Integer> cycle = Stream.of(new ObjIteratorEx<Integer>() {
            private int i;

            @Override
            public boolean hasNext() {
                return i < 2_000;
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return i++;
            }
        }).cycled(5);

        final Stream<Integer> s1 = cycle.onFirst(v -> target.get().close()).skip(1_025).limit(5_000).skip(10);
        // Trigger beforeLimit (prepends previousPart = skip(1025) onto s1's SkipIterator) without exposing s1's cursor.
        s1.limit(2_000);
        try (Stream<Integer> s2 = s1.skip(5)) {
            target.set(s2);
            // first() walks SkipIterator.skipElements() -> end.skipElements() -> skipParts(end, ...).
            // Preserving previousPart stops at skip(1025)'s 1024-element boundary after 1 read, not 16 reads.
            assertTrue(s2.first().isEmpty());
            assertEquals(1, reads.get());
        }
    }

    // -------------------------------------------------------------------------
    // #63: SkipIterator.tryCountCyclePrefix clears skip to 0 instead of latching -1
    // -------------------------------------------------------------------------

    @Test
    void skipIteratorTryCountCyclePrefixDoesNotExhaustRetainedCursors() {
        try (Stream<List<Integer>> skipped = Stream.of(PermutationIterator.of(List.of(1, 2, 3, 4))).skip(2)) {
            final Iterator<List<Integer>> view = skipped.iterator();
            assertEquals(5L, Stream.of(view).limit(5).count());
            assertTrue(view.hasNext());
            assertEquals(17L, Stream.of(view).count());
        }

        try (Stream<Long> skipped = LongStream.range(0, Integer.MAX_VALUE + 10L).boxed().cycled(3).skip(2)) {
            final Iterator<Long> view = skipped.iterator();
            assertEquals(Integer.MAX_VALUE, Stream.of(view).limit(Integer.MAX_VALUE).count());
            assertTrue(view.hasNext());
            assertEquals(Integer.MAX_VALUE + 2L, view.next());
        }

        try (Stream<String> skipped = Stream.repeat("a", 10).cycled().skip(2)) {
            final Iterator<String> view = skipped.iterator();
            assertEquals(Integer.MAX_VALUE, Stream.of(view).limit(Integer.MAX_VALUE).count());
            assertTrue(view.hasNext());
            assertEquals("a", view.next());
        }
    }

    // -------------------------------------------------------------------------
    // #64: skipLast.tryCountCycleRemainder keeps retained iterators consistent
    // -------------------------------------------------------------------------

    @Test
    void skipLastTryCountCycleRemainderPreservesRetainedIteratorWithAndWithoutBufferedDeque() {
        // Case 1: deque already holds 4 elements before limit(1500).count()
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(0, it.next());
            assertEquals(1_500L, Stream.of(it).limit(1_500).count());
            assertEquals(501, it.next());
            assertEquals(3_494L, Stream.of(it).count());
        }

        // Case 2: deque is null before limit(1500).count()
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(1_500L, Stream.of(it).limit(1_500).count());
            assertEquals(500, it.next());
            assertEquals(3_495L, Stream.of(it).count());
        }

        // Case 3: limit exceeds remaining logical elements -> exhausts cleanly
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(0, it.next());
            assertEquals(4_995L, Stream.of(it).limit(6_000).count());
            assertFalse(it.hasNext());
            assertEquals(0L, Stream.of(it).count());
        }
    }

    // -------------------------------------------------------------------------
    // #70: WindowIterator.hasNext() returns false after close detaches delegate
    // -------------------------------------------------------------------------

    @Test
    void windowIteratorHasNextReturnsFalseWhenClosedDuringProbeAcrossAllModes() {
        // 1. Delayed sliding window (releaseOnEviction): finisher closes window during hasNext()
        final AtomicReference<Stream<List<Event>>> delayedRef = new AtomicReference<>();
        final Collector<Event, List<Event>, List<Event>> closingFinisher = Collector.of(ArrayList::new, List::add, (l, r) -> {
            l.addAll(r);
            return l;
        }, list -> {
            delayedRef.get().close();
            return list;
        });
        final Stream.WindowHandler<Event, List<Event>> delayedHandler = Stream.WindowHandler.<Event, List<Event>> builder()
                .timeExtractor(Event::time)
                .onLateData((e, r) -> {
                })
                .cacheSizeForLateData(2)
                .delayForLateData(true)
                .build();
        try (Stream<List<Event>> windows = Stream.of(eventIterator(6, null))
                .window(Duration.ofMillis(10), Duration.ofMillis(5), () -> 0L, delayedHandler, closingFinisher, false)) {
            delayedRef.set(windows);
            assertEquals(List.of(), windows.toList());
        }

        // 2. Non-delayed sliding window: timeExtractor closes stream during hasNext()
        final AtomicReference<Stream<List<Event>>> slidingRef = new AtomicReference<>();
        final Stream.WindowHandler<Event, List<Event>> closingTimeHandler = Stream.WindowHandler.<Event, List<Event>> builder().timeExtractor(e -> {
            slidingRef.get().close();
            return e.time();
        }).build();
        try (Stream<List<Event>> windows = Stream.of(eventIterator(4, null))
                .window(Duration.ofMillis(10), Duration.ofMillis(5), () -> 0L, closingTimeHandler, Collectors.toList(), false)) {
            slidingRef.set(windows);
            assertEquals(List.of(), windows.toList());
        }

        // 3. Count/duration window: source iter.next() closes stream during hasNext()
        final AtomicReference<Stream<List<Event>>> countRef = new AtomicReference<>();
        final Stream.WindowHandler<Event, List<Event>> plainHandler = Stream.WindowHandler.<Event, List<Event>> builder().timeExtractor(Event::time).build();
        try (Stream<List<Event>> windows = Stream.of(eventIterator(4, () -> countRef.get().close()))
                .window(Duration.ofMillis(10), 2, () -> 0L, plainHandler, Collectors.toList(), false)) {
            countRef.set(windows);
            assertEquals(List.of(), windows.toList());
        }

        // 4. Splitter window: source iter.next() closes stream during hasNext()
        final AtomicReference<Stream<List<Event>>> splitterRef = new AtomicReference<>();
        try (Stream<List<Event>> windows = Stream.of(eventIterator(4, () -> splitterRef.get().close()))
                .window((first, prev, next, count) -> true, () -> 0L, Collectors.toList())) {
            splitterRef.set(windows);
            assertEquals(List.of(), windows.toList());
        }

        // 5. Wait+splitter window: source iter.next() closes stream during hasNext()
        final AtomicReference<Stream<List<Event>>> waitRef = new AtomicReference<>();
        try (Stream<List<Event>> windows = Stream.of(eventIterator(4, () -> waitRef.get().close()))
                .window((first, prev, count) -> 50L, (first, prev, next, count) -> true, () -> 0L, Collectors.toList())) {
            waitRef.set(windows);
            assertEquals(List.of(), windows.toList());
        }
    }

    // -------------------------------------------------------------------------
    // #138: DeferredEntryIterator concurrent close vs get()
    // -------------------------------------------------------------------------

    @Test
    @Timeout(15)
    void deferredEntriesClosedDuringSourceAcquisitionAreEmpty() throws Exception {
        try (ExecutorService reader = Executors.newSingleThreadExecutor()) {
            for (final boolean array : new boolean[] { false, true }) {
                final CountDownLatch opening = new CountDownLatch(1);
                final CountDownLatch resume = new CountDownLatch(1);
                final AtomicBoolean armed = new AtomicBoolean();
                final Runnable pause = () -> {
                    if (armed.compareAndSet(true, false)) {
                        opening.countDown();
                        await(resume);
                    }
                };
                final Stream<Integer> source = array ? new ArrayStream<>(new Integer[] { 1, 2 }) {
                    @Override
                    protected boolean isClosed() {
                        pause.run();
                        return super.isClosed();
                    }
                } : new IteratorStream<>(List.of(1, 2).iterator()) {
                    @Override
                    ObjIteratorEx<Integer> iteratorEx() {
                        pause.run();
                        return super.iteratorEx();
                    }
                };
                final AtomicInteger calls = new AtomicInteger();
                final Stream<?> entries = source.groupBy(i -> calls.incrementAndGet());
                final Iterator<?> iterator = entries.iteratorEx();
                armed.set(true);
                final Future<Boolean> first = reader.submit(iterator::hasNext);
                try {
                    assertTrue(opening.await(5, TimeUnit.SECONDS));
                    entries.close();
                } finally {
                    resume.countDown();
                }
                assertFalse(first.get(5, TimeUnit.SECONDS));
                assertFalse(iterator.hasNext());
                assertThrows(NoSuchElementException.class, iterator::next);
                assertEquals(0, calls.get());
                assertTrue(source.isClosed());
            }
        }
    }

    @Test
    void deferredEntriesPreserveIndependentSourceAndCallbackFailures() {
        final Stream<Integer> source = Stream.of(1, 2);
        try (Stream<?> grouped = source.groupBy(i -> i)) {
            final Iterator<?> iterator = grouped.iteratorEx();
            source.close();
            final IllegalStateException failure = assertThrows(IllegalStateException.class, iterator::hasNext);
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::next));
        }

        final IllegalStateException failure = new IllegalStateException("This stream is already closed.");
        final AtomicReference<Stream<?>> ref = new AtomicReference<>();
        try (Stream<?> entries = Stream.of(1, 2).partitionBy(i -> {
            ref.get().close();
            throw failure;
        })) {
            ref.set(entries);
            final Iterator<?> iterator = entries.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, iterator::hasNext));
            assertFalse(iterator.hasNext());
        }
    }

    @Test
    @Timeout(30)
    void deferredEntryIteratorConcurrentCloseNeverThrowsSpuriousRecursionError() throws Exception {
        // Genuine same-thread recursion still throws IllegalStateException.
        final AtomicReference<ObjIteratorEx<Map.Entry<Integer, List<Integer>>>> selfIt = new AtomicReference<>();
        try (Stream<Map.Entry<Integer, List<Integer>>> grouped = Stream.of(1, 2).groupBy(k -> {
            assertThrows(IllegalStateException.class, () -> selfIt.get().hasNext());
            return k;
        })) {
            selfIt.set(grouped.iteratorEx());
            assertEquals(2, selfIt.get().toList().size());
        }

        // Concurrent close racing initial get() must never throw spurious "Recursive entry materialization".
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            for (int round = 0; round < 100; round++) {
                final CountDownLatch ready = new CountDownLatch(1);
                final Stream<Map.Entry<Integer, List<Integer>>> grouped = Stream.of(1, 2, 3).groupBy(k -> k);
                final ObjIteratorEx<Map.Entry<Integer, List<Integer>>> it = grouped.iteratorEx();
                final Future<?> closer = pool.submit(() -> {
                    await(ready);
                    grouped.close();
                });
                ready.countDown();
                try {
                    it.hasNext();
                } finally {
                    closer.get(5, TimeUnit.SECONDS);
                    grouped.close();
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // #139: skipRange.countForTerminal & coversPrefixForCount honor ended flag
    // -------------------------------------------------------------------------

    @Test
    void skipRangeCountForTerminalAndCoversPrefixHonorEndedAfterMidRangeClose() {
        final AtomicReference<Stream<Integer>> ref = new AtomicReference<>();
        final Stream<Integer> base = Stream.of(1, 2).peek(x -> {
            if (x == 2) {
                ref.get().close();
            }
        }).cycled(10_000);
        ref.set(base);

        try (Stream<Integer> skipped = base.skipRange(0, 2_048)) {
            final ObjIteratorEx<Integer> it = skipped.iteratorEx();
            assertFalse(it.hasNext());
            assertEquals(0L, it.remainingForCount());
            assertFalse(it.coversPrefixForCount(1));
            assertTrue(it.coversPrefixForCount(0));
            assertEquals(0L, skipped.count());
        }
    }

    // -------------------------------------------------------------------------
    // #143: SkipIterator.prepareFirst respects previousPart boundaries and syncs
    // -------------------------------------------------------------------------

    @Test
    void skipIteratorPrepareFirstRespectsPreviousPartCancellationBoundaryAndRetrySync() {
        final IntStream raw = IntStream.range(0, 1_056);
        final IntIteratorEx rawCursor = raw.iteratorEx();
        final AtomicReference<Stream<Integer>> resultRef = new AtomicReference<>();
        final Stream<Integer> cycle = raw.boxed().cycled(5);

        try (Stream<Integer> result = cycle.onFirst(v -> resultRef.get().close()).skip(1_025).limit(5_000).skip(10).limit(2_000)) {
            resultRef.set(result);
            assertEquals(0L, result.count());
            // prepareFirst() stopped at skip(1025)'s 1024-element boundary after 1 read (not 11 reads).
            assertEquals(1_055L, rawCursor.remainingForCount());
        }

        // Failure mid-walk inside prepareFirst() -> skipParts keeps previousPart.remainingToSkip synchronized for retry.
        final AtomicInteger callCount = new AtomicInteger();
        final IllegalArgumentException boom = new IllegalArgumentException("mid-skip failure");
        final class FlakyDirectInput extends ObjIteratorEx<Integer> implements StreamBase.DirectSelection {
            private int idx;

            @Override
            public boolean hasNext() {
                return idx < 50;
            }

            @Override
            public Integer next() {
                if (callCount.incrementAndGet() == 4) {
                    throw boom;
                }
                return idx++;
            }

            @Override
            long remainingForCount() {
                return 50 - idx;
            }

            @Override
            public void retainRank(final int rank, final boolean fromEnd) {
                throw new AssertionError("No rank selection expected");
            }
        }

        final Stream<Integer> flakyCycle = Stream.of(new FlakyDirectInput()).cycled(2);
        final AtomicReference<Stream<Integer>> retryRef = new AtomicReference<>();
        try (Stream<Integer> result = flakyCycle.onFirst(v -> retryRef.get().close()).skip(5).limit(2_000).skip(2).limit(1_500)) {
            retryRef.set(result);
            final ObjIteratorEx<Integer> it = result.iteratorEx();
            assertSame(boom, assertThrows(IllegalArgumentException.class, () -> it.tryCountCyclePrefix(0, Long.MAX_VALUE)));
            // Retrying must skip only the remaining 4 elements (2 for start + 2 for end) and emit [7, 8, 9].
            assertEquals(List.of(7, 8, 9), Stream.of(it).limit(3).toList());
        }
    }

    // -------------------------------------------------------------------------
    // #147 & #409: parallelZip close ordering (cancelUncompletedThreads=true) and
    //              zipFunction failure stopping waiting sibling worker
    // -------------------------------------------------------------------------

    @Test
    @Timeout(30)
    void parallelZipCancelUncompletedThreadsStopsWaitingSiblingWorkerBeforeCancel() throws Exception {
        for (int round = 0; round < 20; round++) {
            final List<Thread> workers = new CopyOnWriteArrayList<>();
            final CountDownLatch insidePull = new CountDownLatch(1);
            final AtomicInteger pulls = new AtomicInteger();
            final Iterator<Integer> first = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    final int value = pulls.incrementAndGet();
                    if (value == 1) {
                        insidePull.countDown();
                        try {
                            Thread.sleep(5_000);
                        } catch (final InterruptedException e) {
                            // Return immediately on cancelAll(true) so synchronized(canPull) is released
                            // while iterator.closeResource() is still running.
                            Thread.currentThread().interrupt();
                        }
                    }
                    return value;
                }
            };
            final Iterator<Integer> second = List.of(10, 20, 30, 40).iterator();

            try (ExecutorService caller = Executors.newSingleThreadExecutor();
                 ExecutorService pool = Executors.newFixedThreadPool(2, command -> {
                     final Thread t = new Thread(command);
                     workers.add(t);
                     return t;
                 })) {
                final AsyncExecutor executor = new AsyncExecutor(pool);
                final Stream<Integer> zip = Stream.parallelZip(first, second, Integer::sum, 2, true, executor);
                final Future<Boolean> pending = caller.submit(zip.iteratorEx()::hasNext);
                try (zip) {
                    assertTrue(insidePull.await(5, TimeUnit.SECONDS));
                    awaitThreadState(workers, Thread.State.BLOCKED);
                }
                assertFalse(pending.get(5, TimeUnit.SECONDS));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(1, pulls.get(), "Sibling worker claimed another tuple while closeResource was cancelling");
            }
        }
    }

    @Test
    @Timeout(30)
    void parallelZipFunctionFailureStopsWaitingSiblingWorker() throws Exception {
        final List<Thread> workers = new CopyOnWriteArrayList<>();
        final CountDownLatch inZipFunction = new CountDownLatch(1);
        final CountDownLatch inSecondPull = new CountDownLatch(1);
        final CountDownLatch throwNow = new CountDownLatch(1);
        final CountDownLatch releaseSecondPull = new CountDownLatch(1);
        final AtomicInteger pulls = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("zip failure");

        final Iterator<Integer> first = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                final int value = pulls.incrementAndGet();
                if (value == 2) {
                    inSecondPull.countDown();
                    await(releaseSecondPull);
                }
                return value;
            }
        };
        final Iterator<Integer> second = List.of(10, 20, 30, 40, 50).iterator();

        try (ExecutorService caller = Executors.newSingleThreadExecutor();
             ExecutorService pool = Executors.newFixedThreadPool(3, command -> {
                 final Thread t = new Thread(command);
                 workers.add(t);
                 return t;
             })) {
            final AsyncExecutor executor = new AsyncExecutor(pool);
            try (Stream<Integer> zip = Stream.parallelZip(first, second, (a, b) -> {
                if (a == 1) {
                    inZipFunction.countDown();
                    await(throwNow);
                    throw failure;
                }
                return a + b;
            }, 3, false, executor)) {
                // Traverse via iteratorEx() so failure is observed without closing zip first;
                // ParallelZipWorker.next()'s own canPull.setFalse() must stop worker 3.
                final Future<Boolean> pending = caller.submit(zip.iteratorEx()::hasNext);
                try {
                    assertTrue(inZipFunction.await(5, TimeUnit.SECONDS));
                    assertTrue(inSecondPull.await(5, TimeUnit.SECONDS));
                    // Worker 1 is in zipFunction, worker 2 holds synchronized(canPull), worker 3 is BLOCKED on canPull.
                    awaitThreadState(workers, Thread.State.BLOCKED);
                    // Let worker 1 throw in zipFunction and clear canPull before worker 2 releases synchronized(canPull).
                    throwNow.countDown();
                    final ExecutionException ex = assertThrows(ExecutionException.class, () -> pending.get(5, TimeUnit.SECONDS));
                    assertSame(failure, ex.getCause());
                } finally {
                    throwNow.countDown();
                    releaseSecondPull.countDown();
                }
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                // Worker 3 must observe canPull.isFalse() after worker 2 releases the lock and never claim tuple 3.
                assertEquals(2, pulls.get());
            }
        }
    }

    // -------------------------------------------------------------------------
    // #193: SymmetricDifferenceIterator overrides closeResource()
    // -------------------------------------------------------------------------

    @Test
    void symmetricDifferenceIteratorCloseResourceClosesUnderlyingCursor() {
        try (Stream<Integer> diff = Stream.of(1, 2, 3).symmetricDifference(List.of(2, 4))) {
            final ObjIteratorEx<Integer> it = diff.iteratorEx();
            assertTrue(it.hasNext());
            it.closeResource();
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
        }
    }

    // -------------------------------------------------------------------------
    // #194: groupRightSide & mergeJoinRows check cancellation in finisher & after key extraction
    // -------------------------------------------------------------------------

    @Test
    void groupRightSideStopsFinisherPassAndDownstreamAfterKeyExtractorClose() {
        // 1. Close inside non-identity finisher stops remaining groups and skips collectedGroups() callbacks.
        final AtomicReference<Stream<Integer>> ref = new AtomicReference<>();
        final AtomicInteger supplierCalls = new AtomicInteger();
        final AtomicInteger finisherCalls = new AtomicInteger();
        final Collector<Integer, List<Integer>, Integer> collector = new Collector<>() {
            @Override
            public Supplier<List<Integer>> supplier() {
                return () -> {
                    supplierCalls.incrementAndGet();
                    return new ArrayList<>();
                };
            }

            @Override
            public BiConsumer<List<Integer>, Integer> accumulator() {
                return List::add;
            }

            @Override
            public BinaryOperator<List<Integer>> combiner() {
                return (l, r) -> {
                    l.addAll(r);
                    return l;
                };
            }

            @Override
            public Function<List<Integer>, Integer> finisher() {
                return list -> {
                    if (finisherCalls.incrementAndGet() == 1) {
                        ref.get().close();
                    }
                    return list.size();
                };
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Set.of();
            }
        };

        try (Stream<Integer> joined = Stream.of(1, 2).groupJoin(List.of(1, 2, 3), k -> k, k -> k, collector, (l, d) -> l + d)) {
            ref.set(joined);
            final ObjIteratorEx<Integer> it = joined.iteratorEx();
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(1, finisherCalls.get(), "Remaining groups' finishers must not run after close");
            assertEquals(3, supplierCalls.get(), "collectedGroups() fallback must not run after finisher closed stream");
        }

        // 1b. Same finisher-close check with a Stream right-hand operand.
        finisherCalls.set(0);
        supplierCalls.set(0);
        try (Stream<Integer> joined = Stream.of(1, 2).groupJoin(Stream.of(1, 2, 3), k -> k, k -> k, collector, (l, d) -> l + d)) {
            ref.set(joined);
            final ObjIteratorEx<Integer> it = joined.iteratorEx();
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(1, finisherCalls.get(), "Remaining groups' finishers must not run after close");
            assertEquals(3, supplierCalls.get(), "collectedGroups() fallback must not run after finisher closed stream");
        }

        // 2. Close inside rightKeyExtractor stops before downstreamSupplier/downstreamAccumulator for that row.
        final AtomicReference<Stream<Integer>> keyCloseRef = new AtomicReference<>();
        final AtomicInteger accCalls = new AtomicInteger();
        final AtomicInteger supCalls = new AtomicInteger();
        final Collector<Integer, List<Integer>, List<Integer>> trackingCollector = Collector.of(() -> {
            supCalls.incrementAndGet();
            return new ArrayList<>();
        }, (list, item) -> {
            accCalls.incrementAndGet();
            list.add(item);
        }, (l, r) -> {
            l.addAll(r);
            return l;
        });

        try (Stream<Integer> joined = Stream.of(1).groupJoin(List.of(1, 2), k -> k, k -> {
            keyCloseRef.get().close();
            return k;
        }, trackingCollector, (l, list) -> l)) {
            keyCloseRef.set(joined);
            final ObjIteratorEx<Integer> it = joined.iteratorEx();
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(0, supCalls.get());
            assertEquals(0, accCalls.get());
        }

        // 3. mergeJoinRows: close inside rightKeyExtractor on duplicate key skips mergeFunction.
        final AtomicReference<Stream<Integer>> mergeRef = new AtomicReference<>();
        final AtomicInteger mergeCalls = new AtomicInteger();
        final AtomicInteger keyCalls = new AtomicInteger();
        try (Stream<Integer> joined = Stream.of(1).groupJoin(List.of(1, 1), k -> k, k -> {
            if (keyCalls.incrementAndGet() == 2) {
                mergeRef.get().close();
            }
            return k;
        }, (a, b) -> {
            mergeCalls.incrementAndGet();
            return a + b;
        }, (l, r) -> l)) {
            mergeRef.set(joined);
            final ObjIteratorEx<Integer> it = joined.iteratorEx();
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(0, mergeCalls.get());
        }
    }

    // -------------------------------------------------------------------------
    // #219: JoinIndex.load() waiter wakeup on close, cached failure, and interruption
    // -------------------------------------------------------------------------

    @Test
    @Timeout(30)
    void joinIndexWaiterWakesOnCloseBeforeOwnerReturns() throws Exception {
        final CountDownLatch ownerEntered = new CountDownLatch(1);
        final CountDownLatch releaseOwner = new CountDownLatch(1);
        final Stream<Integer> right = Stream.of(new Iterator<Integer>() {
            private int idx;

            @Override
            public boolean hasNext() {
                return idx < 2;
            }

            @Override
            public Integer next() {
                if (idx++ == 0) {
                    ownerEntered.countDown();
                    await(releaseOwner);
                }
                return idx;
            }
        });

        try (Stream<Integer> joined = Stream.of(1, 2).groupJoin(right, k -> k, k -> k, (l, list) -> l)) {
            final ObjIteratorEx<Integer> it = joined.iteratorEx();
            final AtomicReference<Throwable> ownerError = new AtomicReference<>();
            final AtomicReference<Throwable> waiterError = new AtomicReference<>();

            final Thread ownerThread = new Thread(() -> {
                try {
                    it.next();
                } catch (final Throwable t) {
                    ownerError.set(t);
                }
            });
            final Thread waiterThread = new Thread(() -> {
                try {
                    it.next();
                } catch (final Throwable t) {
                    waiterError.set(t);
                }
            });

            ownerThread.start();
            try {
                assertTrue(ownerEntered.await(5, TimeUnit.SECONDS));
                waiterThread.start();
                awaitThreadState(List.of(waiterThread), Thread.State.WAITING);

                // Close while owner is still blocked; waiter must wake immediately without waiting for releaseOwner.
                joined.close();
                waiterThread.join(5_000);
                assertFalse(waiterThread.isAlive(), "Waiter remained blocked after close()");
                assertInstanceOf(NoSuchElementException.class, waiterError.get());
            } finally {
                releaseOwner.countDown();
                ownerThread.join(5_000);
                waiterThread.join(5_000);
            }
            assertInstanceOf(NoSuchElementException.class, ownerError.get());
        }
    }

    @Test
    @Timeout(30)
    void joinIndexWaiterReceivesCachedOneShotFailure() throws Exception {
        final CountDownLatch ownerEntered = new CountDownLatch(1);
        final CountDownLatch releaseOwner = new CountDownLatch(1);
        final IllegalStateException failure = new IllegalStateException("one-shot right load failed");
        final Stream<Integer> right = Stream.of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                ownerEntered.countDown();
                await(releaseOwner);
                throw failure;
            }
        });

        try (Stream<Integer> joined = Stream.of(1, 2).groupJoin(right, k -> k, k -> k, (l, list) -> l)) {
            final ObjIteratorEx<Integer> it = joined.iteratorEx();
            final AtomicReference<Throwable> ownerError = new AtomicReference<>();
            final AtomicReference<Throwable> waiterError = new AtomicReference<>();

            final Thread ownerThread = new Thread(() -> {
                try {
                    it.next();
                } catch (final Throwable t) {
                    ownerError.set(t);
                }
            });
            final Thread waiterThread = new Thread(() -> {
                try {
                    it.next();
                } catch (final Throwable t) {
                    waiterError.set(t);
                }
            });

            ownerThread.start();
            try {
                assertTrue(ownerEntered.await(5, TimeUnit.SECONDS));
                waiterThread.start();
                awaitThreadState(List.of(waiterThread), Thread.State.WAITING);
            } finally {
                releaseOwner.countDown();
                ownerThread.join(5_000);
                waiterThread.join(5_000);
            }
            assertSame(failure, ownerError.get());
            assertSame(failure, waiterError.get());
        }
    }

    @Test
    @Timeout(30)
    void joinIndexWaiterInterruptionRestoresFlagAndLeavesOwnerAndSiblingHealthy() throws Exception {
        final CountDownLatch ownerEntered = new CountDownLatch(1);
        final CountDownLatch releaseOwner = new CountDownLatch(1);
        final Stream<Integer> right = Stream.of(new Iterator<Integer>() {
            private int idx;

            @Override
            public boolean hasNext() {
                return idx < 2;
            }

            @Override
            public Integer next() {
                if (idx++ == 0) {
                    ownerEntered.countDown();
                    await(releaseOwner);
                }
                return 1;
            }
        });

        try (Stream<Integer> joined = Stream.of(1, 1, 1, 1).groupJoin(right, k -> k, k -> k, (l, list) -> l * 10 + list.size())) {
            final ObjIteratorEx<Integer> it = joined.iteratorEx();
            final AtomicReference<Integer> ownerResult = new AtomicReference<>();
            final AtomicReference<Throwable> interruptedError = new AtomicReference<>();
            final AtomicBoolean interruptFlagPreserved = new AtomicBoolean();
            final AtomicReference<Integer> siblingResult = new AtomicReference<>();

            final Thread ownerThread = new Thread(() -> ownerResult.set(it.next()));
            final Thread interruptedWaiter = new Thread(() -> {
                try {
                    it.next();
                } catch (final Throwable t) {
                    interruptedError.set(t);
                    interruptFlagPreserved.set(Thread.currentThread().isInterrupted());
                }
            });
            final Thread siblingWaiter = new Thread(() -> siblingResult.set(it.next()));

            ownerThread.start();
            try {
                assertTrue(ownerEntered.await(5, TimeUnit.SECONDS));
                interruptedWaiter.start();
                awaitThreadState(List.of(interruptedWaiter), Thread.State.WAITING);
                siblingWaiter.start();
                awaitThreadState(List.of(siblingWaiter), Thread.State.WAITING);

                // Interrupt only one waiter; owner and sibling waiter must remain unaffected.
                interruptedWaiter.interrupt();
                interruptedWaiter.join(5_000);
                assertFalse(interruptedWaiter.isAlive());
                assertInstanceOf(UncheckedInterruptedException.class, interruptedError.get());
                assertTrue(interruptFlagPreserved.get(), "Interrupted flag must be restored");
            } finally {
                releaseOwner.countDown();
                ownerThread.join(5_000);
                siblingWaiter.join(5_000);
            }
            assertEquals(12, ownerResult.get());
            assertEquals(12, siblingResult.get());
        }
    }

    // -------------------------------------------------------------------------
    // #220: fullJoin(Stream)/rightJoin(Stream) reuse completed snapshot after rightKeyExtractor failure
    // -------------------------------------------------------------------------

    @Test
    void fullJoinAndRightJoinStreamReuseCompletedSnapshotAfterRightKeyExtractorFailure() {
        for (final boolean full : new boolean[] { true, false }) {
            final AtomicInteger rightReads = new AtomicInteger();
            final AtomicInteger rightCloses = new AtomicInteger();
            final AtomicInteger keyCalls = new AtomicInteger();
            final IllegalArgumentException keyFailure = new IllegalArgumentException("right key failed");

            final Stream<Integer> right = Stream.of(List.of(2, 3).iterator()).peek(v -> rightReads.incrementAndGet()).onClose(rightCloses::incrementAndGet);
            final Function<Integer, Integer> rightKey = v -> {
                if (keyCalls.incrementAndGet() == 1) {
                    throw keyFailure;
                }
                return v;
            };

            final Stream<Integer> left = Stream.of(1, 2);
            try (Stream<String> joined = full ? left.fullJoin(right, k -> k, rightKey, (l, r) -> l + ":" + r)
                    : left.rightJoin(right, k -> k, rightKey, (l, r) -> l + ":" + r)) {
                final ObjIteratorEx<String> it = joined.iteratorEx();
                // Left row 1 triggers snapshot (reading and closing right stream), then rightKey fails.
                assertSame(keyFailure, assertThrows(IllegalArgumentException.class, it::next));
                assertEquals(2, rightReads.get());
                assertEquals(1, rightCloses.get());

                // Retrying reuses the completed snapshot without reopening the closed right stream.
                final List<String> rest = it.toList();
                assertEquals(List.of("2:2", "null:3"), rest);
                assertEquals(2, rightReads.get());
                assertEquals(1, rightCloses.get());
            }
        }

        // Single left row fails key extraction -> unmatched tail emits snapshotted right rows directly.
        for (final boolean full : new boolean[] { true, false }) {
            final AtomicInteger rightReads = new AtomicInteger();
            final AtomicInteger rightCloses = new AtomicInteger();
            final IllegalArgumentException keyFailure = new IllegalArgumentException("single left row key failure");

            final Stream<Integer> right = Stream.of(List.of(2, 3).iterator()).peek(v -> rightReads.incrementAndGet()).onClose(rightCloses::incrementAndGet);
            final Stream<Integer> left = Stream.of(1);
            try (Stream<String> joined = full ? left.fullJoin(right, k -> k, v -> {
                throw keyFailure;
            }, (l, r) -> l + ":" + r) : left.rightJoin(right, k -> k, v -> {
                throw keyFailure;
            }, (l, r) -> l + ":" + r)) {
                final ObjIteratorEx<String> it = joined.iteratorEx();
                assertSame(keyFailure, assertThrows(IllegalArgumentException.class, it::next));
                // No left rows remain; unmatched tail uses the already completed snapshot.
                assertEquals(List.of("null:2", "null:3"), it.toList());
                assertEquals(2, rightReads.get());
                assertEquals(1, rightCloses.get());
            }
        }
    }

    // -------------------------------------------------------------------------
    // #238: innerJoin, leftJoin, and merge groupJoin accept parallel right stream directly
    // -------------------------------------------------------------------------

    @Test
    void innerLeftAndMergeGroupJoinReadParallelRightStreamDirectlyAndCloseOnce() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> right1 = Stream.of(2, 2, 3).parallel(2).onClose(closes::incrementAndGet);
        assertEquals(List.of("2:2", "2:2"), Stream.of(1, 2).innerJoin(right1, k -> k, k -> k, (l, r) -> l + ":" + r).toList());
        assertEquals(1, closes.get());

        final Stream<Integer> right2 = Stream.of(2, 3).parallel(2).onClose(closes::incrementAndGet);
        assertEquals(List.of("1:null", "2:2"), Stream.of(1, 2).leftJoin(right2, k -> k, k -> k, (l, r) -> l + ":" + r).toList());
        assertEquals(2, closes.get());

        final Stream<Integer> right3 = Stream.of(2, 2, 3).parallel(2).onClose(closes::incrementAndGet);
        assertEquals(List.of("1:null", "2:4"), Stream.of(1, 2).groupJoin(right3, k -> k, k -> k, Integer::sum, (l, r) -> l + ":" + r).toList());
        assertEquals(3, closes.get());
    }

    // -------------------------------------------------------------------------
    // #266: startBuffered clears hasMore on cancelled early return
    // -------------------------------------------------------------------------

    @Test
    void startBufferedCancelledEarlyReturnSetsHasMoreFalse() {
        final MutableBoolean hasMore = MutableBoolean.of(true);
        final ObjIteratorEx.BufferedIterator<Integer> iter = Stream.startBuffered(List.of(List.of(1, 2).iterator()), 1, new ArrayBlockingQueue<>(4), false,
                null, hasMore, true, () -> true);
        assertFalse(iter.hasNext());
        assertTrue(hasMore.isFalse());
    }

    // -------------------------------------------------------------------------
    // S10 #1a: parallelConcatIterators stop-flag propagation hook
    // -------------------------------------------------------------------------

    @Test
    @Timeout(30)
    void parallelConcatIteratorsSourceStoppedPropagatesAcrossStartupCloseFailureAndInterrupt() throws Exception {
        // 1. Already-stopped flag at deferred startup returns empty without starting workers.
        {
            final MutableBoolean sourceStopped = MutableBoolean.of(true);
            final AtomicInteger probes = new AtomicInteger();
            final Iterator<Integer> neverRead = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    probes.incrementAndGet();
                    return true;
                }

                @Override
                public Integer next() {
                    probes.incrementAndGet();
                    return 1;
                }
            };
            try (Stream<Integer> s = Stream.parallelConcatIterators(List.of(neverRead), 1, 4, true, null, sourceStopped)) {
                assertEquals(List.of(), s.toList());
            }
            assertEquals(0, probes.get());
        }

        // 2. Closing before traversal sets sourceStopped without starting workers.
        {
            final MutableBoolean sourceStopped = MutableBoolean.of(false);
            try (Stream<Integer> s = Stream.parallelConcatIterators(List.of(List.of(1, 2).iterator()), 1, 4, true, null, sourceStopped)) {
                assertTrue(sourceStopped.isFalse());
            }
            assertTrue(sourceStopped.isTrue());
        }

        // 3. Closing an active stream sets sourceStopped BEFORE future.cancelAll(true) interrupts workers.
        {
            final MutableBoolean sourceStopped = MutableBoolean.of(false);
            final CountDownLatch workerEntered = new CountDownLatch(1);
            final CountDownLatch workerInterrupted = new CountDownLatch(1);
            final AtomicBoolean stoppedBeforeCancel = new AtomicBoolean();
            final Iterator<Integer> blocking = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    workerEntered.countDown();
                    try {
                        Thread.sleep(5_000);
                    } catch (final InterruptedException e) {
                        stoppedBeforeCancel.set(sourceStopped.isTrue());
                        workerInterrupted.countDown();
                        Thread.currentThread().interrupt();
                    }
                    return 1;
                }
            };
            try (ExecutorService caller = Executors.newSingleThreadExecutor();
                 ExecutorService pool = Executors.newSingleThreadExecutor()) {
                final Stream<Integer> s = Stream.parallelConcatIterators(List.of(blocking), 1, 4, true, new AsyncExecutor(pool), sourceStopped);
                final Future<Boolean> pending = caller.submit(s.iteratorEx()::hasNext);
                try (s) {
                    assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
                }
                assertFalse(pending.get(5, TimeUnit.SECONDS));
                assertTrue(sourceStopped.isTrue());
                assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS));
                assertTrue(stoppedBeforeCancel.get(), "sourceStopped must be set before future.cancelAll(true)");
            }
        }

        // 4. Worker Throwable sets sourceStopped immediately even if caller abandons iterator() without stream.close().
        {
            final MutableBoolean sourceStopped = MutableBoolean.of(false);
            final IllegalStateException boom = new IllegalStateException("worker boom");
            final Iterator<Integer> failing = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    throw boom;
                }

                @Override
                public Integer next() {
                    throw new NoSuchElementException();
                }
            };
            final Stream<Integer> s = Stream.parallelConcatIterators(List.of(failing), 1, 4, true, null, sourceStopped);
            try {
                final ObjIteratorEx<Integer> it = s.iteratorEx();
                assertSame(boom, assertThrows(IllegalStateException.class, it::hasNext));
                assertTrue(sourceStopped.isTrue());
            } finally {
                s.close();
            }
        }

        // 5. Mid-submission RejectedExecutionException sets sourceStopped BEFORE cancelling already-submitted workers.
        {
            final MutableBoolean sourceStopped = MutableBoolean.of(false);
            final CountDownLatch workerStarted = new CountDownLatch(1);
            final CountDownLatch workerInterrupted = new CountDownLatch(1);
            final AtomicBoolean stoppedBeforeCancel = new AtomicBoolean();
            final Iterator<Integer> blockingFirst = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    workerStarted.countDown();
                    try {
                        Thread.sleep(5_000);
                    } catch (final InterruptedException e) {
                        stoppedBeforeCancel.set(sourceStopped.isTrue());
                        workerInterrupted.countDown();
                        Thread.currentThread().interrupt();
                    }
                    return 1;
                }
            };
            try (ExecutorService single = Executors.newSingleThreadExecutor()) {
                final AtomicInteger submissions = new AtomicInteger();
                final AsyncExecutor rejectingSecond = new AsyncExecutor((Executor) command -> {
                    if (submissions.incrementAndGet() == 1) {
                        single.execute(command);
                        await(workerStarted);
                    } else {
                        throw new RejectedExecutionException("reject second worker");
                    }
                });
                try (Stream<Integer> s = Stream.parallelConcatIterators(List.of(blockingFirst, List.of(2).iterator()), 2, 4, true, rejectingSecond,
                        sourceStopped)) {
                    assertThrows(RejectedExecutionException.class, s::toList);
                }
                assertTrue(sourceStopped.isTrue());
                assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS));
                assertTrue(stoppedBeforeCancel.get(), "sourceStopped must be set before future.cancelAll(true)");
            }
        }

        // 6. Consumer InterruptedException in BufferedIterator.hasNext() sets sourceStopped even without stream.close().
        {
            final MutableBoolean sourceStopped = MutableBoolean.of(false);
            final CountDownLatch workerEntered = new CountDownLatch(1);
            final CountDownLatch releaseWorker = new CountDownLatch(1);
            final Iterator<Integer> stalled = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    workerEntered.countDown();
                    try {
                        releaseWorker.await(5, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return false;
                }

                @Override
                public Integer next() {
                    throw new NoSuchElementException();
                }
            };
            try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
                final Stream<Integer> s = Stream.parallelConcatIterators(List.of(stalled), 1, 4, true, new AsyncExecutor(pool), sourceStopped);
                final ObjIteratorEx<Integer> it = s.iteratorEx();
                final AtomicReference<Throwable> thrown = new AtomicReference<>();
                final Thread consumer = new Thread(() -> {
                    try {
                        it.hasNext();
                    } catch (final Throwable t) {
                        thrown.set(t);
                    }
                });
                try {
                    consumer.start();
                    assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
                    awaitThreadState(List.of(consumer), Thread.State.TIMED_WAITING);
                    consumer.interrupt();
                    consumer.join(5_000);
                    assertFalse(consumer.isAlive());
                    assertInstanceOf(UncheckedInterruptedException.class, thrown.get());
                    assertTrue(sourceStopped.isTrue());
                } finally {
                    releaseWorker.countDown();
                    s.close();
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // S8 #2: skipLast behind retained skip/limit preserves cursor position
    // -------------------------------------------------------------------------

    @Test
    void skipLastBehindRetainedSkipAndLimitPreservesCursorPosition() {
        // skipLast(4).skip(2) without buffered deque
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4).skip(2)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(1_500L, Stream.of(it).limit(1_500).count());
            assertEquals(502, it.next());
            assertEquals(3_493L, Stream.of(it).count());
        }

        // skipLast(4).skip(2) with pre-buffered deque
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4).skip(2)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(2, it.next());
            assertEquals(1_500L, Stream.of(it).limit(1_500).count());
            assertEquals(503, it.next());
            assertEquals(3_492L, Stream.of(it).count());
        }

        // skipLast(4).limit(3_000) with partial consumption (bound < remaining)
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4).limit(3_000)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(1_500L, Stream.of(it).limit(1_500).count());
            assertEquals(500, it.next());
            assertEquals(1_499L, Stream.of(it).count());
        }

        // skipLast(4).limit(3_000) with pre-buffered deque
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4).limit(3_000)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(0, it.next());
            assertEquals(1_500L, Stream.of(it).limit(1_500).count());
            assertEquals(501, it.next());
            assertEquals(1_498L, Stream.of(it).count());
        }

        // skipLast(4).skip(2).limit(3_000) with partial consumption
        try (Stream<Integer> s = IntStream.range(0, 1_000).boxed().cycled(5).skipLast(4).skip(2).limit(3_000)) {
            final Iterator<Integer> it = s.iterator();
            assertEquals(1_500L, Stream.of(it).limit(1_500).count());
            assertEquals(502, it.next());
            assertEquals(1_499L, Stream.of(it).count());
        }

        // Full consumption of limit (bound == remaining) preserves exact array-cycle tail lookahead position.
        for (final boolean boxFirst : new boolean[] { false, true }) {
            final Stream<Integer> cycle = boxFirst ? Stream.of(11, 22, 33).cycled(Long.MAX_VALUE) : IntStream.of(11, 22, 33).cycled(Long.MAX_VALUE).boxed();
            final ObjIteratorEx<Integer> retained = cycle.iteratorEx();
            try (Stream<Integer> result = cycle.skipLast(4).skip(Long.MAX_VALUE).limit(11)) {
                assertEquals(11L, result.iteratorEx().tryCountCyclePrefix(0, Long.MAX_VALUE));
                assertEquals(22, retained.next());
            }
        }
    }

    // -------------------------------------------------------------------------
    // S8 #3: Stream.defer & ObjIteratorEx.defer propagate cursor retention across non-BoundCursor stages
    // -------------------------------------------------------------------------

    @Test
    void deferredCycleRetentionPropagatesThroughNonBoundStagesAndNestedDefer() {
        // defer(...).indexed()
        try (Stream<Indexed<Integer>> s = Stream.defer(() -> Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2)).indexed()) {
            final ObjIteratorEx<Indexed<Integer>> it = s.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(Indexed.of(4, 3L), it.next());
            assertEquals(6L, it.count());
        }

        // defer(...).appendIfEmpty(List.of())
        try (Stream<Integer> s = Stream.defer(() -> Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2)).appendIfEmpty(List.of())) {
            final ObjIteratorEx<Integer> it = s.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(4, it.next());
            assertEquals(6L, it.count());
        }

        // defer(...).skipLast(1)
        try (Stream<Integer> s = Stream.defer(() -> Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2)).skipLast(1)) {
            final ObjIteratorEx<Integer> it = s.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(4, it.next());
            assertEquals(5L, it.count());
        }

        // defer(...).mapFirst(x -> x)
        try (Stream<Integer> s = Stream.defer(() -> Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2)).mapFirst(x -> x)) {
            final ObjIteratorEx<Integer> it = s.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(4, it.next());
            assertEquals(6L, it.count());
        }

        // nested defer(() -> defer(() -> cycle).indexed())
        try (Stream<Indexed<Integer>> s = Stream.defer(() -> Stream.defer(() -> Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2)).indexed())) {
            final ObjIteratorEx<Indexed<Integer>> it = s.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(Indexed.of(4, 3L), it.next());
            assertEquals(6L, it.count());
        }

        // Direct ObjIteratorEx.defer wrapping an unexposed cycle cursor behind indexed()
        try (Stream<Integer> rawCycle = Stream.of(List.of(1, 2, 3, 4, 5).iterator()).cycled(2);
             Stream<Indexed<Integer>> s = Stream.of(ObjIteratorEx.defer(() -> IteratorStream.suppliedInput(rawCycle))).indexed()) {
            final ObjIteratorEx<Indexed<Integer>> it = s.iteratorEx();
            assertEquals(3L, Stream.of(it).limit(3).count());
            assertEquals(Indexed.of(4, 3L), it.next());
            assertEquals(6L, it.count());
        }
    }

    // -------------------------------------------------------------------------
    // S8 #4: UnboundedCycleIterator.tryCountCyclePrefix preserves retained cursor when first hook closes owner
    // -------------------------------------------------------------------------

    @Test
    void retainedUnboundedCyclePreservesCursorWhenFirstHookClosesOwner() {
        // Case 1a: mapFirst closes cycled over a deferred large range (stops input after committed first element)
        {
            final AtomicReference<Stream<Long>> cycledRef = new AtomicReference<>();
            final Stream<Long> mapped = Stream.defer(() -> LongStream.range(0, Integer.MAX_VALUE + 10L).boxed()).mapFirst(v -> {
                cycledRef.get().close();
                return v + 100L;
            });
            final Stream<Long> cycled = mapped.cycled();
            cycledRef.set(cycled);
            try (cycled) {
                final ObjIteratorEx<Long> it = cycled.iteratorEx();
                assertEquals(1_025L, Stream.of(it).limit(1_025).count());
                assertTrue(it.hasNext());
                assertEquals(100L, it.next());
                assertEquals(100L, it.next());
            }
        }

        // Case 1b: mapFirst closes cycled over a direct large range
        {
            final AtomicReference<Stream<Long>> cycledRef = new AtomicReference<>();
            final Stream<Long> mapped = LongStream.range(0, Integer.MAX_VALUE + 10L).boxed().mapFirst(v -> {
                cycledRef.get().close();
                return v + 100L;
            });
            final Stream<Long> cycled = mapped.cycled();
            cycledRef.set(cycled);
            try (cycled) {
                final ObjIteratorEx<Long> it = cycled.iteratorEx();
                assertEquals(1_025L, Stream.of(it).limit(1_025).count());
                assertTrue(it.hasNext());
                assertEquals(1_025L, it.next());
            }
        }

        // Case 2a: mapFirst closes ONLY upstream mapped over a direct large range (cycled stays open)
        {
            final AtomicReference<Stream<Long>> mappedRef = new AtomicReference<>();
            final Stream<Long> mapped = LongStream.range(0, Integer.MAX_VALUE + 10L).boxed().mapFirst(v -> {
                mappedRef.get().close();
                return v + 100L;
            });
            mappedRef.set(mapped);
            try (Stream<Long> cycled = mapped.cycled()) {
                final ObjIteratorEx<Long> it = cycled.iteratorEx();
                assertEquals(1_025L, Stream.of(it).limit(1_025).count());
                assertTrue(it.hasNext());
                assertEquals(1_025L, it.next());
            }
        }

        // Case 2b: mapFirst closes ONLY upstream mapped over a deferred large range (replays committed first element)
        {
            final AtomicReference<Stream<Long>> mappedRef = new AtomicReference<>();
            final Stream<Long> mapped = Stream.defer(() -> LongStream.range(0, Integer.MAX_VALUE + 10L).boxed()).mapFirst(v -> {
                mappedRef.get().close();
                return v + 100L;
            });
            mappedRef.set(mapped);
            try (Stream<Long> cycled = mapped.cycled()) {
                final ObjIteratorEx<Long> it = cycled.iteratorEx();
                assertEquals(1_025L, cycled.limit(1_025).count());
                assertTrue(it.hasNext());
                assertEquals(100L, it.next());
                assertEquals(100L, it.next());
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static ObjIteratorEx<Integer> knownSizeIterator(final int allowedReads) {
        return new ObjIteratorEx<>() {
            private int remaining = 5;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                if (remaining > 5 - allowedReads) {
                    remaining--;
                    return 5 - remaining;
                }
                throw new AssertionError("remaining count is already known");
            }

            @Override
            public void advance(final long n) {
                remaining -= (int) Math.min(n, remaining);
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public long count() {
                final int total = remaining;
                remaining = 0;
                return total;
            }
        };
    }

    private static ObjIteratorEx<Event> eventIterator(final int limit, final Runnable onFirstNext) {
        return new ObjIteratorEx<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                return cursor < limit;
            }

            @Override
            public Event next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                final int index = cursor++;
                if (index == 0 && onFirstNext != null) {
                    onFirstNext.run();
                }
                return new Event(1 + 5L * index);
            }
        };
    }

    private static void await(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static void awaitThreadState(final List<Thread> threads, final Thread.State expected) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (threads.stream().noneMatch(t -> t.getState() == expected) && System.nanoTime() - deadline < 0) {
            LockSupport.parkNanos(200_000);
        }
        assertTrue(threads.stream().anyMatch(t -> t.getState() == expected), "Expected a thread to reach " + expected);
    }

    private record Event(long time) {
    }
}
