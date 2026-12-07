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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.pool.Poolable.Caller;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.cs;

/**
 * A generic implementation of ObjectPool that stores poolable objects in a LIFO (Last-In-First-Out) structure.
 * This implementation uses an ArrayDeque internally for efficient add/remove operations at the head.
 * Deserialization of a nonempty measured pool requires its stored admission charges; older
 * serialized forms without those charges must be recreated.
 *
 * <p><b>Serialization:</b> a pool is serializable only if every pooled element and the configured
 * {@link ObjectPool.MemoryMeasure} (a non-transient field) are {@link java.io.Serializable};
 * otherwise {@code writeObject} fails with {@link java.io.NotSerializableException}. A lambda
 * measure must be declared with an intersection cast, e.g.
 * {@code (ObjectPool.MemoryMeasure<E> & Serializable) e -> e.size()}.</p>
 *
 * <p>Features:
 * <ul>
 *   <li>Thread-safe operations using ReentrantLock</li>
 *   <li>Automatic eviction of expired objects by a periodic task when {@code evictDelayInMillis} is positive
 *       (independent of the eviction policy, which only orders balancing victims)</li>
 *   <li>Memory-based capacity constraints when configured with MemoryMeasure</li>
 *   <li>Auto-balancing to maintain optimal pool size</li>
 *   <li>Comprehensive statistics tracking</li>
 * </ul>
 *
 * <p>The pool can be configured with different eviction policies:
 * <ul>
 *   <li>LAST_ACCESS_TIME - Evicts least recently accessed objects</li>
 *   <li>ACCESS_COUNT - Evicts least frequently accessed objects</li>
 *   <li>EXPIRATION_TIME - Evicts objects closest to expiration</li>
 *   <li>CREATED_TIME - Evicts the oldest-created objects first</li>
 *   <li>FIFO - Evicts in insertion order (oldest-added first)</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a pool with capacity 50, 5-minute eviction delay
 * ObjectPool<MyResource> pool = PoolFactory.createObjectPool(
 *     50, 300000, EvictionPolicy.LAST_ACCESS_TIME
 * );
 *
 * // Add resources
 * pool.add(new MyResource());
 *
 * // Poll and use resources (poll() returns null when the pool is empty; add(null) throws)
 * MyResource resource = pool.poll();
 * if (resource != null) {
 *     try {
 *         // use resource
 *     } finally {
 *         pool.add(resource, true);   // return it, or destroy it if rejected
 *     }
 * }
 * }</pre>
 *
 * @param <E> the type of elements in this pool, must implement Poolable
 * @see ObjectPool
 * @see AbstractPool
 * @see PoolFactory
 */
public class GenericObjectPool<E extends Poolable> extends AbstractPool implements ObjectPool<E> {

    @Serial
    private static final long serialVersionUID = -5055744987721643286L;

    /**
     * Optional memory measure for tracking memory usage of pooled objects.
     */
    private final ObjectPool.MemoryMeasure<E> memoryMeasure;

    /** Each admission has its own charge, including repeated admissions of the same instance.
     * Charges follow deque order: polling removes the first and FIFO eviction removes the last. */
    private IdentityHashMap<E, Deque<Long>> memoryCharges = new IdentityHashMap<>(4);

    /**
     * Internal storage for pooled objects using LIFO ordering.
     */
    final Deque<E> pool;

    /**
     * Comparator used to determine eviction order based on the configured eviction policy.
     */
    transient Comparator<E> cmp;

    /**
     * Future representing the scheduled eviction task, {@code null} if eviction is disabled.
     */
    volatile transient ScheduledFuture<?> scheduleFuture;

    /**
     * Constructs a new GenericObjectPool with basic configuration.
     * Uses default auto-balancing and balance factor settings.
     *
     * @param capacity the maximum number of objects the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting objects to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy)
            throws IllegalArgumentException, IllegalStateException {
        this(capacity, evictDelayInMillis, evictionPolicy, 0, null);
    }

    /**
     * Constructs a new GenericObjectPool with memory-based constraints.
     * Uses default auto-balancing and balance factor settings.
     *
     * @param capacity the maximum number of objects the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting objects to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @param maxMemorySize the maximum total memory in bytes, or 0 for no limit (must be non-negative)
     * @param memoryMeasure the function to calculate object memory size; required when {@code maxMemorySize > 0}
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative;
     *         {@code maxMemorySize} is negative, or positive with a null {@code memoryMeasure}
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy, final long maxMemorySize,
            final ObjectPool.MemoryMeasure<E> memoryMeasure) throws IllegalArgumentException, IllegalStateException {
        this(capacity, evictDelayInMillis, evictionPolicy, true, DEFAULT_BALANCE_FACTOR, maxMemorySize, memoryMeasure);
    }

    /**
     * Constructs a new GenericObjectPool with auto-balancing configuration.
     * Does not use memory-based constraints.
     *
     * @param capacity the maximum number of objects the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting objects to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @param autoBalance whether to automatically remove objects when the pool is full
     * @param balanceFactor the proportion of objects to remove during balancing, typically 0.1 to 0.5 (must be finite and in [0, 1]; 0 selects the default 0.2)
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative;
     *         {@code balanceFactor} is non-finite or outside [0, 1]
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy, final boolean autoBalance,
            final float balanceFactor) throws IllegalArgumentException, IllegalStateException {
        this(capacity, evictDelayInMillis, evictionPolicy, autoBalance, balanceFactor, 0, null);
    }

    /**
     * Constructs a new GenericObjectPool with full configuration options.
     *
     * @param capacity the maximum number of objects the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy to use for selecting objects to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @param autoBalance whether to automatically remove objects when the pool is full
     * @param balanceFactor the proportion of objects to remove during balancing, typically 0.1 to 0.5 (must be finite and in [0, 1]; 0 selects the default 0.2)
     * @param maxMemorySize the maximum total memory in bytes, or 0 for no limit (must be non-negative)
     * @param memoryMeasure the function to calculate object memory size; required when {@code maxMemorySize > 0}
     * @throws IllegalArgumentException if {@code capacity} or {@code evictDelayInMillis} is negative;
     *         {@code balanceFactor} is non-finite or outside [0, 1];
     *         {@code maxMemorySize} is negative, or positive with a null {@code memoryMeasure}
     * @throws IllegalStateException if JVM shutdown has begun when the pool registers its shutdown hook
     * @throws SecurityException if a security manager denies registering the pool's shutdown hook
     */
    protected GenericObjectPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy, final boolean autoBalance,
            final float balanceFactor, final long maxMemorySize, final ObjectPool.MemoryMeasure<E> memoryMeasure)
            throws IllegalArgumentException, IllegalStateException {
        super(capacity, evictDelayInMillis, evictionPolicy, autoBalance, balanceFactor, maxMemorySize);

        if (maxMemorySize > 0 && memoryMeasure == null) {
            throw new IllegalArgumentException("A memory measure is required when maxMemorySize is positive: " + maxMemorySize);
        }

        this.memoryMeasure = memoryMeasure;
        pool = new ArrayDeque<>(Math.max(1, Math.min(capacity, 1000)));

        cmp = createComparator();

        // Synchronize lifecycle startup on 'this' to match close() and prevent interleaving
        // between eviction scheduling and shutdown-hook registration.
        synchronized (this) {
            scheduleEvictionTask();

            // Register shutdown hook AFTER all subclass state is fully initialized so a JVM shutdown
            // racing the constructor cannot invoke close() against a null pool/cmp.
            registerShutdownHookOrCancelEviction();
        }
    }

    /**
     * Registers the shutdown hook, cancelling the already-scheduled eviction task if registration fails.
     * A failure here aborts construction or deserialization, so no caller ever gets a reference that could
     * {@link #close()} the pool, and the task would otherwise keep running on the shared executor forever.
     *
     * @throws IllegalStateException if JVM shutdown has begun
     * @throws SecurityException if a security manager denies registering the shutdown hook
     */
    private void registerShutdownHookOrCancelEviction() {
        try {
            registerShutdownHook();
        } catch (RuntimeException | Error e) {
            if (scheduleFuture != null) {
                scheduleFuture.cancel(false);
            }

            throw e;
        }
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

    private Comparator<E> createComparator() {
        switch (evictionPolicy) {
            // =============================================== For Priority Queue
            case LAST_ACCESS_TIME:
                return Comparator.comparingLong(o -> o.activityPrint().getLastAccessTime());

            case ACCESS_COUNT:
                return Comparator.comparingLong(o -> o.activityPrint().getAccessCount());

            case EXPIRATION_TIME:
                return Comparator.comparingLong(o -> o.activityPrint().getExpirationTime());

            case CREATED_TIME:
                return Comparator.comparingLong(o -> o.activityPrint().getCreatedTime());

            case FIFO:
                return Comparator.comparingLong(o -> o.activityPrint().getCreatedTime());

            default:
                // Defensive guard: unreachable today since the switch exhaustively covers every
                // EvictionPolicy constant. It exists so that adding a new constant without updating
                // this switch fails loudly at runtime with a clear, specific message.
                throw new IllegalStateException(
                        "No eviction comparator defined for EvictionPolicy." + evictionPolicy.name() + " (createComparator must be updated for new policies)");
        }
    }

    private void scheduleEvictionTask() {
        if (evictDelayInMillis <= 0 || isClosed) {
            return;
        }

        final Runnable evictTask = () -> {
            // Periodically remove expired objects from the pool
            try {
                removeExpired();
            } catch (final Throwable e) { // NOSONAR - an unchecked nonfatal failure must not cancel all future eviction runs
                rethrowIfFatal(e);

                if (logger.isWarnEnabled()) {
                    logger.warn("Error removing expired pooled objects", e);
                }
            }
        };

        scheduleFuture = scheduledExecutor.scheduleWithFixedDelay(evictTask, evictDelayInMillis, evictDelayInMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Adds an object to the pool.
     * The object is added to the head of the internal deque for LIFO ordering.
     *
     * <p>The add operation returns {@code false} (does not insert) when:</p>
     * <ul>
     *   <li>The object has already expired</li>
     *   <li>The pool is at capacity and either auto-balancing is disabled, or balancing did not free a slot</li>
     *   <li>The object would exceed memory constraints (when memory measure is configured) and balancing did not free enough memory</li>
     *   <li>The memory measure returns a negative size or throws an exception</li>
     * </ul>
     *
     * <p>When auto-balancing removes victims, their pool state and accounting are updated under
     * the pool lock. Their destruction callbacks run only after the lock is released; on a
     * successful add, the newly added object is already visible to a reentrant callback.
     * A candidate that the memory rule must reject whatever balancing frees (its measure is negative or
     * failed, or it is larger than {@code maxMemorySize} on its own) is rejected without balancing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyPoolable obj = new MyPoolable();
     * if (pool.add(obj)) {
     *     System.out.println("Object added successfully");
     * } else {
     *     System.out.println("Failed to add - pool full or object expired");
     *     obj.destroy(Caller.PUT_ADD_FAILURE);
     * }
     * }</pre>
     *
     * @param element the object to add, must not be {@code null}
     * @return {@code true} if the object was successfully added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element is null.
     */
    @Override
    public boolean add(final E element) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(element, cs.element);

        if (element.activityPrint().isExpired()) {
            return false;
        }

        final long admissionMemorySize = measureMemory(element);

        List<E> pendingVacated = null;

        lock.lock();

        try {
            // Re-check inside the lock: a concurrent close() could have set isClosed between
            // the prior unlocked check and our lock acquisition, leaking this element.
            assertNotClosed();

            // Re-check expiry before auto-balancing so an element that expired during measurement
            // or lock contention does not evict and destroy live pooled objects.
            if (element.activityPrint().isExpired()) {
                return false;
            }

            if (pool.size() >= capacity) {
                if (autoBalance) {
                    if (isNeverAdmissible(admissionMemorySize)) {
                        // The memory rule below rejects this candidate anyway; do not destroy live objects for it.
                        return false;
                    }

                    pendingVacated = appendPendingDestroy(pendingVacated, detachForVacateUnderLock(numberToAutoBalance()), Caller.VACATE);

                    if (pool.size() >= capacity) {
                        return false;
                    }
                } else {
                    return false;
                }
            }

            if (memoryMeasure != null) {
                final long elementMemorySize = admissionMemorySize;

                if (elementMemorySize < 0) {
                    logger.warn("Memory measure returned negative size for element: " + elementMemorySize);
                    return false;
                }

                if (elementMemorySize > (maxMemorySize > 0 ? maxMemorySize : Long.MAX_VALUE) - totalDataSize.get()) {
                    if (autoBalance) {
                        if (isNeverAdmissible(elementMemorySize)) {
                            // Larger than the whole memory limit: no amount of balancing can admit it.
                            return false;
                        }

                        pendingVacated = appendPendingDestroy(pendingVacated, detachForVacateUnderLock(numberToAutoBalance()), Caller.VACATE);

                        if (elementMemorySize > (maxMemorySize > 0 ? maxMemorySize : Long.MAX_VALUE) - totalDataSize.get()) {
                            // ignore.
                            return false;
                        }
                    } else {
                        // ignore.
                        return false;
                    }
                }

                // Re-check expiry inside the lock: time spent measuring, acquiring the lock or selecting victims may have
                // expired the element; pushing it would corrupt hit/miss accounting and expose
                // a doomed object to the next poller (mirrors the timed add variant).
                if (element.activityPrint().isExpired()) {
                    return false;
                }

                pool.push(element);

                recordMemoryCharge(element, elementMemorySize);
            } else {
                // Re-check expiry inside the lock after any balancing work, mirroring the timed add variant.
                if (element.activityPrint().isExpired()) {
                    return false;
                }

                pool.push(element);
            }

            putCount.incrementAndGet();

            notEmpty.signal();

            return true;
        } finally {
            lock.unlock();
            invokeDestroyCallbacks(pendingVacated, Caller.VACATE);
        }
    }

    /**
     * Adds an object to the pool with optional automatic destruction on failure.
     * See {@link ObjectPool#add(Poolable, boolean)} for cleanup ownership and concurrency rules.
     *
     * @param element the object to add, must not be {@code null}
     * @param autoDestroyOnFailedToAdd if {@code true}, destroys a rejected non-null element unless
     *        that same instance remains pooled at the cleanup check
     * @return {@code true} if the object was successfully added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element is null.
     */
    @Override
    public boolean add(final E element, final boolean autoDestroyOnFailedToAdd) throws IllegalStateException, IllegalArgumentException {
        boolean success = false;
        Throwable primary = null;

        try {
            success = add(element);
            return success;
        } catch (final Throwable t) {
            primary = t;
            throw t;
        } finally {
            cleanupFailedAdd(element, autoDestroyOnFailedToAdd, success, primary);
        }
    }

    /**
     * Attempts to add an object to the pool within the specified timeout period.
     * This method blocks until space becomes available, the timeout expires, or the thread is interrupted.
     *
     * <p>When auto-balancing is enabled (the default for every {@link PoolFactory} overload without an
     * explicit {@code autoBalance} flag), a full pool is first <em>balanced</em> under the lock - a
     * balance-factor share of the existing elements is detached and destroyed with
     * {@link Caller#VACATE} - and the element is inserted without waiting. Waiting for space occurs
     * only when auto-balancing is disabled (or the capacity is {@code 0}). Auto-balance victims are
     * detached and accounted while locked, but their destruction callbacks are deferred until this
     * invocation releases the pool lock. A candidate that the memory rule must reject whatever balancing
     * frees (its measure is negative or failed, or it is larger than {@code maxMemorySize} on its own) is
     * rejected without balancing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyPoolable obj = new MyPoolable();
     * // Wait up to 5 seconds to add the object
     * if (pool.add(obj, 5, TimeUnit.SECONDS)) {
     *     System.out.println("Object added successfully");
     * } else {
     *     System.out.println("Failed to add - pool full or timeout");
     *     obj.destroy(Caller.PUT_ADD_FAILURE);
     * }
     * }</pre>
     *
     * @param element the object to add, must not be {@code null}
     * @param timeout the maximum time to wait
     * @param unit the time unit of the timeout argument, must not be {@code null}
     * @return {@code true} if successful; {@code false} if the timeout elapsed before space was
     *         available, the element was already (or became) expired, the memory measure rejected the element (returned
     *         a negative size, threw, or the element would exceed {@code maxMemorySize} and
     *         balancing did not free enough memory)
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element or unit is null.
     * @throws InterruptedException if interrupted while waiting
     */
    @Override
    public boolean add(final E element, final long timeout, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException, InterruptedException {
        assertNotClosed();

        N.checkArgNotNull(element, cs.element);

        N.checkArgNotNull(unit, cs.unit);

        if (element.activityPrint().isExpired()) {
            return false;
        }

        final long admissionMemorySize = measureMemory(element);

        long nanos = Math.max(0, unit.toNanos(timeout));

        List<E> pendingVacated = null;

        final long lockStart = System.nanoTime();
        if (!lock.tryLock(nanos, TimeUnit.NANOSECONDS)) {
            assertNotClosed();
            return false;
        }
        // Initial lock contention consumes the same waiting budget as the condition wait.
        nanos = subtractElapsedNanos(nanos, lockStart);

        try {
            // Re-check closed-state inside the lock; a concurrent close() between an unlocked
            // check and lock acquisition would otherwise leak this element.
            assertNotClosed();

            // Re-check expiry before auto-balancing so an element that expired during measurement
            // or lock contention does not evict and destroy live pooled objects.
            if (element.activityPrint().isExpired()) {
                return false;
            }

            if ((pool.size() >= capacity) && autoBalance) {
                if (!pool.isEmpty() && isNeverAdmissible(admissionMemorySize)) {
                    // The memory rule below rejects this candidate anyway; do not destroy live objects for it.
                    return false;
                }

                pendingVacated = appendPendingDestroy(pendingVacated, detachForVacateUnderLock(numberToAutoBalance()), Caller.VACATE);
            }

            while (true) {
                // Re-check inside the loop: a concurrent close() that ran while this thread was
                // parked on notFull.awaitNanos() (now signaled by removeAll()) emptied the pool;
                // without this check the awakened thread would happily push the element into the
                // newly-closed pool, leaking it (its destroy() never fires on close()).
                assertNotClosed();

                if (pool.size() < capacity) {
                    // Re-check expiry: the element may have expired during the awaitNanos wait
                    // below. Pushing an expired element corrupts hit/miss accounting and exposes
                    // a doomed object to the next poller.
                    if (element.activityPrint().isExpired()) {
                        return false;
                    }

                    if (memoryMeasure != null) {
                        final long elementMemorySize = admissionMemorySize;

                        if (elementMemorySize < 0) {
                            logger.warn("Memory measure returned negative size for element: " + elementMemorySize);
                            return false;
                        }

                        if (elementMemorySize > (maxMemorySize > 0 ? maxMemorySize : Long.MAX_VALUE) - totalDataSize.get()) {
                            if (autoBalance) {
                                if (isNeverAdmissible(elementMemorySize)) {
                                    // Larger than the whole memory limit: no amount of balancing can admit it.
                                    return false;
                                }

                                pendingVacated = appendPendingDestroy(pendingVacated, detachForVacateUnderLock(numberToAutoBalance()), Caller.VACATE);

                                if (elementMemorySize > (maxMemorySize > 0 ? maxMemorySize : Long.MAX_VALUE) - totalDataSize.get()) {
                                    // ignore.
                                    return false;
                                }
                            } else {
                                // ignore.
                                return false;
                            }
                        }

                        // Re-check expiry inside the lock: time spent measuring, acquiring the lock or selecting victims
                        // could have expired the element; pushing it
                        // would corrupt hit/miss accounting and expose a doomed object to the next poller
                        // (mirrors the non-timed add variant).
                        if (element.activityPrint().isExpired()) {
                            return false;
                        }

                        pool.push(element);

                        recordMemoryCharge(element, elementMemorySize);
                    } else {
                        pool.push(element);
                    }

                    putCount.incrementAndGet();
                    notEmpty.signal();

                    return true;
                }

                if (nanos <= 0) {
                    return false;
                }

                nanos = notFull.awaitNanos(nanos);
            }
        } finally {
            try {
                // A notified producer can reject its candidate without consuming the free slot.
                // Pass unused capacity onward so another producer need not wait for its timeout.
                if (pool.size() < capacity) {
                    notFull.signal();
                }
            } finally {
                lock.unlock();
            }
            invokeDestroyCallbacks(pendingVacated, Caller.VACATE);
        }
    }

    /**
     * Attempts to add an object to the pool with timeout and automatic destruction on failure.
     * See {@link ObjectPool#add(Poolable, long, TimeUnit, boolean)} for cleanup ownership rules;
     * the ownership check may wait for the pool lock after timeout or interruption.
     *
     * @param element the object to add, must not be {@code null}
     * @param timeout the maximum time to wait
     * @param unit the time unit of the timeout argument, must not be {@code null}
     * @param autoDestroyOnFailedToAdd if {@code true}, destroys a rejected non-null element unless
     *        that same instance remains pooled at the cleanup check
     * @return {@code true} if successful, {@code false} if the timeout elapsed or add failed
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element or unit is null.
     * @throws InterruptedException if interrupted while waiting
     */
    @Override
    public boolean add(final E element, final long timeout, final TimeUnit unit, final boolean autoDestroyOnFailedToAdd)
            throws IllegalStateException, IllegalArgumentException, InterruptedException {
        boolean success = false;
        Throwable primary = null;

        try {
            success = add(element, timeout, unit);
            return success;
        } catch (final Throwable t) {
            primary = t;
            throw t;
        } finally {
            cleanupFailedAdd(element, autoDestroyOnFailedToAdd, success, primary);
        }
    }

    // Preserves any primary exception (e.g. InterruptedException after awaitNanos cleared the interrupt flag)
    // as the thrown failure if the user's PUT_ADD_FAILURE destroy callback also throws.
    private void cleanupFailedAdd(final E element, final boolean autoDestroyOnFailedToAdd, final boolean success, final Throwable primary) {
        if (!autoDestroyOnFailedToAdd || success || element == null) {
            return;
        }

        try {
            if (!containsSameInstance(element)) {
                element.destroy(Caller.PUT_ADD_FAILURE);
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

    private boolean containsSameInstance(final E element) {
        // A reentrant admission may retain this candidate even though the outer attempt failed.
        // Only sample ownership here; user destruction must run after releasing the lock.
        lock.lock();
        try {
            if (memoryMeasure != null) {
                return memoryCharges.containsKey(element);
            }
            for (final E retained : pool) {
                if (retained == element) {
                    return true;
                }
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Retrieves and removes an object from the pool.
     * Objects are taken from the head of the deque (LIFO order).
     *
     * <p>The method scans head-to-tail discarding any expired objects (each expired object is
     * destroyed with {@link Caller#EVICT}) until a valid object is found or the pool is
     * exhausted. When a valid object is returned, its activity print's last access time and
     * access count are updated to reflect this access. {@code null} is returned only when no
     * valid object remains in the pool.
     *
     * <p>This method performs the following operations:</p>
     * <ol>
     *   <li>While the pool is non-empty, pops an object from the head (LIFO)</li>
     *   <li>If the popped object has expired, destroys it and continues with the next</li>
     *   <li>Otherwise updates last access time and access count, then returns the object</li>
     *   <li>If the pool becomes empty before a valid object is found, returns {@code null}</li>
     * </ol>
     *
     * <p>Expired objects are detached and accounted while locked. Their destruction callbacks
     * run after the pool lock is released.</p>
     *
     * <p>If an object's {@link Poolable#activityPrint() activityPrint()} (or its {@code isExpired()}) throws, the
     * object is removed from the pool (its memory charge, if a memory measure is configured, is released) but it is
     * <b>not</b> destroyed, because the pool cannot tell whether the same instance is still in use elsewhere; the
     * exception propagates to the caller, and objects behind it stay in the pool.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * E obj = pool.poll();
     * if (obj != null) {
     *     try {
     *         // use the object
     *     } finally {
     *         pool.add(obj, true);   // return it, or destroy it if rejected
     *     }
     * } else {
     *     // pool is empty, create new object if needed
     * }
     * }</pre>
     *
     * @return an object from the pool, or {@code null} if the pool is empty
     * @throws IllegalStateException if the pool has been closed
     */
    @MayReturnNull
    @Override
    public E poll() throws IllegalStateException {
        assertNotClosed();

        E element = null;
        List<E> expiredElements = null;

        lock.lock();

        try {
            // Re-check inside the lock: a concurrent close() could have set isClosed and
            // started removeAll() between the unlocked check above and our lock acquisition.
            // Without this check, poll() would happily pop and return an element that close()
            // will not destroy (since the snapshot was taken before our pop), leaking it and
            // handing a "live" element back from a closed pool.
            assertNotClosed();

            while (!pool.isEmpty()) {
                // Pop before calling activityPrint(): the callback may add to this pool (the lock is reentrant), so the
                // head after it returns can be another element. Popping first, as r148 did, always inspects, returns or
                // destroys the element that was actually removed. Its admission charge is released before the callback
                // too: a callback that adds this very instance back records a new charge, which must stay with that
                // new admission.
                element = pool.pop();
                releasePolledAdmission(element);
                final long putCountBeforeCallback = putCount.get();
                final ActivityPrint activityPrint;
                final boolean expired;

                try {
                    activityPrint = element.activityPrint();
                    expired = activityPrint.isExpired();
                } catch (final RuntimeException | Error e) { // NOSONAR: rethrown below
                    // A broken element is dropped (it stays out of the pool, where every later poll/take would fail on it,
                    // and its charge is already released) but NOT destroyed, as in r148: the pool cannot tell whether the
                    // same instance is still in use elsewhere - an earlier borrower of a duplicate admission, a nested
                    // poll of a re-admission, or a clear() that already destroyed it.
                    element = null;
                    notFull.signal();
                    throw e;
                }

                if (expired) {
                    expiredElements = appendPolledForDestroy(expiredElements, element, putCountBeforeCallback);
                    element = null;
                    notFull.signal();
                } else {
                    activityPrint.updateLastAccessTime();
                    activityPrint.updateAccessCount();
                    notFull.signal();
                    break;
                }
            }
        } finally {
            lock.unlock();
            invokeDestroyCallbacks(expiredElements, Caller.EVICT);
        }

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
     * Retrieves and removes an object from the pool within the specified timeout period.
     * This method blocks until an object becomes available, the timeout expires, or the thread is interrupted.
     *
     * <p>Expired objects encountered are destroyed (with {@link Caller#EVICT}) and skipped; the
     * method keeps retrying for a valid object until one is found or the timeout expires. When a
     * valid object is returned, its activity print's last access time and access count are updated.
     * Expired objects are detached and accounted while locked; their destruction callbacks run
     * outside the pool lock before waiting again or completing the invocation.</p>
     *
     * <p>If an object's {@link Poolable#activityPrint() activityPrint()} (or its {@code isExpired()}) throws, the
     * object is removed from the pool (its memory charge, if a memory measure is configured, is released) but it is
     * <b>not</b> destroyed, because the pool cannot tell whether the same instance is still in use elsewhere; the
     * exception propagates to the caller without waiting further (see {@link #poll()}).</p>
     *
     * @param timeout the maximum time to wait
     * @param unit the time unit of the timeout argument, must not be {@code null}
     * @return an object from the pool, or {@code null} if the timeout elapsed before an object was available
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the unit is null.
     * @throws InterruptedException if interrupted while waiting
     */
    @MayReturnNull
    @Override
    public E poll(final long timeout, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException, InterruptedException {
        assertNotClosed();

        N.checkArgNotNull(unit, cs.unit);

        E element = null;
        List<E> expiredElements = null;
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
            takeLoop: while (true) {
                // Re-check on every iteration: a concurrent close()/removeAll() now signals
                // notEmpty.signalAll(), so a waiter parked on awaitNanos wakes up and must
                // notice the closed state instead of looping back to wait again.
                assertNotClosed();

                if (!pool.isEmpty()) {
                    // Pop and release the admission charge before calling activityPrint(): the callback may add to this
                    // pool, even this very instance (see poll()).
                    element = pool.pop();
                    releasePolledAdmission(element);
                    final long putCountBeforeCallback = putCount.get();
                    final ActivityPrint activityPrint;
                    final boolean expired;

                    try {
                        activityPrint = element.activityPrint();
                        expired = activityPrint.isExpired();
                    } catch (final RuntimeException | Error e) { // NOSONAR: rethrown below
                        // A broken element is dropped but NOT destroyed, as in r148 (see poll()).
                        element = null;
                        notFull.signal();
                        throw e;
                    }

                    if (expired) {
                        expiredElements = appendPolledForDestroy(expiredElements, element, putCountBeforeCallback);
                        element = null;
                    } else {
                        activityPrint.updateLastAccessTime();
                        activityPrint.updateAccessCount();
                    }

                    notFull.signal();

                    if (element != null) {
                        break takeLoop;
                    }

                    // Just popped an expired element. Skip awaiting and re-check the
                    // pool — there may still be valid elements ready to poll. Otherwise
                    // we would block on notEmpty even though no producer needs to signal.
                    continue;
                }

                if (nanos <= 0) {
                    break takeLoop;
                }

                if (expiredElements != null) {
                    // Detached values no longer count toward capacity. Release them before
                    // parking, rather than retaining every expired admission for the timeout.
                    final long cleanupStart = System.nanoTime();
                    lock.unlock();
                    locked = false;
                    try {
                        invokeDestroyCallbacks(expiredElements, Caller.EVICT);
                    } finally {
                        expiredElements.clear();
                        expiredElements = null;
                    }

                    final long remaining = subtractElapsedNanos(nanos, cleanupStart);
                    if (!lock.tryLock(remaining, TimeUnit.NANOSECONDS)) {
                        assertNotClosed();
                        break takeLoop;
                    }
                    locked = true;
                    nanos = subtractElapsedNanos(nanos, cleanupStart);
                    // A callback may add an object or close the pool. Check again under the
                    // lock instead of awaiting a signal that may have already been delivered.
                    continue;
                }

                nanos = notEmpty.awaitNanos(nanos);
            }
        } finally {
            if (locked) {
                lock.unlock();
            }
            invokeDestroyCallbacks(expiredElements, Caller.EVICT);
        }

        // Only account hit/miss on a normal completion. If the body threw (e.g. a
        // concurrent close() made assertNotClosed() raise IllegalStateException, or the
        // waiting thread was interrupted), the call neither hit nor missed the pool and
        // must not skew the statistics.
        if (element != null) {
            hitCount.incrementAndGet();
        } else {
            missCount.incrementAndGet();
        }

        return element;
    }

    /**
     * Subtracts the just-polled occurrence's admission charge while holding {@link #lock}.
     * Removal never calls the memory measure: the object may have changed since admission.
     *
     * @param element the element that was just popped from the pool
     */
    private void subtractPolledElementMemory(final E element) {
        removeMemoryCharge(element, false);
    }

    /**
     * Releases the admission of an element just popped by {@code poll}, before any user callback runs: its memory
     * charge (the newest charge of that instance, matching the LIFO pop) is subtracted at once, so a callback that
     * admits the same instance again keeps its own new charge. Holds {@link #lock}.
     *
     * @param element the element that was just popped from the pool
     */
    private void releasePolledAdmission(final E element) {
        if (memoryMeasure != null) {
            subtractPolledElementMemory(element);
        }
    }

    /**
     * Queues an element popped by {@code poll} (its admission already released by {@link #releasePolledAdmission})
     * for destruction with {@link Caller#EVICT} after the lock is released, unless its {@code activityPrint()} callback
     * admitted that very instance again: the new admission owns it then, and destroying it would leave a destroyed
     * object in the pool. The identity scan runs only when something was admitted during the callback (a changed
     * {@code putCount}). Holds {@link #lock}.
     *
     * @param pending the pending list, or {@code null}
     * @param element the popped element
     * @param putCountBeforeCallback {@code putCount} read right before the callback
     * @return the pending list
     */
    private List<E> appendPolledForDestroy(List<E> pending, final E element, final long putCountBeforeCallback) {
        if (putCount.get() != putCountBeforeCallback && containsSameInstance(element)) {
            return pending;
        }

        // The accounting of accountDestroy(element, Caller.EVICT) without the memory part: the charge was released
        // when the element was popped.
        evictionCount.incrementAndGet();

        if (pending == null) {
            pending = new ArrayList<>();
        }

        pending.add(element);
        return pending;
    }

    // Measure before admission acquires the pool lock: callbacks can reenter or close the pool.
    private long measureMemory(final E element) {
        if (memoryMeasure == null) {
            return 0;
        }
        try {
            return memoryMeasure.sizeOf(element);
        } catch (final Exception e) {
            logger.warn("Error measuring memory size of element", e);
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

    private void recordMemoryCharge(final E element, final long charge) {
        // Almost every instance is pooled once: size the per-instance deque for one charge
        // (a default ArrayDeque allocates a 17-slot array per admitted element); it grows on duplicates.
        memoryCharges.computeIfAbsent(element, ignored -> new ArrayDeque<>(1)).addFirst(charge);
        totalDataSize.addAndGet(charge);
    }

    private void removeMemoryCharge(final E element, final boolean oldest) {
        final Deque<Long> charges = memoryCharges.get(element);
        if (charges != null) {
            totalDataSize.addAndGet(-(oldest ? charges.removeLast() : charges.removeFirst()));
            if (charges.isEmpty()) {
                memoryCharges.remove(element);
            }
        }
    }

    /**
     * Checks if the pool contains the specified object.
     * This method uses the {@code equals} method for comparison. A {@code null} element returns {@code false}.
     * Expired elements that have not yet been evicted are still matched.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyPoolable obj = new MyPoolable();
     * pool.add(obj);
     *
     * if (pool.contains(obj)) {
     *     System.out.println("Object is in the pool");
     * }
     * }</pre>
     *
     * @param element the object to search for; may be {@code null} (returns {@code false})
     * @return {@code true} if the pool contains the object, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public boolean contains(final E element) throws IllegalStateException {
        assertNotClosed();

        lock.lock();

        try {
            assertNotClosed();
            return pool.contains(element);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Removes a portion of objects from the pool based on the configured balance factor.
     * Objects are selected for removal according to the eviction policy.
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
     * Removes all objects from the pool.
     * All removed objects are destroyed with the {@link Caller#REMOVE_REPLACE_CLEAR} reason.
     * Pool state and accounting are cleared atomically; user destruction callbacks run after the
     * lock is released.
     *
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public void clear() throws IllegalStateException {
        // Snapshot, clear, and account under the lock, then release the lock BEFORE invoking user
        // destroy() callbacks so slow user cleanup cannot stall concurrent callers. Only notFull
        // is signalled here because the pool remains open and has just become empty.
        final List<E> doomed;
        lock.lock();
        try {
            assertNotClosed();

            doomed = new ArrayList<>(pool);
            pool.clear();
            memoryCharges.clear();
            totalDataSize.set(0);
            notFull.signalAll();
        } finally {
            lock.unlock();
        }

        invokeDestroyCallbacks(doomed, Caller.REMOVE_REPLACE_CLEAR);
    }

    /**
     * Closes this pool and releases all resources.
     * Cancels the eviction task if scheduled and destroys all pooled objects.
     * This method is idempotent. Concurrent calls are serialized, so when any invocation returns,
     * the invocation that initiated closure has finished all destruction callbacks. Removal and
     * accounting complete under lock before user destruction callbacks are invoked.
     */
    @Override
    public synchronized void close() {
        final List<E> doomed;
        lock.lock();

        try {
            if (isClosed) {
                return;
            }

            // Mark closed, snapshot/clear entries, reset accounting, and wake waiters atomically under lock
            // so concurrent serialization/equals/hashCode never observe a closed non-empty pool.
            isClosed = true;
            doomed = new ArrayList<>(pool);
            pool.clear();
            memoryCharges.clear();
            totalDataSize.set(0);
            notFull.signalAll();
            notEmpty.signalAll();
        } finally {
            lock.unlock();
        }

        try {
            removeShutdownHook();
        } finally {
            try {
                if (scheduleFuture != null) {
                    // Do not interrupt an in-flight eviction sweep: Phase 1 lock acquisition is uninterruptible,
                    // and interrupting Phase 2 can abort user Poolable.destroy(EVICT) I/O cleanup mid-handshake.
                    scheduleFuture.cancel(false);
                }
            } finally {
                invokeDestroyCallbacks(doomed, Caller.CLOSE);
            }
        }
    }

    /**
     * Returns the current number of objects in the pool.
     * Expired objects that have not yet been evicted are counted.
     *
     * @return the number of objects currently in the pool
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
     * Returns the hash code value for this pool. The hash code is computed from a snapshot
     * of the pooled elements taken under the pool lock, in their current LIFO order, and uses
     * {@link java.util.List#hashCode()} semantics on that snapshot.
     *
     * @return a hash code value for this pool
     */
    @Override
    public int hashCode() {
        return snapshot().hashCode();
    }

    /**
     * Compares this pool to the specified object for equality.
     * Two pools are equal if they contain the same objects in the same order.
     *
     * @param obj the object to compare with
     * @return {@code true} if the pools are equal, {@code false} otherwise
     */
    @SuppressWarnings("unchecked")
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (!(obj instanceof GenericObjectPool)) {
            return false;
        }

        final List<E> snapshot = snapshot();
        final List<E> otherSnapshot = ((GenericObjectPool<E>) obj).snapshot();

        return snapshot.equals(otherSnapshot);
    }

    /**
     * Returns a string representation of this pool that summarizes its configuration
     * (capacity, eviction delay, eviction policy, auto-balance, balance factor, memory limit,
     * configured memory measure) and current total data size. The actual pooled elements are
     * <em>not</em> included in the output.
     *
     * @return a string representation of this pool's configuration and total data size
     */
    @Override
    public String toString() {
        return "{pool=GenericObjectPool, capacity=" + capacity + ", evictDelayInMillis=" + evictDelayInMillis + ", evictionPolicy=" + evictionPolicy
                + ", autoBalance=" + autoBalance + ", balanceFactor=" + balanceFactor + ", maxMemorySize=" + maxMemorySize + ", memoryMeasure=" + memoryMeasure
                + ", totalDataSize=" + totalDataSize.get() + "}";
    }

    /**
     * Removes (vacates) the specified number of objects from the pool based on the eviction policy.
     * This is the sized counterpart to the public no-arg {@link #evict()} (which removes a
     * balance-factor fraction); it removes up to {@code numberToEvict} objects (none for a nonpositive count), choosing
     * victims via the configured {@link EvictionPolicy}. Destroyed objects use {@link Caller#VACATE}.
     * Victims are detached atomically under the pool lock, but user destruction callbacks run
     * after the lock is released. This sized operation is available to subclasses; public
     * {@link #evict()} performs its balance-factor count and detachment in one critical section.
     *
     * @param numberToEvict the number of objects to remove
     * @throws IllegalStateException if this pool is closed
     */
    protected void vacate(final int numberToEvict) throws IllegalStateException {
        List<E> removingObjects;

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
        final boolean evictingAll = numberToEvict >= pool.size();
        final List<E> removingObjects = detachForVacateUnderLock(numberToEvict);

        if (N.notEmpty(removingObjects)) {
            if (evictingAll) {
                evictionCount.addAndGet(removingObjects.size());
                memoryCharges.clear();
                totalDataSize.set(0);
            } else {
                accountDestroyAll(removingObjects, Caller.VACATE);
            }
            notFull.signalAll();
        }

        return removingObjects;
    }

    /** Selects and detaches victims while {@link #lock} is held. No user destruction callback is invoked. */
    private List<E> detachForVacateUnderLock(final int numberToEvict) {
        final int size = pool.size();

        if (numberToEvict <= 0 || size == 0) {
            return null;
        }

        if (numberToEvict >= size) {
            final List<E> removingObjects = new ArrayList<>(pool);
            pool.clear();
            return removingObjects;
        }

        if (evictionPolicy == EvictionPolicy.FIFO) {
            final List<E> removingObjects = new ArrayList<>(numberToEvict);
            final Iterator<E> it = pool.descendingIterator();

            while (it.hasNext() && removingObjects.size() < numberToEvict) {
                removingObjects.add(it.next());
                it.remove();
            }

            return removingObjects;
        }

        if (numberToEvict == 1) {
            // One victim (common for small pools): a linear min scan plus one identity removal avoids the
            // PriorityQueue and the IdentityHashMap that the general path below allocates under the lock.
            // Both paths pick the head-most of equal minimums and remove that same head-most occurrence.
            E minElement = null;
            for (final E element : pool) {
                if (minElement == null || cmp.compare(element, minElement) < 0) {
                    minElement = element;
                }
            }

            for (final Iterator<E> it = pool.iterator(); it.hasNext();) {
                if (it.next() == minElement) {
                    it.remove();
                    break;
                }
            }

            final List<E> single = new ArrayList<>(1);
            single.add(minElement);
            return single;
        }

        final Comparator<E> reversedCmp = cmp.reversed();
        final Queue<E> heap = new PriorityQueue<>(numberToEvict, reversedCmp);

        for (final E element : pool) {
            if (heap.size() < numberToEvict) {
                heap.offer(element);
            } else if (cmp.compare(element, heap.peek()) < 0) {
                heap.poll();
                heap.offer(element);
            }
        }

        // Identity-based removal: pool.remove(Object) uses equals(), which can drop a different
        // equals-equal element. Walk the deque and remove the selected instances themselves.
        removeByIdentity(heap);
        return new ArrayList<>(heap);
    }

    private void removeByIdentity(final Collection<E> targets) {
        if (targets == null || targets.isEmpty()) {
            return;
        }
        // Remove ONE pool entry per target occurrence, by identity. If the same instance happens to
        // be in the pool more than once, only the head-most occurrences are removed (one per time
        // it appears in targets) - matching the ArrayDeque.remove(Object) cardinality but using
        // identity instead of equals so a content-equal-but-distinct entry isn't accidentally evicted.
        //
        // Single bulk pass on purpose: this runs under the pool lock, and the victims of every
        // non-FIFO policy (and of the expiry sweep on a LIFO pool) usually sit at the TAIL. Restarting
        // pool.iterator() per target and calling Iterator.remove() (which arraycopies per call in
        // ArrayDeque) was O(n * k) - seconds of lock hold time for a 100k-element pool. ArrayDeque's
        // removeIf override compacts once, so the whole removal is O(n) regardless of k.
        final IdentityHashMap<E, Integer> pending = new IdentityHashMap<>(targets.size());

        for (final E target : targets) {
            pending.merge(target, 1, Integer::sum);
        }

        pool.removeIf(e -> {
            final Integer count = pending.get(e);

            if (count == null) {
                return false;
            }

            if (count == 1) {
                pending.remove(e);
            } else {
                pending.put(e, count - 1);
            }

            return true;
        });
    }

    private int numberToAutoBalance() {
        if (pool.isEmpty()) {
            return 0;
        }

        return Math.max(1, (int) (pool.size() * balanceFactor));
    }

    private List<E> snapshot() {
        lock.lock();

        try {
            return new ArrayList<>(pool);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Scans the pool for expired objects and removes them.
     * This method is called periodically by the scheduled eviction task. Detachment and pool
     * accounting are completed under lock; user destruction callbacks run after unlock.
     */
    @SuppressWarnings("deprecation")
    protected void removeExpired() {
        // Phase 1: under the lock, identify+remove expired elements from the pool.
        List<E> removingObjects = null;
        boolean detached = false;
        lock.lock();
        try {
            try {
                if (isClosed) {
                    return;
                }

                for (final E element : pool) {
                    if (element.activityPrint().isExpired()) {
                        if (removingObjects == null) {
                            removingObjects = Objectory.createList();
                        }
                        removingObjects.add(element);
                    }
                }
            } finally {
                // Detach, account, and signal capacity waiters for already-collected expired items even if a
                // subsequent element's activityPrint() returned null or threw, matching GenericKeyedObjectPool
                // so one broken element at the tail of the LIFO deque cannot wedge background eviction.
                try {
                    if (N.notEmpty(removingObjects)) {
                        // Identity-based removal: see vacate(int). pool.removeAll uses equals which can
                        // drop multiple distinct entries that happen to be equals-equal to one expired
                        // element, leaking still-valid objects with no destroy callback.
                        removeByIdentity(removingObjects);
                        detached = true;
                        accountDestroyAll(removingObjects, Caller.EVICT);
                        notFull.signalAll();
                    }
                } finally {
                    lock.unlock();
                }
            }
        } finally {
            // Phase 2: only user callbacks remain; detachment and accounting are already complete.
            // Always recycle removingObjects even when Phase 1 threw partway through the scan.
            try {
                if (detached) {
                    invokeDestroyCallbacks(removingObjects, Caller.EVICT);
                }
            } finally {
                Objectory.recycle(removingObjects);
            }
        }
    }

    /**
     * Destroys a single pooled object and updates statistics.
     * Updates memory tracking and eviction counts as appropriate, and handles exceptions gracefully.
     *
     * <p>This hook is <em>not</em> invoked by the pool's own lifecycle paths ({@code poll},
     * {@code removeExpired}, {@code evict}/{@code vacate}, auto-balancing, {@code clear} and
     * {@code close}): those account for detached elements under the pool lock and invoke the
     * {@link Poolable#destroy(Caller)} callbacks after the lock is released. It is intended for
     * subclass-initiated destruction of elements that are already detached from the pool. Because it
     * updates shared admission-charge storage and the total, callers must hold the pool lock or otherwise
     * prevent concurrent pool operations. Calling it for an element still in the pool strips that
     * element's admission charge. This legacy hook invokes the callback under the caller's synchronization.</p>
     *
     * @param element the object to destroy
     * @param caller the reason for destruction (determines whether eviction count is incremented)
     */
    protected void destroy(final E element, final Caller caller) {
        accountDestroy(element, caller);
        invokeDestroyCallback(element, caller);
    }

    /** Updates pool accounting for a detached element without invoking user code. */
    private void accountDestroy(final E element, final Caller caller) {
        if (element == null) {
            return;
        }

        if (caller == Caller.EVICT || caller == Caller.VACATE) {
            evictionCount.incrementAndGet();
        }

        if (memoryMeasure != null) {
            removeMemoryCharge(element, caller == Caller.VACATE && evictionPolicy == EvictionPolicy.FIFO);
        }
    }

    /** Invokes only the user-supplied destruction callback; accounting must already be complete. */
    private void invokeDestroyCallback(final E element, final Caller caller) {
        if (element != null) {
            if (logger.isDebugEnabled()) {
                // The element may be destroyed BECAUSE its activityPrint() fails: reading it for the log line must not
                // throw before destroy() runs (that leaked the element and the rest of the batch under DEBUG logging).
                String activityPrint;

                try {
                    activityPrint = String.valueOf(element.activityPrint());
                } catch (final Throwable e) { // NOSONAR - logging only
                    rethrowIfFatal(e);
                    activityPrint = "<unavailable: " + e + ">";
                }

                logger.debug("Destroying cached object " + ClassUtil.getSimpleClassName(element.getClass()) + " with activity print: " + activityPrint);
            }

            try {
                element.destroy(caller);
            } catch (final Throwable e) { // NOSONAR - isolate a broken user callback so remaining resources are still released
                rethrowIfFatal(e);

                if (logger.isWarnEnabled()) {
                    logger.warn(ExceptionUtil.getErrorMessage(e, true));
                }
            }
        }
    }

    private void accountDestroyAll(final Collection<E> collection, final Caller caller) {
        if (N.notEmpty(collection)) {
            for (final E element : collection) {
                accountDestroy(element, caller);
            }
        }
    }

    private void invokeDestroyCallbacks(final Collection<E> collection, final Caller caller) {
        if (N.notEmpty(collection)) {
            for (final E element : collection) {
                invokeDestroyCallback(element, caller);
            }
        }
    }

    /** Adds detached elements to a pending callback list and performs their accounting under lock. */
    private List<E> appendPendingDestroy(List<E> pending, final Collection<E> detached, final Caller caller) {
        if (N.isEmpty(detached)) {
            return pending;
        }

        accountDestroyAll(detached, caller);

        if (pending == null) {
            pending = new ArrayList<>(detached.size());
        }

        pending.addAll(detached);
        notFull.signalAll();
        return pending;
    }

    /**
     * Destroys all objects in the provided collection by calling
     * {@link #destroy(Poolable, Caller)} on each of them.
     *
     * <p>Like {@code destroy}, this hook is not invoked by the pool's own eviction, clear or close
     * paths; it is intended for subclass-initiated destruction of elements already detached from the
     * pool. Callers must hold the pool lock or otherwise prevent concurrent pool operations because
     * this hook updates shared memory accounting.</p>
     *
     * @param collection the collection of objects to destroy
     * @param caller the reason for destruction
     */
    protected void destroyAll(final Collection<E> collection, final Caller caller) {
        if (N.notEmpty(collection)) {
            for (final E element : collection) {
                destroy(element, caller);
            }
        }
    }

    /**
     * Serializes this pool to an ObjectOutputStream.
     * The pool is locked during serialization to ensure consistency. Every pooled element and the
     * configured memory measure are written with the pool, so each must be {@code Serializable};
     * otherwise a {@link java.io.NotSerializableException} is thrown.
     *
     * @param os the output stream
     * @throws IOException if {@code os.defaultWriteObject()} cannot write the pool state, including a nonserializable element or memory
     *         measure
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
     * Deserializes this pool from an ObjectInputStream and reinitializes transient fields
     * (lock, conditions, comparator, and eviction task).
     *
     * @param is the input stream
     * @throws IOException if reading the serialized pool data fails or the stream contains invalid pool state
     * @throws ClassNotFoundException if the class of a serialized object cannot be found
     */
    @Serial
    private void readObject(final ObjectInputStream is) throws IOException, ClassNotFoundException {
        is.defaultReadObject();

        restoreMemoryAccounting();

        lock = newLock();
        notEmpty = newCondition(lock);
        notFull = newCondition(lock);
        cmp = createComparator();
        // Do not publish this object to the eviction executor or JVM shutdown hooks from a
        // superclass readObject(). A serializable subclass has not restored its own fields yet,
        // and the scheduled task dispatches to the overridable removeExpired() method. Stream
        // validation runs only after the complete object graph has been deserialized.
        is.registerValidation(this::restoreTransientLifecycle, 0);
    }

    private synchronized void restoreTransientLifecycle() {
        if (isClosed) {
            return;
        }

        scheduleEvictionTask();
        registerShutdownHookOrCancelEviction(); // creates the transient hook, which deserialization left null
    }

    /**
     * Validates the deserialized pool and rebuilds its memory usage from the serialized admission charges.
     *
     * @throws InvalidObjectException if a setting or counter is invalid (see
     *         {@link AbstractPool#validateDeserializedBaseState(boolean)}), the pool is {@code null} or holds more
     *         elements than {@code capacity}, a closed pool still contains elements or admission charges, an element is {@code null},
     *         a nonempty measured pool has no serialized admission charges, an unmeasured pool has charges, a charge entry has a {@code null}
     *         key or an empty or {@code null} charge list, a charge is {@code null} or negative or the total overflows a long or exceeds
     *         {@code maxMemorySize}, or a measured pool's charge count for an element differs from the number of times
     *         that element is pooled
     */
    private void restoreMemoryAccounting() throws InvalidObjectException {
        validateDeserializedBaseState(memoryMeasure != null);

        if (pool == null || pool.size() > capacity) {
            throw new InvalidObjectException("Invalid serialized pool state");
        }
        if (isClosed && (!pool.isEmpty() || (memoryCharges != null && !memoryCharges.isEmpty()))) {
            throw new InvalidObjectException("Closed serialized pool must be empty");
        }

        // Occurrence counts are needed only to match a measured pool's charges; an unmeasured pool has none.
        final IdentityHashMap<E, Integer> poolCounts = memoryMeasure == null ? null : new IdentityHashMap<>(pool.size());
        for (final E element : pool) {
            if (element == null) {
                throw new InvalidObjectException("Serialized pool contains null element");
            }
            if (poolCounts != null) {
                poolCounts.merge(element, 1, Integer::sum);
            }
        }

        if (memoryCharges == null) {
            if (memoryMeasure != null && !pool.isEmpty()) {
                throw new InvalidObjectException("Serialized measured pool has no admission charges; recreate the pool");
            }
            memoryCharges = new IdentityHashMap<>(4);
        } else if (memoryMeasure == null && !memoryCharges.isEmpty()) {
            throw new InvalidObjectException("Unmeasured pool contains serialized admission charges");
        }

        long total = 0;
        int occurrences = 0;
        for (final Map.Entry<E, Deque<Long>> entry : memoryCharges.entrySet()) {
            final E key = entry.getKey();
            final Deque<Long> charges = entry.getValue();
            if (key == null || charges == null || charges.isEmpty()) {
                throw new InvalidObjectException("Invalid serialized admission charge entry");
            }
            final Integer expectedCount = poolCounts == null ? null : poolCounts.get(key);
            if (memoryMeasure != null && (expectedCount == null || expectedCount != charges.size())) {
                throw new InvalidObjectException("Serialized admission charges do not match pool element occurrences");
            }
            for (final Long boxedCharge : charges) {
                if (boxedCharge == null) {
                    throw new InvalidObjectException("Null serialized admission charge");
                }
                final long charge = boxedCharge;
                if (charge < 0 || charge > Long.MAX_VALUE - total) {
                    throw new InvalidObjectException("Invalid serialized admission charge: " + charge);
                }
                total += charge;
                occurrences++;
            }
        }
        if (memoryMeasure != null && occurrences != pool.size()) {
            throw new InvalidObjectException("Serialized admission charges do not match pool size");
        }
        if (maxMemorySize > 0 && total > maxMemorySize) {
            throw new InvalidObjectException("Serialized admission charges exceed maxMemorySize: " + total + " > " + maxMemorySize);
        }
        // The superclass counter is serialized before the subclass acquires its snapshot lock.
        // Derive usage from the charges serialized with the elements, not that earlier counter.
        totalDataSize.set(total);
    }
}
