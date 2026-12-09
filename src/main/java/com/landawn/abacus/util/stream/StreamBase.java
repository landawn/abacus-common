/*
 * Copyright (C) 2016, 2017, 2018, 2019 HaiYang Li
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

package com.landawn.abacus.util.stream;

import java.io.Serial;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Array;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.LazyEvaluation;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.BooleanList;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Comparators;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.If.OrElse;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.IndexedByte;
import com.landawn.abacus.util.IndexedChar;
import com.landawn.abacus.util.IndexedDouble;
import com.landawn.abacus.util.IndexedFloat;
import com.landawn.abacus.util.IndexedInt;
import com.landawn.abacus.util.IndexedLong;
import com.landawn.abacus.util.IndexedShort;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.TriFunction;

/**
 * Abstract base class for stream implementations, providing common functionality and utilities
 * for both sequential and parallel stream operations.
 *
 * <p>This class serves as the foundation for all stream types in the framework, managing:
 * <ul>
 *   <li>Stream lifecycle and close handlers for resource management</li>
 *   <li>Parallel execution with configurable thread pools and executors</li>
 *   <li>Sorted stream state tracking with comparator support</li>
 *   <li>Common terminal and intermediate operations</li>
 * </ul>
 *
 * <p>Element processing is generally deferred until traversal; individual operations document
 * any eager behavior. It supports both sequential and parallel execution modes, with sophisticated
 * thread pool management to avoid deadlocks and optimize resource usage.
 *
 * <p>Stream sources and input collections, arrays, or iterables passed to stream operations are not
 * defensively snapshotted against external mutation and should not be modified while the stream is
 * being constructed or traversed; otherwise, unexpected behavior or results may occur.
 *
 * <p>Thread Pool Management:
 * This class maintains a shared thread pool for parallel operations. The pool is sized based
 * on platform capabilities (Android vs non-Android) and automatically creates temporary executors
 * when the default pool is heavily utilized to prevent deadlocks.
 *
 * <p>Resource Management:
 * Streams implement AutoCloseable and maintain a chain of close handlers that are executed
 * when the stream is closed, either explicitly or after a terminal operation completes.
 *
 * @param <T> the type of stream elements
 * @param <A> the type of array for toArray operations
 * @param <P> the type of predicate used in filtering operations (e.g., {@code Predicate<T>} for object streams)
 * @param <C> the type of consumer used in consumption operations (e.g., {@code Consumer<T>} for object streams)
 * @param <OT> the type of Optional returned by operations like {@code first()}, {@code last()}
 * @param <IT> the type of indexed element returned by {@code indexed()} operation
 * @param <ITER> the type of iterator returned by {@code iterator()} method
 * @param <S> the specific stream implementation type (self-type for fluent API)
 */
@SuppressWarnings("java:S6539")
@LazyEvaluation
abstract class StreamBase<T, A, P, C, OT, IT, ITER extends Iterator<T>, S extends BaseStream<T, A, P, C, OT, IT, ITER, S>>
        implements BaseStream<T, A, P, C, OT, IT, ITER, S> {
    static final Logger logger = LoggerFactory.getLogger(StreamBase.class);

    static final Object NONE = ClassUtil.newNullSentinel();

    static final int DEFAULT_CHARACTERISTICS_OBJ_JDK_STREAM = Spliterator.ORDERED | Spliterator.IMMUTABLE;
    static final int DEFAULT_CHARACTERISTICS_PRIMITIVE_JDK_STREAM = Spliterator.ORDERED | Spliterator.IMMUTABLE | Spliterator.NONNULL;

    static final String ERROR_MSG_FOR_NO_SUCH_EX = InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX;

    /**
     * Char array with value {@code ['n', 'u', 'l', 'l']}.
     */
    static final char[] NULL_CHAR_ARRAY = Strings.NULL.toCharArray();

    static final char[] ELEMENT_SEPARATOR_CHAR_ARRAY = Strings.ELEMENT_SEPARATOR.toCharArray();

    static final int MAX_WAIT_TIME_FOR_QUEUE_OFFER = 9; // unit is milliseconds
    static final int MAX_WAIT_TIME_FOR_QUEUE_POLL = 7; // unit is milliseconds

    static final int MAX_WAIT_TIME_FOR_QUEUE_OFFER_FOR_ADD_SUBSCRIBER = 30_000; // unit is milliseconds

    static final int MAX_BUFFERED_SIZE = 10240;
    static final int DEFAULT_BUFFERED_SIZE_PER_ITERATOR = 64;

    /**
     * Largest capacity for which {@code buffered(int)} and {@code Stream.newBoundedQueue(int)} use an
     * {@code ArrayBlockingQueue}, which allocates its whole backing array up front; a larger capacity gets a
     * {@code LinkedBlockingQueue} with the same capacity, which allocates per element, so a large bound is a limit
     * rather than an eager allocation. The same threshold as {@code Seq}'s constant of this name, and deliberately above
     * {@link #MAX_BUFFERED_SIZE}, which used to be the threshold and still sizes other buffers: with a
     * {@code LinkedBlockingQueue}, {@code buffered(20_000)} and {@code buffered(60_000)} over 2,000,000 elements took
     * about 1.5 times as long in Stream and twice as long in Seq (deep review 2026-11-30, round 11 E8 and round 12 D7).
     */
    static final int MAX_ARRAY_BLOCKING_QUEUE_CAPACITY = 1 << 16;

    // Largest array the sequential primitive mapMulti buffers may grow to (the usual VM array-size headroom).
    private static final int MAX_MAP_MULTI_BUFFER_SIZE = Integer.MAX_VALUE - 8;

    static final int BATCH_SIZE_FOR_FLUSH = 1000;

    static final int MAX_SIZE_FOR_PRINTLN = 1000;

    // deep review 2026-11-30 (round 11, E3): the longest text of one element in an exception message, as in Seq: an
    // element's toString() is arbitrary user data and may be huge or multi-line.
    static final int MAX_ELEMENT_LENGTH_IN_ERROR_MSG = 128;

    @SuppressWarnings("rawtypes")
    static final Comparator NULL_MIN_COMPARATOR = Comparators.nullsFirst();

    @SuppressWarnings("rawtypes")
    static final Comparator NULL_MAX_COMPARATOR = Comparators.nullsLast();

    @SuppressWarnings("rawtypes")
    static final Comparator NATURAL_COMPARATOR = Comparators.naturalOrder();

    @SuppressWarnings("rawtypes")
    static final Comparator REVERSED_COMPARATOR = Comparators.reverseOrder();

    static final Comparator<Character> CHAR_COMPARATOR = Character::compare;

    static final Comparator<Byte> BYTE_COMPARATOR = Byte::compare;

    static final Comparator<Short> SHORT_COMPARATOR = Short::compare;

    static final Comparator<Integer> INT_COMPARATOR = Integer::compare;

    static final Comparator<Long> LONG_COMPARATOR = Long::compare;

    static final Comparator<Float> FLOAT_COMPARATOR = Float::compare;

    static final Comparator<Double> DOUBLE_COMPARATOR = Double::compare;

    static final Comparator<IndexedByte> INDEXED_BYTE_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final Comparator<IndexedChar> INDEXED_CHAR_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final Comparator<IndexedShort> INDEXED_SHORT_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final Comparator<IndexedInt> INDEXED_INT_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final Comparator<IndexedLong> INDEXED_LONG_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final Comparator<IndexedFloat> INDEXED_FLOAT_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final Comparator<IndexedDouble> INDEXED_DOUBLE_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final Comparator<Indexed<?>> INDEXED_COMPARATOR = (a, b) -> N.compare(a.longIndex(), b.longIndex());

    static final LocalRunnable EMPTY_CLOSE_HANDLER = () -> {
        // do nothing.
    };

    static final int CORE_THREAD_POOL_SIZE = IOUtil.IS_PLATFORM_ANDROID //
            ? Math.max(64, IOUtil.CPU_CORES * 8) //
            : Math.max(256, IOUtil.CPU_CORES * 16);

    static final int MAX_THREAD_NUM_PER_OPERATION = IOUtil.IS_PLATFORM_ANDROID //
            ? Math.min(16, IOUtil.CPU_CORES) //
            : Math.min(64, IOUtil.CPU_CORES * 8);

    static final int DEFAULT_MAX_THREAD_NUM = Math.min(MAX_THREAD_NUM_PER_OPERATION, IOUtil.CPU_CORES);
    static final int DEFAULT_READING_THREAD_NUM = Math.min(MAX_THREAD_NUM_PER_OPERATION, IOUtil.CPU_CORES);

    static final int RESERVED_POOL_SIZE = CORE_THREAD_POOL_SIZE / 16; // To reduce the chance of deadlock.

    /** Keep-alive for a temporary fallback pool. Inert while core == max; it only bounds excess threads. */
    static final long TEMP_EXECUTOR_KEEP_ALIVE_SECONDS = 180L;

    // static final long MAX_WAIT_TO_BREAK_FOR_DEAD_LOCK = 6 * 60 * 1000; // 6 minutes

    static final SplitStrategy DEFAULT_SPLIT_STRATEGY = SplitStrategy.ITERATOR;

    private static final AtomicInteger ACTIVE_THREAD_NUM = new AtomicInteger();

    private static final ThreadPoolExecutor DEFAULT_THREAD_POOL_EXECUTOR;

    static final AsyncExecutor DEFAULT_ASYNC_EXECUTOR;

    // The shared pool, with each task counted in ACTIVE_THREAD_NUM: see executor().
    private static final Executor COUNTED_DEFAULT_EXECUTOR = StreamBase::executeCounted;

    static {
        // TODO dead lock if the total thread number started by this stream and its upstream is bigger than CORE_THREAD_POOL_SIZE(or CORE_THREAD_POOL_SIZE_FOR_ANDROID for Android).
        // If the total thread number started by this stream and its down stream is big, please specified its owner {@code Executor} by {@code parallel(..., Executor)}.

        // UPDATE: resolved for this shared default executor only, by StreamBase.checkAsyncExecutor/execute(...), which fall back to
        // a temporary pool when it is too busy. A caller-supplied Executor gets no such fallback: it must be sized as documented
        // on the Executor-taking parallel(...) overloads, or the pipeline can deadlock.

        // Core pool size and maximum pool size must be the same; otherwise it hangs.
        //    final ThreadPoolExecutor threadPoolExecutor = new ThreadPoolExecutor(//
        //            N.max(64, IOUtil.CPU_CORES * 8), // coreThreadPoolSize
        //            MAX_THREAD_POOL_SIZE, // maxThreadPoolSize
        //            180L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());

        // final ThreadPoolExecutor threadPoolExecutor = Executors.newFixedThreadPool(CORE_THREAD_POOL_SIZE);

        final AtomicInteger poolThreadCount = new AtomicInteger();
        final ThreadPoolExecutor threadPoolExecutor = new ThreadPoolExecutor(//
                CORE_THREAD_POOL_SIZE, // coreThreadPoolSize
                CORE_THREAD_POOL_SIZE, // maxThreadPoolSize
                180L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
                    final Thread thread = new Thread(r, "abacus-stream-" + poolThreadCount.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });

        threadPoolExecutor.setRejectedExecutionHandler((r, executor) -> {
            // deep review 2026-11-27 G17: the queue is unbounded, so a rejection means the pool was shut down - by the JVM
            // shutdown hook below, for a stream still running in another hook or a daemon thread. Say so.
            if (executor.isShutdown()) {
                throw new RejectedExecutionException("The shared stream thread pool has been shut down (JVM shutdown in progress)");
            }

            // Otherwise it should not happen, throw exception.
            throw new RejectedExecutionException("No task should be rejected by thread pool. This is an unexpected behavior");
        });

        threadPoolExecutor.allowCoreThreadTimeOut(true);

        DEFAULT_THREAD_POOL_EXECUTOR = threadPoolExecutor;

        DEFAULT_ASYNC_EXECUTOR = new AsyncExecutor(threadPoolExecutor) {
            @Override
            protected <R> ContinuableFuture<R> execute(final FutureTask<? extends R> futureTask)
                    throws IllegalArgumentException, IllegalStateException, RejectedExecutionException {
                N.checkArgNotNull(futureTask, cs.futureTask);

                ACTIVE_THREAD_NUM.incrementAndGet();
                return submitReservedFutureTask(futureTask);
            }

            @Override
            public void shutdown() {
                throw new UnsupportedOperationException("Cannot shut down the shared default stream executor");
            }

            @Override
            public void shutdownAndAwait(final long terminationTimeout, final TimeUnit timeUnit) {
                throw new UnsupportedOperationException("Cannot shut down the shared default stream executor");
            }
        };

        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {

                logger.info("Starting Stream shutdown");

                try {
                    threadPoolExecutor.shutdown();

                    // deep review 2026-12-04 G18: wait, without shutdownNow(), so that work still in flight at exit (a
                    // parallel or buffered stage, an async task) can finish rather than be interrupted. An abandoned
                    // (never closed) parallel or buffered stage whose workers are blocked, e.g. on a full queue that is
                    // no longer drained, keeps the pool from terminating, so this wait runs out and JVM exit is delayed
                    // by up to 120 seconds (the workers are daemons and end with the JVM).
                    //noinspection ResultOfMethodCallIgnored
                    threadPoolExecutor.awaitTermination(120, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    logger.warn("Not all Stream tasks completed successfully before shutdown");
                } finally {
                    logger.info("Stream shutdown completed");
                }
            }));
        } catch (final IllegalStateException | SecurityException e) {
            // Worker threads are already daemons; allow StreamBase to initialize cleanly if loaded during JVM shutdown.
            logger.warn("Failed to register Stream shutdown hook", e);
        }
    }

    @SuppressWarnings("rawtypes")
    static final BiConsumer collectingCombiner = (t, u) -> {
        // A Multiset is a Collection, handled by the first branch: Multiset.addAll(Collection) adds a Multiset argument's
        // counts (deep review 2026-11-27 G17: a separate, unreachable Multiset branch followed the Map/StringBuilder ones).
        if (t instanceof Collection coll) {
            coll.addAll((Collection) u);
        } else if (t instanceof Map map) {
            map.putAll((Map) u);
        } else if (t instanceof StringBuilder sb) {
            sb.append((StringBuilder) u);
        } else if (t instanceof Multimap multimap) {
            multimap.putValues((Multimap) u);
        } else if (t instanceof IntList list) {
            list.addAll((IntList) u);
        } else if (t instanceof LongList list) {
            list.addAll((LongList) u);
        } else if (t instanceof DoubleList list) {
            list.addAll((DoubleList) u);
        } else if (t instanceof BooleanList list) {
            list.addAll((BooleanList) u);
        } else if (t instanceof CharList list) {
            list.addAll((CharList) u);
        } else if (t instanceof ByteList list) {
            list.addAll((ByteList) u);
        } else if (t instanceof ShortList list) {
            list.addAll((ShortList) u);
        } else if (t instanceof FloatList list) {
            list.addAll((FloatList) u);
        } else {
            throw new IllegalArgumentException(ClassUtil.getCanonicalClassName(t.getClass())
                    + " cannot be combined by default. Only Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList are supported");
        }
    };

    private final boolean sorted;
    private final Comparator<? super T> cmp;
    private Deque<LocalRunnable> closeHandlers;
    // An open stream needs no extra allocation. Registration and cached-view creation install a private
    // lock only when needed. Closing replaces either open state with a row reservation or the owning thread.
    // deep review 2026-11-30 (round 13, F1): a contended close holds the record of the close (InternalUtil.newCloseWait)
    // here. The closers that wait are recorded in one place for streams and Seq (com.landawn.abacus.util.CloseWaits,
    // reached through the @Internal bridge methods of InternalUtil), so that a close cycle through a stream and a
    // sequence is recognised; it used to be a wait-for graph of StreamBase's own, which Seq's did not see.
    private volatile Object closeState;
    private static final Object HANDLERS_DONE = new Object();
    private static final VarHandle CLOSE_STATE;

    static {
        try {
            CLOSE_STATE = MethodHandles.lookup().findVarHandle(StreamBase.class, "closeState", Object.class);
        } catch (final ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static final class RegistrationLock {
        private volatile JdbcRowClose[] rows;

        private RegistrationLock(final JdbcRowClose[] rows) {
            this.rows = rows;
        }
    }

    /**
     * Creates a stream carrying the given sortedness hint and close handlers.
     * The handler collection is adopted as-is when it is already a {@link LocalArrayDeque};
     * otherwise its elements are copied into a new one, so later changes to the caller's collection
     * do not affect this stream.
     *
     * @param sorted {@code true} if the elements are known to be sorted by {@code comparator}
     * @param comparator the comparator the elements are sorted by, or {@code null} for natural ordering;
     *        meaningful only when {@code sorted} is {@code true}
     * @param closeHandlers the handlers to run when this stream is closed; may be {@code null} or empty
     */
    StreamBase(final boolean sorted, final Comparator<? super T> comparator, final Collection<LocalRunnable> closeHandlers) {
        this.closeHandlers = isEmptyCloseHandlers(closeHandlers) ? null
                : (closeHandlers instanceof LocalArrayDeque ? (LocalArrayDeque<LocalRunnable>) closeHandlers : new LocalArrayDeque<>(closeHandlers));

        if (this.closeHandlers != null) {
            final JdbcRowClose[] rows = jdbcRowsIn(this.closeHandlers);
            if (rows != null) {
                closeState = new RegistrationLock(rows);
            }
        }

        this.sorted = sorted;
        this.cmp = comparator;
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if this stream is already closed
     * @throws IllegalArgumentException if {@code permitsPerSecond} is negative, zero, or NaN; this stream is closed
     */
    @Override
    public S rateLimited(final double permitsPerSecond) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        // Validate through the closing check (same condition and message as RateLimiter.create) so an invalid rate
        // releases this stream like every other argument check here, instead of leaving it - and its source - open.
        checkArgument(permitsPerSecond > 0.0, "rate must be positive: %s", permitsPerSecond);

        return rateLimited(com.landawn.abacus.util.RateLimiter.create(permitsPerSecond));
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if this stream is already closed
     * @throws IllegalArgumentException if {@code duration} is {@code null} or negative; this stream is closed
     * @throws ArithmeticException if {@code duration} cannot be represented as a {@code long} number of milliseconds;
     *         the stream is closed before the exception propagates
     */
    @Override
    public S delay(final java.time.Duration duration) throws IllegalStateException, IllegalArgumentException, ArithmeticException {
        assertNotClosed();
        checkArgNotNull(duration, cs.duration);

        if (duration.isNegative()) {
            // deep review 2026-11-30 (round 12, D6): a negative duration is rejected, as Seq.delay(java.time.Duration)
            // rejects it and with its message, before any conversion: toMillis() turns a value between -1 ms and 0 into 0
            // and overflows for a huge one. The check closes this stream, as every argument check here does.
            checkArgument(false, "'" + cs.duration + "' cannot be negative: " + duration);
        }

        final long millis;

        try {
            millis = duration.toMillis();
        } catch (final ArithmeticException e) {
            // An unrepresentable duration is an argument failure like delay(null): release this stream (and its
            // source) as every other argument check here does, but keep the documented ArithmeticException type.
            closeAfterFailure(e);

            throw e;
        }

        return delay(com.landawn.abacus.util.Duration.ofMillis(millis));
    }

    /**
     * {@inheritDoc}
     *
     * @see #shuffled(Random)
     */
    @Override
    public S shuffled() throws IllegalStateException {
        assertNotClosed();

        // Shuffling is not a security operation: a shared SecureRandom made this 17-45x slower than
        // shuffled(new Random()) and serialised concurrent shuffles on its lock. A fresh Random per call (rather than
        // ThreadLocalRandom.current(), as CommonUtil.shuffle uses) because the shuffle runs lazily, possibly on
        // another thread than the one that called this method.
        return shuffled(new Random());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public S skipAndLimit(final long offset, final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(offset, cs.offset);
        checkArgNotNegative(maxSize, cs.maxSize);

        // Long.MAX_VALUE is a finite quota; an unbounded source must still stop after that many elements.
        if (offset == 0) {
            return limit(maxSize);
        } else {
            return skip(offset).limit(maxSize);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public OT elementAt(final long position) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        if (position == 0) {
            return first();
        } else {
            //noinspection resource
            return skip(position).first();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ImmutableList<T> toImmutableList() throws IllegalStateException {
        assertNotClosed();

        return ImmutableList.wrap(toList());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ImmutableSet<T> toImmutableSet() throws IllegalStateException {
        assertNotClosed();

        return ImmutableSet.wrap(toSet());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public A toArray() throws IllegalStateException {
        assertNotClosed();

        return toArray(true);
    }

    /**
     * Drains this stream into a newly allocated array, optionally leaving the stream open.
     * Subclasses implement the actual traversal; {@link #toArray()} calls it with {@code true}.
     *
     * @param closeStream {@code true} to close this stream once the array has been filled,
     *        {@code false} to leave it open for a follow-up intermediate operation
     * @return a new array holding the remaining elements in encounter order
     * @throws IllegalStateException if the stream is already closed.
     */
    protected abstract A toArray(boolean closeStream) throws IllegalStateException;

    /**
     * Drains this stream into an array for use by an intermediate operation that needs the whole
     * content materialized (sorting, reversing, shuffling, ...). The stream is closed after this call.
     *
     * @return a new array holding the remaining elements in encounter order
     */
    protected A toArrayForIntermediateOp() {
        // return toArray(false);

        return toArray(true);
    }

    /**
     * Returns the elements of this stream as an array plus the {@code [fromIndex, toIndex)} range
     * within it that is actually in use, for intermediate operations that can use an existing array range.
     * Array-backed subclasses override this to hand back their existing backing array instead of a
     * copy, so callers must treat the returned array as read-only.
     *
     * @return a triple of (backing array, inclusive start index, exclusive end index)
     * @throws IllegalStateException if the stream is already closed
     */
    // Try to avoid unnecessary copy of an array if possible
    protected Tuple3<A, Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        // final A a = toArray(false);

        final A a = toArray(true);
        return Tuple.of(a, 0, Array.getLength(a));
    }

    /**
     * Returns whether this stream has no elements. Depending on the subclass this may consume the
     * source, so it is meant for internal use by operations that immediately act on the answer.
     *
     * @return {@code true} if this stream has no elements
     */
    protected abstract boolean isEmpty();

    /**
     * {@inheritDoc}
     *
     * @see #throwIfEmpty(Supplier)
     */
    @Override
    public S throwIfEmpty() throws IllegalStateException {
        assertNotClosed();

        return throwIfEmpty(Suppliers.newNoSuchElementException());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public S throwIfEmpty(final Supplier<? extends RuntimeException> exceptionSupplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        return ifEmpty(() -> {
            throw N.requireNonNull(exceptionSupplier.get(), "exceptionSupplier returned null");
        });
    }

    /**
     * {@inheritDoc}
     *
     * <p>This stream is closed after this call in every case: when it is empty, after {@code function} has run, and when
     * {@code function} fails.
     */
    @Override
    public <R, E extends Exception> Optional<R> applyIfNotEmpty(final Throwables.Function<? super S, ? extends R, E> function)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(function, cs.function);

        try {
            if (isEmpty()) {
                return Optional.empty();
            } else {
                return Optional.of(function.apply((S) this));
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>This stream is closed after this call in every case: when it is empty, after {@code action} has run, and when
     * {@code action} fails.
     */
    @Override
    public <E extends Exception> OrElse acceptIfNotEmpty(final Throwables.Consumer<? super S, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            if (isEmpty()) {
                return OrElse.FALSE;
            } else {
                action.accept((S) this);
                return OrElse.TRUE;
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void println() throws IllegalStateException {
        assertNotClosed();

        final List<T> list = sequential().limit(MAX_SIZE_FOR_PRINTLN + 1).toList();

        if (list.size() > MAX_SIZE_FOR_PRINTLN) {
            N.println(Strings.join(list.subList(0, MAX_SIZE_FOR_PRINTLN), ", ", "[", ", ...]"));
        } else {
            N.println(Strings.join(list, ", ", "[", "]"));
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isParallel() {
        // The sequential implementation; the parallel stream classes override it.
        return false;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public S sequential() throws IllegalStateException {
        assertNotClosed();

        // The sequential implementation returns this stream itself; the parallel stream classes override it.
        return (S) this;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public S parallel() throws IllegalStateException {
        assertNotClosed();

        return parallel(DEFAULT_MAX_THREAD_NUM);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public S parallel(final int maxThreadNum) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);

        return parallel(checkMaxThreadNum(maxThreadNum, DEFAULT_ASYNC_EXECUTOR), DEFAULT_SPLIT_STRATEGY, DEFAULT_ASYNC_EXECUTOR, false);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public S parallel(final Executor executor) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(executor, cs.executor);

        return parallel(DEFAULT_MAX_THREAD_NUM, executor);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public S parallel(final int maxThreadNum, final Executor executor) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);
        checkArgNotNull(executor, cs.executor);

        final AsyncExecutor asyncExecutor = createAsyncExecutor(executor);

        return parallel(checkMaxThreadNum(maxThreadNum, asyncExecutor), DEFAULT_SPLIT_STRATEGY, asyncExecutor, false);
    }

    /**
     * {@inheritDoc}
     */
    @SuppressWarnings("deprecation")
    @Override
    public S parallel(final ParallelSettings parallelSettings) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(parallelSettings, cs.parallelSettings);
        checkArgNotNegative(parallelSettings.maxThreadNum(), "parallelSettings.maxThreadNum()");

        final int maxThreadNum = parallelSettings.maxThreadNum() == 0 ? DEFAULT_MAX_THREAD_NUM : parallelSettings.maxThreadNum();
        final SplitStrategy splitStrategy = parallelSettings.splitStrategy() == null ? DEFAULT_SPLIT_STRATEGY : parallelSettings.splitStrategy();
        final AsyncExecutor asyncExecutor = parallelSettings.executor() == null ? DEFAULT_ASYNC_EXECUTOR : createAsyncExecutor(parallelSettings.executor());
        final int checkedMaxThreadNum = checkMaxThreadNum(maxThreadNum, asyncExecutor);
        // final int checkedVirtualTaskNum = checkExecutorNumForVirtualThread(checkedMaxThreadNum, ps.executorNumForVirtualThread());

        return parallel(checkedMaxThreadNum, splitStrategy, asyncExecutor, false);
    }

    /**
     * Returns a parallel stream with the same elements as this one, using the fully resolved
     * settings. All the public {@code parallel(...)} overloads normalize their arguments and then
     * funnel into this method, so subclasses only have to implement this single form.
     *
     * @param maxThreadNum the number of worker threads to use; already resolved to a positive value
     * @param splitStrategy how the source is split among the workers; never {@code null}
     * @param asyncExecutor the executor the workers are submitted to; never {@code null}
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered
     *        parallel stage stops early or closes
     * @return an equivalent parallel stream
     * @throws IllegalStateException if the stream is already closed.
     */
    protected abstract S parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException;

    /**
     * Resolves a requested thread count into the count that will actually be used.
     * {@code 0} means "unspecified" and maps to {@link #DEFAULT_MAX_THREAD_NUM}. A request larger
     * than {@link #MAX_THREAD_NUM_PER_OPERATION} is capped at that limit when the shared default
     * executor is used, because the shared pool has to stay available to the rest of the pipeline;
     * with a caller-supplied executor the request is honored as given.
     *
     * @param maxThreadNum the requested number of threads; must not be negative
     * @param asyncExecutor the executor that will run the tasks; {@code null} means the default one
     * @return the number of threads to actually use
     */
    static int checkMaxThreadNum(final int maxThreadNum, final AsyncExecutor asyncExecutor) {
        if (maxThreadNum == 0) {
            return DEFAULT_MAX_THREAD_NUM;
        } else if ((asyncExecutor == null || asyncExecutor == DEFAULT_ASYNC_EXECUTOR) && maxThreadNum > MAX_THREAD_NUM_PER_OPERATION) {
            //    throw new IllegalArgumentException("'maxThreadNum' must be >= 0 and <= " + MAX_THREAD_NUM_PER_OPERATION
            //            + " for default Executor. To parallelize Stream with bigger thread number, Please specify Executor.");

            //  should and why if yes?
            // parallel(Executor) will be used for bigger thread number and virtual thread support.
            return MAX_THREAD_NUM_PER_OPERATION;

        }

        return maxThreadNum;
    }

    /**
     * Returns {@code (carry * 2^64 + sum) / count}, correctly rounded to {@code double} (round half to even).
     *
     * <p>The quotient is computed with at least 55 significant bits and a non-zero remainder is folded into its lowest
     * bit as a sticky bit, so the single correctly rounded {@link BigInteger#doubleValue()} rounds the exact mean. Runs
     * once per {@code average()} call, only after an overflow.</p>
     *
     * @param carry the signed number of 2^64 wraps of {@code sum}
     * @param sum the wrapped low 64 bits of the total, as a signed {@code long}
     * @param count the number of elements, positive
     * @return the correctly rounded mean
     */
    protected static double exactMean(final long carry, final long sum, final long count) {
        final BigInteger total = BigInteger.valueOf(carry).shiftLeft(Long.SIZE).add(BigInteger.valueOf(sum));
        final BigInteger magnitude = total.abs();
        final BigInteger divisor = BigInteger.valueOf(count);
        // magnitude / divisor > 2^(magnitude.bitLength() - divisor.bitLength() - 1), so this shift gives a quotient >= 2^54.
        final int shift = Math.max(0, 55 - (magnitude.bitLength() - divisor.bitLength()));
        final BigInteger[] quotientAndRemainder = magnitude.shiftLeft(shift).divideAndRemainder(divisor);
        final BigInteger quotient = quotientAndRemainder[1].signum() == 0 ? quotientAndRemainder[0] : quotientAndRemainder[0].setBit(0);
        // |mean| >= 2^-64 here (or 0), so the power-of-two scaling is exact.
        final double mean = Math.scalb(quotient.doubleValue(), -shift);

        return total.signum() < 0 ? -mean : mean;
    }

    /**
     * {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public <SS extends BaseStream> SS sps(final Function<? super S, ? extends SS> operation)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(operation, cs.operation);

        if (isParallel()) {
            return linkCloseToThisAfter(() -> (SS) checkOpsResult(operation.apply((S) this)).sequential());
        } else {
            return linkCloseToThisAfter(() -> (SS) checkOpsResult(operation.apply(this.parallel())).sequential());
        }
    }

    /**
     * {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public <SS extends BaseStream> SS sps(final int maxThreadNum, final Function<? super S, ? extends SS> operation)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);
        checkArgNotNull(operation, cs.operation);

        final int checkedMaxThreadNum = checkMaxThreadNum(maxThreadNum, asyncExecutor());

        if (isParallel() && checkedMaxThreadNum == maxThreadNum()) {
            return linkCloseToThisAfter(() -> (SS) checkOpsResult(operation.apply((S) this)).sequential());
        } else {
            // final int checkedVirtualTaskNum = checkExecutorNumForVirtualThread(checkedMaxThreadNum);

            return linkCloseToThisAfter(
                    () -> (SS) checkOpsResult(operation.apply(parallel(checkedMaxThreadNum, splitStrategy(), asyncExecutor(), cancelUncompletedThreads())))
                            .sequential());
        }
    }

    /**
     * {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public <SS extends BaseStream> SS sps(final int maxThreadNum, final Executor executor, final Function<? super S, ? extends SS> operation)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);
        checkArgNotNull(executor, cs.executor);
        checkArgNotNull(operation, cs.operation);

        final AsyncExecutor asyncExecutor = createAsyncExecutor(executor);

        return linkCloseToThisAfter(() -> (SS) checkOpsResult(
                operation.apply(parallel(checkMaxThreadNum(maxThreadNum, asyncExecutor), splitStrategy(), asyncExecutor, cancelUncompletedThreads())))
                        .sequential());
    }

    /**
     * {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public <SS extends BaseStream> SS psp(final Function<? super S, ? extends SS> operation)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(operation, cs.operation);

        if (isParallel()) {
            return linkCloseToThisAfter(() -> {
                final SS res = checkOpsResult(operation.apply(this.sequential()));
                if (res instanceof StreamBase sb) {
                    return (SS) sb.parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
                }
                final Executor exec = asyncExecutor() == DEFAULT_ASYNC_EXECUTOR ? null : asyncExecutor().getExecutor();
                return (SS) res.parallel(new ParallelSettings(maxThreadNum(), splitStrategy(), exec));
            });
        } else {
            return linkCloseToThisAfter(() -> (SS) checkOpsResult(operation.apply((S) this)).parallel());
        }
    }

    /**
     * {@inheritDoc}
     */
    @SuppressWarnings("rawtypes")
    @Override
    public <RS extends BaseStream> RS transform(final Function<? super S, ? extends RS> transfer)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(transfer, cs.transfer);

        // final Supplier<RS> delayInitializer = () ->  transfer.apply((S) this);
        //
        // Stream.defer(delayInitializer)... to RS

        // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException, thrown inside
        // linkCloseToThisAfter so that this stream is closed first, as on any failure of transfer (and as Seq.transform).
        // It used to close this stream and return null.
        return linkCloseToThisAfter(() -> N.requireNonNull(transfer.apply((S) this), "transfer returned null")); // TODO not lazy evaluation?
    }

    /**
     * Evaluates {@code operator} - a caller-supplied {@code operation}/{@code transfer} function and the stream plumbing
     * around it - and links the result to this stream's lifecycle.
     *
     * <p>The evaluation has to happen inside this method rather than in the argument expression: if it throws,
     * there is no result to hand ownership of this stream to, so this stream must be closed here or it leaks
     * along with any file or JDBC handle behind it. That is the same reasoning {@link #linkCloseToThis(BaseStream)}
     * already applies to a function that returns {@code null}, and what the sibling {@code Seq.transform} does
     * via {@code closeAfterFailure}.</p>
     *
     * @param <RS> the returned stream type
     * @param operator supplies the stream produced by the caller-supplied function
     * @return the produced stream, linked to this stream's lifecycle
     */
    @SuppressWarnings("rawtypes")
    <RS extends BaseStream> RS linkCloseToThisAfter(final Supplier<RS> operator) {
        final RS result;

        try {
            result = operator.get();
        } catch (final Throwable e) {
            // A callback and a close handler can throw the same instance; self-suppression must not replace it.
            closeAfterFailure(e);

            throw e;
        }

        return linkCloseToThis(result);
    }

    /**
     * Registers this stream's {@code close()} on {@code result}, so that closing the stream returned by a
     * "hand the pipeline to a function" operation also releases this one.
     *
     * <p>Without this, an {@code operation}/{@code transfer} function that ignores its input - or builds its result
     * from another source - leaves this stream, and any file or JDBC handle behind it, open forever. When the
     * function does consume its input the link is redundant but harmless: {@link #close()} is idempotent.
     *
     * @param <RS> the returned stream type
     * @param result the stream produced by the caller-supplied function; may be {@code null}
     * @return {@code result}, linked to this stream's lifecycle; {@code result} itself if it is this stream;
     *         or {@code null} if {@code result} is {@code null}, in which case this stream is closed first
     * @throws IllegalStateException if {@code result} is already closed (this stream is then closed too)
     */
    @SuppressWarnings("rawtypes")
    <RS extends BaseStream> RS linkCloseToThis(final RS result) {
        if (result == null) {
            // A function that returns null cannot be chained; still release this stream rather than leak it.
            close();

            return null;
        }

        if (result == this) {
            // A function that closed and returned its own argument: nothing to link, but a closed result is rejected
            // here, as for any other closed result, instead of failing only at its next use.
            if (isClosed()) {
                throw new IllegalStateException("This stream is already closed.");
            }

            return result;
        }

        try {
            return (RS) result.onClose(newCloseHandler(this));
        } catch (final Throwable e) {
            // The link failed (typically: the function returned a stream that is already closed, so onClose throws
            // IllegalStateException). Nothing owns this stream now, so release it before the failure propagates.
            try {
                close();
            } catch (final Throwable e2) {
                if (e2 != e) {
                    e.addSuppressed(e2);
                }
            }

            throw e;
        }
    }

    /**
     * Rejects a {@code null} stream returned by an {@code sps}/{@code psp} {@code operation} function, which cannot be
     * switched back to sequential/parallel mode. Called inside {@link #linkCloseToThisAfter(Supplier)}, so this
     * stream is closed when the check fails.
     *
     * @param <SS> the stream type
     * @param result the value returned by the {@code operation} function
     * @return {@code result} if it is not {@code null}
     * @throws NullPointerException if {@code result} is {@code null}
     */
    @SuppressWarnings("rawtypes")
    static <SS extends BaseStream> SS checkOpsResult(final SS result) throws NullPointerException {
        // deep review 2026-11-30 (round 13, F8): the message names the parameter (operation), as Seq.sps does since
        // round 12 (was "ops returned null").
        return N.requireNonNull(result, "operation returned null");
    }

    /**
     * Returns the number of worker threads this stream runs on.
     * Parallel implementations override this; a sequential stream always reports {@code 1}.
     *
     * @return the number of worker threads; {@code 1} for a sequential stream
     */
    protected int maxThreadNum() {
        // throw new UnsupportedOperationException();

        // ignore, do nothing if it's a sequential stream.
        return 1; //NOSONAR
    }

    /**
     * Returns the strategy used to split the source among worker threads.
     * Parallel implementations override this; a sequential stream reports the default strategy,
     * which is only used when the pipeline is later switched to parallel.
     *
     * @return the split strategy; never {@code null}
     */
    protected SplitStrategy splitStrategy() {
        // throw new UnsupportedOperationException();

        // ignore, do nothing if it's a sequential stream.
        return DEFAULT_SPLIT_STRATEGY;
    }

    /**
     * Returns the executor this stream submits its worker tasks to.
     * Parallel implementations override this; a sequential stream reports the shared default
     * executor, which is only used when the pipeline is later switched to parallel.
     *
     * @return the executor; never {@code null}
     */
    protected AsyncExecutor asyncExecutor() {
        // throw new UnsupportedOperationException();

        // ignore, do nothing if it's a sequential stream.
        return DEFAULT_ASYNC_EXECUTOR;
    }

    /**
     * Returns this stream's close handlers, in the order they will be run.
     * The returned deque is the live internal one, not a copy, and may be {@code null} when no
     * handler has been registered.
     *
     * @return the close handlers of this stream, or {@code null} if there are none
     */
    protected Deque<LocalRunnable> closeHandlers() {
        return closeHandlers;
    }

    /**
     * Returns whether this stream is known to be sorted, so that operations such as
     * {@code sorted()} or {@code distinct()} can take a cheaper path.
     * {@code false} only means "not known to be sorted" &mdash; the elements may still happen to be in order.
     *
     * @return {@code true} if this stream is known to be sorted
     */
    protected boolean isSorted() {
        return sorted;
    }

    /**
     * Returns the comparator this stream is known to be sorted by.
     * A {@code null} result means natural ordering when {@link #isSorted()} is {@code true}, and
     * carries no meaning otherwise.
     *
     * @return the sort comparator, or {@code null} for natural ordering / unknown ordering
     */
    protected Comparator<? super T> comparator() {
        return cmp;
    }

    /**
     * Returns an {@link Executor} that runs tasks on the shared default thread pool used by parallel streams that
     * were not given an executor of their own. Every task is counted as an active task of that pool while it is
     * queued or running, as the parallel stages' own submissions are, so a parallel stage started meanwhile falls
     * back to a temporary pool rather than queueing behind it when the shared pool is too busy.
     *
     * @return an executor for the shared default thread pool
     */
    protected static Executor executor() {
        // deep review 2026-11-27 G17: was the raw pool (DEFAULT_ASYNC_EXECUTOR.getExecutor()). Stream.addSubscriber runs its
        // subscriber - a task that may block for the whole life of the main stream - through it, and that occupied a pool
        // thread without being counted in ACTIVE_THREAD_NUM, so the busy-pool fallback of execute(..) could not see it.
        return COUNTED_DEFAULT_EXECUTOR;
    }

    private static void executeCounted(final Runnable command) {
        // NullPointerException, as java.util.concurrent.Executor#execute specifies (and ThreadPoolExecutor throws).
        N.requireNonNull(command, cs.command);

        ACTIVE_THREAD_NUM.incrementAndGet();
        boolean submitted = false;

        try {
            DEFAULT_THREAD_POOL_EXECUTOR.execute(() -> {
                try {
                    command.run();
                } finally {
                    ACTIVE_THREAD_NUM.decrementAndGet();
                }
            });

            submitted = true;
        } finally {
            if (!submitted) {
                ACTIVE_THREAD_NUM.decrementAndGet();
            }
        }
    }

    /**
     * Returns whether unfinished worker threads should be cancelled when a buffered parallel stage stops early or
     * closes. Parallel implementations override this; a sequential stream reports
     * {@code false} because it has no workers to cancel.
     *
     * @return {@code true} if uncompleted worker threads should be cancelled
     */
    protected boolean cancelUncompletedThreads() {
        // throw new UnsupportedOperationException();

        // ignore, do nothing if it's a sequential stream.
        return false;
    }

    /**
     * Wraps a caller-supplied {@link Executor} in an {@link AsyncExecutor}. The wrapper never owns
     * the executor, so it is not shut down when the stream completes.
     *
     * @param executor the executor to wrap
     * @return an {@code AsyncExecutor} delegating to {@code executor}
     */
    final AsyncExecutor createAsyncExecutor(final Executor executor) {
        return new AsyncExecutor(executor);
    }

    /**
     * Returns whether {@link #close()} has been called on this stream: its close handlers have run, are running, or
     * have been deferred to the end of an in-flight JDBC row. Once closed, operations requiring an open stream fail
     * with an {@code IllegalStateException}.
     *
     * @return {@code true} if this stream has been closed
     */
    protected boolean isClosed() {
        final Object state = closeState;
        return state != null && !(state instanceof RegistrationLock);
    }

    /** Serializes registration and cached-view publication with the initial close claim. */
    final RegistrationLock closeRegistrationLock() {
        Object state = closeState;
        if (state == null) {
            final RegistrationLock lock = new RegistrationLock(null);
            state = CLOSE_STATE.compareAndExchange(this, null, lock);
            if (state == null) {
                return lock;
            }
        }
        if (state instanceof RegistrationLock lock) {
            return lock;
        }
        throw new IllegalStateException("This stream is already closed.");
    }

    JdbcRowClose[] jdbcRows() {
        final Object state = closeState;
        return state instanceof RegistrationLock lock ? lock.rows : (state instanceof JdbcRowClose[] rows ? rows : null);
    }

    /**
     * Detaches and returns any cached sequential view owned by a parallel stream so {@link #close()} can close it
     * after any {@link JdbcRowClose} wait/deferral and this stream's own handlers. Only the close owner
     * invokes this after closing registration, so a new view cannot be published during detachment.
     * An overriding stream must publish its view while holding {@link #closeRegistrationLock()}: {@link #close()} does
     * not call this method for a stream that has neither close handlers nor that lock.
     *
     * @return the cached sequential stream, which the close owner closes after this stream's own handlers have run
     *         and the waiting closers have been released, or {@code null} if there is none
     */
    protected BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachSequentialForClose() {
        return null;
    }

    /**
     * {@inheritDoc}
     *
     * <p>This implementation registers the handler on this stream and returns this stream. Each registration runs at
     * most once, however often this stream (or a stream derived from it) is closed.
     */
    @Override
    public S onClose(final Runnable closeHandler) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(closeHandler, cs.closeHandler);

        if (isEmptyCloseHandler(closeHandler)) {
            return (S) this;
        }

        final RegistrationLock lock = closeRegistrationLock();
        synchronized (lock) {
            assertNotClosed();

            this.closeHandlers = mergeCloseHandler(closeHandler);
            if (closeHandler instanceof JdbcRowClose || (closeHandler instanceof CloseHandlerGroup group && group.jdbcRows != null)) {
                lock.rows = jdbcRowsIn(this.closeHandlers);
            }
        }

        return (S) this;
    }

    /**
     * {@inheritDoc}
     *
     * <p>If a close handler throws, the remaining handlers still run and distinct later failures are suppressed on the
     * first one; a failure thrown by several handlers (the same instance) is reported once, as Java forbids
     * self-suppression. A cycle of concurrent closes may also run through a {@code com.landawn.abacus.util.Seq}, whose
     * closes record their waiting closers in the same place. When an in-flight JDBC row participates, its owner's nested
     * close can return so the row finishes before downstream cleanup; a close of the JDBC stream from the row-owning
     * callback (or one interrupted while it waits for an in-flight row) defers the handlers to the row's end. A parallel
     * stream closes its cached sequential view after completing its own handlers, so a concurrent close of the parallel
     * stream may return during that phase; the closer responsible for the view waits for its handlers.
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void close() {
        final Thread me = Thread.currentThread();
        while (true) {
            final Object state = closeState;
            if (state == HANDLERS_DONE || state == me) {
                return;
            }

            final JdbcRowClose[] rows;
            if (state == null) {
                if (closeHandlers == null) {
                    // deep review 2026-12-04 G18: nothing was ever registered on this stream - no handler, and no
                    // registration lock, so no cached sequential view either (the parallel streams publish theirs under
                    // that lock) - so there is nothing to run: one CAS publishes the end state. Such a stream is typically
                    // one of the many short-lived children of a flatMap, each closed once.
                    if (CLOSE_STATE.compareAndSet(this, null, HANDLERS_DONE)) {
                        return;
                    }
                } else if (CLOSE_STATE.compareAndSet(this, null, me)) {
                    break;
                }
                continue;
            } else if (state instanceof RegistrationLock lock) {
                synchronized (lock) {
                    if (closeState != lock) {
                        continue;
                    }
                    rows = lock.rows;
                    closeState = rows == null ? me : rows;
                }
                if (rows == null) {
                    break;
                }
            } else if (state instanceof JdbcRowClose[] pending) {
                rows = pending;
            } else {
                awaitCloseOwner(me);
                return;
            }

            // The row array itself is the reservation: registration is closed, but cleanup is still unclaimed.
            // A setter or an interrupted waiter may defer it, and row completion must be able to claim it.
            for (final JdbcRowClose row : rows) {
                if (row.deferIfOwner(this)) {
                    return;
                }
            }
            for (final JdbcRowClose row : rows) {
                if (row.awaitOrDefer(this)) {
                    return;
                }
            }
            if (CLOSE_STATE.compareAndSet(this, rows, me)) {
                break;
            }
        }

        closeOwned(me);
    }

    private void awaitCloseOwner(final Thread me) {
        // deep review 2026-11-30 (round 13, F1): the record of the contended close is exchanged into closeState without
        // holding the lock of the waiting closers, which is no longer StreamBase's own (it is taken by awaitCloseWait).
        // The owner may finish in between: it then marks the record finished, and awaitCloseWait returns at once. A
        // failed exchange means that another waiter installed its record first (wait for that one) or that the owner
        // has finished (HANDLERS_DONE). This method runs only for a Thread other than `me` or a record in closeState;
        // neither changes back to an open or reserved state.
        final Object state = closeState;
        final Object target;

        if (state instanceof Thread owner) {
            final Object created = InternalUtil.newCloseWait(owner, false);
            final Object witness = CLOSE_STATE.compareAndExchange(this, owner, created);
            target = witness == owner ? created : witness;
        } else {
            target = state;
        }

        if (target != HANDLERS_DONE) {
            InternalUtil.awaitCloseWait(me, target);
        }
    }

    @SuppressWarnings("resource") // the owning closer closes the detached view after its own handlers
    private void closeOwned(final Thread me) {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachedSequential = null;
        Throwable primary = null;
        try {
            detachedSequential = detachSequentialForClose();
            if (!isEmptyCloseHandlers(closeHandlers)) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Closing {}", ClassUtil.getSimpleClassName(getClass()));
                }
                close(closeHandlers);
            }
        } catch (final Throwable e) {
            primary = e;
        } finally {
            try {
                if (N.notEmpty(closeHandlers)) {
                    closeHandlers.clear();
                }
            } finally {
                if (!CLOSE_STATE.compareAndSet(this, me, HANDLERS_DONE)) {
                    // A waiter has exchanged its record (InternalUtil.newCloseWait) for `me`; nobody else changes it.
                    // deep review 2026-11-30 (round 13, F1): published before the waiters are released, as before.
                    final Object target = closeState;
                    closeState = HANDLERS_DONE;
                    InternalUtil.finishCloseWait(target);
                }
            }
        }

        // Parent waiters may return now. The owner still joins the cached view and preserves both failures.
        if (detachedSequential != null) {
            try {
                detachedSequential.close();
            } catch (final Throwable e) {
                if (primary == null) {
                    primary = e;
                } else {
                    addSuppressedIfDistinct(primary, e);
                }
            }
        }

        if (primary != null) {
            throw toRuntimeException(primary, true);
        }
    }

    /**
     * Closes this stream while preserving an existing failure. Callers use this helper for failed terminal operations,
     * argument checks, and explicitly handled failures while constructing an intermediate stage. It does not make
     * other intermediate-operation failures close the stream automatically.
     *
     * <p>A distinct close failure is added to {@code primaryFailure} as a suppressed exception instead of replacing
     * it (the same contract as {@code Seq.closeAfterFailure}). Any subsequent {@code close()}, including one in a
     * caller's {@code finally} block, is a no-op because {@code close()} is idempotent.
     *
     * @param primaryFailure the exception that is about to propagate
     */
    final void closeAfterFailure(final Throwable primaryFailure) {
        try {
            close();
        } catch (final Throwable closeFailure) { // NOSONAR
            addSuppressedIfDistinct(primaryFailure, closeFailure);
        }
    }

    /**
     * Failure path of a terminal operation that opened {@code resource} itself (for example the file writer of
     * {@code persist(..., File)}): closes {@code resource} and then this stream, adding a failure of either close to
     * {@code primaryFailure} as a suppressed exception instead of letting it replace {@code primaryFailure}.
     *
     * <p>The caller must not close {@code resource} again afterwards: a second close of a resource whose first close
     * failed may fail again, and that failure would then escape unsuppressed.
     *
     * @param resource the resource to close; may be {@code null} (it failed to open)
     * @param primaryFailure the exception that is about to propagate
     */
    final void closeAfterFailure(final AutoCloseable resource, final Throwable primaryFailure) {
        if (resource != null) {
            try {
                resource.close();
            } catch (final Throwable closeFailure) { // NOSONAR
                if (closeFailure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }

                addSuppressedIfDistinct(primaryFailure, closeFailure);
            }
        }

        closeAfterFailure(primaryFailure);
    }

    static void close(final Collection<? extends Runnable> closeHandlers) {
        Throwable ex = null;
        // deep review 2026-11-30 G18: the snapshot being run is kept in locals, and a frame is allocated only to remember
        // where to resume in the enclosing snapshot when a group is entered. Every close() call used to allocate a frame
        // for its own handlers as well, also the (usual) one of a stage whose handlers a derived stage has run already.
        Runnable[] handlers = closeHandlers.toArray(new Runnable[0]);
        int index = 0;
        CloseHandlerGroup group = null; // the group whose snapshot is being run; null for the handlers passed in
        CloseHandlerFrame enclosing = null;

        // Flatten shared snapshots explicitly: deep pipelines must not recurse through their ancestors.
        // Complete a group only after all its callbacks, so a callback can still close an upstream stage reentrantly.
        while (true) {
            if (index == handlers.length) {
                if (group != null) {
                    group.handlers = null;
                }

                if (enclosing == null) {
                    break;
                }

                group = enclosing.group;
                handlers = enclosing.handlers;
                index = enclosing.index;
                enclosing = enclosing.parent;
                continue;
            }

            final Runnable closeHandler = handlers[index++];
            if (closeHandler instanceof CloseHandlerGroup nested) {
                final Runnable[] snapshot = nested.handlers;
                if (snapshot != null) {
                    enclosing = new CloseHandlerFrame(group, handlers, index, enclosing);
                    group = nested;
                    handlers = snapshot;
                    index = 0;
                }
                continue;
            }

            try {
                closeHandler.run();
            } catch (final Throwable e) {
                if (ex == null) {
                    ex = e;
                } else if (ex != e) {
                    ex.addSuppressed(e);
                }
            }
        }

        if (ex != null) {
            throw toRuntimeException(ex, true);
        }
    }

    static void closeIterators(final Collection<? extends IteratorEx<?>> iters) {
        Throwable ex = null;

        for (final IteratorEx<?> iter : iters) {
            try {
                iter.closeResource();
            } catch (final Throwable e) {
                if (ex == null) {
                    ex = e;
                } else {
                    addSuppressedIfDistinct(ex, e);
                }
            }
        }

        if (ex != null) {
            throw toRuntimeException(ex, true);
        }
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    final void assertNotClosed() throws IllegalStateException {
        if (isClosed()) {
            // deep review 2026-11-30 (round 11, E4): the message was "This stream is already terminated." (here, in
            // closeRegistrationLock and in linkCloseToThis); it now says what the @throws lines say, as Seq's
            // "This sequence is already closed." does.
            throw new IllegalStateException("This stream is already closed.");
        }
    }

    /**
     * @throws IndexOutOfBoundsException if {@code index} is negative or not less than {@code length}.
     */
    final void checkIndex(final int index, final int length) throws IndexOutOfBoundsException {
        if (index < 0 || index >= length) {
            try {
                N.checkElementIndex(index, length);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > length}.
     */
    final void checkFromToIndex(final int fromIndex, final int toIndex, final int length) throws IndexOutOfBoundsException {
        if (fromIndex < 0 || fromIndex > toIndex || toIndex > length) {
            try {
                N.checkFromToIndex(fromIndex, toIndex, length);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code size} or {@code length} is negative.
     * @throws IndexOutOfBoundsException if {@code size} and {@code length} are non-negative and the range starting at
     *         {@code fromIndex} with {@code size} elements is outside {@code [0, length)}.
     */
    final void checkFromIndexSize(final int fromIndex, final int size, final int length) throws IllegalArgumentException, IndexOutOfBoundsException {
        if ((length | fromIndex | size) < 0 || size > length - fromIndex) {
            try {
                N.checkFromIndexSize(fromIndex, size, length);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code arg} is zero or negative.
     */
    final void checkArgPositive(final int arg, final String argNameOrErrorMsg) throws IllegalArgumentException {
        if (arg <= 0) {
            try {
                N.checkArgPositive(arg, argNameOrErrorMsg);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code arg} is zero or negative.
     */
    final void checkArgPositive(final long arg, final String argNameOrErrorMsg) throws IllegalArgumentException {
        if (arg <= 0) {
            try {
                N.checkArgPositive(arg, argNameOrErrorMsg);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code arg} is negative.
     */
    final void checkArgNotNegative(final int arg, final String argNameOrErrorMsg) throws IllegalArgumentException {
        if (arg < 0) {
            try {
                N.checkArgNotNegative(arg, argNameOrErrorMsg);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code arg} is negative.
     */
    final void checkArgNotNegative(final long arg, final String argNameOrErrorMsg) throws IllegalArgumentException {
        if (arg < 0) {
            try {
                N.checkArgNotNegative(arg, argNameOrErrorMsg);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code obj} is {@code null}.
     */
    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    final <ARG> ARG checkArgNotNull(final ARG obj) throws IllegalArgumentException {
        if (obj == null) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgNotNull(obj);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }

        return obj;
    }

    /**
     * @throws IllegalArgumentException if {@code obj} is {@code null}.
     */
    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    final <ARG> ARG checkArgNotNull(final ARG obj, final String errorMessage) throws IllegalArgumentException {
        if (obj == null) {
            try {
                //noinspection ConstantValue
                N.checkArgNotNull(obj, errorMessage);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }

        return obj;
    }

    /**
     * @throws IllegalArgumentException if {@code c} is {@code null} or empty.
     */
    final void checkArgNotEmpty(final Collection<?> c, final String errorMessage) throws IllegalArgumentException {
        // deep review 2026-11-30 Coord: isEmpty() is inside the guard, as in Seq: a broken collection (an invalidated
        // subList, say) can throw from it, and that failure must close this stream as well.
        try {
            if (c == null || c.isEmpty()) {
                N.checkArgNotEmpty(c, errorMessage);
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessage) throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessage);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessageTemplate, final int p1) throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessageTemplate, p1);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessageTemplate, final long p1) throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessageTemplate, p1);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessageTemplate, final Object p1) throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessageTemplate, p1);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessageTemplate, final int p1, final int p2) throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessageTemplate, p1, p2);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessageTemplate, final long p1, final long p2) throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessageTemplate, p1, p2);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessageTemplate, final Object p1, final Object p2) throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessageTemplate, p1, p2);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code b} is {@code false}.
     */
    final void checkArgument(final boolean b, final String errorMessageTemplate, final Object p1, final Object p2, final Object p3)
            throws IllegalArgumentException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkArgument(b, errorMessageTemplate, p1, p2, p3);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    final Multiset<?> createMultiset(final Collection<?> c) {
        try {
            return Multiset.create(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessage) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessage);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessageTemplate, final int p1) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessageTemplate, p1);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessageTemplate, final long p1) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessageTemplate, p1);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessageTemplate, final Object p1) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessageTemplate, p1);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessageTemplate, final int p1, final int p2) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessageTemplate, p1, p2);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessageTemplate, final long p1, final long p2) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessageTemplate, p1, p2);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessageTemplate, final Object p1, final Object p2) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessageTemplate, p1, p2);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    /**
     * @throws IllegalStateException if {@code b} is {@code false}.
     */
    final void checkState(final boolean b, final String errorMessageTemplate, final Object p1, final Object p2, final Object p3) throws IllegalStateException {
        if (!b) {
            try {
                //noinspection ConstantValue,DataFlowIssue
                N.checkState(b, errorMessageTemplate, p1, p2, p3);
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            }
        }
    }

    Deque<LocalRunnable> mergeCloseHandler(final Runnable closeHandler) {
        return mergeCloseHandlers(closeHandler, closeHandlers);
    }

    Deque<LocalRunnable> mergeCloseHandler(final Collection<? extends IteratorEx<?>> iters) {
        return mergeCloseHandler(() -> closeIterators(iters));
    }

    Deque<LocalRunnable> closeHandlersForNewStream() {
        // Closing the derived stream must close the parent, not merely mark it closed. In addition to
        // propagating the lifecycle state, close() clears the parent's deque so handlers (and anything
        // captured by them) are not retained for as long as the parent stream remains reachable.
        return mergeCloseHandlers(new ParentCloseHandler(this), closeHandlers);
    }

    /**
     * Like {@link #closeHandlersForNewStream()}, but appends {@code this::close} to an already-built
     * handler chain (for example parallel flatMap's mapped-iterator cleanup). Package-private so
     * parallel stream implementations can share the same parent-link contract as sequential flatMap.
     */
    Deque<LocalRunnable> closeHandlersForNewStream(final Deque<LocalRunnable> handlers) {
        // Explicit newStream overloads are used when an intermediate operation needs to add its own
        // resource handler (for example, flatMap's current mapped stream). Those handlers used to be
        // passed straight through, so closing the child ran shared handlers but never closed the parent
        // stage itself. Always link the parent here as well.
        return mergeCloseHandlers(new ParentCloseHandler(this), handlers);
    }

    static boolean isEmptyCloseHandler(final Runnable closeHandler) {
        return closeHandler == null || closeHandler == EMPTY_CLOSE_HANDLER;
    }

    static boolean isEmptyCloseHandlers(final Collection<? extends Runnable> closeHandlers) {
        return N.isEmpty(closeHandlers) || (closeHandlers.size() == 1 && isEmptyCloseHandler(N.firstOrNullIfEmpty(closeHandlers)));
    }

    static LocalRunnable newCloseHandler(final Runnable closeHandler) {
        return LocalRunnable.wrap(closeHandler);
    }

    static LocalRunnable newCloseHandler(final AutoCloseable closeable) {
        return LocalRunnable.wrap(closeable);
    }

    @SuppressWarnings("rawtypes")
    static LocalRunnable newCloseHandler(final StreamBase s) {
        if (s == null) {
            return EMPTY_CLOSE_HANDLER;
        }

        return CloseHandlerGroup.withJdbcRows(s::close, s.jdbcRows());
    }

    @SuppressWarnings("rawtypes")
    static LocalRunnable newCloseHandler(final StreamBase a, final StreamBase b) {
        if (a == null && b == null) {
            return EMPTY_CLOSE_HANDLER;
        } else if (a == null) {
            return newCloseHandler(b);
        } else if (b == null) {
            return newCloseHandler(a);
        } else if (a.jdbcRows() != null || b.jdbcRows() != null) {
            return new CloseHandlerGroup(List.of(newCloseHandler(a), newCloseHandler(b)));
        } else {
            return () -> {
                Throwable throwable = null;

                try {
                    a.close();
                } catch (final Throwable throwable1) {
                    throwable = throwable1;
                }

                try {
                    b.close();
                } catch (final Throwable throwable2) {
                    if (throwable == null) {
                        throwable = throwable2;
                    } else {
                        addSuppressedIfDistinct(throwable, throwable2);
                    }
                }

                if (throwable != null) {
                    throw toRuntimeException(throwable, true);
                }
            };
        }
    }

    @SuppressWarnings("rawtypes")
    static LocalRunnable newCloseHandler(final Collection<? extends StreamBase> c) {
        if (N.isEmpty(c)) {
            return EMPTY_CLOSE_HANDLER;
        }

        // A combined stream may be closed by one of its inputs' JDBC setters. Carry those rows into the
        // combined pipeline so every downstream handler waits for that setter and its partial batch.
        LinkedHashSet<JdbcRowClose> rows = null;
        for (final StreamBase source : c) {
            final JdbcRowClose[] sourceRows = source == null ? null : source.jdbcRows();
            if (sourceRows != null) {
                if (rows == null) {
                    rows = new LinkedHashSet<>();
                }
                Collections.addAll(rows, sourceRows);
            }
        }

        // Join each source's ongoing cleanup before downstream handlers run. close() handles a cycle.
        final LocalRunnable closeSources = () -> {
            Throwable throwable = null;

            for (final StreamBase s : c) {
                if (s == null) {
                    continue;
                }

                try {
                    s.close();
                } catch (final Throwable e) {
                    if (throwable == null) {
                        throwable = e;
                    } else {
                        addSuppressedIfDistinct(throwable, e);
                    }
                }
            }

            if (throwable != null) {
                throw toRuntimeException(throwable, true);
            }
        };

        return rows == null ? closeSources : CloseHandlerGroup.withJdbcRows(closeSources, rows.toArray(new JdbcRowClose[0]));
    }

    static Deque<LocalRunnable> mergeCloseHandlers(final Runnable newCloseHandlerToAdd, final Deque<LocalRunnable> closeHandlers) {
        return mergeCloseHandlers(newCloseHandlerToAdd, closeHandlers, false);
    }

    static Deque<LocalRunnable> mergeCloseHandlers(final Runnable newCloseHandlerToAdd, final Deque<LocalRunnable> closeHandlers,
            final boolean closeNewHandlerFirst) {
        if (isEmptyCloseHandler(newCloseHandlerToAdd)) {
            return closeHandlers;
        }

        // Sized exactly: the first stage derived from a source without close handlers holds the new handler only.
        final boolean hasInheritedHandlers = !isEmptyCloseHandlers(closeHandlers);
        final Deque<LocalRunnable> newCloseHandlers = new LocalArrayDeque<>(hasInheritedHandlers ? 2 : 1);

        if (closeNewHandlerFirst) {
            newCloseHandlers.add(newCloseHandler(newCloseHandlerToAdd));
        }

        if (hasInheritedHandlers) {
            newCloseHandlers.add(new CloseHandlerGroup(closeHandlers));
        }

        if (!closeNewHandlerFirst) {
            newCloseHandlers.add(newCloseHandler(newCloseHandlerToAdd));
        }

        return newCloseHandlers;
    }

    static Deque<LocalRunnable> mergeCloseHandlers(final Deque<LocalRunnable> closeHandlersA, final Deque<LocalRunnable> closeHandlersB) {
        final boolean emptyA = isEmptyCloseHandlers(closeHandlersA);
        final boolean emptyB = isEmptyCloseHandlers(closeHandlersB);

        if (emptyA && emptyB) {
            return null; // NOSONAR
        } else if (emptyA) {
            return closeHandlersB instanceof LocalArrayDeque ? closeHandlersB : new LocalArrayDeque<>(closeHandlersB);
        } else if (emptyB) {
            return closeHandlersA instanceof LocalArrayDeque ? closeHandlersA : new LocalArrayDeque<>(closeHandlersA);
        }

        final Deque<LocalRunnable> newCloseHandlers = new LocalArrayDeque<>(closeHandlersA);

        for (final LocalRunnable h : closeHandlersB) {
            if (!newCloseHandlers.contains(h)) {
                newCloseHandlers.add(h);
            }
        }

        return newCloseHandlers;
    }

    // Removed (deep review 2026-11-30, round 6, primitive defer): newCloseHandler(Supplier<? extends StreamBase>). Its
    // only callers were the primitive defer factories, where the handler invoked a supplier that had never been called
    // just to close the stream it returned. They now close through DeferredSupplier.closeSupplied() in a handler of their
    // own, as Stream.defer does (Seq's newCloseHandler(Supplier) was removed for the same reason).

    /**
     * Returns the supplier a {@code defer} factory traverses and closes, through {@link DeferredSupplier#closeSupplied()},
     * in its close handler: it invokes {@code supplier} at most once - never from the close handler - and memoizes the
     * outcome, a failure included.
     *
     * @param <S> the type of the supplied stream
     * @param supplier the user's stream supplier
     * @return the memoizing supplier
     */
    @SuppressWarnings("rawtypes")
    static <S extends StreamBase> DeferredSupplier<S> deferredSupplier(final Supplier<? extends S> supplier) {
        return new DeferredSupplier<>(supplier);
    }

    @SuppressWarnings("rawtypes")
    static Deque<LocalRunnable> mergeCloseHandlers(final Deque<LocalRunnable> newCloseHandlers, final StreamBase s) {
        // Link s::close (not just s.closeHandlers) because s.iteratorEx() does not mark s closed on its own; copy when s is null
        // so passing an active stream's closeHandlers() as newCloseHandlers never aliases its live deque.
        if (s == null) {
            return isEmptyCloseHandlers(newCloseHandlers) ? null : new LocalArrayDeque<>(newCloseHandlers);
        }
        return mergeCloseHandlers(s.closeHandlersForNewStream(), newCloseHandlers);
    }

    static void setError(final Holder<Throwable> errorHolder, final Throwable e) {
        //noinspection SynchronizationOnLocalVariableOrMethodParameter
        synchronized (errorHolder) { //NOSONAR
            if (errorHolder.value() == null) {
                errorHolder.setValue(e);
            } else {
                addSuppressedIfDistinct(errorHolder.value(), e);
            }
        }
    }

    // The converted exception is often the caller's own cause object: converting the same wrapper again (e.g. a cached
    // failure that is rethrown on every call) must not attach the same suppressed exception to it once more each time.
    private static void addSuppressedIfAbsent(final Throwable primary, final Throwable suppressed) {
        if (suppressed == null || primary == suppressed) {
            return;
        }

        for (final Throwable existing : primary.getSuppressed()) {
            if (existing == suppressed) {
                return;
            }
        }

        primary.addSuppressed(suppressed);
    }

    static void addSuppressedIfDistinct(final Throwable primary, final Throwable suppressed) {
        if (suppressed != null && primary != suppressed) {
            primary.addSuppressed(suppressed);
        }
    }

    CharStream newStream(final char[] a) {
        return newStream(a, false);
    }

    CharStream newStream(final char[] a, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayCharStream(a, 0, a.length, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayCharStream(a, sorted, closeHandlersForNewStream());
        }
    }

    CharStream newStream(final char[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false);
    }

    CharStream newStream(final char[] a, final int fromIndex, final int toIndex, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayCharStream(a, fromIndex, toIndex, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayCharStream(a, fromIndex, toIndex, sorted, closeHandlersForNewStream());
        }
    }

    CharStream newStream(final CharIterator iterator) {
        return newStream(iterator, false);
    }

    CharStream newStream(final CharIterator iterator, final boolean sorted) {
        return newStream(iterator, sorted, closeHandlers);
    }

    CharStream newStream(final CharIterator iterator, final boolean sorted, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorCharStream(iterator, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorCharStream(iterator, sorted, handlers);
        }
    }

    ByteStream newStream(final byte[] a) {
        return newStream(a, false);
    }

    ByteStream newStream(final byte[] a, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayByteStream(a, 0, a.length, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayByteStream(a, sorted, closeHandlersForNewStream());
        }
    }

    ByteStream newStream(final byte[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false);
    }

    ByteStream newStream(final byte[] a, final int fromIndex, final int toIndex, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayByteStream(a, fromIndex, toIndex, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayByteStream(a, fromIndex, toIndex, sorted, closeHandlersForNewStream());
        }
    }

    ByteStream newStream(final ByteIterator iterator) {
        return newStream(iterator, false);
    }

    ByteStream newStream(final ByteIterator iterator, final boolean sorted) {
        return newStream(iterator, sorted, closeHandlers);
    }

    ByteStream newStream(final ByteIterator iterator, final boolean sorted, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorByteStream(iterator, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorByteStream(iterator, sorted, handlers);
        }
    }

    ShortStream newStream(final short[] a) {
        return newStream(a, false);
    }

    ShortStream newStream(final short[] a, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayShortStream(a, 0, a.length, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayShortStream(a, sorted, closeHandlersForNewStream());
        }
    }

    ShortStream newStream(final short[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false);
    }

    ShortStream newStream(final short[] a, final int fromIndex, final int toIndex, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayShortStream(a, fromIndex, toIndex, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayShortStream(a, fromIndex, toIndex, sorted, closeHandlersForNewStream());
        }
    }

    ShortStream newStream(final ShortIterator iterator) {
        return newStream(iterator, false);
    }

    ShortStream newStream(final ShortIterator iterator, final boolean sorted) {
        return newStream(iterator, sorted, closeHandlers);
    }

    ShortStream newStream(final ShortIterator iterator, final boolean sorted, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorShortStream(iterator, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorShortStream(iterator, sorted, handlers);
        }
    }

    IntStream newStream(final int[] a) {
        return newStream(a, false);
    }

    IntStream newStream(final int[] a, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayIntStream(a, 0, a.length, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayIntStream(a, sorted, closeHandlersForNewStream());
        }
    }

    IntStream newStream(final int[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false);
    }

    IntStream newStream(final int[] a, final int fromIndex, final int toIndex, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayIntStream(a, fromIndex, toIndex, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayIntStream(a, fromIndex, toIndex, sorted, closeHandlersForNewStream());
        }
    }

    IntStream newStream(final IntIterator iterator) {
        return newStream(iterator, false);
    }

    IntStream newStream(final IntIterator iterator, final boolean sorted) {
        return newStream(iterator, sorted, closeHandlers);
    }

    IntStream newStream(final IntIterator iterator, final boolean sorted, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorIntStream(iterator, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorIntStream(iterator, sorted, handlers);
        }
    }

    LongStream newStream(final long[] a) {
        return newStream(a, false);
    }

    LongStream newStream(final long[] a, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayLongStream(a, 0, a.length, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayLongStream(a, sorted, closeHandlersForNewStream());
        }
    }

    LongStream newStream(final long[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false);
    }

    LongStream newStream(final long[] a, final int fromIndex, final int toIndex, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayLongStream(a, fromIndex, toIndex, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayLongStream(a, fromIndex, toIndex, sorted, closeHandlersForNewStream());
        }
    }

    LongStream newStream(final LongIterator iterator) {
        return newStream(iterator, false);
    }

    LongStream newStream(final LongIterator iterator, final boolean sorted) {
        return newStream(iterator, sorted, closeHandlers);
    }

    LongStream newStream(final LongIterator iterator, final boolean sorted, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorLongStream(iterator, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorLongStream(iterator, sorted, handlers);
        }
    }

    FloatStream newStream(final float[] a) {
        return newStream(a, false);
    }

    FloatStream newStream(final float[] a, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayFloatStream(a, 0, a.length, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayFloatStream(a, sorted, closeHandlersForNewStream());
        }
    }

    FloatStream newStream(final float[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false);
    }

    FloatStream newStream(final float[] a, final int fromIndex, final int toIndex, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayFloatStream(a, fromIndex, toIndex, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayFloatStream(a, fromIndex, toIndex, sorted, closeHandlersForNewStream());
        }
    }

    FloatStream newStream(final FloatIterator iterator) {
        return newStream(iterator, false);
    }

    FloatStream newStream(final FloatIterator iterator, final boolean sorted) {
        return newStream(iterator, sorted, closeHandlers);
    }

    FloatStream newStream(final FloatIterator iterator, final boolean sorted, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorFloatStream(iterator, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorFloatStream(iterator, sorted, handlers);
        }
    }

    DoubleStream newStream(final double[] a) {
        return newStream(a, false);
    }

    DoubleStream newStream(final double[] a, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayDoubleStream(a, 0, a.length, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayDoubleStream(a, sorted, closeHandlersForNewStream());
        }
    }

    DoubleStream newStream(final double[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false);
    }

    DoubleStream newStream(final double[] a, final int fromIndex, final int toIndex, final boolean sorted) {
        if (isParallel()) {
            return new ParallelArrayDoubleStream(a, fromIndex, toIndex, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlersForNewStream());
        } else {
            return new ArrayDoubleStream(a, fromIndex, toIndex, sorted, closeHandlersForNewStream());
        }
    }

    DoubleStream newStream(final DoubleIterator iterator) {
        return newStream(iterator, false);
    }

    DoubleStream newStream(final DoubleIterator iterator, final boolean sorted) {
        return newStream(iterator, sorted, closeHandlers);
    }

    DoubleStream newStream(final DoubleIterator iterator, final boolean sorted, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorDoubleStream(iterator, sorted, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorDoubleStream(iterator, sorted, handlers);
        }
    }

    <E> Stream<E> newStream(final E[] a) {
        return newStream(a, false, null);
    }

    <E> Stream<E> newStream(final E[] a, final boolean sorted, final Comparator<? super E> comparator) {
        return newStream(a, 0, a.length, sorted, comparator);
    }

    <E> Stream<E> newStream(final E[] a, final int fromIndex, final int toIndex) {
        return newStream(a, fromIndex, toIndex, false, null);
    }

    <E> Stream<E> newStream(final E[] a, final int fromIndex, final int toIndex, final boolean sorted, final Comparator<? super E> comparator) {
        return newStream(a, fromIndex, toIndex, sorted, comparator, closeHandlers);
    }

    <E> Stream<E> newStream(final E[] a, final int fromIndex, final int toIndex, final boolean sorted, final Comparator<? super E> comparator,
            final Deque<LocalRunnable> closeHandlers) {
        return newStreamWithTransferredCloseHandlers(a, fromIndex, toIndex, sorted, comparator, closeHandlersForNewStream(closeHandlers));
    }

    <E> Stream<E> newStream(final Iterator<E> iterator) {
        return newStream(iterator, false, null);
    }

    <E> Stream<E> newStream(final Iterator<E> iterator, final boolean sorted, final Comparator<? super E> comparator) {
        return newStream(iterator, sorted, comparator, closeHandlers);
    }

    <E> Stream<E> newStream(final Iterator<E> iterator, final boolean sorted, final Comparator<? super E> comparator,
            final Deque<LocalRunnable> closeHandlers) {
        return newStreamWithTransferredCloseHandlers(iterator, sorted, comparator, closeHandlersForNewStream(closeHandlers));
    }

    <E> Stream<E> newStream(final Stream<E> s) {
        return newStream(s, false, null);
    }

    <E> Stream<E> newStream(final Stream<E> s, final boolean sorted, final Comparator<? super E> comparator) {
        return newStream(s, sorted, comparator, closeHandlers);
    }

    <E> Stream<E> newStream(final Stream<E> s, final boolean sorted, final Comparator<? super E> comparator, final Deque<LocalRunnable> closeHandlers) {
        final Deque<LocalRunnable> handlers = closeHandlersForNewStream(closeHandlers);

        if (isParallel()) {
            return new ParallelIteratorStream<>(s, sorted, comparator, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(), handlers);
        } else {
            return new IteratorStream<>(s, sorted, comparator, handlers);
        }
    }

    final <E> Stream<E> newStreamWithTransferredCloseHandlers(final E[] a, final int fromIndex, final int toIndex, final boolean sorted,
            final Comparator<? super E> comparator, final Deque<LocalRunnable> closeHandlers) {

        if (isParallel()) {
            return new ParallelArrayStream<>(a, fromIndex, toIndex, sorted, comparator, maxThreadNum(), splitStrategy(), asyncExecutor(),
                    cancelUncompletedThreads(), closeHandlers);
        } else {
            return new ArrayStream<>(a, fromIndex, toIndex, sorted, comparator, closeHandlers);
        }
    }

    /**
     * Creates a stream whose supplied handlers already express the complete ownership policy.
     * This is reserved for operations such as {@code splitAt} that may transfer the source resource
     * to an emitted inner stream; unconditionally linking the outer stream back to its parent would
     * close that resource before the inner stream is consumed.
     */
    final <E> Stream<E> newStreamWithTransferredCloseHandlers(final Iterator<E> iterator, final boolean sorted, final Comparator<? super E> comparator,
            final Deque<LocalRunnable> closeHandlers) {

        if (isParallel()) {
            return new ParallelIteratorStream<>(iterator, sorted, comparator, maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads(),
                    closeHandlers);
        } else {
            return new IteratorStream<>(iterator, sorted, comparator, closeHandlers);
        }
    }

    /**
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex}, or {@code toIndex > arrayLength}.
     */
    static boolean isEmptyRange(final int arrayLength, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, arrayLength);

        return fromIndex == toIndex;
    }

    static CharIteratorEx iterate(final CharStream s) {
        return s == null ? CharIteratorEx.empty() : s.iteratorEx();
    }

    static ByteIteratorEx iterate(final ByteStream s) {
        return s == null ? ByteIteratorEx.empty() : s.iteratorEx();
    }

    static ShortIteratorEx iterate(final ShortStream s) {
        return s == null ? ShortIteratorEx.empty() : s.iteratorEx();
    }

    static IntIteratorEx iterate(final IntStream s) {
        return s == null ? IntIteratorEx.empty() : s.iteratorEx();
    }

    static LongIteratorEx iterate(final LongStream s) {
        return s == null ? LongIteratorEx.empty() : s.iteratorEx();
    }

    static FloatIteratorEx iterate(final FloatStream s) {
        return s == null ? FloatIteratorEx.empty() : s.iteratorEx();
    }

    static DoubleIteratorEx iterate(final DoubleStream s) {
        return s == null ? DoubleIteratorEx.empty() : s.iteratorEx();
    }

    static <T> ObjIteratorEx<T> iterate(final Stream<? extends T> s) {
        return s == null ? ObjIteratorEx.empty() : (ObjIteratorEx<T>) s.iteratorEx();
    }

    private static <S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I> I iterateClosingOnFailureImpl(final S s,
            final Function<? super S, ? extends I> iteratorExtractor, final Collection<? extends Runnable> closeHandlers) {
        try {
            return iteratorExtractor.apply(s);
        } catch (final Throwable e) {
            if (s != null && !s.isClosed()) {
                closeOpenedSource(s, e);
            }

            if (!isEmptyCloseHandlers(closeHandlers)) {
                try {
                    close(closeHandlers);
                } catch (final Throwable ce) {
                    addSuppressedIfDistinct(e, ce);
                }
            }

            throw e;
        }
    }

    static ByteIteratorEx iterateClosingOnFailure(final ByteStream s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static CharIteratorEx iterateClosingOnFailure(final CharStream s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static ShortIteratorEx iterateClosingOnFailure(final ShortStream s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static IntIteratorEx iterateClosingOnFailure(final IntStream s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static LongIteratorEx iterateClosingOnFailure(final LongStream s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static FloatIteratorEx iterateClosingOnFailure(final FloatStream s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static DoubleIteratorEx iterateClosingOnFailure(final DoubleStream s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static <T> ObjIteratorEx<T> iterateClosingOnFailure(final Stream<? extends T> s, final Collection<? extends Runnable> closeHandlers) {
        return iterateClosingOnFailureImpl(s, StreamBase::iterate, closeHandlers);
    }

    static <T> List<ObjIteratorEx<T>> iterateAll(final Collection<? extends Stream<? extends T>> streams) {
        if (N.isEmpty(streams)) {
            return new ArrayList<>(0);
        }

        final List<ObjIteratorEx<T>> result = new ArrayList<>(streams.size());
        int opened = 0;

        try {
            for (final Stream<? extends T> s : streams) {
                result.add(s == null ? ObjIteratorEx.empty() : (ObjIteratorEx<T>) s.iteratorEx());
                opened++;
            }

            return result;
        } catch (final RuntimeException | Error e) {
            // Close only streams whose iteratorEx() succeeded; the unopened suffix stays usable.
            int i = 0;
            for (final Stream<? extends T> s : streams) {
                if (i++ >= opened) {
                    break;
                }
                if (s != null) {
                    closeOpenedSource(s, e);
                }
            }
            throw e;
        }
    }

    /**
     * Opens the supplied sources in order, preserving an opening failure and closing only the
     * successfully opened prefix. A null source may be translated to an empty iterator by the opener.
     */
    static <S extends AutoCloseable, I> I[] iterateAll(final List<? extends S> sources, final I[] iterators, final Function<? super S, ? extends I> opener) {
        int opened = 0;

        try {
            for (final S source : sources) {
                iterators[opened] = opener.apply(source);
                opened++;
            }

            return iterators;
        } catch (final RuntimeException | Error e) {
            for (int i = 0; i < opened; i++) {
                closeOpenedSource(sources.get(i), e);
            }

            throw e;
        }
    }

    static CharIteratorEx charIterator(final ObjIteratorEx<Character> iterator) {
        return CharIteratorEx.from(iterator);
    }

    static ByteIteratorEx byteIterator(final ObjIteratorEx<Byte> iterator) {
        return ByteIteratorEx.from(iterator);
    }

    static ShortIteratorEx shortIterator(final ObjIteratorEx<Short> iterator) {
        return ShortIteratorEx.from(iterator);
    }

    static IntIteratorEx intIterator(final ObjIteratorEx<Integer> iterator) {
        return IntIteratorEx.from(iterator);
    }

    static LongIteratorEx longIterator(final ObjIteratorEx<Long> iterator) {
        return LongIteratorEx.from(iterator);
    }

    static FloatIteratorEx floatIterator(final ObjIteratorEx<Float> iterator) {
        return FloatIteratorEx.from(iterator);
    }

    static DoubleIteratorEx doubleIterator(final ObjIteratorEx<Double> iterator) {
        return DoubleIteratorEx.from(iterator);
    }

    /**
     * Closes an already opened source after construction fails, preserving the original failure.
     * Distinct cleanup failures, including errors, are suppressed so the caller can close the
     * remaining sources; rethrowing the original failure from a close handler does not suppress it
     * onto itself.
     *
     * @param source the source to close, or {@code null}
     * @param e the original failure
     */
    static void closeOpenedSource(final AutoCloseable source, final Throwable e) {
        if (source != null) {
            try {
                source.close();
            } catch (final Throwable ce) {
                if (ce instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                addSuppressedIfDistinct(e, ce);
            }
        }
    }

    /**
     * Opens {@code a} then {@code b}. If a later open or the zipper throws, only sources whose
     * iterate supplier returned are closed so an unopened sibling stays usable.
     */
    static <IA, IB, RS> RS closingOpenedSources(final AutoCloseable a, final AutoCloseable b, final Supplier<IA> iterateA, final Supplier<IB> iterateB,
            final BiFunction<? super IA, ? super IB, RS> zipper) {
        IA ia = null;
        IB ib = null;
        // Track "the supplier returned" separately from "the iterator is non-null": a source that has
        // been opened must be closed even if its iterate() happened to hand back null.
        boolean openedA = false;
        boolean openedB = false;

        try {
            ia = iterateA.get();
            openedA = true;
            ib = iterateB.get();
            openedB = true;
            return zipper.apply(ia, ib);
        } catch (final RuntimeException | Error e) {
            if (openedA) {
                closeOpenedSource(a, e);
            }

            if (openedB) {
                closeOpenedSource(b, e);
            }

            throw e;
        }
    }

    /**
     * Opens {@code a}, {@code b}, then {@code c}. If a later open or the zipper throws, only sources
     * whose iterate supplier returned are closed so an unopened sibling stays usable.
     */
    static <IA, IB, IC, RS> RS closingOpenedSources(final AutoCloseable a, final AutoCloseable b, final AutoCloseable c, final Supplier<IA> iterateA,
            final Supplier<IB> iterateB, final Supplier<IC> iterateC, final TriFunction<? super IA, ? super IB, ? super IC, RS> zipper) {
        IA ia = null;
        IB ib = null;
        IC ic = null;
        // See the two-source overload: opened-ness is tracked separately from iterator nullness.
        boolean openedA = false;
        boolean openedB = false;
        boolean openedC = false;

        try {
            ia = iterateA.get();
            openedA = true;
            ib = iterateB.get();
            openedB = true;
            ic = iterateC.get();
            openedC = true;
            return zipper.apply(ia, ib, ic);
        } catch (final RuntimeException | Error e) {
            if (openedA) {
                closeOpenedSource(a, e);
            }

            if (openedB) {
                closeOpenedSource(b, e);
            }

            if (openedC) {
                closeOpenedSource(c, e);
            }

            throw e;
        }
    }

    /**
     * Counts the number of windows produced by a {@code sliding(windowSize, increment)} call
     * over a source of {@code remaining} elements. A partial window is counted only when it is
     * the initial window or introduces a source element not present in the preceding window.
     * <p>
     * For {@code increment >= windowSize} (non-overlapping windows): {@code ceil(remaining/increment)}.
     * For {@code increment <  windowSize} (overlapping windows):     {@code 1} if {@code remaining <= windowSize},
     * otherwise {@code 1 + ceil((remaining-windowSize)/increment)}.
     *
     * @param remaining the total number of source elements
     * @param windowSize the size of each sliding window
     * @param increment the step size between consecutive window start positions
     * @return the number of windows that will be produced, or {@code 0} if {@code remaining <= 0}
     * @see #countSlidingWindows(long, int, int, int)
     */
    static long countSlidingWindows(final long remaining, final int windowSize, final int increment) {
        return countSlidingWindows(remaining, windowSize, increment, 0);
    }

    /**
     * Counts the remaining windows when the iterator has already buffered {@code bufferedPrefix} elements
     * of the next window. Overlapping {@code sliding(..)} iterators retain the tail of the window they just
     * emitted, so the elements still to be read are fewer than the window they will complete.
     * <p>
     * {@code Seq} keeps its own copy of this arithmetic, because this helper is package-private to
     * {@code com.landawn.abacus.util.stream}; the two must stay in step.
     *
     * @param remaining the number of source elements still to be read
     * @param windowSize the size of each sliding window
     * @param increment the step size between consecutive window start positions
     * @param bufferedPrefix the number of already-buffered elements of the next window; always {@code 0}
     *        when {@code increment >= windowSize}, which retains nothing between windows
     * @return the number of windows that will be produced, or {@code 0} if {@code remaining <= 0} - a
     *         buffered prefix alone starts no window, because sliding stops once the source is exhausted
     */
    static long countSlidingWindows(final long remaining, final int windowSize, final int increment, final int bufferedPrefix) {
        if (remaining <= 0) {
            return 0;
        }
        if (increment >= windowSize) {
            final long result = remaining / increment;
            return result + (remaining % increment > 0 ? 1 : 0);
        }
        // Subtract the elements still needed to finish the first window instead of adding the buffered
        // prefix to `remaining`: that sum can overflow even when the exact window count fits in a long.
        final long afterFirstWindow = remaining - (windowSize - bufferedPrefix);

        if (afterFirstWindow <= 0) {
            return 1;
        }

        return 1 + afterFirstWindow / increment + (afterFirstWindow % increment == 0 ? 0 : 1);
    }

    static int sum(final char[] a) {
        if (a == null || a.length == 0) {
            return 0;
        }

        return sum(a, 0, a.length);
    }

    static int sum(final char[] a, final int fromIndex, final int toIndex) {
        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            sum += a[i];
        }

        return Numbers.toIntExact(sum);
    }

    static int sum(final byte[] a) {
        if (a == null || a.length == 0) {
            return 0;
        }

        return sum(a, 0, a.length);
    }

    static int sum(final byte[] a, final int fromIndex, final int toIndex) {
        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            sum += a[i];
        }

        return Numbers.toIntExact(sum);
    }

    static int sum(final short[] a) {
        if (a == null || a.length == 0) {
            return 0;
        }

        return sum(a, 0, a.length);
    }

    static int sum(final short[] a, final int fromIndex, final int toIndex) {
        long sum = 0;

        for (int i = fromIndex; i < toIndex; i++) {
            sum += a[i];
        }

        return Numbers.toIntExact(sum);
    }

    static long sumToLong(final int[] a) {
        if (a == null || a.length == 0) {
            return 0;
        }

        return sumToLong(a, 0, a.length);
    }

    static long sumToLong(final int[] a, final int fromIndex, final int toIndex) {

        return N.sumToLong(a, fromIndex, toIndex);
    }

    static long sum(final long[] a) {
        if (a == null || a.length == 0) {
            return 0L;
        }

        return sum(a, 0, a.length);
    }

    static long sum(final long[] a, final int fromIndex, final int toIndex) {

        return N.sum(a, fromIndex, toIndex);
    }

    static double sum(final float[] a) {
        if (a == null || a.length == 0) {
            return 0d;
        }

        return sum(a, 0, a.length);
    }

    static double sum(final float[] a, final int fromIndex, final int toIndex) {
        //noinspection resource
        return N.sumToDouble(a, fromIndex, toIndex);
    }

    static double sum(final double[] a) {
        if (a == null || a.length == 0) {
            return 0d;
        }

        return sum(a, 0, a.length);
    }

    static double sum(final double[] a, final int fromIndex, final int toIndex) {
        //noinspection resource
        // return DoubleStream.of(a, fromIndex, toIndex).sum();

        return N.sum(a, fromIndex, toIndex);
    }

    static void complete(final List<ContinuableFuture<Void>> futureList, final Holder<Throwable> eHolder) {
        final Throwable completionFailure = awaitAll(futureList, eHolder);

        if (eHolder.value() != null) {
            addSuppressedIfDistinct(eHolder.value(), completionFailure);
            throwRuntimeException(eHolder);
        }

        if (completionFailure != null) {
            throw toRuntimeException(completionFailure);
        }
    }

    static <E extends Exception> void complete(final List<ContinuableFuture<Void>> futureList, final Holder<Throwable> eHolder, final E throwableTypeToNotUse)
            throws E {
        final Throwable completionFailure = awaitAll(futureList, eHolder);

        if (eHolder.value() != null) {
            addSuppressedIfDistinct(eHolder.value(), completionFailure);
            throwException(eHolder, throwableTypeToNotUse);
        }

        if (completionFailure != null) {
            throw toRuntimeException(completionFailure);
        }
    }

    /**
     * Waits for every submitted task, even after a worker has reported an error. This keeps
     * terminal cleanup from closing sources or shutting down a temporary executor while a
     * sibling task is still using it.
     *
     * <p>If more than one task fails, the first failure is returned and the later ones are attached
     * to it as suppressed exceptions. If the current thread is interrupted while waiting, the interrupt is
     * recorded in {@code eHolder} so that the workers stop (see
     * {@link #stopWorkersOnInterrupt(Holder, Throwable, InterruptedException)}), this method keeps waiting until
     * they have, and the interrupt status is restored before it returns.
     *
     * @param futureList the futures to wait for
     * @param eHolder the operation's shared worker-failure holder
     * @return the first failure observed that is not recorded in {@code eHolder}, or {@code null} if there is none
     */
    private static Throwable awaitAll(final List<? extends ContinuableFuture<?>> futureList, final Holder<Throwable> eHolder) {
        Throwable failure = null;
        boolean interrupted = false;

        for (final ContinuableFuture<?> future : futureList) {
            boolean completed = false;

            while (!completed) {
                try {
                    future.get();
                    completed = true;
                } catch (final InterruptedException e) {
                    interrupted = true;
                    failure = stopWorkersOnInterrupt(eHolder, failure, e);
                } catch (final ExecutionException e) {
                    failure = mergeFailure(failure, e);
                    completed = true;
                } catch (final Throwable e) { // NOSONAR
                    // Includes CancellationException and preserves Error for final rethrow.
                    failure = mergeFailure(failure, e);
                    completed = true;
                }
            }
        }

        if (interrupted) {
            Thread.currentThread().interrupt();
        }

        return failure;
    }

    private static Throwable mergeFailure(final Throwable primary, final Throwable secondary) {
        if (primary == null) {
            return secondary;
        }

        addSuppressedIfDistinct(primary, secondary);
        return primary;
    }

    /**
     * Handles an interrupt of the thread that waits for the workers of a parallel terminal operation.
     *
     * <p>The caller still has to wait for every worker (the stream and a temporary executor are released only after
     * they are quiescent), but the operation is going to fail with this interrupt whatever the workers do from now on.
     * So the interrupt is recorded in {@code eHolder}, the flag every worker loop checks before it takes its next
     * element: the workers stop after the element they are processing instead of consuming the rest of the stream.
     * It is recorded as the {@code UncheckedInterruptedException} the operation would throw anyway. When a worker
     * failure is already recorded (the workers are stopping already), the interrupt is merged into
     * {@code completionFailure} instead, which the callers suppress on that failure.</p>
     *
     * @param eHolder the operation's shared worker-failure holder
     * @param completionFailure the failure collected so far while waiting, may be {@code null}
     * @param e the interrupt
     * @return the failure collected so far while waiting, may be {@code null}
     */
    // deep review 2026-11-30 G18: an interrupted caller of a parallel forEach/reduce/collect/... used to wait until the
    // workers had processed the whole remaining stream (for ever, on an infinite one) and only then got the
    // UncheckedInterruptedException; the interrupt never reached the workers.
    private static Throwable stopWorkersOnInterrupt(final Holder<Throwable> eHolder, final Throwable completionFailure, final InterruptedException e) {
        //noinspection SynchronizationOnLocalVariableOrMethodParameter
        synchronized (eHolder) { //NOSONAR
            if (eHolder.value() == null) {
                eHolder.setValue(new UncheckedInterruptedException(e));

                return completionFailure;
            }
        }

        return mergeFailure(completionFailure, e);
    }

    static Deque<LocalRunnable> completeToClose(final MutableBoolean onGoing, final Holder<AsyncExecutor> holderForAsyncExecutorUsed) {
        final Deque<LocalRunnable> closeHandlers = new LocalArrayDeque<>(1);

        closeHandlers.add(() -> {
            onGoing.setFalse();

            if (holderForAsyncExecutorUsed.isNotNull()) {
                shutdownTempExecutor(holderForAsyncExecutorUsed.value());
            }
        });

        return closeHandlers;
    }

    static void completeAndShutdownTempExecutor(final List<ContinuableFuture<Void>> futureList, final Holder<Throwable> eHolder,
            @SuppressWarnings("rawtypes") final Collection<? extends BaseStream> streams, final AsyncExecutor asyncExecutorToUse) {
        Throwable failure = null;

        try {
            complete(futureList, eHolder);
        } catch (final Throwable e) { // NOSONAR
            failure = e;
        }

        try {
            if (failure != null && streams != null) {
                for (final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s : streams) {
                    closeOpenedSource(s, failure);
                }
            }
        } finally {
            try {
                shutdownTempExecutor(asyncExecutorToUse);
            } catch (final Throwable e) { // NOSONAR
                failure = mergeFailure(failure, e);
            }
        }

        if (failure != null) {
            throw toRuntimeException(failure, true);
        }
    }

    static <E extends Exception> void completeAndShutdownTempExecutor(final List<ContinuableFuture<Void>> futureList, final Holder<Throwable> eHolder,
            @SuppressWarnings("rawtypes") final BaseStream stream, final AsyncExecutor specifiedAsyncExecutor, final AsyncExecutor asyncExecutorToUse)
            throws E {
        completeAndFinishResult(futureList, eHolder, () -> null, stream, specifiedAsyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Waits for all workers, then constructs a shared result before executor shutdown and source cleanup.
     * Unlike {@code completeAndFinishResults}, this does not allocate a list for tasks returning only {@code Void}.
     * Result construction failures keep precedence over cleanup failures.
     *
     * @param <R> the finished result type
     * @param <E> the checked worker/finisher-exception type
     * @param futureList the submitted tasks
     * @param eHolder the shared worker-failure holder
     * @param finisher the supplier of the result after every task is quiescent
     * @param stream the source stream to close after the result is assembled
     * @param specifiedAsyncExecutor the caller-supplied executor, which must not be shut down
     * @param asyncExecutorToUse the executor actually used for the tasks
     * @param throwableTypeToNotUse an unused type token for checked-exception inference
     * @return the finished result
     * @throws E if a worker, finisher, or cleanup reports an exception
     */
    static <R, E extends Exception> R completeAndFinishResult(final List<ContinuableFuture<Void>> futureList, final Holder<Throwable> eHolder,
            final Throwables.Supplier<? extends R, E> finisher, @SuppressWarnings("rawtypes") final BaseStream stream,
            final AsyncExecutor specifiedAsyncExecutor, final AsyncExecutor asyncExecutorToUse, final E throwableTypeToNotUse) throws E {
        Throwable failure = null;
        R finishedResult = null;

        try {
            complete(futureList, eHolder, throwableTypeToNotUse);
            finishedResult = finisher.get();
        } catch (final Throwable e) { // NOSONAR
            failure = e;
        }

        try {
            try {
                shutdownTempExecutor(asyncExecutorToUse, specifiedAsyncExecutor);
            } catch (final Throwable e) { // NOSONAR
                failure = mergeFailure(failure, e);
            }
        } finally {
            try {
                stream.close();
            } catch (final Throwable e) { // NOSONAR
                failure = mergeFailure(failure, e);
            }
        }

        if (failure != null) {
            final Holder<Throwable> failureHolder = Holder.of(failure);
            throwException(failureHolder, throwableTypeToNotUse);
        }

        return finishedResult;
    }

    /**
     * Waits for all value-producing tasks, finishes their results in submission order, and only
     * then shuts down a temporary executor and closes the source stream. No result is exposed when
     * a worker, completion, finisher, executor-shutdown, or close operation fails.
     *
     * @param <R> the task result type
     * @param <U> the finished result type
     * @param futureList the submitted tasks, in submission order
     * @param eHolder the shared worker-failure holder
     * @param finisher the function that assembles the task results after every task is quiescent
     * @param stream the source stream to close after the result is assembled
     * @param specifiedAsyncExecutor the caller-supplied executor, which must not be shut down
     * @param asyncExecutorToUse the executor actually used for the tasks
     * @return the finished result
     * @throws RuntimeException if a worker, result finisher, executor shutdown, or stream close throws a runtime exception,
     *         or waiting for a task is interrupted or fails
     */
    static <R, U> U completeAndFinishResults(final List<ContinuableFuture<R>> futureList, final Holder<Throwable> eHolder,
            final Throwables.Function<? super List<R>, ? extends U, RuntimeException> finisher, @SuppressWarnings("rawtypes") final BaseStream stream,
            final AsyncExecutor specifiedAsyncExecutor, final AsyncExecutor asyncExecutorToUse) throws RuntimeException {
        return completeAndFinishResults(futureList, eHolder, finisher, stream, specifiedAsyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Checked-exception variant of {@link #completeAndFinishResults(List, Holder,
     * Throwables.Function, BaseStream, AsyncExecutor, AsyncExecutor)}. The final argument is used
     * only to preserve the checked exception type reported by a worker or the finisher.
     *
     * @param <R> the task result type
     * @param <U> the finished result type
     * @param <E> the checked worker/finisher-exception type
     * @param futureList the submitted tasks, in submission order
     * @param eHolder the shared worker-failure holder
     * @param finisher the function that assembles the task results after every task is quiescent
     * @param stream the source stream to close after the result is assembled
     * @param specifiedAsyncExecutor the caller-supplied executor, which must not be shut down
     * @param asyncExecutorToUse the executor actually used for the tasks
     * @param throwableTypeToNotUse an unused type token for checked-exception inference
     * @return the finished result
     * @throws RuntimeException if a worker, result finisher, executor shutdown, or stream close throws a runtime exception,
     *         or waiting for a task is interrupted or fails
     * @throws E if a worker or the finisher reports a checked exception
     */
    static <R, U, E extends Exception> U completeAndFinishResults(final List<ContinuableFuture<R>> futureList, final Holder<Throwable> eHolder,
            final Throwables.Function<? super List<R>, ? extends U, E> finisher, @SuppressWarnings("rawtypes") final BaseStream stream,
            final AsyncExecutor specifiedAsyncExecutor, final AsyncExecutor asyncExecutorToUse, @SuppressWarnings("unused") final E throwableTypeToNotUse)
            throws RuntimeException, E {
        final List<R> results = new ArrayList<>(futureList.size());
        Throwable completionFailure = null;
        Throwable finisherFailure = null;
        U finishedResult = null;
        boolean interrupted = false;

        try {
            for (final ContinuableFuture<R> future : futureList) {
                boolean completed = false;

                while (!completed) {
                    try {
                        results.add(future.get());
                        completed = true;
                    } catch (final InterruptedException e) {
                        interrupted = true;
                        completionFailure = stopWorkersOnInterrupt(eHolder, completionFailure, e);
                    } catch (final ExecutionException e) {
                        completionFailure = mergeFailure(completionFailure, e);
                        completed = true;
                    } catch (final Throwable e) { // NOSONAR
                        // Includes CancellationException and preserves Error for final rethrow.
                        completionFailure = mergeFailure(completionFailure, e);
                        completed = true;
                    }
                }
            }

            if (eHolder.value() == null && completionFailure == null) {
                try {
                    finishedResult = finisher.apply(results);
                } catch (final Throwable e) { // NOSONAR
                    finisherFailure = e;
                }
            }
        } finally {
            if (eHolder.value() != null && completionFailure != null) {
                addSuppressedIfDistinct(eHolder.value(), completionFailure);
                completionFailure = null;
            }

            final Throwable primaryFailure = eHolder.value() != null ? eHolder.value() : finisherFailure;

            try {
                try {
                    shutdownTempExecutor(asyncExecutorToUse, specifiedAsyncExecutor);
                } catch (final Throwable e) { // NOSONAR
                    if (primaryFailure == null) {
                        completionFailure = mergeFailure(completionFailure, e);
                    } else {
                        addSuppressedIfDistinct(primaryFailure, e);
                    }
                }
            } finally {
                try {
                    stream.close();
                } catch (final Throwable e) { // NOSONAR
                    if (primaryFailure == null) {
                        completionFailure = mergeFailure(completionFailure, e);
                    } else {
                        addSuppressedIfDistinct(primaryFailure, e);
                    }
                }
            }

            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        if (eHolder.value() != null) {
            addSuppressedIfDistinct(eHolder.value(), completionFailure);
            throwException(eHolder, throwableTypeToNotUse);
        }

        if (finisherFailure != null) {
            final Holder<Throwable> finisherFailureHolder = Holder.of(finisherFailure);
            throwException(finisherFailureHolder, throwableTypeToNotUse);
        }

        if (completionFailure != null) {
            throw toRuntimeException(completionFailure, true);
        }

        return finishedResult;
    }

    static <R> R completeAndCollectResult(final List<ContinuableFuture<R>> futureList, final Holder<Throwable> eHolder, final Supplier<R> supplier,
            final BiConsumer<R, R> combiner, @SuppressWarnings("rawtypes") final BaseStream stream, final AsyncExecutor specifiedAsyncExecutor,
            final AsyncExecutor asyncExecutorToUse) {
        R container = (R) NONE;
        Throwable finisherFailure = null;
        Throwable completionFailure = null;
        boolean interrupted = false;

        try {
            for (final ContinuableFuture<R> future : futureList) {
                R result = (R) NONE;
                boolean completed = false;

                while (!completed) {
                    try {
                        result = future.get();
                        completed = true;
                    } catch (final InterruptedException e) {
                        interrupted = true;
                        completionFailure = stopWorkersOnInterrupt(eHolder, completionFailure, e);
                    } catch (final ExecutionException e) {
                        completionFailure = mergeFailure(completionFailure, e);
                        completed = true;
                    } catch (final Throwable e) { // NOSONAR
                        // Includes CancellationException and preserves Error for final rethrow.
                        completionFailure = mergeFailure(completionFailure, e);
                        completed = true;
                    }
                }

                if (result != NONE && completionFailure == null && eHolder.value() == null) {
                    try {
                        if (container == NONE) {
                            container = result;
                        } else {
                            combiner.accept(container, result);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        completionFailure = mergeFailure(completionFailure, e);
                    }
                }
            }

            if (container == NONE && completionFailure == null && eHolder.value() == null) {
                try {
                    container = N.requireNonNull(supplier.get(), "supplier returned null");
                } catch (final Throwable e) { // NOSONAR
                    finisherFailure = e;
                }
            }
        } finally {
            if (eHolder.value() != null && completionFailure != null) {
                addSuppressedIfDistinct(eHolder.value(), completionFailure);
                completionFailure = null;
            }

            final Throwable primaryFailure = eHolder.value() != null ? eHolder.value() : finisherFailure;

            try {
                try {
                    shutdownTempExecutor(asyncExecutorToUse, specifiedAsyncExecutor);
                } catch (final Throwable e) { // NOSONAR
                    if (primaryFailure == null) {
                        completionFailure = mergeFailure(completionFailure, e);
                    } else {
                        addSuppressedIfDistinct(primaryFailure, e);
                    }
                }
            } finally {
                try {
                    stream.close();
                } catch (final Throwable e) { // NOSONAR
                    if (primaryFailure == null) {
                        completionFailure = mergeFailure(completionFailure, e);
                    } else {
                        addSuppressedIfDistinct(primaryFailure, e);
                    }
                }
            }

            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        // deep review 2026-11-30 (round 2): a checked exception that a collect callback threw without declaring it (a
        // sneaky throw; the functional interfaces declare none) is rethrown as it is, as the sequential collect and every
        // other parallel terminal operation do (completeAndFinishResult). Only here it used to arrive wrapped.
        if (eHolder.value() != null) {
            addSuppressedIfDistinct(eHolder.value(), completionFailure);
            throwException(eHolder, (RuntimeException) null);
        }

        if (finisherFailure != null) {
            throwException(Holder.of(finisherFailure), (RuntimeException) null);
        }

        if (completionFailure != null) {
            throw toRuntimeException(completionFailure);
        }

        return container;
    }

    static int calculateBufferedSize(final int length, final int readThreadNum) {
        final int min = (int) Math.min(MAX_BUFFERED_SIZE, Math.max((long) readThreadNum * 16, 16L));
        final int sizeForIterators = (int) Math.min(MAX_BUFFERED_SIZE, (long) length * DEFAULT_BUFFERED_SIZE_PER_ITERATOR);
        return N.max(sizeForIterators, min);
    }

    static int toInt(final long max) {
        return max > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) max;
    }

    static void setError(final Holder<Throwable> errorHolder, final Throwable e, final MutableBoolean onGoing) {
        // Set error handle first, then set onGoing sign.
        // If onGoing sign is set first but error has not been set, threads may stop without throwing exception because errorHolder is empty.
        setError(errorHolder, e);

        onGoing.setFalse();
    }

    static void setStopFlagAndThrowException(final Holder<Throwable> errorHolder, final MutableBoolean onGoing) {
        onGoing.setFalse();

        //noinspection SynchronizationOnLocalVariableOrMethodParameter
        synchronized (errorHolder) { //NOSONAR
            final Throwable e = errorHolder.getAndSet(null);

            if (e != null) {
                // deep review 2026-12-04 G18 (reported by G16): a checked exception that a callback of a parallel or
                // buffered stage threw without declaring it (a sneaky throw) is rethrown as it is, as the sequential
                // stages and every parallel terminal operation (throwException) rethrow it; it used to reach the caller
                // wrapped (an IOException as UncheckedIOException). Still converted as before: the reader's own interrupt
                // (InterruptedException from its queue poll: UncheckedInterruptedException, interrupt status restored)
                // and a worker's interrupt, which the workers record wrapped in an ExecutionException so that the
                // consumer thread does not interrupt itself (the wrapper is unwrapped, as any reflective wrapper).
                throw workerFailureToThrow(e);
            }
        }
    }

    /**
     * Returns the exception to throw for a failure recorded by a worker or reader thread of a parallel or buffered stage
     * (see {@link #setStopFlagAndThrowException(Holder, MutableBoolean)}), or throws it right away: a checked exception
     * that a callback threw without declaring it is thrown as it is; an {@code InterruptedException}, an
     * {@code ExecutionException} (a worker's interrupt, recorded wrapped) and an {@code InvocationTargetException} are
     * converted by {@link #toRuntimeException(Throwable, boolean)}, which also throws an {@code Error} as it is.
     *
     * @param e the recorded failure
     * @return the runtime exception to throw
     */
    static RuntimeException workerFailureToThrow(final Throwable e) {
        // deep review 2026-12-04 coordinator (T8, after G18): one rule for setStopFlagAndThrowException and the start()
        // failure path of ParallelPrimitiveBuffer's ring, which still wrapped the recorded worker failure: a sneaky
        // IOException arrived raw when every worker had been submitted, but as UncheckedIOException when a later
        // submission was rejected.
        if (e instanceof Exception && !(e instanceof RuntimeException) && !(e instanceof InterruptedException) && !(e instanceof ExecutionException)
                && !(e instanceof java.lang.reflect.InvocationTargetException)) {
            throw StreamBase.<RuntimeException> sneakyThrow(e);
        }

        return toRuntimeException(e, true);
    }

    static void throwRuntimeException(final Holder<Throwable> eHolder) {
        final Throwable e = eHolder.value();

        if (e instanceof RuntimeException runtimeException) {
            throw runtimeException;
        } else if (e instanceof Error error) {
            throw error;
        } else {
            throw toRuntimeException(e);
        }
    }

    static <E extends Exception> void throwException(final Holder<Throwable> eHolder, @SuppressWarnings("unused") final E throwableTypeToNotUse) throws E { //NOSONAR
        final Throwable e = eHolder.value();

        if (e instanceof Exception) {
            throw (E) e;
        } else if (e instanceof Error error) {
            throw error;
        } else {
            throw toRuntimeException(e);
        }
    }

    static RuntimeException toRuntimeException(final Exception e) {
        return toRuntimeException(e, true);
    }

    static RuntimeException toRuntimeException(final Throwable e) {
        // throwIfItIsError = true: an Error (AssertionError, OutOfMemoryError, ...) raised by user code in a
        // worker must reach the caller AS an Error. Wrapping it in a RuntimeException lets an ordinary
        // `catch (Exception)` swallow it and silently truncate the stream. ExceptionUtil's 2-arg overload
        // defaults this to false, so it has to be spelled out here.
        return toRuntimeException(e, true);
    }

    static RuntimeException toRuntimeException(final Throwable e, final boolean throwIfItIsError) {
        // Collect suppressed exceptions attached to any ExecutionException / InvocationTargetException /
        // UndeclaredThrowableException wrapper before ExceptionUtil unwraps and discards it.
        List<Throwable> wrapperSuppressed = null;
        Throwable cursor = e;

        // 100 = ExceptionUtil's unwrap limit (MAX_DEPTH_FOR_LOOP_CAUSE): stopping earlier (64, review 2026-11-26) lost the
        // suppressed exceptions of the wrappers ExceptionUtil still unwraps and discards.
        for (int depth = 0; depth < 100 && (cursor instanceof ExecutionException || cursor instanceof java.lang.reflect.InvocationTargetException
                || cursor instanceof java.lang.reflect.UndeclaredThrowableException) && cursor.getCause() != null; depth++) {
            final Throwable[] suppressed = cursor.getSuppressed();

            if (suppressed.length > 0) {
                if (wrapperSuppressed == null) {
                    wrapperSuppressed = new ArrayList<>(suppressed.length);
                }

                Collections.addAll(wrapperSuppressed, suppressed);
            }

            cursor = cursor.getCause();
        }

        try {
            final RuntimeException runtimeException = ExceptionUtil.toRuntimeException(e, true, throwIfItIsError);

            if (wrapperSuppressed != null) {
                for (final Throwable suppressed : wrapperSuppressed) {
                    addSuppressedIfAbsent(runtimeException, suppressed);
                }
            }

            return runtimeException;
        } catch (final Error error) {
            if (wrapperSuppressed != null) {
                for (final Throwable suppressed : wrapperSuppressed) {
                    addSuppressedIfAbsent(error, suppressed);
                }
            }

            throw error;
        }
    }

    /**
     * Returns {@code true} if the collector declares {@code IDENTITY_FINISH}, so its finisher can be skipped.
     * A {@code null} characteristics set is treated as empty (the finisher is applied), as the parallel
     * collect/groupTo paths already did, instead of failing with {@code NullPointerException}.
     *
     * @param collector the collector to inspect
     * @return whether the collector's finisher is the identity function
     */
    static boolean isIdentityFinish(final java.util.stream.Collector<?, ?, ?> collector) {
        final java.util.Set<java.util.stream.Collector.Characteristics> characteristics = collector.characteristics();

        return characteristics != null && characteristics.contains(java.util.stream.Collector.Characteristics.IDENTITY_FINISH);
    }

    /**
     * Rethrows a failure cached by a lazily initialized iterator: an {@link Error} is thrown directly, a
     * {@link RuntimeException} is returned so callers can write {@code throw rethrowCachedFailure(failure)}, and a
     * checked exception (one a callback threw without declaring it) is rethrown as it is.
     *
     * @param failure the cached failure
     * @return the failure, if it is a {@code RuntimeException}
     * @throws Error if {@code failure} is an {@code Error}
     */
    static RuntimeException rethrowCachedFailure(final Throwable failure) throws Error {
        if (failure instanceof Error) {
            throw (Error) failure;
        } else if (failure instanceof RuntimeException) {
            return (RuntimeException) failure;
        }

        // A checked exception thrown "sneakily" by a callback: rethrow it as it is.
        throw StreamBase.<RuntimeException> sneakyThrow(failure);
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> E sneakyThrow(final Throwable e) throws E {
        throw (E) e;
    }

    private static boolean isPrimitiveDefaultComparator(final Comparator<?> cmp) {
        return cmp == INT_COMPARATOR || cmp == LONG_COMPARATOR || cmp == DOUBLE_COMPARATOR || cmp == CHAR_COMPARATOR || cmp == BYTE_COMPARATOR
                || cmp == SHORT_COMPARATOR || cmp == FLOAT_COMPARATOR;
    }

    private static boolean isDefaultComparator(final Comparator<?> cmp) {
        return cmp == NATURAL_COMPARATOR || isPrimitiveDefaultComparator(cmp);
    }

    static boolean isSameComparator(final Comparator<?> a, final Comparator<?> b) {
        if (a == b) { // NOSONAR
            return true;
        } else if (a == null) {
            return isDefaultComparator(b);
        } else if (b == null) {
            return isDefaultComparator(a);
        } else {
            // NATURAL_COMPARATOR is null-first whereas Comparator.naturalOrder() rejects nulls, so they are equivalent
            // only when paired with a non-null primitive default comparator (e.g. boxed primitive streams).
            return ((a == NATURAL_COMPARATOR || a == Comparator.naturalOrder()) && isPrimitiveDefaultComparator(b))
                    || ((b == NATURAL_COMPARATOR || b == Comparator.naturalOrder()) && isPrimitiveDefaultComparator(a)); // NOSONAR
        }
    }

    /** Returns the original non-null key, including array references, or the stream's shared sentinel for {@code null}. */
    static Object hashKey(final Object obj) {
        return obj == null ? NONE : obj;
    }

    static <T> T[] toArray(final Collection<T> c) {
        // Always a fresh copy. The former reflective ArrayList fast path returned the elementData array of the list
        // itself whenever it was exactly full, so callers could alias (and corrupt) the storage of the list.
        return c.toArray((T[]) new Object[c.size()]);
    }

    static <T> List<T> subList(final List<T> list, final int fromIndex, final int toIndex) {
        return list.subList(fromIndex, N.min(list.size(), toIndex));
    }

    static <T> List<T> slice(final T[] a, final int fromIndex, final int toIndex) {
        if (N.isEmpty(a)) {
            return N.emptyList();
        }

        // return N.toList(N.copyOfRange(a, fromIndex, toIndex));

        return N.slice(a, fromIndex, toIndex);
    }

    private static void submitReservedFireAndForget(final Callable<?> command) {
        boolean submitted = false;

        try {
            DEFAULT_THREAD_POOL_EXECUTOR.execute(() -> {
                try {
                    command.call();
                } catch (final Throwable ignored) { // NOSONAR: preserves pool worker thread when fire-and-forget caller discards Future
                    // Worker errors of interest are already captured in eHolder by the stream caller.
                } finally {
                    ACTIVE_THREAD_NUM.decrementAndGet();
                }
            });
            submitted = true;
        } finally {
            if (!submitted) {
                ACTIVE_THREAD_NUM.decrementAndGet();
            }
        }
    }

    /**
     * Submits {@code futureTask} to the shared default pool under a reservation the caller has already taken in
     * {@code ACTIVE_THREAD_NUM}, and returns its {@code ContinuableFuture}, whose continuations run on the default pool
     * (as in r156). The future is bound to the default pool directly (review 2026-11-27): {@code ContinuableFuture.wrap}
     * would take the lock of the library-wide {@code N.ASYNC_EXECUTOR} for every submission, create that pool and its
     * shutdown hook on first use, and fail once it has been shut down. A failed submission releases the reservation.
     */
    private static <R> ContinuableFuture<R> submitReservedFutureTask(final FutureTask<? extends R> futureTask) {
        final TrackedDefaultFuture<R> tracked = new TrackedDefaultFuture<>(futureTask);
        final ContinuableFuture<R> result = InternalUtil.newContinuableFuture(tracked, DEFAULT_THREAD_POOL_EXECUTOR);

        try {
            DEFAULT_THREAD_POOL_EXECUTOR.execute(tracked);
            return result;
        } catch (final Throwable e) {
            if (tracked.releaseIfQueued()) {
                ACTIVE_THREAD_NUM.decrementAndGet();
            }

            throw e;
        }
    }

    private static final class TrackedDefaultFuture<R> implements Runnable, Future<R> {
        private static final int STATE_QUEUED = 0;
        private static final int STATE_RUNNING = 1;
        private static final int STATE_RELEASED = 2;

        private final FutureTask<? extends R> futureTask;
        // Count each active/queued submission once using 3 states (QUEUED/RUNNING/RELEASED) so cancelling an
        // already-running FutureTask (whose JDK state stays NEW during execution) does not decrement
        // ACTIVE_THREAD_NUM while the worker thread is still occupied.
        private final AtomicInteger state = new AtomicInteger(STATE_QUEUED);

        TrackedDefaultFuture(final FutureTask<? extends R> futureTask) {
            this.futureTask = futureTask;
        }

        boolean releaseIfQueued() {
            return state.compareAndSet(STATE_QUEUED, STATE_RELEASED);
        }

        @Override
        public void run() {
            if (!state.compareAndSet(STATE_QUEUED, STATE_RUNNING)) {
                // Already released by a pre-run cancel(); delegate so FutureTask observes cancelled state.
                futureTask.run();
                return;
            }

            try {
                futureTask.run();
            } finally {
                if (state.compareAndSet(STATE_RUNNING, STATE_RELEASED)) {
                    ACTIVE_THREAD_NUM.decrementAndGet();
                }
            }
        }

        @Override
        public boolean cancel(final boolean mayInterruptIfRunning) {
            final boolean canceled = futureTask.cancel(mayInterruptIfRunning);

            if (canceled && state.compareAndSet(STATE_QUEUED, STATE_RELEASED)) {
                ACTIVE_THREAD_NUM.decrementAndGet();
            }

            return canceled;
        }

        @Override
        public boolean isCancelled() {
            return futureTask.isCancelled();
        }

        @Override
        public boolean isDone() {
            return futureTask.isDone();
        }

        @Override
        public R get() throws InterruptedException, ExecutionException {
            return futureTask.get();
        }

        @Override
        public R get(final long timeout, final TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
            return futureTask.get(timeout, unit);
        }
    }

    /**
     * Selects the supplied executor, or uses the shared executor when it has room for the
     * requested workers. If the shared executor is too busy, creates an owned temporary executor
     * that the operation must release through {@code shutdownTempExecutor}.
     *
     * @param asyncExecutor the requested executor; {@code null} selects the shared executor when possible
     * @param threadNum the positive number of workers needed by the operation
     * @return the executor selected for the operation
     */
    @SuppressFBWarnings("NP_LOAD_OF_KNOWN_NULL_VALUE")
    protected static AsyncExecutor checkAsyncExecutor(AsyncExecutor asyncExecutor, final int threadNum) {
        if (asyncExecutor == null || asyncExecutor == DEFAULT_ASYNC_EXECUTOR) {
            final int activeCount = ACTIVE_THREAD_NUM.get();

            if (CORE_THREAD_POOL_SIZE - activeCount - threadNum > RESERVED_POOL_SIZE) {
                return DEFAULT_ASYNC_EXECUTOR;
            }

            logActiveThreads(activeCount);

            // The owning AsyncExecutor(core, max, keepAlive, unit) constructor is required here: the
            // AsyncExecutor(Executor) constructor records ownsExecutor=false, so shutdownTempExecutor()
            // would never shut the wrapped pool down, and Executors.newFixedThreadPool's threads are
            // NON-DAEMON with no core timeout - the JVM could then never exit. core == max keeps the
            // scheduling identical to a fixed pool (keepAliveTime is inert with no excess threads).
            asyncExecutor = new AsyncExecutor(threadNum + 1, threadNum + 1, TEMP_EXECUTOR_KEEP_ALIVE_SECONDS, TimeUnit.SECONDS); // + 1, just in case.
        }

        return asyncExecutor;
    }

    /**
     * Submits a worker without retaining its future. A busy shared executor is replaced with
     * an owned temporary executor; callers must retain and eventually release the returned executor.
     *
     * @param asyncExecutorToUse the current executor; {@code null} selects the shared executor when possible
     * @param maxThreadNum the maximum number of workers planned for the operation
     * @param taskIndex the zero-based index of this worker, used to size a fallback executor
     * @param command the worker to execute
     * @return the executor used for submission
     */
    protected static AsyncExecutor execute(final AsyncExecutor asyncExecutorToUse, final int maxThreadNum, final int taskIndex, final Runnable command) {
        return execute(asyncExecutorToUse, maxThreadNum, taskIndex, Fn.r2c(command));
    }

    /**
     * Submits a callable worker without retaining its future or result.
     * Callers must retain and eventually release any returned temporary executor.
     *
     * @param asyncExecutorToUse the current executor; {@code null} selects the shared executor when possible
     * @param maxThreadNum the maximum number of workers planned for the operation
     * @param taskIndex the zero-based index of this worker, used to size a fallback executor
     * @param command the worker to execute
     * @return the executor used for submission
     */
    protected static AsyncExecutor execute(final AsyncExecutor asyncExecutorToUse, final int maxThreadNum, final int taskIndex, final Callable<?> command) {
        return execute(asyncExecutorToUse, maxThreadNum, taskIndex, null, command);
    }

    /**
     * Submits a worker and optionally appends its future to the operation's future list.
     * Callers must retain and eventually release any returned temporary executor.
     *
     * @param asyncExecutorToUse the current executor; {@code null} selects the shared executor when possible
     * @param maxThreadNum the maximum number of workers planned for the operation
     * @param taskIndex the zero-based index of this worker, used to size a fallback executor
     * @param futureList the list that receives the submitted future, or {@code null} to discard it
     * @param command the worker to execute
     * @return the executor used for submission
     */
    protected static AsyncExecutor execute(final AsyncExecutor asyncExecutorToUse, final int maxThreadNum, final int taskIndex,
            final List<ContinuableFuture<Void>> futureList, final Runnable command) {
        return execute(asyncExecutorToUse, maxThreadNum, taskIndex, futureList, Fn.r2c(command));
    }

    /**
     * Submits a callable worker, creating an owned temporary executor if the shared executor is
     * too busy. The returned executor must be reused for subsequent submissions and released when
     * the operation completes. Submission failures propagate to the caller.
     *
     * @param <R> the worker result type
     * @param asyncExecutorToUse the current executor; {@code null} selects the shared executor when possible
     * @param maxThreadNum the maximum number of workers planned for the operation
     * @param taskIndex the zero-based index of this worker, used to size a fallback executor
     * @param futureList the list that receives the submitted future, or {@code null} to discard it
     * @param command the worker to execute
     * @return the executor used for submission
     */
    protected static <R> AsyncExecutor execute(AsyncExecutor asyncExecutorToUse, final int maxThreadNum, final int taskIndex,
            final List<ContinuableFuture<R>> futureList, final Callable<? extends R> command) {
        // if (executorNumForVirtualThread == 0 || isVirtualThreadSupported == false) {
        if (asyncExecutorToUse == null) {
            asyncExecutorToUse = DEFAULT_ASYNC_EXECUTOR;
        }

        boolean createdTempExecutor = false;

        if (asyncExecutorToUse == DEFAULT_ASYNC_EXECUTOR) {
            N.checkArgNotNull(command, cs.command);

            int activeCount;
            while (true) {
                activeCount = ACTIVE_THREAD_NUM.get();

                if (CORE_THREAD_POOL_SIZE - activeCount <= RESERVED_POOL_SIZE) {
                    break;
                }

                if (ACTIVE_THREAD_NUM.compareAndSet(activeCount, activeCount + 1)) {
                    if (futureList == null) {
                        submitReservedFireAndForget(command);
                    } else {
                        futureList.add(submitReservedFutureTask(new FutureTask<>(command::call)));
                    }

                    return asyncExecutorToUse;
                }
            }

            logActiveThreads(activeCount);

            // The owning AsyncExecutor(core, max, keepAlive, unit) constructor is required here: the
            // AsyncExecutor(Executor) constructor records ownsExecutor=false, so shutdownTempExecutor()
            // would never shut the wrapped pool down, and Executors.newFixedThreadPool's threads are
            // NON-DAEMON with no core timeout - the JVM could then never exit. core == max keeps the
            // scheduling identical to a fixed pool (keepAliveTime is inert with no excess threads).
            asyncExecutorToUse = new AsyncExecutor(maxThreadNum - taskIndex + 1, maxThreadNum - taskIndex + 1, TEMP_EXECUTOR_KEEP_ALIVE_SECONDS,
                    TimeUnit.SECONDS); // + 1, just in case.
            createdTempExecutor = true;
        }

        try {
            if (futureList == null) {
                asyncExecutorToUse.execute(command);
            } else {
                futureList.add(asyncExecutorToUse.execute(command));
            }
        } catch (final Throwable e) {
            if (createdTempExecutor) {
                shutdownTempExecutor(asyncExecutorToUse);
            }

            throw e;
        }

        return asyncExecutorToUse;
    }

    /**
     * Submits a worker while recording submission or execution failures in the shared error holder.
     * No worker is submitted if a failure has already been recorded.
     *
     * @param asyncExecutorToUse the current executor; {@code null} selects the shared executor when possible
     * @param maxThreadNum the maximum number of workers planned for the operation
     * @param taskIndex the zero-based index of this worker, used to size a fallback executor
     * @param futureList the list that receives the submitted future, or {@code null} to discard it
     * @param eHolder the operation's shared error holder, checked before submission
     * @param command the worker to execute
     * @return the executor selected on successful submission, or the current executor when skipped or rejected
     */
    protected static AsyncExecutor execute(final AsyncExecutor asyncExecutorToUse, final int maxThreadNum, final int taskIndex,
            final List<ContinuableFuture<Void>> futureList, final Holder<Throwable> eHolder, final Runnable command) {
        return execute(asyncExecutorToUse, maxThreadNum, taskIndex, futureList, eHolder, Fn.r2c(command));
    }

    /**
     * Submits a callable worker while recording submission or execution failures in the shared
     * error holder. A worker that fails completes with a {@code null} result; the operation's
     * completion helper must inspect the error holder before using collected results.
     * No worker is submitted if a failure has already been recorded.
     *
     * @param <R> the worker result type
     * @param asyncExecutorToUse the current executor; {@code null} selects the shared executor when possible
     * @param maxThreadNum the maximum number of workers planned for the operation
     * @param taskIndex the zero-based index of this worker, used to size a fallback executor
     * @param futureList the list that receives the submitted future, or {@code null} to discard it
     * @param eHolder the operation's shared error holder, checked before submission
     * @param command the worker to execute
     * @return the executor selected on successful submission, or the current executor when skipped or rejected
     */
    protected static <R> AsyncExecutor execute(final AsyncExecutor asyncExecutorToUse, final int maxThreadNum, final int taskIndex,
            final List<ContinuableFuture<R>> futureList, final Holder<Throwable> eHolder, final Callable<? extends R> command) {
        if (eHolder.value() != null) {
            return asyncExecutorToUse;
        }

        try {
            return execute(asyncExecutorToUse, maxThreadNum, taskIndex, futureList, () -> callWithErrorCapture(command, eHolder));
        } catch (final Throwable e) { // NOSONAR: any failure to SUBMIT must go through eHolder, not escape
            // Let accepted workers stop and the terminal completion helper close the stream before rethrowing.
            // An Error still reaches the caller as itself - throwException() rethrows Error unwrapped.
            setError(eHolder, e);
            return asyncExecutorToUse;
        }
    }

    static <R> R callWithErrorCapture(final Callable<? extends R> command, final Holder<Throwable> eHolder) {
        try {
            return command.call();
        } catch (final Throwable e) { // NOSONAR
            // Setup such as a collector supplier or the first iterator read can also fail before a worker's traversal loop.
            setError(eHolder, e);
            return null;
        }
    }

    static void shutdownTempExecutor(final AsyncExecutor asyncExecutorToUse) {
        shutdownTempExecutor(asyncExecutorToUse, null);
    }

    static void shutdownTempExecutor(final AsyncExecutor asyncExecutorToUse, final AsyncExecutor specifiedAsyncExecutor) {
        if (asyncExecutorToUse == null || asyncExecutorToUse == DEFAULT_ASYNC_EXECUTOR || asyncExecutorToUse == specifiedAsyncExecutor) {
            // continue;
        } else {

            asyncExecutorToUse.shutdown();
        }
    }

    /**
     * Owns the sub-stream a parallel {@code flatMap} worker is currently draining, so that adopting a newly
     * mapped stream and closing the one being held cannot interleave.
     *
     * <p>Without it a worker sitting inside {@code mapper.apply(...)} - where the previous sub-stream has
     * already been closed and the field cleared - stores its freshly opened sub-stream <i>after</i> the
     * pipeline's close handler has run, and nothing ever closes it. The race window is as wide as the mapper
     * call, so a mapper that opens a real resource leaks on almost every early close while a trivial one
     * almost never does. The field cannot be plain either: workers write it and the closing thread reads it.
     *
     * <p>A worker done with the stream it holds closes it while still holding it, and lets go of it only then
     * ({@link #close(boolean)}): a close of the pipeline that comes meanwhile waits for that close.
     *
     * <p>{@code iteratorEx()} and {@code close()} are deliberately left outside the monitor - holding it
     * across foreign code would turn a close that never blocks into one that can.
     *
     * <p>Sequential {@code flatMap} iterators use {@link SequentialMappedStreamHolder} or
     * {@link SequentialFlatMapObjIterator} to avoid two monitor operations per mapped child.
     * One-shot suppliers ({@code appendIfEmpty}, {@code deferTail}) use this holder.
     */
    static final class MappedStreamHolder {
        // volatile (deep review 2026-11-30, round 17): the owning worker reads and clears it outside the monitor in
        // close(false); adopt and detach write it under the monitor, together with closed.
        private volatile BaseStream<?, ?, ?, ?, ?, ?, ?, ?> current;
        private volatile boolean closed;

        boolean isClosed() {
            return closed;
        }

        /**
         * Takes ownership of {@code mapped}.
         *
         * @return {@code false} if this holder is already closed, in which case {@code mapped} belongs to the
         *         caller, who must close it and stop iterating
         */
        synchronized boolean adopt(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped) {
            if (closed) {
                return false;
            }

            current = mapped;
            return true;
        }

        /**
         * Takes ownership of {@code mapped}, or closes it when this holder is already closed.
         *
         * <p>A buffered reader may finish a lazily evaluated supplier ({@code appendIfEmpty}, {@code deferTail})
         * after a short-circuiting consumer has closed its pipeline. That late result never acquired an owner, so
         * the thread that produced it closes it here, outside the monitor.
         *
         * @param mapped the lazily created stream, may be {@code null}
         * @return {@code true} if {@code mapped} is now owned; {@code false} if it arrived after closing and was closed
         */
        boolean adoptOrClose(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped) {
            if (adopt(mapped)) {
                return true;
            }

            if (mapped != null) {
                mapped.close();
            }

            return false;
        }

        /**
         * Closes the held stream, if any, and rejects every later adoption. The stream's close handlers run
         * outside the monitor, as on the parallel flatMap paths.
         */
        @SuppressWarnings("resource")
        void close() {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = detach();

            if (mapped != null) {
                mapped.close();
            }
        }

        /**
         * Closes the held stream, if any: for good when {@code noMoreAdoptions} is {@code true} (as {@link #close()}:
         * the iterator that owns this holder is being closed, on whichever thread closes the pipeline), otherwise for
         * the owning worker, which is done with the stream it holds (drained, or its iteration failed) and may adopt
         * the next one.
         *
         * <p>Deep review 2026-11-30 (round 17): the worker closes the stream while it still holds it, and lets go of it
         * only then. A close of the pipeline from another thread that comes meanwhile therefore still finds the stream
         * and closes it too, and {@code StreamBase.close()} makes that second close wait until the worker's has run the
         * stream's handlers (once): the pipeline's close returns after them, and runs the upstream onClose handlers after
         * them (child first). The worker used to let go first (r169): the pipeline's close then found nothing to close,
         * ran the upstream handlers and returned while the mapped stream's handlers were still running on the worker.
         *
         * @param noMoreAdoptions {@code true} when the owning iterator is being closed for good
         */
        @SuppressWarnings("resource")
        void close(final boolean noMoreAdoptions) {
            if (noMoreAdoptions) {
                close();
                return;
            }

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = current;

            if (mapped != null) {
                try {
                    mapped.close();
                } finally {
                    // Only the owning worker stores a stream here (adopt), so this never drops a newer one; a close for
                    // good may have cleared it already.
                    current = null;
                }
            }
        }

        /**
         * Hands back the stream being held, if any, for the caller to close outside the monitor, and rejects every
         * later adoption: the owning iterator is being closed for good.
         *
         * <p>Note what this deliberately does <i>not</i> do: it never clears the caller's {@code cur}
         * iterator field. Only the worker that owns an iterator may write {@code cur} - {@code closeResource()}
         * runs on whichever thread called {@code close()}, and clearing {@code cur} from there would be a
         * cross-thread write that the worker double-reads in {@code hasNext()}/{@code next()}. It is also
         * unnecessary: after {@code detach()} the next {@code adopt} fails, and that is what stops the worker.
         */
        private synchronized BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detach() {
            closed = true;

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> tmp = current;
            current = null;
            return tmp;
        }
    }

    /**
     * Owns a sequential flatMap child when a buffered or parallel reader races pipeline closure.
     * Only the producer publishes children; either thread may close the one held.
     *
     * <p>Deep review 2026-11-30 (round 18): a child is closed while it is still held, and let go of only then - by the
     * producer when it is done with it ({@code release()}), by the pipeline's close otherwise. Both may close the same
     * child at once; {@code StreamBase.close()} runs its handlers once and makes the second close wait until the first
     * has run them. A close of the pipeline from another thread therefore returns after the handlers of a child the
     * producer is closing, and runs the upstream onClose handlers after them (child first). The child used to be
     * claimed (cleared) before it was closed, so that no close would wait behind a child's handlers: such a close found
     * nothing to close, ran the upstream handlers and returned while the child's handlers were still running.
     *
     * <p>Callers isolate child advancement from the small per-element {@code hasNext} path so resource
     * coordination does not prevent that frequently called path from being inlined.
     */
    static final class SequentialMappedStreamHolder {
        private static final VarHandle CURRENT;

        static {
            try {
                CURRENT = MethodHandles.lookup().findVarHandle(SequentialMappedStreamHolder.class, "current", BaseStream.class);
            } catch (final ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private volatile BaseStream<?, ?, ?, ?, ?, ?, ?, ?> current;
        private volatile boolean closed;

        boolean isClosed() {
            return closed;
        }

        boolean adoptOrClose(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped) {
            if (mapped == null) {
                return !closed;
            }

            // Full volatile publication must precede the closed check. Together with close's flag write before
            // its (volatile) read of the child, this prevents both threads from missing a child returned during
            // cancellation.
            current = mapped;

            if (!closed) {
                return true;
            }

            release();
            return false;
        }

        /** For the producer, done with its child: closes it, then lets go of it (see the class documentation). */
        @SuppressWarnings("resource")
        void release() {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = current;

            if (mapped != null) {
                try {
                    mapped.close();
                } finally {
                    // Only the producer stores a child, so there is nothing newer to keep: no atomic operation needed.
                    CURRENT.setRelease(this, null);
                }
            }
        }

        /** As {@link #release()}, attaching a failure of the child's close to {@code failure}. */
        @SuppressWarnings("resource")
        void releaseOnFailure(final Throwable failure) {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = current;

            if (mapped != null) {
                try {
                    closeOpenedSource(mapped, failure);
                } finally {
                    CURRENT.setRelease(this, null);
                }
            }
        }

        /**
         * For the pipeline's close, on any thread: rejects later children, closes the one held (waiting for a close of it
         * by the producer that is under way), then lets go of it. The iterator's cur field remains producer-owned and is
         * never cleared by the closing thread.
         */
        @SuppressWarnings("resource")
        void close() {
            closed = true;

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = current;

            if (mapped != null) {
                try {
                    mapped.close();
                } finally {
                    // Not a child the producer adopted meanwhile: the producer closes that one itself (adoptOrClose).
                    CURRENT.compareAndSet(this, mapped, null);
                }
            }
        }
    }

    /**
     * The same single-producer ownership protocol as {@link SequentialMappedStreamHolder}, embedded in
     * object-output iterators to avoid an extra holder lookup and generic stream-close dispatch per child.
     * The current element iterator remains producer-owned; cancellation only closes the child stream (round 18: a
     * close of the pipeline waits for a close of the child by the producer that is under way).
     *
     * <p>Callers keep child advancement separate from their small per-element {@code hasNext} path so
     * ownership coordination does not prevent that frequently called path from being inlined.
     */
    abstract static class SequentialFlatMapObjIterator<T> extends ObjIteratorEx<T> {
        private static final VarHandle CURRENT;

        static {
            try {
                CURRENT = MethodHandles.lookup().findVarHandle(SequentialFlatMapObjIterator.class, "current", Stream.class);
            } catch (final ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private volatile Stream<?> current;
        private volatile boolean closed;

        final boolean isClosed() {
            return closed;
        }

        final boolean adoptOrClose(final Stream<? extends T> mapped) {
            if (mapped == null) {
                return !closed;
            }

            // Full volatile publication precedes the closed check. Close publishes its flag before its (volatile)
            // read of the child, so either the producer or the closer must close a child returned during cancellation.
            current = mapped;

            if (!closed) {
                return true;
            }

            release();
            return false;
        }

        /** For the producer, done with its child: closes it, then lets go of it (as the holder's). */
        @SuppressWarnings("resource")
        final void release() {
            final Stream<?> mapped = current;

            if (mapped != null) {
                try {
                    mapped.close();
                } finally {
                    // Only the producer stores a child, so there is nothing newer to keep: no atomic operation needed.
                    CURRENT.setRelease(this, null);
                }
            }
        }

        /** As {@link #release()}, attaching a failure of the child's close to {@code failure}. */
        @SuppressWarnings("resource")
        final void releaseOnFailure(final Throwable failure) {
            final Stream<?> mapped = current;

            if (mapped != null) {
                try {
                    closeOpenedSource(mapped, failure);
                } finally {
                    CURRENT.setRelease(this, null);
                }
            }
        }

        /**
         * For the pipeline's close, on any thread: rejects later children, closes the one held (waiting for a close of it
         * by the producer that is under way), then lets go of it.
         */
        @SuppressWarnings("resource")
        @Override
        public final void closeResource() {
            closed = true;

            final Stream<?> mapped = current;

            if (mapped != null) {
                try {
                    mapped.close();
                } finally {
                    // Not a child the producer adopted meanwhile: the producer closes that one itself (adoptOrClose).
                    CURRENT.compareAndSet(this, mapped, null);
                }
            }
        }
    }

    static void logActiveThreads(final int activeCount) {
        logger.info(
                "Creating a new thread pool to avoid deadlock when there are too many active threads running in the default thread pool. This new thread pool will be closed or shut down after execution. Core thread pool size: {}, Current active threads: {}",
                CORE_THREAD_POOL_SIZE, activeCount);
    }

    /**
     * A stage that reads its source without emitting - {@code filter}, {@code dropWhile}/{@code skipUntil}, the
     * sequential {@code mapPartial*}, {@code symmetricDifference} - checks once per this many elements in a row whether
     * its stream has been closed (deep review 2026-11-30, round 19), so that a reader thread of a downstream
     * {@code buffered()} or parallel stage stops after the pipeline is closed. {@code step(n)} skips a longer gap over an
     * upstream that reads the skipped elements in parts of (at first) this many elements and checks between them (round
     * 21); {@code skip(n)} checks at its own 1024-element re-check point. Must be a power of 2.
     */
    static final int SCAN_CLOSED_CHECK_INTERVAL = 1024;

    static final int ITERATOR_SPLIT_MAX_CHUNK_SIZE = 1024;

    static final int ITERATOR_SPLIT_MIN_CLAIMS_PER_THREAD = 128;

    static int arraySliceBoundary(final int fromIndex, final int toIndex, final int sliceIndex, final int sliceSize) {
        // Rounded-up slice sizes can place extra workers past the array end. Widen before
        // multiplying, then clamp the offset so those workers get an empty, valid slice.
        return fromIndex + (int) Math.min((long) sliceIndex * sliceSize, toIndex - fromIndex);
    }

    /**
     * Returns the number of consecutive indices that a worker of an array-backed parallel terminal operation claims per
     * step from the shared cursor under {@link BaseStream.SplitStrategy#ITERATOR}.
     *
     * <p>Claiming one index per step costs one contended atomic update per element, which made the default strategy
     * 7 to 50 times slower than the sequential stream for cheap callbacks (deep review 2026-11-30). The chunk is
     * {@code 1/}{@value #ITERATOR_SPLIT_MIN_CLAIMS_PER_THREAD} of a thread's share, rounded down, and at most
     * {@value #ITERATOR_SPLIT_MAX_CHUNK_SIZE}: it stays {@code 1} while that share is below
     * {@code 2 * }{@value #ITERATOR_SPLIT_MIN_CLAIMS_PER_THREAD} elements, so a short range (where the elements are the
     * expensive part) is still balanced element by element. A worker that is slow on one element therefore holds
     * back fewer than 1% of a thread's share, while the cost of the claims disappears.</p>
     *
     * @param elementCount the number of elements of the range, {@code toIndex - fromIndex}
     * @param threadNum the number of worker threads; positive
     * @return the chunk size, between {@code 1} and {@value #ITERATOR_SPLIT_MAX_CHUNK_SIZE}
     */
    static int iteratorSplitChunkSize(final int elementCount, final int threadNum) {
        return Math.max(1, Math.min(ITERATOR_SPLIT_MAX_CHUNK_SIZE, elementCount / threadNum / ITERATOR_SPLIT_MIN_CLAIMS_PER_THREAD));
    }

    static boolean canBeSequential(final int maxThreadNum) {
        return maxThreadNum <= 1;
    }

    static boolean canBeSequential(final int maxThreadNum, final int fromIndex, final int toIndex) {
        return maxThreadNum <= 1 || toIndex - fromIndex <= 1;
    }

    // Inherited handler groups carry the same JDBC gates as their parent, without walking the entire pipeline
    // each time a stage is added. Ordinary pipelines allocate no gate or gate collection.
    private static JdbcRowClose[] jdbcRowsIn(final Collection<? extends Runnable> handlers) {
        if (handlers == null) {
            return null;
        }

        LinkedHashSet<JdbcRowClose> rows = null;
        for (final Runnable handler : handlers) {
            if (handler instanceof JdbcRowClose row) {
                if (rows == null) {
                    rows = new LinkedHashSet<>();
                }
                rows.add(row);
            } else if (handler instanceof CloseHandlerGroup group && group.jdbcRows != null) {
                if (rows == null) {
                    rows = new LinkedHashSet<>();
                }
                Collections.addAll(rows, group.jdbcRows);
            }
        }

        return rows == null ? null : rows.toArray(new JdbcRowClose[0]);
    }

    /** Orders JDBC cleanup and subsequent pipeline handlers after the outermost in-flight row. */
    static final class JdbcRowClose implements LocalRunnable {
        private final LocalRunnable release;
        private Thread owner;
        private int depth;
        // deep review 2026-11-30 (round 13, F1): the record (InternalUtil.newCloseWait) of the in-flight row while other
        // threads wait for it, in the record of waiting closers that streams share with Seq.
        private Object rowWait;
        private volatile boolean closed;
        private LinkedHashMap<Object, Runnable> deferred;

        JdbcRowClose(final Runnable release) {
            this.release = newCloseHandler(release);
        }

        boolean isClosed() {
            return closed;
        }

        synchronized void begin() {
            if (closed) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (depth++ == 0) {
                owner = Thread.currentThread();
            }
        }

        synchronized boolean deferIfOwner(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            if (owner != Thread.currentThread()) {
                return false;
            }
            closed = true;
            defer(stream);
            return true;
        }

        synchronized boolean awaitOrDefer(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            closed = true;
            if (depth > 0) {
                final Thread me = Thread.currentThread();
                if (owner == me || me.isInterrupted()) {
                    defer(stream);
                    return true;
                }
                if (rowWait == null) {
                    rowWait = InternalUtil.newCloseWait(owner, true);
                }
                if (!InternalUtil.registerCloseWait(me, rowWait)) {
                    defer(stream);
                    return true;
                }
                try {
                    while (depth > 0) {
                        wait();
                    }
                } catch (final InterruptedException e) {
                    me.interrupt();
                    if (depth > 0) {
                        defer(stream);
                        return true;
                    }
                } finally {
                    InternalUtil.unregisterCloseWait(me);
                }
            }
            return false;
        }

        private void defer(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            if (deferred == null) {
                deferred = new LinkedHashMap<>();
            }
            if (stream == null) {
                deferred.putIfAbsent(this, this);
            } else {
                deferred.putIfAbsent(stream, stream::close);
            }
        }

        void end(final Throwable primary) {
            final LinkedHashMap<Object, Runnable> pending;
            synchronized (this) {
                if (--depth != 0) {
                    return;
                }
                if (rowWait != null) {
                    InternalUtil.finishCloseWait(rowWait);
                    rowWait = null;
                }
                owner = null;
                pending = deferred;
                deferred = null;
                notifyAll();
            }

            if (pending != null) {
                try {
                    close(pending.values());
                } catch (final Throwable failure) {
                    if (primary == null) {
                        throw failure;
                    }
                    addSuppressedIfDistinct(primary, failure);
                }
            }
        }

        @Override
        public synchronized void run() {
            if (!awaitOrDefer(null)) {
                release.run();
            }
        }
    }

    /** A shared inherited-handler snapshot; its completed contents are released after closing. */
    private static final class CloseHandlerGroup implements LocalRunnable {
        private volatile Runnable[] handlers;

        private final JdbcRowClose[] jdbcRows;

        CloseHandlerGroup(final Collection<? extends Runnable> handlers) {
            this.handlers = handlers.toArray(new Runnable[0]);
            jdbcRows = jdbcRowsIn(Arrays.asList(this.handlers));
        }

        private CloseHandlerGroup(final LocalRunnable handler, final JdbcRowClose[] jdbcRows) {
            handlers = new Runnable[] { handler };
            this.jdbcRows = jdbcRows;
        }

        static LocalRunnable withJdbcRows(final LocalRunnable handler, final JdbcRowClose[] jdbcRows) {
            return jdbcRows == null ? handler : new CloseHandlerGroup(handler, jdbcRows);
        }

        @Override
        public void run() {
            close(java.util.List.of(this));
        }
    }

    /**
     * Iterative traversal frame, keeping failure suppression flat across inherited groups: the snapshot (and its group,
     * if any) that {@link #close(Collection)} resumes at {@code index} once the group it entered from there is done.
     */
    private static final class CloseHandlerFrame {
        private final CloseHandlerGroup group;
        private final Runnable[] handlers;
        private final int index;
        private final CloseHandlerFrame parent;

        CloseHandlerFrame(final CloseHandlerGroup group, final Runnable[] handlers, final int index, final CloseHandlerFrame parent) {
            this.group = group;
            this.handlers = handlers;
            this.index = index;
            this.parent = parent;
        }
    }

    /**
     * The memoized stream supplier of the {@code defer} factories. The user's supplier is invoked at most once, by a
     * traversal, and the outcome is remembered: not called yet, succeeded (the supplied stream, possibly {@code null}),
     * failed or closed. Traversal ({@link #get()}) gets the supplied stream or the failure, and {@code null} (no
     * elements) once this supplier is closed. The close handler ({@link #closeSupplied()}) closes the supplied stream
     * and never invokes the supplier, as in {@code Seq.defer}: closing before any traversal only records that this
     * supplier is closed, so a supplier that opens a resource opens nothing then and a failing supplier cannot make
     * {@code close()} fail. After a failed call the supplier is not invoked again either: retrying a failed supplier at
     * close time would repeat its side effects - for example read further from a caller's {@code Reader} - and attach
     * that retry's failure as a bogus suppressed exception.
     *
     * <p>This is the one behaviour of all {@code defer} factories: of {@code Stream.defer} and {@code EntryStream.defer}
     * since round 5 of the deep review 2026-11-30 (S-11/S-12), and of the seven primitive factories since round 6
     * (primitive defer). Until then the primitive factories used a second mode ({@code supplyAtClose}), in which the
     * close handler invoked a supplier that had never been called, so that the stream it supplied could be closed, and
     * a traversal that started after the close failed with {@code IllegalStateException}; that mode is gone.
     *
     * @param <S> the type of the supplied stream
     */
    @SuppressWarnings("rawtypes")
    static final class DeferredSupplier<S extends StreamBase> implements Supplier<S> {
        private static final int NOT_CALLED = 0;
        private static final int SUCCEEDED = 1;
        private static final int FAILED = 2;
        // The supplied stream was closed by closeSupplied() and released, or closeSupplied() came before any traversal
        // and nothing was ever supplied. A traversal that starts afterwards, through an iterator obtained before close(),
        // gets null: no elements, as in Seq.defer (deep review 2026-11-30: round 5, S-11/S-12, for Stream.defer; round 6,
        // primitive defer, for the primitive factories, where it had failed with IllegalStateException since the review
        // of 2026-11-27).
        private static final int CLOSED = 3;

        private final Object lock = new Object();
        private Supplier<? extends S> supplier;
        private volatile StreamBase<?, ?, ?, ?, ?, ?, ?, ?> deferredStream;
        private volatile int state = NOT_CALLED;
        // The stream the supplier returned. Also kept when that call is failed for re-entering this supplier (a supplier
        // that catches the recursion failure still returns a stream), so that closing still closes what was opened -
        // unless that call closes it itself (closedWhileRunning), which leaves nothing for a later close.
        // Volatile, and published before / cleared after the state change, so the lock-free read in supply() never takes
        // a cleared reference for a supplier that returned null (review 2026-11-27).
        private volatile S supplied;
        private Throwable failure;
        private boolean running;
        private IllegalStateException recursiveFailure;
        // Set when the close handler re-enters the running call: the deferred stream is being closed while its supplier
        // runs, and its close handler runs only once, so a stream the supplier still returns must be closed right away.
        private boolean closedWhileRunning;

        DeferredSupplier(final Supplier<? extends S> supplier) {
            this.supplier = supplier;
        }

        void setDeferredStream(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> deferredStream) {
            this.deferredStream = deferredStream;
        }

        /**
         * Returns the supplied stream, invoking the supplier on the first call; a failure of that call is rethrown on
         * every call. A call that comes after {@link #closeSupplied()} closed the supplied stream, or marked a supplier
         * closed that had never been called, returns {@code null} and does not invoke the supplier.
         *
         * @return the supplied stream, possibly {@code null}
         */
        @Override
        public S get() {
            return supply(true);
        }

        /**
         * Closes the supplied stream, joining an ongoing close when necessary. The supplier is never invoked here: if it
         * has never been called, there is nothing to close and this supplier is just marked closed, and after a failed
         * call it is not invoked again. A
         * failed call leaves a stream to close only when it failed for re-entering this supplier although the supplier
         * still returned a stream: that stream is closed here, or immediately by the failing call when this handler is
         * already running or was re-entered while the supplier was running (in both cases no later close will run). In
         * those immediate-close cases the stream is closed after the failure is recorded and outside the lock, as
         * {@code ObjIteratorEx.defer} closes a rejected iterator: a failure of that close is suppressed on the recursion
         * failure, except that {@link ThreadDeath} and {@link VirtualMachineError} propagate with the recursion failure
         * suppressed on them.
         */
        void closeSupplied() {
            @SuppressWarnings("resource") // closed below
            final StreamBase s = supply(false);

            try {
                if (s != null) {
                    s.close();
                }
            } finally {
                synchronized (lock) {
                    if (state == SUCCEEDED) {
                        state = CLOSED; // before clearing supplied, see supply()
                    }

                    supplied = null;
                }
            }
        }

        @SuppressWarnings("removal") // ThreadDeath: a fatal error, as VirtualMachineError
        private S supply(final boolean rethrowFailure) {
            if (state == SUCCEEDED) {
                final S s = supplied;

                // A null s is a supplier's null result only while the state is still SUCCEEDED: a concurrent closeSupplied()
                // sets CLOSED before it clears supplied, so a cleared reference is seen with CLOSED and handled below.
                if (s != null || state == SUCCEEDED) {
                    return s;
                }
            }

            StreamBase rejected = null;
            IllegalStateException rejection = null;

            synchronized (lock) {
                if (state == SUCCEEDED) {
                    return supplied;
                } else if (state == CLOSED) {
                    // deep review 2026-11-30 (round 5, S-12; round 6, primitive defer): a traversal that starts after
                    // close() - through an iterator obtained before it - reports no elements, as Seq.defer, instead of
                    // failing with IllegalStateException("This stream is already terminated.").
                    return null;
                } else if (state == FAILED) {
                    if (rethrowFailure) {
                        throw DeferredSupplier.<RuntimeException> rethrow(failure);
                    }

                    return supplied; // null unless that call was failed for re-entering this supplier
                }

                // Same recursion guard as Fn.memoize: re-entering from the running supplier (the monitor is reentrant)
                // fails, and so does the running call even if the supplier catches that failure.
                if (running) {
                    if (!rethrowFailure) {
                        closedWhileRunning = true;
                    }

                    if (recursiveFailure == null) {
                        recursiveFailure = new IllegalStateException("Recursive initialization of deferred value");
                    }

                    throw recursiveFailure;
                }

                if (!rethrowFailure) {
                    // deep review 2026-11-30 (round 5, S-11; round 6, primitive defer): closed before any traversal.
                    // Nothing was supplied, so there is nothing to close: the supplier is not called just to close what
                    // it would open (and a failing supplier cannot fail close() any more), as Seq.defer and
                    // ObjIteratorEx.defer.closeResource() do. CLOSED also keeps a traversal that starts later from
                    // calling it: see the CLOSED branch above.
                    state = CLOSED;
                    supplier = null; // the outcome is final: release what the supplier captured
                    deferredStream = null;

                    return null;
                }

                // Only a traversal (rethrowFailure) gets here: the close handler never invokes the supplier.
                running = true;

                try {
                    final S result = supplier.get();
                    if (result != null && result == deferredStream) {
                        throw new IllegalStateException("Stream supplier returned the deferred stream itself");
                    }

                    final StreamBase returned = result;

                    if (recursiveFailure == null) {
                        supplied = result;
                        state = SUCCEEDED;
                        return result;
                    } else if (!closedWhileRunning || returned == null || returned == deferredStream) {
                        supplied = result; // a later closeSupplied() closes it
                        throw recursiveFailure;
                    }

                    // The deferred stream was closed during this call (for example by the supplier, or by a terminal
                    // operation it ran on the deferred stream), so no later close reaches the stream it returned: this
                    // call closes it below, after recording the failure and leaving the lock.
                    failure = recursiveFailure;
                    state = FAILED;
                    rejected = returned;
                    rejection = recursiveFailure;
                } catch (final Throwable e) { // NOSONAR: the outcome is final whatever the supplier threw.
                    // First failure wins, as in ObjIteratorEx.defer (review 2026-11-27): a recursion failure the supplier
                    // caught before failing otherwise stays the cached failure, with the later one suppressed on it - except
                    // that a fatal error (VirtualMachineError, ThreadDeath) is never buried as suppressed.
                    final IllegalStateException recursion = recursiveFailure;

                    if (recursion != null && e != recursion && !(e instanceof VirtualMachineError || e instanceof ThreadDeath)) {
                        addSuppressedIfDistinct(recursion, e);
                        failure = recursion;
                        state = FAILED;
                        throw recursion;
                    }

                    if (recursion != null && e != recursion) {
                        try {
                            e.addSuppressed(recursion); // a fatal error: the recursion failure is kept as context
                        } catch (final Throwable ignored) { //NOSONAR
                            // Recording context must not replace the fatal error, even if it runs out of memory.
                        }
                    }

                    failure = e;
                    state = FAILED;
                    throw e;
                } finally {
                    running = false;
                    recursiveFailure = null;
                    closedWhileRunning = false;
                    supplier = null; // the outcome is final: release what the supplier captured
                    deferredStream = null;
                }
            }

            // Outside the lock: a close handler of the rejected stream may wait for another thread that uses this supplier.
            closeRejected(rejected, rejection);

            throw rejection;
        }

        /**
         * Closes a stream that the supplier returned although its call failed with {@code rejection}, the way
         * {@code ObjIteratorEx.defer} closes a rejected iterator: a failure of the close is suppressed on
         * {@code rejection}, except that {@link ThreadDeath} and {@link VirtualMachineError} propagate with
         * {@code rejection} suppressed on them.
         *
         * @param rejected the stream to close
         * @param rejection the failure of the call that returned it
         */
        @SuppressWarnings("removal")
        private static void closeRejected(final StreamBase rejected, final IllegalStateException rejection) {
            try {
                rejected.close();
            } catch (final ThreadDeath | VirtualMachineError closeFailure) {
                // The rejection exists before this close runs, so this fatal error is never the rejection itself.
                try {
                    closeFailure.addSuppressed(rejection);
                } catch (final Throwable ignored) { //NOSONAR
                    // Recording context must not replace the fatal error, even if it runs out of memory.
                }

                throw closeFailure;
            } catch (final Throwable closeFailure) { // NOSONAR: reported with the rejection
                if (closeFailure != rejection) {
                    rejection.addSuppressed(closeFailure);
                }
            }
        }

        @SuppressWarnings("unchecked")
        private static <E extends Throwable> E rethrow(final Throwable e) throws E {
            throw (E) e;
        }
    }

    /**
     * A {@link Runnable} marker used for stream close handlers. Handlers created through
     * {@link #wrap(Runnable)} and {@link #wrap(AutoCloseable)} run at most once, no matter how many
     * times the enclosing stream (or a stream derived from it) is closed, so the same handler can be
     * shared safely by several stages of a pipeline.
     *
     * <p>Implementing this interface also marks a handler as already wrapped, which lets
     * {@link #wrap(Runnable)} return it unchanged instead of adding another layer.
     */
    @Internal
    interface LocalRunnable extends Runnable {

        /**
         * Wraps a close handler into a one-time executable {@code LocalRunnable}.
         * Returns the same instance if it is already a {@code LocalRunnable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Runnable closeHandler = () -> cleanup();
         * LocalRunnable local = LocalRunnable.wrap(closeHandler);
         * local.run();
         * }</pre>
         *
         * @param closeHandler the close handler to wrap
         * @return a one-time runnable wrapper for the close handler
         * @throws IllegalArgumentException if {@code closeHandler} is {@code null}.
         */
        static LocalRunnable wrap(final Runnable closeHandler) throws IllegalArgumentException {
            N.checkArgNotNull(closeHandler, cs.closeHandler);

            if (closeHandler instanceof LocalRunnable) {
                return (LocalRunnable) closeHandler;
            }

            return new RunOnceHandler(closeHandler);
        }

        /**
         * Wraps an {@code AutoCloseable} into a one-time executable {@code LocalRunnable}.
         * The returned runnable closes the given resource at most once.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * AutoCloseable closeable = resource;
         * LocalRunnable local = LocalRunnable.wrap(closeable);
         * local.run();
         * }</pre>
         *
         * @param closeable the closeable resource to wrap, may be {@code null}
         * @return a one-time runnable wrapper that closes the given resource
         */
        static LocalRunnable wrap(final AutoCloseable closeable) {
            if (closeable == null) {
                return EMPTY_CLOSE_HANDLER;
            }

            // Created outside the anonymous class so javac does not also capture closeable in a synthetic field.
            final AtomicReference<AutoCloseable> ref = new AtomicReference<>(closeable);

            return new LocalRunnable() {
                @Override
                public void run() {
                    final AutoCloseable c = ref.getAndSet(null);

                    if (c != null) {
                        IOUtil.close(c);
                    }
                }
            };
        }
    }

    /**
     * The run-once handler created by {@link LocalRunnable#wrap(Runnable)}. The first {@code run()} atomically claims
     * the wrapped handler, releases the reference to it (and to everything it captured) and runs it; every later call,
     * from any thread, does nothing.
     */
    // deep review 2026-11-30 G18: one object with a volatile field instead of an AtomicReference plus an anonymous
    // wrapper. Every derived stage registers such a handler for its parent, so this saves 16 bytes per pipeline stage.
    private static final class RunOnceHandler implements LocalRunnable {
        private static final VarHandle HANDLER;

        static {
            try {
                HANDLER = MethodHandles.lookup().findVarHandle(RunOnceHandler.class, "handler", Runnable.class);
            } catch (final ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        @SuppressWarnings("unused") // read and cleared through HANDLER
        private volatile Runnable handler;

        RunOnceHandler(final Runnable handler) {
            this.handler = handler;
        }

        @Override
        public void run() {
            final Runnable r = (Runnable) HANDLER.getAndSet(this, null);

            if (r != null) {
                r.run();
            }
        }
    }

    /**
     * The run-once handler a derived stage registers to close the stage it was derived from: what
     * {@link LocalRunnable#wrap(Runnable)} makes of {@code parent::close}, without the method-reference object.
     * The first {@code run()} atomically claims the parent, releases the reference to it and closes it; every later
     * call, from any thread, does nothing.
     */
    // deep review 2026-11-30 G18: saves another 16 bytes per pipeline stage (see RunOnceHandler).
    private static final class ParentCloseHandler implements LocalRunnable {
        private static final VarHandle PARENT;

        static {
            try {
                PARENT = MethodHandles.lookup().findVarHandle(ParentCloseHandler.class, "parent", StreamBase.class);
            } catch (final ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        @SuppressWarnings("unused") // read and cleared through PARENT
        private volatile StreamBase<?, ?, ?, ?, ?, ?, ?, ?> parent;

        ParentCloseHandler(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> parent) {
            this.parent = parent;
        }

        @SuppressWarnings("resource") // closed right below; a false positive, as in SequentialMappedStreamHolder.release()
        @Override
        public void run() {
            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> s = (StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) PARENT.getAndSet(this, null);

            if (s != null) {
                s.close();
            }
        }
    }

    /**
     * An {@link ArrayDeque} subclass used to hold a stream's close handlers. It adds no behavior;
     * the distinct type merely lets the stream implementation recognize a deque it created itself
     * (and may therefore reuse or mutate) from one supplied by a caller.
     *
     * @param <T> the type of elements held in this deque
     */
    @Internal
    static final class LocalArrayDeque<T> extends ArrayDeque<T> {

        @Serial
        private static final long serialVersionUID = -97425473105100734L;

        /**
         * Constructs an empty array deque with an initial capacity sufficient to hold 16 elements.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LocalArrayDeque<String> deque = new LocalArrayDeque<>();
         * deque.add("first");
         * deque.add("second");
         * }</pre>
         *
         */
        public LocalArrayDeque() {
        }

        /**
         * Constructs an empty array deque with an initial capacity sufficient to hold the specified number of elements.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * LocalArrayDeque<Integer> deque = new LocalArrayDeque<>(100);
         * // Deque is pre-sized to efficiently hold up to 100 elements
         * }</pre>
         *
         * @param initialCapacity the initial capacity of the deque
         */
        public LocalArrayDeque(final int initialCapacity) {
            super(initialCapacity);
        }

        /**
         * Constructs a deque containing the elements of the specified collection, in the order they are returned by the collection's iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> list = Arrays.asList("a", "b", "c");
         * LocalArrayDeque<String> deque = new LocalArrayDeque<>(list);
         * // Deque now contains: "a", "b", "c"
         * }</pre>
         *
         * @param c the collection whose elements are to be placed into the deque
         * @throws NullPointerException if the specified collection is null
         */
        public LocalArrayDeque(final Collection<? extends T> c) throws NullPointerException {
            super(c);
        }

        static <T> LocalArrayDeque<T> of(final T element) {
            final LocalArrayDeque<T> deque = new LocalArrayDeque<>(1);
            deque.add(element);
            return deque;
        }
    }

    /**
     * Returns a copy of a sequential {@code mapMulti} fan-out buffer with room for at least one more value: 10 slots
     * first, then 1.75 times the current length, as the primitive lists grow.
     *
     * @param buffer the full buffer
     * @return the grown buffer
     * @throws OutOfMemoryError if the buffer already has the maximum array length
     */
    static int[] growMapMultiBuffer(final int[] buffer) {
        return Arrays.copyOf(buffer, mapMultiBufferCapacity(buffer.length));
    }

    /**
     * Returns a copy of a sequential {@code mapMulti} fan-out buffer with room for at least one more value.
     *
     * @param buffer the full buffer
     * @return the grown buffer
     * @throws OutOfMemoryError if the buffer already has the maximum array length
     * @see #growMapMultiBuffer(int[])
     */
    static long[] growMapMultiBuffer(final long[] buffer) {
        return Arrays.copyOf(buffer, mapMultiBufferCapacity(buffer.length));
    }

    /**
     * Returns a copy of a sequential {@code mapMulti} fan-out buffer with room for at least one more value.
     *
     * @param buffer the full buffer
     * @return the grown buffer
     * @throws OutOfMemoryError if the buffer already has the maximum array length
     * @see #growMapMultiBuffer(int[])
     */
    static double[] growMapMultiBuffer(final double[] buffer) {
        return Arrays.copyOf(buffer, mapMultiBufferCapacity(buffer.length));
    }

    private static int mapMultiBufferCapacity(final int length) {
        if (length >= MAX_MAP_MULTI_BUFFER_SIZE) {
            throw new OutOfMemoryError("Required capacity is too large: " + length + " values were already emitted for one element");
        }

        return length == 0 ? 10 : (int) Math.min(MAX_MAP_MULTI_BUFFER_SIZE, Math.max(length + 1L, (long) (length * 1.75)));
    }

    // Boxing-free primitive open-addressing distinct sets shared by Array/Iterator Int/Float/Long/Double streams,
    // with a bounded probe fallback to HashSet on adversarial hash collisions.
    static final class IntDistinctSet {
        private static final int MAX_TABLE_CAPACITY = 1 << 29;
        private static final int MAX_PROBES = 64;

        private boolean hasZero;
        private int[] table;
        private int size;
        private int threshold;
        private Set<Integer> fallback;

        IntDistinctSet(final int expectedSize) {
            final int cap = tableSizeFor(expectedSize);
            table = new int[cap];
            threshold = (cap >> 1) + (cap >> 2);
        }

        private static int tableSizeFor(final int expectedSize) {
            // Review 2026-11-28: no lower clamp (as the Abstract*Stream count maps), so up to 12 expected keys get the
            // 16-slot table (a clamp of 16 always grew it to 32, since 16 slots hold at most 12 before the 3/4 threshold).
            final int clamped = Math.min(expectedSize, 256);
            int cap = 16;

            while (cap < MAX_TABLE_CAPACITY && (cap >> 1) + (cap >> 2) < clamped) {
                cap <<= 1;
            }

            return cap;
        }

        private static int mix(int x) {
            x ^= x >>> 16;
            x *= 0x7feb352d;
            x ^= x >>> 15;
            x *= 0x846ca68b;
            return x ^ (x >>> 16);
        }

        boolean add(final int value) {
            if (value == 0) {
                if (hasZero) {
                    return false;
                }

                hasZero = true;
                return true;
            }

            if (fallback != null) {
                return fallback.add(value);
            }

            final int[] t = table;
            final int mask = t.length - 1;
            int slot = mix(value) & mask;
            int probes = 0;

            while (true) {
                final int existing = t[slot];

                if (existing == 0) {
                    t[slot] = value;

                    if (++size >= threshold) {
                        grow();
                    }

                    return true;
                }

                if (existing == value) {
                    return false;
                }

                if (++probes >= MAX_PROBES) {
                    // A 64-slot run is statistically expected on ordinary data once a linear-probing table at load
                    // 0.5..0.75 holds a few thousand values (cluster length grows with log n), so grow first. Only a
                    // long run in a sparse table (load < 1/4) indicates adversarial collisions -> HashSet fallback.
                    if (size >= (t.length >> 2) && t.length < MAX_TABLE_CAPACITY) {
                        grow();
                        return add(value);
                    }

                    migrateToFallback();
                    return fallback.add(value);
                }

                slot = (slot + 1) & mask;
            }
        }

        private void grow() {
            final int[] old = table;

            if (old.length >= MAX_TABLE_CAPACITY) {
                migrateToFallback();
                return;
            }

            final int newCap = old.length << 1;
            final int[] next = new int[newCap];
            final int mask = newCap - 1;

            for (final int v : old) {
                if (v != 0) {
                    int slot = mix(v) & mask;

                    while (next[slot] != 0) {
                        slot = (slot + 1) & mask;
                    }

                    next[slot] = v;
                }
            }

            table = next;
            threshold = (newCap >> 1) + (newCap >> 2);
        }

        private void migrateToFallback() {
            final Set<Integer> set = N.newHashSet(size + 16);

            for (final int v : table) {
                if (v != 0) {
                    set.add(v);
                }
            }

            table = null;
            fallback = set;
        }
    }

    static final class LongDistinctSet {
        private static final int MAX_TABLE_CAPACITY = 1 << 29;
        private static final int MAX_PROBES = 64;

        private boolean hasZero;
        private long[] table;
        private int size;
        private int threshold;
        private Set<Long> fallback;

        LongDistinctSet(final int expectedSize) {
            final int cap = tableSizeFor(expectedSize);
            table = new long[cap];
            threshold = (cap >> 1) + (cap >> 2);
        }

        private static int tableSizeFor(final int expectedSize) {
            // Review 2026-11-28: no lower clamp (as the Abstract*Stream count maps), so up to 12 expected keys get the
            // 16-slot table (a clamp of 16 always grew it to 32, since 16 slots hold at most 12 before the 3/4 threshold).
            final int clamped = Math.min(expectedSize, 256);
            int cap = 16;

            while (cap < MAX_TABLE_CAPACITY && (cap >> 1) + (cap >> 2) < clamped) {
                cap <<= 1;
            }

            return cap;
        }

        private static int mix(long x) {
            x ^= x >>> 33;
            x *= 0xff51afd7ed558ccdL;
            x ^= x >>> 33;
            x *= 0xc4ceb9fe1a85ec53L;
            return (int) (x ^ (x >>> 33));
        }

        boolean add(final long value) {
            if (value == 0L) {
                if (hasZero) {
                    return false;
                }

                hasZero = true;
                return true;
            }

            if (fallback != null) {
                return fallback.add(value);
            }

            final long[] t = table;
            final int mask = t.length - 1;
            int slot = mix(value) & mask;
            int probes = 0;

            while (true) {
                final long existing = t[slot];

                if (existing == 0L) {
                    t[slot] = value;

                    if (++size >= threshold) {
                        grow();
                    }

                    return true;
                }

                if (existing == value) {
                    return false;
                }

                if (++probes >= MAX_PROBES) {
                    // A 64-slot run is statistically expected on ordinary data once a linear-probing table at load
                    // 0.5..0.75 holds a few thousand values (cluster length grows with log n), so grow first. Only a
                    // long run in a sparse table (load < 1/4) indicates adversarial collisions -> HashSet fallback.
                    if (size >= (t.length >> 2) && t.length < MAX_TABLE_CAPACITY) {
                        grow();
                        return add(value);
                    }

                    migrateToFallback();
                    return fallback.add(value);
                }

                slot = (slot + 1) & mask;
            }
        }

        private void grow() {
            final long[] old = table;

            if (old.length >= MAX_TABLE_CAPACITY) {
                migrateToFallback();
                return;
            }

            final int newCap = old.length << 1;
            final long[] next = new long[newCap];
            final int mask = newCap - 1;

            for (final long v : old) {
                if (v != 0L) {
                    int slot = mix(v) & mask;

                    while (next[slot] != 0L) {
                        slot = (slot + 1) & mask;
                    }

                    next[slot] = v;
                }
            }

            table = next;
            threshold = (newCap >> 1) + (newCap >> 2);
        }

        private void migrateToFallback() {
            final Set<Long> set = N.newHashSet(size + 16);

            for (final long v : table) {
                if (v != 0L) {
                    set.add(v);
                }
            }

            table = null;
            fallback = set;
        }
    }
}
