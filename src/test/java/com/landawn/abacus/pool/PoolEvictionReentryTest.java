package com.landawn.abacus.pool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PoolEvictionReentryTest {
    private static final class Value implements Poolable {
        final ActivityPrint activity = ActivityPrint.of(Long.MAX_VALUE, Long.MAX_VALUE);
        int bytes = 10;
        int destroyed;
        Caller lastCaller;
        Runnable onActivity;
        Runnable onDestroy;

        @Override
        public ActivityPrint activityPrint() {
            if (onActivity != null) {
                final Runnable action = onActivity;
                onActivity = null;
                action.run();
            }
            return activity;
        }

        @Override
        public void destroy(final Caller caller) {
            destroyed++;
            lastCaller = caller;
            if (onDestroy != null) {
                onDestroy.run();
            }
        }
    }

    @Test
    void snapshotsPreserveOrderAndDetachBeforeCallbacks() {
        for (final boolean close : new boolean[] { false, true }) {
            try (GenericObjectPool<Value> objects = new GenericObjectPool<>(2, 0, EvictionPolicy.FIFO, 100, v -> v.bytes);
                 GenericKeyedObjectPool<String, Value> mappings = new GenericKeyedObjectPool<>(2, 0, EvictionPolicy.FIFO, 100, (k, v) -> v.bytes)) {
                final Value first = new Value();
                final Value last = new Value();
                final List<Value> order = new ArrayList<>();
                final List<Boolean> detached = new ArrayList<>();
                for (final Value value : List.of(first, last)) {
                    value.onDestroy = () -> {
                        order.add(value);
                        final AbstractPool owner = order.size() <= 2 ? objects : mappings;
                        detached.add(!owner.lock.isHeldByCurrentThread() && owner.totalDataSize.get() == 0);
                    };
                    assertTrue(objects.add(value));
                    assertTrue(mappings.put(value == first ? "z" : "a", value));
                }

                assertEquals(List.of(last, first).hashCode(), objects.hashCode());
                assertEquals(Map.of("a", last, "z", first).hashCode(), mappings.hashCode());
                if (close) {
                    objects.close();
                    mappings.close();
                } else {
                    objects.clear();
                    mappings.clear();
                }
                assertEquals(List.of(last, first, first, last), order);
                assertEquals(List.of(true, true, true, true), detached);
                assertSame(close ? Poolable.Caller.CLOSE : Poolable.Caller.REMOVE_REPLACE_CLEAR, first.lastCaller);
            }
        }
    }

    @Test
    void failureRecordingAnAdmissionChargeCannotLeaveAnUnchargedMapping() {
        for (final boolean timed : new boolean[] { false, true }) {
            try (GenericKeyedObjectPool<Object, Value> pool = new GenericKeyedObjectPool<>(2, 0, EvictionPolicy.FIFO, 10, (k, v) -> v.bytes)) {
                final Value candidate = new Value();
                final IllegalStateException failure = new IllegalStateException("key unavailable");
                final Object key = new Object() {
                    @Override
                    public int hashCode() {
                        // The first map accepted this key. Fail while updating the charge map.
                        if (!pool.pool.isEmpty()) {
                            throw failure;
                        }
                        return 1;
                    }
                };
                assertSame(failure, assertThrows(IllegalStateException.class, () -> {
                    if (timed) {
                        pool.put(key, candidate, 0, TimeUnit.NANOSECONDS, true);
                    } else {
                        pool.put(key, candidate, true);
                    }
                }));
                assertEquals(0, pool.size());
                assertEquals(0, pool.stats().dataSize());
                assertEquals(0, pool.stats().putCount());
                assertEquals(1, candidate.destroyed);
                assertSame(Poolable.Caller.PUT_ADD_FAILURE, candidate.lastCaller);
                assertTrue(pool.put("replacement", new Value()));
                assertEquals(10, pool.stats().dataSize());
            }
        }
    }

    @Test
    void closeInLastComparisonCannotAdmitIntoClosedPool() {
        for (final boolean timed : new boolean[] { false, true }) {
            final Value a = new Value();
            final Value b = new Value();
            final Value candidate = new Value();
            try (GenericObjectPool<Value> pool = new GenericObjectPool<>(2, 0, EvictionPolicy.ACCESS_COUNT, 100, v -> v.bytes)) {
                assertTrue(pool.add(a));
                assertTrue(pool.add(b));
                a.onActivity = pool::close;
                assertThrows(IllegalStateException.class, () -> {
                    if (timed) {
                        pool.add(candidate, 0, TimeUnit.NANOSECONDS);
                    } else {
                        pool.add(candidate);
                    }
                });
                assertTrue(pool.pool.isEmpty());
                assertEquals(0, pool.totalDataSize.get());
                assertEquals(1, a.destroyed);
                assertEquals(1, b.destroyed);
                assertEquals(0, candidate.destroyed);
            }
        }
    }

    @Test
    void equalSizeReplacementCannotEvictNewMappingUsingOldSelection() {
        try (GenericKeyedObjectPool<String, Value> pool = new GenericKeyedObjectPool<>(2, 0, EvictionPolicy.ACCESS_COUNT, 100, (k, v) -> v.bytes)) {
            final Value a = new Value();
            final Value b = new Value();
            final Value replacement = new Value();
            replacement.bytes = 25;
            assertTrue(pool.put("a", a));
            assertTrue(pool.put("b", b));
            b.onActivity = () -> assertTrue(pool.put("a", replacement));
            assertThrows(ConcurrentModificationException.class, pool::evict);
            assertEquals(35, pool.stats().dataSize());
            assertSame(replacement, pool.peek("a"));
            assertEquals(1, a.destroyed);
            assertEquals(0, replacement.destroyed);
        }
    }

    @Test
    void readmissionKeepsOriginalChargeVisibleUntilCommit() {
        for (final boolean timed : new boolean[] { false, true }) {
            try (GenericKeyedObjectPool<String, Value> pool = new GenericKeyedObjectPool<>(3, 0, EvictionPolicy.ACCESS_COUNT, 30, (k, v) -> v.bytes)) {
                final Value a = new Value();
                final Value b = new Value();
                final Value c = new Value();
                assertTrue(pool.put("a", a));
                assertTrue(pool.put("b", b));
                assertTrue(pool.put("c", c));
                a.bytes = 20;
                c.onActivity = () -> {
                    assertEquals(30, pool.stats().dataSize());
                    pool.close();
                };
                assertThrows(IllegalStateException.class, () -> {
                    if (timed) {
                        pool.put("a", a, 0, TimeUnit.NANOSECONDS, true);
                    } else {
                        pool.put("a", a, true);
                    }
                });
                assertTrue(pool.pool.isEmpty());
                assertEquals(0, pool.totalDataSize.get());
                assertEquals(1, a.destroyed);
                assertEquals(1, b.destroyed);
                assertEquals(1, c.destroyed);
                assertSame(Poolable.Caller.CLOSE, a.lastCaller);
            }
        }
    }

    @Test
    void failedAdmissionSkipsCleanupForValuesDestroyedByNestedClose() {
        for (final boolean timed : new boolean[] { false, true }) {
            try (GenericObjectPool<Value> pool = new GenericObjectPool<>(2, 0, EvictionPolicy.ACCESS_COUNT, 100, v -> v.bytes)) {
                final Value retained = new Value();
                final Value other = new Value();
                assertTrue(pool.add(retained));
                retained.onActivity = () -> pool.add(other, true);
                other.onActivity = pool::close;
                assertThrows(IllegalStateException.class, () -> {
                    if (timed) {
                        pool.add(retained, 0, TimeUnit.NANOSECONDS, true);
                    } else {
                        pool.add(retained, true);
                    }
                });
                assertEquals(1, retained.destroyed);
                assertSame(Poolable.Caller.CLOSE, retained.lastCaller);
                assertEquals(1, other.destroyed);
                assertSame(Poolable.Caller.PUT_ADD_FAILURE, other.lastCaller);
            }
        }
    }

    @Test
    void aBrokenActivityCallbackCannotBlockExpiryOfLaterEntries() {
        for (final boolean keyed : new boolean[] { false, true }) {
            final Value broken = new Value();
            final Value expired = new Value();
            final Value live = new Value();
            final IllegalStateException failure = new IllegalStateException("broken activity");
            final Runnable fail = () -> {
                throw failure;
            };

            try (GenericObjectPool<Value> objects = new GenericObjectPool<>(3, 0, EvictionPolicy.FIFO, 100, v -> v.bytes);
                 GenericKeyedObjectPool<String, Value> mappings = new GenericKeyedObjectPool<>(3, 0, EvictionPolicy.FIFO, 100, (k, v) -> v.bytes)) {
                // A keyed sweep starts with the oldest admission. A LIFO sweep starts with the newest.
                if (keyed) {
                    assertTrue(mappings.put("broken", broken));
                    assertTrue(mappings.put("expired", expired));
                    assertTrue(mappings.put("live", live));
                } else {
                    assertTrue(objects.add(live));
                    assertTrue(objects.add(expired));
                    assertTrue(objects.add(broken));
                }

                expired.activity.setMaxLiveTime(1).setCreatedTime(0);
                final Pool pool = keyed ? mappings : objects;
                for (int sweep = 0; sweep < 2; sweep++) {
                    broken.onActivity = fail;
                    assertSame(failure, assertThrows(IllegalStateException.class, keyed ? mappings::removeExpired : objects::removeExpired));
                    assertEquals(1, expired.destroyed);
                    assertSame(Poolable.Caller.EVICT, expired.lastCaller);
                    assertEquals(0, broken.destroyed);
                    assertEquals(0, live.destroyed);
                    assertEquals(1, pool.stats().evictionCount());
                    assertEquals(2, pool.size());
                    assertEquals(20, pool.stats().dataSize());
                }
            }
        }
    }

    @Test
    void expirySweepCannotDestroyEntriesAlreadyClearedByCallback() {
        try (GenericObjectPool<Value> pool = new GenericObjectPool<>(2, 0, EvictionPolicy.FIFO, 100, v -> v.bytes)) {
            final Value first = new Value();
            final Value last = new Value();
            assertTrue(pool.add(last));
            assertTrue(pool.add(first));
            first.activity.setMaxLiveTime(1).setCreatedTime(0);
            last.onActivity = pool::clear;
            pool.removeExpired();
            assertTrue(pool.isEmpty());
            assertEquals(1, first.destroyed);
            assertEquals(1, last.destroyed);
            assertEquals(0, pool.stats().evictionCount());
        }
    }

    @Test
    void expirySweepPreservesReplacementCharge() {
        try (GenericKeyedObjectPool<String, Value> pool = new GenericKeyedObjectPool<>(2, 0, EvictionPolicy.FIFO, 100, (k, v) -> v.bytes)) {
            final Value first = new Value();
            final Value last = new Value();
            final Value replacement = new Value();
            replacement.bytes = 25;
            assertTrue(pool.put("a", first));
            assertTrue(pool.put("b", last));
            first.activity.setMaxLiveTime(1).setCreatedTime(0);
            last.onActivity = () -> assertTrue(pool.put("a", replacement));
            pool.removeExpired();
            assertSame(replacement, pool.peek("a"));
            assertEquals(35, pool.stats().dataSize());
            assertEquals(1, first.destroyed);
            assertEquals(0, replacement.destroyed);
            assertSame(replacement, pool.remove("a"));
            assertEquals(10, pool.stats().dataSize());
        }
    }
}
