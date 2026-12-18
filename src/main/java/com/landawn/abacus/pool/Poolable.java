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

/**
 * Interface for objects that can be managed by a pool.
 * Objects implementing this interface can track their activity and lifecycle within a pool,
 * and provide cleanup logic when removed from the pool.
 *
 * <p>Poolable objects maintain an {@link ActivityPrint} that tracks:
 * <ul>
 *   <li>Creation time and maximum lifetime</li>
 *   <li>Last access time and maximum idle time</li>
 *   <li>Access count</li>
 * </ul>
 *
 * <p>The {@link #destroy(Caller)} method releases resources when the pool discards an object.
 * Successful {@link ObjectPool#poll()} and {@link KeyedObjectPool#remove(Object)} calls instead
 * transfer ownership to the caller without destroying the returned object.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * public class PooledConnection implements Poolable {
 *     private final Connection connection;
 *     private final ActivityPrint activityPrint;
 *
 *     public PooledConnection(Connection conn) {
 *         this.connection = conn;
 *         this.activityPrint = new ActivityPrint(3600000, 600000);   // 1hr live, 10min idle
 *     }
 *
 *     @Override
 *     public ActivityPrint activityPrint() {
 *         return activityPrint;
 *     }
 *
 *     @Override
 *     public void destroy(Caller caller) {
 *         try {
 *             connection.close();
 *         } catch (SQLException e) {
 *             System.err.println("Failed to close pooled connection: " + e.getMessage());
 *         }
 *     }
 * }
 * }</pre>
 *
 * @see ActivityPrint
 * @see ObjectPool
 * @see KeyedObjectPool
 */
public interface Poolable {

    /**
     * Returns the activity print associated with this poolable object.
     * The activity print tracks the lifecycle and usage statistics of this object within the pool.
     *
     * <p>Return the same {@link ActivityPrint} throughout the object's lifetime to track access
     * and expiration consistently. Eviction can call this method while holding the pool lock.
     * Keep it fast and avoid modifying the pool from this callback. A structural change during
     * victim selection can cause a {@link java.util.ConcurrentModificationException}.</p>
     *
     * @return the ActivityPrint for this object, never {@code null}
     */
    ActivityPrint activityPrint();

    /**
     * Destroys this poolable object and releases any resources it holds.
     * The pool calls this when discarding the object through expiration, eviction, replacement,
     * clearing or closure, or when automatic cleanup is requested after a failed insertion.
     * Retrieval that transfers ownership to the caller does not invoke this method.
     *
     * <p>Implementations should:
     * <ul>
     *   <li>Close any open resources (connections, files, etc.)</li>
     *   <li>Cancel any pending operations</li>
     *   <li>Clear references to help garbage collection</li>
     *   <li>Handle exceptions gracefully without throwing</li>
     * </ul>
     *
     * <p>The caller parameter indicates why the object is being destroyed,
     * which can be useful for logging or different cleanup strategies.
     *
     * @param caller the reason for destruction, providing context about why the object is being removed
     * @see Caller
     */
    void destroy(Caller caller);

    /**
     * Wraps the provided object in a PoolableAdapter with maximum lifetime and idle time.
     * This is a convenience method for creating poolable objects from existing instances.
     *
     * <p>The wrapped object will have:
     * <ul>
     *   <li>Live time: Long.MAX_VALUE (effectively infinite)</li>
     *   <li>Max idle time: Long.MAX_VALUE (effectively infinite)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String data = "some data";
     * PoolableAdapter<String> poolable = Poolable.wrap(data);
     * pool.add(poolable);
     * }</pre>
     *
     * @param <T> the type of the object to wrap
     * @param value the object to wrap, can be {@code null}; the adapter itself is never {@code Serializable}, whatever
     *        the value's type, so a pool that still contains it cannot be serialized
     * @return a PoolableAdapter containing the source object
     */
    static <T> PoolableAdapter<T> wrap(final T value) {
        return PoolableAdapter.of(value);
    }

    /**
     * Wraps the provided object in a PoolableAdapter with specified lifetime and idle time limits.
     * This allows fine-grained control over when wrapped objects expire.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Wrap a buffer that expires after 5 minutes or 1 minute of inactivity
     * ByteBuffer buffer = ByteBuffer.allocate(1024);
     * PoolableAdapter<ByteBuffer> poolable = Poolable.wrap(buffer, 300000, 60000);
     * pool.add(poolable);
     * }</pre>
     *
     * @param <T> the type of the object to wrap
     * @param value the object to wrap, can be {@code null}; the adapter itself is never {@code Serializable}, whatever
     *        the value's type, so a pool that still contains it cannot be serialized
     * @param maxLiveTime maximum lifetime in milliseconds before the object expires
     * @param maxIdleTime maximum idle time in milliseconds before the object expires
     * @return a PoolableAdapter containing the source object with the specified expiration settings
     * @throws IllegalArgumentException if maxLiveTime or maxIdleTime is not positive.
     */
    static <T> PoolableAdapter<T> wrap(final T value, final long maxLiveTime, final long maxIdleTime) throws IllegalArgumentException {
        return PoolableAdapter.of(value, maxLiveTime, maxIdleTime);
    }

    /**
     * Enumeration of reasons why a poolable object might be destroyed.
     * This provides context to the {@link Poolable#destroy(Caller)} method about
     * why the object is being removed from the pool.
     */
    enum Caller {
        /**
         * The pool is being closed and all objects are being destroyed.
         * This typically happens during application shutdown.
         */
        CLOSE(0),

        /**
         * The object is being evicted because it has expired.
         * This can be due to exceeding its maximum lifetime or idle time.
         */
        EVICT(1),

        /**
         * The object is being removed to make space in the pool.
         * This happens during balancing/vacate operations (such as when the pool reaches capacity
         * or {@link Pool#evict()} is invoked) and the pool needs to free capacity.
         */
        VACATE(2),

        /**
         * The object is being destroyed because it was replaced by a new entry under the same
         * key (via {@link KeyedObjectPool#put(Object, Poolable)}) or because the pool is being
         * cleared (via {@link Pool#clear()}). Note that
         * {@link KeyedObjectPool#remove(Object)} does NOT trigger destruction with this caller —
         * the caller of {@code remove} owns the returned element and is responsible for its
         * cleanup.
         */
        REMOVE_REPLACE_CLEAR(3),

        /**
         * The object could not be added to the pool.
         * This happens when the {@code autoDestroyOnFailedToAdd}/{@code autoDestroyOnFailedToPut}
         * flag is {@code true} and the corresponding {@link ObjectPool#add(Poolable, boolean) add}
         * or {@link KeyedObjectPool#put(Object, Poolable, boolean) put} operation fails (because
         * the pool is full, the object is expired, memory limits were exceeded, etc.).
         */
        PUT_ADD_FAILURE(4),

        /**
         * The object is being destroyed for some other external reason.
         * This can be used for custom destruction scenarios.
         */
        OTHER_EXTERNAL(5);

        private final int value;

        Caller(final int value) {
            this.value = value;
        }

        /**
         * Returns the numeric value associated with this caller reason.
         *
         * <p>This is a stable, explicitly-assigned identifier (independent of declaration order)
         * provided for external use such as logging, metrics, or persistence, where a fixed code is
         * preferable to {@link #ordinal()} (which would shift if constants were reordered). The pool
         * implementation itself dispatches on the enum constants, not on this value.</p>
         *
         * @return the numeric identifier for this caller type
         */
        public int value() {
            return value;
        }
    }
}
