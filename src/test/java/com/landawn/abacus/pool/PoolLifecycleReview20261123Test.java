package com.landawn.abacus.pool;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;

@Tag("unit")
class PoolLifecycleReview20261123Test extends TestBase {

    // The shared eviction executor is sized from the CPU count: at least 2 threads, at most 8.
    @Test
    void evictionThreadCountIsBoundedByProcessorCount() {
        final int expected = Math.min(8, Math.max(2, Runtime.getRuntime().availableProcessors()));

        assertEquals(expected, AbstractPool.EVICTION_THREAD_COUNT);
        assertTrue(AbstractPool.EVICTION_THREAD_COUNT >= 2 && AbstractPool.EVICTION_THREAD_COUNT <= 8);
    }

    // Fix: close() cancelled the eviction task with cancel(true), which interrupted a sweep already running
    // a destroy(EVICT) callback. close() must let that callback finish uninterrupted.
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void closeDoesNotInterruptRunningEvictionCallback(final boolean keyed) throws Exception {
        final BlockingResource expiring = new BlockingResource();
        final AutoCloseable pool;

        if (keyed) {
            final GenericKeyedObjectPool<String, BlockingResource> keyedPool = new GenericKeyedObjectPool<>(4, 5, EvictionPolicy.LAST_ACCESS_TIME, false, 0.5f);
            assertTrue(keyedPool.put("k", expiring));
            pool = keyedPool;
        } else {
            final GenericObjectPool<BlockingResource> objectPool = new GenericObjectPool<>(4, 5, EvictionPolicy.LAST_ACCESS_TIME, false, 0.5f);
            assertTrue(objectPool.add(expiring));
            pool = objectPool;
        }

        // Expire it only after admission: an already expired value is rejected up front.
        expiring.activityPrint().setCreatedTime(Long.MIN_VALUE);

        try {
            assertTrue(expiring.entered.await(10, TimeUnit.SECONDS), "eviction sweep should start destroy(EVICT)");

            pool.close();

            expiring.release.countDown();
            assertTrue(expiring.finished.await(10, TimeUnit.SECONDS), "destroy(EVICT) should finish");
            assertNull(expiring.failure.get(), "destroy(EVICT) must not be interrupted by close()");
            assertEquals(List.of(Poolable.Caller.EVICT), expiring.callers);
        } finally {
            expiring.release.countDown();
            pool.close();
        }
    }

    // removeExpired() on a closed pool returns without touching the (already cleared) pool or throwing.
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void removeExpiredOnClosedPoolIsNoOp(final boolean keyed) {
        final Resource resource = new Resource();

        if (keyed) {
            final GenericKeyedObjectPool<String, Resource> keyedPool = new GenericKeyedObjectPool<>(4, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.5f);
            assertTrue(keyedPool.put("k", resource));
            keyedPool.close();

            assertDoesNotThrow(keyedPool::removeExpired);
        } else {
            final GenericObjectPool<Resource> objectPool = new GenericObjectPool<>(4, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.5f);
            assertTrue(objectPool.add(resource));
            objectPool.close();

            assertDoesNotThrow(objectPool::removeExpired);
        }

        assertEquals(List.of(Poolable.Caller.CLOSE), resource.callers);
    }

    // keySet() returns the keys in insertion order (it was an unordered HashSet) as an independent snapshot.
    @Test
    void keySetIsInsertionOrderedSnapshot() {
        try (GenericKeyedObjectPool<String, Resource> pool = new GenericKeyedObjectPool<>(8, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.5f)) {
            final List<String> keys = List.of("zeta", "alpha", "mid", "beta", "omega");

            for (final String key : keys) {
                assertTrue(pool.put(key, new Resource()));
            }

            assertEquals(keys, new ArrayList<>(pool.keySet()));

            pool.keySet().clear();
            assertEquals(keys.size(), pool.size());

            assertTrue(pool.remove("alpha") != null);
            assertTrue(pool.put("alpha", new Resource()));
            assertEquals(List.of("zeta", "mid", "beta", "omega", "alpha"), new ArrayList<>(pool.keySet()));
        }
    }

    // The one-victim vacate path of GenericObjectPool removes the oldest element by identity and accounts its charge.
    @Test
    void singleVictimVacateRemovesMinimumByIdentityAndCharge() {
        try (GenericObjectPool<Resource> pool = new GenericObjectPool<>(8, 0, EvictionPolicy.EXPIRATION_TIME, false, 0.25f, 100, Resource::memorySize)) {
            final Resource oldest = new Resource(10);
            final Resource newer = new Resource(20);
            final Resource newest = new Resource(30);
            oldest.activityPrint().setCreatedTime(10);
            newer.activityPrint().setCreatedTime(20);
            newest.activityPrint().setCreatedTime(30);

            assertTrue(pool.add(newer));
            assertTrue(pool.add(oldest));
            assertTrue(pool.add(newest));
            assertTrue(pool.add(oldest)); // same instance pooled twice; only one occurrence may be removed
            assertEquals(70, pool.stats().dataSize());

            pool.evict(); // 4 * 0.25 = 1 victim

            assertEquals(3, pool.size());
            assertEquals(1, pool.stats().evictionCount());
            assertEquals(60, pool.stats().dataSize());
            assertEquals(List.of(Poolable.Caller.VACATE), oldest.callers);
            assertTrue(pool.contains(oldest));
            assertFalse(newer.callers.contains(Poolable.Caller.VACATE));
        }
    }

    // Fix: the one-victim and heap vacate paths skipped the retained (re-pooled) key only through equals(); a key whose
    // equals(itself) is false let the entry being re-pooled be chosen as its own victim and destroyed.
    @ParameterizedTest
    @ValueSource(floats = { 0.34f, 0.67f }) // 3 eligible entries: 1 victim (one-victim path), 2 victims (heap path)
    void rePooledKeyIsNeverItsOwnVacateVictim(final float balanceFactor) {
        final AtomicLong k4Size = new AtomicLong(1);
        final BrokenSelfEqualsKey k1 = new BrokenSelfEqualsKey("k1");
        final BrokenSelfEqualsKey k2 = new BrokenSelfEqualsKey("k2");
        final BrokenSelfEqualsKey k3 = new BrokenSelfEqualsKey("k3");
        final BrokenSelfEqualsKey k4 = new BrokenSelfEqualsKey("k4");
        final Resource v1 = new Resource();
        final Resource v2 = new Resource();
        final Resource v3 = new Resource();
        final Resource v4 = new Resource();

        try (GenericKeyedObjectPool<BrokenSelfEqualsKey, Resource> pool = new GenericKeyedObjectPool<>(4, 0, EvictionPolicy.CREATED_TIME, true, balanceFactor,
                4, (k, v) -> k == k4 ? k4Size.get() : 1)) {
            assertTrue(pool.put(k1, v1));
            assertTrue(pool.put(k2, v2));
            assertTrue(pool.put(k3, v3));
            assertTrue(pool.put(k4, v4));
            // The re-pooled entry is the oldest, so it would be the first victim if it were not excluded.
            v4.activityPrint().setCreatedTime(1000);
            v1.activityPrint().setCreatedTime(2000);
            v2.activityPrint().setCreatedTime(3000);
            v3.activityPrint().setCreatedTime(4000);

            k4Size.set(2); // re-pooling k4 now needs one more unit of memory, which auto-balance frees
            assertTrue(pool.put(k4, v4));

            assertTrue(v4.callers.isEmpty(), "the re-pooled value must not be destroyed: " + v4.callers);
            assertTrue(pool.containsKey(k4));
            assertEquals(List.of(Poolable.Caller.VACATE), v1.callers);

            if (balanceFactor < 0.5f) {
                assertTrue(v2.callers.isEmpty());
                assertEquals(3, pool.size());
                assertEquals(4, pool.stats().dataSize());
            } else {
                assertEquals(List.of(Poolable.Caller.VACATE), v2.callers);
                assertEquals(2, pool.size());
                assertEquals(3, pool.stats().dataSize());
            }

            assertTrue(v3.callers.isEmpty());
        }
    }

    // Fix: memory charges are kept in insertion order, so FIFO vacate finds its victims' charges at the front instead
    // of scanning a hash-ordered map under the lock.
    @Test
    @SuppressWarnings("unchecked")
    void memoryChargesFollowInsertionOrderThroughFifoVacate() throws Exception {
        // Hash order of these keys in a 16-bucket HashMap is 20, 40, 10, 30, unlike their insertion order.
        final List<Integer> keys = List.of(40, 30, 20, 10);

        try (GenericKeyedObjectPool<Integer, Resource> pool = new GenericKeyedObjectPool<>(8, 0, EvictionPolicy.FIFO, false, 0.5f, 100,
                (k, v) -> v.memorySize())) {
            long size = 1;
            for (final Integer key : keys) {
                assertTrue(pool.put(key, new Resource(size++)));
            }

            final Field chargesField = GenericKeyedObjectPool.class.getDeclaredField("memoryCharges");
            chargesField.setAccessible(true);
            assertEquals(keys, new ArrayList<>(((Map<Integer, Long>) chargesField.get(pool)).keySet()));

            pool.evict(); // FIFO, 4 * 0.5 = 2 victims: the two oldest

            assertEquals(List.of(20, 10), new ArrayList<>(((Map<Integer, Long>) chargesField.get(pool)).keySet()));
            assertEquals(List.of(20, 10), new ArrayList<>(pool.keySet()));
            assertEquals(7, pool.stats().dataSize());
            assertEquals(2, pool.stats().evictionCount());
        }
    }

    // keySet() builds its set (calling the keys' hashCode/equals) after releasing the pool lock.
    @Test
    void keySetHashesKeysOutsideThePoolLock() {
        final List<LockProbeKey> keys = List.of(new LockProbeKey("a"), new LockProbeKey("b"), new LockProbeKey("c"));

        try (GenericKeyedObjectPool<LockProbeKey, Resource> pool = new GenericKeyedObjectPool<>(8, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.5f)) {
            for (final LockProbeKey key : keys) {
                assertTrue(pool.put(key, new Resource()));
                key.pool = pool;
            }

            assertEquals(keys.size(), pool.keySet().size());

            for (final LockProbeKey key : keys) {
                assertTrue(key.hashCallsAfterArming > 0, "keySet() should hash every key");
                assertFalse(key.hashedUnderLock, "keySet() hashed a key while holding the pool lock");
            }
        }
    }

    // removeMemoryCharge falls back to an identity scan when the key's hashCode now throws or has changed, so the
    // legacy destroy(key, value, caller) hook still releases that mapping's charge and no other.
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void legacyDestroyHookReleasesChargeOfMutatedKey(final boolean hashThrows) {
        final MutableKey mutated = new MutableKey(1);
        final MutableKey live = new MutableKey(2);
        final Resource mutatedValue = new Resource(10);
        final Resource liveValue = new Resource(20);

        try (GenericKeyedObjectPool<MutableKey, Resource> pool = new GenericKeyedObjectPool<>(4, 0, EvictionPolicy.FIFO, false, 0.5f, 100,
                (k, v) -> v.memorySize())) {
            assertTrue(pool.put(mutated, mutatedValue));
            assertTrue(pool.put(live, liveValue));

            if (hashThrows) {
                mutated.failHash = true;
            } else {
                mutated.id = 99; // a new bucket: the hash lookup misses
            }

            pool.lock.lock();
            try {
                pool.destroy(mutated, mutatedValue, Poolable.Caller.REMOVE_REPLACE_CLEAR);
            } finally {
                pool.lock.unlock();
            }

            assertEquals(List.of(Poolable.Caller.REMOVE_REPLACE_CLEAR), mutatedValue.callers);
            assertEquals(20, pool.stats().dataSize());
            assertTrue(liveValue.callers.isEmpty());
            mutated.failHash = false;
        }
    }

    private static final class BrokenSelfEqualsKey {
        private final String id;

        BrokenSelfEqualsKey(final String id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            return id.hashCode();
        }

        // Broken on purpose: false for the key itself. HashMap still finds it through its == check.
        @Override
        public boolean equals(final Object obj) {
            return obj != this && obj instanceof BrokenSelfEqualsKey other && id.equals(other.id);
        }
    }

    private static final class LockProbeKey {
        private final String id;
        private volatile AbstractPool pool;
        private int hashCallsAfterArming;
        private boolean hashedUnderLock;

        LockProbeKey(final String id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            final AbstractPool owner = pool;
            if (owner != null) {
                hashCallsAfterArming++;
                hashedUnderLock |= owner.lock.isHeldByCurrentThread();
            }
            return id.hashCode();
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof LockProbeKey other && id.equals(other.id);
        }
    }

    private static final class MutableKey {
        private int id;
        private boolean failHash;

        MutableKey(final int id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            if (failHash) {
                throw new IllegalStateException("hashCode disabled");
            }
            return Integer.hashCode(id);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof MutableKey other && id == other.id;
        }
    }

    private static class Resource extends AbstractPoolable {
        final List<Poolable.Caller> callers = new ArrayList<>();
        private final long memorySize;

        Resource() {
            this(0);
        }

        Resource(final long memorySize) {
            super(Long.MAX_VALUE, Long.MAX_VALUE);
            this.memorySize = memorySize;
        }

        long memorySize() {
            return memorySize;
        }

        @Override
        public void destroy(final Caller caller) {
            synchronized (callers) {
                callers.add(caller);
            }
        }
    }

    private static final class BlockingResource extends Resource {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();

        @Override
        public void destroy(final Caller caller) {
            super.destroy(caller);

            if (caller != Caller.EVICT) {
                return;
            }

            entered.countDown();

            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    failure.set(new AssertionError("release timed out"));
                }

                if (Thread.currentThread().isInterrupted()) {
                    failure.set(new AssertionError("interrupt flag set after release"));
                }
            } catch (final InterruptedException e) {
                failure.set(e);
                Thread.currentThread().interrupt();
            } finally {
                finished.countDown();
            }
        }
    }
}
