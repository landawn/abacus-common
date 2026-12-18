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

import java.util.concurrent.TimeUnit;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * A pool of reusable objects that extends the base Pool interface with object-specific operations.
 * This interface provides methods for adding and retrieving objects from the pool with various
 * timeout and cleanup options.
 *
 * <p>Timed operations include initial lock acquisition in their waiting budget and respond to
 * interruption while acquiring that lock or waiting on a condition. Zero or negative timeouts
 * make an immediate attempt. The timeout does not bound user callbacks, processing, or the
 * lock reacquisition required when a condition wait finishes. With automatic destruction enabled,
 * a failed add also waits to check whether the element remains pooled before deciding whether to
 * destroy it; this ownership check and cleanup can finish after the timeout or interruption.</p>
 *
 * <p>Each successful addition represents a separate pool entry. Eviction or cleanup
 * calls {@link Poolable#destroy(Poolable.Caller)} for each discarded entry, even if
 * another entry refers to the same instance. Return a borrowed resource only once.</p>
 *
 * <p>ObjectPool is designed for scenarios where you need to reuse expensive objects like:
 * <ul>
 *   <li>Database connections</li>
 *   <li>Reusable task-processing resources</li>
 *   <li>Large buffers or arrays</li>
 *   <li>Complex initialized objects</li>
 * </ul>
 *
 * <p>Key features:
 * <ul>
 *   <li>Thread-safe add and retrieval operations</li>
 *   <li>Non-blocking polling and timeout-based blocking retrieval</li>
 *   <li>Automatic destruction of objects that fail to be added</li>
 *   <li>Memory-based capacity constraints via {@link MemoryMeasure}</li>
 * </ul>
 *
 * <p><b>API Design Note:</b> ObjectPool follows {@link java.util.concurrent.BlockingQueue} naming
 * conventions ({@code add}/{@code poll}/{@code contains}) because it models an <em>unkeyed</em>
 * collection of interchangeable objects — callers deposit and withdraw objects without specifying
 * an identity. This is in contrast to {@link KeyedObjectPool}, which follows {@link java.util.Map}
 * naming conventions ({@code put}/{@code get}/{@code containsKey}) because each object is
 * associated with a unique key.</p>
 *
 * <table>
 *   <caption>Method naming comparison between ObjectPool and KeyedObjectPool</caption>
 *   <tr><th>Operation</th><th>ObjectPool (Queue-style)</th><th>KeyedObjectPool (Map-style)</th></tr>
 *   <tr><td>Insert</td><td>{@code add(E)}</td><td>{@code put(K, E)}</td></tr>
 *   <tr><td>Retrieve-and-remove immediately</td><td>{@code poll()} (non-blocking)</td><td>{@code remove(K)}</td></tr>
 *   <tr><td>Retrieve-and-remove with wait</td><td>{@code poll(timeout, unit)} (blocks up to timeout)</td><td>(no analog)</td></tr>
 *   <tr><td>Retrieve-without-removing</td><td>(no analog)</td><td>{@code get(K)}</td></tr>
 *   <tr><td>Check</td><td>{@code contains(E)}</td><td>{@code containsKey(K)}</td></tr>
 * </table>
 *
 * <p>Note: {@code poll()} <em>removes</em> the object from the pool, so its true keyed mirror is
 * {@link KeyedObjectPool#remove(Object)} (which also removes). {@link KeyedObjectPool#get(Object)}
 * returns the value <em>without</em> removing it and therefore has no unkeyed analog (a
 * non-removing {@code peek()} on an unkeyed pool would be ambiguous over interchangeable objects).</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ObjectPool<MyPoolable> pool = PoolFactory.createObjectPool(10);
 *
 * // Add object to pool
 * MyPoolable obj = new MyPoolable();
 * if (!pool.add(obj)) {
 *     obj.destroy(Poolable.Caller.PUT_ADD_FAILURE);
 * }
 *
 * // Poll object from pool
 * MyPoolable borrowed = pool.poll();
 * if (borrowed != null) {
 *     try {
 *         // use borrowed object
 *     } finally {
 *         pool.add(borrowed, true);   // return it, or destroy it if rejected
 *     }
 * }
 * }</pre>
 *
 * @param <E> the type of objects in this pool, must implement Poolable
 * @see Pool
 * @see KeyedObjectPool
 * @see Poolable
 * @see PoolFactory
 */
public interface ObjectPool<E extends Poolable> extends Pool {

    /**
     * Adds a new object to the pool.
     * The object will only be added if the pool has capacity and the object has not expired.
     *
     * <p>The add operation returns {@code false} (does not insert) if:</p>
     * <ul>
     *   <li>The object has already expired</li>
     *   <li>The pool is at capacity and either auto-balancing is disabled, or balancing did not free a slot</li>
     *   <li>The object would exceed memory constraints (when a memory measure is configured) and balancing did not free enough memory</li>
     *   <li>The memory measure returns a negative size or throws an exception</li>
     * </ul>
     *
     * @param element the object to be added to the pool, must not be {@code null}
     * @return {@code true} if the object was successfully added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element is null.
     */
    boolean add(E element) throws IllegalStateException, IllegalArgumentException;

    /**
     * Adds a new object to the pool with optional automatic destruction on failure.
     * This is a convenience method that ensures proper cleanup if the object cannot be pooled.
     *
     * <p><b>Execution Order:</b></p>
     * <ol>
     *   <li>Attempts to add the object to the pool using {@link #add(Poolable)}</li>
     *   <li>On failure, applies the cleanup rules below if {@code autoDestroyOnFailedToAdd} is {@code true}</li>
     *   <li>Returns the success status of the add operation</li>
     * </ol>
     *
     * <p>Cleanup is attempted in a finally block even if an exception occurs. A null element
     * is ignored, and an instance still retained anywhere in this pool at the cleanup check is
     * not destroyed. Cleanup also skips an instance whose destruction this pool already invoked during
     * the same call on this thread, for example when an activity callback closed the pool.
     * Callers must coordinate concurrent ownership transfers of the same instance;
     * the check does not prevent a later admission by another thread.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyPoolable obj = createExpensiveObject();
     * // Object will be automatically destroyed if it can't be added
     * pool.add(obj, true);
     * }</pre>
     *
     * @param element the object to be added to the pool, must not be {@code null}
     * @param autoDestroyOnFailedToAdd if {@code true}, destroys a rejected non-null element unless
     *        that same instance remains pooled or this pool already invoked its destruction reentrantly
     * @return {@code true} if the object was successfully added, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element is null.
     */
    boolean add(E element, boolean autoDestroyOnFailedToAdd) throws IllegalStateException, IllegalArgumentException;

    /**
     * Attempts to add an object to the pool, waiting if necessary for space to become available.
     * This method blocks until space is available, the timeout expires, or the thread is interrupted.
     * Rejection of one waiting candidate allows other waiting candidates to proceed when space is available.
     *
     * <p>Waiting only happens when auto-balancing is disabled (or the capacity is {@code 0}). When
     * auto-balancing is enabled (the {@link PoolFactory} default), a full pool is first balanced - a
     * balance-factor share of the existing elements is detached and destroyed with
     * {@link Poolable.Caller#VACATE} - and the element is inserted without waiting, so a full pool
     * costs the caller's other pooled elements rather than time.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MyPoolable obj = new MyPoolable();
     * if (pool.add(obj, 5, TimeUnit.SECONDS)) {
     *     // Successfully added
     * } else {
     *     // Timeout - handle the object
     *     obj.destroy(Poolable.Caller.PUT_ADD_FAILURE);
     * }
     * }</pre>
     *
     * @param element the object to be added to the pool, must not be {@code null}
     * @param timeout the maximum time to wait for space to become available
     * @param unit the time unit of the timeout argument, must not be {@code null}
     * @return {@code true} if successful; {@code false} if the timeout elapsed before space was
     *         available, the element was already (or became) expired, or the memory measure rejected the element
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element or unit is null.
     * @throws InterruptedException if interrupted while waiting
     */
    boolean add(E element, long timeout, TimeUnit unit) throws IllegalStateException, IllegalArgumentException, InterruptedException;

    /**
     * Attempts to add an object to the pool with timeout and automatic destruction on failure.
     * Combines the timeout and auto-destroy features for maximum convenience.
     *
     * <p><b>Execution Order:</b></p>
     * <ol>
     *   <li>Attempts to add the object to the pool using {@link #add(Poolable, long, TimeUnit)}, waiting up to the specified timeout</li>
     *   <li>On failure, applies the cleanup rules below if {@code autoDestroyOnFailedToAdd} is {@code true}</li>
     *   <li>Returns the success status of the add operation</li>
     * </ol>
     *
     * <p>Cleanup follows the identity-retention and concurrency rules of {@link #add(Poolable, boolean)},
     * including when the admission throws. The ownership check may wait for the pool lock after
     * timeout or interruption.</p>
     *
     * @param element the object to be added to the pool, must not be {@code null}
     * @param timeout the maximum time to wait for space to become available
     * @param unit the time unit of the timeout argument, must not be {@code null}
     * @param autoDestroyOnFailedToAdd if {@code true}, destroys a rejected non-null element unless
     *        that same instance remains pooled or this pool already invoked its destruction reentrantly
     * @return {@code true} if successful, {@code false} if timeout elapsed or add failed
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the element or unit is null.
     * @throws InterruptedException if interrupted while waiting
     */
    boolean add(E element, long timeout, TimeUnit unit, boolean autoDestroyOnFailedToAdd)
            throws IllegalStateException, IllegalArgumentException, InterruptedException;

    /**
     * Retrieves and removes an object from the pool immediately, or returns {@code null} if the pool is empty.
     * This method never waits for an object to become available, but acquiring the pool lock or running
     * expired-object cleanup can block. The object's activity print is updated to reflect this access.
     *
     * <p>Expired objects encountered during polling are destroyed (with {@link Poolable.Caller#EVICT})
     * and skipped over; this method only returns {@code null} once no valid object remains in the
     * pool.
     *
     * <p><b>Contrast with {@link KeyedObjectPool}:</b> {@code poll()} <em>retrieves and removes</em> the
     * object. The keyed pool's {@link KeyedObjectPool#get(Object)} instead <em>retrieves without
     * removing</em> (cache semantics); its retrieve-and-remove counterpart is
     * {@link KeyedObjectPool#remove(Object)}.</p>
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
     * }
     * }</pre>
     *
     * @return an object from the pool, or {@code null} if the pool is empty
     * @throws IllegalStateException if the pool has been closed
     */
    @MayReturnNull
    E poll() throws IllegalStateException;

    /**
     * Retrieves and removes an object from the pool, waiting if necessary for an object to become available.
     * Unlike {@link #poll()}, this method blocks until an object is available, the timeout expires, or the thread is interrupted.
     *
     * <p>The object's activity print is updated to reflect the access.
     * Expired objects encountered are automatically destroyed (with {@link Poolable.Caller#EVICT})
     * and skipped; the method keeps retrying until a valid object is found or the timeout expires.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * E obj = pool.poll(10, TimeUnit.SECONDS);
     * if (obj != null) {
     *     try {
     *         // use the object
     *     } finally {
     *         pool.add(obj, true);   // return it, or destroy it if rejected
     *     }
     * } else {
     *     // timeout - pool was empty
     * }
     * }</pre>
     *
     * @param timeout the maximum time to wait for an object to become available
     * @param unit the time unit of the timeout argument, must not be {@code null}
     * @return an object from the pool, or {@code null} if the timeout elapsed before an object was available
     * @throws IllegalStateException if the pool has been closed
     * @throws IllegalArgumentException if the unit is null.
     * @throws InterruptedException if interrupted while waiting
     */
    @MayReturnNull
    E poll(long timeout, TimeUnit unit) throws IllegalStateException, IllegalArgumentException, InterruptedException;

    /**
     * Checks if the specified object is currently in the pool.
     * This method uses object equality ({@code equals}) for comparison. A {@code null} element returns
     * {@code false}. Expired elements that have not yet been evicted are still matched.
     *
     * @param element the object to search for in the pool; may be {@code null} (returns {@code false})
     * @return {@code true} if the pool contains the specified object, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     */
    boolean contains(E element) throws IllegalStateException;

    /**
     * Interface for measuring the memory size of objects in the pool.
     * This allows the pool to enforce memory-based capacity limits in addition to count-based limits.
     *
     * <p><b>Serialization:</b> the measure is stored in a non-transient field of the pool, and every
     * {@link Pool} is {@link java.io.Serializable}. A pool is therefore serializable only if every
     * pooled element and the configured measure are {@code Serializable}; a lambda measure must be
     * declared with an intersection cast such as
     * {@code (ObjectPool.MemoryMeasure<E> & Serializable) e -> e.size()}, otherwise serializing the
     * pool fails with {@link java.io.NotSerializableException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example with ByteBuffer wrapper
     * class PooledBuffer extends AbstractPoolable {
     *     private final ByteBuffer buffer;
     *     public PooledBuffer(int capacity) { super(3600000, 600000); this.buffer = ByteBuffer.allocate(capacity); }
     *     public int capacity() { return buffer.capacity(); }
     *     @Override public void destroy(Poolable.Caller caller) {}   // release resources here
     * }
     *
     * ObjectPool.MemoryMeasure<PooledBuffer> measure = buffer -> buffer.capacity();
     * ObjectPool<PooledBuffer> pool = PoolFactory.createObjectPool(
     *     100, 3000, EvictionPolicy.LAST_ACCESS_TIME,
     *     1024 * 1024 * 100, // 100MB max
     *     measure
     * );
     * }</pre>
     *
     * @param <E> the type of objects being measured
     */
    interface MemoryMeasure<E> {

        /**
         * Calculates the memory size of the given object in bytes.
         * The returned value is used to track total memory usage and enforce memory limits.
         * The pool retains a separate charge for each successful admission and subtracts that charge
         * on removal without measuring again. Mutating an admitted object does not change its charge;
         * returning it to the pool measures it again. Totals must remain representable as a {@code long},
         * even when no memory limit is configured.
         *
         * <p>Each eligible add attempt measures once before it acquires the pool lock, including
         * attempts later rejected for capacity or timeout. Timed adds retain this sample while
         * waiting. Measures must support concurrent calls; this admission does not hold the pool
         * lock while measuring (unless its caller already holds that lock).</p>
         *
         * @param element the object to measure, never {@code null} when called by the pool
         * @return the size of the object in bytes, should be non-negative
         */
        long sizeOf(E element);
    }
}
