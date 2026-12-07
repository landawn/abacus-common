package com.landawn.abacus.pool;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;

@Tag("unit")
class KeyedPoolCleanupReview20261011Test extends TestBase {

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void clearDoesNotRehashKeysAndResetsMemory(final boolean measured) {
        final Key key = new Key();
        final Resource value = new Resource();

        try (GenericKeyedObjectPool<Key, Resource> pool = newPool(measured)) {
            assertTrue(pool.put(key, value));
            final int callsAfterAdmission = key.hashCalls;
            key.failHash = true;

            assertDoesNotThrow(pool::clear);
            assertEquals(callsAfterAdmission, key.hashCalls);
            assertEquals(0, pool.size());
            assertEquals(measured ? 0 : -1, pool.stats().dataSize());
            assertEquals(0, pool.stats().evictionCount());
            assertEquals(1, value.destroyCount);
            assertSame(Poolable.Caller.REMOVE_REPLACE_CLEAR, value.caller);

            assertTrue(pool.put(new Key(), new Resource()));
            assertEquals(measured ? 10 : -1, pool.stats().dataSize());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void closeReleasesResourcesWithoutInvokingKeys(final boolean measured) {
        final Key key = new Key();
        final Resource value = new Resource();
        final GenericKeyedObjectPool<Key, Resource> pool = newPool(measured);

        try {
            assertTrue(pool.put(key, value));
            final int callsAfterAdmission = key.hashCalls;
            key.failHash = true;

            assertDoesNotThrow(pool::close);
            assertTrue(pool.isClosed());
            assertEquals(callsAfterAdmission, key.hashCalls);
            assertEquals(1, value.destroyCount);
            assertSame(Poolable.Caller.CLOSE, value.caller);
            assertEquals(0, pool.totalDataSize.get());
            assertTrue(pool.pool.isEmpty());
            pool.close();
            assertEquals(1, value.destroyCount);
        } finally {
            key.failHash = false;
            pool.close();
        }
    }

    @Test
    void clearAccountsBeforeUnlockedCallbacksCanAdmitNewValues() {
        try (GenericKeyedObjectPool<Key, Resource> pool = newPool(true)) {
            final Resource value = new Resource();
            final Resource replacement = new Resource();
            final AtomicBoolean callbackHeldLock = new AtomicBoolean(true);
            final AtomicBoolean admitted = new AtomicBoolean();
            value.onDestroy = () -> {
                callbackHeldLock.set(pool.lock.isHeldByCurrentThread());
                admitted.set(pool.put(new Key(), replacement));
            };
            assertTrue(pool.put(new Key(), value));

            pool.clear();

            assertFalse(callbackHeldLock.get());
            assertTrue(admitted.get());
            assertEquals(1, pool.size());
            assertEquals(10, pool.stats().dataSize());
            assertEquals(0, replacement.destroyCount);
        }
    }

    @Test
    void clearPreservesOneDestructionPerMapping() {
        final Resource value = new Resource();
        try (GenericKeyedObjectPool<Key, Resource> pool = newPool(false)) {
            assertTrue(pool.put(new Key(), value));
            assertTrue(pool.put(new Key(), value));
            pool.clear();
            assertEquals(2, value.destroyCount);
            assertEquals(0, pool.size());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void removeExpiredDoesNotRehashMutatedKeysAndUpdatesAccounting(final boolean measured) {
        final MutableKey expiredKey = new MutableKey(1);
        final MutableKey liveKey = new MutableKey(2);
        final Resource expiredValue = new Resource();
        final Resource liveValue = new Resource();

        try (GenericKeyedObjectPool<MutableKey, Resource> pool = new GenericKeyedObjectPool<>(4, 0, EvictionPolicy.LAST_ACCESS_TIME, false, 0.5f,
                measured ? 100 : 0, measured ? (k, v) -> 10 : null)) {
            assertTrue(pool.put(expiredKey, expiredValue));
            assertTrue(pool.put(liveKey, liveValue));
            expiredValue.activityPrint().setCreatedTime(Long.MIN_VALUE);

            // Mutate hashCode/equals after admission so pool.remove(key) would miss its bucket
            expiredKey.id = 999;
            expiredKey.failHash = true;

            assertDoesNotThrow(pool::removeExpired);
            assertEquals(1, pool.size());
            assertEquals(1, pool.stats().evictionCount());
            assertEquals(measured ? 10 : -1, pool.stats().dataSize());
            assertEquals(1, expiredValue.destroyCount);
            assertSame(Poolable.Caller.EVICT, expiredValue.caller);
            assertEquals(0, liveValue.destroyCount);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void evictHandlesMutatedKeysAcrossFullAndPartialSelectionWithoutCollapsingVictims(final boolean fullEvict) {
        final MutableKey k1 = new MutableKey(1);
        final MutableKey k2 = new MutableKey(2);
        final MutableKey k3 = new MutableKey(3);
        final Resource r1 = new Resource();
        final Resource r2 = new Resource();
        final Resource r3 = new Resource();
        r1.activityPrint().setCreatedTime(10);
        r2.activityPrint().setCreatedTime(20);
        r3.activityPrint().setCreatedTime(30);

        final float balanceFactor = fullEvict ? 1.0f : 0.67f; // 3 * 0.67f = 2 victims (heap path)
        try (GenericKeyedObjectPool<MutableKey, Resource> pool = new GenericKeyedObjectPool<>(4, 0, EvictionPolicy.EXPIRATION_TIME, false, balanceFactor, 100,
                (k, v) -> 10)) {
            assertTrue(pool.put(k1, r1));
            assertTrue(pool.put(k2, r2));
            assertTrue(pool.put(k3, r3));

            // Mutate k1 and k2 to appear equal with altered hashCode after admission
            k1.id = 777;
            k2.id = 777;

            assertDoesNotThrow(pool::evict);
            if (fullEvict) {
                assertEquals(0, pool.size());
                assertEquals(3, pool.stats().evictionCount());
                assertEquals(0, pool.stats().dataSize());
                assertEquals(1, r1.destroyCount);
                assertEquals(1, r2.destroyCount);
                assertEquals(1, r3.destroyCount);
            } else {
                assertEquals(1, pool.size());
                assertEquals(2, pool.stats().evictionCount());
                assertEquals(10, pool.stats().dataSize());
                assertEquals(1, r1.destroyCount);
                assertEquals(1, r2.destroyCount);
                assertEquals(0, r3.destroyCount);
                assertSame(r3, pool.get(k3));
            }
        }
    }

    private static GenericKeyedObjectPool<Key, Resource> newPool(final boolean measured) {
        return new GenericKeyedObjectPool<>(2, 0, EvictionPolicy.FIFO, false, 0.5f, measured ? 10 : 0, measured ? (key, value) -> 10 : null);
    }

    private static final class Key {
        private int hashCalls;
        private boolean failHash;

        @Override
        public int hashCode() {
            hashCalls++;
            if (failHash) {
                throw new IllegalStateException("Key is no longer available for hashing");
            }
            return System.identityHashCode(this);
        }
    }

    private static final class MutableKey {
        private int id;
        private boolean failHash;

        private MutableKey(final int id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            if (failHash) {
                throw new IllegalStateException("Key mutated and cannot be hashed");
            }
            return Integer.hashCode(id);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof MutableKey other && this.id == other.id;
        }
    }

    private static final class Resource extends AbstractPoolable {
        private int destroyCount;
        private Caller caller;
        private Runnable onDestroy = () -> {
        };

        private Resource() {
            super(Long.MAX_VALUE, Long.MAX_VALUE);
        }

        @Override
        public void destroy(final Caller caller) {
            destroyCount++;
            this.caller = caller;
            onDestroy.run();
        }
    }
}
