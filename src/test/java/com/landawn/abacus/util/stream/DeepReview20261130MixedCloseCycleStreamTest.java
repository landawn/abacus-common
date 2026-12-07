package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Seq;

/**
 * Tests for the deep review 2026-11-30 (round 13, F1), stream side: close cycles through a {@code Seq} that contain an
 * in-flight JDBC row of {@code onEachSave(..)}. Streams and sequences now record their waiting closers in one place, so
 * the rule that streams follow in such a cycle holds with a sequence in it too: the wait of the row's owner is the one
 * given up (whichever wait was registered first), the row finishes, and the statement's batch is flushed before the
 * downstream cleanup that waited for it runs. On the unfixed code the closers stay blocked (the row owner's wait for the
 * sequence and the row waiter's wait were recorded in two graphs that did not see each other).
 *
 * <p>Synchronised with latches and thread states only; every wait inside a handler or row callback is a timed one.</p>
 */
public class DeepReview20261130MixedCloseCycleStreamTest extends TestBase {

    private static final long TIMEOUT_SECONDS = 30;

    /** For the scenarios that used to deadlock: the unfixed code pays this once per such test. */
    private static final Duration CYCLE_TIMEOUT = Duration.ofSeconds(10);

    /** A daemon thread running one body; daemon so that a deadlocked closer (the unfixed code) cannot keep the JVM alive. */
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
            thread.start();
        }

        boolean hasReturned() {
            return done.getCount() == 0;
        }

        void joinWithoutFailure() throws InterruptedException {
            assertTrue(done.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), thread.getName() + " did not return, state " + thread.getState());

            if (failure != null) {
                throw new AssertionError(thread.getName() + " failed", failure);
            }
        }

        /**
         * Waits until this closer is parked without a timeout in a close wait: for another thread's close
         * ({@code awaitCloseOwner} of Seq or StreamBase) or for an in-flight JDBC row ({@code JdbcRowClose.awaitOrDefer}).
         */
        void awaitParkedInClose() {
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);

            while (true) {
                final Thread.State state = thread.getState();

                if (state == Thread.State.WAITING && isInCloseWait()) {
                    return;
                }

                if (state == Thread.State.TERMINATED) {
                    fail(thread.getName() + " returned instead of waiting");
                }

                if (System.nanoTime() - deadline > 0) {
                    fail(thread.getName() + " never waited, state " + state);
                }

                LockSupport.parkNanos(100_000L);
            }
        }

        private boolean isInCloseWait() {
            for (final StackTraceElement frame : thread.getStackTrace()) {
                if ("awaitCloseOwner".equals(frame.getMethodName()) || "awaitOrDefer".equals(frame.getMethodName())) {
                    return true;
                }
            }

            return false;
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

    private static void close(final AutoCloseable pipeline) {
        try {
            pipeline.close();
        } catch (final RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void assertSeqClosed(final Seq<?, ?> seq) {
        assertEquals("This sequence is already closed.", assertThrows(IllegalStateException.class, () -> seq.onClose(() -> {
        })).getMessage());
    }

    /**
     * Two threads: the row owner (inside the setter of {@code onEachSave(..)}) closes a sequence; the sequence's owner,
     * inside the sequence's handler, closes the JDBC stream and so waits for the in-flight row.
     * {@code rowWaitFirst}: the sequence's owner waits for the row first, and the row owner's {@code Seq.close()}
     * completes the cycle; otherwise the row owner waits for the sequence first, and the row waiter completes the cycle
     * and releases it. Either way the row owner's nested close of the sequence is the one that returns at once.
     */
    @Test
    public void testRowOwnerClosesASeqWhoseHandlerClosesTheJdbcStream() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            for (final boolean rowWaitFirst : new boolean[] { true, false }) {
                final ReviewFixes20261126dStreamTest.StmtLog log = new ReviewFixes20261126dStreamTest.StmtLog();
                final List<String> events = Collections.synchronizedList(new ArrayList<>());
                final AtomicReference<Seq<Integer, RuntimeException>> seq = new AtomicReference<>();
                final AtomicBoolean seqHandlerDone = new AtomicBoolean();
                final AtomicInteger seqRuns = new AtomicInteger();
                final AtomicInteger sourceRuns = new AtomicInteger();
                final CountDownLatch rowEntered = new CountDownLatch(1);
                final CountDownLatch seqEntered = new CountDownLatch(1);
                final CountDownLatch closeSeq = new CountDownLatch(1);
                final CountDownLatch closeSource = new CountDownLatch(1);

                final Stream<Integer> source = Stream.of(1).onEachSave(log.statement(), 8, 0, (value, stmt) -> {
                    rowEntered.countDown();
                    await(closeSeq);
                    seq.get().close();
                    events.add(seqHandlerDone.get() ? "row owner's close of the Seq waited" : "row owner's close of the Seq returned at once");
                }).onClose(sourceRuns::incrementAndGet);

                seq.set(Seq.<Integer, RuntimeException> of(2).onClose(() -> {
                    seqRuns.incrementAndGet();
                    seqEntered.countDown();
                    await(closeSource);
                    source.close(); // waits for the in-flight row
                    events.add("Seq handler closed the JDBC stream, batches " + log.batches);
                    seqHandlerDone.set(true);
                }));

                final Closer rowOwner = new Closer("row-owner", () -> assertEquals(1, source.iterator().next()));
                await(rowEntered);
                final Closer seqOwner = new Closer("seq-owner", () -> seq.get().close());
                await(seqEntered);

                try {
                    if (rowWaitFirst) {
                        closeSource.countDown();
                        seqOwner.awaitParkedInClose(); // waits for the row
                        closeSeq.countDown(); // the row owner's Seq.close() completes the cycle
                    } else {
                        closeSeq.countDown();
                        rowOwner.awaitParkedInClose(); // waits for the Seq's owner
                        assertFalse(seqOwner.hasReturned());
                        closeSource.countDown(); // the row waiter completes the cycle
                    }
                } finally {
                    closeSeq.countDown();
                    closeSource.countDown();
                }

                rowOwner.joinWithoutFailure();
                seqOwner.joinWithoutFailure();

                assertEquals(Arrays.asList("row owner's close of the Seq returned at once", "Seq handler closed the JDBC stream, batches [1]"), events,
                        "rowWaitFirst=" + rowWaitFirst);
                assertEquals(Arrays.asList(1), log.batches);
                assertEquals(1, seqRuns.get());
                assertEquals(1, sourceRuns.get());
                assertTrue(source.isClosed());
                assertSeqClosed(seq.get());
            }
        });
    }

    /**
     * Three threads, with a Seq and a stream between the row owner and the row waiter: the row owner closes the first
     * pipeline, whose handler closes the second, whose handler closes the JDBC stream. Both orders of the two middle
     * kinds, and both orders in which the waits are registered (the row owner's last, completing the cycle, or first,
     * released by the row waiter).
     */
    @Test
    public void testThreeThreadCycleWithASeqBetweenRowOwnerAndRowWaiter() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            for (final boolean seqFirst : new boolean[] { true, false }) {
                for (final boolean rowOwnerWaitsLast : new boolean[] { true, false }) {
                    final String label = "seqFirst=" + seqFirst + ", rowOwnerWaitsLast=" + rowOwnerWaitsLast;
                    final ReviewFixes20261126dStreamTest.StmtLog log = new ReviewFixes20261126dStreamTest.StmtLog();
                    final List<String> events = Collections.synchronizedList(new ArrayList<>());
                    final AtomicReference<AutoCloseable> first = new AtomicReference<>();
                    final AtomicReference<AutoCloseable> second = new AtomicReference<>();
                    final AtomicBoolean firstHandlerDone = new AtomicBoolean();
                    final CountDownLatch rowEntered = new CountDownLatch(1);
                    final CountDownLatch firstEntered = new CountDownLatch(1);
                    final CountDownLatch secondEntered = new CountDownLatch(1);
                    final CountDownLatch closeFirst = new CountDownLatch(1);
                    final CountDownLatch closeSecond = new CountDownLatch(1);
                    final CountDownLatch closeSource = new CountDownLatch(1);

                    final Stream<Integer> source = Stream.of(1).onEachSave(log.statement(), 8, 0, (value, stmt) -> {
                        rowEntered.countDown();
                        await(closeFirst);
                        close(first.get());
                        events.add(firstHandlerDone.get() ? "row owner's close waited" : "row owner's close returned at once");
                    });

                    final Runnable firstHandler = () -> {
                        firstEntered.countDown();
                        await(closeSecond);
                        close(second.get());
                        events.add("first handler done");
                        firstHandlerDone.set(true);
                    };
                    final Runnable secondHandler = () -> {
                        secondEntered.countDown();
                        await(closeSource);
                        source.close(); // waits for the in-flight row
                        events.add("second handler closed the JDBC stream, batches " + log.batches);
                    };

                    first.set(seqFirst ? Seq.<Integer, RuntimeException> of(2).onClose(firstHandler) : Stream.of(2).onClose(firstHandler));
                    second.set(seqFirst ? Stream.of(3).onClose(secondHandler) : Seq.<Integer, RuntimeException> of(3).onClose(secondHandler));

                    final Closer rowOwner = new Closer("row-owner", () -> assertEquals(1, source.iterator().next()));
                    await(rowEntered);
                    final Closer firstOwner = new Closer("first-owner", () -> close(first.get()));
                    await(firstEntered);
                    final Closer secondOwner = new Closer("second-owner", () -> close(second.get()));
                    await(secondEntered);

                    try {
                        if (rowOwnerWaitsLast) {
                            closeSource.countDown();
                            secondOwner.awaitParkedInClose(); // waits for the row
                            closeSecond.countDown();
                            firstOwner.awaitParkedInClose(); // waits for the second pipeline
                            closeFirst.countDown(); // the row owner's close completes the cycle
                        } else {
                            closeFirst.countDown();
                            rowOwner.awaitParkedInClose(); // waits for the first pipeline
                            closeSecond.countDown();
                            firstOwner.awaitParkedInClose(); // waits for the second pipeline
                            closeSource.countDown(); // the row waiter completes the cycle and releases the row owner
                        }
                    } finally {
                        closeFirst.countDown();
                        closeSecond.countDown();
                        closeSource.countDown();
                    }

                    rowOwner.joinWithoutFailure();
                    secondOwner.joinWithoutFailure();
                    firstOwner.joinWithoutFailure();

                    assertEquals(
                            Arrays.asList("row owner's close returned at once", "second handler closed the JDBC stream, batches [1]", "first handler done"),
                            events, label);
                    assertEquals(Arrays.asList(1), log.batches, label);
                    assertTrue(source.isClosed(), label);
                }
            }
        });
    }
}
