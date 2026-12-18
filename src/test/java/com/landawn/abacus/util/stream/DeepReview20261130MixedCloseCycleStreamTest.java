package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.StringWriter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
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

    @Test
    void subscriberCanCloseTheMainStreamAfterTakingOverItsInput() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final AtomicReference<Stream<Integer>> owner = new AtomicReference<>();
            final List<Integer> order = Collections.synchronizedList(new ArrayList<>());
            final Stream<Integer> main = Stream.of(1, 2).onClose(() -> order.add(4)).addSubscriber(subscriber -> {
                order.addAll(subscriber.toList());
                owner.get().close();
                order.add(3);
            }, 1, 1000, command -> Thread.ofPlatform().daemon(true).start(command));
            owner.set(main);

            main.close();
            assertEquals(List.of(1, 2, 3, 4), order);
        });
    }

    @Test
    void aSubscriberAlreadyWaitingForMainCloseFinishesBeforeMainCleanup() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final AtomicReference<Stream<Integer>> owner = new AtomicReference<>();
            final AtomicBoolean completed = new AtomicBoolean();
            final IllegalStateException failure = new IllegalStateException("subscriber failed after nested close");
            final Stream<Integer> main = Stream.of(1).onClose(() -> assertTrue(completed.get())).addSubscriber(subscriber -> {
                assertEquals(1, subscriber.count());
                owner.get().close();
                completed.set(true);
                throw failure;
            }, 1, 1000, command -> {
                // Force the subscriber to wait before execute() returns to the main close.
                final Closer worker = new Closer("subscriber-closing-main", command);
                worker.awaitParkedInClose();
            });
            owner.set(main);

            assertSame(failure, assertThrows(IllegalStateException.class, main::close));
            assertTrue(completed.get());
            assertEquals(0, failure.getSuppressed().length);
        });
    }

    @Test
    void cancellingASubscriberBeforeItStartsStillReleasesTheMainStream() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer> main = Stream.of(1)
                    .onClose(closed::incrementAndGet)
                    .addSubscriber(subscriber -> fail("cancelled before dispatch"), 1, 1000, task -> assertTrue(((Future<?>) task).cancel(false)));

            assertThrows(CancellationException.class, main::close);
            main.close();
            assertEquals(1, closed.get());
        });
    }

    @Test
    void subscriberCleanupCanCloseTheSequenceThatInitiatedTheHandoff() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final AtomicReference<Runnable> closeSequence = new AtomicReference<>();
            final List<Integer> order = Collections.synchronizedList(new ArrayList<>());
            final Stream<Integer> main = Stream.of(1, 2).onClose(() -> order.add(4)).addSubscriber(subscriber -> {
                subscriber.onClose(() -> {
                    closeSequence.get().run();
                    order.add(3);
                });
                order.addAll(subscriber.iteratorEx().toList());
            }, 1, 1000, command -> Thread.ofPlatform().daemon(true).start(command));
            final var sequence = Seq.of(1).onClose(main::close);
            closeSequence.set(sequence::close);

            sequence.close();
            assertEquals(List.of(1, 2, 3, 4), order);
        });
    }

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

    @Test
    public void relatedStageWaitsForTheFinalFlushBeforeRunningHandlers() throws Exception {
        final CountDownLatch flushing = new CountDownLatch(1);
        final CountDownLatch finish = new CountDownLatch(1);
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final StringWriter output = new StringWriter() {
            @Override
            public void flush() {
                flushing.countDown();
                await(finish);
                events.add("flushed");
            }
        };
        final Stream<String> writer = Stream.of("a").onEachSave(s -> s, output);
        final Stream<String> view = writer.map(s -> s).onClose(() -> events.add("closed"));
        assertEquals("a", view.iteratorEx().next());
        final Closer first = new Closer("flushing writer", writer::close);
        final Closer second;
        try {
            await(flushing);
            second = new Closer("closing related stage", view::close);
            second.awaitParkedInClose();
            assertTrue(events.isEmpty());
        } finally {
            finish.countDown();
        }
        first.joinWithoutFailure();
        second.joinWithoutFailure();
        assertEquals(List.of("flushed", "closed"), events);
    }

    @Test
    public void nestedCloseDuringFlushPreservesBothFailures() {
        final IllegalStateException flushFailure = new IllegalStateException("flush");
        final IllegalStateException closeFailure = new IllegalStateException("nested close");
        final AtomicReference<Stream<String>> other = new AtomicReference<>();
        final StringWriter output = new StringWriter() {
            @Override
            public void flush() {
                other.get().close();
                throw flushFailure;
            }
        };
        final Stream<String> writer = Stream.of("a").onEachSave(s -> s, output);
        other.set(writer.map(s -> s).onClose(() -> {
            throw closeFailure;
        }));
        assertEquals("a", other.get().iteratorEx().next());
        assertSame(flushFailure, assertThrows(IllegalStateException.class, writer::close));
        assertEquals(List.of(closeFailure), Arrays.asList(flushFailure.getSuppressed()));
        other.get().close();
        writer.close();
    }

    @Test
    public void closingTwoWritersWhoseFlushClosesTheOtherPipeline() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final CountDownLatch flushing = new CountDownLatch(2);
            final AtomicInteger closed = new AtomicInteger();
            class Output extends StringWriter {
                Stream<String> other;
                int flushes;

                @Override
                public void flush() {
                    flushes++;
                    flushing.countDown();
                    await(flushing);
                    other.close();
                }
            }

            final Output a = new Output();
            final Output b = new Output();
            final Stream<String> first = Stream.of("a").onEachSave(s -> s, a);
            final Stream<String> second = Stream.of("b").onEachSave(s -> s, b);
            // Distinct stages share each writer's cleanup. Both flush callbacks must be able to enter
            // the other writer's close protocol without holding a monitor the other callback needs.
            a.other = second.map(s -> s).onClose(closed::incrementAndGet);
            b.other = first.map(s -> s).onClose(closed::incrementAndGet);
            assertEquals("a", b.other.iteratorEx().next());
            assertEquals("b", a.other.iteratorEx().next());

            final Closer closeFirst = new Closer("first writer", first::close);
            final Closer closeSecond = new Closer("second writer", second::close);
            closeFirst.joinWithoutFailure();
            closeSecond.joinWithoutFailure();

            assertEquals(1, a.flushes);
            assertEquals(1, b.flushes);
            assertEquals(2, closed.get());
            assertEquals("a\n", a.toString());
            assertEquals("b\n", b.toString());
        });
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
