package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ContinuableFutureDeepCancellationReview20261011Test extends TestBase {
    private static final Executor HOLD_TASKS = task -> {
    };

    @Test
    public void cancellationTraversesDeepAsyncChainsWithoutOverflow() {
        final List<ContinuableFuture<Integer>> stages = pendingChain(20_000);
        assertTrue(assertDoesNotThrow(() -> stages.getLast().cancelAll(false)));
        assertTrue(stages.stream().allMatch(ContinuableFuture::isCancelled));
    }

    @Test
    public void cancellationTraversesMixedLazyDelayedAndAsyncStages() {
        final ContinuableFuture<Integer> source = ContinuableFuture.call(() -> 0, HOLD_TASKS);
        ContinuableFuture<Integer> stage = source;

        for (int i = 0; i < 20_000; i++) {
            final ContinuableFuture<Integer> mapped = stage.map(value -> value + 1).thenUse(HOLD_TASKS);
            stage = (i % 2 == 0 ? mapped : mapped.thenDelay(1, TimeUnit.DAYS)).thenCallAsync(value -> value);
        }

        assertTrue(stage.cancelAll(false));
        assertTrue(source.isCancelled());
        assertTrue(stage.isAllCancelled());
    }

    @Test
    public void distinctWrappersOfOneTaskCancelAndProbeItOnce() {
        final AtomicInteger cancellations = new AtomicInteger();
        final AtomicInteger probes = new AtomicInteger();
        final FutureTask<Integer> shared = new FutureTask<>(() -> 1) {
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) {
                cancellations.incrementAndGet();
                return super.cancel(mayInterruptIfRunning);
            }

            @Override
            public boolean isCancelled() {
                probes.incrementAndGet();
                return super.isCancelled();
            }
        };
        final ContinuableFuture<Integer> left = ContinuableFuture.wrap(shared).thenUse(HOLD_TASKS).thenCallAsync(value -> value);
        final ContinuableFuture<Integer> right = ContinuableFuture.wrap(shared).map(value -> value * 2);
        final ContinuableFuture<Integer> joined = left.callAsyncAfterBoth(right, Integer::sum);

        assertTrue(joined.cancelAll(false));
        assertEquals(1, cancellations.get());
        probes.set(0);
        assertTrue(joined.isAllCancelled());
        assertEquals(1, probes.get());

        assertFalse(joined.cancelAll(false), "A second traversal must see the task's current cancellation result");
        assertEquals(2, cancellations.get());
    }

    @Test
    public void sharedViewsCancelTheirSourceOnceAndSettleBothDelayWindows() {
        final AtomicInteger visits = new AtomicInteger();
        final ContinuableFuture<Integer> source = new ContinuableFuture<>(CompletableFuture.completedFuture(1), null, HOLD_TASKS) {
            @Override
            public boolean cancelAll(final boolean mayInterruptIfRunning) {
                visits.incrementAndGet();
                return super.cancelAll(mayInterruptIfRunning);
            }
        };
        final ContinuableFuture<Integer> left = source.map(value -> value * 2).thenDelay(1, TimeUnit.DAYS);
        final ContinuableFuture<Integer> right = source.thenUse(HOLD_TASKS).thenDelay(1, TimeUnit.DAYS);
        final ContinuableFuture<Integer> joined = left.callAsyncAfterBoth(right, Integer::sum);

        assertFalse(joined.cancelAll(true));
        assertEquals(1, visits.get());
        assertTrue(left.isCancelled());
        assertTrue(right.isCancelled());
        assertTrue(joined.isCancelled());
        assertFalse(source.isCancelled());
        assertFalse(joined.isAllCancelled());
    }

    @Test
    public void adjacentWindowsProbeOnePendingSourceAndCancelWithoutRecursiveCalls() {
        final AtomicInteger probes = new AtomicInteger();
        final ContinuableFuture<Integer> source = new ContinuableFuture<>(new FutureTask<>(() -> 1), null, HOLD_TASKS) {
            @Override
            public boolean isCancelled() {
                probes.incrementAndGet();
                return super.isCancelled();
            }
        };
        ContinuableFuture<Integer> current = source;

        for (int i = 0; i < 20_000; i++) {
            current = current.thenDelay(1, TimeUnit.DAYS).map(value -> value + 1);
            // Keep this regression bounded even if the implementation starts walking the entire chain again.
            assertTrue(probes.get() <= 4 * (i + 1));
        }

        final ContinuableFuture<Integer> stage = current;
        assertFalse(stage.isDone());
        assertFalse(stage.isCancelled());
        assertThrows(TimeoutException.class, () -> stage.get(0, TimeUnit.NANOSECONDS));
        assertTrue(stage.cancel(false));
        assertTrue(stage.isAllCancelled());
        assertTrue(source.isCancelled());
        assertThrows(CancellationException.class, stage::get);
    }

    @Test
    public void pollingAdvancesAcrossSharedWindowsWithoutMappingOrCancellingOtherBranches() throws Exception {
        final CompletableFuture<Integer> source = new CompletableFuture<>();
        final AtomicInteger calls = new AtomicInteger();
        ContinuableFuture<Integer> prefix = ContinuableFuture.wrap(source);
        for (int i = 0; i < 257; i++) {
            prefix = prefix.thenDelay(1, TimeUnit.NANOSECONDS);
        }

        final ContinuableFuture<Integer> mapped = prefix.map(value -> calls.incrementAndGet());
        final ContinuableFuture<Integer> left = mapped.thenDelay(1, TimeUnit.DAYS).thenDelay(1, TimeUnit.NANOSECONDS);
        final ContinuableFuture<Integer> right = mapped.thenUse(HOLD_TASKS).thenDelay(1, TimeUnit.DAYS);
        assertFalse(left.isDone());
        source.complete(7);
        assertEquals(7, prefix.get(10, TimeUnit.SECONDS));
        assertFalse(left.isDone());
        assertFalse(right.isDone());
        assertTrue(left.cancel(false));
        assertFalse(left.cancel(false));
        assertTrue(left.isCancelled());
        assertThrows(CancellationException.class, left::get);
        assertEquals(0, calls.get());

        assertFalse(right.isCancelled());
        assertThrows(TimeoutException.class, () -> right.get(0, TimeUnit.NANOSECONDS));
        assertEquals(1, calls.get());
        assertTrue(right.cancel(false));
        assertEquals(7, prefix.get(0, TimeUnit.NANOSECONDS));
    }

    @Test
    public void probingNewBranchesDoesNotAllocateAWindowArrayPerBranch() throws Exception {
        final java.lang.management.ThreadMXBean platform = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(platform instanceof com.sun.management.ThreadMXBean);
        final com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) platform;
        Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled() && bean.getCurrentThreadAllocatedBytes() >= 0);

        final CompletableFuture<Integer> source = new CompletableFuture<>();
        ContinuableFuture<Integer> prefix = ContinuableFuture.wrap(source);
        for (int i = 0; i < 2048; i++) {
            prefix = prefix.thenDelay(1, TimeUnit.NANOSECONDS);
        }

        final List<ContinuableFuture<Integer>> branches = new ArrayList<>();
        for (int i = 0; i < 65; i++) {
            branches.add(prefix.thenDelay(1, TimeUnit.DAYS));
        }

        // All branches still point at the first window. Settle the prefix separately
        // so the measured calls only advance the hints, without waiting for a timer.
        source.complete(1);
        assertEquals(1, prefix.get(10, TimeUnit.SECONDS));
        assertFalse(branches.getFirst().isDone());
        boolean done = false;
        final long before = bean.getCurrentThreadAllocatedBytes();
        for (int i = 1; i < branches.size(); i++) {
            done |= branches.get(i).isDone();
        }
        final long bytes = bean.getCurrentThreadAllocatedBytes() - before;
        assertFalse(done);
        assertTrue(bytes < 256 * 1024, "Polling copied the shared prefix, allocating " + bytes + " bytes");
    }

    @Test
    public void adjacentWindowsReapplyMappingsOncePerGetAndStopAtTheFirstFailure() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        ContinuableFuture<Integer> stage = ContinuableFuture.completed(0);
        for (int i = 0; i < 20_000; i++) {
            stage = stage.map(value -> {
                calls.incrementAndGet();
                return value + 1;
            }).thenDelay(1, TimeUnit.NANOSECONDS);
        }

        assertEquals(0, calls.get());
        assertEquals(20_000, stage.get());
        assertEquals(20_000, stage.get(0, TimeUnit.SECONDS));
        assertEquals(40_000, calls.get());
        assertTrue(stage.isDone());
        assertFalse(stage.cancel(false));

        final IOException problem = new IOException("upstream");
        final ContinuableFuture<Integer> failed = stage.<Integer> map(value -> {
            throw problem;
        }).thenDelay(1, TimeUnit.NANOSECONDS).<Integer> map(value -> {
            throw new AssertionError("mapper ran after a failure");
        }).thenDelay(1, TimeUnit.NANOSECONDS);
        assertSame(problem, assertThrows(ExecutionException.class, failed::get).getCause());
        assertEquals(60_000, calls.get());
    }

    @Test
    public void cancellingAnOpenWindowLeavesTheElapsedPrefixAvailable() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        final ContinuableFuture<Integer> prefix = ContinuableFuture.completed(1).thenDelay(1, TimeUnit.NANOSECONDS);
        assertEquals(1, prefix.get());
        final ContinuableFuture<Integer> stage = prefix.map(value -> calls.incrementAndGet()).thenDelay(1, TimeUnit.DAYS);

        assertThrows(TimeoutException.class, () -> stage.get(0, TimeUnit.NANOSECONDS));
        assertEquals(1, calls.get());
        assertTrue(stage.cancel(false));
        assertTrue(stage.isDone());
        assertTrue(stage.isCancelled());
        assertFalse(stage.isAllCancelled());
        assertThrows(CancellationException.class, stage::get);
        assertEquals(1, calls.get());
        assertEquals(1, prefix.get());
    }

    @Test
    public void statusTraversesDeepAsyncChainsWithoutOverflow() {
        final List<ContinuableFuture<Integer>> stages = pendingChain(20_000);
        stages.forEach(stage -> stage.cancel(false));
        assertTrue(assertDoesNotThrow(() -> stages.getLast().isAllCancelled()));
    }

    @Test
    public void repeatedUncancellableInputIsVisitedOnceAndDoesNotSkipLaterSiblings() {
        final AtomicInteger calls = new AtomicInteger();
        final ContinuableFuture<Integer> rejected = new ContinuableFuture<>(new FutureTask<>(() -> 1), null, HOLD_TASKS) {
            @Override
            public boolean cancelAll(final boolean interrupt) {
                calls.incrementAndGet();
                return false;
            }
        };
        final ContinuableFuture<Integer> tail = ContinuableFuture.call(() -> 2, HOLD_TASKS);
        final ContinuableFuture<Integer> joined = new ContinuableFuture<>(new FutureTask<>(() -> 3), List.of(rejected, rejected, tail), HOLD_TASKS);

        assertFalse(joined.cancelAll(false));
        assertEquals(1, calls.get());
        assertTrue(tail.isCancelled());
    }

    @Test
    public void cancellationStillVisitsEveryBranchAndHonorsSubclassOverrides() {
        final AtomicInteger cancellations = new AtomicInteger();
        final AtomicInteger statuses = new AtomicInteger();
        final ContinuableFuture<Integer> custom = new ContinuableFuture<>(new FutureTask<>(() -> 1), null, HOLD_TASKS) {
            @Override
            public boolean cancelAll(final boolean interrupt) {
                cancellations.incrementAndGet();
                return super.cancelAll(interrupt);
            }

            @Override
            public boolean isAllCancelled() {
                statuses.incrementAndGet();
                return super.isAllCancelled();
            }
        };
        final ContinuableFuture<Integer> completed = ContinuableFuture.completed(1);
        final ContinuableFuture<Integer> left = new ContinuableFuture<>(new FutureTask<>(() -> 2), List.of(completed, custom), HOLD_TASKS);
        final ContinuableFuture<Integer> right = new ContinuableFuture<>(new FutureTask<>(() -> 3), List.of(custom), HOLD_TASKS);
        final ContinuableFuture<Integer> joined = new ContinuableFuture<>(new FutureTask<>(() -> 4), List.of(left, right), HOLD_TASKS);

        assertFalse(joined.cancelAll(false));
        assertTrue(custom.isCancelled());
        assertTrue(right.isCancelled());
        assertEquals(1, cancellations.get());
        assertTrue(right.isAllCancelled());
        assertEquals(1, statuses.get());
        assertFalse(joined.isAllCancelled());
        assertEquals(1, statuses.get(), "status checks must retain upstream-first short-circuiting");
    }

    private static List<ContinuableFuture<Integer>> pendingChain(final int count) {
        final List<ContinuableFuture<Integer>> stages = new ArrayList<>(count);
        ContinuableFuture<Integer> current = ContinuableFuture.call(() -> 0, HOLD_TASKS);
        stages.add(current);
        for (int i = 1; i < count; i++) {
            current = current.thenCallAsync(value -> value + 1);
            stages.add(current);
        }
        return stages;
    }
}
