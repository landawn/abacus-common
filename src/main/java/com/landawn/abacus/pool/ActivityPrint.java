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
import java.io.Serial;
import java.io.Serializable;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

import com.landawn.abacus.annotation.SuppressFBWarnings;

/**
 * Tracks the activity and lifecycle information for poolable objects.
 * This class maintains timestamps and counters to determine when an object should expire
 * from a pool based on age or inactivity.
 *
 * <p>An ActivityPrint monitors:
 * <ul>
 *   <li>Creation time - when the object was created</li>
 *   <li>Live time - maximum lifetime before expiration</li>
 *   <li>Max idle time - maximum time between accesses before expiration</li>
 *   <li>Last access time - when the object was last accessed</li>
 *   <li>Access count - number of times the object has been accessed</li>
 * </ul>
 *
 * <p>Objects expire when either:
 * <ul>
 *   <li>Current time - creation time &gt; live time, or</li>
 *   <li>Current time - last access time &gt; max idle time</li>
 * </ul>
 *
 * <p><b>Accessor naming:</b> {@code ActivityPrint} is a hand-written mutable class and intentionally
 * uses JavaBean {@code getXxx} accessors ({@link #getMaxLiveTime()}, {@link #getLastAccessTime()}, …)
 * with fluent {@code setXxx} setters. This differs from the sibling {@link PoolStats}, which is a
 * {@code record} whose accessors are compiler-forced bare nouns. The convention split (JavaBean vs.
 * record-forced) is by design and the existing getter names are kept rather than renamed.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create activity print with 1 hour lifetime, 10 minute max idle
 * ActivityPrint activity = new ActivityPrint(3600000, 600000);
 *
 * // Update on access
 * activity.updateLastAccessTime();
 * activity.updateAccessCount();
 *
 * // Check expiration
 * if (activity.isExpired()) {
 *     // Remove from pool
 * }
 * }</pre>
 *
 * @see Poolable
 */
public final class ActivityPrint implements Cloneable, Serializable {

    @Serial
    private static final long serialVersionUID = -45207875951748322L;

    private static final AtomicIntegerFieldUpdater<ActivityPrint> ACCESS_COUNT_UPDATER = AtomicIntegerFieldUpdater.newUpdater(ActivityPrint.class,
            "accessCount");

    /**
     * The timestamp when this ActivityPrint was created (in milliseconds).
     */
    private volatile long createdTime;

    /**
     * The maximum lifetime allowed for the pooled object (in milliseconds).
     *
     * <p>Deliberately still named {@code liveTime}, unlike the accessors, the constructor/factory parameters and
     * the {@link #toString()} key, which all say {@code maxLiveTime}: a private field name is part of a
     * {@code Serializable} class's serialized form, and this class pins its {@code serialVersionUID}. Renaming the
     * field would therefore make a stream written by an earlier version deserialize <i>silently</i> - the stream's
     * {@code liveTime} discarded as unmatched and the new field left at {@code 0}, i.e. an already-expired entry -
     * rather than failing.</p>
     */
    private volatile long liveTime;

    /**
     * The maximum idle time allowed before the pooled object is considered inactive (in milliseconds).
     */
    private volatile long maxIdleTime;

    /**
     * The timestamp of the last access to the pooled object (in milliseconds).
     */
    private volatile long lastAccessTime;

    /**
     * The total number of times this pooled object has been accessed.
     */
    private volatile int accessCount;

    /**
     * Creates a new ActivityPrint with the specified lifetime and idle time limits.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);  // 1 hour live, 10 min idle
     * activity.getMaxLiveTime();                                    // returns 3600000
     * activity.getMaxIdleTime();                                    // returns 600000
     * new ActivityPrint(0, 600000);                                 // throws IllegalArgumentException (maxLiveTime not positive)
     * new ActivityPrint(3600000, -1);                               // throws IllegalArgumentException (maxIdleTime not positive)
     * }</pre>
     *
     * @param maxLiveTime maximum lifetime in milliseconds (must be positive)
     * @param maxIdleTime maximum idle time in milliseconds (must be positive)
     * @throws IllegalArgumentException if maxLiveTime or maxIdleTime is not positive.
     */
    public ActivityPrint(final long maxLiveTime, final long maxIdleTime) throws IllegalArgumentException {
        if (maxLiveTime <= 0) {
            throw new IllegalArgumentException("maxLiveTime must be positive, got: " + maxLiveTime);
        }

        if (maxIdleTime <= 0) {
            throw new IllegalArgumentException("maxIdleTime must be positive, got: " + maxIdleTime);
        }

        createdTime = System.currentTimeMillis();

        liveTime = maxLiveTime;
        this.maxIdleTime = maxIdleTime;

        lastAccessTime = createdTime;
        accessCount = 0;
    }

    /**
     * Factory method to create a new ActivityPrint with the specified lifetime and idle time limits.
     * This is a convenience method equivalent to calling the constructor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = ActivityPrint.of(3600000, 300000);
     * }</pre>
     *
     * @param maxLiveTime maximum lifetime in milliseconds (must be positive)
     * @param maxIdleTime maximum idle time in milliseconds (must be positive)
     * @return a new ActivityPrint instance
     * @throws IllegalArgumentException if maxLiveTime or maxIdleTime is not positive.
     */
    public static ActivityPrint of(final long maxLiveTime, final long maxIdleTime) throws IllegalArgumentException {
        return new ActivityPrint(maxLiveTime, maxIdleTime);
    }

    /**
     * Returns the maximum lifetime for this activity print.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);
     * activity.getMaxLiveTime();   // returns 3600000
     * }</pre>
     *
     * @return the maximum lifetime in milliseconds
     */
    public long getMaxLiveTime() {
        return liveTime;
    }

    /**
     * Sets the maximum lifetime for this activity print.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * activity.setMaxLiveTime(7200000);   // 7200000 ms is 2 hours
     * }</pre>
     *
     * @param maxLiveTime the new maximum lifetime in milliseconds (must be positive)
     * @return this ActivityPrint instance for method chaining
     * @throws IllegalArgumentException if maxLiveTime is not positive.
     */
    public ActivityPrint setMaxLiveTime(final long maxLiveTime) throws IllegalArgumentException {
        if (maxLiveTime <= 0) {
            throw new IllegalArgumentException("maxLiveTime must be positive, got: " + maxLiveTime);
        }

        liveTime = maxLiveTime;

        return this;
    }

    /**
     * Returns the maximum idle time for this activity print.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);
     * activity.getMaxIdleTime();   // returns 600000
     * }</pre>
     *
     * @return the maximum idle time in milliseconds
     */
    public long getMaxIdleTime() {
        return maxIdleTime;
    }

    /**
     * Sets the maximum idle time for this activity print.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * activity.setMaxIdleTime(600000);   // 600000 ms is 10 minutes
     * }</pre>
     *
     * @param maxIdleTime the new maximum idle time in milliseconds (must be positive)
     * @return this ActivityPrint instance for method chaining
     * @throws IllegalArgumentException if maxIdleTime is not positive.
     */
    public ActivityPrint setMaxIdleTime(final long maxIdleTime) throws IllegalArgumentException {
        if (maxIdleTime <= 0) {
            throw new IllegalArgumentException("maxIdleTime must be positive, got: " + maxIdleTime);
        }

        this.maxIdleTime = maxIdleTime;

        return this;
    }

    /**
     * Returns the creation time of the object associated with this activity print.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);
     * activity.getCreatedTime();   // returns the timestamp (millis since epoch) when this print was created
     * }</pre>
     *
     * @return the creation time in milliseconds since epoch
     */
    public long getCreatedTime() {
        return createdTime;
    }

    /**
     * Sets the creation time for this activity print.
     * This method is package-private and typically used only for testing or special cases.
     *
     * @param createdTime the new creation time in milliseconds since epoch
     * @return this ActivityPrint instance for method chaining
     */
    ActivityPrint setCreatedTime(final long createdTime) {
        this.createdTime = createdTime;

        return this;
    }

    /**
     * Returns the last access time for the object associated with this activity print.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);
     * activity.getLastAccessTime();   // initially equals getCreatedTime() (set on construction)
     * }</pre>
     *
     * @return the last access time in milliseconds since epoch
     */
    public long getLastAccessTime() {
        return lastAccessTime;
    }

    /**
     * Updates the last access time to the current system time.
     *
     * <p>Standard {@link ObjectPool} and {@link KeyedObjectPool} implementations invoke this method
     * automatically when an object is retrieved; call it directly only when implementing a custom
     * {@link Pool} or recording additional activity while an object is checked out.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);
     * activity.updateLastAccessTime();
     * }</pre>
     *
     */
    public void updateLastAccessTime() {
        lastAccessTime = System.currentTimeMillis();
    }

    /**
     * Returns the number of times the associated object has been accessed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);
     * activity.getAccessCount();   // returns 0 initially
     * activity.updateAccessCount();
     * activity.getAccessCount();   // returns 1 after one update
     * }</pre>
     *
     * @return the access count
     */
    public int getAccessCount() {
        return accessCount;
    }

    /**
     * Increments the access count by one, saturating at {@link Integer#MAX_VALUE}. Saturation keeps
     * long-lived objects from wrapping to a negative count and being misclassified by
     * {@link EvictionPolicy#ACCESS_COUNT}.
     *
     * <p>Standard {@link ObjectPool} and {@link KeyedObjectPool} implementations invoke this method
     * automatically when an object is retrieved; call it directly only when implementing a custom
     * {@link Pool} or recording additional activity while an object is checked out.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ActivityPrint activity = new ActivityPrint(3600000, 600000);
     * activity.updateAccessCount();
     * }</pre>
     *
     */
    public void updateAccessCount() {
        int current;

        do {
            current = ACCESS_COUNT_UPDATER.get(this);

            if (current == Integer.MAX_VALUE) {
                return;
            }
        } while (!ACCESS_COUNT_UPDATER.compareAndSet(this, current, current + 1));
    }

    /**
     * Calculates and returns the expiration time for the associated object.
     * The expiration time is the creation time plus the live time.
     * Each mutable operand is sampled once so concurrent changes cannot invalidate the overflow check.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long expirationTime = activity.getExpirationTime();
     * long timeUntilExpiration = expirationTime - System.currentTimeMillis();
     * }</pre>
     *
     * @return the expiration time in milliseconds since epoch, or {@code Long.MAX_VALUE} if the created time plus the
     *         maximum lifetime would overflow
     */
    public long getExpirationTime() {
        final long created = createdTime;
        final long lifetime = liveTime;
        return created > Long.MAX_VALUE - lifetime ? Long.MAX_VALUE : created + lifetime;
    }

    /**
     * Checks whether the associated object has expired based on its lifetime or idle time.
     *
     * <p>An object is considered expired if either:
     * <ul>
     *   <li>It has exceeded its maximum lifetime (current time - creation time &gt; live time)</li>
     *   <li>It has been idle too long (current time - last access time &gt; max idle time)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (pooledObject.activityPrint().isExpired()) {
     *     pooledObject.destroy(Poolable.Caller.EVICT);
     * }
     * }</pre>
     *
     * @return {@code true} if the object has expired, {@code false} otherwise
     */
    public boolean isExpired() {
        final long now = System.currentTimeMillis();

        return elapsedTimeExceeds(now, lastAccessTime, maxIdleTime) || elapsedTimeExceeds(now, createdTime, liveTime);
    }

    private static boolean elapsedTimeExceeds(final long now, final long then, final long limit) {
        if (now <= then) {
            return false;
        }

        final long elapsed = now - then;

        // A negative result with now > then means the subtraction overflowed, so the actual
        // positive elapsed time is greater than Long.MAX_VALUE and therefore greater than any
        // valid (positive long) lifetime or idle-time limit.
        return elapsed < 0 || elapsed > limit;
    }

    /**
     * Creates and returns a shallow copy of this ActivityPrint. The clone has the same values
     * for all fields (creation/access times, live/idle limits, and access count) as the source
     * instance. Because {@code ActivityPrint} implements {@link Cloneable},
     * {@link CloneNotSupportedException} is never thrown in practice; should the underlying
     * {@link Object#clone()} ever throw it, this method wraps it in an {@link AssertionError}.
     *
     * @return a clone of this ActivityPrint (never {@code null})
     */
    @Override
    public ActivityPrint clone() { //NOSONAR
        try {
            return (ActivityPrint) super.clone();
        } catch (final CloneNotSupportedException e) {
            // Cannot happen: ActivityPrint implements Cloneable.
            throw new AssertionError(e);
        }
    }

    /**
     * Returns a hash code value for this ActivityPrint.
     * The hash code is computed from all fields.
     *
     * @return a hash code value for this object
     */
    @Override
    public int hashCode() {
        int result = 7;
        result = 31 * result + Long.hashCode(createdTime);
        result = 31 * result + Long.hashCode(liveTime);
        result = 31 * result + Long.hashCode(maxIdleTime);
        result = 31 * result + Long.hashCode(lastAccessTime);
        result = 31 * result + accessCount;

        return result;
    }

    /**
     * Indicates whether some other object is equal to this ActivityPrint.
     * Two ActivityPrint objects are equal if all their fields have the same values.
     *
     * @param obj the reference object with which to compare
     * @return {@code true} if this object is equal to the obj argument; {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof ActivityPrint other) {
            return (createdTime == other.createdTime) && (liveTime == other.liveTime) && (maxIdleTime == other.maxIdleTime)
                    && (lastAccessTime == other.lastAccessTime) && (accessCount == other.accessCount);
        }

        return false;
    }

    /**
     * Returns a string representation of this ActivityPrint.
     * The string contains all field values in a readable format.
     *
     * @return a string representation of this object
     */
    @Override
    public String toString() {
        return "{createdTime=" + createdTime + ", maxLiveTime=" + liveTime + ", maxIdleTime=" + maxIdleTime + ", lastAccessTime=" + lastAccessTime
                + ", accessCount=" + accessCount + "}";
    }

    /**
     * Deserializes this {@code ActivityPrint} instance and validates invariants on its fields.
     *
     * @param is the object input stream to read from
     * @throws IOException if an I/O error occurs or if any deserialized field violates invariants
     * @throws ClassNotFoundException if the class of a serialized object cannot be found
     */
    @Serial
    private void readObject(final ObjectInputStream is) throws IOException, ClassNotFoundException {
        is.defaultReadObject();

        if (liveTime <= 0) {
            throw new InvalidObjectException("Invalid maxLiveTime: " + liveTime);
        }
        if (maxIdleTime <= 0) {
            throw new InvalidObjectException("Invalid maxIdleTime: " + maxIdleTime);
        }
        if (accessCount < 0) {
            throw new InvalidObjectException("Invalid accessCount: " + accessCount);
        }
    }
}
