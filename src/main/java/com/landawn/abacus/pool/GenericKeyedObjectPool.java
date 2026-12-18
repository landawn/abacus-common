/*
 * Copyright (C) 2015 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.pool;

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.pool.Poolable.Caller;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * A generic implementation of KeyedObjectPool that manages poolable objects by keys.
 * This implementation stores key-value mappings in insertion order.
 * Deserialization of a nonempty measured pool requires its stored admission charges; older
 * serialized forms without those charges must be recreated.
 *
 * <p><b>Subclass lifecycle:</b> direct instances register their shutdown hook and start
 * configured periodic eviction during construction. For subclasses, the first {@code put}
 * attempt that reaches the open pool under its lock performs that startup, even if the
 * capacity or memory checks then reject it. Hook registration failures can therefore
 * surface on that call. Finish initializing subclass state before adding entries or
 * publishing the pool. Deserialization starts the lifecycle after restoring the graph.</p>
 *
 * <p><b>Serialization:</b> a pool is serializable only if every pooled key and value and the
 * configured {@link KeyedObjectPool.MemoryMeasure} (a non-transient field) are
 * {@link java.io.Serializable}; otherwise {@code writeObject} fails with
 * {@link java.io.NotSerializableException}. A lambda measure must be declared with an intersection
 * cast, e.g. {@code (KeyedObjectPool.MemoryMeasure<K, E> & Serializable) (k, v) -> v.size()}.</p>
 *
 * <p>Features:
 * <ul>
 *   <li>Thread-safe operations using ReentrantLock</li>
 *   <li>Automatic eviction of expired entries by a periodic task when {@code evictDelayInMillis} is positive
 *       (independent of the eviction policy, which only orders balancing victims)</li>
 *   <li>Memory-based capacity constraints when configured with MemoryMeasure</li>
 *   <li>Auto-balancing to maintain optimal pool size</li>
 *   <li>Per-key storage and retrieval of poolable objects</li>
 * </ul>
 *
 * <p>The pool can be configured with different eviction policies:
 * <ul>
 *   <li>LAST_ACCESS_TIME - Evicts least recently accessed entries</li>
 *   <li>ACCESS_COUNT - Evicts least frequently accessed entries</li>
 *   <li>EXPIRATION_TIME - Evicts entries closest to expiration</li>
 *   <li>CREATED_TIME - Evicts the oldest-created entries first</li>
 *   <li>FIFO - Evicts in insertion order (oldest-added first)</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a keyed pool for database connections by schema
 * try (KeyedObjectPool<String, DBConnection> pool = PoolFactory.createKeyedObjectPool(
 *         100, 300000, EvictionPolicy.LAST_ACCESS_TIME)) {
 *     pool.put("schema1", new DBConnection("schema1"));
 *
 *     DBConnection conn = pool.remove("schema1");
 *     if (conn != null) {
 *         try {
 *             // use conn exclusively
 *         } finally {
 *             pool.put("schema1", conn, true);
 *         }
 *     }
 * }
 * }</pre>
 *
 * @param <K> the type of keys maintained by this pool
 * @param <E> the type of pooled values, must implement Poolable
 * @see KeyedObjectPool
 * @see AbstractPool
 * @see PoolFactory
 */
public class GenericKeyedObjectPool<K, E extends Poolable> extends AbstractPool implements KeyedObjectPool<K, E> {

    @Serial
    private static final long serialVersionUID = 4137548490922758243L;

    /** A detached entry whose accounting is complete and whose user callback awaits lock release. */
    private static final class DestroyTask<E extends Poolable> {
        final E value;
        final Caller caller;

        DestroyTask(final E value, final Caller caller) {
            this.value = value;
            this.caller = caller;
        }
    }

    /**
     * Optional memory measure for tracking memory usage of key-value pairs.
     */
    private final KeyedObjectPool.MemoryMeasure<K, E> memoryMeasure;

    /**
     * Retain the charge of each admitted mapping; removal must not remeasure a mutable value.
     *
     * <p>Insertion-ordered like {@link #pool}, so the charges of the oldest mappings come first. Eviction removes
     * charges by key identity (a mutated key must not take another key's charge), and that scan stops once every
     * victim is found: FIFO vacate, whose victims are the oldest mappings, finds them in about {@code k} steps
     * instead of scanning every charge. A rejected same-instance re-put leaves its existing charge entry in place
     * under the pool's own key instance, so neither key identity
     * nor FIFO order is disturbed; deserialization rebuilds the charges in pool order under the pool's key instances.</p>
     */
    private Map<K, Long> memoryCharges = new LinkedHashMap<>();

    /**
     * Internal storage for key-value mappings.
     */
    final Map<K, E> pool;

    /**
     * Comparator used to determine eviction order based on the configured eviction policy.
     */
    transient Comparator<Map.Entry<K, E>> cmp;

    /**
     * Constructs a new GenericKeyedObjectPool with basic configuration.
     * Uses default auto-balancing and balance factor settings.
     *
     * @param capacity the maximum number of entries the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting entries to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericKeyedObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy)
            throws IllegalArgumentException, IllegalStateException {
        this(capacity, evictDelayInMillis, evictionPolicy, 0, null);
    }

    /**
     * Constructs a new GenericKeyedObjectPool with memory-based constraints.
     * Uses default auto-balancing and balance factor settings.
     *
     * @param capacity the maximum number of entries the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting entries to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @param maxMemorySize the maximum total memory in bytes, or 0 for no limit (must be non-negative)
     * @param memoryMeasure the function to calculate entry memory size; required when {@code maxMemorySize > 0}
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative;
     *         {@code maxMemorySize} is negative, or positive with a null {@code memoryMeasure}
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericKeyedObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy, final long maxMemorySize,
            final KeyedObjectPool.MemoryMeasure<K, E> memoryMeasure) throws IllegalArgumentException, IllegalStateException {
        this(capacity, evictDelayInMillis, evictionPolicy, true, DEFAULT_BALANCE_FACTOR, maxMemorySize, memoryMeasure);
    }

    /**
     * Constructs a new GenericKeyedObjectPool with auto-balancing configuration.
     * Does not use memory-based constraints.
     *
     * @param capacity the maximum number of entries the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting entries to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @param autoBalance whether to automatically remove entries when the pool is full
     * @param balanceFactor the proportion of entries to remove during balancing, typically 0.1 to 0.5 (must be finite and in [0, 1]; 0 selects the default 0.2)
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative;
     *         {@code balanceFactor} is non-finite or outside [0, 1]
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericKeyedObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy, final boolean autoBalance,
            final float balanceFactor) throws IllegalArgumentException, IllegalStateException {
        this(capacity, evictDelayInMillis, evictionPolicy, autoBalance, balanceFactor, 0, null);
    }

    /**
     * Constructs a new GenericKeyedObjectPool with full configuration options.
     *
     * @param capacity the maximum number of entries the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting entries to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @param autoBalance whether to automatically remove entries when the pool is full
     * @param balanceFactor the proportion of entries to remove during balancing, typically 0.1 to 0.5 (must be finite and in [0, 1]; 0 selects the default 0.2)
     * @param maxMemorySize the maximum total memory in bytes, or 0 for no limit (must be non-negative)
     * @param memoryMeasure the function to calculate entry memory size; required when {@code maxMemorySize > 0}
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative;
     *         {@code balanceFactor} is non-finite or outside [0, 1];
     *         {@code maxMemorySize} is negative, or positive with a null {@code memoryMeasure}
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericKeyedObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy, final boolean autoBalance,
            final float balanceFactor, final long maxMemorySize, final KeyedObjectPool.MemoryMeasure<K, E> memoryMeasure)
            throws IllegalArgumentException, IllegalStateException {
        super(capacity, evictDelayInMillis, evictionPolicy, autoBalance, balanceFactor, maxMemorySize);

        if (maxMemorySize > 0 && memoryMeasure == null) {
            throw new IllegalArgumentException("A memory measure is required when maxMemorySize is positive: " + maxMemorySize);
        }

        this.memoryMeasure = memoryMeasure;
        pool = N.newLinkedHashMap(Math.min(capacity, 1000));

        cmp = createComparator();

        initializeLifecycle(GenericKeyedObjectPool.class, this::removeExpired);
    }

    /**
     * Memory is tracked (and reported by {@link #stats()}) whenever a memory measure is configured,
     * even when no positive {@code maxMemorySize} limit is set.
     *
     * @return {@code true} if a memory measure is configured
     */
    @Override
    boolean isMemoryTracked() {
        return memoryMeasure != null;
    }

    private Comparator<Map.Entry<K, E>> createComparator() {
        switch (evictionPolicy) {
            case LAST_ACCESS_TIME:
                return Comparator.comparingLong(o -> o.getValue().activityPrint().getLastAccessTime());

            case ACCESS_COUNT:
                return Comparator.comparingLong(o -> o.getValue().activityPrint().getAccessCount());

            case EXPIRATION_TIME:
                return Comparator.comparingLong(o -> o.getValue().activityPrint().getExpirationTime());

            case CREATED_TIME:
                return Comparator.comparingLong(o -> o.getValue().activityPrint().getCreatedTime());

            case FIFO:
                return Comparator.comparingLong(o -> o.getValue().activityPrint().getCreatedTime());

            default:
                // Defensive guard: unreachable today since the switch exhaustively covers every
                // EvictionPolicy constant. It exists so that adding a new constant without updating
                // this switch fails loudly at runtime with a clear, specific message.
                throw new IllegalStateException(
                        "No eviction comparator defined for EvictionPolicy." + evictionPolicy.name() + " (createComparator must be updated for new policies)");
        }
    }

    /**
     * Associates the specified element with the specified key in this pool.
     * If the pool previously contained a mapping for the key, the old element is detached and
     * accounted with {@link Caller#REMOVE_REPLACE_CLEAR} before the new value is inserted. Its
     * destruction callback runs after the pool lock is released, so on a successful replacement
     * the callback can already observe the new mapping. Detachment still happens when the later
     * insertion fails (capacity/memory rejection), so a failing {@code put} can remove the
     * previous mapping for {@code key}.
     * A {@code value} that is already expired on entry is rejected up front (before the lock)
     * without removing or destroying any existing mapping for {@code key}; a value that expires
     * afterwards (during memory measurement or lock acquisition) is rejected in-lock after the
     * previous mapping has been detached, exactly like a capacity or memory rejection. The old
     * element is not destroyed when it is the same instance as {@code value}. A successful
     * re-pooling moves it to the newest insertion position. A rejection ({@code false}) retains
     * its original insertion position and memory charge. If a key method throws during reinsertion,
     * the old mapping may already have been removed.
     *
     * <p>The put operation returns {@code false} (does not insert) if:</p>
     * <ul>
     *   <li>The element has already expired (on entry, or by the time it is checked under the lock)</li>
     *   <li>The pool is at capacity and either auto-balancing is disabled, or balancing did not free a slot</li>
     *   <li>The element would exceed memory constraints (when a memory measure is configured) and balancing did not free enough memory</li>
     *   <li>The memory measure returns a negative size or throws an exception</li>
     * </ul>
     *
     * <p>A value that the memory rule must reject whatever balancing frees (its measure is negative or
     * failed, or it is larger than {@code maxMemorySize} on its own) is rejected without auto-balancing
     * other entries; a previous mapping for {@code key} is still detached as described above.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DBConnection conn = new DBConnection("server1");
     * if (pool.put("database1", conn)) {
     *     System.out.println("Connection added successfully");
     * } else {
     *     System.out.println("Failed to add - pool full or connection expired");
     *     conn.destroy(Caller.PUT_ADD_FAILURE);
     * }
     * }</pre>
     *
     * @param key the key with which the specified value is to be associated, must not be {@code null}
     * @param value the value to be associated with the specified key, must not be {@code null}
     * @return {@code true} if the mapping was successfully added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed, or if a subclass triggers deferred
     *         shutdown-hook registration after JVM shutdown has begun
     * @throws IllegalArgumentException if the key or value is null.
     * @throws SecurityException if a subclass triggers deferred shutdown-hook registration and a
     *         security manager denies registering the shutdown hook
     */
    @Override
    public boolean put(final K key, final E value) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(key, cs.key);
        N.checkArgNotNull(value, cs.value);

        // Resolve the user callback before changing the pool. It can reenter and invalidate capacity
        // or memory checks. The returned activity object stays live throughout this admission attempt.
        final ActivityPrint activity = value.activityPrint();
        if (activity.isExpired()) {
            return false;
        }

        final long admissionMemorySize = measureMemory(key, value);

        boolean valueStored = false;
        List<DestroyTask<E>> pendingDestroys = null;

        lock.lock();

        try {
            // Re-check inside the lock; a concurrent close() between an unlocked check and lock
            // acquisition would otherwise leak this entry.
            assertNotClosed();
            startDeferredLifecycle();

            // Remove a different old value even if the new value is later rejected. Use the backing map
            // directly: the public remove(K) performs ownership-transfer memory accounting, while
            // this replacement path accounts the detached value as a destruction.
            final E oldValue = pool.get(key);
            // A caller can put the instance returned by get() back without transferring ownership.
            final boolean rePoolingSameInstance = oldValue == value;

            // Keep a same-instance mapping in place until admission succeeds: removing and restoring
            // it on failure would silently move it to the newest FIFO position. Balancing excludes
            // this retained key. Discount its old charge only in the admission calculation.
            if (oldValue != null && !rePoolingSameInstance) {
                pool.remove(key);
                pendingDestroys = appendPendingDestroy(pendingDestroys, key, oldValue, Caller.REMOVE_REPLACE_CLEAR);
            }

            // Re-check expiry before auto-balancing so a value that expired during measurement or
            // lock contention does not evict and destroy unrelated live pooled entries.
            if (activity.isExpired()) {
                return false;
            }

            if (pool.size() >= capacity && !rePoolingSameInstance) {
                if (autoBalance) {
                    if (isNeverAdmissible(admissionMemorySize)) {
                        // The memory rule below rejects this candidate anyway; do not destroy live entries for it.
                        return false;
                    }

                    pendingDestroys = appendAutoBalanceVictimsUnderLock(pendingDestroys, null);

                    if (pool.size() >= capacity) {
                        return false;
                    }
                } else {
                    return false;
                }
            }

            if (memoryMeasure != null) {
                final long keyValueMemorySize = admissionMemorySize;

                if (keyValueMemorySize < 0) {
                    warnSafely("Memory measure returned negative size for key/value: " + keyValueMemorySize, null);
                    return false;
                }

                final long currentCharge = rePoolingSameInstance ? peekMemoryCharge(key) : 0L;
                if (keyValueMemorySize > availableMemory(currentCharge)) {
                    if (autoBalance) {
                        if (isNeverAdmissible(keyValueMemorySize)) {
                            // Larger than the whole memory limit: no amount of balancing can admit it.
                            return false;
                        }

                        pendingDestroys = appendAutoBalanceVictimsUnderLock(pendingDestroys, rePoolingSameInstance ? key : null);

                        if (keyValueMemorySize > availableMemory(currentCharge)) {
                            return false;
                        }
                    } else {
                        return false;
                    }
                }
            }

            // Victim selection can take long enough for the candidate to expire.
            if (activity.isExpired()) {
                return false;
            }

            pendingDestroys = storeUnderLock(key, value, rePoolingSameInstance, admissionMemorySize, pendingDestroys);
            valueStored = true;
            return true;
        } finally {
            finishPut(valueStored, pendingDestroys);
        }
    }

    /**
     * Associates the specified element with the specified key in this pool,
     * with optional automatic destruction on failure.
     *
     * <p>This is a convenience method that wraps {@link #put(Object, Poolable)} and optionally
     * destroys the element if the put operation fails. The destruction occurs in a finally block
     * to ensure cleanup even if an exception is thrown. See {@link KeyedObjectPool#put(Object, Poolable, boolean)}
     * for ownership, reentrancy and concurrency rules.</p>
     *
     * @param key the key with which the specified value is to be associated, must not be {@code null}
     * @param value the value to be associated with the specified key, must not be {@code null}
     * @param autoDestroyOnFailedToPut if {@code true}, calls {@code value.destroy(PUT_ADD_FAILURE)} when put fails,
     *        unless the same instance remains pooled or this pool already invoked its destruction reentrantly
     * @return {@code true} if the mapping was successfully added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed, or if a subclass triggers deferred
     *         shutdown-hook registration after JVM shutdown has begun
     * @throws IllegalArgumentException if the key or value is null.
     * @throws SecurityException if a subclass triggers deferred shutdown-hook registration and a
     *         security manager denies registering the shutdown hook
     */
    @Override
    public boolean put(final K key, final E value, final boolean autoDestroyOnFailedToPut) throws IllegalStateException, IllegalArgumentException {
        final Admission admission = autoDestroyOnFailedToPut && value != null ? new Admission(this, value) : null;
        boolean success = false;
        Throwable primary = null;

        try {
            success = put(key, value);
            return success;
        } catch (final Throwable t) {
            primary = t;
            throw t;
        } finally {
            cleanupFailedPut(value, admission, success, primary);
        }
    }

    /**
     * Attempts to associate the value with the key, waiting up to the given timeout for a capacity
     * slot when the pool is full and auto-balancing is disabled. Mirrors
     * {@link GenericObjectPool#add(Poolable, long, TimeUnit)}: the remaining timeout is rechecked
     * after every wakeup, including spurious wakeups.
     *
     * <p>When auto-balancing is enabled (the default for every {@link PoolFactory} overload without
     * an explicit {@code autoBalance} flag), a full pool is first balanced under the lock - a
     * balance-factor share of the existing mappings is detached and destroyed with
     * {@link Caller#VACATE} - and the value is inserted without waiting. Waiting for a slot occurs
     * only when auto-balancing is disabled (or the capacity is {@code 0}).
     * Auto-balance and replacement victims are detached and accounted while locked; their
     * destruction callbacks run after this invocation releases the pool lock. A value that the memory
     * rule must reject whatever balancing frees is rejected without balancing, as in
     * {@link #put(Object, Poolable)}.</p>
     *
     * <p>As with {@link #put(Object, Poolable)}, a value that is already expired on entry is rejected
     * before any existing mapping for {@code key} is touched, while a value that expires later
     * (during measurement, lock acquisition or the wait) is rejected after the previous mapping has
     * been detached.</p>
     *
     * @param key the key, must not be {@code null}
     * @param value the value, must not be {@code null}
     * @param timeout the maximum time to wait for a slot
     * @param unit the time unit of the timeout, must not be {@code null}
     * @return {@code true} if the value was added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed, or if a subclass triggers deferred
     *         shutdown-hook registration after JVM shutdown has begun
     * @throws IllegalArgumentException if the key, value, or unit is null.
     * @throws InterruptedException if interrupted while waiting
     * @throws SecurityException if a subclass triggers deferred shutdown-hook registration and a
     *         security manager denies registering the shutdown hook
     */
    @Override
    public boolean put(final K key, final E value, final long timeout, final TimeUnit unit)
            throws IllegalStateException, IllegalArgumentException, InterruptedException {
        assertNotClosed();

        N.checkArgNotNull(key, cs.key);
        N.checkArgNotNull(value, cs.value);

        N.checkArgNotNull(unit, cs.unit);

        // Resolve the user callback before changing the pool. It can reenter and invalidate capacity
        // or memory checks. The returned activity object stays live throughout this admission attempt.
        ActivityPrint activity = value.activityPrint();
        if (activity.isExpired()) {
            return false;
        }

        final long admissionMemorySize = measureMemory(key, value);

        long nanos = Math.max(0, unit.toNanos(timeout));

        boolean valueStored = false;
        List<DestroyTask<E>> pendingDestroys = null;

        final long lockStart = System.nanoTime();
        if (!lock.tryLock(nanos, TimeUnit.NANOSECONDS)) {
            assertNotClosed();
            return false;
        }
        // Initial lock contention consumes the same waiting budget as the condition wait.
        nanos = subtractElapsedNanos(nanos, lockStart);

        try {
            // Re-check closed-state inside the lock; a concurrent close() between an unlocked
            // check and lock acquisition would otherwise leak this entry.
            assertNotClosed();
            startDeferredLifecycle();

            while (true) {
                // close() also signals notFull. Its newly empty pool cannot accept another admission.
                assertNotClosed();

                // A same-key mapping can arrive during a condition wait, making replacement
                // possible even at capacity.
                // Remove a different old value regardless of whether the new value will be put
                // successfully (mirrors the non-timed put). Use the backing map directly so the
                // public remove(K) ownership-transfer accounting is not combined with destruction accounting.
                final E oldValue = pool.get(key);
                final boolean rePoolingSameInstance = oldValue == value;

                // Keep the original insertion position on rejection, as in the non-timed put.
                if (oldValue != null && !rePoolingSameInstance) {
                    pool.remove(key);
                    pendingDestroys = appendPendingDestroy(pendingDestroys, key, oldValue, Caller.REMOVE_REPLACE_CLEAR);
                }

                // Re-check expiry before auto-balancing so a value that expired during measurement or
                // lock contention does not evict and destroy unrelated live pooled entries.
                if (activity.isExpired()) {
                    return false;
                }

                if ((pool.size() >= capacity) && !rePoolingSameInstance && autoBalance) {
                    if (!pool.isEmpty() && isNeverAdmissible(admissionMemorySize)) {
                        // The memory rule below rejects this candidate anyway; do not destroy live entries for it.
                        return false;
                    }

                    pendingDestroys = appendAutoBalanceVictimsUnderLock(pendingDestroys, null);
                }

                if (pool.size() < capacity || rePoolingSameInstance) {
                    // Re-check expiry: the value may have expired during the awaitNanos wait below.
                    if (activity.isExpired()) {
                        return false;
                    }

                    if (memoryMeasure != null) {
                        final long keyValueMemorySize = admissionMemorySize;

                        if (keyValueMemorySize < 0) {
                            warnSafely("Memory measure returned negative size for key/value: " + keyValueMemorySize, null);
                            return false;
                        }

                        final long currentCharge = rePoolingSameInstance ? peekMemoryCharge(key) : 0L;
                        if (keyValueMemorySize > availableMemory(currentCharge)) {
                            if (autoBalance) {
                                if (isNeverAdmissible(keyValueMemorySize)) {
                                    // Larger than the whole memory limit: no amount of balancing can admit it.
                                    return false;
                                }

                                pendingDestroys = appendAutoBalanceVictimsUnderLock(pendingDestroys, rePoolingSameInstance ? key : null);

                                if (keyValueMemorySize > availableMemory(currentCharge)) {
                                    return false;
                                }
                            } else {
                                return false;
                            }
                        }
                    }

                    // Victim selection can take long enough for the candidate to expire.
                    if (activity.isExpired()) {
                        return false;
                    }

                    pendingDestroys = storeUnderLock(key, value, rePoolingSameInstance, admissionMemorySize, pendingDestroys);
                    valueStored = true;
                    return true;
                }

                if (nanos <= 0) {
                    return false;
                }

                nanos = notFull.awaitNanos(nanos);
                assertNotClosed();
                // A timeout or spurious wakeup can leave the pool full (including a 0-capacity
                // auto-balancing pool where balancing cannot free a slot). Only call user code
                // when admission is possible, then recheck the state in case the callback reentered the pool.
                if (pool.size() < capacity || pool.containsKey(key)) {
                    activity = value.activityPrint();
                }
            }
        } finally {
            finishPut(valueStored, pendingDestroys);
        }
    }

    private void finishPut(final boolean valueStored, final List<DestroyTask<E>> pendingDestroys) {
        try {
            if (valueStored) {
                putCount.incrementAndGet();
                // Both getters and producers wait for specific keys. Even at capacity, a producer
                // for the newly inserted key can now replace that mapping.
                notEmpty.signalAll();
                notFull.signalAll();
            } else if (pool.size() < capacity) {
                // Pass on a free slot even if reinserting the same value threw after detachment.
                notFull.signal();
            }
        } finally {
            lock.unlock();
            invokeDestroyCallbacks(pendingDestroys);
        }
    }

    /**
     * Attempts to associate the value with the key within the timeout, with optional automatic
     * destruction on failure. See {@link KeyedObjectPool#put(Object, Poolable, boolean)} for cleanup
     * ownership rules; the ownership check may wait for the pool lock after timeout or interruption.
     *
     * @param key the key, must not be {@code null}
     * @param value the value, must not be {@code null}
     * @param timeout the maximum time to wait for a slot
     * @param unit the time unit of the timeout, must not be {@code null}
     * @param autoDestroyOnFailedToPut if {@code true}, calls {@code value.destroy(PUT_ADD_FAILURE)} if put fails,
     *        unless the same instance remains pooled or this pool already invoked its destruction reentrantly
     * @return {@code true} if the value was added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed, or if a subclass triggers deferred
     *         shutdown-hook registration after JVM shutdown has begun
     * @throws IllegalArgumentException if the key, value, or unit is null.
     * @throws InterruptedException if interrupted while waiting
     * @throws SecurityException if a subclass triggers deferred shutdown-hook registration and a
     *         security manager denies registering the shutdown hook
     */
    @Override
    public boolean put(final K key, final E value, final long timeout, final TimeUnit unit, final boolean autoDestroyOnFailedToPut)
            throws IllegalStateException, IllegalArgumentException, InterruptedException {
        final Admission admission = autoDestroyOnFailedToPut && value != null ? new Admission(this, value) : null;
        boolean success = false;
        Throwable primary = null;

        try {
            success = put(key, value, timeout, unit);
            return success;
        } catch (final Throwable t) {
            primary = t;
            throw t;
        } finally {
            cleanupFailedPut(value, admission, success, primary);
        }
    }

    // Preserves any primary exception (e.g. InterruptedException after awaitNanos cleared the interrupt flag)
    // as the thrown failure if the user's PUT_ADD_FAILURE destroy callback also throws.
    private void cleanupFailedPut(final E value, final Admission admission, final boolean success, final Throwable primary) {
        if (admission == null || !admission.finish(success)) {
            return;
        }

        try {
            if (!containsSameInstance(value)) {
                recordDestruction(value);
                value.destroy(Caller.PUT_ADD_FAILURE);
            }
        } catch (final Throwable cleanupEx) {
            if (primary == null) {
                throw cleanupEx; // a plain 'false' result has no primary failure to preserve
            }

            if (cleanupEx != primary) {
                primary.addSuppressed(cleanupEx);
            }
        }
    }

    /**
     * Returns the element associated with the specified key, or {@code null} if no mapping exists.
     * If the element has expired, it is removed and destroyed, and {@code null} is returned.
     * The element's activity print is updated to reflect this access.
     *
     * <p>This method performs the following operations:</p>
     * <ol>
     *   <li>Retrieves the element associated with the key</li>
     *   <li>Checks if the element has expired</li>
     *   <li>If expired: removes and destroys the element, returns {@code null}</li>
     *   <li>If valid: updates last access time and access count, returns the element</li>
     * </ol>
     *
     * <p>An expired mapping is detached and accounted while locked. Its destruction callback
     * runs after the pool lock is released.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * E cached = pool.get("myKey");
     * if (cached != null) {
     *     // Use cached element
     * } else {
     *     // Create new element and add to pool
     *     E newElement = createElement();
     *     pool.put("myKey", newElement);
     * }
     * }</pre>
     *
     * @param key the key whose associated element is to be returned; a {@code null} key matches no
     *        mapping ({@code null} is returned and a miss is recorded)
     * @return the element associated with the key, or {@code null} if no mapping exists or element expired
     * @throws IllegalStateException if the pool has been closed
     */
    @MayReturnNull
    @Override
    public E get(final K key) throws IllegalStateException {
        final E element = lookup(key, true);

        // Only account hit/miss on a normal completion. If the body threw (e.g. a
        // concurrent close() made assertNotClosed() raise IllegalStateException), the
        // call neither hit nor missed the pool and must not skew the statistics.
        if (element != null) {
            hitCount.incrementAndGet();
        } else {
            missCount.incrementAndGet();
        }

        return element;
    }

    /**
     * Returns the element associated with the specified key, waiting up to the given timeout for a
     * non-expired mapping for that key to become available. Mirrors
     * {@link GenericObjectPool#poll(long, TimeUnit)} but keyed: it blocks on {@code notEmpty} until
     * the specific {@code key} is populated (by another thread's put), an expired mapping for the key
     * is skipped (removed+destroyed), or the timeout expires. On success the element stays in the
     * pool (it is not removed) and its activity print is updated.
     * Destruction callbacks for expired mappings run outside the pool lock before waiting again
     * or completing the invocation.
     *
     * @param key the key whose associated element is to be returned; a {@code null} key matches no
     *        mapping (the call waits out the timeout, returns {@code null} and records a miss)
     * @param timeout the maximum time to wait for a valid mapping for the key
     * @param unit the time unit of the timeout, must not be {@code null}
     * @return the element associated with the key, or {@code null} if the timeout elapsed
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the unit is null.
     * @throws InterruptedException if interrupted while waiting
     */
    @MayReturnNull
    @Override
    public E get(final K key, final long timeout, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException, InterruptedException {
        assertNotClosed();

        N.checkArgNotNull(unit, cs.unit);

        E element = null;
        List<DestroyTask<E>> pendingDestroys = null;
        long nanos = Math.max(0, unit.toNanos(timeout));

        final long lockStart = System.nanoTime();
        if (!lock.tryLock(nanos, TimeUnit.NANOSECONDS)) {
            assertNotClosed();
            missCount.incrementAndGet();
            return null;
        }
        // Initial lock contention consumes the same waiting budget as the condition wait.
        nanos = subtractElapsedNanos(nanos, lockStart);
        boolean locked = true;

        try {
            getLoop: while (true) {
                // close() also wakes consumers waiting on notEmpty.
                assertNotClosed();

                element = pool.get(key);

                if (element != null) {
                    final ActivityPrint activityPrint = activityIfCurrent(key, element);
                    if (activityPrint == null) {
                        continue;
                    }

                    if (activityPrint.isExpired()) {
                        // Expired mapping for the key: remove+destroy and keep waiting for a
                        // fresh one until the timeout.
                        pool.remove(key);
                        pendingDestroys = appendPendingDestroy(pendingDestroys, key, element, Caller.EVICT);
                        element = null;
                        notFull.signal();
                    } else {
                        activityPrint.updateLastAccessTime();
                        activityPrint.updateAccessCount();
                        break getLoop;
                    }
                }

                if (nanos <= 0) {
                    break getLoop;
                }

                if (pendingDestroys != null) {
                    // Release detached values before parking; they are no longer residents
                    // and can otherwise accumulate for the entire timeout.
                    final long cleanupStart = System.nanoTime();
                    lock.unlock();
                    locked = false;
                    try {
                        invokeDestroyCallbacks(pendingDestroys);
                    } finally {
                        pendingDestroys.clear();
                        pendingDestroys = null;
                    }

                    final long remaining = subtractElapsedNanos(nanos, cleanupStart);
                    if (!lock.tryLock(remaining, TimeUnit.NANOSECONDS)) {
                        assertNotClosed();
                        break getLoop;
                    }
                    locked = true;
                    nanos = subtractElapsedNanos(nanos, cleanupStart);
                    // Callbacks may populate this key or close the pool while unlocked.
                    continue;
                }

                nanos = notEmpty.awaitNanos(nanos);
            }
        } finally {
            if (locked) {
                lock.unlock();
            }
            invokeDestroyCallbacks(pendingDestroys);
        }

        // Only account hit/miss on a normal completion (see get(K)).
        if (element != null) {
            hitCount.incrementAndGet();
        } else {
            missCount.incrementAndGet();
        }

        return element;
    }

    /**
     * Removes and returns the element associated with the specified key.
     * The element's activity print is updated (last access time and access count)
     * to reflect this access.
     *
     * <p>Unlike {@link #get(Object)}, this method removes the element from the pool,
     * so it will not be available for future requests unless re-added. The pool does
     * <em>not</em> invoke {@link Poolable#destroy(Caller)} on the returned element; the
     * caller takes ownership and is responsible for destroying it when no longer needed.</p>
     *
     * <p>Unlike {@link #get(Object)}, {@link #peek(Object)} and {@link GenericObjectPool#poll()},
     * the expiry of the mapping is <em>not</em> checked: an expired element that has not yet been
     * evicted is returned (ownership transferred), its admission charge is released and
     * {@code notFull} waiters are signalled exactly as for a live element, and the pool does not
     * destroy it. Removal resets the idle clock, so a later {@code isExpired()} check cannot
     * detect prior idle expiry. The original maximum lifetime still applies.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * E element = pool.remove("myKey");
     * if (element != null) {
     *     try {
     *         // use the element exclusively
     *     } finally {
     *         // The caller owns the removed element; remove() does not destroy it.
     *         element.destroy(Caller.OTHER_EXTERNAL);
     *     }
     * }
     * }</pre>
     *
     * @param key the key whose mapping is to be removed; a {@code null} key matches no mapping
     *        ({@code null} is returned)
     * @return the element previously associated with the key, or {@code null} if no mapping exists
     * @throws IllegalStateException if the pool has been closed
     */
    @MayReturnNull
    @Override
    public E remove(final K key) throws IllegalStateException {
        assertNotClosed();

        E element = null;

        lock.lock();

        try {
            // Re-check inside the lock: see get() for rationale.
            assertNotClosed();

            element = pool.remove(key);

            if (element != null) {
                // Release memory accounting and signal capacity waiters before calling user code element.activityPrint()
                // so a null return or exception cannot permanently corrupt memoryCharges/totalDataSize or lose a wakeup.
                removeMemoryCharge(key);
                notFull.signal();

                final ActivityPrint activityPrint = element.activityPrint();
                activityPrint.updateLastAccessTime();
                activityPrint.updateAccessCount();
            }

            return element;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the element associated with the specified key without updating access statistics.
     * If the element has expired, it is removed and destroyed, and {@code null} is returned.
     *
     * <p><b>Important Side Effects:</b></p>
     * <ul>
     *   <li><b>Does NOT update</b> last access time - element's access time remains unchanged</li>
     *   <li><b>Does NOT update</b> access count - element's access counter remains unchanged</li>
     *   <li><b>DOES remove and destroy</b> expired elements - if the element has expired, it will be
     *       destroyed and removed from the pool, and {@code null} will be returned</li>
     *   <li><b>Does NOT remove</b> the element from the pool (if valid) - the element remains available
     *       for future requests</li>
     * </ul>
     *
     * <p>An expired mapping is detached and accounted while locked. Its destruction callback
     * runs after the pool lock is released.</p>
     *
     * <p>Use this method when you need to inspect pool contents for monitoring, debugging, or
     * administrative purposes without affecting the element's eviction priority. If you need to
     * use the element for regular operations, use {@link #get(Object)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Check if an element exists without affecting its access statistics
     * DBConnection conn = pool.peek("database1");
     * if (conn != null) {
     *     System.out.println("Connection available: " + conn.isActive());
     *     // Connection remains in pool with unchanged access statistics
     * }
     * }</pre>
     *
     * @param key the key whose associated element is to be returned; a {@code null} key matches no
     *        mapping ({@code null} is returned)
     * @return the element associated with the key, or {@code null} if no mapping exists or element expired
     * @throws IllegalStateException if the pool has been closed
     */
    @MayReturnNull
    @Override
    public E peek(final K key) throws IllegalStateException {
        return lookup(key, false);
    }

    private E lookup(final K key, final boolean recordAccess) {
        assertNotClosed();
        E expired = null;
        lock.lock();

        try {
            while (true) {
                assertNotClosed();
                final E element = pool.get(key);
                if (element == null) {
                    return null;
                }

                final ActivityPrint activity = activityIfCurrent(key, element);
                if (activity == null) {
                    continue;
                }
                if (activity.isExpired()) {
                    pool.remove(key);
                    accountDestroy(key, element, Caller.EVICT);
                    expired = element;
                    notFull.signal();
                    return null;
                }
                if (recordAccess) {
                    activity.updateLastAccessTime();
                    activity.updateAccessCount();
                }
                return element;
            }
        } finally {
            lock.unlock();
            invokeDestroyCallback(expired, Caller.EVICT);
        }
    }

    // activityPrint() can re-enter the pool and remove or replace this mapping. Retry the lookup
    // in that case, without paying for a second hash lookup when no admission or removal occurred.
    private ActivityPrint activityIfCurrent(final K key, final E element) {
        final int size = pool.size();
        final long admissions = putCount.get();
        final ActivityPrint activity = Objects.requireNonNull(element.activityPrint());
        assertNotClosed();
        return (size != pool.size() || admissions != putCount.get()) && pool.get(key) != element ? null : activity;
    }

    /**
     * Returns {@code true} if this pool contains a mapping for the specified key.
     * This method uses the key's equals method for comparison.
     *
     * <p>An expired mapping counts as present until it is evicted (by the scheduled sweep,
     * {@link #evict()}, or a {@code get}/{@code peek} that detects the expiry), so this method
     * may answer {@code true} while the following {@code get(key)} returns {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (pool.containsKey("database1")) {
     *     DBConnection conn = pool.get("database1");   // may still be null if the mapping had expired
     *     // use connection
     * } else {
     *     // create and add new connection
     * }
     * }</pre>
     *
     * @param key the key whose presence in this pool is to be tested; a {@code null} key matches no
     *        mapping ({@code false} is returned)
     * @return {@code true} if this pool contains a mapping for the specified key
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public boolean containsKey(final K key) throws IllegalStateException {
        assertNotClosed();

        lock.lock();

        try {
            assertNotClosed();
            return pool.containsKey(key);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns a snapshot of the keys contained in this pool.
     * The returned set is a copy and will not reflect subsequent changes to the pool. Keys of
     * expired mappings that have not yet been evicted are included. The set iterates in insertion
     * order, oldest mapping first.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> databases = pool.keySet();
     * System.out.println("Pooled databases: " + databases);
     * for (String db : databases) {
     *     System.out.println("Database: " + db);
     * }
     * }</pre>
     *
     * @return a set containing all keys currently in the pool
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public Set<K> keySet() throws IllegalStateException {
        assertNotClosed();

        final List<K> keys;
        lock.lock();
        try {
            assertNotClosed();
            // Copy without hashing under the lock; building the set calls the keys' hashCode/equals,
            // which are user code and must not run while the pool lock blocks every other operation.
            keys = new ArrayList<>(pool.keySet());
        } finally {
            lock.unlock();
        }

        return N.newLinkedHashSet(keys);
    }

    /**
     * Returns a snapshot of the elements contained in this pool.
     * The returned collection is a copy and will not reflect subsequent changes to the pool. Values
     * of expired mappings that have not yet been evicted are included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<DBConnection> connections = pool.values();
     * System.out.println("Total pooled connections: " + connections.size());
     * for (DBConnection conn : connections) {
     *     System.out.println("Connection status: " + conn.isActive());
     * }
     * }</pre>
     *
     * @return a collection containing all elements currently in the pool
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public Collection<E> values() throws IllegalStateException {
        assertNotClosed();

        lock.lock();

        try {
            assertNotClosed();
            return new ArrayList<>(pool.values());
        } finally {
            lock.unlock();
        }
    }

    /**
     * Removes all mappings from this pool.
     * All removed entries are destroyed with the REMOVE_REPLACE_CLEAR reason.
     * Pool state and accounting are cleared atomically; user destruction callbacks run after the
     * lock is released.
     *
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public void clear() throws IllegalStateException {
        clearPool(pool::values, memoryCharges);
    }

    /**
     * Closes this pool and releases all resources.
     * Cancels the eviction task if scheduled and destroys all pooled entries.
     * See {@link Pool#close()} for the completion and reentrancy guarantees.
     * Removal and accounting complete under lock before destruction callbacks run.
     */
    @Override
    public void close() {
        closePool(pool::values, memoryCharges);
    }

    /**
     * Removes a portion of mappings from the pool based on the configured balance factor.
     * Entries are selected for removal according to the eviction policy.
     * The victim count, selection, detachment, accounting, and waiter signaling are atomic with
     * respect to other pool operations. User destruction callbacks run after the lock is released.
     *
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public void evict() throws IllegalStateException {
        assertNotClosed();

        final List<E> removingObjects;
        lock.lock();
        try {
            assertNotClosed();
            // Count and detach in one critical section. Computing the count and then calling
            // vacate(int) after an unlock allowed an intervening mutation to make the count stale.
            removingObjects = prepareVacateUnderLock(numberToAutoBalance());
        } finally {
            lock.unlock();
        }

        invokeDestroyCallbacks(removingObjects, Caller.VACATE);
    }

    /**
     * Returns the current number of key-value mappings in the pool.
     * Expired mappings that have not yet been evicted are counted.
     *
     * @return the number of mappings currently in the pool
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public int size() throws IllegalStateException {
        assertNotClosed();

        lock.lock();
        try {
            assertNotClosed();
            return pool.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the hash code value for this pool. Key and value references are copied under the pool
     * lock without hashing; {@link java.util.Map#hashCode()} semantics (order-independent sum of
     * entry hash codes) are then applied after the lock is released. That keeps arbitrary
     * {@code key.hashCode()}/{@code value.hashCode()} implementations off the critical section.
     *
     * @return a hash code value for this pool
     */
    @Override
    public int hashCode() {
        final Snapshot entries = snapshotEntries();
        int h = 0;
        for (int i = 0; i < entries.keys.length; i++) {
            h += Objects.hashCode(entries.keys[i]) ^ Objects.hashCode(entries.values[i]);
        }
        return h;
    }

    /**
     * Compares this pool to the specified object for equality.
     * Two pools are equal if they contain the same key-value mappings.
     *
     * @param obj the object to compare with
     * @return {@code true} if the pools are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        // Snapshot each pool independently to avoid lock-order inversion in concurrent comparisons.
        return this == obj || obj instanceof GenericKeyedObjectPool<?, ?> other && snapshotEntries().asMap().equals(other.snapshotEntries().asMap());
    }

    private record Snapshot(Object[] keys, Object[] values) {
        Map<Object, Object> asMap() {
            final Map<Object, Object> copy = N.newHashMap(keys.length);
            for (int i = 0; i < keys.length; i++) {
                copy.put(keys[i], values[i]);
            }
            return copy;
        }
    }

    private Snapshot snapshotEntries() {
        lock.lock();
        try {
            // LinkedHashMap views have identical encounter order under this lock. Separate arrays
            // avoid allocating one entry per mapping and defer all user hash/equals calls until unlock.
            return new Snapshot(pool.keySet().toArray(), pool.values().toArray());
        } finally {
            lock.unlock();
        }
    }

    private boolean containsSameInstance(final E value) {
        // A reentrant admission may retain this candidate under a different key.
        // Compare identities without key/equality callbacks, then release before destruction.
        lock.lock();

        try {
            for (final E retained : pool.values()) {
                if (retained == value) {
                    return true;
                }
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns a string representation of this pool that summarizes its configuration
     * (capacity, eviction delay, eviction policy, auto-balance, balance factor, memory limit,
     * configured memory measure) and current total data size. The actual pooled entries are
     * <em>not</em> included in the output.
     *
     * @return a string representation of this pool's configuration and total data size
     */
    @Override
    public String toString() {
        return "{pool=GenericKeyedObjectPool, capacity=" + capacity + ", evictDelayInMillis=" + evictDelayInMillis + ", evictionPolicy=" + evictionPolicy
                + ", autoBalance=" + autoBalance + ", balanceFactor=" + balanceFactor + ", maxMemorySize=" + maxMemorySize + ", memoryMeasure=" + memoryMeasure
                + ", totalDataSize=" + totalDataSize.get() + "}";
    }

    /**
     * Removes (vacates) the specified number of entries from the pool based on the eviction policy.
     * This is the sized counterpart to the public no-arg {@link #evict()} (which removes a
     * balance-factor fraction); it removes up to {@code numberToEvict} entries (none for a nonpositive count), choosing
     * victims via the configured {@link EvictionPolicy}. Destroyed entries use {@link Caller#VACATE}.
     * Victims are detached atomically under the pool lock, but user destruction callbacks run
     * after the lock is released. This sized operation is available to subclasses; public
     * {@link #evict()} performs its balance-factor count and detachment in one critical section.
     *
     * @param numberToEvict the number of entries to remove
     * @throws IllegalStateException if this pool is closed
     */
    protected void vacate(final int numberToEvict) throws IllegalStateException {
        List<E> removingObjects = null;

        lock.lock();
        try {
            assertNotClosed();
            removingObjects = prepareVacateUnderLock(numberToEvict);
        } finally {
            lock.unlock();
        }

        invokeDestroyCallbacks(removingObjects, Caller.VACATE);
    }

    /** Detaches and accounts vacate victims, and signals capacity waiters. The caller must hold {@link #lock}. */
    private List<E> prepareVacateUnderLock(final int numberToEvict) {
        final List<E> removingObjects = detachAndAccountVacateUnderLock(numberToEvict, null);

        if (N.notEmpty(removingObjects)) {
            notFull.signalAll();
        }

        return removingObjects;
    }

    /**
     * Selects, detaches, and accounts vacate victims without re-hashing pooled keys (so mutated key
     * {@code hashCode}/{@code equals} implementations cannot collapse victims or leave stale entries
     * in {@link #pool}). The caller must hold {@link #lock}.
     */
    private List<E> detachAndAccountVacateUnderLock(final int numberToEvict, final K retainedKey) {
        final int size = pool.size();

        if (numberToEvict <= 0 || size == 0) {
            return null;
        }

        if (numberToEvict >= size && retainedKey == null) {
            final List<E> removingObjects = new ArrayList<>(pool.values());
            pool.clear();
            evictionCount.addAndGet(removingObjects.size());
            memoryCharges.clear();
            totalDataSize.set(0);
            return removingObjects;
        }

        final long admissions = putCount.get();
        if (evictionPolicy == EvictionPolicy.FIFO || (retainedKey != null && numberToEvict >= size - 1)) {
            if (retainedKey != null) {
                // Select all victim keys before mutating the pool so an exception from retainedKey.equals(...)
                // after an earlier match never leaves already-detached entries uncharged or undestroyed.
                final IdentityHashMap<K, Boolean> victimKeys = new IdentityHashMap<>(Math.min(numberToEvict, size));
                int selected = 0;

                for (final Map.Entry<K, E> entry : pool.entrySet()) {
                    if (selected >= numberToEvict) {
                        break;
                    }
                    final K key = entry.getKey();
                    if (retainedKey == key || retainedKey.equals(key)) {
                        continue;
                    }
                    victimKeys.put(key, Boolean.TRUE);
                    selected++;
                }

                checkEvictionSelection(size, pool.size(), admissions);
                return victimKeys.isEmpty() ? null : detachSelectedKeys(victimKeys);
            }

            // Removing in insertion order via Iterator.remove() avoids re-hashing pooled keys.
            final List<E> removingObjects = new ArrayList<>(Math.min(numberToEvict, size));
            IdentityHashMap<K, Boolean> removedKeys = null;
            final Iterator<Map.Entry<K, E>> it = pool.entrySet().iterator();

            while (it.hasNext() && removingObjects.size() < numberToEvict) {
                final Map.Entry<K, E> entry = it.next();
                final K key = entry.getKey();
                final E value = entry.getValue();
                it.remove();
                evictionCount.incrementAndGet();
                if (memoryMeasure != null && value != null) {
                    if (removedKeys == null) {
                        removedKeys = new IdentityHashMap<>(Math.min(numberToEvict, size));
                    }
                    removedKeys.put(key, Boolean.TRUE);
                }
                removingObjects.add(value);
            }

            if (removedKeys != null) {
                removeMemoryChargesByKeyIdentity(removedKeys);
            }

            return removingObjects;
        }

        if (numberToEvict == 1) {
            Map.Entry<K, E> minEntry = null;
            for (final Map.Entry<K, E> entry : pool.entrySet()) {
                if (retainedKey != null && (retainedKey == entry.getKey() || retainedKey.equals(entry.getKey()))) {
                    continue;
                }
                if (minEntry == null || cmp.compare(entry, minEntry) < 0) {
                    minEntry = entry;
                }
            }
            checkEvictionSelection(size, pool.size(), admissions);
            if (minEntry == null) {
                return null;
            }
            final K victimKey = minEntry.getKey();
            final E victimValue = minEntry.getValue();
            removeEntryByIdentity(victimKey, victimValue);
            accountDestroyByKeyIdentity(victimKey, victimValue, Caller.VACATE);
            final List<E> single = new ArrayList<>(1);
            single.add(victimValue);
            return single;
        }

        final Comparator<Map.Entry<K, E>> reversedCmp = cmp.reversed();
        final Queue<Map.Entry<K, E>> heap = new PriorityQueue<>(numberToEvict, reversedCmp);

        for (final Map.Entry<K, E> entry : pool.entrySet()) {
            if (retainedKey != null && (retainedKey == entry.getKey() || retainedKey.equals(entry.getKey()))) {
                continue;
            }
            if (heap.size() < numberToEvict) {
                heap.offer(entry);
            } else if (cmp.compare(entry, heap.peek()) < 0) {
                heap.poll();
                heap.offer(entry);
            }
        }

        checkEvictionSelection(size, pool.size(), admissions);
        if (heap.isEmpty()) {
            return null;
        }

        final IdentityHashMap<K, Boolean> victimKeys = new IdentityHashMap<>(heap.size());
        for (final Map.Entry<K, E> entry : heap) {
            victimKeys.put(entry.getKey(), Boolean.TRUE);
        }

        return detachSelectedKeys(victimKeys);
    }

    // Selection and removal run under the same lock. Reuse the identity set for charge
    // removal, so neither pass rehashes mutable keys or needs a second map.
    private List<E> detachSelectedKeys(final IdentityHashMap<K, Boolean> victimKeys) {
        final List<E> removingObjects = new ArrayList<>(victimKeys.size());
        for (final Iterator<Map.Entry<K, E>> it = pool.entrySet().iterator(); it.hasNext() && removingObjects.size() < victimKeys.size();) {
            final Map.Entry<K, E> entry = it.next();
            if (victimKeys.replace(entry.getKey(), Boolean.TRUE, Boolean.FALSE)) {
                removingObjects.add(entry.getValue());
                it.remove();
            }
        }
        evictionCount.addAndGet(removingObjects.size());
        removeMemoryChargesByKeyIdentity(victimKeys);
        return removingObjects;
    }

    private void removeEntryByIdentity(final K targetKey, final E targetValue) {
        for (final Iterator<Map.Entry<K, E>> it = pool.entrySet().iterator(); it.hasNext();) {
            final Map.Entry<K, E> entry = it.next();
            if (entry.getKey() == targetKey && entry.getValue() == targetValue) {
                it.remove();
                return;
            }
        }
    }

    private int numberToAutoBalance() {
        if (pool.isEmpty()) {
            return 0;
        }

        return Math.max(1, (int) (pool.size() * balanceFactor));
    }

    /**
     * Scans the pool for expired entries and removes them.
     * This method is called periodically by the scheduled eviction task. Detachment and pool
     * accounting are completed under lock; user destruction callbacks run after unlock.
     * A runtime failure reading one activity print leaves that mapping in place. The scan
     * checks the remaining entries and propagates the first failure after cleanup.
     */
    protected void removeExpired() {
        List<E> removingObjects = null;
        IdentityHashMap<K, Boolean> expiredKeys = null;
        try {
            lock.lock();
            final int size = pool.size();
            final long admissions = putCount.get();
            try {
                if (isClosed) {
                    return;
                }

                RuntimeException firstFailure = null;
                for (final Map.Entry<K, E> entry : pool.entrySet()) {
                    final boolean expired;
                    try {
                        expired = entry.getValue().activityPrint().isExpired();
                    } catch (final RuntimeException failure) {
                        // Every sweep starts at the oldest mapping. A permanently broken callback
                        // would otherwise keep all newer mappings and their charges alive indefinitely.
                        if (firstFailure == null) {
                            firstFailure = failure;
                        }
                        if (pool.size() != size || putCount.get() != admissions) {
                            break;
                        }
                        continue;
                    }

                    if (expired) {
                        if (expiredKeys == null) {
                            expiredKeys = new IdentityHashMap<>();
                        }
                        expiredKeys.put(entry.getKey(), Boolean.TRUE);
                    }
                }

                if (firstFailure != null) {
                    throw firstFailure;
                }
            } finally {
                // Keep every mapping with its charge during user callbacks. A reentrant put
                // could otherwise replace an expired key and have its new charge removed here.
                // A failing callback alone still permits eviction of already inspected entries.
                try {
                    if (expiredKeys != null && pool.size() == size && putCount.get() == admissions) {
                        removingObjects = detachSelectedKeys(expiredKeys);
                        notFull.signalAll();
                    }
                } finally {
                    lock.unlock();
                }
            }
        } finally {
            invokeDestroyCallbacks(removingObjects, Caller.EVICT);
        }
    }

    /**
     * Destroys a single entry and updates statistics.
     * Updates memory tracking and eviction counts as appropriate, and handles exceptions gracefully.
     *
     * <p>This hook is <em>not</em> invoked by the pool's own lifecycle paths ({@code get}/{@code peek}
     * of an expired mapping, replacement in {@code put}, {@code removeExpired}, {@code evict}/
     * {@code vacate}, auto-balancing, {@code clear} and {@code close}): those account for detached
     * entries under the pool lock and invoke the {@link Poolable#destroy(Caller)} callbacks after the
     * lock is released. It is intended for subclass-initiated destruction of entries that are already
     * detached from the pool. Because it updates the memory accounting (a non-thread-safe charge map
     * and the total), callers must hold the pool lock or otherwise prevent concurrent pool operations.
     * Calling it for a key still mapped strips that mapping's admission charge. This legacy hook
     * invokes the callback under the caller's synchronization.</p>
     *
     * @param key the key part of the entry (used to look up and remove its retained admission charge if memoryMeasure is configured)
     * @param value the value of the entry to destroy
     * @param caller the reason for destruction (determines whether eviction count is incremented)
     */
    protected void destroy(final K key, final E value, final Caller caller) {
        accountDestroy(key, value, caller);
        invokeDestroyCallback(value, caller);
    }

    /** Updates pool-owned accounting without invoking the pooled object's destruction callback. */
    private void accountDestroy(final K key, final E value, final Caller caller) {
        if (value == null) {
            return;
        }

        if (caller == Caller.EVICT || caller == Caller.VACATE) {
            evictionCount.incrementAndGet();
        }

        removeMemoryCharge(key);
    }

    /** Updates pool-owned accounting for an entry key reference without rehashing mutable keys. */
    private void accountDestroyByKeyIdentity(final K key, final E value, final Caller caller) {
        if (value == null) {
            return;
        }

        if (caller == Caller.EVICT || caller == Caller.VACATE) {
            evictionCount.incrementAndGet();
        }

        if (memoryMeasure != null && !removeMemoryChargeByKeyIdentity(key, null)) {
            // A legacy pool can hold the charge under a distinct, equal key.
            removeMemoryCharge(key);
        }
    }

    // Measure before admission acquires the pool lock: callbacks can reenter or close the pool.
    private long measureMemory(final K key, final E value) {
        if (memoryMeasure == null) {
            return 0;
        }
        try {
            return memoryMeasure.sizeOf(key, value);
        } catch (final Exception e) {
            warnSafely("Error measuring memory size of entry", e);
            return -1;
        }
    }

    /**
     * Tells whether the memory admission rule is certain to reject a candidate with this measured size,
     * whatever balancing frees: a negative size (including a measure that threw) or a size above the
     * whole memory limit.
     */
    private boolean isNeverAdmissible(final long admissionMemorySize) {
        return memoryMeasure != null && (admissionMemorySize < 0 || (maxMemorySize > 0 && admissionMemorySize > maxMemorySize));
    }

    // A reentrant activity callback must see the full charge until the replacement commits.
    // Temporarily subtracting it allowed nested admissions to spend the same bytes twice.
    private long availableMemory(final long replacedCharge) {
        return (maxMemorySize > 0 ? maxMemorySize : Long.MAX_VALUE) - (totalDataSize.get() - replacedCharge);
    }

    private List<DestroyTask<E>> storeUnderLock(final K key, final E value, final boolean rePoolingSameInstance, final long charge,
            List<DestroyTask<E>> pendingDestroys) {
        if (rePoolingSameInstance) {
            pool.remove(key);
            removeMemoryCharge(key);
        }

        final E displacedValue = pool.put(key, value);
        if (displacedValue != null && displacedValue != value) {
            pendingDestroys = appendPendingDestroy(pendingDestroys, key, displacedValue, Caller.REMOVE_REPLACE_CLEAR);
        }

        if (memoryMeasure != null) {
            try {
                memoryCharges.put(key, charge);
            } catch (final RuntimeException | Error failure) {
                // Recording the charge hashes the key again. If that fails, detach the candidate
                // without another key callback so a failed put cannot leave an uncharged mapping.
                removeEntryByIdentity(key, value);
                throw failure;
            }
            totalDataSize.addAndGet(charge);
        }
        return pendingDestroys;
    }

    private long peekMemoryCharge(final K key) {
        if (memoryMeasure == null) {
            return 0;
        }
        Long charge = null;
        try {
            charge = memoryCharges.get(key);
        } catch (final RuntimeException ignored) {
            // Mutated key may throw from hashCode/equals; fall back to reference-identity scan below.
        }
        if (charge != null) {
            return charge;
        }
        for (final Map.Entry<K, Long> entry : memoryCharges.entrySet()) {
            if (entry.getKey() == key) {
                return entry.getValue();
            }
        }
        return 0;
    }

    private void removeMemoryCharge(final K key) {
        if (memoryMeasure == null) {
            return;
        }

        Long charge = null;
        try {
            charge = memoryCharges.remove(key);
        } catch (final RuntimeException ignored) {
            // A key can stop supporting hashCode or equals after it leaves the pool.
        } finally {
            if (charge != null) {
                totalDataSize.addAndGet(-charge);
            } else {
                // The lookup key may be equal to, but distinct from, the key we stored. The
                // two maps keep the same key references in insertion order. After detachment
                // the first mismatch identifies the missing entry without calling the key again.
                // Legacy destroy hooks can also run with the entry still present.
                final Iterator<K> liveKeys = memoryCharges.size() - 1 == pool.size() ? pool.keySet().iterator() : null;
                removeMemoryChargeByKeyIdentity(key, liveKeys);
            }
        }
    }

    private boolean removeMemoryChargeByKeyIdentity(final K key, final Iterator<K> liveKeys) {
        for (final Iterator<Map.Entry<K, Long>> it = memoryCharges.entrySet().iterator(); it.hasNext();) {
            final Map.Entry<K, Long> entry = it.next();
            if (liveKeys == null ? entry.getKey() == key : !liveKeys.hasNext() || entry.getKey() != liveKeys.next()) {
                final long charge = entry.getValue();
                it.remove();
                totalDataSize.addAndGet(-charge);
                return true;
            }
        }
        return false;
    }

    private void removeMemoryChargesByKeyIdentity(final IdentityHashMap<K, Boolean> keysToRemove) {
        if (memoryMeasure == null || N.isEmpty(keysToRemove)) {
            return;
        }
        // Match by key reference identity in a single scan without invoking hashCode/equals:
        // a mutated key could otherwise rehash into another live key's bucket and steal its charge.
        long removedTotal = 0;
        for (final Iterator<Map.Entry<K, Long>> it = memoryCharges.entrySet().iterator(); it.hasNext() && !keysToRemove.isEmpty();) {
            final Map.Entry<K, Long> entry = it.next();
            if (keysToRemove.remove(entry.getKey()) != null) {
                removedTotal += entry.getValue();
                it.remove();
            }
        }
        if (removedTotal != 0) {
            totalDataSize.addAndGet(-removedTotal);
        }
        // Fallback only for any key whose charge entry used a distinct equals-equal key instance.
        if (!keysToRemove.isEmpty()) {
            for (final K remainingKey : keysToRemove.keySet()) {
                try {
                    final Long charge = memoryCharges.remove(remainingKey);
                    if (charge != null) {
                        totalDataSize.addAndGet(-charge);
                    }
                } catch (final RuntimeException ignored) {
                    // Mutated key may throw from hashCode/equals; nothing more to remove if absent by identity.
                }
            }
        }
    }

    private void invokeDestroyCallbacks(final Collection<E> values, final Caller caller) {
        if (N.notEmpty(values)) {
            for (final E value : values) {
                invokeDestroyCallback(value, caller);
            }
        }
    }

    private List<DestroyTask<E>> appendPendingDestroy(List<DestroyTask<E>> pendingDestroys, final K key, final E value, final Caller caller) {
        accountDestroy(key, value, caller);

        if (value != null) {
            if (pendingDestroys == null) {
                pendingDestroys = new ArrayList<>();
            }

            pendingDestroys.add(new DestroyTask<>(value, caller));
        }

        return pendingDestroys;
    }

    private List<DestroyTask<E>> appendAutoBalanceVictimsUnderLock(List<DestroyTask<E>> pendingDestroys, final K retainedKey) {
        // Match the victim count from the former detach-first admission path without moving a
        // retained mapping or scanning the insertion order on every successful re-pool.
        final int eligibleSize = pool.size() - (retainedKey == null ? 0 : 1);
        final int numberToEvict = eligibleSize == 0 ? 0 : Math.max(1, (int) (eligibleSize * balanceFactor));
        final List<E> victims = detachAndAccountVacateUnderLock(numberToEvict, retainedKey);
        if (N.notEmpty(victims)) {
            if (pendingDestroys == null) {
                pendingDestroys = new ArrayList<>(victims.size());
            }
            for (final E victim : victims) {
                if (victim != null) {
                    pendingDestroys.add(new DestroyTask<>(victim, Caller.VACATE));
                }
            }
            notFull.signalAll();
        }
        return pendingDestroys;
    }

    private void invokeDestroyCallbacks(final List<DestroyTask<E>> pendingDestroys) {
        if (N.notEmpty(pendingDestroys)) {
            for (final DestroyTask<E> task : pendingDestroys) {
                invokeDestroyCallback(task.value, task.caller);
            }
        }
    }

    /**
     * Destroys all entries in the provided map by calling
     * {@link #destroy(Object, Poolable, Caller)} on each of them.
     *
     * <p>Like {@code destroy}, this hook is not invoked by the pool's own eviction, clear or close
     * paths; it is intended for subclass-initiated destruction of entries already detached from the
     * pool. Callers must hold the pool lock or otherwise prevent concurrent pool operations because it
     * updates shared memory accounting.</p>
     *
     * @param map the map of entries to destroy
     * @param caller the reason for destruction
     */
    protected void destroyAll(final Map<K, E> map, final Caller caller) {
        if (N.notEmpty(map)) {
            for (final Map.Entry<K, E> entry : map.entrySet()) {
                destroy(entry.getKey(), entry.getValue(), caller);
            }
        }
    }

    /**
     * Serializes this pool to an ObjectOutputStream.
     * The pool is locked during serialization to ensure consistency. Every pooled key and value and
     * the configured memory measure are written with the pool, so each must be {@code Serializable};
     * otherwise a {@link java.io.NotSerializableException} is thrown.
     *
     * @param os the output stream
     * @throws IOException if {@code os.defaultWriteObject()} cannot write the pool state, including a nonserializable key or value or
     *         memory measure
     */
    @Serial
    private void writeObject(final ObjectOutputStream os) throws IOException {
        lock.lock();

        try {
            os.defaultWriteObject();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Rebuilds memory accounting and the comparator after the base class has restored
     * the lock, then defers eviction and hook registration until object graph validation.
     *
     * @param is the input stream
     * @throws IOException if reading the serialized pool data fails or the stream contains invalid pool state
     * @throws ClassNotFoundException if the class of a serialized object cannot be found
     */
    @Serial
    private void readObject(final ObjectInputStream is) throws IOException, ClassNotFoundException {
        is.defaultReadObject();

        restoreMemoryAccounting();

        cmp = createComparator();
        // A superclass readObject() runs before a serializable subclass restores its fields.
        // Scheduling here can therefore invoke an overridden removeExpired() on a partially
        // deserialized subclass. Validation defers all external publication until the graph is
        // complete while still restoring the lifecycle before readObject() returns to the caller.
        is.registerValidation(() -> startLifecycle(this::removeExpired), 0);
    }

    /**
     * Validates the deserialized pool and rebuilds its memory usage from the serialized admission charges.
     *
     * @throws InvalidObjectException if a setting or counter is invalid (see
     *         {@link AbstractPool#validateDeserializedBaseState(boolean)}), the pool map is {@code null} or holds more
     *         entries than {@code capacity}, a closed pool still contains entries or admission charges, a key or value is {@code null},
     *         a nonempty measured pool has no serialized admission charges, an unmeasured pool has charges, a charge is {@code null}
     *         or negative or the total overflows a long or exceeds {@code maxMemorySize}, or the charge keys differ from the keys of a measured pool
     */
    private void restoreMemoryAccounting() throws InvalidObjectException {
        validateDeserializedBaseState(memoryMeasure != null);

        if (pool == null || pool.size() > capacity) {
            throw new InvalidObjectException("Invalid serialized pool state");
        }
        if (isClosed && (!pool.isEmpty() || (memoryCharges != null && !memoryCharges.isEmpty()))) {
            throw new InvalidObjectException("Closed serialized pool must be empty");
        }
        for (final Map.Entry<K, E> entry : pool.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new InvalidObjectException("Serialized pool contains null key or value");
            }
        }

        if (memoryCharges == null) {
            if (memoryMeasure != null && !pool.isEmpty()) {
                throw new InvalidObjectException("Serialized measured pool has no admission charges; recreate the pool");
            }
            memoryCharges = new LinkedHashMap<>();
        } else if (memoryMeasure == null && !memoryCharges.isEmpty()) {
            throw new InvalidObjectException("Unmeasured pool contains serialized admission charges");
        }
        if (memoryMeasure != null && !memoryCharges.keySet().equals(pool.keySet())) {
            throw new InvalidObjectException("Serialized admission charges do not match pool keys");
        }
        long total = 0;
        for (final Long boxedCharge : memoryCharges.values()) {
            if (boxedCharge == null) {
                throw new InvalidObjectException("Null serialized admission charge");
            }
            final long charge = boxedCharge;
            if (charge < 0 || charge > Long.MAX_VALUE - total) {
                throw new InvalidObjectException("Invalid serialized admission charge: " + charge);
            }
            total += charge;
        }
        if (maxMemorySize > 0 && total > maxMemorySize) {
            throw new InvalidObjectException("Serialized admission charges exceed maxMemorySize: " + total + " > " + maxMemorySize);
        }
        if (memoryMeasure != null) {
            // Rebuild in pool order under the pool's own key instances (see memoryCharges): a stream written before
            // charges were insertion-ordered, or after a rejected same-instance re-put, may hold them in another order
            // or under an equal but distinct key instance, which the identity-based removals would then scan past.
            final Map<K, Long> ordered = N.newLinkedHashMap(pool.size());
            for (final K key : pool.keySet()) {
                ordered.put(key, memoryCharges.get(key));
            }
            memoryCharges = ordered;
        } else if (!(memoryCharges instanceof LinkedHashMap)) {
            memoryCharges = new LinkedHashMap<>();
        }
        // Superclass counters are serialized before this class locks its mapping snapshot.
        totalDataSize.set(total);
    }
}
