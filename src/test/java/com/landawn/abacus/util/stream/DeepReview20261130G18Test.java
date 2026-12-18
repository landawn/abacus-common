package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.stream.StreamBase.LocalRunnable;

/**
 * Tests for the deep review of 2026-11-30, group G18 ({@code StreamBase}).
 */
public class DeepReview20261130G18Test extends TestBase {

    private static final int THREADS = 4;
    private static final int ELEMENTS = 1000;
    private static final long WAIT_SECONDS = 30;

    // ---- G18-1: an interrupt of the thread that waits for a parallel terminal operation stops the workers ----

    private interface ParallelTerminal {
        void run(Runnable perElement) throws Exception;
    }

    private static void awaitUninterruptibly(final CountDownLatch latch) {
        boolean interrupted = false;

        while (true) {
            try {
                latch.await();
                break;
            } catch (final InterruptedException e) {
                interrupted = true;
            }
        }

        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Waits until {@code waiter}, which was parked in {@code Future.get()} and has just been interrupted, has taken the
     * interrupt (the {@code InterruptedException} clears the flag) and is parked again, i.e. has handled it.
     */
    private static void awaitInterruptHandled(final Thread waiter) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);

        while (waiter.isAlive() && System.nanoTime() < deadline) {
            // Accept a successful observation once. A parked thread may wake between two state reads.
            if (!waiter.isInterrupted() && waiter.getState() == Thread.State.WAITING) {
                return;
            }

            Thread.yield();
        }

        throw new AssertionError("the waiting thread did not handle the interrupt");
    }

    private static void assertInterruptStopsWorkers(final String name, final ParallelTerminal terminal) throws Exception {
        final AtomicInteger processed = new AtomicInteger();
        final CountDownLatch allWorkersBusy = new CountDownLatch(THREADS);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        final AtomicBoolean interruptedAfterwards = new AtomicBoolean();

        final Runnable perElement = () -> {
            processed.incrementAndGet();
            allWorkersBusy.countDown();
            awaitUninterruptibly(release);
        };

        final Thread caller = new Thread(() -> {
            try {
                terminal.run(perElement);
            } catch (final Throwable e) {
                thrown.set(e);
            }

            interruptedAfterwards.set(Thread.currentThread().isInterrupted());
        }, "g18-caller-" + name);

        caller.setDaemon(true);
        caller.start();

        try {
            assertTrue(allWorkersBusy.await(WAIT_SECONDS, TimeUnit.SECONDS), name + ": the workers did not start");
            caller.interrupt();
            awaitInterruptHandled(caller);
        } finally {
            release.countDown();
        }

        caller.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertFalse(caller.isAlive(), name + ": the terminal operation did not return");
        assertTrue(thrown.get() instanceof UncheckedInterruptedException, name + ": " + thrown.get());
        assertTrue(thrown.get().getCause() instanceof InterruptedException, name + ": " + thrown.get().getCause());
        assertTrue(interruptedAfterwards.get(), name + ": the interrupt status must be kept");
        // Every worker was inside the action for one element when the caller was interrupted; none takes another one.
        assertEquals(THREADS, processed.get(), name + ": the workers went on after the caller was interrupted");
    }

    private static Integer[] elements() {
        final Integer[] a = new Integer[ELEMENTS];

        for (int i = 0; i < ELEMENTS; i++) {
            a[i] = i;
        }

        return a;
    }

    @Test
    public void testInterruptedParallelForEachStopsWorkers_iteratorStream() throws Exception {
        assertInterruptStopsWorkers("iterator forEach",
                perElement -> Stream.of(Arrays.asList(elements()).iterator()).parallel(THREADS).forEach(x -> perElement.run()));
    }

    @Test
    public void testInterruptedParallelForEachStopsWorkers_arrayStream() throws Exception {
        assertInterruptStopsWorkers("array forEach", perElement -> Stream.of(elements()).parallel(THREADS).forEach(x -> perElement.run()));
    }

    @Test
    public void testInterruptedParallelForEachWithOnCompleteStopsWorkers() throws Exception {
        final AtomicBoolean completed = new AtomicBoolean();

        assertInterruptStopsWorkers("iterator forEach(action, onComplete)",
                perElement -> Stream.of(Arrays.asList(elements()).iterator()).parallel(THREADS).forEach(x -> perElement.run(), () -> completed.set(true)));

        assertFalse(completed.get(), "onComplete must not run for an interrupted forEach");

        assertInterruptStopsWorkers("array forEach(action, onComplete)",
                perElement -> Stream.of(elements()).parallel(THREADS).forEach(x -> perElement.run(), () -> completed.set(true)));

        assertFalse(completed.get(), "onComplete must not run for an interrupted forEach");
    }

    @Test
    public void testInterruptedParallelCollectStopsWorkers() throws Exception {
        assertInterruptStopsWorkers("iterator collect",
                perElement -> Stream.of(Arrays.asList(elements()).iterator())
                        .parallel(THREADS)
                        .collect(ArrayList::new, (final List<Integer> list, final Integer x) -> {
                            perElement.run();
                            list.add(x);
                        }, List::addAll));

        assertInterruptStopsWorkers("array collect",
                perElement -> Stream.of(elements()).parallel(THREADS).collect(ArrayList::new, (final List<Integer> list, final Integer x) -> {
                    perElement.run();
                    list.add(x);
                }, List::addAll));
    }

    @Test
    public void testInterruptedParallelReduceAndMatchStopWorkers() throws Exception {
        assertInterruptStopsWorkers("iterator reduce", perElement -> Stream.of(Arrays.asList(elements()).iterator()).parallel(THREADS).reduce(0, (a, b) -> {
            perElement.run();
            return a + b;
        }, Integer::sum));

        assertInterruptStopsWorkers("array anyMatch", perElement -> Stream.of(elements()).parallel(THREADS).anyMatch(x -> {
            perElement.run();
            return false;
        }));
    }

    @Test
    public void testInterruptedParallelPrimitiveTerminalStopsWorkers() throws Exception {
        assertInterruptStopsWorkers("int forEach", perElement -> IntStream.range(0, ELEMENTS).parallel(THREADS).forEach(x -> perElement.run()));

        assertInterruptStopsWorkers("long iterator forEach",
                perElement -> LongStream.range(0, ELEMENTS).map(x -> x).parallel(THREADS).forEach(x -> perElement.run()));
    }

    /**
     * Runs {@code StreamBase.complete} on a new thread over an incomplete future, interrupts
     * the thread while it waits and lets {@code whileWaiting} look at the holder before the future is released.
     */
    private static Throwable interruptWhileCompleting(final Holder<Throwable> eHolder, final boolean checkedVariant, final Runnable whileWaiting,
            final AtomicBoolean interruptedAfterwards) throws Exception {
        final CountDownLatch waiting = new CountDownLatch(1);
        final CountDownLatch retried = new CountDownLatch(1);
        final AtomicReference<Throwable> thrown = new AtomicReference<>();

        // A second get() occurs only after complete has handled the interrupt. Its latch also makes
        // the recorded failure visible to whileWaiting without polling a transient thread state.
        final CompletableFuture<Void> future = new CompletableFuture<>() {
            @Override
            public Void get() throws InterruptedException, ExecutionException {
                if (waiting.getCount() == 0) {
                    retried.countDown();
                } else {
                    waiting.countDown();
                }

                return super.get();
            }
        };
        final List<ContinuableFuture<Void>> futureList = List.of(ContinuableFuture.wrap(future));

        final Thread waiter = new Thread(() -> {
            try {
                if (checkedVariant) {
                    StreamBase.complete(futureList, eHolder, (java.io.IOException) null);
                } else {
                    StreamBase.complete(futureList, eHolder);
                }
            } catch (final Throwable e) {
                thrown.set(e);
            }

            interruptedAfterwards.set(Thread.currentThread().isInterrupted());
        }, "g18-waiter");

        waiter.setDaemon(true);
        waiter.start();

        try {
            assertTrue(waiting.await(WAIT_SECONDS, TimeUnit.SECONDS));
            waiter.interrupt();
            assertTrue(retried.await(WAIT_SECONDS, TimeUnit.SECONDS), "the interrupted caller must resume waiting");
            whileWaiting.run();
        } finally {
            future.complete(null);
        }

        waiter.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        assertFalse(waiter.isAlive());

        return thrown.get();
    }

    @Test
    public void testCompleteRecordsInterruptInErrorHolderWhileStillWaiting() throws Exception {
        for (final boolean checkedVariant : new boolean[] { false, true }) {
            final Holder<Throwable> eHolder = new Holder<>();
            final AtomicReference<Throwable> seenWhileWaiting = new AtomicReference<>();
            final AtomicBoolean interruptedAfterwards = new AtomicBoolean();

            final Throwable thrown = interruptWhileCompleting(eHolder, checkedVariant, () -> seenWhileWaiting.set(eHolder.value()), interruptedAfterwards);

            // The stop signal of the worker loops is set as soon as the interrupt arrives, not after the tasks have finished.
            assertTrue(seenWhileWaiting.get() instanceof UncheckedInterruptedException, String.valueOf(seenWhileWaiting.get()));
            assertSame(seenWhileWaiting.get(), thrown);
            assertTrue(thrown.getCause() instanceof InterruptedException);
            assertEquals(0, thrown.getSuppressed().length);
            assertTrue(interruptedAfterwards.get(), "the interrupt status must be kept");
        }
    }

    @Test
    public void testCompleteKeepsRecordedWorkerFailureWhenInterrupted() throws Exception {
        for (final boolean checkedVariant : new boolean[] { false, true }) {
            final IllegalStateException workerFailure = new IllegalStateException("worker failed");
            final Holder<Throwable> eHolder = Holder.of(workerFailure);
            final AtomicReference<Throwable> seenWhileWaiting = new AtomicReference<>();
            final AtomicBoolean interruptedAfterwards = new AtomicBoolean();

            final Throwable thrown = interruptWhileCompleting(eHolder, checkedVariant, () -> seenWhileWaiting.set(eHolder.value()), interruptedAfterwards);

            assertSame(workerFailure, seenWhileWaiting.get());
            assertSame(workerFailure, thrown);
            assertEquals(1, thrown.getSuppressed().length);
            assertTrue(thrown.getSuppressed()[0] instanceof InterruptedException, String.valueOf(thrown.getSuppressed()[0]));
            assertTrue(interruptedAfterwards.get(), "the interrupt status must be kept");
        }
    }

    @Test
    public void testCompleteWithoutInterruptLeavesErrorHolderEmpty() {
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicInteger ran = new AtomicInteger();
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>();

        for (int i = 0; i < 3; i++) {
            futureList.add(StreamBase.DEFAULT_ASYNC_EXECUTOR.execute(() -> {
                ran.incrementAndGet();
            }));
        }

        StreamBase.complete(futureList, eHolder);

        assertEquals(3, ran.get());
        assertNull(eHolder.value());
        assertFalse(Thread.currentThread().isInterrupted());
    }

    // ---- G18-2: the run-once close handlers (one object per handler; a derived stage closes its parent once) ----

    @Test
    public void testWrapRunsHandlerOnceAndKeepsLocalRunnables() {
        final AtomicInteger runs = new AtomicInteger();
        final LocalRunnable wrapped = LocalRunnable.wrap((Runnable) runs::incrementAndGet);

        assertSame(wrapped, LocalRunnable.wrap((Runnable) wrapped));
        assertSame(wrapped, StreamBase.newCloseHandler((Runnable) wrapped));

        wrapped.run();
        wrapped.run();
        wrapped.run();

        assertEquals(1, runs.get());
        assertThrows(IllegalArgumentException.class, () -> LocalRunnable.wrap((Runnable) null));
    }

    @Test
    public void testWrappedHandlerIsClaimedBeforeItRuns() {
        final AtomicInteger runs = new AtomicInteger();
        final AtomicReference<LocalRunnable> self = new AtomicReference<>();
        final LocalRunnable wrapped = LocalRunnable.wrap((Runnable) () -> {
            runs.incrementAndGet();
            self.get().run(); // re-entrant: already claimed, so it does nothing
        });

        self.set(wrapped);
        wrapped.run();

        assertEquals(1, runs.get());

        // A handler that fails has still been claimed: it is not run again.
        final AtomicInteger failingRuns = new AtomicInteger();
        final LocalRunnable failing = LocalRunnable.wrap((Runnable) () -> {
            failingRuns.incrementAndGet();
            throw new IllegalStateException("handler failed");
        });

        assertThrows(IllegalStateException.class, failing::run);
        failing.run();
        assertEquals(1, failingRuns.get());
    }

    @Test
    public void testWrappedHandlerRunsOnceWhenRunConcurrently() throws Exception {
        final int callers = 8;

        for (int round = 0; round < 200; round++) {
            final AtomicInteger runs = new AtomicInteger();
            final LocalRunnable wrapped = LocalRunnable.wrap((Runnable) runs::incrementAndGet);
            final CountDownLatch start = new CountDownLatch(1);
            final CountDownLatch done = new CountDownLatch(callers);

            for (int i = 0; i < callers; i++) {
                StreamBase.executor().execute(() -> {
                    awaitUninterruptibly(start);

                    try {
                        wrapped.run();
                    } finally {
                        done.countDown();
                    }
                });
            }

            start.countDown();
            assertTrue(done.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(1, runs.get());
        }
    }

    @Test
    public void testDerivedStageClosesItsParentOnce() {
        final AtomicInteger sourceClosed = new AtomicInteger();
        final Stream<Integer> source = Stream.of(1, 2, 3).onClose(sourceClosed::incrementAndGet);
        final Stream<Integer> mapped = source.map(x -> x + 1);
        final Stream<Integer> filtered = mapped.filter(x -> x > 0);

        assertFalse(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) source).isClosed());

        filtered.close();

        assertEquals(1, sourceClosed.get());
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) filtered).isClosed());
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) mapped).isClosed());
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) source).isClosed());

        filtered.close();
        mapped.close();
        source.close();

        assertEquals(1, sourceClosed.get());
        assertThrows(IllegalStateException.class, () -> source.map(x -> x));
    }

    @Test
    public void testDerivedStageOfSourceWithoutHandlersClosesItsParent() {
        // The first derived stage of a source without close handlers holds only the parent link (a deque sized for one).
        final Stream<Integer> source = Stream.of(1, 2, 3);
        final Stream<Integer> mapped = source.map(x -> x + 1);
        final List<String> order = new ArrayList<>();
        final Stream<Integer> withHandlers = mapped.onClose(() -> order.add("first")).onClose(() -> order.add("second"));

        assertSame(mapped, withHandlers);
        assertEquals(Arrays.asList(2, 3, 4), withHandlers.filter(x -> true).toList());
        assertEquals(Arrays.asList("first", "second"), order);
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) mapped).isClosed());
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) source).isClosed());

        final IntStream intSource = IntStream.of(1, 2, 3);

        assertEquals(9, intSource.map(x -> x + 1).sum());
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) intSource).isClosed());
    }

    @Test
    public void testCloseHandlersOfAllStagesRunOnceInRegistrationOrder() {
        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final Stream<Integer> stream = Stream.of(1, 2, 3)
                .onClose(() -> order.add("a"))
                .map(x -> x + 1)
                .onClose(() -> order.add("b"))
                .flatMap(x -> Stream.of(x, x).onClose(() -> order.add("inner")))
                .onClose(() -> order.add("c"))
                .parallel(2)
                .filter(x -> true)
                .onClose(() -> order.add("d"))
                .sequential()
                .onClose(() -> order.add("e"));

        assertEquals(6, stream.count());

        final List<String> outer = new ArrayList<>(order);
        outer.removeIf("inner"::equals);

        assertEquals(Arrays.asList("a", "b", "c", "d", "e"), outer);
        assertEquals(3, Collections.frequency(order, "inner"));

        stream.close();

        assertEquals(8, order.size());
    }

    @Test
    public void testSiblingStagesOfOneParentCloseItOnce() {
        final AtomicInteger sourceClosed = new AtomicInteger();
        final Stream<Integer> source = Stream.of(1, 2, 3).onClose(sourceClosed::incrementAndGet);
        final Stream<Integer> first = source.map(x -> x);
        final Stream<Integer> second = source.filter(x -> true);

        first.close();

        assertEquals(1, sourceClosed.get());
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) source).isClosed());

        second.close();

        assertEquals(1, sourceClosed.get());
    }

    @Test
    public void testConcurrentCloseOfAllStagesRunsEachHandlerOnce() throws Exception {
        final int stages = 6;

        for (int round = 0; round < 100; round++) {
            final AtomicInteger[] closed = new AtomicInteger[stages];
            final List<Stream<Integer>> pipeline = new ArrayList<>();
            Stream<Integer> stream = Stream.of(1, 2, 3);

            for (int i = 0; i < stages; i++) {
                final AtomicInteger counter = closed[i] = new AtomicInteger();
                stream = (i % 2 == 0 ? stream.map(x -> x) : stream.filter(x -> true)).onClose(counter::incrementAndGet);
                pipeline.add(stream);
            }

            final CountDownLatch start = new CountDownLatch(1);
            final CountDownLatch done = new CountDownLatch(stages);
            final AtomicReference<Throwable> failure = new AtomicReference<>();

            for (final Stream<Integer> stage : pipeline) {
                StreamBase.executor().execute(() -> {
                    awaitUninterruptibly(start);

                    try {
                        stage.close();
                    } catch (final Throwable e) {
                        failure.set(e);
                    } finally {
                        done.countDown();
                    }
                });
            }

            start.countDown();
            assertTrue(done.await(WAIT_SECONDS, TimeUnit.SECONDS));
            assertNull(failure.get());

            // Closing the last stage (again) joins whatever is still running, then every handler has run exactly once.
            stream.close();

            for (int i = 0; i < stages; i++) {
                assertEquals(1, closed[i].get(), "stage " + i);
            }
        }
    }

    // ---- measurements (not part of the unit suite) ----

    private static long pipelines(final Integer[] source, final int n) {
        long total = 0;

        for (int i = 0; i < n; i++) {
            total += Stream.of(source).map(x -> x).filter(x -> true).map(x -> x).filter(x -> true).map(x -> x).count();
        }

        return total;
    }

    /**
     * Prints the bytes allocated per 5-stage pipeline over a 3-element array (r169: 1456; with the single-object
     * run-once handlers and the exactly sized handler deque: 1288).
     */
    @Test
    @Tag("slow-test")
    public void measureAllocationPerPipelineStage() {
        final Integer[] source = { 1, 2, 3 };
        final com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final int n = 500_000;
        long sink = 0;

        for (int i = 0; i < 8; i++) {
            sink += pipelines(source, n);
        }

        for (int run = 0; run < 5; run++) {
            final long allocatedBefore = threads.getCurrentThreadAllocatedBytes();
            final long startNanos = System.nanoTime();

            sink += pipelines(source, n);

            final long nanos = System.nanoTime() - startNanos;
            final long allocated = threads.getCurrentThreadAllocatedBytes() - allocatedBefore;

            System.out.println("5-stage pipeline: " + allocated / n + " B/op, " + nanos / n + " ns/op");
        }

        assertEquals(13L * 3 * n, sink);
    }
}
