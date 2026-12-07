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

import java.io.InvalidObjectException;
import java.io.Serial;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.MoreExecutors;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Abstract base class for implementing object pools with eviction, balancing, and memory management capabilities.
 * This class provides the shared infrastructure for thread-safe object pooling, including statistics
 * tracking, common configuration (capacity, eviction delay/policy, balance factor, memory limit), the
 * shared scheduled executor, and a JVM shutdown hook. Concrete subclasses implement the actual storage,
 * eviction loop, and memory accounting.
 *
 * <p>The pool maintains various statistics such as hit/miss counts, eviction counts, and memory usage.
 * It uses a {@link ReentrantLock} for thread synchronization and condition variables for coordinating
 * producer-consumer interactions.
 *
 * <p>Key features:
 * <ul>
 *   <li>Thread-safe operations with {@link ReentrantLock}</li>
 *   <li>Configuration and scheduling support for periodic eviction of expired objects (independent of the
 *       configurable eviction policy, which only orders balancing victims)</li>
 *   <li>Support for memory-based capacity constraints</li>
 *   <li>Statistical tracking of pool operations</li>
 *   <li>Automatic shutdown hook for cleanup</li>
 * </ul>
 *
 * @see Pool
 * @see ObjectPool
 * @see KeyedObjectPool
 */
public abstract class AbstractPool implements Pool {

    @Serial
    private static final long serialVersionUID = -7780250223658416202L;

    /**
     * Shared logger for all pool implementations in this package.
     */
    static final Logger logger = LoggerFactory.getLogger(AbstractPool.class);

    /**
     * Default delay in milliseconds between eviction runs.
     */
    static final long DEFAULT_EVICT_DELAY_IN_MILLIS = 3000;

    /**
     * Default balance factor used when auto-balancing is enabled.
     * Determines the proportion of objects to remove during balancing operations.
     */
    static final float DEFAULT_BALANCE_FACTOR = 0.2f;

    /**
     * Number of threads in {@link #scheduledExecutor}: the available processors, but at least 2 and at most 8.
     *
     * <p>A {@link ScheduledThreadPoolExecutor} never grows past its core size, so this is also the number of
     * eviction sweeps that can run at once across every pool in the JVM. The previous fixed size of 64 could
     * leave up to 64 mostly idle threads behind; sweeps are short and lock-bound, so a few threads keep up.
     * The cost is shared: a slow {@code Poolable.destroy(Caller.EVICT)} callback in one pool now delays the
     * sweeps of other pools, so keep eviction callbacks short or hand slow cleanup to another executor.</p>
     */
    static final int EVICTION_THREAD_COUNT = Math.min(8, Math.max(2, Runtime.getRuntime().availableProcessors()));

    /**
     * Shared scheduled executor service for all pool instances.
     * Used for running periodic eviction tasks.
     */
    static final ScheduledExecutorService scheduledExecutor;

    static {
        final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(EVICTION_THREAD_COUNT);
        // Idle threads exit after 60s (was 180s). A pool whose eviction delay exceeds this starts a new
        // thread for each sweep, which is cheap at that frequency and frees the thread in between.
        executor.setKeepAliveTime(60, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        executor.setRemoveOnCancelPolicy(true);
        scheduledExecutor = MoreExecutors.getExitingScheduledExecutorService(executor);
    }

    /**
     * Counter for the number of put operations performed on this pool.
     */
    final AtomicLong putCount = new AtomicLong();

    /**
     * Counter for the number of successful get operations (hits) on this pool.
     */
    final AtomicLong hitCount = new AtomicLong();

    /**
     * Counter for the number of unsuccessful get operations (misses) on this pool.
     */
    final AtomicLong missCount = new AtomicLong();

    /**
     * Counter for the number of objects evicted from this pool.
     */
    final AtomicLong evictionCount = new AtomicLong();

    /**
     * Total size of data in bytes currently stored in the pool.
     * Only tracked when a memory measure is configured (see {@link #isMemoryTracked()}); it is
     * tracked even when no positive {@code maxMemorySize} limit is configured.
     */
    final AtomicLong totalDataSize = new AtomicLong();

    /**
     * Lock used for synchronizing pool operations.
     */
    transient ReentrantLock lock = newLock();

    /**
     * Condition variable signaled when the pool is not empty.
     */
    transient Condition notEmpty = newCondition(lock); //NOSONAR

    /**
     * Condition variable signaled when the pool is not full.
     */
    transient Condition notFull = newCondition(lock); //NOSONAR

    /**
     * Creates the lock instance used to synchronize pool operations. Factored out so that both the
     * field initializer and deserialization can rebuild the (transient) lock the same way.
     *
     * @return a new, unlocked {@link ReentrantLock}
     */
    static ReentrantLock newLock() {
        return new ReentrantLock();
    }

    /**
     * Creates a condition bound to the given pool lock. Factored out so that both the field
     * initializers and deserialization can rebuild the (transient) conditions the same way.
     *
     * @param lock the lock the returned condition is bound to
     * @return a new {@link Condition} for the specified lock
     */
    static Condition newCondition(final ReentrantLock lock) {
        return lock.newCondition();
    }

    /**
     * Returns what is left of a wait budget after the time spent since {@code startNanoTime}, never negative.
     *
     * <p>Clamping the elapsed time at zero is defensive: {@link System#nanoTime()} does not go backwards, but a
     * negative elapsed time subtracted from a budget near {@link Long#MAX_VALUE} would overflow to a negative
     * remainder and end the wait at once.</p>
     *
     * @param nanos the wait budget in nanoseconds
     * @param startNanoTime the {@link System#nanoTime()} reading taken when the wait started
     * @return the remaining budget in nanoseconds, between {@code 0} and {@code nanos} ({@code 0} if {@code nanos <= 0})
     */
    static long subtractElapsedNanos(final long nanos, final long startNanoTime) {
        if (nanos <= 0L) {
            return 0L;
        }

        final long elapsed = Math.max(0L, System.nanoTime() - startNanoTime);
        return Math.max(0L, nanos - elapsed);
    }

    /** Propagates JVM-fatal failures while allowing callers to contain other optional/user-code failures. */
    static void rethrowIfFatal(final Throwable e) {
        if (e instanceof VirtualMachineError virtualMachineError) {
            throw virtualMachineError;
        }
    }

    /**
     * Maximum number of objects the pool can hold.
     */
    final int capacity;

    /**
     * Delay in milliseconds between eviction runs.
     * A value of 0 or less disables automatic eviction.
     */
    final long evictDelayInMillis;

    /**
     * Maximum total memory size in bytes the pool can use.
     * A value of 0 indicates no memory limit.
     */
    final long maxMemorySize;

    /**
     * Policy that determines the order in which objects are selected for removal during
     * balancing/vacate operations when the pool needs to free capacity.
     */
    final EvictionPolicy evictionPolicy;

    /**
     * Whether automatic balancing is enabled for this pool.
     */
    final boolean autoBalance;

    /**
     * Factor used to determine how many objects to remove during balancing.
     * Should be between 0 and 1.
     */
    final float balanceFactor;

    /**
     * Flag indicating whether this pool has been closed.
     */
    volatile boolean isClosed = false;

    /**
     * The shutdown hook thread registered for this pool instance, used for cleanup during JVM shutdown.
     * Stored so it can be removed when the pool is explicitly closed, preventing Thread leaks.
     */
    private transient Thread shutdownHook;

    /**
     * Constructs a new AbstractPool with the specified configuration.
     * This protected constructor is used by subclasses to initialize core pool functionality.
     *
     * @param capacity the maximum number of objects the pool can hold (must be non-negative)
     * @param evictDelayInMillis the delay in milliseconds between eviction runs, or 0 to disable eviction (must be non-negative)
     * @param evictionPolicy the policy for determining which objects to evict; {@code null} selects
     *        {@link EvictionPolicy#LAST_ACCESS_TIME}
     * @param autoBalance whether to automatically remove objects when the pool is full
     * @param balanceFactor the finite proportion of objects to remove during balancing, in the range [0, 1]; a value of 0 selects the default factor (0.2)
     * @param maxMemorySize the maximum total memory in bytes, or 0 for no limit (must be non-negative)
     * @throws IllegalArgumentException if capacity, eviction delay, or maximum memory is negative, or if
     *         {@code balanceFactor} is non-finite or outside [0, 1].
     */
    protected AbstractPool(final int capacity, final long evictDelayInMillis, final EvictionPolicy evictionPolicy, final boolean autoBalance,
            final float balanceFactor, final long maxMemorySize) throws IllegalArgumentException {
        N.checkArgNotNegative(capacity, cs.capacity);
        N.checkArgNotNegative(evictDelayInMillis, cs.evictDelayInMillis);
        N.checkArgument(Float.isFinite(balanceFactor) && balanceFactor >= 0 && balanceFactor <= 1, "balanceFactor must be finite and between 0 and 1: %s",
                balanceFactor);
        N.checkArgNotNegative(maxMemorySize, cs.maxMemorySize);

        this.capacity = capacity;
        this.evictDelayInMillis = evictDelayInMillis; // 0 means disabled
        this.maxMemorySize = maxMemorySize;
        this.evictionPolicy = evictionPolicy == null ? EvictionPolicy.LAST_ACCESS_TIME : evictionPolicy;
        this.autoBalance = autoBalance;
        this.balanceFactor = balanceFactor == 0f ? DEFAULT_BALANCE_FACTOR : balanceFactor; // NOSONAR

        // NOTE: subclass constructors must call registerShutdownHook() as their LAST statement,
        // AFTER initializing all fields the close()-path touches (pool collection, comparator,
        // scheduleFuture). Registering here would publish `this` to the JVM shutdown thread
        // before the subclass finishes initialization — a JVM shutdown beginning in that race
        // window would invoke close() against half-initialized state and NPE.
    }

    /**
     * Creates (but does not register) the JVM shutdown hook that closes this pool. The hook is kept
     * in a field so it can later be registered by {@link #registerShutdownHook()} and removed by
     * {@link #removeShutdownHook()}. {@link #registerShutdownHook()} calls this when no hook exists yet,
     * so the hook is created only when it is registered: by a subclass constructor, or again after
     * deserialization, since the hook thread is not serializable state.
     */
    final void initShutdownHook() {
        final Class<?> cls = this.getClass();

        shutdownHook = new Thread(() -> {
            logger.warn("Starting pool shutdown: " + ClassUtil.getCanonicalClassName(cls));

            try {
                close();
            } finally {
                logger.warn("Pool shutdown completed: " + ClassUtil.getCanonicalClassName(cls));
            }
        });
    }

    /**
     * Registers the shutdown hook with the JVM. Must be called by concrete subclasses as the
     * last statement of their constructors so that all subclass state is fully initialized
     * before the hook can fire.
     *
     * @throws IllegalStateException if JVM shutdown has begun
     * @throws IllegalArgumentException if this pool's hook was already registered or started
     * @throws SecurityException if a security manager denies registering the shutdown hook
     */
    protected final void registerShutdownHook() throws IllegalStateException, IllegalArgumentException {
        if (shutdownHook == null) {
            initShutdownHook();
        }

        Runtime.getRuntime().addShutdownHook(shutdownHook);
    }

    /**
     * Removes the shutdown hook for this pool if it was registered.
     * Called during explicit close to prevent Thread leaks and allow garbage collection.
     */
    void removeShutdownHook() {
        if (shutdownHook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (final IllegalStateException e) {
                // JVM is already shutting down, ignore
            }

            shutdownHook = null;
        }
    }

    /**
     * Acquires the lock for this pool.
     * This method blocks until the lock is available.
     */
    void lock() {
        lock.lock();
    }

    /**
     * Releases the lock for this pool.
     * This method should always be called in a finally block after {@link #lock()}.
     *
     * @throws IllegalMonitorStateException if the current thread does not hold the lock
     */
    void unlock() throws IllegalMonitorStateException {
        lock.unlock();
    }

    /**
     * Returns the maximum capacity of this pool.
     * The capacity represents the maximum number of objects that can be stored in the pool.
     *
     * <p>This method intentionally does <em>not</em> call {@link #assertNotClosed()}: capacity is an
     * immutable configuration value fixed at construction, so it is deliberately readable even after
     * the pool has been {@link #close() closed} (unlike {@link #size()}/{@link #stats()}/etc., which
     * reflect live state and throw once closed).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (pool.size() >= pool.capacity() * 0.9) {
     *     // Pool is 90% full, consider scaling
     * }
     * }</pre>
     *
     * @return the maximum number of objects this pool can hold (readable even after the pool is closed)
     */
    @Override
    public int capacity() {
        return capacity;
    }

    /**
     * Returns a snapshot of the current pool statistics.
     * The statistics include capacity, current size, operation counts, and memory usage.
     *
     * <p>{@link PoolStats#maxMemory()} is {@code -1} unless a positive memory limit is configured.
     * {@link PoolStats#dataSize()} is the current total of the retained admission charges whenever
     * memory is tracked ({@link #isMemoryTracked()}), including a pool that has a memory measure but
     * no limit; it is {@code -1} only when no memory measure is configured.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PoolStats stats = pool.stats();
     * double hitRate = stats.hitRate();
     * System.out.println("Hit rate: " + (hitRate * 100) + "%");
     * System.out.println("Pool utilization: " + stats.size() + "/" + stats.capacity());
     * }</pre>
     *
     * @return a PoolStats object containing current pool statistics
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public PoolStats stats() throws IllegalStateException {
        assertNotClosed();

        // Check closed state here, not only through size(): a subclass whose size() does not check it would
        // otherwise report stats for a closed pool. The lock keeps size, put/eviction counts and memory usage
        // consistent with each other; hit/miss counts are updated after their operation releases the lock,
        // so they can be a moment ahead of or behind the rest.
        lock.lock();
        try {
            assertNotClosed();
            final int currentSize = size();
            final long currentHitCount = hitCount.get();
            final long currentMissCount = missCount.get();

            return new PoolStats(capacity, currentSize, putCount.get(), currentHitCount + currentMissCount, currentHitCount, currentMissCount,
                    evictionCount.get(), maxMemorySize <= 0 ? -1 : maxMemorySize, isMemoryTracked() ? totalDataSize.get() : -1);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Tells whether this pool records a memory charge for each admitted object, i.e. whether
     * {@link #totalDataSize} is meaningful. The base implementation answers {@code true} only when a
     * positive memory limit is configured; concrete pools override it to answer {@code true} whenever a
     * memory measure is configured, because they track charges even without a limit.
     *
     * @return {@code true} if memory usage is tracked and reported by {@link #stats()}
     */
    boolean isMemoryTracked() {
        return maxMemorySize > 0;
    }

    /**
     * Validates the settings and counters restored by deserialization against the rules the constructor
     * enforces, so a corrupted or crafted stream cannot produce a pool that a constructor would reject.
     * Concrete pools call it from their {@code readObject} before restoring any state.
     *
     * @param hasMemoryMeasure whether the deserialized pool has a memory measure
     * @throws InvalidObjectException if a setting is outside its constructor range (a negative capacity, eviction
     *         delay or memory limit; a balance factor that is not finite or not in (0, 1]; a {@code null} eviction
     *         policy; a positive memory limit without a memory measure), or if a counter is {@code null} or negative
     *         or the hit and miss counts add up to more than {@link Long#MAX_VALUE}
     */
    final void validateDeserializedBaseState(final boolean hasMemoryMeasure) throws InvalidObjectException {
        if (capacity < 0 || evictDelayInMillis < 0 || maxMemorySize < 0 || !Float.isFinite(balanceFactor) || balanceFactor <= 0f || balanceFactor > 1f
                || evictionPolicy == null || (maxMemorySize > 0 && !hasMemoryMeasure) || putCount == null || hitCount == null || missCount == null
                || evictionCount == null || totalDataSize == null || putCount.get() < 0 || hitCount.get() < 0 || missCount.get() < 0 || evictionCount.get() < 0
                // stats() reports hitCount + missCount as the get count; an overflowing sum makes every stats() call throw.
                || hitCount.get() > Long.MAX_VALUE - missCount.get()) {
            throw new InvalidObjectException("Invalid serialized pool configuration or counters");
        }
    }

    /**
     * Checks whether this pool is currently empty.
     * This is a convenience method equivalent to {@code size() == 0}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (pool.isEmpty()) {
     *     System.out.println("Pool has no available objects");
     * }
     * }</pre>
     *
     * @return {@code true} if the pool contains no objects, {@code false} otherwise
     * @throws IllegalStateException if the pool has been closed
     */
    @Override
    public boolean isEmpty() throws IllegalStateException {
        return size() == 0;
    }

    /**
     * Checks whether this pool has been closed.
     * Once closed, a pool cannot be reopened and operations that require the pool to be open
     * will throw {@link IllegalStateException}.
     *
     * @return {@code true} if the pool has been closed, {@code false} otherwise
     */
    @Override
    public boolean isClosed() {
        return isClosed;
    }

    /**
     * Verifies that this pool is not closed, throwing an exception if it is.
     * This method should be called at the beginning of any operation that requires the pool to be open.
     *
     * @throws IllegalStateException if the pool has been closed
     */
    protected void assertNotClosed() throws IllegalStateException {
        if (isClosed) {
            throw new IllegalStateException(ClassUtil.getCanonicalClassName(getClass()) + " has been closed");
        }
    }

}
