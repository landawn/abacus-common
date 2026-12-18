package com.landawn.abacus.pool;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class AbstractPoolTest extends TestBase {

    private TestAbstractPool pool;

    private static class TestAbstractPool extends AbstractPool {
        private int currentSize = 0;

        TestAbstractPool(int capacity, long evictDelay, EvictionPolicy evictionPolicy, boolean autoBalance, float balanceFactor, long maxMemorySize) {
            super(capacity, evictDelay, evictionPolicy, autoBalance, balanceFactor, maxMemorySize);
        }

        @Override
        public int size() {
            return currentSize;
        }

        @Override
        public void evict() {
            assertNotClosed();
            currentSize = Math.max(0, currentSize - 1);
        }

        @Override
        public void clear() {
            assertNotClosed();
            currentSize = 0;
        }

        @Override
        public void close() {
            if (!isClosed) {
                isClosed = true;
                currentSize = 0;
            }
        }

        public void setSize(int size) {
            this.currentSize = size;
        }

        public void incrementPutCount() {
            putCount.incrementAndGet();
        }

        public void incrementHitCount() {
            hitCount.incrementAndGet();
        }

        public void incrementMissCount() {
            missCount.incrementAndGet();
        }

        public void incrementEvictionCount() {
            evictionCount.incrementAndGet();
        }

        public void setTotalDataSize(long size) {
            totalDataSize.set(size);
        }

        ReentrantLock getLock() {
            return lock;
        }
    }

    @BeforeEach
    public void setUp() {
        pool = new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, 0);
    }

    @Test
    public void testRemoveShutdownHook() {
        assertDoesNotThrow(() -> {
            TestAbstractPool hookPool = new TestAbstractPool(10, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.2f, 0);
            // removeShutdownHook should not throw when called
            hookPool.removeShutdownHook();
            // calling it again after already removed should also not throw
            hookPool.removeShutdownHook();
            hookPool.close();
        });
    }

    @Test
    public void testLockIsReentrant() {
        pool.lock();
        pool.lock();
        assertTrue(pool.getLock().isLocked());
        assertEquals(2, pool.getLock().getHoldCount());

        pool.unlock();
        assertTrue(pool.getLock().isLocked());
        assertEquals(1, pool.getLock().getHoldCount());

        pool.unlock();
        assertFalse(pool.getLock().isLocked());
    }

    @Test
    public void testLockAndUnlock() throws InterruptedException {
        assertFalse(pool.getLock().isLocked());

        pool.lock();
        assertTrue(pool.getLock().isLocked());
        assertTrue(pool.getLock().isHeldByCurrentThread());

        pool.unlock();
        assertFalse(pool.getLock().isLocked());
    }

    @Test
    public void testConcurrentLock() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);

        pool.lock();

        Thread other = new Thread(() -> {
            latch.countDown();
            pool.lock();
            try {
                done.countDown();
            } finally {
                pool.unlock();
            }
        });
        other.start();

        latch.await();
        Thread.sleep(50);
        assertTrue(pool.getLock().hasQueuedThreads());

        pool.unlock();
        assertTrue(done.await(1, TimeUnit.SECONDS));

        other.join();
    }

    @Test
    public void testUnlockWithoutLock() {
        assertThrows(IllegalMonitorStateException.class, () -> pool.unlock());
    }

    @Test
    public void testCapacity() {
        assertEquals(100, pool.capacity());
    }

    @Test
    public void testConstructor() {
        assertNotNull(pool);
        assertEquals(100, pool.capacity());
        assertEquals(0, pool.size());
        assertFalse(pool.isClosed());
    }

    @Test
    public void testConstructorWithZeroCapacity() {
        TestAbstractPool zeroCapPool = new TestAbstractPool(0, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.2f, 0);
        assertEquals(0, zeroCapPool.capacity());
        zeroCapPool.close();
    }

    @Test
    public void testStatsWithNoOperations() {
        PoolStats stats = pool.stats();
        assertEquals(100, stats.capacity());
        assertEquals(0, stats.size());
        assertEquals(0, stats.putCount());
        assertEquals(0, stats.getCount());
        assertEquals(0, stats.hitCount());
        assertEquals(0, stats.missCount());
        assertEquals(0, stats.evictionCount());
    }

    @Test
    public void testStats() {
        pool.setSize(25);
        pool.incrementPutCount();
        pool.incrementPutCount();
        pool.incrementHitCount();
        pool.incrementMissCount();
        pool.incrementEvictionCount();

        PoolStats stats = pool.stats();
        assertNotNull(stats);
        assertEquals(100, stats.capacity());
        assertEquals(25, stats.size());
        assertEquals(2, stats.putCount());
        assertEquals(2, stats.getCount());
        assertEquals(1, stats.hitCount());
        assertEquals(1, stats.missCount());
        assertEquals(1, stats.evictionCount());
        assertEquals(-1, stats.maxMemory());
        assertEquals(-1, stats.dataSize());
    }

    @Test
    public void testStatsWithMemory() {
        TestAbstractPool memPool = new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, 1024 * 1024);
        memPool.setTotalDataSize(512 * 1024);

        PoolStats stats = memPool.stats();
        assertEquals(1024 * 1024, stats.maxMemory());
        assertEquals(512 * 1024, stats.dataSize());
    }

    @Test
    public void testAtomicCounters() {
        int threads = 10;
        int incrementsPerThread = 1000;
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    startLatch.await();
                    for (int j = 0; j < incrementsPerThread; j++) {
                        pool.incrementPutCount();
                        pool.incrementHitCount();
                        pool.incrementMissCount();
                        pool.incrementEvictionCount();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    endLatch.countDown();
                }
            }).start();
        }

        startLatch.countDown();

        try {
            assertTrue(endLatch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            fail("Test interrupted");
        }

        PoolStats stats = pool.stats();
        assertEquals(threads * incrementsPerThread, stats.putCount());
        assertEquals(threads * incrementsPerThread, stats.hitCount());
        assertEquals(threads * incrementsPerThread, stats.missCount());
        assertEquals(threads * incrementsPerThread * 2, stats.getCount());
        assertEquals(threads * incrementsPerThread, stats.evictionCount());
    }

    @Test
    public void testIsEmpty() {
        assertTrue(pool.isEmpty());
        pool.setSize(1);
        assertFalse(pool.isEmpty());
        pool.setSize(0);
        assertTrue(pool.isEmpty());
    }

    @Test
    public void testClose() {
        assertFalse(pool.isClosed());
        pool.close();
        assertTrue(pool.isClosed());
        assertEquals(0, pool.size());

        pool.close();
        assertTrue(pool.isClosed());
    }

    @Test
    public void testIsClosed() {
        assertFalse(pool.isClosed());
        pool.close();
        assertTrue(pool.isClosed());
    }

    @Test
    public void testAssertNotClosed() {
        assertDoesNotThrow(() -> pool.assertNotClosed());

        pool.close();
        assertThrows(IllegalStateException.class, () -> pool.assertNotClosed());
    }

    @Test
    public void testConstructorWithNegativeCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new TestAbstractPool(-1, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, 0));
    }

    @Test
    public void testConstructorWithNegativeEvictDelay() {
        assertThrows(IllegalArgumentException.class, () -> new TestAbstractPool(100, -1, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, 0));
    }

    @Test
    public void testConstructorWithNegativeBalanceFactor() {
        assertThrows(IllegalArgumentException.class, () -> new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, -0.1f, 0));
    }

    @Test
    public void testConstructorRejectsNonFiniteOrOversizedBalanceFactor() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, Float.NaN, 0)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, Float.POSITIVE_INFINITY, 0)),
                () -> assertThrows(IllegalArgumentException.class, () -> new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, 1.01f, 0)));
    }

    @Test
    public void testConstructorWithNegativeMaxMemorySize() {
        assertThrows(IllegalArgumentException.class, () -> new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, -1));
    }

    @Test
    public void testConstructorWithCustomBalanceFactor() {
        TestAbstractPool customPool = new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, 0.5f, 0);
        assertEquals(0.5f, customPool.balanceFactor);

        TestAbstractPool defaultPool = new TestAbstractPool(100, 3000, EvictionPolicy.LAST_ACCESS_TIME, true, 0f, 0);
        assertEquals(AbstractPool.DEFAULT_BALANCE_FACTOR, defaultPool.balanceFactor);
    }

    @Test
    public void testConstructorWithNullEvictionPolicy() {
        TestAbstractPool poolWithNull = new TestAbstractPool(100, 3000, null, true, 0.2f, 0);
        assertEquals(EvictionPolicy.LAST_ACCESS_TIME, poolWithNull.evictionPolicy);
    }

    @Test
    public void testSize() {
        assertEquals(0, pool.size());
        pool.setSize(50);
        assertEquals(50, pool.size());
    }

    @Test
    public void testVacate() {
        pool.setSize(10);
        assertEquals(10, pool.size());
        pool.evict();
        assertEquals(9, pool.size());
    }

    @Test
    public void testVacateOnClosedPool() {
        pool.close();
        assertThrows(IllegalStateException.class, () -> pool.evict());
    }

    @Test
    public void testClear() {
        pool.setSize(10);
        assertEquals(10, pool.size());
        pool.clear();
        assertEquals(0, pool.size());
    }

    @Test
    public void testClearOnClosedPool() {
        pool.close();
        assertThrows(IllegalStateException.class, () -> pool.clear());
    }

    @Test
    public void testDefaultEvictDelay() {
        assertEquals(3000, AbstractPool.DEFAULT_EVICT_DELAY_IN_MILLIS);
    }

    @Test
    public void testDefaultBalanceFactor() {
        assertEquals(0.2f, AbstractPool.DEFAULT_BALANCE_FACTOR);
    }

    @Test
    public void testEvictionPolicies() {
        TestAbstractPool lastAccessPool = new TestAbstractPool(10, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.2f, 0);
        assertEquals(EvictionPolicy.LAST_ACCESS_TIME, lastAccessPool.evictionPolicy);

        TestAbstractPool accessCountPool = new TestAbstractPool(10, 0, EvictionPolicy.ACCESS_COUNT, false, 0.2f, 0);
        assertEquals(EvictionPolicy.ACCESS_COUNT, accessCountPool.evictionPolicy);

        TestAbstractPool expirationPool = new TestAbstractPool(10, 0, EvictionPolicy.EXPIRATION_TIME, false, 0.2f, 0);
        assertEquals(EvictionPolicy.EXPIRATION_TIME, expirationPool.evictionPolicy);
    }

    @Test
    public void testConstructorWithZeroEvictDelay() {
        TestAbstractPool noEvictPool = new TestAbstractPool(10, 0, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, 0);
        assertEquals(0, noEvictPool.evictDelayInMillis);
        noEvictPool.close();
    }

    @Test
    public void testAutoBalanceFlag() {
        TestAbstractPool balancePool = new TestAbstractPool(10, 0, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, 0);
        assertTrue(balancePool.autoBalance);
        balancePool.close();

        TestAbstractPool noBalancePool = new TestAbstractPool(10, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.2f, 0);
        assertFalse(noBalancePool.autoBalance);
        noBalancePool.close();
    }

    @Test
    public void testMaxMemorySize() {
        TestAbstractPool memPool = new TestAbstractPool(10, 0, EvictionPolicy.LAST_ACCESS_TIME, true, 0.2f, 1024);
        assertEquals(1024, memPool.maxMemorySize);
        memPool.close();
    }

    @Test
    public void testStatsOnClosedPoolThrowsIllegalStateException() {
        pool.close();
        assertThrows(IllegalStateException.class, () -> pool.stats());
    }

    @Test
    public void directSubclassRestoresItsLockAndConditions() throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        pool.setSize(3);
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(pool);
        }

        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()));
             TestAbstractPool restored = (TestAbstractPool) input.readObject()) {
            assertEquals(3, restored.stats().size());
            restored.lock.lock();
            try {
                restored.notEmpty.signalAll();
                restored.notFull.signalAll();
            } finally {
                restored.lock.unlock();
            }
        }
    }

    // The shutdown hook is created when it is registered, not in every AbstractPool constructor.
    @Test
    public void testShutdownHookIsCreatedOnRegistrationAndRemovedOnRemoval() throws Exception {
        final Field hookField = AbstractPool.class.getDeclaredField("shutdownHook");
        hookField.setAccessible(true);
        final TestAbstractPool hookPool = new TestAbstractPool(10, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.2f, 0);

        try {
            assertNull(hookField.get(hookPool), "no hook before registration");

            hookPool.registerShutdownHook();
            final Thread hook = (Thread) hookField.get(hookPool);
            assertNotNull(hook);
            // Registered with the JVM: adding the same hook again is rejected.
            assertThrows(IllegalArgumentException.class, () -> Runtime.getRuntime().addShutdownHook(hook));

            hookPool.removeShutdownHook();
            assertNull(hookField.get(hookPool));
            assertFalse(Runtime.getRuntime().removeShutdownHook(hook), "hook should no longer be registered");
        } finally {
            hookPool.removeShutdownHook();
            hookPool.close();
        }
    }

    @Test
    public void testFailedSubclassConstructionCreatesNoShutdownHook() throws Exception {
        final Field hookField = AbstractPool.class.getDeclaredField("shutdownHook");
        hookField.setAccessible(true);
        final AtomicReference<AbstractPool> leaked = new AtomicReference<>();

        assertThrows(IllegalStateException.class, () -> new FailingConstructionPool(leaked));

        assertNotNull(leaked.get());
        assertNull(hookField.get(leaked.get()), "a pool whose constructor failed must not hold a hook thread");
    }

    @Test
    public void testSubtractElapsedNanosHandlesNonPositiveWithoutUnderflow() {
        final long before = System.nanoTime() - 1_000_000L;
        assertEquals(0L, AbstractPool.subtractElapsedNanos(Long.MIN_VALUE, before));
        assertEquals(0L, AbstractPool.subtractElapsedNanos(-1L, before));
        assertEquals(0L, AbstractPool.subtractElapsedNanos(0L, before));
    }

    private static final class FailingConstructionPool extends TestAbstractPool {
        FailingConstructionPool(final AtomicReference<AbstractPool> leaked) {
            super(10, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.2f, 0);
            leaked.set(this);
            throw new IllegalStateException("subclass initialization failed");
        }
    }
}
