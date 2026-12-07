package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for the deep review 2026-11-30 (round 5, Q-3): {@code Seq.close()} uses the close-ownership protocol of
 * {@code StreamBase.close()} instead of the sequence's monitor. One thread claims the close and runs the handlers, a
 * later closer waits for it, a reentrant close returns, and a cycle of closers that would wait for each other across
 * threads is recognised, so that the close cycle of the audit (a's handler closes b while b's handler closes a, the two
 * closed from two threads) returns instead of blocking both threads for ever.
 *
 * <p>The tests are synchronised with latches and thread states only. Every wait inside a handler is a timed one, so a
 * closer that is parked without a timeout ({@code WAITING}, or {@code BLOCKED} for the former monitor) is waiting for
 * another thread's close.</p>
 */
public class DeepReview20261130SeqCloseCycleTest extends TestBase {

    private static final long TIMEOUT_SECONDS = 30;

    /** For the scenarios that used to deadlock: the base run pays this once per such test. */
    private static final Duration CYCLE_TIMEOUT = Duration.ofSeconds(10);

    private static final Duration TEST_TIMEOUT = Duration.ofSeconds(120);

    private static final int REPEATS = 200;

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        final Thread t = new Thread(r, "DeepReview20261130SeqCloseCycleTest-pool");
        t.setDaemon(true);
        return t;
    });

    @AfterAll
    public static void shutdownPool() {
        POOL.shutdownNow();
    }

    /** A daemon thread running one body; daemon so that a deadlocked pair (the base) cannot keep the JVM alive. */
    private static final class Closer {
        private final Thread thread;
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile Throwable failure;
        private volatile boolean interruptedAfterwards;

        Closer(final String name, final Runnable body) {
            thread = new Thread(() -> {
                try {
                    body.run();
                } catch (final Throwable e) {
                    failure = e;
                } finally {
                    interruptedAfterwards = Thread.currentThread().isInterrupted();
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
     * Waits until {@code closer} is parked without a timeout, that is inside {@code close()} waiting for the owner of
     * the close (every other wait of these tests is a timed one).
     */
    private static void awaitParkedInClose(final Closer closer) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);

        while (true) {
            final Thread.State state = closer.thread.getState();

            if (state == Thread.State.WAITING || state == Thread.State.BLOCKED) {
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

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(final Throwable e) throws E {
        throw (E) e;
    }

    private static Seq<Integer, RuntimeException> newSeq() {
        return Seq.<Integer, RuntimeException> of(1, 2, 3);
    }

    private static void assertClosed(final Seq<?, ?> seq) {
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> seq.onClose(() -> {
        }));
        assertEquals("This sequence is already closed.", e.getMessage());
        assertThrows(IllegalStateException.class, () -> seq.skip(1));
    }

    private static <T> T get(final Future<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The defect: close cycles across threads
    // ---------------------------------------------------------------------------------------------------------------

    /** The scenario of the audit ($SC/rv4/a2/probe/PF7): both threads were BLOCKED for ever. */
    @Test
    @SuppressWarnings("unchecked")
    public void testTwoThreadCloseCycleReturnsInBothThreads() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final CountDownLatch inA = new CountDownLatch(1);
            final CountDownLatch inB = new CountDownLatch(1);
            final AtomicInteger runsA = new AtomicInteger();
            final AtomicInteger runsB = new AtomicInteger();
            final boolean[] handlerDone = new boolean[2];
            final AtomicInteger nestedCloseSawTheOtherFinished = new AtomicInteger();
            final Object monitor = new Object();
            final Seq<Integer, RuntimeException>[] h = new Seq[2];

            h[0] = newSeq().onClose(() -> {
                runsA.incrementAndGet();
                inA.countDown();
                await(inB); // now each thread owns the close of its sequence
                h[1].close();

                synchronized (monitor) {
                    if (handlerDone[1]) {
                        nestedCloseSawTheOtherFinished.incrementAndGet();
                    }

                    handlerDone[0] = true;
                }
            });
            h[1] = newSeq().onClose(() -> {
                runsB.incrementAndGet();
                inB.countDown();
                await(inA);
                h[0].close();

                synchronized (monitor) {
                    if (handlerDone[0]) {
                        nestedCloseSawTheOtherFinished.incrementAndGet();
                    }

                    handlerDone[1] = true;
                }
            });

            final Closer t1 = new Closer("cycle-a", () -> h[0].close()).start();
            final Closer t2 = new Closer("cycle-b", () -> h[1].close()).start();

            t1.joinWithoutFailure();
            t2.joinWithoutFailure();

            assertEquals(1, runsA.get());
            assertEquals(1, runsB.get());
            // Exactly one of the two nested closes gave way (it returned while the other sequence's handler was still
            // running); the other one waited until the handlers it waited for had finished.
            assertEquals(1, nestedCloseSawTheOtherFinished.get());
            assertClosed(h[0]);
            assertClosed(h[1]);

            // closed for good: nothing runs again
            h[0].close();
            h[1].close();
            assertEquals(1, runsA.get());
            assertEquals(1, runsB.get());
        });
    }

    /** The same cycle, entered through derived stages: the handlers of the sources close the other pipeline's last stage. */
    @Test
    @SuppressWarnings("unchecked")
    public void testTwoThreadCloseCycleThroughDerivedStages() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final CountDownLatch inA = new CountDownLatch(1);
            final CountDownLatch inB = new CountDownLatch(1);
            final AtomicInteger runsA = new AtomicInteger();
            final AtomicInteger runsB = new AtomicInteger();
            final Seq<Integer, RuntimeException>[] source = new Seq[2];
            final Seq<Integer, RuntimeException>[] last = new Seq[2];

            source[0] = newSeq().onClose(() -> {
                runsA.incrementAndGet();
                inA.countDown();
                await(inB);
                last[1].close();
            });
            source[1] = newSeq().onClose(() -> {
                runsB.incrementAndGet();
                inB.countDown();
                await(inA);
                last[0].close();
            });
            last[0] = source[0].map(x -> x + 1).filter(x -> x > 0);
            last[1] = source[1].filter(x -> x > 0).map(x -> x + 1);

            final Closer t1 = new Closer("derived-cycle-a", () -> last[0].close()).start();
            final Closer t2 = new Closer("derived-cycle-b", () -> last[1].close()).start();

            t1.joinWithoutFailure();
            t2.joinWithoutFailure();

            assertEquals(1, runsA.get());
            assertEquals(1, runsB.get());
            assertClosed(source[0]);
            assertClosed(source[1]);
            assertClosed(last[0]);
            assertClosed(last[1]);
        });
    }

    /** a's handler closes b, b's closes c, c's closes a; three threads close one sequence each. */
    @Test
    @SuppressWarnings("unchecked")
    public void testThreeSequenceCloseCycle() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final int n = 3;
            final CountDownLatch allInside = new CountDownLatch(n);
            final AtomicInteger[] runs = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
            final boolean[] handlerDone = new boolean[n];
            final AtomicInteger nestedCloseSawTheNextFinished = new AtomicInteger();
            final Object monitor = new Object();
            final Seq<Integer, RuntimeException>[] h = new Seq[n];

            for (int i = 0; i < n; i++) {
                final int self = i;
                final int next = (i + 1) % n;

                h[i] = newSeq().onClose(() -> {
                    runs[self].incrementAndGet();
                    allInside.countDown();
                    await(allInside); // every thread owns the close of its sequence
                    h[next].close();

                    synchronized (monitor) {
                        if (handlerDone[next]) {
                            nestedCloseSawTheNextFinished.incrementAndGet();
                        }

                        handlerDone[self] = true;
                    }
                });
            }

            final Closer[] closers = new Closer[n];

            for (int i = 0; i < n; i++) {
                final int self = i;
                closers[i] = new Closer("cycle3-" + i, () -> h[self].close()).start();
            }

            for (final Closer closer : closers) {
                closer.joinWithoutFailure();
            }

            for (int i = 0; i < n; i++) {
                assertEquals(1, runs[i].get());
                assertClosed(h[i]);
            }

            // Two closers waited (each saw the sequence it closed finished); the one that completed the cycle did not.
            assertEquals(n - 1, nestedCloseSawTheNextFinished.get());
        });
    }

    /** The cycle with failing handlers: each thread gets the failure of its own handlers, and only that. */
    @Test
    @SuppressWarnings("unchecked")
    public void testCloseCycleWithFailingHandlersGivesEachOwnerItsOwnFailure() {
        assertTimeoutPreemptively(CYCLE_TIMEOUT, () -> {
            final CountDownLatch inA = new CountDownLatch(1);
            final CountDownLatch inB = new CountDownLatch(1);
            final Seq<Integer, RuntimeException>[] h = new Seq[2];

            h[0] = newSeq().onClose(() -> {
                inA.countDown();
                await(inB);
                h[1].close();
                throw new IllegalStateException("a1");
            }).onClose(() -> {
                throw new IllegalArgumentException("a2");
            });
            h[1] = newSeq().onClose(() -> {
                inB.countDown();
                await(inA);
                h[0].close();
                throw new UnsupportedOperationException("b1");
            }).onClose(() -> DeepReview20261130SeqCloseCycleTest.<RuntimeException> sneakyThrow(new IOException("b2")));

            final Closer t1 = new Closer("failing-cycle-a", () -> h[0].close()).start();
            final Closer t2 = new Closer("failing-cycle-b", () -> h[1].close()).start();

            final Throwable failureA = t1.join();
            final Throwable failureB = t2.join();

            assertEquals(IllegalStateException.class, failureA.getClass());
            assertEquals("a1", failureA.getMessage());
            assertEquals(1, failureA.getSuppressed().length);
            assertEquals("a2", failureA.getSuppressed()[0].getMessage());

            assertEquals(UnsupportedOperationException.class, failureB.getClass());
            assertEquals("b1", failureB.getMessage());
            assertEquals(1, failureB.getSuppressed().length);
            assertEquals(IOException.class, failureB.getSuppressed()[0].getClass());

            assertClosed(h[0]);
            assertClosed(h[1]);
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What must stay as it was
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSecondCloserWaitsForTheFirstClosersHandlersAndSeesTheSequenceClosed() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final List<String> events = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch inHandler = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final Seq<Integer, RuntimeException> seq = newSeq().onClose(() -> {
                events.add("first-start");
                inHandler.countDown();
                await(release);
                events.add("first-end");
            }).onClose(() -> events.add("second"));

            final Closer owner = new Closer("owner", seq::close).start();
            await(inHandler);

            final Closer waiter = new Closer("waiter", () -> {
                seq.close();
                events.add("waiter-returned");
                assertClosed(seq);
            }).start();

            awaitParkedInClose(waiter);
            assertFalse(waiter.hasReturned());
            assertFalse(owner.hasReturned());
            assertClosed(seq); // closed for everybody else as soon as the close is claimed

            release.countDown();
            owner.joinWithoutFailure();
            waiter.joinWithoutFailure();

            assertEquals(Arrays.asList("first-start", "first-end", "second", "waiter-returned"), events);
        });
    }

    @Test
    public void testChainOfWaitersWithoutCycle() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final List<String> events = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch inA = new CountDownLatch(1);
            final CountDownLatch inB = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final Seq<Integer, RuntimeException> a = newSeq().onClose(() -> {
                inA.countDown();
                await(release);
                events.add("a-done");
            });
            final Seq<Integer, RuntimeException> b = newSeq().onClose(() -> {
                inB.countDown();
                a.close(); // waits for the owner of a
                events.add("b-done");
            });

            final Closer ownerOfA = new Closer("owner-of-a", a::close).start();
            await(inA);
            final Closer ownerOfB = new Closer("owner-of-b", b::close).start();
            await(inB);
            awaitParkedInClose(ownerOfB);
            final Closer waiterForB = new Closer("waiter-for-b", () -> {
                b.close(); // waits for the owner of b, which waits for the owner of a: a chain, not a cycle
                events.add("waiter-returned");
            }).start();
            awaitParkedInClose(waiterForB);

            assertFalse(ownerOfA.hasReturned());
            assertFalse(ownerOfB.hasReturned());
            assertFalse(waiterForB.hasReturned());

            release.countDown();
            ownerOfA.joinWithoutFailure();
            ownerOfB.joinWithoutFailure();
            waiterForB.joinWithoutFailure();

            assertEquals(Arrays.asList("a-done", "b-done", "waiter-returned"), events);
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testReentrantCloseFromAHandlerReturns() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final List<String> events = new ArrayList<>();
            final Seq<Integer, RuntimeException>[] h = new Seq[1];
            h[0] = newSeq().onClose(() -> {
                events.add("first");
                h[0].close();
                events.add("first-done");
            }).onClose(() -> events.add("second"));

            h[0].close();

            assertEquals(Arrays.asList("first", "first-done", "second"), events);
            assertClosed(h[0]);

            // the handler of the source closes the derived sequence that is being closed
            final List<String> derivedEvents = new ArrayList<>();
            final Seq<Integer, RuntimeException>[] last = new Seq[1];
            final Seq<Integer, RuntimeException> source = newSeq().onClose(() -> {
                derivedEvents.add("h0");
                last[0].close();
                derivedEvents.add("h0-done");
            });
            last[0] = source.map(x -> x + 1).onClose(() -> derivedEvents.add("h1"));

            last[0].close();

            assertEquals(Arrays.asList("h0", "h0-done", "h1"), derivedEvents);
            assertClosed(source);
            assertClosed(last[0]);

            // a cycle within one thread: a's handler closes b, b's handler closes a
            final List<String> log = new ArrayList<>();
            final Seq<Integer, RuntimeException>[] c = new Seq[2];
            c[0] = newSeq().onClose(() -> {
                log.add("a");
                c[1].close();
                log.add("a-done");
            });
            c[1] = newSeq().onClose(() -> {
                log.add("b");
                c[0].close();
                log.add("b-done");
            });

            c[0].close();
            c[1].close();

            assertEquals(Arrays.asList("a", "b", "b-done", "a-done"), log);
        });
    }

    /** The owner closes again from a handler while another thread already waits for it (a cycle of length one). */
    @Test
    public void testReentrantCloseReturnsWhileAnotherCloserWaits() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final List<String> events = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch inHandler = new CountDownLatch(1);
            final CountDownLatch waiterParked = new CountDownLatch(1);
            final Seq<Integer, RuntimeException>[] h = new Seq[1];
            h[0] = newSeq().onClose(() -> {
                inHandler.countDown();
                await(waiterParked);
                h[0].close(); // reentrant, and by now contended
                events.add("reentrant-close-returned");
            });

            final Closer owner = new Closer("owner", () -> h[0].close()).start();
            await(inHandler);
            final Closer waiter = new Closer("waiter", () -> {
                h[0].close();
                events.add("waiter-returned");
            }).start();
            awaitParkedInClose(waiter);
            waiterParked.countDown();

            owner.joinWithoutFailure();
            waiter.joinWithoutFailure();

            assertEquals(Arrays.asList("reentrant-close-returned", "waiter-returned"), events);
            assertClosed(h[0]);
        });
    }

    @Test
    public void testEveryHandlerRunsExactlyOnceUnderEightConcurrentClosers() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final int closers = 8;

            for (int repeat = 0; repeat < REPEATS; repeat++) {
                final AtomicInteger[] runs = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
                final AtomicInteger finished = new AtomicInteger();
                final Seq<Integer, RuntimeException> seq = newSeq().onClose(() -> {
                    runs[0].incrementAndGet();
                    finished.incrementAndGet();
                }).onClose(() -> {
                    runs[1].incrementAndGet();
                    Thread.yield(); // widen the window in which the other closers arrive
                    finished.incrementAndGet();
                }).onClose(() -> {
                    runs[2].incrementAndGet();
                    finished.incrementAndGet();
                });
                final CyclicBarrier barrier = new CyclicBarrier(closers);
                final List<Future<Integer>> futures = new ArrayList<>();

                for (int i = 0; i < closers; i++) {
                    futures.add(POOL.submit(() -> {
                        barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                        seq.close();
                        return finished.get(); // whoever returns from close() must find every handler finished
                    }));
                }

                for (final Future<Integer> future : futures) {
                    assertEquals(3, get(future).intValue());
                }

                for (final AtomicInteger run : runs) {
                    assertEquals(1, run.get());
                }

                assertClosed(seq);
            }
        });
    }

    @Test
    public void testFailingHandlersUnderEightConcurrentClosersThrowToTheOwnerOnly() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final int closers = 8;

            for (int repeat = 0; repeat < REPEATS; repeat++) {
                final AtomicInteger runs = new AtomicInteger();
                final Seq<Integer, RuntimeException> seq = newSeq().onClose(() -> {
                    runs.incrementAndGet();
                    throw new IllegalStateException("first");
                }).onClose(runs::incrementAndGet).onClose(() -> {
                    runs.incrementAndGet();
                    throw new IllegalArgumentException("third");
                });
                final CyclicBarrier barrier = new CyclicBarrier(closers);
                final List<Future<Void>> futures = new ArrayList<>();

                for (int i = 0; i < closers; i++) {
                    futures.add(POOL.submit((Callable<Void>) () -> {
                        barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                        seq.close();
                        return null;
                    }));
                }

                final List<Throwable> failures = new ArrayList<>();

                for (final Future<Void> future : futures) {
                    try {
                        get(future);
                    } catch (final ExecutionException e) {
                        failures.add(e.getCause());
                    }
                }

                assertEquals(3, runs.get());
                assertEquals(1, failures.size());
                assertEquals(IllegalStateException.class, failures.get(0).getClass());
                assertEquals("first", failures.get(0).getMessage());
                assertEquals(1, failures.get(0).getSuppressed().length);
                assertEquals("third", failures.get(0).getSuppressed()[0].getMessage());
                assertClosed(seq);
            }
        });
    }

    @Test
    public void testHandlerFailuresFirstThrownOthersSuppressed() {
        final AtomicInteger runs = new AtomicInteger();
        final IllegalStateException same = new IllegalStateException("same");
        final Seq<Integer, RuntimeException> seq = newSeq().onClose(() -> {
            runs.incrementAndGet();
            throw same;
        }).onClose(() -> {
            runs.incrementAndGet();
            DeepReview20261130SeqCloseCycleTest.<RuntimeException> sneakyThrow(new IOException("checked"));
        }).onClose(() -> {
            runs.incrementAndGet();
            throw same; // not suppressed into itself
        }).onClose(() -> {
            runs.incrementAndGet();
            throw new AssertionError("error");
        });

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, seq::close);

        assertSame(same, thrown);
        assertEquals(4, runs.get());
        assertEquals(2, thrown.getSuppressed().length);
        assertEquals(IOException.class, thrown.getSuppressed()[0].getClass());
        assertEquals(AssertionError.class, thrown.getSuppressed()[1].getClass());
        assertClosed(seq);

        seq.close(); // closed: no handler runs again and nothing is thrown again
        assertEquals(4, runs.get());

        // a terminal failure keeps primacy over the failure of a close handler
        final IllegalArgumentException terminal = assertThrows(IllegalArgumentException.class, () -> newSeq().onClose(() -> {
            throw new IllegalStateException("handler");
        }).map(x -> {
            throw new IllegalArgumentException("mapper");
        }).toList());

        assertEquals("mapper", terminal.getMessage());
        assertEquals(1, terminal.getSuppressed().length);
        assertEquals("handler", terminal.getSuppressed()[0].getMessage());

        // a first failure that is an Error is thrown as that Error, after the remaining handlers
        final AtomicInteger later = new AtomicInteger();
        final Seq<Integer, RuntimeException> failing = newSeq().onClose(() -> {
            throw new AssertionError("error first");
        }).onClose(later::incrementAndGet);

        assertEquals("error first", assertThrows(AssertionError.class, failing::close).getMessage());
        assertEquals(1, later.get());
        assertClosed(failing);
    }

    /**
     * The owner of {@code a} and a closer that waits for it (from a handler of {@code c}) both have failing handlers:
     * each gets the first failure of its own handlers with the later ones suppressed, and the nested, waiting
     * {@code a.close()} returns normally - the failure of {@code a}'s handlers belongs to the thread that ran them.
     */
    @Test
    public void testWaitingCloserAndOwnerBothGetTheirOwnFailure() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final CountDownLatch inA = new CountDownLatch(1);
            final CountDownLatch inC = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final List<String> events = Collections.synchronizedList(new ArrayList<>());
            final Seq<Integer, RuntimeException> a = newSeq().onClose(() -> {
                throw new IllegalStateException("a1");
            }).onClose(() -> {
                inA.countDown();
                await(release);
                events.add("a2-done");
            }).onClose(() -> {
                throw new IllegalArgumentException("a3");
            });
            final Seq<Integer, RuntimeException> c = newSeq().onClose(() -> {
                throw new UnsupportedOperationException("c1");
            }).onClose(() -> {
                inC.countDown();
                a.close();
                events.add("nested-close-of-a-returned");
            }).onClose(() -> {
                throw new ArithmeticException("c3");
            });

            final Closer owner = new Closer("owner-of-a", a::close).start();
            await(inA);
            final Closer waiter = new Closer("owner-of-c", c::close).start();
            await(inC);
            awaitParkedInClose(waiter);
            assertFalse(waiter.hasReturned());
            release.countDown();

            final Throwable ownerFailure = owner.join();
            final Throwable waiterFailure = waiter.join();

            assertEquals(Arrays.asList("a2-done", "nested-close-of-a-returned"), events);

            assertNotNull(ownerFailure);
            assertEquals(IllegalStateException.class, ownerFailure.getClass());
            assertEquals("a1", ownerFailure.getMessage());
            assertEquals(1, ownerFailure.getSuppressed().length);
            assertEquals("a3", ownerFailure.getSuppressed()[0].getMessage());

            assertNotNull(waiterFailure);
            assertEquals(UnsupportedOperationException.class, waiterFailure.getClass());
            assertEquals("c1", waiterFailure.getMessage());
            assertEquals(1, waiterFailure.getSuppressed().length);
            assertEquals("c3", waiterFailure.getSuppressed()[0].getMessage());

            assertClosed(a);
            assertClosed(c);
        });
    }

    /** A plain second closer of a sequence whose handlers fail returns normally once they have finished. */
    @Test
    public void testWaiterIsReleasedWhenTheOwnersHandlersThrow() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final CountDownLatch inHandler = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final Seq<Integer, RuntimeException> seq = newSeq().onClose(() -> {
                inHandler.countDown();
                await(release);
                throw new AssertionError("handler error");
            });

            final Closer owner = new Closer("owner", seq::close).start();
            await(inHandler);
            final Closer waiter = new Closer("waiter", seq::close).start();
            awaitParkedInClose(waiter);
            release.countDown();

            final Throwable ownerFailure = owner.join();

            assertEquals(AssertionError.class, ownerFailure.getClass());
            assertEquals("handler error", ownerFailure.getMessage());
            assertNull(waiter.join());
            assertClosed(seq);
        });
    }

    /**
     * Runs "a closer is interrupted while it waits for the owner of the close" on what {@code factory} builds from a
     * close handler, and reports what could be observed.
     */
    private static String interruptedWaiterScenario(final Function<Runnable, AutoCloseable> factory) throws Exception {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch inHandler = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch waiterReturned = new CountDownLatch(1);
        final AutoCloseable closeable = factory.apply(() -> {
            inHandler.countDown();
            await(release);
            events.add("handler-done");
        });
        final Runnable close = () -> {
            try {
                closeable.close();
            } catch (final Exception e) {
                throw new AssertionError(e);
            }
        };

        final Closer owner = new Closer("owner", close).start();
        await(inHandler);
        final Closer waiter = new Closer("interrupted-waiter", () -> {
            close.run();
            events.add("waiter-returned");
            waiterReturned.countDown();
        }).start();

        awaitParkedInClose(waiter);
        waiter.thread.interrupt();

        // The interrupt must not end the wait. A correct close() can never count this latch down while the handler
        // is blocked, so the bounded wait is no race: it only gives a wrong implementation time to show itself.
        final boolean returnedOnInterrupt = waiterReturned.await(300, TimeUnit.MILLISECONDS);

        release.countDown();
        owner.joinWithoutFailure();
        waiter.joinWithoutFailure();

        return "returnedOnInterrupt=" + returnedOnInterrupt + ", interruptKept=" + waiter.interruptedAfterwards + ", events=" + events;
    }

    /** As StreamBase: the wait is not interruptible and the interrupt status is kept for the caller. */
    @Test
    public void testInterruptedWaiterKeepsWaitingAndKeepsItsInterruptAsStreamDoes() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final String seq = interruptedWaiterScenario(handler -> newSeq().onClose(handler));
            final String stream = interruptedWaiterScenario(handler -> Stream.of(1, 2, 3).onClose(handler));

            assertEquals("returnedOnInterrupt=false, interruptKept=true, events=[handler-done, waiter-returned]", seq);
            assertEquals(stream, seq);
        });
    }

    @Test
    public void testDerivedChainClosedFromTheMiddleAndFromBothEndsAtOnce() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final int stages = 5;

            for (int repeat = 0; repeat < REPEATS; repeat++) {
                final AtomicInteger[] runs = new AtomicInteger[stages];

                for (int i = 0; i < stages; i++) {
                    runs[i] = new AtomicInteger();
                }

                final List<Seq<Integer, RuntimeException>> chain = new ArrayList<>();
                chain.add(newSeq().onClose(runs[0]::incrementAndGet));
                chain.add(chain.get(0).map(x -> x + 1).onClose(runs[1]::incrementAndGet));
                chain.add(chain.get(1).filter(x -> x > 0).onClose(runs[2]::incrementAndGet));
                chain.add(chain.get(2).map(x -> x * 2).onClose(runs[3]::incrementAndGet));
                chain.add(chain.get(3).filter(x -> x > 1).onClose(runs[4]::incrementAndGet));

                // odd repeats: the two ends and the middle; even repeats: every stage, the ends and the middle twice
                final int[] targets = (repeat & 1) == 1 ? new int[] { 0, 2, 4 } : new int[] { 0, 1, 2, 3, 4, 0, 2, 4 };
                final CyclicBarrier barrier = new CyclicBarrier(targets.length);
                final List<Future<Void>> futures = new ArrayList<>();

                for (final int target : targets) {
                    futures.add(POOL.submit((Callable<Void>) () -> {
                        barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                        chain.get(target).close();
                        return null;
                    }));
                }

                for (final Future<Void> future : futures) {
                    get(future);
                }

                for (int i = 0; i < stages; i++) {
                    assertEquals(1, runs[i].get(), "handler of stage " + i);
                    assertClosed(chain.get(i));
                }
            }
        });
    }

    /** The order of the handlers over several stages is unchanged and the same as Stream's. */
    @Test
    public void testHandlerOrderOverSeveralStagesAsStream() {
        final List<String> seqLog = new ArrayList<>();
        final Seq<Integer, RuntimeException> source = newSeq().onClose(() -> seqLog.add("h0"));
        final Seq<Integer, RuntimeException> middle = source.map(x -> x + 1).onClose(() -> seqLog.add("h1")).filter(x -> x > 0).onClose(() -> seqLog.add("h2"));
        final Seq<Integer, RuntimeException> last = middle.map(x -> x * 2).onClose(() -> seqLog.add("h3"));

        assertArrayEquals(new Object[] { 4, 6, 8 }, last.toArray());

        final List<String> streamLog = new ArrayList<>();
        final Stream<Integer> stream = Stream.of(1, 2, 3)
                .onClose(() -> streamLog.add("h0"))
                .map(x -> x + 1)
                .onClose(() -> streamLog.add("h1"))
                .filter(x -> x > 0)
                .onClose(() -> streamLog.add("h2"))
                .map(x -> x * 2)
                .onClose(() -> streamLog.add("h3"));

        assertArrayEquals(new Object[] { 4, 6, 8 }, stream.toArray());

        assertEquals(Arrays.asList("h0", "h1", "h2", "h3"), seqLog);
        assertEquals(streamLog, seqLog);
        assertClosed(source);
        assertClosed(middle);
        assertClosed(last);

        // closed from the middle: the stages above the middle keep their handlers for their own close
        final List<String> log = new ArrayList<>();
        final Seq<Integer, RuntimeException> s0 = newSeq().onClose(() -> log.add("h0"));
        final Seq<Integer, RuntimeException> s1 = s0.map(x -> x + 1).onClose(() -> log.add("h1"));
        final Seq<Integer, RuntimeException> s2 = s1.filter(x -> x > 0).onClose(() -> log.add("h2"));

        s1.close();
        assertEquals(Arrays.asList("h0", "h1"), log);
        assertClosed(s0);
        assertClosed(s1);
        s2.close();
        assertEquals(Arrays.asList("h0", "h1", "h2"), log);
        assertClosed(s2);
    }

    /** A handler that onClose(..) accepted is run; one that arrives after the close was claimed is rejected. */
    @Test
    public void testOnCloseRacingWithCloseIsNeverSilentlyDropped() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            for (int repeat = 0; repeat < REPEATS * 2; repeat++) {
                final AtomicInteger runs = new AtomicInteger();
                final AtomicInteger earlier = new AtomicInteger();
                // every other sequence already has a handler (and so a registration lock) before the race
                final Seq<Integer, RuntimeException> seq = (repeat & 1) == 0 ? newSeq() : newSeq().onClose(earlier::incrementAndGet);
                final CyclicBarrier barrier = new CyclicBarrier(2);

                final Future<Boolean> registration = POOL.submit(() -> {
                    barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);

                    try {
                        seq.onClose(runs::incrementAndGet);
                        return true;
                    } catch (final IllegalStateException e) {
                        assertEquals("This sequence is already closed.", e.getMessage());
                        return false;
                    }
                });
                final Future<Integer> closing = POOL.submit(() -> {
                    barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    seq.close();
                    return runs.get();
                });

                final boolean registered = get(registration);
                final int runsSeenByTheCloser = get(closing);

                assertEquals(registered ? 1 : 0, runs.get());
                assertEquals(runs.get(), runsSeenByTheCloser);
                assertEquals((repeat & 1) == 0 ? 0 : 1, earlier.get());
                assertClosed(seq);
            }
        });
    }

    /**
     * Runs "another thread calls onClose(..) while the owner of the close is inside a handler" and reports what that
     * thread got. {@code onClose} is given the closeable built by {@code factory} and must register a no-op handler.
     */
    private static String onCloseDuringCloseScenario(final Function<Runnable, AutoCloseable> factory, final java.util.function.Consumer<AutoCloseable> onClose)
            throws Exception {
        final CountDownLatch inHandler = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AutoCloseable closeable = factory.apply(() -> {
            inHandler.countDown();
            await(release);
        });
        final Closer owner = new Closer("owner", () -> {
            try {
                closeable.close();
            } catch (final Exception e) {
                throw new AssertionError(e);
            }
        }).start();
        await(inHandler);

        final Closer registrar = new Closer("registrar", () -> onClose.accept(closeable)).start();
        // The handler is still blocked: a registration that waited for the close to finish cannot return here.
        final boolean returnedDuringClose = registrar.done.await(CYCLE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        final Throwable failure = registrar.failure;

        release.countDown();
        owner.joinWithoutFailure();
        registrar.join();

        return "returnedDuringClose=" + returnedDuringClose + ", failure=" + (failure == null ? null : failure.getClass().getSimpleName());
    }

    /**
     * An onClose(..) from another thread while the handlers run is rejected at once, as before and as Stream's is:
     * the sequence is closed for everybody else from the moment the close is claimed, not from the end of the handlers.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void testOnCloseFromAnotherThreadDuringCloseFailsAtOnceAsStream() {
        assertTimeoutPreemptively(TEST_TIMEOUT, () -> {
            final String seq = onCloseDuringCloseScenario(handler -> newSeq().onClose(handler), c -> ((Seq<Integer, RuntimeException>) c).onClose(() -> {
            }));
            final String stream = onCloseDuringCloseScenario(handler -> Stream.of(1, 2, 3).onClose(handler), c -> ((Stream<Integer>) c).onClose(() -> {
            }));

            assertEquals("returnedDuringClose=true, failure=IllegalStateException", seq);
            assertEquals(stream, seq);
        });
    }

    @Test
    public void testCloseWithoutHandlersAndRepeatedClose() {
        final Seq<Integer, RuntimeException> plain = newSeq();
        plain.close();
        plain.close();
        assertClosed(plain);

        final Seq<Integer, RuntimeException> source = newSeq();
        final Seq<Integer, RuntimeException> derived = source.map(x -> x + 1).filter(x -> x > 2);
        assertEquals(2, derived.count());
        assertClosed(derived);
        assertClosed(source);
        derived.close();
        source.close();

        final AtomicInteger runs = new AtomicInteger();
        final Seq<Integer, RuntimeException> withHandler = newSeq().onClose(runs::incrementAndGet).onClose(runs::incrementAndGet);
        assertEquals(Arrays.asList(1, 2, 3), withHandler.toList());
        assertEquals(2, runs.get());
        withHandler.close();
        assertEquals(2, runs.get());
        assertClosed(withHandler);
    }
}
