package com.landawn.abacus.pool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PoolCallbackReviewTest {
    private static final class Resource extends AbstractPoolable {
        Runnable onInspect;
        Runnable onDestroy;
        RuntimeException destroyFailure;
        int destroyed;

        Resource() {
            super(60_000L, 60_000L);
        }

        @Override
        public ActivityPrint activityPrint() {
            final Runnable callback = onInspect;
            onInspect = null;
            if (callback != null) {
                callback.run();
            }
            return super.activityPrint();
        }

        @Override
        public void destroy(final Caller caller) {
            destroyed++;
            if (onDestroy != null) {
                onDestroy.run();
            }
            if (destroyFailure != null) {
                throw destroyFailure;
            }
        }
    }

    @Test
    void subclassesStartOnceOnFirstAdmissionEvenWhenRejected() throws Exception {
        final Resource rejected = new Resource();
        for (final boolean timed : new boolean[] { false, true }) {
            try (GenericObjectPool<Resource> objects = new GenericObjectPool<>(1, 60_000, EvictionPolicy.FIFO, 1, r -> r == rejected ? 2 : 1) {
            };
                 GenericKeyedObjectPool<String, Resource> keyed = new GenericKeyedObjectPool<>(1, 60_000, EvictionPolicy.FIFO, 1,
                         (k, r) -> r == rejected ? 2 : 1) {
                 }) {
                verifyDeferredStartup(objects, rejected, value -> timed ? objects.add(value, 0, TimeUnit.SECONDS) : objects.add(value));
                verifyDeferredStartup(keyed, rejected, value -> timed ? keyed.put("key", value, 0, TimeUnit.SECONDS) : keyed.put("key", value));
            }
        }
    }

    @FunctionalInterface
    private interface Insert {
        boolean insert(Resource resource) throws InterruptedException;
    }

    private static void verifyDeferredStartup(final AbstractPool pool, final Resource rejected, final Insert insert) throws Exception {
        // Inspect registration directly. An eager timer has published the subclass even if the
        // scheduler has not yet run a sweep while its constructor is still on the stack.
        assertNull(lifecycleField(pool, "shutdownHook"));
        assertNull(lifecycleField(pool, "scheduleFuture"));
        assertFalse(insert.insert(rejected));
        final Thread hook = (Thread) lifecycleField(pool, "shutdownHook");
        final ScheduledFuture<?> sweep = (ScheduledFuture<?>) lifecycleField(pool, "scheduleFuture");
        assertNotNull(hook);
        assertNotNull(sweep);
        assertFalse(sweep.isCancelled());
        final Resource accepted = new Resource();
        assertTrue(insert.insert(accepted));
        assertSame(hook, lifecycleField(pool, "shutdownHook"));
        assertSame(sweep, lifecycleField(pool, "scheduleFuture"));
        pool.close();
        assertNull(lifecycleField(pool, "shutdownHook"));
        assertTrue(sweep.isCancelled());
        assertEquals(1, accepted.destroyed);
    }

    @Test
    void closingBeforeFirstInsertionOrDuringInspectionCannotRestartASubclass() throws Exception {
        for (final boolean concurrent : new boolean[] { false, true }) {
            try (GenericObjectPool<Resource> objects = new GenericObjectPool<>(1, 1, EvictionPolicy.FIFO) {
            };
                 GenericKeyedObjectPool<String, Resource> keyed = new GenericKeyedObjectPool<>(1, 1, EvictionPolicy.FIFO) {
                 }) {
                verifyCloseBeforeStartup(objects, objects::add, concurrent);
                verifyCloseBeforeStartup(keyed, value -> keyed.put("key", value), concurrent);
            }
        }
    }

    private static void verifyCloseBeforeStartup(final AbstractPool pool, final Insert insert, final boolean concurrent) throws ReflectiveOperationException {
        final Resource candidate = new Resource();
        if (concurrent) {
            candidate.onInspect = () -> CompletableFuture.runAsync(pool::close).orTimeout(5, TimeUnit.SECONDS).join();
        } else {
            pool.close();
        }
        assertThrows(IllegalStateException.class, () -> insert.insert(candidate));
        assertTrue(pool.isClosed());
        assertNull(lifecycleField(pool, "shutdownHook"));
        assertNull(lifecycleField(pool, "scheduleFuture"));
    }

    private static Object lifecycleField(final AbstractPool pool, final String name) throws ReflectiveOperationException {
        final Field field = AbstractPool.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(pool);
    }

    @Test
    void lookupRechecksMappingAfterActivityCallback() throws InterruptedException {
        for (int operation = 0; operation < 3; operation++) {
            try (KeyedObjectPool<String, Resource> pool = PoolFactory.createKeyedObjectPool(1, 0, EvictionPolicy.FIFO, 10, (k, v) -> 3L)) {
                final Resource old = new Resource();
                final Resource replacement = new Resource();
                assertTrue(pool.put("k", old));
                old.activityPrint().setCreatedTime(0);
                old.onInspect = () -> assertTrue(pool.put("k", replacement));

                final Resource result = switch (operation) {
                    case 0 -> pool.peek("k");
                    case 1 -> pool.get("k");
                    default -> pool.get("k", 0, TimeUnit.NANOSECONDS);
                };
                assertSame(replacement, result);
                assertSame(replacement, pool.peek("k"));
                assertEquals(3L, pool.stats().dataSize());
                assertEquals(operation == 0 ? 0 : 1, replacement.activityPrint().getAccessCount());
                assertEquals(1, old.destroyed);
                assertEquals(0, replacement.destroyed);
            }
        }
    }

    @Test
    void lookupRechecksAfterReentrantRemoveOrClearInActivityCallback() throws InterruptedException {
        for (int operation = 0; operation < 3; operation++) {
            for (final boolean clear : new boolean[] { false, true }) {
                for (final boolean expired : new boolean[] { false, true }) {
                    final Resource resource = new Resource();
                    try (KeyedObjectPool<String, Resource> pool = PoolFactory.createKeyedObjectPool(1, 0, EvictionPolicy.FIFO, 10, (k, v) -> 3L)) {
                        assertTrue(pool.put("k", resource));
                        if (expired) {
                            resource.activityPrint().setCreatedTime(0);
                        }
                        resource.onInspect = clear ? pool::clear : () -> assertSame(resource, pool.remove("k"));

                        final Resource result = switch (operation) {
                            case 0 -> pool.peek("k");
                            case 1 -> pool.get("k");
                            default -> pool.get("k", 0, TimeUnit.NANOSECONDS);
                        };
                        assertNull(result);
                        assertNull(pool.peek("k"));
                        assertEquals(0, pool.size());
                        assertEquals(0L, pool.stats().dataSize());
                        assertEquals(0L, pool.stats().evictionCount());
                        assertEquals(0L, pool.stats().hitCount());
                        assertEquals(operation == 0 ? 0L : 1L, pool.stats().missCount());
                        assertEquals(clear ? 1 : 0, resource.destroyed);
                    }
                    assertEquals(clear ? 1 : 0, resource.destroyed);
                }
            }
        }
    }

    @Test
    void lookupThrowsAndDoesNotDoubleDestroyWhenActivityCallbackClosesPool() {
        for (int operation = 0; operation < 3; operation++) {
            for (final boolean expired : new boolean[] { false, true }) {
                final Resource resource = new Resource();
                try (KeyedObjectPool<String, Resource> pool = PoolFactory.createKeyedObjectPool(1, 0, EvictionPolicy.FIFO, 10, (k, v) -> 3L)) {
                    assertTrue(pool.put("k", resource));
                    if (expired) {
                        resource.activityPrint().setCreatedTime(0);
                    }
                    resource.onInspect = pool::close;

                    final int op = operation;
                    assertThrows(IllegalStateException.class, () -> {
                        switch (op) {
                            case 0 -> pool.peek("k");
                            case 1 -> pool.get("k");
                            default -> pool.get("k", 0, TimeUnit.NANOSECONDS);
                        }
                    });
                    assertTrue(pool.isClosed());
                    assertFalse(((AbstractPool) pool).lock.isHeldByCurrentThread());
                    assertEquals(1, resource.destroyed);
                }
                assertEquals(1, resource.destroyed);
            }
        }
    }

    @Test
    void explicitHookInstallationCannotOutliveClose() throws Exception {
        try (GenericObjectPool<Resource> pool = new GenericObjectPool<>(1, 60_000, EvictionPolicy.FIFO) {
        }) {
            pool.registerShutdownHook();
            final Thread first = (Thread) lifecycleField(pool, "shutdownHook");
            assertThrows(IllegalArgumentException.class, pool::registerShutdownHook);
            assertTrue(pool.add(new Resource()));
            assertSame(first, lifecycleField(pool, "shutdownHook"));

            pool.removeShutdownHook();
            assertFalse(Runtime.getRuntime().removeShutdownHook(first));
            pool.registerShutdownHook();
            final Thread second = (Thread) lifecycleField(pool, "shutdownHook");
            assertNotNull(second);
            pool.close();
            assertFalse(Runtime.getRuntime().removeShutdownHook(second));
            try {
                assertThrows(IllegalStateException.class, pool::registerShutdownHook);
                assertNull(lifecycleField(pool, "shutdownHook"));
            } finally {
                pool.removeShutdownHook();
            }
        }
    }

    @Test
    void poolThreadsDoNotCaptureInheritedThreadLocals() {
        final AtomicInteger copies = new AtomicInteger();
        final InheritableThreadLocal<Object> context = new InheritableThreadLocal<>() {
            @Override
            protected Object childValue(final Object value) {
                copies.incrementAndGet();
                return value;
            }
        };
        try (ObjectPool<Resource> pool = PoolFactory.createObjectPool(1, 0)) {
            final AbstractPool implementation = (AbstractPool) pool;
            implementation.removeShutdownHook();
            context.set(new Object());
            implementation.registerShutdownHook();
            AbstractPool.EVICTION_THREADS.newThread(() -> {
            });
            assertEquals(0, copies.get());
        } finally {
            context.remove();
        }
    }

    @Test
    void closeCallbacksCanReleaseEachOthersPools() throws InterruptedException {
        final ObjectPool<Resource> first = PoolFactory.createObjectPool(1, 0);
        final KeyedObjectPool<String, Resource> second = PoolFactory.createKeyedObjectPool(1, 0);
        final Resource a = new Resource();
        final Resource b = new Resource();
        final CountDownLatch entered = new CountDownLatch(2);
        final AtomicInteger completed = new AtomicInteger();
        a.onDestroy = () -> closeFromCallback(first, second, entered, completed);
        b.onDestroy = () -> closeFromCallback(second, first, entered, completed);
        assertTrue(first.add(a));
        assertTrue(second.put("b", b));

        final Thread left = Thread.ofPlatform().daemon().start(first::close);
        final Thread right = Thread.ofPlatform().daemon().start(second::close);
        left.join(10_000);
        right.join(10_000);
        assertFalse(left.isAlive());
        assertFalse(right.isAlive());
        assertEquals(2, completed.get());
        assertEquals(1, a.destroyed);
        assertEquals(1, b.destroyed);
    }

    private static void closeFromCallback(final Pool owner, final Pool other, final CountDownLatch entered, final AtomicInteger completed) {
        // Destruction deliberately contains user exceptions. Count successes after the nested calls
        // so the test also detects an exception or a callback running under either internal lock.
        entered.countDown();
        try {
            if (Thread.holdsLock(owner) || ((AbstractPool) owner).lock.isHeldByCurrentThread() || !entered.await(5, TimeUnit.SECONDS)) {
                return;
            }
            owner.close();
            other.close();
            completed.incrementAndGet();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void brokenFailureMessageDoesNotInterruptDestruction() {
        final Resource broken = new Resource();
        broken.destroyFailure = new RuntimeException() {
            @Override
            public String getMessage() {
                throw new IllegalStateException("broken error reporting");
            }
        };
        final Resource other = new Resource();
        try (ObjectPool<Resource> pool = PoolFactory.createObjectPool(2, 0)) {
            assertTrue(pool.add(other));
            assertTrue(pool.add(broken));
        }
        assertEquals(1, broken.destroyed);
        assertEquals(1, other.destroyed);
    }
}
