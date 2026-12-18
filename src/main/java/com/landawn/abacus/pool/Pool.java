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

import java.io.Serializable;

/**
 * Base interface for all pool implementations, providing fundamental pool operations.
 * A pool is a cache of pre-initialized objects that can be reused to improve performance
 * by avoiding the overhead of creating new objects.
 *
 * <p>All pool implementations must be thread-safe and support concurrent access.
 * The pool lifecycle includes creation, usage, and eventual closure. Once closed,
 * a pool cannot be reopened.
 *
 * <p>Common operations include:
 * <ul>
 *   <li>Checking pool capacity and current size</li>
 *   <li>Clearing or vacating the pool</li>
 *   <li>Retrieving pool statistics</li>
 *   <li>Proper cleanup via close()</li>
 * </ul>
 *
 * @see ObjectPool
 * @see KeyedObjectPool
 */
public interface Pool extends Serializable, AutoCloseable {

    /**
     * Returns the maximum capacity of this pool.
     *
     * <p>The capacity represents the maximum number of objects that can be
     * stored in the pool at any given time. Attempting to add objects beyond
     * this capacity may fail or trigger balancing operations depending on
     * the pool configuration.
     *
     * <p>Unlike {@link #size()}, {@link #isEmpty()}, {@link #stats()}, {@link #evict()} and
     * {@link #clear()}, this method does <em>not</em> throw {@link IllegalStateException} after the
     * pool has been {@link #close() closed}: capacity is an immutable configuration value fixed at
     * construction, so it remains readable for the life of the object. {@link #capacity()},
     * {@link #isClosed()} and {@link #close()} remain usable after close. The generic implementations
     * also support {@code equals}, {@code hashCode} and {@code toString} after close.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int max = pool.capacity();
     * if (pool.size() >= max) {
     *     pool.evict();   // removes objects to free up space
     * }
     * }</pre>
     *
     * @return the maximum number of objects this pool can hold (readable even after the pool is closed)
     */
    int capacity();

    /**
     * Returns the current number of objects in this pool.
     *
     * <p>The size may change between the time this method returns and when
     * the returned value is used, as other threads may be concurrently
     * adding or removing objects.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int count = pool.size();
     * System.out.println("Pool has " + count + " objects");
     * }</pre>
     *
     * @return the current number of objects in the pool
     * @throws IllegalStateException if the pool has been closed
     */
    int size() throws IllegalStateException;

    /**
     * Checks whether this pool is empty.
     *
     * <p>This is a convenience method equivalent to {@code size() == 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (pool.isEmpty()) {
     *     // pre-populate the pool
     * }
     * }</pre>
     *
     * @return {@code true} if the pool contains no objects, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     */
    boolean isEmpty() throws IllegalStateException;

    /**
     * Removes a portion of objects from the pool to free up space, selecting victims according
     * to the pool's configured {@link EvictionPolicy}. The fraction of objects removed is
     * determined by the pool's balance factor (the proportion of the current size, with at
     * least one object removed when the pool is non-empty).
     *
     * <p>An equivalent removal happens automatically when {@code autoBalance} is enabled
     * and a put/add finds the pool at capacity. This method can also be called explicitly to
     * proactively shed objects.
     *
     * <p>Note that this method does <em>not</em> target only expired objects — periodic
     * removal of expired objects is performed by the pool's scheduled eviction task and is not
     * exposed through this API.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (pool.size() >= pool.capacity() * 0.9) {
     *     pool.evict();   // removes objects to free up some space
     * }
     * }</pre>
     *
     * @throws IllegalStateException if the pool has been closed
     */
    void evict() throws IllegalStateException;

    /**
     * Removes all objects from this pool.
     *
     * <p>The current contents are detached atomically and then destroyed according to their
     * cleanup logic. Destruction callbacks run outside the pool lock. A concurrent operation or
     * callback may add new objects or close the pool before this method returns.
     *
     * <p>This method does not itself close the pool.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * pool.clear();   // removes all objects but keeps the pool open
     * // The pool is still usable: insert via the subtype API,
     * // e.g. ObjectPool.add(newObj) or KeyedObjectPool.put(key, newObj).
     * }</pre>
     *
     * @throws IllegalStateException if the pool has been closed
     */
    void clear() throws IllegalStateException;

    /**
     * Returns a snapshot of statistics for this pool.
     *
     * <p>The statistics include information such as:</p>
     * <ul>
     *   <li>Pool capacity and current size</li>
     *   <li>Number of put/add and get/poll operations (see {@link PoolStats} for naming)</li>
     *   <li>Hit and miss counts</li>
     *   <li>Number of evictions</li>
     *   <li>Memory usage (if applicable): {@link PoolStats#maxMemory()} is {@code -1} unless a positive
     *       memory limit is configured; {@link PoolStats#dataSize()} is {@code -1} only when no memory
     *       measure is configured, so a pool with a measure but no limit still reports its data size</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PoolStats stats = pool.stats();
     * System.out.println("Pool capacity: " + stats.capacity());
     * System.out.println("Pool size: " + stats.size());
     * System.out.println("Eviction count: " + stats.evictionCount());
     * }</pre>
     *
     * @return a PoolStats object containing current pool statistics
     * @throws IllegalStateException if the pool has been closed
     */
    PoolStats stats() throws IllegalStateException;

    /**
     * Closes this pool and releases all resources.
     *
     * <p>This method performs the following actions:
     * <ul>
     *   <li>Cancels any scheduled eviction tasks</li>
     *   <li>Destroys all objects currently in the pool</li>
     *   <li>Marks the pool as closed</li>
     *   <li>Releases any other resources held by the pool</li>
     * </ul>
     *
     * <p>After calling this method, operations requiring an open pool throw
     * {@link IllegalStateException}. The configuration query {@link #capacity()}, lifecycle query
     * {@link #isClosed()} and repeated {@code close()} calls remain available.
     * A closed pool cannot be reopened.
     *
     * <p>This method is idempotent. In the generic implementations concurrent callers wait for
     * the initiating call's {@link Poolable.Caller#CLOSE CLOSE} callbacks to finish. A close
     * invoked from such a callback returns immediately if the target pool is already closing.
     * This allows two pools to release each other without waiting on each other's callbacks.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     // use the pool
     * } finally {
     *     pool.close();   // closes the pool to ensure cleanup
     * }
     * }</pre>
     *
     */
    @Override
    void close();

    /**
     * Checks whether this pool has been closed.
     *
     * <p>Once a pool is closed via {@link #close()}, it cannot be reopened
     * and this method will always return {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (!pool.isClosed()) {
     *     pool.close();
     * }
     * }</pre>
     *
     * @return {@code true} if the pool has been closed, {@code false} otherwise
     */
    boolean isClosed();
}
