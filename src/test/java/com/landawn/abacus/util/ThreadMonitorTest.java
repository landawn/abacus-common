package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ThreadMonitorTest extends TestBase {

    @Test
    public void monitorDoesNotCopyThreadLocalState() throws Exception {
        final AtomicBoolean inherited = new AtomicBoolean();
        final InheritableThreadLocal<Object> context = new InheritableThreadLocal<>() {
            @Override
            protected Object childValue(Object parentValue) {
                inherited.set(true);
                return parentValue;
            }
        };
        context.set(new Object());
        Thread monitor = null;
        try {
            monitor = ThreadMonitor.start(Long.MAX_VALUE);
            assertFalse(inherited.get());
        } finally {
            context.remove();
            ThreadMonitor.stop(monitor);
            if (monitor != null) {
                monitor.join(5_000);
                assertFalse(monitor.isAlive());
            }
        }
    }

    @Test
    public void monitorReleasesTheTargetOnBothCancellationAndTimeout() throws Exception {
        for (final boolean cancel : new boolean[] { true, false }) {
            final Thread target = new Thread();
            final Thread monitor = ThreadMonitor.start(target, cancel ? Long.MAX_VALUE : 1);
            try {
                if (cancel) {
                    monitor.interrupt();
                }
                monitor.join(5_000);
                assertFalse(monitor.isAlive());

                // Keep the handle reachable and inspect its task instead of waiting for GC.
                final var task = monitor.getClass().getDeclaredField("task");
                task.setAccessible(true);
                final var thread = ThreadMonitor.class.getDeclaredField("thread");
                thread.setAccessible(true);
                assertNull(thread.get(task.get(monitor)));
            } finally {
                ThreadMonitor.stop(monitor);
            }
        }
    }

    @Test
    public void testStartRejectsNullAndSkipsNonPositiveTimeouts() {
        assertThrows(IllegalArgumentException.class, () -> ThreadMonitor.start(null, 1));
        assertNull(ThreadMonitor.start(Thread.currentThread(), 0));
        assertNull(ThreadMonitor.start(Thread.currentThread(), -1));
    }

    @Test
    public void testStopBeforeTimeoutDoesNotInterruptTarget() throws Exception {
        CountDownLatch targetStarted = new CountDownLatch(1);
        CountDownLatch releaseTarget = new CountDownLatch(1);
        AtomicBoolean targetInterrupted = new AtomicBoolean();
        Thread target = new Thread(() -> {
            targetStarted.countDown();

            try {
                releaseTarget.await();
            } catch (InterruptedException e) {
                targetInterrupted.set(true);
            }
        });
        target.start();
        Thread monitor = null;

        try {
            assertTrue(targetStarted.await(1, TimeUnit.SECONDS));
            monitor = ThreadMonitor.start(target, TimeUnit.SECONDS.toMillis(10));
            ThreadMonitor.stop(monitor);
            monitor.join(TimeUnit.SECONDS.toMillis(1));

            assertFalse(monitor.isAlive());
            assertFalse(targetInterrupted.get());
        } finally {
            ThreadMonitor.stop(monitor);
            releaseTarget.countDown();
            target.interrupt();
            target.join(TimeUnit.SECONDS.toMillis(1));
        }

        assertFalse(target.isAlive());
    }

    @Test
    public void testDirectMonitorInterruptAlsoCancelsTimeout() throws Exception {
        Thread.interrupted();
        Thread monitor = ThreadMonitor.start(Thread.currentThread(), TimeUnit.SECONDS.toMillis(10));

        try {
            monitor.interrupt();
            monitor.join(TimeUnit.SECONDS.toMillis(1));

            assertFalse(monitor.isAlive());
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            ThreadMonitor.stop(monitor);
            Thread.interrupted();
        }
    }

    @Test
    public void testTimeoutInterruptsTarget() throws Exception {
        CountDownLatch targetStarted = new CountDownLatch(1);
        AtomicBoolean targetInterrupted = new AtomicBoolean();
        Thread target = new Thread(() -> {
            targetStarted.countDown();

            try {
                Thread.sleep(TimeUnit.SECONDS.toMillis(10));
            } catch (InterruptedException e) {
                targetInterrupted.set(true);
            }
        });
        target.start();
        Thread monitor = null;

        try {
            assertTrue(targetStarted.await(1, TimeUnit.SECONDS));
            monitor = ThreadMonitor.start(target, 20);
            monitor.join(TimeUnit.SECONDS.toMillis(2));
            target.join(TimeUnit.SECONDS.toMillis(2));

            assertFalse(monitor.isAlive());
            assertFalse(target.isAlive());
            assertTrue(targetInterrupted.get());
        } finally {
            ThreadMonitor.stop(monitor);
            target.interrupt();
            target.join(TimeUnit.SECONDS.toMillis(1));
        }
    }

    @Test
    public void testUncancelledMonitorInterruptsTargetAfterTheMonitoredWorkFinished() throws Exception {
        // Pins what start(Thread, long) documents: the monitor's only guard is `cancelled`, never the
        // target's liveness or what the target is currently doing, so a forgotten stop(monitor) lands the
        // interrupt on whatever the target moved on to.
        CountDownLatch monitoredWorkDone = new CountDownLatch(1);
        CountDownLatch unrelatedWorkFinished = new CountDownLatch(1);
        AtomicBoolean interruptedDuringUnrelatedWork = new AtomicBoolean();
        Thread target = new Thread(() -> {
            ThreadMonitor.start(Thread.currentThread(), 100);
            // The monitored operation succeeds immediately; ThreadMonitor.stop(monitor) is deliberately omitted.
            monitoredWorkDone.countDown();

            try {
                Thread.sleep(TimeUnit.SECONDS.toMillis(10)); // unrelated work, started after the monitored one
            } catch (InterruptedException e) {
                interruptedDuringUnrelatedWork.set(true);
            }

            unrelatedWorkFinished.countDown();
        });
        target.setDaemon(true);
        target.start();

        try {
            assertTrue(monitoredWorkDone.await(5, TimeUnit.SECONDS));
            assertTrue(unrelatedWorkFinished.await(5, TimeUnit.SECONDS));
            assertTrue(interruptedDuringUnrelatedWork.get());
        } finally {
            target.interrupt();
            target.join(TimeUnit.SECONDS.toMillis(1));
        }

        assertFalse(target.isAlive());
    }

    @Test
    public void testStartOnCurrentThreadAndCancel() {
        final Thread monitor = ThreadMonitor.start(60_000L);
        assertNotNull(monitor);
        ThreadMonitor.stop(monitor);
        Thread.interrupted();
    }

    @Test
    public void testStopInterruptsPlainThread() throws Exception {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicBoolean interrupted = new AtomicBoolean();
        final Thread worker = new Thread(() -> {
            started.countDown();
            try {
                Thread.sleep(10_000L);
            } catch (final InterruptedException e) {
                interrupted.set(true);
            }
        });
        worker.setDaemon(true);
        worker.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        ThreadMonitor.stop(worker);
        worker.join(5_000L);
        assertTrue(interrupted.get());
    }

    @Test
    public void testStopNullAndMaxTimeoutDaemonLifecycle() throws Exception {
        ThreadMonitor.stop(null);

        final Thread monitor = ThreadMonitor.start(Long.MAX_VALUE);
        try {
            assertNotNull(monitor);
            assertTrue(monitor.isDaemon());
            ThreadMonitor.stop(monitor);
            monitor.join(TimeUnit.SECONDS.toMillis(2));
            assertFalse(monitor.isAlive());
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            ThreadMonitor.stop(monitor);
            Thread.interrupted();
        }
    }

    @Test
    public void testStopSynchronizesWithTimeoutWithoutLateInterrupt() throws Exception {
        for (int i = 0; i < 30; i++) {
            final Thread monitor = ThreadMonitor.start(1L);
            try {
                Thread.sleep(1L);
            } catch (final InterruptedException ignored) {
                // Timeout may win before stop().
            } finally {
                ThreadMonitor.stop(monitor);
                Thread.interrupted();
            }

            if (monitor != null) {
                monitor.join(TimeUnit.SECONDS.toMillis(1));
                assertFalse(monitor.isAlive());
            }
            // Once stop(monitor) has returned and any prior interrupt is cleared, no late interrupt may arrive.
            assertFalse(Thread.currentThread().isInterrupted());
        }
    }
}
