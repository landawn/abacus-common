package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.BaseStream;
import com.landawn.abacus.util.stream.ByteStream;
import com.landawn.abacus.util.stream.CharStream;
import com.landawn.abacus.util.stream.DoubleStream;
import com.landawn.abacus.util.stream.EntryStream;
import com.landawn.abacus.util.stream.FloatStream;
import com.landawn.abacus.util.stream.IntStream;
import com.landawn.abacus.util.stream.LongStream;
import com.landawn.abacus.util.stream.ShortStream;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for the deep review 2026-11-30 (round 13, F1): a close cycle through a {@code Seq} and a stream of
 * {@code com.landawn.abacus.util.stream} (a close handler of the sequence closes the stream while a close handler of the
 * stream, run by another thread, closes the sequence) no longer blocks both threads for ever. Each class still claims
 * and runs its own closes, but the closers that wait for another thread's close are recorded in one place
 * ({@code CloseWaits}), so the closer whose wait would complete the cycle sees it and returns, whichever kind of
 * pipeline that closer and the closes in between are.
 *
 * <p>The tests are synchronised with latches and thread states only. Every wait inside a handler is a timed one, so a
 * closer that is parked without a timeout inside {@code awaitCloseOwner} is waiting for another thread's close. On the
 * unfixed code the cycle tests time out (the two closers stay blocked; their threads are daemons).</p>
 */
public class DeepReview20261130MixedCloseCycleTest extends TestBase {

    private static final long TIMEOUT_SECONDS = 30;

    /** For the scenarios that used to deadlock: the unfixed code pays this once per such test. */
    private static final Duration CYCLE_TIMEOUT = Duration.ofSeconds(10);

    private static final Duration TEST_TIMEOUT = Duration.ofSeconds(120);

    private static final int REPEATS = 100;

    /** Every kind of stream the cycle tests run with; each is built with the given close handler. */
    private static final List<String> STREAM_KINDS = Arrays.asList("Stream", "IntStream", "LongStream", "DoubleStream", "CharStream", "ByteStream",
            "ShortStream", "FloatStream", "EntryStream", "parallel Stream", "parallel IntStream", "derived Stream", "iterator Stream", "Seq.stream()");

    private static final List<String> SEQ_KINDS = Arrays.asList("Seq", "derived Seq");

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        final Thread t = new Thread(r, "DeepReview20261130MixedCloseCycleTest-pool");
        t.setDaemon(true);
        return t;
    });

    @AfterAll
    public static void shutdownPool() {
        POOL.shutdownNow();
    }

    /** A daemon thread running one body; daemon so that a deadlocked pair (the unfixed code) cannot keep the JVM alive. */
    private static final class Closer {
        private final Thread thread;
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile Throwable failure;

        Closer(final String name, final Runnable body) {
            thread = new Thread(() -> {
                try {
                    body.run();
                } catch (final Throwable e) {
                    failure = e;
                } finally {
                    done.countDown();
                }
            }, name);
            thread.setDaemon(true);
        }

        Closer start() {
            thread.start();
            return this;
        }

        boolean hasReturned() {
            return done.getCount() == 0;
        }

        /** Waits for the thread and returns what its body threw, or {@code null}. */
        Throwable join() throws InterruptedException {
            assertTrue(done.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), thread.getName() + " did not return, state " + thread.getState());
            return failure;
        }

        void joinWithoutFailure() throws InterruptedException {
            final Throwable e = join();

            if (e != null) {
                throw new AssertionError(thread.getName() + " failed", e);
            }
        }
    }

    private static void await(final CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("latch was not released within " + TIMEOUT_SECONDS + " s");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while waiting for a latch", e);
        }
    }

    /**
     * Waits until {@code closer} is parked without a timeout inside the close protocol of {@code Seq} or
     * {@code StreamBase} ({@code awaitCloseOwner}), that is waiting for another thread's close.
     */
    private static void awaitParkedInClose(final Closer closer) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);

        while (true) {
            final Thread.State state = closer.thread.getState();

            if (state == Thread.State.WAITING && isInCloseWait(closer.thread)) {
                return;
            }

            if (state == Thread.State.TERMINATED) {
                fail(closer.thread.getName() + " returned instead of waiting for the owner of the close");
            }

            if (System.nanoTime() - deadline > 0) {
                fail(closer.thread.getName() + " never waited, state " + state);
            }

            LockSupport.parkNanos(100_000L);
        }
    }

    private static boolean isInCloseWait(final Thread thread) {
        for (final StackTraceElement frame : thread.getStackTrace()) {
            if ("awaitCloseOwner".equals(frame.getMethodName())) {
                return true;
            }
        }

        return false;
    }

    /** Builds a stream of the given kind whose close runs {@code handler}. */
    private static BaseStream<?, ?, ?, ?, ?, ?, ?, ?> newStream(final String kind, final Runnable handler) {
        switch (kind) {
            case "Stream":
                return Stream.of(1, 2, 3).onClose(handler);
            case "IntStream":
                return IntStream.of(1, 2, 3).onClose(handler);
            case "LongStream":
                return LongStream.of(1, 2, 3).onClose(handler);
            case "DoubleStream":
                return DoubleStream.of(1, 2, 3).onClose(handler);
            case "CharStream":
                return CharStream.of('a', 'b').onClose(handler);
            case "ByteStream":
                return ByteStream.of((byte) 1, (byte) 2).onClose(handler);
            case "ShortStream":
                return ShortStream.of((short) 1, (short) 2).onClose(handler);
            case "FloatStream":
                return FloatStream.of(1f, 2f).onClose(handler);
            case "EntryStream": {
                final Map<String, Integer> map = new LinkedHashMap<>();
                map.put("a", 1);
                return EntryStream.of(map).onClose(handler);
            }
            case "parallel Stream":
                return Stream.of(1, 2, 3).parallel(2).onClose(handler);
            case "parallel IntStream":
                return IntStream.of(1, 2, 3).parallel(2).onClose(handler);
            case "derived Stream":
                return Stream.of(1, 2, 3).onClose(handler).map(x -> x + 1).filter(x -> x > 0);
            case "iterator Stream":
                return Stream.of(Arrays.asList(1, 2, 3).iterator()).onClose(handler);
            case "Seq.stream()":
                return Seq.<Integer, RuntimeException> of(1, 2, 3).stream().onClose(handler);
            default:
                throw new IllegalArgumentException(kind);
        }
    }

    /** Builds a sequence of the given kind whose close runs {@code handler}. */
    private static Seq<Integer, RuntimeException> newSeq(final String kind, final Runnable handler) {
        switch (kind) {
            case "Seq":
                return Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(handler);
            case "derived Seq":
                return Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(handler).map(x -> x + 1).filter(x -> x > 0);
            default:
                throw new IllegalArgumentException(kind);
        }
    }

    /** Builds a pipeline of the given kind (a sequence kind or a stream kind) whose close runs {@code handler}. */
    private static AutoCloseable newPipeline(final String kind, final Runnable handler) {
        return SEQ_KINDS.contains(kind) ? newSeq(kind, handler) : newStream(kind, handler);
    }

    private static void close(final AutoCloseable pipeline) {
        try {
            pipeline.close();
        } catch (final RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void assertClosed(final AutoCloseable pipeline) {
        final IllegalStateException e;

        if (pipeline instanceof Seq<?, ?> seq) {
            e = assertThrows(IllegalStateException.class, () -> seq.onClose(() -> {
            }));
            assertEquals("This sequence is already closed.", e.getMessage());
        } else {
            e = assertThrows(IllegalStateException.class, () -> ((BaseStream<?, ?, ?, ?, ?, ?, ?, ?>) pipeline).onClose(() -> {
            }));
            assertNotNull(e.getMessage());
        }
    }

    private static <T> T get(final Future<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // A ring of pipelines whose handlers close the next one, closed by one thread per pipeline
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Runs a ring of pipelines of the given kinds: the handler of pipeline {@code i} closes pipeline {@code i + 1} (the
     * last one closes the first), and thread {@code i} closes pipeline {@code i}. Each handler first waits until it may
     * start its nested close; the nested closes are started in ring order, each after the previous one is parked in
     * its wait, so the nested close of the last pipeline is the one whose wait would complete the cycle.
     *
     * @return what each handler saw when its nested close returned, in the order the nested closes returned
     */
    private static List<String> forcedOrderRing(final String... kinds) throws Exception {
        final int n = kinds.length;
        final AutoCloseable[] pipelines = new AutoCloseable[n];
        final CountDownLatch[] inHandler = new CountDownLatch[n];
        final CountDownLatch[] go = new CountDownLatch[n];
        final AtomicInteger[] runs = new AtomicInteger[n];
        final AtomicBoolean[] handlerDone = new AtomicBoolean[n];
        final List<String> events = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < n; i++) {
            inHandler[i] = new CountDownLatch(1);
            go[i] = new CountDownLatch(1);
            runs[i] = new AtomicInteger();
            handlerDone[i] = new AtomicBoolean();
        }

        for (int i = 0; i < n; i++) {
            final int self = i;
            final int next = (i + 1) % n;

            pipelines[i] = newPipeline(kinds[i], () -> {
                runs[self].incrementAndGet();
                inHandler[self].countDown();
                await(go[self]);
                close(pipelines[next]);
                events.add(self + (handlerDone[next].get() ? ": waited" : ": gave way"));
                handlerDone[self].set(true);
            });
        }

        final Closer[] closers = new Closer[n];

        try {
            for (int i = 0; i < n; i++) {
                final int self = i;
                closers[i] = new Closer("ring-" + i + "-" + kinds[i], () -> close(pipelines[self])).start();
                await(inHandler[i]); // thread i owns the close of pipeline i
            }

            for (int i = 0; i < n - 1; i++) {
                go[i].countDown();
                awaitParkedInClose(closers[i]); // waits for thread i + 1
            }

            assertFalse(closers[n - 1].hasReturned());
        } finally {
            for (final CountDownLatch latch : go) {
                latch.countDown(); // the last nested close completes the cycle
            }
        }

        for (final Closer closer : closers) {
            closer.joinWithoutFailure();
        }

        for (int i = 0; i < n; i++) {
            assertEquals(1, runs[i].get(), "handler of " + kinds[i]);
            assertTrue(handlerDone[i].get(), "handler of " + kinds[i]);
            assertClosed(pipelines[i]);
        }

        // closed for good: closing again runs nothing
        for (int i = 0; i < n; i++) {
            close(pipelines[i]);
            assertEquals(1, runs[i].get(), "handler of " + kinds[i]);
        }

        return events;
    }

    private static List<String> expectedRingEvents(final int n) {
        // The last nested close gives way; it returns while the handler of the pipeline it closed is still running.
        // Every other nested close waited until the handler of the pipeline it closed had finished.
        final List<String> expected = new ArrayList<>();
        expected.add((n - 1) + ": gave way");

        for (int i = n - 2; i >= 0; i--) {
            expected.add(i + ": waited");
        }

        return expected;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The defect: close cycles through a Seq and a stream
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Seq -> stream -> Seq: the sequence's handler closes the stream and waits for the stream's owner; the stream's
     * handler then closes the sequence, and that nested {@code Seq.close()} completes the cycle (detected on the Seq
     * side). Every kind of stream.
     */
    @Test
    public void testSeqStreamSeqCycleCompletedByTheSeqClose() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            for (final String seqKind : SEQ_KINDS) {
                for (final String streamKind : STREAM_KINDS) {
                    assertEquals(expectedRingEvents(2), forcedOrderRing(seqKind, streamKind), seqKind + " -> " + streamKind);
                }
            }
        });
    }

    /**
     * Stream -> Seq -> stream: the stream's handler closes the sequence and waits for the sequence's owner; the
     * sequence's handler then closes the stream, and that nested stream close completes the cycle (detected on the
     * stream side). Every kind of stream.
     */
    @Test
    public void testStreamSeqStreamCycleCompletedByTheStreamClose() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            for (final String seqKind : SEQ_KINDS) {
                for (final String streamKind : STREAM_KINDS) {
                    assertEquals(expectedRingEvents(2), forcedOrderRing(streamKind, seqKind), streamKind + " -> " + seqKind);
                }
            }
        });
    }

    /** Cycles of three with both kinds, completed by a Seq close and by a stream close. */
    @Test
    public void testThreePipelineCyclesWithBothKinds() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final String[][] rings = { { "Seq", "Stream", "Seq" }, { "Stream", "Seq", "Stream" }, { "Seq", "Seq", "IntStream" },
                    { "Stream", "Stream", "derived Seq" }, { "derived Seq", "parallel Stream", "EntryStream" }, { "IntStream", "derived Seq", "Seq" },
                    { "Seq.stream()", "Seq", "LongStream" } };

            for (final String[] ring : rings) {
                assertEquals(expectedRingEvents(3), forcedOrderRing(ring), String.join(" -> ", ring));
            }

            // a longer ring that alternates the kinds
            assertEquals(expectedRingEvents(6), forcedOrderRing("Seq", "Stream", "derived Seq", "IntStream", "Seq", "parallel Stream"));
        });
    }

    /**
     * The two nested closes of a Seq <-> stream cycle start at the same time: either may complete the cycle, but
     * exactly one of them gives way and both threads return.
     */
    @Test
    public void testSeqStreamCycleWithRacingNestedCloses() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            for (final String streamKind : Arrays.asList("Stream", "IntStream", "parallel Stream", "derived Stream")) {
                for (int repeat = 0; repeat < 25; repeat++) {
                    final CountDownLatch bothInside = new CountDownLatch(2);
                    final AtomicInteger runsA = new AtomicInteger();
                    final AtomicInteger runsB = new AtomicInteger();
                    final boolean[] handlerDone = new boolean[2];
                    final AtomicInteger nestedCloseSawTheOtherFinished = new AtomicInteger();
                    final Object monitor = new Object();
                    final AutoCloseable[] h = new AutoCloseable[2];

                    h[0] = newSeq("Seq", () -> {
                        runsA.incrementAndGet();
                        bothInside.countDown();
                        await(bothInside);
                        close(h[1]);

                        synchronized (monitor) {
                            if (handlerDone[1]) {
                                nestedCloseSawTheOtherFinished.incrementAndGet();
                            }

                            handlerDone[0] = true;
                        }
                    });
                    h[1] = newStream(streamKind, () -> {
                        runsB.incrementAndGet();
                        bothInside.countDown();
                        await(bothInside);
                        close(h[0]);

                        synchronized (monitor) {
                            if (handlerDone[0]) {
                                nestedCloseSawTheOtherFinished.incrementAndGet();
                            }

                            handlerDone[1] = true;
                        }
                    });

                    final Closer t1 = new Closer("racing-seq", () -> close(h[0])).start();
                    final Closer t2 = new Closer("racing-" + streamKind, () -> close(h[1])).start();

                    t1.joinWithoutFailure();
                    t2.joinWithoutFailure();

                    assertEquals(1, runsA.get());
                    assertEquals(1, runsB.get());
                    assertEquals(1, nestedCloseSawTheOtherFinished.get(), streamKind);
                    assertClosed(h[0]);
                    assertClosed(h[1]);
                }
            }
        });
    }

    /**
     * The library's own links between the two kinds: the stream view of a sequence ({@code Seq.stream()}, whose close
     * closes the sequence) and {@code Seq.transformViaStream(..)} (whose close closes the stream it was built from).
     * The handler on the linked part closes another pipeline whose handler closes the linked pipeline again.
     */
    @Test
    @SuppressWarnings("resource")
    public void testCyclesThroughTheLinksBetweenSeqAndStream() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            for (final String shape : Arrays.asList("view->Seq", "view->Stream", "transformViaStream->Stream", "transformViaStream->Seq")) {
                final CountDownLatch bothInside = new CountDownLatch(2);
                final AtomicInteger runsLinked = new AtomicInteger();
                final AtomicInteger runsOther = new AtomicInteger();
                final AutoCloseable[] h = new AutoCloseable[2];

                final Runnable linkedHandler = () -> {
                    runsLinked.incrementAndGet();
                    bothInside.countDown();
                    await(bothInside);
                    close(h[1]);
                };
                final Runnable otherHandler = () -> {
                    runsOther.incrementAndGet();
                    bothInside.countDown();
                    await(bothInside);
                    close(h[0]);
                };

                final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3);

                if (shape.startsWith("view")) {
                    // the handler is on the sequence; the closer closes its stream view, whose close closes the sequence
                    h[0] = source.onClose(linkedHandler).stream();
                } else {
                    // the handler is on the stream inside; the closer closes the resulting sequence
                    h[0] = source.transformViaStream(s -> s.onClose(linkedHandler).map(x -> x + 1));
                }

                h[1] = shape.endsWith("Seq") ? newSeq("Seq", otherHandler) : newStream("Stream", otherHandler);

                final Closer t1 = new Closer("linked-" + shape, () -> close(h[0])).start();
                final Closer t2 = new Closer("other-" + shape, () -> close(h[1])).start();

                t1.joinWithoutFailure();
                t2.joinWithoutFailure();

                assertEquals(1, runsLinked.get(), shape);
                assertEquals(1, runsOther.get(), shape);
                assertClosed(h[0]);
                assertClosed(h[1]);
                assertClosed(source);
            }
        });
    }

    /** The cycle with failing handlers: each owner gets the failure of its own handlers, and only that. */
    @Test
    public void testMixedCloseCycleWithFailingHandlersGivesEachOwnerItsOwnFailure() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final CountDownLatch inA = new CountDownLatch(1);
            final CountDownLatch inB = new CountDownLatch(1);
            final AutoCloseable[] h = new AutoCloseable[2];

            h[0] = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
                inA.countDown();
                await(inB);
                close(h[1]);
                throw new IllegalStateException("seq-1");
            }).onClose(() -> {
                throw new IllegalArgumentException("seq-2");
            });
            h[1] = Stream.of(1).onClose(() -> {
                inB.countDown();
                await(inA);
                close(h[0]);
                throw new UnsupportedOperationException("stream-1");
            }).onClose(() -> {
                throw new ArithmeticException("stream-2");
            });

            final Closer t1 = new Closer("failing-seq", () -> close(h[0])).start();
            final Closer t2 = new Closer("failing-stream", () -> close(h[1])).start();

            final Throwable failureA = t1.join();
            final Throwable failureB = t2.join();

            assertNotNull(failureA);
            assertEquals(IllegalStateException.class, failureA.getClass());
            assertEquals("seq-1", failureA.getMessage());
            assertEquals(1, failureA.getSuppressed().length);
            assertEquals("seq-2", failureA.getSuppressed()[0].getMessage());

            assertNotNull(failureB);
            assertEquals(UnsupportedOperationException.class, failureB.getClass());
            assertEquals("stream-1", failureB.getMessage());
            assertEquals(1, failureB.getSuppressed().length);
            assertEquals("stream-2", failureB.getSuppressed()[0].getMessage());

            assertClosed(h[0]);
            assertClosed(h[1]);
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What must stay as it was: a chain of waits across both kinds is not a cycle
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * {@code a}'s owner is blocked in a handler; {@code b}'s handler closes {@code a}; {@code c}'s handler closes
     * {@code b}; a plain closer closes {@code c}. Every closer waits (a chain, not a cycle), and each returns only after
     * the handlers it waited for have finished. Both alternations of the kinds.
     */
    @Test
    public void testChainOfWaitsAcrossBothKindsWithoutCycle() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            for (final String[] kinds : new String[][] { { "Seq", "Stream", "derived Seq" }, { "Stream", "Seq", "IntStream" } }) {
                final List<String> events = Collections.synchronizedList(new ArrayList<>());
                final CountDownLatch inA = new CountDownLatch(1);
                final CountDownLatch inB = new CountDownLatch(1);
                final CountDownLatch inC = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final AutoCloseable a = newPipeline(kinds[0], () -> {
                    inA.countDown();
                    await(release);
                    events.add("a-done");
                });
                final AutoCloseable b = newPipeline(kinds[1], () -> {
                    inB.countDown();
                    close(a); // waits for the owner of a
                    events.add("b-done");
                });
                final AutoCloseable c = newPipeline(kinds[2], () -> {
                    inC.countDown();
                    close(b); // waits for the owner of b, which waits for the owner of a
                    events.add("c-done");
                });

                final Closer ownerOfA = new Closer("owner-of-a", () -> close(a)).start();
                await(inA);
                final Closer ownerOfB = new Closer("owner-of-b", () -> close(b)).start();
                await(inB);
                awaitParkedInClose(ownerOfB);
                final Closer ownerOfC = new Closer("owner-of-c", () -> close(c)).start();
                await(inC);
                awaitParkedInClose(ownerOfC);
                final Closer waiterForC = new Closer("waiter-for-c", () -> {
                    close(c);
                    events.add("waiter-returned");
                }).start();
                awaitParkedInClose(waiterForC);

                assertFalse(ownerOfA.hasReturned());
                assertFalse(ownerOfB.hasReturned());
                assertFalse(ownerOfC.hasReturned());
                assertFalse(waiterForC.hasReturned());
                assertTrue(events.isEmpty());

                release.countDown();
                ownerOfA.joinWithoutFailure();
                ownerOfB.joinWithoutFailure();
                ownerOfC.joinWithoutFailure();
                waiterForC.joinWithoutFailure();

                assertEquals(Arrays.asList("a-done", "b-done", "c-done", "waiter-returned"), events, String.join(" <- ", kinds));
                assertClosed(a);
                assertClosed(b);
                assertClosed(c);
            }
        });
    }

    /**
     * A sequence and a stream whose handlers close each other, closed by eight threads at once (four each). Every
     * handler runs exactly once, and a top-level {@code close()} returns only after the handlers of the pipeline it
     * closed have finished (only a nested close in the cycle may return earlier).
     */
    @Test
    public void testEveryHandlerRunsOnceUnderEightConcurrentClosersOfAMixedCycle() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final int closers = 8;

            for (int repeat = 0; repeat < REPEATS; repeat++) {
                final AtomicInteger seqRuns = new AtomicInteger();
                final AtomicInteger streamRuns = new AtomicInteger();
                final AtomicBoolean seqHandlerDone = new AtomicBoolean();
                final AtomicBoolean streamHandlerDone = new AtomicBoolean();
                final AutoCloseable[] h = new AutoCloseable[2];

                h[0] = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> {
                    seqRuns.incrementAndGet();
                    Thread.yield(); // widen the window in which the other closers arrive
                    close(h[1]);
                    seqHandlerDone.set(true);
                });
                h[1] = ((repeat & 1) == 0 ? Stream.of(1, 2) : Stream.of(1, 2).parallel(2)).onClose(() -> {
                    streamRuns.incrementAndGet();
                    Thread.yield();
                    close(h[0]);
                    streamHandlerDone.set(true);
                });

                final CyclicBarrier barrier = new CyclicBarrier(closers);
                final List<Future<Boolean>> futures = new ArrayList<>();

                for (int i = 0; i < closers; i++) {
                    final boolean closeSeq = (i & 1) == 0;

                    futures.add(POOL.submit(() -> {
                        barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                        close(h[closeSeq ? 0 : 1]);
                        return closeSeq ? seqHandlerDone.get() : streamHandlerDone.get();
                    }));
                }

                for (final Future<Boolean> future : futures) {
                    assertTrue(get(future), "a top-level close returned before the handlers it is responsible for had finished");
                }

                assertEquals(1, seqRuns.get());
                assertEquals(1, streamRuns.get());
                assertClosed(h[0]);
                assertClosed(h[1]);
            }
        });
    }

    /** A plain second closer of a sequence whose owner waits for a stream's owner keeps waiting, and vice versa. */
    @Test
    public void testSecondCloserWaitsWhileTheOwnerWaitsForTheOtherKind() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            for (final boolean seqFirst : new boolean[] { true, false }) {
                final List<String> events = Collections.synchronizedList(new ArrayList<>());
                final CountDownLatch inOther = new CountDownLatch(1);
                final CountDownLatch inMain = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final AutoCloseable other = newPipeline(seqFirst ? "Stream" : "Seq", () -> {
                    inOther.countDown();
                    await(release);
                    events.add("other-done");
                });
                final AutoCloseable main = newPipeline(seqFirst ? "Seq" : "Stream", () -> {
                    inMain.countDown();
                    close(other);
                    events.add("main-done");
                });

                final Closer ownerOfOther = new Closer("owner-of-other", () -> close(other)).start();
                await(inOther);
                final Closer ownerOfMain = new Closer("owner-of-main", () -> close(main)).start();
                await(inMain);
                awaitParkedInClose(ownerOfMain);

                final List<Callable<Void>> secondClosers = Arrays.asList(() -> {
                    close(main);
                    events.add("second-closer-of-main-returned");
                    return null;
                }, () -> {
                    close(other);
                    events.add("second-closer-of-other-returned");
                    return null;
                });
                final List<Closer> started = new ArrayList<>();

                for (final Callable<Void> body : secondClosers) {
                    final Closer closer = new Closer("second-closer", () -> {
                        try {
                            body.call();
                        } catch (final Exception e) {
                            throw new AssertionError(e);
                        }
                    }).start();
                    awaitParkedInClose(closer);
                    started.add(closer);
                }

                assertTrue(events.isEmpty());
                release.countDown();
                ownerOfOther.joinWithoutFailure();
                ownerOfMain.joinWithoutFailure();

                for (final Closer closer : started) {
                    closer.joinWithoutFailure();
                }

                assertEquals("other-done", events.get(0));
                assertTrue(events.indexOf("main-done") < events.indexOf("second-closer-of-main-returned"), events.toString());
                assertTrue(events.indexOf("other-done") < events.indexOf("second-closer-of-other-returned"), events.toString());
                assertEquals(4, events.size());
                assertClosed(main);
                assertClosed(other);
            }
        });
    }
}
