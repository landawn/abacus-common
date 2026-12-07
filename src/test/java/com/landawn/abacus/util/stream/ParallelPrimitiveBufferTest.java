package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.LongIterator;

public class ParallelPrimitiveBufferTest extends TestBase {

    /**
     * With {@code cancelUncompletedThreads}, {@code close()} interrupts a worker that is still inside its source's
     * {@code nextLong()}. The source restores the interrupt flag, so the worker's next {@code lockInterruptibly()} throws
     * {@code InterruptedException} after publication has already stopped. That cancellation must not be recorded as a
     * failure: the consumer still drains the value {@code close()} kept and then sees a normal end of the stream.
     */
    @Test
    @Timeout(30)
    public void testCloseWithCancelUncompletedThreadsDoesNotRecordSpuriousExecutionException() throws InterruptedException {
        for (int round = 0; round < 3; round++) {
            final CountDownLatch insideSource = new CountDownLatch(1);
            final CountDownLatch neverReleased = new CountDownLatch(1);
            final AtomicBoolean sourceInterrupted = new AtomicBoolean();
            final ExecutorService workerPool = Executors.newSingleThreadExecutor();

            final LongIterator source = new LongIterator() {
                private long count = 0;

                @Override
                public boolean hasNext() {
                    return count < 100;
                }

                @Override
                public long nextLong() {
                    final long val = ++count;

                    if (val == 3) {
                        insideSource.countDown();

                        try {
                            neverReleased.await(10, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            sourceInterrupted.set(true);
                            Thread.currentThread().interrupt();
                        }
                    }

                    return val;
                }
            };

            try {
                final LongStream stream = ParallelPrimitiveBuffer.concatLong(Arrays.asList(source), true, new AsyncExecutor(workerPool));
                final LongIterator iter = stream.iterator();

                assertTrue(iter.hasNext());
                assertEquals(1L, iter.nextLong());
                assertTrue(insideSource.await(5, TimeUnit.SECONDS), "Timed out waiting for the worker to enter its source");

                stream.close();

                // The worker task has ended (and recorded whatever it was going to record) once its pool terminates.
                workerPool.shutdown();
                assertTrue(workerPool.awaitTermination(5, TimeUnit.SECONDS), "Cancelled worker should finish");
                assertTrue(sourceInterrupted.get(), "close() must interrupt the worker held inside its source");

                final long drained = assertDoesNotThrow(() -> {
                    long n = 0;

                    while (iter.hasNext()) {
                        iter.nextLong();
                        n++;
                    }

                    return n;
                }, "A cancellation interrupt after close() must not be rethrown while draining the kept values");

                assertEquals(1L, drained, "The value published before close() must still be delivered");
                assertFalse(iter.hasNext());
                assertFalse(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
                workerPool.shutdownNow();
            }
        }
    }

    /**
     * The consumer is interrupted while it waits in {@code hasNext()}, and a worker publishes a value before the consumer
     * gets {@code queueLock} back. {@code hasNext()} then returns that value, and the consumer's interrupt status must still
     * be set afterwards. The test holds {@code queueLock} itself so that the worker's publication and the consumer's
     * interrupted wake-up queue behind it in that order.
     */
    @Test
    @Timeout(30)
    public void testConsumerInterruptedWhileWaitingKeepsInterruptFlagWhenAValueArrives() throws Exception {
        final CountDownLatch insideSource = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<Thread> workerThread = new AtomicReference<>();

        final LongIterator source = new LongIterator() {
            private boolean done = false;

            @Override
            public boolean hasNext() {
                return !done;
            }

            @Override
            public long nextLong() {
                done = true;
                workerThread.set(Thread.currentThread());
                insideSource.countDown();

                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }

                return 42L;
            }
        };

        final ExecutorService workerPool = Executors.newSingleThreadExecutor();
        final Class<?> ringClass = Class.forName(ParallelPrimitiveBuffer.class.getName() + "$PrimitiveRing");
        final Constructor<?> ctor = ringClass.getDeclaredConstructor(List.class, boolean.class, AsyncExecutor.class);
        ctor.setAccessible(true);
        final LongIteratorEx ring = (LongIteratorEx) ctor.newInstance(new ArrayList<>(Arrays.asList(source)), false, new AsyncExecutor(workerPool));
        final ReentrantLock queueLock = (ReentrantLock) declaredField(ringClass, "queueLock").get(ring);
        final Condition notEmpty = (Condition) declaredField(ringClass, "notEmpty").get(ring);

        final AtomicBoolean hasNextResult = new AtomicBoolean();
        final AtomicBoolean interruptedAfterHasNext = new AtomicBoolean();
        final AtomicReference<Throwable> consumerFailure = new AtomicReference<>();
        final Thread consumer = new Thread(() -> {
            try {
                hasNextResult.set(ring.hasNext());
                interruptedAfterHasNext.set(Thread.currentThread().isInterrupted());
            } catch (final Throwable e) {
                consumerFailure.set(e);
            } finally {
                Thread.interrupted();
            }
        }, "ring-consumer");

        try {
            consumer.start();
            assertTrue(insideSource.await(5, TimeUnit.SECONDS), "Timed out waiting for the worker to enter its source");

            lockOnceConsumerWaits(queueLock, notEmpty);

            try {
                release.countDown();
                waitUntil(() -> queueLock.hasQueuedThread(workerThread.get()), "worker queued on queueLock");
                consumer.interrupt();
                waitUntil(() -> queueLock.hasQueuedThread(consumer), "interrupted consumer queued on queueLock");
            } finally {
                queueLock.unlock();
            }

            consumer.join(5000);
            assertFalse(consumer.isAlive(), "consumer did not finish");
            assertNull(consumerFailure.get(), "hasNext() must return the value published before the consumer resumed");
            assertTrue(hasNextResult.get());
            assertTrue(interruptedAfterHasNext.get(), "The consumer's interrupt status must be restored when hasNext() returns a value");
        } finally {
            release.countDown();
            ring.closeResource();
            workerPool.shutdownNow();
        }
    }

    private static Field declaredField(final Class<?> cls, final String name) throws NoSuchFieldException {
        final Field field = cls.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /**
     * Returns holding {@code lock} once a thread waits on {@code condition}.
     */
    private static void lockOnceConsumerWaits(final ReentrantLock lock, final Condition condition) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        while (true) {
            lock.lock();

            if (lock.hasWaiters(condition)) {
                return;
            }

            lock.unlock();

            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for the consumer to wait in hasNext()");
            }

            Thread.sleep(1);
        }
    }

    private static void waitUntil(final BooleanSupplier condition, final String what) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for: " + what);
            }

            Thread.sleep(1);
        }
    }

    @Test
    public void testPartialStartSubmissionFailureWithCancelReturnsEmptyWithoutSpuriousError() throws InterruptedException {
        final int bufferCapacity = StreamBase.calculateBufferedSize(2, 2);
        final CountDownLatch workerFilling = new CountDownLatch(1);
        final CountDownLatch workerExited = new CountDownLatch(1);
        final AtomicInteger submissions = new AtomicInteger();
        final ExecutorService backingPool = Executors.newSingleThreadExecutor();

        try {
            final AsyncExecutor failingSecondSubmit = new AsyncExecutor(command -> {
                if (submissions.incrementAndGet() == 1) {
                    backingPool.execute(() -> {
                        try {
                            command.run();
                        } finally {
                            workerExited.countDown();
                        }
                    });
                } else {
                    try {
                        workerFilling.await(5, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    // Allow worker 0 to hit notFull.await() before rejecting worker 1.
                    try {
                        Thread.sleep(20);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    throw new RejectedExecutionException("second worker rejected");
                }
            });

            final LongIterator worker0 = new LongIterator() {
                private long count = 0;

                @Override
                public boolean hasNext() {
                    return count < bufferCapacity * 8L;
                }

                @Override
                public long nextLong() {
                    final long val = ++count;
                    if (val >= bufferCapacity + 1) {
                        workerFilling.countDown();
                    }
                    return val;
                }
            };

            final LongIterator worker1 = LongIterator.of(100L, 200L);
            final List<LongIterator> workers = Arrays.asList(worker0, worker1);

            final LongStream stream = ParallelPrimitiveBuffer.concatLong(workers, true, failingSecondSubmit);
            final LongIterator iter = stream.iterator();

            final RejectedExecutionException thrown = assertThrows(RejectedExecutionException.class, iter::hasNext);
            assertEquals("second worker rejected", thrown.getMessage());

            assertTrue(workerExited.await(5, TimeUnit.SECONDS), "Cancelled first worker should exit promptly");

            // After partial start() failure cleanup, later calls must see a closed empty ring rather than ExecutionException.
            assertFalse(iter.hasNext());
        } finally {
            backingPool.shutdownNow();
        }
    }

    @Test
    public void testExternalWorkerInterruptWhileOnGoingStillSurfacesExecutionException() throws InterruptedException {
        final int bufferCapacity = StreamBase.calculateBufferedSize(1, 1);
        final CountDownLatch workerBlocked = new CountDownLatch(1);
        final AtomicReference<Thread> workerThread = new AtomicReference<>();

        final LongIterator worker = new LongIterator() {
            private long count = 0;

            @Override
            public boolean hasNext() {
                return count < bufferCapacity * 8L;
            }

            @Override
            public long nextLong() {
                workerThread.compareAndSet(null, Thread.currentThread());
                final long val = ++count;
                if (val >= bufferCapacity + 2) {
                    workerBlocked.countDown();
                }
                return val;
            }
        };

        final LongStream stream = ParallelPrimitiveBuffer.concatLong(Arrays.asList(worker), false, null);
        final LongIterator iter = stream.iterator();

        try {
            assertTrue(iter.hasNext());
            iter.nextLong();
            assertTrue(workerBlocked.await(5, TimeUnit.SECONDS));

            // Allow worker to enter notFull.await() while onGoing is still true, then interrupt it externally.
            Thread.sleep(20);
            workerThread.get().interrupt();

            final RuntimeException thrown = assertThrows(RuntimeException.class, () -> {
                while (iter.hasNext()) {
                    iter.nextLong();
                }
            });

            assertInstanceOf(InterruptedException.class, thrown.getCause());
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            stream.close();
        }
    }

    @Test
    @Timeout(20)
    public void testPrimitiveRingInlineShortCircuitInlineFailureAndCallerRunsPool() {
        // 1. limit(3) on inline executor (Runnable::run) pulls lazily and closes upstream sources promptly
        final AtomicInteger pullsA = new AtomicInteger();
        final AtomicInteger pullsB = new AtomicInteger();
        final AtomicBoolean closedA = new AtomicBoolean();
        final AtomicBoolean closedB = new AtomicBoolean();

        final IntStream srcA = IntStream.of(new com.landawn.abacus.util.IntIterator() {
            @Override
            public boolean hasNext() {
                return pullsA.get() < 500;
            }

            @Override
            public int nextInt() {
                return pullsA.incrementAndGet();
            }
        }).onClose(() -> closedA.set(true));

        final IntStream srcB = IntStream.of(new com.landawn.abacus.util.IntIterator() {
            @Override
            public boolean hasNext() {
                return pullsB.get() < 500;
            }

            @Override
            public int nextInt() {
                return pullsB.incrementAndGet() * 10;
            }
        }).onClose(() -> closedB.set(true));

        final int[] limited = srcA.parallel(2, Runnable::run).zipWith(srcB, Integer::sum).limit(3).toArray();
        assertEquals(3, limited.length);
        assertTrue(pullsA.get() < 50, "Inline source A should not drain all 500 elements: " + pullsA.get());
        assertTrue(pullsB.get() < 50, "Inline source B should not drain all 500 elements: " + pullsB.get());
        assertTrue(closedA.get());
        assertTrue(closedB.get());

        // 2. Inline source throwing RuntimeException propagates cleanly and closes sibling source
        final AtomicBoolean siblingClosed = new AtomicBoolean();
        final IntStream failingInline = IntStream.of(new com.landawn.abacus.util.IntIterator() {
            private int emitted;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                if (++emitted == 2) {
                    throw new IllegalStateException("inline source boom");
                }
                return emitted;
            }
        });
        final IntStream healthySibling = IntStream.range(0, 50).onClose(() -> siblingClosed.set(true));
        assertThrows(IllegalStateException.class, () -> failingInline.parallel(2, Runnable::run).zipWith(healthySibling, Integer::sum).toArray());
        assertTrue(siblingClosed.get());

        // 3. Mixed 1-thread pool + CallerRunsPolicy completes without deadlock or dropped elements
        final java.util.concurrent.ThreadPoolExecutor callerRunsPool = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(1), new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
        try {
            final int n = 300;
            final int[] expected = IntStream.range(0, n).map(i -> i + (i + 1) + (i + 2)).toArray();
            final int[] actual = IntStream.of(com.landawn.abacus.util.IntIterator.of(IntStream.range(0, n).toArray()))
                    .parallel(4, callerRunsPool)
                    .zipWith(IntStream.of(com.landawn.abacus.util.IntIterator.of(IntStream.range(1, n + 1).toArray())),
                            IntStream.of(com.landawn.abacus.util.IntIterator.of(IntStream.range(2, n + 2).toArray())), (a, b, c) -> a + b + c)
                    .sorted()
                    .toArray();
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual);
        } finally {
            callerRunsPool.shutdownNow();
        }
    }
}
