package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.Throwables;

@Tag("unit")
class TerminalAsyncOwnershipTest {
    private static ContinuableFuture<Void> submit(final boolean checked, final Runnable close, final Throwables.Runnable<Exception> action,
            final Executor executor) {
        return checked ? Seq.just(1).onClose(close).runAsync(input -> action.run(), executor)
                : Stream.of(1).onClose(close).runAsync(input -> action.run(), executor);
    }

    @Test
    void retainedRejectedTasksCannotRunLaterAndReleaseTheirCallables() {
        for (final boolean checked : new boolean[] { false, true }) {
            final AtomicReference<Runnable> retained = new AtomicReference<>();
            final AtomicInteger actions = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final RejectedExecutionException rejection = new RejectedExecutionException();
            final IllegalStateException cleanup = new IllegalStateException();
            assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> submit(checked, () -> {
                closes.incrementAndGet();
                throw cleanup;
            }, actions::incrementAndGet, command -> {
                retained.set(command);
                throw rejection;
            })));
            retained.get().run();
            assertEquals(0, actions.get());
            assertEquals(1, closes.get());
            assertEquals(List.of(cleanup), List.of(rejection.getSuppressed()));
            assertTrue(((Future<?>) retained.get()).isCancelled());
        }
    }

    @Test
    void completedAndCancelledTasksDoNotPinTheirSource() throws Exception {
        for (final boolean cancel : new boolean[] { false, true }) {
            final AtomicReference<Runnable> retained = new AtomicReference<>();
            final AtomicInteger closes = new AtomicInteger();
            final var stream = Stream.of(1).onClose(closes::incrementAndGet);
            final var seq = Seq.just(1).onClose(closes::incrementAndGet);
            checkDetached(stream, stream.callAsync(Stream::count, retained::set), retained.get(), cancel);
            checkDetached(seq, seq.callAsync(Seq::count, retained::set), retained.get(), cancel);
            assertEquals(2, closes.get());
        }
    }

    private static void checkDetached(final Object source, final Future<Long> result, final Runnable task, final boolean cancel) throws Exception {
        if (cancel) {
            assertTrue(result.cancel(false));
            task.run();
        } else {
            task.run();
            assertEquals(1L, result.get(10, TimeUnit.SECONDS));
        }
        // Inspect the library's completion hook. A synthetic enclosing-instance reference
        // would keep the pipeline alive even after FutureTask has cleared its callable.
        for (final Field field : task.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                final Object value = field.get(task);
                assertNotSame(source, value, field::getName);
                if (value instanceof AtomicReference<?> pending) {
                    assertNull(pending.get());
                }
            }
        }
    }

    @Test
    void inlineExecutionFollowedByAnExecutorFailureDoesNotCloseTwice() {
        for (final boolean checked : new boolean[] { false, true }) {
            final AtomicInteger actions = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final RejectedExecutionException failure = new RejectedExecutionException();
            assertSame(failure,
                    assertThrows(RejectedExecutionException.class, () -> submit(checked, closes::incrementAndGet, actions::incrementAndGet, task -> {
                        task.run();
                        throw failure;
                    })));
            assertEquals(1, actions.get());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void aRunningTaskRetainsOwnershipIfItsExecutorAlsoThrows() throws Exception {
        for (final boolean checked : new boolean[] { false, true }) {
            final CountDownLatch started = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final CountDownLatch closed = new CountDownLatch(1);
            final RejectedExecutionException failure = new RejectedExecutionException();
            try (var pool = Executors.newSingleThreadExecutor()) {
                final Executor executor = task -> {
                    pool.execute(task);
                    try {
                        assertTrue(started.await(10, TimeUnit.SECONDS));
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                    throw failure;
                };
                try {
                    assertSame(failure, assertThrows(RejectedExecutionException.class, () -> submit(checked, closed::countDown, () -> {
                        started.countDown();
                        release.await(10, TimeUnit.SECONDS);
                    }, executor)));
                    assertEquals(1, closed.getCount());
                } finally {
                    release.countDown();
                }
                assertTrue(closed.await(10, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void aRepeatedCloseFailureIsSuppressedOnlyOnce() {
        for (final boolean checked : new boolean[] { false, true }) {
            final IllegalArgumentException action = new IllegalArgumentException();
            final IllegalStateException cleanup = new IllegalStateException();
            action.addSuppressed(cleanup);
            final Future<Void> result = submit(checked, () -> {
                throw cleanup;
            }, () -> {
                throw action;
            }, Runnable::run);
            assertFalse(result.isCancelled());
            assertSame(action, assertThrows(java.util.concurrent.ExecutionException.class, result::get).getCause());
            assertEquals(List.of(cleanup), List.of(action.getSuppressed()));
        }
    }
}
