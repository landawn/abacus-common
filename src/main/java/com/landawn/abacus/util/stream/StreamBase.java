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

import java.io.IOException;
import java.io.Serial;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Array;
import java.math.BigInteger;
import java.nio.Buffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.LazyEvaluation;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedIOException;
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
import com.landawn.abacus.util.InternalUtil.CloseFailures;
import com.landawn.abacus.util.InternalUtil.ConcatSources;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.IntBiConsumer;
import com.landawn.abacus.util.function.TriFunction;

/**
 * Shared implementation of {@link BaseStream} for object, entry, and primitive streams.
 * Tracks execution mode, sort order, and close handlers across pipeline stages.
 *
 * <p>Terminal operations close the pipeline on success or failure. For manual traversal
 * with {@link #iterator()}, the caller closes the stream. Use each stream in one pipeline
 * and keep its source unchanged during construction and traversal.</p>
 *
 * <p>Parallel operations use a shared thread pool by default. The implementation can
 * create temporary executors when the shared pool is heavily used.</p>
 *
 * @param <T> the element type
 * @param <A> the array type returned by {@link #toArray()}
 * @param <P> the predicate type for filtering elements
 * @param <C> the consumer type for processing elements
 * @param <OT> the optional type returned by {@link #first()} and {@link #last()}
 * @param <IT> the element type produced by {@link #indexed()}
 * @param <ITER> the iterator type returned by {@link #iterator()}
 * @param <S> the stream type returned by operations that preserve the element type
 * @see BaseStream
 */
@SuppressWarnings("java:S6539")
@LazyEvaluation
abstract class StreamBase<T, A, P, C, OT, IT, ITER extends Iterator<T>, S extends BaseStream<T, A, P, C, OT, IT, ITER, S>>
        implements BaseStream<T, A, P, C, OT, IT, ITER, S> {
    // Initializing a logging backend can dominate the cost of a first, purely sequential stream.
    // LoggerFactory caches by name, so concurrent first callers need no additional lock here.
    private static volatile Logger activeLogger;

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

    // Bound worker storage and submissions even when a caller passes Integer.MAX_VALUE
    // as an open-ended limit. Buffered stages may defer these costs until first traversal.
    static final int MAX_CUSTOM_THREAD_NUM_PER_OPERATION = 32 * 1024;

    static final int DEFAULT_MAX_THREAD_NUM = Math.min(MAX_THREAD_NUM_PER_OPERATION, IOUtil.CPU_CORES);
    static final int DEFAULT_READING_THREAD_NUM = Math.min(MAX_THREAD_NUM_PER_OPERATION, IOUtil.CPU_CORES);

    static final int RESERVED_POOL_SIZE = CORE_THREAD_POOL_SIZE / 16; // To reduce the chance of deadlock.

    /** Keep-alive for a temporary fallback pool. Inert while core == max; it only bounds excess threads. */
    static final long TEMP_EXECUTOR_KEEP_ALIVE_SECONDS = 180L;

    static final SplitStrategy DEFAULT_SPLIT_STRATEGY = SplitStrategy.ITERATOR;

    private static final AtomicInteger ACTIVE_THREAD_NUM = new AtomicInteger();

    private static final ThreadPoolExecutor DEFAULT_THREAD_POOL_EXECUTOR;

    static final AsyncExecutor DEFAULT_ASYNC_EXECUTOR;

    // The shared pool, with each task counted in ACTIVE_THREAD_NUM: see executor().
    private static final Executor COUNTED_DEFAULT_EXECUTOR = StreamBase::executeCounted;

    static {
        // Nested pipelines can exhaust the fixed pool while waiting for downstream workers.
        // checkAsyncExecutor and execute fall back to a temporary pool in that case. Callers
        // supplying their own executor must size it for all concurrently active stages.
        // Workers are reused across unrelated requests. The shutdown hook can outlive even an
        // idle pool, so neither kind of thread should inherit the creating caller's local state.
        final Thread.Builder.OfPlatform threads = Thread.ofPlatform().inheritInheritableThreadLocals(false).priority(Thread.NORM_PRIORITY);
        final ThreadPoolExecutor threadPoolExecutor = new ThreadPoolExecutor(//
                CORE_THREAD_POOL_SIZE, // coreThreadPoolSize
                CORE_THREAD_POOL_SIZE, // maxThreadPoolSize
                180L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), threads.daemon(true).name("abacus-stream-", 1).factory());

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
            Runtime.getRuntime().addShutdownHook(threads.daemon(false).name("abacus-stream-shutdown-hook").unstarted(() -> {
                // A program that never logged through streams should not start a logging backend during shutdown.
                final Logger logger = activeLogger;
                if (logger != null) {
                    logger.info("Starting Stream shutdown");
                }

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
                    if (logger != null) {
                        logger.warn("Not all Stream tasks completed successfully before shutdown");
                    }
                } finally {
                    if (logger != null) {
                        logger.info("Stream shutdown completed");
                    }
                }
            }));
        } catch (final IllegalStateException | SecurityException e) {
            // Worker threads are already daemons; allow StreamBase to initialize cleanly if loaded during JVM shutdown.
            logger().warn("Failed to register Stream shutdown hook", e);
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
    private boolean iteratorShared;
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

        return BaseStream.super.delay(duration);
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

    @Override
    public Multiset<T> toMultiset(final Supplier<? extends Multiset<T>> supplier) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        // The supplier can choose an access-ordered map. Preserve every insertion, including repeated keys.
        return toCollection(supplier);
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
     * caller-supplied executors use the higher limit {@link #MAX_CUSTOM_THREAD_NUM_PER_OPERATION}.
     *
     * @param maxThreadNum the requested number of threads; must not be negative
     * @param asyncExecutor the executor that will run the tasks; {@code null} means the default one
     * @return the number of threads to actually use
     */
    static int checkMaxThreadNum(final int maxThreadNum, final AsyncExecutor asyncExecutor) {
        if (maxThreadNum == 0) {
            return DEFAULT_MAX_THREAD_NUM;
        }

        final int limit = asyncExecutor == null || asyncExecutor == DEFAULT_ASYNC_EXECUTOR ? MAX_THREAD_NUM_PER_OPERATION : MAX_CUSTOM_THREAD_NUM_PER_OPERATION;
        return Math.min(maxThreadNum, limit);
    }

    // A known size allows advance to replace reads without bypassing callbacks. Require an
    // atomic seek as well, since top can be retried after an upstream failure. A
    // saturated cycle can span billions of Long.MAX_VALUE prefixes.
    static long skipToTail(final IteratorEx<?> input, final int retained) {
        long available = ObjIteratorEx.wrappedSize(input);
        if (available < 0 || !ObjIteratorEx.supportsFailureAtomicAdvance(input)) {
            return -1;
        }

        while (available > retained) {
            if (available == Long.MAX_VALUE) {
                final AbstractStream.WidePosition position = primitiveWidePosition(input);
                final BigInteger exact = position == null ? null : position.wideSize();
                if (exact != null) {
                    position.advanceWide(exact.subtract(BigInteger.valueOf(retained)));
                    return retained;
                }
            }
            input.advance(available - retained);
            if (available < Long.MAX_VALUE) {
                return retained;
            }
            available = ObjIteratorEx.wrappedSize(input);
        }

        return available;
    }

    // A rotation can still put all winners in the first n positions. Check
    // the compressed rank order, so omissions in an earlier stage do not matter.
    static boolean selectTopPrefix(final IteratorEx<?> input, final int n) {
        if (n == 1 && input instanceof RankSelection selection) {
            selection.retainLargest(1);
            return false;
        }
        if (input instanceof PrimitiveSeries<?> series) {
            return series.descending();
        }
        if (input instanceof PrimitiveOrder typed) {
            final SeriesOrder<?> order = typed.order();
            if (order.loadedRemainingForCount() >= n) {
                final boolean descending = order.values.descending();
                final long peak = order.rankOffset(descending ? 0 : order.remainingBits() - 1);
                return descending != order.reverse ? peak == 0 : peak == n - 1L;
            }
        }
        return false;
    }

    /**
     * Computes the heap order of the largest values from a range of distinct elements.
     * A rotation can divide the input into two ordered runs. Missing values change the mapping
     * from ranks to elements but preserve the order of the remaining ranks.
     *
     * <p>Only the winners need to be materialized. Their positions match the array layout of
     * the ordinary minimum heap, including the order visible to a downstream operation.
     * Lengths use unsigned arithmetic so the full domain of {@code long} fits with zero
     * representing 2<sup>64</sup> elements.
     */
    private static final class TopRanks {
        private final int[] heap;
        private final BooleanSupplier cancelled;

        TopRanks(final int n, final BooleanSupplier cancelled) {
            heap = new int[n];
            this.cancelled = cancelled;
        }

        private boolean stopped(final int scanned) {
            return (scanned & SCAN_CLOSED_CHECK_MASK) == 0 && cancelled.getAsBoolean();
        }

        int[] select(final long length, final long peak, final boolean descendingOrder) {
            final boolean complete = descendingOrder ? descending(length, peak) : ascending(length, peak + 1);
            return complete ? heap : null;
        }

        // Only the first n entries of each descending run can ever enter the heap.
        private boolean descending(final long length, final long peak) {
            final int n = heap.length;
            final int first = Long.compareUnsigned(peak, n) < 0 ? (int) peak : n;
            final int second = peak != 0 && Long.compareUnsigned(length - peak, n) < 0 ? (int) (length - peak) : n;

            int size = 0;
            while (size < first) {
                if (stopped(size)) {
                    return false;
                }
                // Negative ranks identify losing values from before the wrap.
                insert(size, n - second - size - 1, 0);
                size++;
            }
            for (int i = 0; i < second; i++) {
                if (stopped(i)) {
                    return false;
                }
                if (size == n) {
                    removeMinimum(0, 0);
                    size--;
                }
                insert(size++, n - 1 - i, 0);
            }
            return true;
        }

        private boolean ascending(final long length, final long leading) {
            final int n = heap.length;
            // If the leading run already supplies n winners, the low suffix
            // cannot enter the heap. Zero denotes a complete unsigned domain.
            final int high = leading != 0 && Long.compareUnsigned(leading, n) < 0 ? (int) leading : 0;
            final int active = n - high;
            long updates = (high == 0 ? leading : length) - n;

            for (int i = 0; i < high; i++) {
                if (stopped(i)) {
                    return false;
                }
                heap[i] = active + i;
            }

            int newest = 0;
            for (int i = 0; i < active; i++) {
                if (stopped(i)) {
                    return false;
                }
                newest = insert(high + i, i, active);
            }

            // Early high values never leave. Each new low value sifts up the
            // path from the last slot past those highs. Until this path holds
            // every active node or reaches the last slot, a removal off the path
            // extends it. All active values turn over in at most 'active' updates.
            int first = 0;
            while (updates != 0 && newest != n - 1 && Integer.SIZE - Integer.numberOfLeadingZeros(newest + 1) < active) {
                if (stopped(first)) {
                    return false;
                }
                removeMinimum(active, first);
                newest = insert(n - 1, first, active);
                if (++first == active) {
                    first = 0;
                }
                updates--;
            }

            // During those removals the active ranks form a circular queue.
            if (first != 0) {
                for (int i = 0; i < n; i++) {
                    if (stopped(i)) {
                        return false;
                    }
                    if (heap[i] < active) {
                        final int rank = heap[i] - first;
                        heap[i] = rank < 0 ? rank + active : rank;
                    }
                }
            }

            // On a single path the normalized layout is fixed. Otherwise the
            // newest value occupies the last slot, outside the tree being sifted.
            if (updates == 0 || newest != n - 1 || active <= 3) {
                return true;
            }
            final int[] nodes = new int[active - 1];
            for (int i = 0; i < n; i++) {
                if (stopped(i)) {
                    return false;
                }
                if (heap[i] < nodes.length) {
                    nodes[heap[i]] = i;
                }
            }
            return promote(nodes, new int[nodes.length], 0, nodes.length, updates);
        }

        /**
         * Applies many ascending replacements at once. Each poll promotes the smaller child
         * and inserts the previous newest value into that child's subtree. In rank order the
         * sequence of left and right subtree memberships therefore rotates left by one.
         * Counting the turns assigned to each subtree lets the two smaller trees advance independently.
         *
         * @param nodes heap positions in rank order within the current subtree
         * @param scratch temporary storage that becomes the input for the next level
         * @param root first index of this subtree in {@code nodes}
         * @param end exclusive end of this subtree in {@code nodes}
         * @param updates unsigned number of replacements
         * @return whether the replacements completed without cancellation
         */
        private boolean promote(final int[] nodes, final int[] scratch, final int root, final int end, final long updates) {
            final int start = root + 1;
            final int width = end - start;
            if (width < 2 || updates == 0) {
                return true;
            }
            final int rootZeros = Integer.numberOfLeadingZeros(nodes[root] + 1);
            final int shift = (int) Long.remainderUnsigned(updates, width);
            int leftSize = 0;
            int leftExtra = 0;
            for (int i = start; i < end; i++) {
                if (stopped(i)) {
                    return false;
                }
                if (leftBranch(nodes[i], rootZeros)) {
                    leftSize++;
                    if (i < start + shift) {
                        leftExtra++;
                    }
                }
            }

            // Partition target ranks by the rotated membership sequence, and
            // the original node order by the unrotated one. Reuse both arrays.
            final int split = start + leftSize;
            int left = start;
            int right = split;
            int rotated = start + shift;
            for (int i = start; i < end; i++) {
                if (stopped(i)) {
                    return false;
                }
                scratch[leftBranch(nodes[rotated], rootZeros) ? left++ : right++] = heap[nodes[i]];
                if (++rotated == end) {
                    rotated = start;
                }
            }
            left = start;
            right = split;
            for (int i = start; i < end; i++) {
                if (stopped(i)) {
                    return false;
                }
                final int node = nodes[i];
                final int target = leftBranch(node, rootZeros) ? left++ : right++;
                heap[node] = scratch[target];
                scratch[target] = node;
            }
            final long turns = Long.divideUnsigned(updates, width) * leftSize + leftExtra;
            return promote(scratch, nodes, start, split, turns) && promote(scratch, nodes, split, end, updates - turns);
        }

        // In a one-based heap index each bit after the leading one selects a branch.
        private static boolean leftBranch(final int node, final int rootZeros) {
            final int bit = rootZeros - Integer.numberOfLeadingZeros(node + 1) - 1;
            return (((node + 1) >>> bit) & 1) == 0;
        }

        private int insert(int slot, final int value, final int active) {
            // In an ascending run the arriving value is above every active
            // rank but below the locked winners, even when its label wraps.
            final int threshold = active == 0 ? value : active;
            while (slot > 0) {
                final int parent = (slot - 1) >>> 1;
                if (heap[parent] < threshold) {
                    break;
                }
                heap[slot] = heap[parent];
                slot = parent;
            }
            heap[slot] = value;
            return slot;
        }

        private void removeMinimum(final int active, final int first) {
            final int last = heap.length - 1;
            final int replacement = heap[last];
            int slot = 0;
            while (slot < (last >>> 1)) {
                int child = (slot << 1) + 1;
                if (child + 1 < last && before(heap[child + 1], heap[child], active, first)) {
                    child++;
                }
                if (!before(heap[child], replacement, active, first)) {
                    break;
                }
                heap[slot] = heap[child];
                slot = child;
            }
            heap[slot] = replacement;
        }

        private static boolean before(final int a, final int b, final int active, final int first) {
            return first == 0 || a >= active || b >= active ? a < b : Integer.compareUnsigned(a - first, b - first) < 0;
        }
    }

    // Grow primitive selection heaps and rings without overflowing or stalling at the array size limit.
    static int nextSelectionCapacity(final int current, final int limit) {
        final int next = (int) Math.min(Math.min(limit, (long) current << 1), Integer.MAX_VALUE - 8);
        if (next <= current) {
            throw new OutOfMemoryError("Required array size too large");
        }
        return next;
    }

    // A cursor can seek its final element without supporting order statistics.
    interface LastSelection {
        void retainLast();
    }

    // Reordered series can also select a single value directly, but initializing
    // their positions may close the source and invoke its handlers.
    interface RankSelection extends LastSelection {
        void retainLargest(int k);

        void retainMinimum();
    }

    /**
     * A range or repeat with constant-time selection. Used only for terminals that consume
     * the entire remainder. Adapters that may invoke callbacks must not implement this interface.
     */
    interface DirectSelection extends RankSelection {
        // Leave only the one-based rank, or exhaust the cursor if there are too few values.
        void retainRank(int rank, boolean fromEnd);

        default boolean descending() {
            return false;
        }

        @Override
        default void retainLargest(final int k) {
            retainRank(k, !descending());
        }

        @Override
        default void retainMinimum() {
            retainRank(1, descending());
        }

        @Override
        default void retainLast() {
            retainRank(1, true);
        }
    }

    /**
     * A direct range or repetition without upstream callbacks. Detaching exhausts
     * the cursor while preserving indexed access to the unread suffix, which can
     * span all 2<sup>64</sup> values of type {@code long}.
     */
    interface SeriesInput<E> extends IteratorEx<E>, DirectSelection {
        // Copy the length before detaching. Only indexed reads are valid on the
        // result, which may be the exhausted cursor itself.
        SeriesInput<E> detachForLookup();

        // The position is relative to the unread suffix and may be an unsigned long.
        E boxedAt(long index);
    }

    private static <E> Map<Percentage, E> seriesPercentiles(final IteratorEx<?> positions, final boolean fromEnd, final LongFunction<? extends E> valueAt) {
        final long size = ObjIteratorEx.wrappedSize(positions);

        if (size == Long.MAX_VALUE && positions instanceof LongStream.RangeIterator range) {
            final BigInteger length = range.exactRemaining();
            final long last = length.longValue() - 1;
            return InternalUtil.percentilesAt(length, index -> valueAt.apply(fromEnd ? last - index.longValue() : index.longValue()));
        }

        // Request one box per distinct position, even on a repeat. Several
        // percentiles can refer to the same position in a materialized array.
        return InternalUtil.percentilesAt(size, index -> valueAt.apply(fromEnd ? size - 1 - index : index));
    }

    interface PrimitiveSeries<E> extends SeriesInput<E> {

        default Map<Percentage, E> percentiles(final boolean reversed) {
            return seriesPercentiles(this, descending() != reversed, this::boxedAt);
        }

        default Map<Percentage, E> drainPercentiles(final boolean reversed) {
            final Map<Percentage, E> result = percentiles(reversed);
            detachForLookup();
            return result;
        }

        @Override
        default PrimitiveSeries<E> detachForLookup() {
            // Draining a primitive range or repeat preserves its origin and stride
            // or repeated scalar. An exhausted alias cannot move the origin again.
            if (this instanceof LongStream.RangeIterator range) {
                range.drainSize(); // count() rejects lengths outside the signed long range.
            } else {
                count();
            }
            return this;
        }
    }

    // Looking through another stage could skip a pending advance or bypass a user callback.
    @SuppressWarnings("unchecked")
    private SeriesInput<? extends T> primitiveOrderInput() {
        final IteratorEx<?> input = boundInput();
        return input instanceof PrimitiveOrder typed ? (SeriesInput<? extends T>) typed.order().pendingValues()
                : input instanceof PrimitiveSeries<?> series ? (PrimitiveSeries<T>) series : null;
    }

    final SeriesOrder<T> reorderPrimitive(final boolean reverse, final int distance) {
        final SeriesInput<? extends T> input = primitiveOrderInput();
        return input == null ? null : new SeriesOrder<>(this, input, reverse, distance);
    }

    final SeriesOrder<T> sortPrimitive(final boolean descending) {
        final SeriesInput<? extends T> input = primitiveOrderInput();
        // Primitive reverseSorted uses a retryable loader. Only the ascending
        // sort follows the deferred iterator's initialization failure contract.
        return input == null ? null : new SeriesOrder<T>(this, input, input.descending() != descending, 0).forSort(!descending);
    }

    @SuppressWarnings("unchecked")
    final Map<Percentage, T> primitivePercentiles(final boolean drain) {
        final IteratorEx<?> input = boundInput();

        if (input instanceof PrimitiveSeries<?> series && series.hasNext()) {
            return (Map<Percentage, T>) (drain ? series.drainPercentiles(false) : series.percentiles(false));
        }
        if (input instanceof PrimitiveOrder ordered && ordered.order().hasNext()) {
            return (Map<Percentage, T>) (drain ? ordered.order().drainPercentiles(false) : ordered.order().percentiles(false));
        }
        return null;
    }

    // The typed primitive adapters use the same positions as a reordered boxed stream.
    interface PrimitiveOrder extends AbstractStream.WidePosition, RankSelection {
        SeriesOrder<?> order();

        // A partial reorder can leave gaps. The size check guarantees that
        // the distance to the next discontinuity fits in the output array.
        default int copyRunEnd(final int offset, final int length) {
            final long run = order().untilWrap(offset);
            return run == 0 ? length : offset + (int) run;
        }

        @Override
        default void retainLargest(final int k) {
            order().retainLargest(k);
        }

        @Override
        default void retainMinimum() {
            order().retainMinimum();
        }

        @Override
        default void retainLast() {
            order().retainLast();
        }

        @Override
        default BigInteger wideSize() {
            return order().bufferedWideSize();
        }

        @Override
        default void advanceWide(final BigInteger count) {
            order().advanceWide(count);
        }
    }

    /**
     * Lazily reorders a direct range or repetition. Only positions need to be stored.
     * The cursor can cover every unsigned long index, even when neither its length
     * nor the reversed stride would fit in a signed long.
     */
    static final class SeriesOrder<E> extends ObjIteratorEx<E> implements AbstractStream.WidePosition, RankSelection, Stream.ExactArraySource {
        private StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner;
        private SeriesInput<? extends E> values;
        private final int distance;
        private volatile LongStream.RangeIterator positions;
        private long length;
        private long shift;
        private long origin;
        private InternalUtil.RangeGaps gaps;
        private boolean reverse;
        private boolean sorting;
        private ReentrantLock sortLock;
        private SeriesOrder<E> loadingParent;
        private Throwable sortFailure;

        SeriesOrder(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner, final SeriesInput<? extends E> input, final boolean reverse, final int distance) {
            this.owner = owner;
            values = input;
            this.reverse = reverse;
            this.distance = distance;
        }

        SeriesOrder<E> forSort() {
            return forSort(true);
        }

        private SeriesOrder<E> forSort(final boolean deferred) {
            sorting = true;
            if (deferred) {
                sortLock = new ReentrantLock();
            }
            return this;
        }

        // Like a deferred iterator, a sort remembers failure and lets another
        // thread wait for initialization. Only the initializing thread can reenter
        // through its own close handler. Reversals and rotations remain retryable.
        private boolean beginLoad(final SeriesOrder<E> parent) {
            if (positions != null) {
                return false;
            }
            if (sortLock == null) {
                checkSelection(loadingParent != null);
            } else {
                sortLock.lock();
                if (positions != null) {
                    sortLock.unlock();
                    return false;
                }
                if (loadingParent != null && sortFailure == null) {
                    sortFailure = new IllegalStateException("Recursive initialization of deferred iterator");
                }
                if (sortFailure != null) {
                    sortLock.unlock();
                    throw rethrowCachedFailure(sortFailure);
                }
            }
            loadingParent = parent;
            return true;
        }

        private void endLoad() {
            loadingParent = null;
            if (sortLock != null) {
                sortLock.unlock();
            }
        }

        @SuppressWarnings("removal")
        private Throwable failLoad(final Throwable error) {
            try {
                owner.closeAfterFailure(error);
                if (sortLock == null) {
                    return error;
                }
                if (sortFailure == null || error instanceof VirtualMachineError || error instanceof ThreadDeath) {
                    addSuppressedIfDistinct(error, sortFailure);
                    sortFailure = error;
                } else {
                    addSuppressedIfDistinct(sortFailure, error);
                }
                return sortFailure;
            } finally {
                endLoad();
            }
        }

        @SuppressWarnings("unchecked")
        private SeriesOrder<E> previousOrder() {
            return owner == null ? null : (SeriesOrder<E>) seriesOrder(owner.boundInput());
        }

        // An alias can advance between stages. Claim each unread suffix on demand,
        // closing its owner before publishing it. While loading, link each input to
        // its consumer. This also guards reentry without a recursive call per stage.
        void load() {
            if (!beginLoad(this)) {
                return;
            }

            SeriesOrder<E> current = this;
            try {
                SeriesOrder<E> previous;
                while (true) {
                    current.owner.assertNotClosed();
                    previous = current.previousOrder();
                    if (previous == null || !previous.beginLoad(current)) {
                        break;
                    }
                    current = previous;
                }

                while (true) {
                    final SeriesOrder<E> parent = current.loadingParent;
                    current.publish(previous);
                    if (current == this) {
                        return;
                    }
                    previous = current;
                    current = parent;
                }
            } catch (final Throwable e) {
                Throwable failure = e;
                while (true) {
                    final SeriesOrder<E> parent = current.loadingParent;
                    failure = current.failLoad(failure);
                    if (current == this) {
                        throw rethrowCachedFailure(failure);
                    }
                    current = parent;
                }
            }
        }

        private void publish(final SeriesOrder<E> previous) {
            // A close handler may query or drain the previous cursor. Transfer
            // its gap index before the callback and release it on failure.
            final InternalUtil.RangeGaps omitted = previous == null ? null : previous.gaps;
            final SeriesInput<? extends E> detached;
            final LongStream.RangeIterator remaining;
            if (previous == null) {
                remaining = LongStream.RangeIterator.positions(values);
                detached = values.detachForLookup();
            } else {
                detached = previous.values;
                remaining = LongStream.RangeIterator.positions(previous.positions);
                previous.drain();
            }
            owner.close();
            if (sortFailure != null) {
                throw rethrowCachedFailure(sortFailure);
            }

            length = remaining.remainingBits();
            if (remaining.hasNext()) {
                if (previous == null) {
                    shift = rotate(0);
                } else if (!(detached instanceof Stream.RepeatIterator<?>)) {
                    compose(previous, omitted);
                }
            }
            values = remaining.hasNext() ? detached : null;
            owner = null;
            positions = remaining;
            endLoad();
        }

        private long rotate(final long turn) {
            if (distance == 0) {
                return turn;
            }
            // A nonpositive length represents at least 2^63 positions. Add modulo
            // the unsigned length without requiring the sum to fit in a long.
            final long delta = length > 0 ? Math.floorMod(distance, length) : distance < 0 ? length + distance : distance;
            return Long.compareUnsigned(turn, length - delta) < 0 ? turn + delta : turn - (length - delta);
        }

        private void compose(final SeriesOrder<?> previous, final InternalUtil.RangeGaps omitted) {
            final long consumed = previous.length - length;
            origin = previous.origin;
            gaps = omitted;
            final boolean wraps = Long.compareUnsigned(consumed, previous.shift) < 0;
            if (consumed != 0) {
                if (wraps) {
                    // Removing just the start of a rotated run leaves an interior hole.
                    if (gaps == null) {
                        gaps = new InternalUtil.RangeGaps();
                    }
                    gaps.omit(previous.reverse ? previous.shift - consumed : previous.length - previous.shift, consumed);
                } else {
                    final long from = previous.reverse ? previous.shift : consumed - previous.shift;
                    origin += from;
                    if (gaps != null) {
                        origin += gaps.clip(from, length);
                        if (gaps.isEmpty()) {
                            gaps = null;
                        }
                    }
                }
            }
            if (!sorting) {
                final long turn = wraps ? previous.shift - consumed : 0;
                shift = reverse && turn != 0 ? length - turn : rotate(turn);
                reverse ^= previous.reverse;
            }
        }

        SeriesInput<? extends E> values() {
            load();
            return values;
        }

        private long rankAt(final long index) {
            final long rank = Long.compareUnsigned(index, shift) < 0 ? length - shift + index : index - shift;
            return reverse ? length - 1 - rank : rank;
        }

        private long sourceIndex(final long index) {
            return sourceIndex(index, gaps);
        }

        private long sourceIndex(final long index, final InternalUtil.RangeGaps omitted) {
            final long rank = rankAt(index);
            return origin + (omitted == null ? rank : omitted.positionOf(rank));
        }

        private E valueAt(final long index) {
            return values.boxedAt(sourceIndex(index));
        }

        // Requires a loaded cursor. Bulk copies can read the same suffix without
        // advancing it until all values have been stored successfully.
        long remainingIndex(final long offset) {
            return sourceIndex(positions.firstValue() + offset);
        }

        // Unsigned distance from the offset to the next discontinuity, or zero for a
        // contiguous suffix. Bulk readers can inspect each run without moving the cursor.
        long untilWrap(final long offset) {
            final long first = positions.firstValue() + offset;
            final long turn = Long.compareUnsigned(first, shift) < 0 ? shift - first : 0;
            if (gaps == null) {
                return turn;
            }
            final long run = gaps.linearRemaining(rankAt(first), reverse);
            return Long.compareUnsigned(run, turn == 0 ? positions.remainingBits() - offset : turn) < 0 ? run : turn;
        }

        long nextIndex() {
            load();
            final long index = sourceIndex(positions.nextLong());
            releaseIfEmpty();
            return index;
        }

        @Override
        public boolean hasNext() {
            load();
            return positions.hasNext();
        }

        @Override
        public E next() {
            load();
            final E value = valueAt(positions.nextLong());
            releaseIfEmpty();
            return value;
        }

        private void releaseIfEmpty() {
            if (!positions.hasNext()) {
                releaseValues();
            }
        }

        private void releaseValues() {
            values = null;
            gaps = null;
        }

        // Return the encounter offset of a rank in source order. If a rotation
        // still spans its wrap point, the lower source indices follow the upper
        // ones in encounter order. A consumed prefix leaves a gap between them.
        private long rankOffset(final long rank) {
            final long target = reverse ? positions.remainingBits() - 1 - rank : rank;
            final long first = positions.firstValue();
            if (Long.compareUnsigned(first, shift) >= 0) {
                return target;
            }
            final long lower = length - shift;
            return Long.compareUnsigned(target, lower) < 0 ? shift - first + target : target - lower;
        }

        // Use the rank plan only for long scans. A small input or a large
        // selection is cheaper to walk than to partition into scratch arrays.
        int[] topRanks(final int n, final boolean reversedComparator, final BooleanSupplier cancelled) {
            if (n < 2 || !(values instanceof PrimitiveSeries<?>) || isRepeatedPrimitive()
                    || loadedRemainingForCount() < Math.max(SCAN_CLOSED_CHECK_INTERVAL, 8L * n) || cancelled.getAsBoolean()) {
                return null;
            }

            final boolean descending = values.descending() != reversedComparator;
            final long peak = rankOffset(descending ? 0 : remainingBits() - 1);
            return new TopRanks(n, cancelled).select(remainingBits(), peak, descending != reverse);
        }

        long topIndex(final int rank, final int n, final boolean reversedComparator) {
            final long original = values.descending() != reversedComparator ? n - 1L - rank : remainingBits() - n + rank;
            return remainingIndex(rankOffset(original));
        }

        // Search in the original monotone order, then convert the rank to an encounter offset.
        // For the full long domain every bit pattern is a valid offset, so a miss needs a separate sentinel.
        private Long offsetOf(final long key) {
            long low = 0;
            long high = remainingBits() - 1;
            while (Long.compareUnsigned(low, high) <= 0) {
                final long middle = low + ((high - low) >>> 1);
                final long offset = rankOffset(middle);
                final long value = OrderedIntegral.valueAt(values, remainingIndex(offset));
                if (key == value) {
                    return offset;
                }
                if ((key < value) != values.descending()) {
                    if (middle == low) {
                        break;
                    }
                    high = middle - 1;
                } else {
                    if (middle == high) {
                        break;
                    }
                    low = middle + 1;
                }
            }
            return null;
        }

        BigInteger matchDistance(final Collection<?> targets, final boolean all) {
            final Class<?> type = values.boxedAt(0).getClass();
            Long stop = null;
            for (final Object target : targets) {
                // A boxed integral value equals only a value of its own type.
                final Long offset = type.isInstance(target) ? offsetOf(target instanceof Character ch ? ch : ((Number) target).longValue()) : null;
                if (offset == null) {
                    if (all) {
                        return null;
                    }
                } else if (stop == null || (all ? Long.compareUnsigned(offset, stop) > 0 : Long.compareUnsigned(offset, stop) < 0)) {
                    stop = offset;
                }
            }
            return stop == null ? null : OrderedIntegral.unsigned(stop).add(BigInteger.ONE);
        }

        SeriesInput<? extends E> pendingValues() {
            // A preceding repeat may have detached after this stage was built.
            // A cleared cursor no longer identifies the value to compare.
            SeriesOrder<E> stage = this;
            while (stage.values instanceof Stream.RepeatIterator<?> repeat && !repeat.hasNext()) {
                final SeriesOrder<E> previous = stage.previousOrder();
                if (previous == null) {
                    break;
                }
                stage = previous;
            }
            return stage.values;
        }

        boolean canSkipComparisons(final Comparator<?> order) {
            return pendingValues() instanceof Stream.RepeatIterator<?> repeat ? repeat.canSkipComparisons(order) : AbstractStream.isStandardOrder(order);
        }

        void retainSortedRank(final int rank, final boolean largest) {
            load();
            if (positions.remainingForCount() < rank) {
                advance(rank);
                return;
            }
            final long index = largest != values.descending() ? positions.remainingBits() - rank : rank - 1L;
            positions.retainIndex(rankOffset(index));
        }

        @Override
        public void retainLargest(final int k) {
            retainSortedRank(k, true);
        }

        @Override
        public void retainMinimum() {
            retainSortedRank(1, false);
        }

        @Override
        public void retainLast() {
            load();
            positions.retainLast();
        }

        boolean isRepeatedPrimitive() {
            return values instanceof RepeatedPrimitive<?>;
        }

        // Called after a successful probe. Move the unread positions to a private cursor
        // so a large suffix needs no ring and the original iterator still observes EOF.
        static <E> ObjIteratorEx<E> detachTail(final ObjIteratorEx<E> input) {
            if (input instanceof Stream.RepeatIterator<E> repeat) {
                return repeat.detachForLookup();
            }

            if (input instanceof SeriesOrder<E> order) {
                final SeriesOrder<E> result = new SeriesOrder<>(null, order.values, order.reverse, 0);
                result.length = order.length;
                result.shift = order.shift;
                result.origin = order.origin;
                result.gaps = order.gaps;
                result.positions = order.positions.detachPositions();
                order.releaseValues();
                return result;
            }

            final PrimitiveSeries<? extends E> source = ((Stream.BoxedSeries<E>) input).source;
            final SeriesOrder<E> result = linearOrder(source);
            result.values = source.detachForLookup();
            return result;
        }

        static <E> SeriesOrder<E> linearOrder(final SeriesInput<? extends E> source) {
            final SeriesOrder<E> result = new SeriesOrder<>(null, source, false, 0);
            result.positions = LongStream.RangeIterator.positions(source);
            result.length = result.positions.remainingBits();
            return result;
        }

        // Unsigned length of a loaded suffix. Zero can mean an empty suffix
        // or the complete 2^64-element long domain.
        long remainingBits() {
            return positions.remainingBits();
        }

        Map<Percentage, E> percentiles(final boolean reversed) {
            load();
            return seriesPercentiles(positions, values.descending() != reversed, index -> values.boxedAt(remainingIndex(rankOffset(index))));
        }

        void drain() {
            load();
            positions.drainSize();
            releaseValues();
        }

        Map<Percentage, E> drainPercentiles(final boolean reversed) {
            final Map<Percentage, E> result = percentiles(reversed);
            drain();
            return result;
        }

        @Override
        public long count() {
            load();
            final long result = positions.count();
            releaseValues();
            return result;
        }

        @Override
        public void advance(final long n) {
            if (n > 0) {
                load();
                positions.advance(n);
                releaseIfEmpty();
            }
        }

        @Override
        protected boolean canSeekWithoutTraversal() {
            return true;
        }

        // Inspect the loaded order without opening or closing the source.
        long loadedRemainingForCount() {
            return positions == null ? -1 : positions.remainingForCount();
        }

        BigInteger bufferedWideSize() {
            return positions == null ? null : positions.wideSize();
        }

        @Override
        long remainingForCount() {
            load();
            return positions.remainingForCount();
        }

        @Override
        BigInteger wideRemainingForCount() {
            return wideSize();
        }

        @Override
        public BigInteger wideSize() {
            load();
            return positions.wideSize();
        }

        @Override
        public void advanceWide(final BigInteger count) {
            if (count.signum() > 0) {
                load();
                positions.advanceWide(count);
                releaseIfEmpty();
            }
        }

        @Override
        public List<E> toList() {
            load();
            final int size = checkedSeriesSize(positions, "list");
            if (values instanceof Stream.RepeatIterator<?>) {
                final List<E> result = N.repeat(values.boxedAt(0), size);
                count();
                return result;
            }

            final List<E> result = new ArrayList<>(size);
            while (positions.hasNext()) {
                result.add(valueAt(positions.nextLong()));
            }
            releaseValues();
            return result;
        }

        private void copyToArray(final SeriesInput<? extends E> source, final long start, final InternalUtil.RangeGaps omitted, final Object[] result,
                final int size) {
            if (source instanceof Stream.RepeatIterator<?>) {
                Arrays.fill(result, 0, size, source.boxedAt(0));
            } else {
                for (int i = 0; i < size; i++) {
                    result[i] = source.boxedAt(sourceIndex(start + i, omitted));
                }
            }
        }

        @Override
        public <A> A[] fillArray(final IntFunction<A[]> generator) {
            load();
            final int size = checkedSeriesSize(positions, "array");
            final SeriesInput<? extends E> source = values;
            final long start = positions.firstValue();
            final InternalUtil.RangeGaps omitted = gaps;
            // The generator can inspect this cursor. Drain it first, then reconstruct the
            // selected values directly into its array without a second full-size buffer.
            count();
            final A[] result = InternalUtil.generateArray(generator, size, null);
            copyToArray(source, start, omitted, result, size);
            return result;
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);
            load();
            final int size = checkedSeriesSize(positions, "array");
            final A[] result = arrayTarget(a, size);

            // As with the array-backed reorder, a failed store leaves the cursor intact.
            copyToArray(values, positions.firstValue(), gaps, result, size);
            count();
            return nullTerminate(result, size);
        }
    }

    // Only direct repeat cursors qualify. Other stages can change values or
    // invoke callbacks even if their underlying input happens to be a repeat.
    interface RepeatedPrimitive<E> extends PrimitiveSeries<E> {
    }

    // Inspecting a lazy reorder must not detach the input or run its close handlers.
    static boolean isRepeatedOrder(final IteratorEx<?> input) {
        return input instanceof PrimitiveOrder typed && typed.order().isRepeatedPrimitive();
    }

    final Set<T> collectRepeatedSet(final IteratorEx<T> input) {
        try {
            final Set<T> result = Suppliers.<T> ofSet().get();
            if (input.hasNext()) {
                // Preserve the first representative, including the exact bits of a NaN.
                result.add(input.next());
                input.count();
            }
            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    final Multiset<T> collectRepeatedMultiset(final IteratorEx<T> input) {
        try {
            final Multiset<T> result = N.newMultiset();
            final long size = input.hasNext() ? ObjIteratorEx.wrappedSize(input) : 0;

            if (size > 0) {
                final int copies = (int) Math.min(size, Integer.MAX_VALUE);
                result.add(input.next(), copies);
                input.advance(copies - 1L);

                if (size > copies) {
                    // Read the first excess item and let Multiset report its usual overflow.
                    // Existing iterators must still see the unconsumed suffix.
                    result.add(input.next());
                }
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    static int checkedSeriesSize(final IteratorEx<?> input, final String kind) {
        return checkedSeriesSize(input, ObjIteratorEx.wrappedSize(input), kind);
    }

    private static int checkedSeriesSize(final IteratorEx<?> input, final long size, final String kind) {
        if (size > Integer.MAX_VALUE - 8) {
            // The count hint saturates for a long range. Report its exact unsigned size on failure.
            final IteratorEx<?> series = input instanceof Stream.BoxedSeries<?> boxed ? boxed.source : input;
            final SeriesOrder<?> order = seriesOrder(series);
            final String actual;
            if (series instanceof LongStream.RangeIterator range) {
                actual = range.remainingDescription();
            } else if (size == Long.MAX_VALUE && order != null) {
                actual = order.positions.remainingDescription();
            } else {
                actual = Long.toString(size);
            }
            throw new IllegalStateException("Cannot create " + kind + " larger than MAX_ARRAY_SIZE: " + actual);
        }

        return (int) size;
    }

    // Only ask after a successful hasNext(). This gives deferred and conditional
    // sources their usual first probe and pays any skip or inter-selection gap.
    static int primitiveCopyCapacity(final IteratorEx<?> input, final String kind) {
        if (!(input instanceof DirectSelection || input instanceof PrimitiveStep || input instanceof PrimitiveOrder || input instanceof BoundCursor
                || input instanceof ObjIteratorEx.Widening || input instanceof PartialCycle || input instanceof LazyCursor
                || input instanceof EmptyActionCursor<?>)) {
            return -1;
        }

        final long size = primitiveCopySize(input);
        return size < 0 ? -1 : checkedSeriesSize(input, size, kind);
    }

    private static long primitiveCopySize(final IteratorEx<?> input) {
        final Iterator<?> source = primitiveSource(input, false);
        if (source instanceof PrimitiveStep step) {
            return step.copySizeAfterProbe();
        }
        if (source instanceof LimitCursor limit) {
            return boundedRemaining(primitiveCopySize(limit.input()), limit.pending());
        }
        return ObjIteratorEx.wrappedSize(input);
    }

    static void preparePrimitiveCollection(final Collection<?> result, final IteratorEx<?> input) {
        if (result.getClass() == ArrayList.class && !(input instanceof DirectSelection)) {
            final int size = primitiveCopyCapacity(input, "list");
            if (size > 0) {
                ((ArrayList<?>) result).ensureCapacity(size);
            }
        }
    }

    static <C extends Collection<?>> C prepareCollection(final C result, final IteratorEx<?> input) {
        InternalUtil.checkCollectionDestination(result);

        // Only plain ArrayList needs one slot per input and has the standard capacity behavior.
        // Custom collections and subclasses may reject insertions or retain fewer elements.
        if ((input instanceof DirectSelection || input instanceof Stream.BoxedArray) && result.getClass() == ArrayList.class) {
            ((ArrayList<?>) result).ensureCapacity(checkedSeriesSize(input, "list"));
        }

        return result;
    }

    /**
     * An unmodified finite integral repeat source. Counting consumes its remaining elements in constant time.
     * Wrappers that can run user code deliberately do not implement this interface.
     */
    interface RepeatedIntegral extends DirectSelection {
        long repeatedValue();

        long count();

        void advance(long n);

        // Byte, char and short statistics reject a running sum outside the signed long range.
        // All terms have one sign, so a single product also checks every prefix.
        default long drainCheckedSum(final long size) {
            return drainCheckedSum(repeatedValue(), size, this::advance);
        }

        static long drainCheckedSum(final long value, final long size, final LongConsumer advance) {
            final long sum;

            try {
                sum = Math.multiplyExact(value, size);
            } catch (final ArithmeticException overflow) {
                // The failing accept() would have read the first term beyond the bound.
                // A product with 0 or -1 cannot overflow for a non-negative size.
                final long accepted = (value < 0 ? Long.MIN_VALUE : Long.MAX_VALUE) / value;
                advance.accept(accepted + 1);
                throw overflow;
            }

            advance.accept(size);
            return sum;
        }

        default int sumToInt() {
            return sumToInt(repeatedValue(), count());
        }

        static int sumToInt(final long value, final long size) {
            // Bounds before multiplication also catch a long product that would wrap back into the int range.
            if (size > 0 && (value > Integer.MAX_VALUE / size || value < Integer.MIN_VALUE / size)) {
                throw new ArithmeticException("integer overflow");
            }

            return (int) (value * size);
        }

        // Called only after hasNext(). Keep the rounding of the corresponding element-by-element terminal.
        default double mean(final boolean longStream) {
            return mean(repeatedValue(), count(), longStream);
        }

        static double mean(final long value, final long size, final boolean longStream) {
            if (longStream) {
                // The exact mean is the repeated value for every nonempty prefix.
                return value;
            }

            // Narrow streams round the exact sum before division, even when all values are identical.
            final long sum = value * size;
            final long high = Math.multiplyHigh(value, size);
            return (high == (sum >> 63) ? (double) sum : InternalUtil.divide128(high, sum, 1)) / size;
        }
    }

    // A reordering can leave several runs when a later operation omits
    // previously read positions. The endpoints of each arithmetic run suffice
    // for the remaining sum and extrema, even across the signed long boundary.
    static final class OrderedIntegral {
        private final SeriesOrder<?> order;
        private final long sum;
        private final BigInteger exactTotal;
        final long size;
        final long min;
        final long max;

        // The input is nonempty. Zero in the unsigned size field means 2^64.
        OrderedIntegral(final PrimitiveOrder input) {
            this(input, false);
        }

        private OrderedIntegral(final PrimitiveOrder input, final boolean exactMean) {
            order = input.order();
            final SeriesInput<?> values = order.values();
            size = order.remainingBits();
            if (values instanceof RepeatedIntegral repeated) {
                min = repeated.repeatedValue();
                max = min;
                sum = min * size;
                exactTotal = null;
                return;
            }

            // An entire contiguous span can be summed in its original order even
            // when it starts after a prefix consumed through a different cursor.
            final boolean complete = order.length == size && order.gaps == null;
            long low = Long.MAX_VALUE;
            long high = Long.MIN_VALUE;
            long total = 0;
            BigInteger wide = null;
            long offset = 0;
            do {
                final long run = complete ? 0 : order.untilWrap(offset);
                final long length = run == 0 ? size - offset : run;
                final long first = valueAt(values, complete ? order.origin : order.remainingIndex(offset));
                offset += length;
                final long last = valueAt(values, complete ? order.origin + size - 1 : order.remainingIndex(offset - 1));
                low = Math.min(low, Math.min(first, last));
                high = Math.max(high, Math.max(first, last));
                total += LongStream.RangeIterator.total(first, last, length);
                if (exactMean && length != size) {
                    // Round once after all runs. A contiguous mean needs no large integers.
                    final BigInteger part = BigInteger.valueOf(first).add(BigInteger.valueOf(last)).multiply(unsigned(length)).shiftRight(1);
                    wide = wide == null ? part : wide.add(part);
                }
            } while (offset != size);

            min = low;
            max = high;
            sum = total;
            exactTotal = wide;
        }

        private static long valueAt(final SeriesInput<?> values, final long index) {
            return switch (values) {
                case LongStream.RangeIterator range -> range.rawAt(index);
                case IntStream.RangeIterator range -> range.rawAt(index);
                case ShortStream.RangeIterator range -> range.rawAt(index);
                case CharStream.RangeIterator range -> range.rawAt(index);
                case ByteStream.RangeIterator range -> range.rawAt(index);
                default -> {
                    final Object value = values.boxedAt(index);
                    yield value instanceof Character ch ? ch : ((Number) value).longValue();
                }
            };
        }

        long drainSum() {
            order.drain();
            return sum;
        }

        int drainIntSum() {
            order.drain();
            return min == max ? RepeatedIntegral.sumToInt(min, size) : Numbers.toIntExact(sum);
        }

        long drainStatisticsSum(final boolean checked) {
            if (size <= 0) {
                // Preserve the alias after the same first excess accept() as a walk.
                order.advance(Long.MAX_VALUE);
                order.advance(1);
                throw new ArithmeticException("The number of elements exceeds Long.MAX_VALUE");
            }
            return checked && min == max ? RepeatedIntegral.drainCheckedSum(min, size, order::advance) : drainSum();
        }

        static double drainMean(final PrimitiveOrder input, final boolean longStream) {
            final OrderedIntegral stats = new OrderedIntegral(input, longStream);
            stats.order.drain();
            if (stats.min == stats.max) {
                return RepeatedIntegral.mean(stats.min, stats.size, longStream);
            }
            if (!longStream) {
                return (double) stats.sum / stats.size;
            }

            final BigInteger total = stats.exactTotal;
            if (total == null) {
                return LongStream.RangeIterator.endpointMean(stats.min, stats.max);
            }
            if (stats.size > 0) {
                return InternalUtil.divide128(total.shiftRight(Long.SIZE).longValue(), total.longValue(), stats.size);
            }

            // The denominator no longer fits in a signed long. Keep at least
            // 55 significant bits so a remainder can set a sticky bit below
            // the rounding bit of the final conversion to double.
            final BigInteger count = unsigned(stats.size);
            final BigInteger magnitude = total.abs();
            final int shift = Math.max(0, 55 + count.bitLength() - magnitude.bitLength());
            final BigInteger[] parts = magnitude.shiftLeft(shift).divideAndRemainder(count);
            final BigInteger rounded = parts[1].signum() == 0 ? parts[0] : parts[0].setBit(0);
            return Math.scalb(rounded.doubleValue(), -shift) * total.signum();
        }

        private static BigInteger unsigned(final long n) {
            return n < 0 ? BigInteger.valueOf(n & Long.MAX_VALUE).setBit(Long.SIZE - 1) : BigInteger.valueOf(n);
        }
    }

    /**
     * Returns {@code (carry * 2^64 + sum) / count}, rounded once to the nearest double.
     *
     * @param carry signed number of wraps of {@code sum}, in units of 2^64
     * @param sum signed low word of the total
     * @param count positive number of elements
     * @return the correctly rounded mean, resolving ties to even
     * @throws ArithmeticException if the count is zero
     * @throws IllegalArgumentException if the count is negative
     */
    protected static double exactMean(final long carry, final long sum, final long count) {
        if (count == 0) {
            throw new ArithmeticException("Division by zero");
        }

        if (carry == Long.MIN_VALUE && sum < 0) {
            // Only synthetic inputs can fall below -2^127. Halve the magnitude with a sticky
            // bit before dividing. The scaled quotient is at least 2^63, so this bit is well
            // below the rounding bit and can only break an otherwise exact tie.
            final long low = (-sum >>> 1) | (sum & 1);
            return -2 * InternalUtil.divide128(1L << 62, low, count);
        }

        // The divider treats the low word as unsigned. For a negative signed sum,
        // subtract one wrap from the high word to compensate.
        return InternalUtil.divide128(carry + (sum >> 63), sum, count);
    }

    // Owner decision 2026-11-27. Byte, char, short and int streams round the exact total
    // to double before dividing. Using exactMean(carry, sum, count) here changes the last bit
    // of some overflowed results. A divisor of one rounds only the numerator.
    static double narrowMean(final long carry, final long sum, final long count) {
        return (carry == 0 ? (double) sum : exactMean(carry, sum, 1)) / count;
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

        // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException, thrown inside
        // linkCloseToThisAfter so that this stream is closed first, as on any failure of transfer (and as Seq.transform).
        // It used to close this stream and return null.
        return linkCloseToThisAfter(() -> N.requireNonNull(transfer.apply((S) this), "transfer returned null"));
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
                addSuppressedIfDistinct(e, e2);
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
     * have been deferred until a write or JDBC row finishes. Once closed, operations requiring an open stream fail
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
     * An overriding stream must publish its view while holding the lock returned by {@code closeRegistrationLock()}.
     * {@link #close()} skips this method when the stream has neither close handlers nor that lock.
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

            this.closeHandlers = mergeCloseHandlers(closeHandler, closeHandlers);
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
     * waits are recorded in the same graph. This includes a main stream waiting for its subscriber task.
     * A write, JDBC row or final flush can request a close of a related stage. Its handlers run after the callback
     * returns. An interrupted closer waiting for the same operation also defers cleanup.
     * A parallel stream closes its cached sequential view
     * after completing its own handlers, so a concurrent close of the parallel
     * stream may return during that phase; the closer responsible for the view waits for its handlers.
     *
     * @throws RuntimeException {@inheritDoc}
     */
    @Override
    public void close() {
        final Thread me = Thread.currentThread();
        if (claimClose(me)) {
            closeOwned(me);
        }
    }

    private boolean claimClose(final Thread me) {
        while (true) {
            final Object state = closeState;
            if (state == HANDLERS_DONE || state == me) {
                return false;
            }

            final JdbcRowClose[] rows;
            if (state == null) {
                if (closeHandlers == null) {
                    // deep review 2026-12-04 G18: nothing was ever registered on this stream - no handler, and no
                    // registration lock, so no cached sequential view either (the parallel streams publish theirs under
                    // that lock) - so there is nothing to run: one CAS publishes the end state. Such a stream is typically
                    // one of the many short-lived children of a flatMap, each closed once.
                    if (CLOSE_STATE.compareAndSet(this, null, HANDLERS_DONE)) {
                        return false;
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
                return false;
            }

            // The row array itself is the reservation: registration is closed, but cleanup is still unclaimed.
            // A setter or an interrupted waiter may defer it, and row completion must be able to claim it.
            for (final JdbcRowClose row : rows) {
                if (row.deferIfOwner(this)) {
                    return false;
                }
            }
            for (final JdbcRowClose row : rows) {
                if (row.awaitOrDefer(this)) {
                    return false;
                }
            }
            if (CLOSE_STATE.compareAndSet(this, rows, me)) {
                break;
            }
        }

        return true;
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

    // The owner publishes completion before releasing waiters, including when it is visiting
    // a nested concatenation on the explicit close stack.
    private void completeClose(final Thread me) {
        try {
            if (N.notEmpty(closeHandlers)) {
                closeHandlers.clear();
            }
        } finally {
            if (!CLOSE_STATE.compareAndSet(this, me, HANDLERS_DONE)) {
                final Object target = closeState;
                closeState = HANDLERS_DONE;
                InternalUtil.finishCloseWait(target);
            }
        }
    }

    @SuppressWarnings("resource") // the owning closer closes the detached view after its own handlers
    private void closeOwned(final Thread me) {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachedSequential = null;
        Throwable primary = null;
        try {
            detachedSequential = detachSequentialForClose();
            if (closeHandlers != null && closeHandlers.size() == 1 && closeHandlers.peekFirst() instanceof RunOnceHandler callback) {
                // A sole direct callback needs no handler snapshot. Convert its failure at
                // the same boundary as close(Collection) before completing the owner.
                try {
                    callback.run();
                } catch (final Throwable failure) {
                    throw toRuntimeException(failure, true);
                }
            } else if (!isEmptyCloseHandlers(closeHandlers)) {
                // Calling a logging backend here could fail before any resource is released.
                close(closeHandlers);
            }
        } catch (final Throwable e) {
            primary = e;
        } finally {
            completeClose(me);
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
        CloseFailures failures = null;
        Runnable[] handlers = closeHandlers.toArray(EMPTY_HANDLERS);
        int index = 0;
        CloseHandlerGroup group = null;
        CloseHandlerFrame enclosing = null;

        // A handler group shares its parent's failures. Each source, however, has its own close
        // lifecycle and failure boundary. Resume the outer handlers only after every input finishes.
        while (true) {
            if (index == handlers.length) {
                if (group != null) {
                    group.handlers = null;
                }

                if (enclosing instanceof SourceCloseFrame sources) {
                    if (sources.advance(failures)) {
                        handlers = sources.snapshot();
                        index = 0;
                        group = null;
                        failures = null;
                        continue;
                    }

                    // The inherited snapshot keeps the claimed handler until its supplied
                    // stream and any detached view have both completed their close.
                    if (enclosing.handlers[enclosing.index - 1] instanceof DeferredSupplier<?> deferred) {
                        deferred.releaseSupplied();
                    }

                    // A single link calls its source directly. A zip/merge pair or collection
                    // converts the combined failure once before returning to the outer handlers.
                    failures = sources.direct ? sources.failures : CloseFailures.combine(sources.outerFailures, sources.failures);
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

            final Runnable handler = handlers[index++];
            if (handler instanceof CloseHandlerGroup nested) {
                final Runnable[] snapshot = nested.handlers;
                if (snapshot != null) {
                    enclosing = new CloseHandlerFrame(group, handlers, index, enclosing);
                    group = nested;
                    handlers = snapshot;
                    index = 0;
                }
            } else if (handler instanceof CloseSources || handler instanceof ParentCloseHandler || handler instanceof DeferredSupplier<?>
                    || handler instanceof Fallback<?, ?>) {
                try {
                    final SourceCloseFrame sources = SourceCloseFrame.open(handler, group, handlers, index, enclosing, failures);
                    if (sources == null) {
                        continue;
                    }
                    enclosing = sources;
                    handlers = sources.snapshot();
                } catch (final Throwable e) {
                    failures = CloseFailures.add(failures, e);
                    continue;
                }
                index = 0;
                group = null;
                failures = null;
            } else {
                try {
                    handler.run();
                } catch (final Throwable e) {
                    failures = CloseFailures.add(failures, e);
                }
            }
        }

        if (failures != null) {
            throw failures.converted();
        }
    }

    @SuppressWarnings("rawtypes")
    private static final class CloseSources implements LocalRunnable {
        final Collection<? extends StreamBase> inputs;
        final StreamBase first;
        final StreamBase second;

        CloseSources(final Collection<? extends StreamBase> inputs) {
            this.inputs = inputs;
            first = second = null;
        }

        // Keep the common single-source and two-source links free of a collection and iterator.
        CloseSources(final StreamBase first, final StreamBase second) {
            inputs = null;
            this.first = first;
            this.second = second;
        }

        private Iterator<? extends StreamBase> iterator() {
            if (!(inputs instanceof ConcatSources<? extends StreamBase> sources) || !sources.hasRepetitions()) {
                return inputs.iterator();
            }

            return new Iterator<>() {
                private int slot;
                private int repeats;
                private StreamBase current;

                @Override
                public boolean hasNext() {
                    return repeats > 0 || slot < sources.size();
                }

                @Override
                public StreamBase next() {
                    if (repeats > 0) {
                        repeats--;
                    } else if (slot < sources.size()) {
                        current = sources.get(slot);
                        // Built-in close is idempotent. User overrides can observe every invocation.
                        if (current != null && !SourceCloseFrame.BUILT_INS.contains(current.getClass())) {
                            repeats = sources.outstanding(slot) - 1;
                        }
                        slot++;
                    } else {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                    return current;
                }
            };
        }

        @Override
        public void run() {
            // Direct calls during construction failure bypass the pipeline close stack.
            if (inputs != null) {
                closeInputs(iterator(), source -> {
                    if (source != null) {
                        source.close();
                    }
                });
            } else if (second == null) {
                first.close();
            } else {
                closeAll(List.of(first, second), StreamBase::close);
            }
        }
    }

    @SuppressWarnings("rawtypes")
    private static final class SourceCloseFrame extends CloseHandlerFrame {
        // Only these implementations use the standard close protocol and detach a built-in
        // sequential view (or none). Keep virtual close dispatch on user-defined subclasses.
        private static final Set<Class<?>> BUILT_INS = Set.of(ArrayStream.class, ArrayByteStream.class, ArrayCharStream.class, ArrayShortStream.class,
                ArrayIntStream.class, ArrayLongStream.class, ArrayFloatStream.class, ArrayDoubleStream.class, IteratorStream.class, IteratorByteStream.class,
                IteratorCharStream.class, IteratorShortStream.class, IteratorIntStream.class, IteratorLongStream.class, IteratorFloatStream.class,
                IteratorDoubleStream.class, ParallelArrayStream.class, ParallelArrayByteStream.class, ParallelArrayCharStream.class,
                ParallelArrayShortStream.class, ParallelArrayIntStream.class, ParallelArrayLongStream.class, ParallelArrayFloatStream.class,
                ParallelArrayDoubleStream.class, ParallelIteratorStream.class, ParallelIteratorByteStream.class, ParallelIteratorCharStream.class,
                ParallelIteratorShortStream.class, ParallelIteratorIntStream.class, ParallelIteratorLongStream.class, ParallelIteratorFloatStream.class,
                ParallelIteratorDoubleStream.class);

        private final Iterator<? extends StreamBase> inputs;
        private StreamBase next;
        private StreamBase second;
        final boolean direct;
        final CloseFailures outerFailures;
        CloseFailures failures;
        private StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner;
        private StreamBase<?, ?, ?, ?, ?, ?, ?, ?> view;
        private CloseFailures beforeView;

        static SourceCloseFrame open(final Runnable handler, final CloseHandlerGroup group, final Runnable[] handlers, final int index,
                final CloseHandlerFrame parent, final CloseFailures outerFailures) {
            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> input;
            if (handler instanceof CloseSources sources) {
                if (sources.inputs != null || sources.second != null) {
                    return new SourceCloseFrame(sources, group, handlers, index, parent, outerFailures);
                }
                input = sources.first;
            } else if (handler instanceof DeferredSupplier<?> deferred) {
                if (!deferred.stopOnce()) {
                    return null;
                }

                SourceCloseFrame frame = null;
                try {
                    // supply(false) never invokes an unopened supplier. A custom stream
                    // may close entirely inside claim(), including when its close fails.
                    frame = openSingle(deferred.supply(false), group, handlers, index, parent, outerFailures);
                    return frame;
                } finally {
                    if (frame == null) {
                        deferred.releaseSupplied();
                    }
                }
            } else if (handler instanceof Fallback<?, ?> fallback) {
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> supplied = fallback.takeForClose();
                if (!(supplied instanceof StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source)) {
                    IOUtil.close(supplied);
                    return null;
                }
                // Delegate through openSingle even when closeHandlers is null so a parallel stream's
                // cached sequential view is detached and closed on the iterative stack.
                input = source;
            } else {
                input = ((ParentCloseHandler) handler).take();
            }

            return openSingle(input, group, handlers, index, parent, outerFailures);
        }

        private static SourceCloseFrame openSingle(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> input, final CloseHandlerGroup group, final Runnable[] handlers,
                final int index, final CloseHandlerFrame parent, final CloseFailures outerFailures) {
            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source = claim(input);
            if (source == null) {
                return null;
            }

            final Deque<LocalRunnable> pending = source.closeHandlers;
            // A lone direct callback cannot lead to another library-owned source link.
            // Finish it in place without allocating a traversal frame for this leaf.
            if (pending != null && pending.size() == 1 && pending.peekFirst() instanceof RunOnceHandler && !source.isParallel()) {
                source.closeOwned(Thread.currentThread());
                return null;
            }

            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> view = (StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) source.detachSequentialForClose();
            // A derived stream normally runs its inherited group and parent link first.
            // When both have finished, avoid allocating another frame and snapshot per stage.
            if (view == null && handlersDone(pending)) {
                source.completeClose(Thread.currentThread());
                return null;
            }

            final SourceCloseFrame frame = new SourceCloseFrame(null, group, handlers, index, parent, outerFailures);
            frame.owner = source;
            frame.view = view;
            return frame;
        }

        private static boolean handlersDone(final Deque<LocalRunnable> handlers) {
            return handlers == null || handlers.size() <= 2 && done(handlers.peekFirst()) && done(handlers.peekLast());
        }

        private static boolean done(final Runnable handler) {
            return isEmptyCloseHandler(handler) || (handler instanceof CloseHandlerGroup group && group.handlers == null)
                    || (handler instanceof ParentCloseHandler parent && parent.parent == null)
                    || (handler instanceof RunOnceHandler once && once.handler == null);
        }

        private static StreamBase<?, ?, ?, ?, ?, ?, ?, ?> claim(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> input) {
            if (input == null) {
                return null;
            }

            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source = input instanceof EntryStream<?, ?> entries ? entries.delegateForClose() : input;
            if (!BUILT_INS.contains(source.getClass())) {
                IOUtil.close(source);
                return null;
            }
            return source.claimClose(Thread.currentThread()) ? source : null;
        }

        private SourceCloseFrame(final CloseSources sources, final CloseHandlerGroup group, final Runnable[] handlers, final int index,
                final CloseHandlerFrame parent, final CloseFailures outerFailures) {
            super(group, handlers, index, parent);
            direct = sources == null;
            this.outerFailures = outerFailures;
            if (direct) {
                inputs = null;
                failures = outerFailures;
            } else {
                inputs = sources.inputs == null ? null : sources.iterator();
                next = sources.first;
                second = sources.second;
            }
        }

        Runnable[] snapshot() {
            return owner == null || isEmptyCloseHandlers(owner.closeHandlers) ? EMPTY_HANDLERS : owner.closeHandlers.toArray(EMPTY_HANDLERS);
        }

        // Finish the current source, if any. A detached view may have acquired additional
        // links after publication. Close it on this same stack before claiming the next source.
        boolean advance(final CloseFailures handlerFailures) {
            if (owner != null && finishOwner(handlerFailures)) {
                return true;
            }

            try {
                while (next != null || (inputs != null && inputs.hasNext())) {
                    final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> input;
                    if (next == null) {
                        input = inputs.next();
                    } else {
                        input = next;
                        next = second;
                        second = null;
                    }

                    try {
                        owner = claim(input);
                        if (owner != null) {
                            view = (StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) owner.detachSequentialForClose();
                            return true;
                        }
                    } catch (final Throwable failure) {
                        failures = CloseFailures.add(failures, failure);
                    }
                }
            } catch (final Throwable failure) {
                failures = CloseFailures.add(failures, failure);
            }
            return false;
        }

        private boolean finishOwner(final CloseFailures handlerFailures) {
            // Mirror closeOwned: convert the handler failure, release the parent's waiters,
            // then close any detached sequential view before converting the owner failure.
            CloseFailures completed;
            try {
                completed = CloseFailures.combine(null, handlerFailures);
            } finally {
                owner.completeClose(Thread.currentThread());
            }

            if (owner == view) {
                completed = CloseFailures.combine(beforeView, completed);
                beforeView = null;
            } else if (view != null) {
                try {
                    if (view.claimClose(Thread.currentThread())) {
                        beforeView = completed;
                        owner = view;
                        return true;
                    }
                } catch (final Throwable failure) {
                    completed = CloseFailures.add(completed, failure);
                }
            }

            owner = null;
            view = null;
            failures = CloseFailures.combine(failures, completed);
            return false;
        }
    }

    static void closeIterators(final Collection<? extends IteratorEx<?>> iters) {
        closeAll(iters, IteratorEx::closeResource);
    }

    // A buffer relinquishes each worker as a reader claims it. Keep a separate cleanup list for
    // flatMap workers, which may still own children when the pipeline closes during startup.
    static final class WorkerGroup implements Runnable {
        private final int capacity;
        private List<IteratorEx<?>> workers;
        private boolean closed;

        WorkerGroup(final int count) {
            capacity = Math.min(count, 64);
        }

        <W extends IteratorEx<?>> W register(final W worker) {
            synchronized (this) {
                if (!closed) {
                    if (workers == null) {
                        workers = new ArrayList<>(capacity);
                    }
                    workers.add(worker);
                    return worker;
                }
            }

            // Close raced construction. Never run a close handler while holding the group lock.
            worker.closeResource();
            return worker;
        }

        @Override
        public void run() {
            final List<IteratorEx<?>> owned;
            synchronized (this) {
                closed = true;
                owned = workers;
                workers = null;
            }
            if (owned != null) {
                closeIterators(owned);
            }
        }
    }

    // Batch failures without repeatedly copying the growing suppressed list.
    static <S> void closeAll(final Collection<? extends S> sources, final Consumer<S> close) {
        closeInputs(sources.iterator(), close);
    }

    private static <S> void closeInputs(final Iterator<? extends S> sources, final Consumer<S> close) {
        CloseFailures failures = null;

        while (sources.hasNext()) {
            final S source = sources.next();
            try {
                close.accept(source);
            } catch (final Throwable e) {
                failures = CloseFailures.add(failures, e);
            }
        }

        if (failures != null) {
            throw failures.converted();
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
        // Even isEmpty() can throw for an invalidated subList. Close on that failure too.
        try {
            N.checkArgNotEmpty(c, errorMessage);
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

    // Once handed out, this cursor can be consumed through another view. Keep that
    // cursor in the chain when adding bounds or predicates, including after a partial traversal.
    final <I extends IteratorEx<?>> I shareIterator(final I input) {
        iteratorShared = true;
        // The cursor can be wrapped in another stream. Mark the cycle itself through
        // existing skip/limit links so a prefix count there also preserves its position.
        IteratorStream.markCycleRetained(input);
        return input;
    }

    // An iterator passed to a new source must keep its own position. Only combine stages linked
    // by this pipeline. A different handler layout simply leaves the two iterators separate.
    final boolean directlyFollows(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> input) {
        if (iteratorShared || closeHandlers == null) {
            return false;
        }
        Runnable last = closeHandlers.peekLast();
        if (last instanceof CloseHandlerGroup group && closeHandlers.size() == 1) {
            final Runnable[] chain = group.handlers;
            last = chain != null && chain.length != 0 ? chain[chain.length - 1] : null;
        }
        return last instanceof ParentCloseHandler link && link.parent == input;
    }

    // Checks whether two streams belong to the same ParentCloseHandler derivation chain (one is an
    // ancestor of the other or both share an ancestor), scanning closeHandlers safely under
    // closeRegistrationLock() and descending through CloseHandlerGroup wrappers with cycle detection.
    static boolean shareParentChain(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> a, final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> b) {
        if (a == null || b == null) {
            return false;
        }
        if (a == b) {
            return true;
        }

        final Runnable[] aHandlers = snapshotCloseHandlers(a);
        final Runnable[] bHandlers = snapshotCloseHandlers(b);
        if (aHandlers.length == 0 && bHandlers.length == 0) {
            return false;
        }

        final Set<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> ancestorsA = Collections.newSetFromMap(new IdentityHashMap<>());
        final Deque<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> stack = new ArrayDeque<>();
        final Deque<Runnable[]> groups = new ArrayDeque<>();
        final Set<CloseHandlerGroup> seenGroups = Collections.newSetFromMap(new IdentityHashMap<>());

        ancestorsA.add(a);
        if (aHandlers.length > 0) {
            groups.push(aHandlers);
            if (collectParents(groups, seenGroups, ancestorsA, stack, b)) {
                return true;
            }
        }
        while (!stack.isEmpty()) {
            final Runnable[] handlers = snapshotCloseHandlers(stack.pop());
            if (handlers.length > 0) {
                groups.push(handlers);
                if (collectParents(groups, seenGroups, ancestorsA, stack, b)) {
                    return true;
                }
            }
        }

        if (bHandlers.length == 0) {
            return false;
        }

        final Set<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> visitedB = Collections.newSetFromMap(new IdentityHashMap<>());
        visitedB.add(b);
        seenGroups.clear();
        groups.push(bHandlers);
        if (findSharedParent(groups, seenGroups, visitedB, stack, ancestorsA)) {
            return true;
        }
        while (!stack.isEmpty()) {
            final Runnable[] handlers = snapshotCloseHandlers(stack.pop());
            if (handlers.length > 0) {
                groups.push(handlers);
                if (findSharedParent(groups, seenGroups, visitedB, stack, ancestorsA)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static RegistrationLock tryCloseRegistrationLock(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> stream) {
        Object state = stream.closeState;
        if (state == null) {
            final RegistrationLock lock = new RegistrationLock(null);
            state = CLOSE_STATE.compareAndExchange(stream, null, lock);
            if (state == null) {
                return lock;
            }
        }
        return state instanceof RegistrationLock lock ? lock : null;
    }

    private static Runnable[] snapshotCloseHandlers(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> stream) {
        final Object state = stream.closeState;
        if (state == null) {
            // ParentCloseHandler is only attached during stream construction, never by onClose().
            if (stream.closeHandlers == null) {
                return EMPTY_HANDLERS;
            }
            final RegistrationLock lock = tryCloseRegistrationLock(stream);
            if (lock == null) {
                return EMPTY_HANDLERS;
            }
            synchronized (lock) {
                return stream.isClosed() || isEmptyCloseHandlers(stream.closeHandlers) ? EMPTY_HANDLERS : stream.closeHandlers.toArray(EMPTY_HANDLERS);
            }
        } else if (state instanceof RegistrationLock lock) {
            synchronized (lock) {
                return stream.isClosed() || isEmptyCloseHandlers(stream.closeHandlers) ? EMPTY_HANDLERS : stream.closeHandlers.toArray(EMPTY_HANDLERS);
            }
        }
        return EMPTY_HANDLERS;
    }

    private static boolean collectParents(final Deque<Runnable[]> groups, final Set<CloseHandlerGroup> seenGroups,
            final Set<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> visited, final Deque<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> stack,
            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> target) {
        while (!groups.isEmpty()) {
            for (final Runnable handler : groups.pop()) {
                if (handler instanceof ParentCloseHandler link) {
                    final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> parent = link.parent;
                    if (parent == target) {
                        return true;
                    }
                    if (parent != null && visited.add(parent)) {
                        stack.push(parent);
                    }
                } else if (handler instanceof CloseHandlerGroup group && seenGroups.add(group)) {
                    final Runnable[] nested = group.handlers;
                    if (nested != null && nested.length > 0) {
                        groups.push(nested);
                    }
                }
            }
        }
        return false;
    }

    private static boolean findSharedParent(final Deque<Runnable[]> groups, final Set<CloseHandlerGroup> seenGroups,
            final Set<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> visited, final Deque<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> stack,
            final Set<StreamBase<?, ?, ?, ?, ?, ?, ?, ?>> ancestorsA) {
        while (!groups.isEmpty()) {
            for (final Runnable handler : groups.pop()) {
                if (handler instanceof ParentCloseHandler link) {
                    final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> parent = link.parent;
                    if (parent != null) {
                        if (ancestorsA.contains(parent)) {
                            return true;
                        }
                        if (visited.add(parent)) {
                            stack.push(parent);
                        }
                    }
                } else if (handler instanceof CloseHandlerGroup group && seenGroups.add(group)) {
                    final Runnable[] nested = group.handlers;
                    if (nested != null && nested.length > 0) {
                        groups.push(nested);
                    }
                }
            }
        }
        return false;
    }

    // Until the first read, a negative state counts adjacent unshared predecessors.
    // Six or more predicates share a block. Short runs avoid the extra allocation.
    static final byte GROUP_READY = -5;
    static final byte GROUP_BUFFERED = GROUP_READY - 1;

    // Flatten the chain once at first use. Keep one rejection count per predicate
    // so a close takes effect after the same 1,024 misses as in ordinary iteration.
    // Each counter resets on a match, on failure or at the next close check.
    abstract static class PredicateBlock<F> {
        private final Object[] stages;
        private final short[] skipped;

        PredicateBlock(final F last, final java.util.function.UnaryOperator<F> previous) {
            int size = 1;
            for (F stage = previous.apply(last); stage != null; stage = previous.apply(stage)) {
                size++;
            }

            stages = new Object[size];
            skipped = new short[size];
            F stage = last;
            for (int i = size - 1; i >= 0; i--) {
                stages[i] = stage;
                stage = previous.apply(stage);
            }
        }

        @SuppressWarnings("unchecked")
        F get(final int position) {
            return (F) stages[position];
        }

        int size() {
            return stages.length;
        }

        void accepted(final int position) {
            skipped[position] = 0;
        }

        boolean checkClose(final int position) {
            if (++skipped[position] < SCAN_CLOSED_CHECK_INTERVAL) {
                return false;
            }

            skipped[position] = 0;
            return true;
        }

        void reset() {
            java.util.Arrays.fill(skipped, (short) 0);
        }
    }

    // These internal views let every primitive specialization share the same bound
    // arithmetic while keeping element traversal unboxed.
    interface BoundCursor extends SelectedInput {
        @Override
        default Iterator<?> selectedInput() {
            return (this instanceof SkipCursor skip ? skip.exhausted() : pending() == 0) ? null : input();
        }

        StreamBase<?, ?, ?, ?, ?, ?, ?, ?> parent();

        IteratorEx<?> input();

        long pending();

        // Probe only at existing batch boundaries. A whole compact run is already
        // available without reading the next backing-map entry or invoking callbacks.
        default int skipBufferedInput(final long limit) {
            return input() instanceof SymmetricDifferenceCursor<?> runs ? runs.consumeBuffered(limit) : 0;
        }
    }

    interface LimitCursor extends BoundCursor {
    }

    interface SkipCursor extends BoundCursor {
        // pending() reports -1 during a skip as well as after reaching the end.
        // During the operation the input can still lead to an active lazy stage.
        boolean exhausted();

        void markSkipping(boolean active);

        // Capability queries can open a deferred input or choose a fallback.
        // The supplier must see the same pending prefix as during an actual skip.
        default <I extends IteratorEx<?>> boolean probe(final I source, final java.util.function.Predicate<I> capability) {
            markSkipping(true);
            try {
                return capability.test(source);
            } finally {
                markSkipping(false);
            }
        }

        SkipCursor previousPart();

        void prepend(SkipCursor first);

        boolean skipPart(StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner, long length, boolean bulk);

        void retryAfter(long before);
    }

    // Read existing cursor identities only. Calling iteratorEx() would expose the cursor
    // and a deferred stream must not be opened to decide whether to join two stages.
    private IteratorEx<?> boundInput() {
        return switch (this) {
            case IteratorStream<?> stream -> stream.elements;
            case IteratorByteStream stream -> stream.elements;
            case IteratorCharStream stream -> stream.elements;
            case IteratorShortStream stream -> stream.elements;
            case IteratorIntStream stream -> stream.elements;
            case IteratorLongStream stream -> stream.elements;
            case IteratorFloatStream stream -> stream.elements;
            case IteratorDoubleStream stream -> stream.elements;
            default -> null;
        };
    }

    // A run of already combined limits or skips can have several stream owners.
    // Follow only those neighboring stages that share the exact same input cursor.
    private static boolean followsBound(final BoundCursor current, final BoundCursor previous) {
        StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner = current.parent();
        while (!owner.directlyFollows(previous.parent())) {
            if (!(owner.boundInput() instanceof BoundCursor prior) || prior.input() != current.input() || !owner.directlyFollows(prior.parent())) {
                return false;
            }
            owner = prior.parent();
        }
        return true;
    }

    // Combine skip(p).limit(b).skip(q) only when adding another limit. This keeps
    // the final physical prefix separate from any terminal skip reported by count().
    // The new limit retains at most b - q elements. If an earlier cap is already
    // tighter, it also preserves an exhausted or one-element boundary.
    static long beforeLimit(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner, final IteratorEx<?> cursor, final long requested) {
        if (owner.closeHandlers != null && cursor instanceof SkipCursor end && end.input() instanceof LimitCursor middle
                && middle.input() instanceof SkipCursor start && end.pending() > 0 && start.pending() > 0 && owner.directlyFollows(end.parent())
                && followsBound(end, middle) && followsBound(middle, start) && start.pending() <= Long.MAX_VALUE - end.pending()
                && (middle.pending() - end.pending() > 1
                        || start.input() instanceof LimitCursor first && first.pending() - start.pending() <= middle.pending())) {
            // The last skip has exactly one downstream consumer and its cursor has
            // never been handed out. Keep the operation lazy while reusing this cursor.
            final long remaining = middle.pending() - end.pending();
            end.prepend(start);
            // A zero cap must still perform its prefix. A cap of one reserves its
            // final element before a source callback, which can affect nested reads.
            return remaining > 1 ? Math.min(requested, remaining) : requested;
        }
        return requested;
    }

    static void skipParts(final SkipCursor cursor, final long pending, final boolean bulk) {
        final SkipCursor previous = cursor.previousPart();
        final long length = previous.pending();
        try {
            if (length == 0 || skipPrefixes(cursor, previous, bulk)) {
                cursor.skipPart(cursor.parent(), pending - length, bulk);
            }
        } catch (final Throwable failure) {
            cursor.retryAfter(pending);
            throw failure;
        }
    }

    // Each skip records the cumulative distance through its prefix. Replay the
    // original seek and cancellation boundaries, using a stack only for longer chains.
    private static boolean skipPrefixes(final SkipCursor cursor, final SkipCursor last, final boolean bulk) {
        if (last.previousPart() == null || last.previousPart().pending() == 0) {
            return cursor.skipPart(last.parent(), last.pending(), bulk);
        }

        int size = 1;
        for (SkipCursor part = last.previousPart(); part != null && part.pending() > 0; part = part.previousPart()) {
            size++;
        }

        final SkipCursor[] parts = new SkipCursor[size];
        SkipCursor part = last;
        for (int i = size - 1; i >= 0; i--) {
            parts[i] = part;
            part = part.previousPart();
        }

        long skipped = 0;
        for (final SkipCursor prefix : parts) {
            final long next = prefix.pending();
            if (!cursor.skipPart(prefix.parent(), next - skipped, bulk)) {
                return false;
            }
            skipped = next;
        }
        return true;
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
        if (closeHandlers instanceof LocalArrayDeque<?> local) {
            return local.isEmpty() || local.size() == 1 && local.peekFirst() == EMPTY_CLOSE_HANDLER;
        }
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

        return CloseHandlerGroup.withJdbcRows(new CloseSources(s, null), s.jdbcRows());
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
            return new CloseSources(a, b);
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
        final LocalRunnable closeSources = new CloseSources(c);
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

        final boolean hasInheritedHandlers = !isEmptyCloseHandlers(closeHandlers);
        if (hasInheritedHandlers && !closeNewHandlerFirst && closeHandlers instanceof LocalArrayDeque<?> && closeHandlers.size() <= 2) {
            // Only shared one-shot handlers can move across a snapshot boundary.
            // Pair one with the parent link, or store two and the new link as a
            // single group so the next derived stage can reuse that group.
            final LocalRunnable first = closeHandlers.peekFirst();
            if (canShareCloseHandler(first)) {
                if (closeHandlers.size() == 1 && (first instanceof CloseHandlerGroup || newCloseHandlerToAdd instanceof ParentCloseHandler)) {
                    final Deque<LocalRunnable> pair = new LocalArrayDeque<>(2);
                    pair.add(first);
                    pair.add(newCloseHandler(newCloseHandlerToAdd));
                    return pair;
                }
                final LocalRunnable second = closeHandlers.peekLast();
                if (newCloseHandlerToAdd instanceof ParentCloseHandler link && (second instanceof ParentCloseHandler || second instanceof RunOnceHandler)) {
                    return LocalArrayDeque.of(new CloseHandlerGroup(first, second, link));
                }
            }
        }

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

    private static boolean canShareCloseHandler(final LocalRunnable handler) {
        return handler instanceof ParentCloseHandler || handler instanceof CloseHandlerGroup || handler instanceof RunOnceHandler;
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

    /**
     * Creates the shared supplier and close handler used by the {@code defer} factories.
     * Traversal invokes the supplier at most once and caches its result or failure.
     * Closing an unopened stream leaves the supplier uncalled.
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
                appendWorkerFailure(errorHolder.value(), e);
            }
        }
    }

    // A supplier, resource or exception mapper may reuse the same failure on every call. Check by
    // identity while holding the same lock as Throwable.addSuppressed(), without invoking user equals().
    static void addSuppressedIfDistinct(final Throwable primary, final Throwable suppressed) {
        if (suppressed == null || primary == suppressed) {
            return;
        }

        // A nested terminal may be adding to an enclosing close batch's primary.
        // Use its identity tracker so the outer batch notices newly suppressed failures.
        CloseFailures.add(CloseFailures.add(null, primary), suppressed);
    }

    // Each failed task or interrupted wait is a separate event. Keep aggregation linear even
    // when many workers fail together, without copying the accumulated list for each event.
    private static void appendWorkerFailure(final Throwable primary, final Throwable suppressed) {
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

    // Reading a row's length works for both primitive and reference arrays without boxing any element.
    private static int rowLength(final Object row) {
        return row == null ? 0 : Array.getLength(row);
    }

    /**
     * Column-major walk of an unpadded matrix. The declared count is fixed at construction, but a row is fetched
     * at the time of each read so that replacing it with an equally long row remains visible.
     */
    static final class VerticalCursor<A> {
        private A[] rows;
        private final int width;
        private final long size;
        private final int sparseCapacity;
        private long pending;
        private int[] active;
        private int activeCount;
        private int index;
        int column;
        long remaining;

        VerticalCursor(final A[] rows) {
            int longest = 0;
            int nonEmptyRows = 0;
            long count = 0;

            for (final A row : rows) {
                final int len = rowLength(row);
                if (len > 0) {
                    nonEmptyRows++;
                    longest = Math.max(longest, len);
                    count += len;
                }
            }

            this.rows = count == 0 ? null : rows;
            width = longest;
            size = count;
            remaining = count;
            // Switch to a compact walk when a direct scan would check about four positions per value. Keep just
            // the live row indices. Null and empty rows never need a slot, even if most of the matrix is empty.
            sparseCapacity = ((long) rows.length * longest >>> 2) > count ? nonEmptyRows : 0;
        }

        boolean hasNext() {
            return remaining != 0;
        }

        A nextRow() {
            if (remaining == 0) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (pending != 0) {
                seek();
            }
            return readRow();
        }

        private A readRow() {
            if (sparseCapacity != 0) {
                return nextSparseRow();
            }

            final int initialColumn = column;
            while (true) {
                if (index == rows.length) {
                    if (column != initialColumn) {
                        throw shortened();
                    }
                    index = 0;
                    column++;
                }

                final A row = rows[index++];
                if (column < rowLength(row)) {
                    if (--remaining == 0) {
                        rows = null;
                    }
                    return row;
                }
            }
        }

        private A nextSparseRow() {
            final int rowIndex;
            if (activeCount == 1) {
                // After all shorter rows have ended, each remaining column has one value.
                column++;
                rowIndex = index;
            } else {
                if (index == activeCount) {
                    openSparseColumn();
                }
                rowIndex = active[index++];
                if (activeCount == 1) {
                    // Keep its row number directly. A later seek rebuilds the index from the original rows.
                    index = rowIndex;
                    active = null;
                }
            }

            final A row = rows[rowIndex];
            // A row can have been removed since this column opened.
            if (column >= rowLength(row)) {
                throw shortened();
            }
            if (--remaining == 0) {
                rows = null;
                active = null;
            }
            return row;
        }

        private void openSparseColumn() {
            if (activeCount == 0) {
                index = 0;
                if (active == null) {
                    active = new int[sparseCapacity];
                }
                for (int i = 0; i < rows.length; i++) {
                    if (column < rowLength(rows[i])) {
                        if (activeCount == active.length) {
                            // A previously empty row may have been replaced before the first traversal.
                            active = Arrays.copyOf(active, (int) Math.min(rows.length, 2L * active.length));
                        }
                        active[activeCount++] = i;
                    }
                }
            } else {
                column++;
                int kept = 0;
                for (int i = 0; i < activeCount; i++) {
                    if (column < rowLength(rows[active[i]])) {
                        active[kept++] = active[i];
                    }
                }
                activeCount = kept;
                index = 0;
            }

            if (activeCount == 0) {
                throw shortened();
            }
        }

        // A rectangular bulk read can copy columns directly. The first column can be partially consumed.
        static <T> boolean copyColumns(final VerticalCursor<T[]> cursor, final Object[] result) {
            if (cursor.size != (long) cursor.rows.length * cursor.width) {
                return false;
            }
            int pos = 0;
            for (int col = cursor.column; col < cursor.width; col++) {
                for (int i = col == cursor.column ? cursor.index : 0; i < cursor.rows.length; i++) {
                    final T[] row = cursor.rows[i];
                    if (row == null || col >= row.length) {
                        throw cursor.shortened();
                    }
                    result[pos++] = row[col];
                }
            }

            return true;
        }

        private java.util.ConcurrentModificationException shortened() {
            count();
            return new java.util.ConcurrentModificationException("Array rows shortened during vertical flatten");
        }

        long count() {
            final long n = remaining;
            remaining = 0;
            rows = null;
            active = null;
            return n;
        }

        void advance(final long n) {
            if (n <= 0 || remaining == 0) {
                return;
            }
            if (n >= remaining) {
                count();
                return;
            }

            remaining -= n;
            if (size == (long) rows.length * width) {
                final long target = size - remaining;
                column = (int) (target / rows.length);
                index = (int) (target % rows.length);
            } else {
                // Resolving a jagged position can allocate an index or encounter a shortened row. Defer
                // that work to nextRow so advance itself cannot partially consume a prefix on failure.
                pending += n;
            }
        }

        private void seek() {
            final long target = size - remaining;
            if (pending <= 4L * rows.length) {
                remaining += pending;
                pending = 0;
                while (size - remaining < target) {
                    readRow();
                }
            } else {
                // The first c columns contain sum(min(c, row.length)) elements. Locate the destination
                // column without enumerating a potentially multi-billion element skipped prefix.
                int lower = 0;
                int upper = width;
                long before = 0;
                while (lower + 1 < upper) {
                    final int mid = (lower + upper) >>> 1;
                    long sum = 0;
                    for (final A row : rows) {
                        sum += Math.min(mid, rowLength(row));
                    }
                    if (sum <= target) {
                        lower = mid;
                        before = sum;
                    } else {
                        upper = mid;
                    }
                }
                pending = 0;
                column = lower;
                index = 0;
                activeCount = 0;
                remaining = size - before;
                for (long i = before; i < target; i++) {
                    readRow();
                }
            }
        }
    }

    /** A padded matrix has a rectangular logical extent, even if some rows are null. */
    static final class PaddedCursor<A> {
        private A[] rows;
        private final boolean vertical;
        private final int lineLength;
        private int line;
        private int offset;
        int column;
        long remaining;

        PaddedCursor(final A[] rows, final boolean vertical) {
            this.vertical = vertical;
            int width = 0;
            for (final A row : rows) {
                width = Math.max(width, rowLength(row));
            }

            this.rows = width == 0 ? null : rows;
            lineLength = vertical ? rows.length : width;
            remaining = (long) rows.length * width;
        }

        boolean hasNext() {
            return remaining != 0;
        }

        A nextRow() {
            if (remaining == 0) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (offset == lineLength) {
                line++;
                offset = 0;
            }
            column = vertical ? line : offset;
            final A row = rows[vertical ? offset : line];
            offset++;
            if (--remaining == 0) {
                rows = null;
            }
            return row;
        }

        void advance(final long n) {
            if (n > 0) {
                if (n >= remaining) {
                    count();
                } else {
                    final long target = offset + n;
                    line += (int) (target / lineLength);
                    offset = (int) (target % lineLength);
                    remaining -= n;
                }
            }
        }

        long count() {
            final long n = remaining;
            remaining = 0;
            rows = null;
            return n;
        }

        // Fill a horizontal object list one row at a time without staging a second full array.
        static <T> void appendRows(final PaddedCursor<T[]> cursor, final List<T> result, final T pad) {
            for (int i = cursor.line; i < cursor.rows.length; i++) {
                final T[] row = cursor.rows[i];
                int j = i == cursor.line ? cursor.offset : 0;
                final int end = Math.min(N.len(row), cursor.lineLength);
                for (; j < end; j++) {
                    result.add(row[j]);
                }
                for (; j < cursor.lineLength; j++) {
                    result.add(pad);
                }
            }
        }

        // The destination is a freshly allocated, exactly sized array. Leave the default-valued gaps alone.
        void copyRows(final Object result, final IntBiConsumer pad) {
            int pos = 0;
            for (int rowIndex = line; rowIndex < rows.length; rowIndex++) {
                final A row = rows[rowIndex];
                final int first = rowIndex == line ? offset : 0;
                final int copied = Math.max(0, Math.min(rowLength(row), lineLength) - first);
                if (copied != 0) {
                    System.arraycopy(row, first, result, pos, copied);
                }
                final int end = pos + (lineLength - first);
                if (pad != null && pos + copied < end) {
                    pad.accept(pos + copied, end);
                }
                pos = end;
            }
        }
    }

    static CharIteratorEx iterate(final CharStream s) {
        return s == null ? CharIteratorEx.empty() : s.iteratorForPipeline();
    }

    static ByteIteratorEx iterate(final ByteStream s) {
        return s == null ? ByteIteratorEx.empty() : s.iteratorForPipeline();
    }

    static ShortIteratorEx iterate(final ShortStream s) {
        return s == null ? ShortIteratorEx.empty() : s.iteratorForPipeline();
    }

    static IntIteratorEx iterate(final IntStream s) {
        return s == null ? IntIteratorEx.empty() : s.iteratorForPipeline();
    }

    static LongIteratorEx iterate(final LongStream s) {
        return s == null ? LongIteratorEx.empty() : s.iteratorForPipeline();
    }

    static FloatIteratorEx iterate(final FloatStream s) {
        return s == null ? FloatIteratorEx.empty() : s.iteratorForPipeline();
    }

    static DoubleIteratorEx iterate(final DoubleStream s) {
        return s == null ? DoubleIteratorEx.empty() : s.iteratorForPipeline();
    }

    static <T> ObjIteratorEx<T> iterate(final Stream<? extends T> s) {
        return s == null ? ObjIteratorEx.empty() : (ObjIteratorEx<T>) s.iteratorForPipeline();
    }

    private static <S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I> I iterateClosingOnFailureImpl(final S s,
            final Function<? super S, ? extends I> iteratorExtractor, final Collection<? extends Runnable> closeHandlers) {
        try {
            return iteratorExtractor.apply(s);
        } catch (final Throwable e) {
            final CloseFailures failures = CloseFailures.add(null, e);
            if (s != null && !s.isClosed()) {
                closeOpenedSource(s, failures);
            }

            if (!isEmptyCloseHandlers(closeHandlers)) {
                try {
                    close(closeHandlers);
                } catch (final Throwable ce) {
                    CloseFailures.add(failures, ce);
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

    static <T> ObjIteratorEx<T>[] iterateAll(final Collection<? extends Stream<? extends T>> streams) {
        // Zip already owns a list snapshot. For other collections keep exactly the order
        // in which the sources are opened so cleanup closes the correct prefix.
        final List<? extends Stream<? extends T>> sources = streams instanceof List<? extends Stream<? extends T>> list ? list
                : Stream.snapshotZipStreams(streams);
        @SuppressWarnings("unchecked")
        final ObjIteratorEx<T>[] inputs = (ObjIteratorEx<T>[]) new ObjIteratorEx<?>[sources.size()];
        return iterateAll(sources, inputs, StreamBase::iterate);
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
        } catch (final Throwable e) {
            final CloseFailures failures = CloseFailures.add(null, e);
            for (int i = 0; i < opened; i++) {
                closeOpenedSource(sources.get(i), failures);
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

    // Collection.size() may saturate at Integer.MAX_VALUE. Do not reserve a whole tree
    // before the collection has even yielded its first pair.
    static final int MAX_INITIAL_MERGE_PAIRS = 1024;

    // A compact list may represent billions of absent inputs. Non-null duplicates still
    // have distinct positions in the merge tree and must participate in comparisons.
    static boolean onlyNullCopies(final Collection<?> sources) {
        final List<?> copies = InternalUtil.copiesList(sources);
        return copies != null && !copies.isEmpty() && copies.getFirst() == null;
    }

    /**
     * Builds the same balanced tree of adjacent pairs for object and primitive streams.
     * An odd tail stays outside the working list until it has a partner. It can be an
     * unopened input (including null) or a previously built subtree that we already own.
     */
    static <S extends AutoCloseable> S mergeBalanced(final Collection<? extends S> sources, final BinaryOperator<S> merge) {
        if (N.isEmpty(sources) || onlyNullCopies(sources)) {
            return null;
        }

        final Iterator<? extends S> iter = sources.iterator();
        final int size = sources.size();
        if (size == 1) {
            return iter.next();
        }
        if (size == 2) {
            return mergePair(iter, merge);
        }

        final int pairs = size >>> 1;
        final ArrayList<S> level = new ArrayList<>(Math.min(pairs, MAX_INITIAL_MERGE_PAIRS));
        int width = 0;
        int written = 0;
        S tail = null;
        boolean hasTail = (size & 1) != 0;
        boolean ownsTail = false;

        try {
            for (; width < pairs; width++) {
                level.ensureCapacity(width + 1);
                level.add(mergePair(iter, merge));
            }
            if (hasTail) {
                tail = iter.next();
            }

            // Each pair owns its two children. Replace the consumed prefix in place, retaining
            // only the current roots for cleanup. A tie resolved to the left keeps encounter order.
            while (width > 1 || hasTail) {
                for (int i = 1; i < width; i += 2) {
                    level.set(written, merge.apply(level.get(i - 1), level.get(i)));
                    written++;
                }

                if ((width & 1) != 0) {
                    final S last = level.get(width - 1);
                    if (hasTail) {
                        level.set(written, merge.apply(last, tail));
                        written++;
                        tail = null;
                        hasTail = false;
                        ownsTail = false;
                    } else {
                        tail = last;
                        hasTail = true;
                        ownsTail = true;
                    }
                }

                width = written;
                written = 0;
            }
            return level.get(0);
        } catch (final Throwable failure) {
            final CloseFailures failures = CloseFailures.add(null, failure);
            // Roll back in reverse construction order. The first written roots own the first
            // 2 * written old entries. Never close an unpaired caller input that was not opened.
            for (int i = written - 1; i >= 0; i--) {
                closeOpenedSource(level.get(i), failures);
            }
            for (int i = width - 1; i >= written * 2; i--) {
                closeOpenedSource(level.get(i), failures);
            }
            if (ownsTail) {
                closeOpenedSource(tail, failures);
            }
            throw failure;
        }
    }

    private static <S extends AutoCloseable> S mergePair(final Iterator<? extends S> inputs, final BinaryOperator<S> merge) {
        final S left = inputs.next();
        final S right;
        try {
            right = inputs.next();
        } catch (final Throwable failure) {
            closeOpenedSource(left, failure);
            throw failure;
        }
        return merge.apply(left, right);
    }

    private static void closeOpenedSource(final AutoCloseable input, final CloseFailures failures) {
        if (input != null) {
            try {
                input.close();
            } catch (final Throwable cleanup) {
                if (cleanup instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                CloseFailures.add(failures, cleanup);
            }
        }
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
        closeOpenedSource(source, CloseFailures.add(null, e));
    }

    static void closeOpenedSources(final Iterable<? extends AutoCloseable> sources, final Throwable e) {
        final CloseFailures failures = CloseFailures.add(null, e);
        for (final AutoCloseable source : sources) {
            closeOpenedSource(source, failures);
        }
    }

    /**
     * Opens {@code a} then {@code b}. If a later open or the zipper throws, only sources whose
     * iterate supplier returned are closed so an unopened sibling stays usable.
     */
    static <IA, IB, RS> RS closingOpenedSources(final AutoCloseable a, final AutoCloseable b, final Supplier<IA> iterateA, final Supplier<IB> iterateB,
            final BiFunction<? super IA, ? super IB, RS> zipper) {
        // Track "the supplier returned" separately from "the iterator is non-null": a source that has
        // been opened must be closed even if its iterate() happened to hand back null.
        boolean openedA = false;
        boolean openedB = false;

        try {
            final IA ia = iterateA.get();
            openedA = true;
            final IB ib = iterateB.get();
            openedB = true;
            return zipper.apply(ia, ib);
        } catch (final Throwable e) {
            final CloseFailures failures = CloseFailures.add(null, e);
            if (openedA) {
                closeOpenedSource(a, failures);
            }

            if (openedB) {
                closeOpenedSource(b, failures);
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
        // See the two-source overload: opened-ness is tracked separately from iterator nullness.
        boolean openedA = false;
        boolean openedB = false;
        boolean openedC = false;

        try {
            final IA ia = iterateA.get();
            openedA = true;
            final IB ib = iterateB.get();
            openedB = true;
            final IC ic = iterateC.get();
            openedC = true;
            return zipper.apply(ia, ib, ic);
        } catch (final Throwable e) {
            final CloseFailures failures = CloseFailures.add(null, e);
            if (openedA) {
                closeOpenedSource(a, failures);
            }

            if (openedB) {
                closeOpenedSource(b, failures);
            }

            if (openedC) {
                closeOpenedSource(c, failures);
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
        return InternalUtil.countSlidingWindows(remaining, windowSize, increment, 0);
    }

    /**
     * Counts the remaining windows after an overlapping window has retained a prefix.
     *
     * @param remaining unread elements after the preceding gap
     * @param windowSize positive window size
     * @param increment positive distance between window starts
     * @param bufferedPrefix number of elements retained for the next window
     * @return the remaining window count
     * @see InternalUtil#countSlidingWindows(long, int, int, int)
     */
    static long countSlidingWindows(final long remaining, final int windowSize, final int increment, final int bufferedPrefix) {
        return InternalUtil.countSlidingWindows(remaining, windowSize, increment, bufferedPrefix);
    }

    static long countWideWindows(final ObjIteratorEx<?> input, final BigInteger remaining, final long first, final long increment, final long skipped,
            final long cap) {
        // Validate before consuming so manual iteration can resume after a genuine overflow.
        final BigInteger count = InternalUtil.countSlidingWindows(remaining, first, increment);
        final long total = InternalUtil.countAfterSkipping(count, skipped, cap);
        input.countForTerminal(0, 0);
        return total;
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

        appendWorkerFailure(primary, secondary);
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
                closeOpenedSources(streams, failure);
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
     * @param futureList private, mutable list of tasks in submission order. Each slot is cleared as the task is consumed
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
     * @param futureList private, mutable list of tasks in submission order. Each slot is cleared as the task is consumed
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
            // A completed future holds on to its result. Detach it so the combiner can release partial
            // containers incrementally, while still waiting for every submitted task even on failure.
            for (int i = 0; i < futureList.size(); i++) {
                final ContinuableFuture<R> future = futureList.set(i, null);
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

    /**
     * Consumes the private, mutable task list in submission order, clearing each slot as the result
     * becomes available. Combining may overlap later workers, which must all finish before close.
     */
    static <R> R completeAndCollectResult(final List<ContinuableFuture<R>> futureList, final Holder<Throwable> eHolder, final Supplier<R> supplier,
            final BiConsumer<R, R> combiner, @SuppressWarnings("rawtypes") final BaseStream stream, final AsyncExecutor specifiedAsyncExecutor,
            final AsyncExecutor asyncExecutorToUse) {
        R container = null;
        boolean hasContainer = false;
        Throwable finisherFailure = null;
        Throwable completionFailure = null;
        boolean interrupted = false;

        try {
            // A completed future holds on to its result. Detach it so the combiner can release partial
            // containers incrementally, while still waiting for every submitted task even on failure.
            for (int i = 0; i < futureList.size(); i++) {
                final ContinuableFuture<R> future = futureList.set(i, null);
                R result = null;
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

                if (completionFailure == null && eHolder.value() == null) {
                    try {
                        if (!hasContainer) {
                            container = result;
                            hasContainer = true;
                        } else {
                            combiner.accept(container, result);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // Combining overlaps later workers. Stop them and rethrow this callback failure
                        // unchanged, just as for the supplier and accumulator.
                        setError(eHolder, e);
                    }
                }
            }

            if (!hasContainer && completionFailure == null && eHolder.value() == null) {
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

    /**
     * Merges worker results in submission order, consuming the private list of maps as it goes.
     * This lets the old hash tables be reclaimed while the result grows. The maps themselves can
     * belong to the caller's factory and must never be cleared.
     */
    static <K, V, M extends Map<K, V>> M finishMappedResults(final List<M> partialMaps, final BinaryOperator<V> mergeFunction,
            final Supplier<? extends M> mapFactory) {
        M result = null;

        for (int i = 0; i < partialMaps.size(); i++) {
            final M partial = partialMaps.set(i, null);

            if (partial == null) {
                continue;
            }

            if (result == null || result.isEmpty()) {
                result = partial;
            } else if (!partial.isEmpty()) {
                for (final Map.Entry<K, V> entry : partial.entrySet()) {
                    Collectors.merge(result, entry.getKey(), entry.getValue(), mergeFunction);
                }
            }
        }

        return result != null ? result : N.requireNonNull(mapFactory.get(), "mapFactory returned null");
    }

    /**
     * Consumes the private list of worker maps in submission order, then finishes each group once.
     * The first nonempty worker map becomes the output, retaining the map factory's key semantics.
     */
    @SuppressWarnings("unchecked")
    static <K, D, M extends Map<K, D>> M finishGroupedMaps(final List<Map<K, Object>> partialMaps, final BinaryOperator<Object> combiner,
            final boolean identityFinish, final Function<Object, D> finisher, final Supplier<? extends M> mapFactory) {
        Map<K, Object> result = null;

        for (int i = 0; i < partialMaps.size(); i++) {
            final Map<K, Object> partial = partialMaps.set(i, null);

            if (partial == null) {
                continue;
            }

            if (result == null || result.isEmpty()) {
                result = partial;
            } else if (!partial.isEmpty()) {
                for (final Map.Entry<K, Object> entry : partial.entrySet()) {
                    final K key = entry.getKey();
                    final Object value = entry.getValue();
                    final Object existing = result.get(key);

                    // A factory can prepopulate keys with null. Keep those placeholders until a worker
                    // supplies a real container, and never hand a placeholder to the combiner.
                    if (existing == null) {
                        if (value != null || !result.containsKey(key)) {
                            result.put(key, value);
                        }
                    } else if (value != null) {
                        result.put(key, combiner.apply(existing, value));
                    }
                }
            }
        }

        if (result == null) {
            result = (Map<K, Object>) Collectors.checkStreamGroupMap(mapFactory.get());
        }

        if (!identityFinish) {
            Collectors.replaceAll(result, (key, value) -> finisher.apply(value));
        }

        return (M) result;
    }

    static int calculateBufferedSize(final int length, final int readThreadNum) {
        final int min = (int) Math.min(MAX_BUFFERED_SIZE, Math.max((long) readThreadNum * 16, 16L));
        final int sizeForIterators = (int) Math.min(MAX_BUFFERED_SIZE, (long) length * DEFAULT_BUFFERED_SIZE_PER_ITERATOR);
        return N.max(sizeForIterators, min);
    }

    /**
     * The reader owns the position in a mapped array. Close detaches the cursor and signals
     * it without resetting the position. If an upstream or mapper callback closes the stream,
     * the reader sees that after the callback. A concurrent close cannot leave a late array or
     * the mapper attached to the stream. Only scans of consecutive empty results need the
     * periodic volatile read, because those pulls never return control to the consumer.
     */
    static final class MappedArrayCursor<I extends Iterator<?>, M, A> {
        final I input;
        final M mapper;
        volatile boolean closeRequested;
        // A nested read during refill could replace an array whose tail has yet to be returned.
        boolean refilling;
        int index;
        private int length;
        private A array;

        MappedArrayCursor(final I input, final M mapper) {
            this.input = input;
            this.mapper = mapper;
        }

        boolean hasNext() {
            return index < length;
        }

        boolean install(final A next, final int size) {
            if (size == 0) {
                return false;
            }

            array = next;
            length = size;
            index = 0;
            return true;
        }

        // Probe through the owner so every input is mapped exactly once. Already mapped arrays
        // have no remaining callbacks, so their unread portion contributes its length in one step.
        long countRemaining(final Iterator<?> owner) {
            long result = 0;
            while (owner.hasNext()) {
                result += length - index;
                index = length;
                array = null;
            }
            return result;
        }

        // The caller snapshots the index first. Release the array on its last element,
        // even when no later hasNext() follows.
        A takeArray() {
            final A result = array;
            if (++index == length) {
                array = null;
            }
            return result;
        }
    }

    // Primitive-to-object array mapping keeps the unboxed read in a stateless function.
    // Release both the input and its mapper at EOF or close, even if the iterator is retained.
    static final class ObjectArrayIterator<T, I extends IteratorEx<?>, M> extends ObjIteratorEx<T> {
        private final TriFunction<I, M, ObjectArrayIterator<T, I, M>, T[]> read;
        private I input;
        private M mapper;
        private T[] cur;
        private int index;
        private int length;
        private boolean refilling;
        // Even a sequence of nonempty arrays must observe cross-thread cancellation promptly.
        volatile boolean closed;

        ObjectArrayIterator(final I input, final M mapper, final TriFunction<I, M, ObjectArrayIterator<T, I, M>, T[]> read) {
            this.input = input;
            this.mapper = mapper;
            this.read = read;
        }

        @Override
        public boolean hasNext() {
            if (closed) {
                return false;
            }
            if (index < length) {
                return true;
            }

            checkSelection(refilling);
            refilling = true;
            try {
                final I source = input;
                final M fn = mapper;
                if (closed || source == null || fn == null) {
                    return false;
                }

                while (source.hasNext() && !closed) {
                    final T[] mapped = read.apply(source, fn, this);
                    if (N.notEmpty(mapped)) {
                        cur = mapped;
                        length = mapped.length;
                        index = 0;
                        // The mapper or another thread can close the pipeline before installation.
                        if (closed) {
                            cur = null;
                            return false;
                        }
                        return true;
                    }
                    if (closed) {
                        return false;
                    }
                }

                closeResource();
                return false;
            } finally {
                refilling = false;
            }
        }

        @Override
        public T next() {
            if (index >= length && !hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final T[] values = cur;
            final int i = index;
            if (closed || values == null || i >= length) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (++index == length) {
                cur = null;
            }
            return values[i];
        }

        @Override
        public long count() {
            long total = 0;
            while (hasNext()) {
                if (cur == null) {
                    break;
                }
                total = Math.addExact(total, length - index);
                index = length;
                cur = null;
            }
            return total;
        }

        @Override
        public void closeResource() {
            closed = true;
            input = null;
            mapper = null;
            cur = null;
        }
    }

    // The enclosing deferred iterator invokes get() once and caches success or failure. Keep its factory
    // clearable so an iterator retained after a pre-traversal close cannot pin the callback or its input.
    static final class DeferredTransfer<S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>, I extends IteratorEx<?>> implements Supplier<I>, LocalRunnable {
        private final Function<S, I> iterator;
        private final I empty;
        private StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source;
        private Supplier<S> transfer;
        private S initialized;
        private boolean closed;

        DeferredTransfer(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source, final Supplier<S> transfer, final Function<S, I> iterator, final I empty) {
            this.source = source;
            this.transfer = transfer;
            this.iterator = iterator;
            this.empty = empty;
        }

        @Override
        public I get() {
            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> input;
            final Supplier<S> factory;

            synchronized (this) {
                if (closed) {
                    return empty;
                }

                input = source;
                factory = transfer;
                source = null;
                transfer = null;
            }

            // User code may close the result while constructing the transferred pipeline.
            // Never hold the publication lock across acquisition or cleanup.
            S result = null;
            final I cursor;

            try {
                result = factory.get();
                cursor = iterator.apply(result);
            } catch (final Throwable failure) {
                closeOpenedSource(result, failure);
                input.closeAfterFailure(failure);
                throw failure;
            }

            synchronized (this) {
                if (!closed) {
                    initialized = result;
                    return cursor;
                }
            }

            result.close(); // Close already ran, so this thread owns the late result.
            return empty;
        }

        @Override
        public void run() {
            final S result;

            synchronized (this) {
                closed = true;
                source = null;
                transfer = null;
                result = initialized;
                initialized = null;
            }

            if (result != null) {
                result.close();
            }
        }
    }

    // A transfer can add close handlers to the JDK view and then return an unrelated pipeline.
    // Closing only the backing abacus stream would bypass those handlers. Each from(...) adapter
    // owns its argument on entry, even if construction fails.
    static <I extends java.util.stream.BaseStream<?, ?>, O extends java.util.stream.BaseStream<?, ?>, R extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> R transferJdkInput(
            final I input, final Function<? super I, ? extends O> transfer, final Function<O, R> adapter, final String nullMessage) {
        O output = null;
        R result = null;

        try {
            output = N.requireNonNull(transfer.apply(input), nullMessage);
            result = adapter.apply(output);

            if (input != output) {
                result.onClose(input::close);
            }

            return result;
        } catch (final Throwable failure) {
            closeOpenedSource(result, failure);

            if (input != output) {
                closeOpenedSource(input, failure);
            }

            throw failure;
        }
    }

    /**
     * Owns a JDK stream while one reader either delegates a bulk terminal or obtains its iterator.
     * The original pipeline stays available for closing even after the reader finishes.
     */
    static final class JdkInput<S extends java.util.stream.BaseStream<?, ?>, I extends Iterator<?>> implements LocalRunnable {
        private final Throwables.ObjLongFunction<S, S, RuntimeException> skip;
        private final Function<S, I> open;
        private S original;
        private volatile S pipeline;
        private volatile I iterator;
        private long pendingSkip;
        private boolean acquiring;

        JdkInput(final S source, final Throwables.ObjLongFunction<S, S, RuntimeException> skip, final Function<S, I> open) {
            original = N.requireNonNull(source, "sequential returned null");
            pipeline = source;
            this.skip = skip;
            this.open = open;
        }

        boolean hasIterator() {
            return iterator != null;
        }

        boolean deferSkip(final long n) {
            if (iterator != null) {
                return false;
            }

            if (acquiring) {
                throw new IllegalStateException("Recursive JDK stream traversal");
            }

            // Chain two lazy skips if their combined distance cannot be represented.
            if (Long.MAX_VALUE - pendingSkip < n) {
                direct();
            }
            if (pipeline != null) {
                pendingSkip += n;
            }
            return true;
        }

        // Return null after iterator acquisition or exhaustion. On a failed bulk call the pipeline
        // remains in place so a retry observes the JDK stream's failure, not a spurious empty input.
        S direct() {
            final S current = pipeline;
            if (current == null) {
                return null;
            }
            if (acquiring) {
                throw new IllegalStateException("Recursive JDK stream traversal");
            }
            if (pendingSkip == 0) {
                return current;
            }

            acquiring = true;
            try {
                final S skipped = N.requireNonNull(skip.apply(current, pendingSkip), "skip returned null");
                pendingSkip = 0;
                return install(skipped, null) ? skipped : null;
            } finally {
                acquiring = false;
            }
        }

        private I openIterator() {
            final S source = direct();
            if (source == null) {
                return null;
            }

            acquiring = true;
            try {
                final I opened = N.requireNonNull(open.apply(source), "iterator returned null");
                return install(null, opened) ? opened : null;
            } finally {
                acquiring = false;
            }
        }

        // A user-defined skip or iterator method may block or close the wrapper from a callback.
        // Synchronize just the handoff so close can interrupt that work and no late result is retained.
        private synchronized boolean install(final S source, final I cursor) {
            if (original == null) {
                return false;
            }
            pipeline = source;
            iterator = cursor;
            return true;
        }

        boolean hasNext() {
            final I current = iterator;
            final I active = current == null ? openIterator() : current;
            if (active == null) {
                return false;
            }
            if (active.hasNext()) {
                return iterator == active;
            }

            iterator = null;
            return false;
        }

        I requireIterator() {
            final I current = iterator;
            return current == null ? requireOpen() : current;
        }

        private I requireOpen() {
            final I active = openIterator();
            if (active == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return active;
        }

        void finish() {
            pipeline = null;
            iterator = null;
        }

        @Override
        public void run() {
            final S closing;
            synchronized (this) {
                closing = original;
                original = null;
                finish();
            }
            if (closing != null) {
                closing.close();
            }
        }
    }

    /**
     * Shared read-ahead for byte and character inputs. One reader owns the cursor. Close
     * detaches the whole state before invoking user code so it can unblock a pending read.
     * The pending call has its own reference and cannot republish the input or buffer.
     */
    static final class InputCursor<S extends AutoCloseable, A> implements LocalRunnable {
        private static final int BLOCK_SIZE = 8192;

        private volatile S source;
        private volatile A data;
        int index;
        private int count;
        private boolean reading;
        private final boolean owned;
        private final IntFunction<A> allocate;
        private final Throwables.ToIntBiFunction<S, A, IOException> read;

        InputCursor(final S source, final boolean owned, final IntFunction<A> allocate, final Throwables.ToIntBiFunction<S, A, IOException> read) {
            this.source = source;
            this.owned = owned;
            this.allocate = allocate;
            this.read = read;
        }

        A nextBlock() {
            final A current = data;
            return current != null && index < count ? current : refill();
        }

        private A refill() {
            final S input = source;
            if (input == null || count < 0) {
                return null;
            }
            if (reading) {
                throw new IllegalStateException("Recursive input read");
            }
            final A current = data;
            final A destination = current == null ? allocateBuffer() : current;
            if (destination == null) {
                return null;
            }

            final int size;
            reading = true;
            try {
                size = read.applyAsInt(input, destination);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                reading = false;
            }

            if (source == null) {
                return null; // the read completed after close
            }
            if (size <= 0) {
                count = -1;
                data = null;
                if (!owned) {
                    source = null;
                }
                return null;
            }

            index = 0;
            count = size;
            return destination;
        }

        // Only initial allocation needs to coordinate with close. Neither read nor close
        // callbacks run under this lock, so a close can unblock a pending read.
        private synchronized A allocateBuffer() {
            if (source == null) {
                return null;
            }
            data = allocate.apply(BLOCK_SIZE);
            return data;
        }

        void advance(final long n, final long[] left) {
            long remaining = n;
            try {
                while (remaining > 0 && nextBlock() != null) {
                    final int step = (int) Math.min(remaining, count - index);
                    index += step;
                    remaining -= step;
                }
            } catch (final Throwable failure) {
                // A refill can fail after part of a step or split prefix was consumed.
                // Retrying the whole distance would discard part of the next block.
                if (left != null) {
                    left[0] = remaining;
                }
                throw failure;
            }

            if (remaining > 0 && left != null) {
                left[0] = ObjIteratorEx.END_OF_SOURCE;
            }
        }

        long count() {
            long result = 0;
            while (nextBlock() != null) {
                result += count - index;
                index = count;
            }
            return result;
        }

        // Keep the caller's read pattern, including partial reads, while avoiding repeated
        // growth copies. A single block needs only the exact result array.
        A readRemaining(final A empty) {
            A block = nextBlock();
            if (block == null) {
                return empty;
            }

            final int firstSize = count - index;
            final A first = allocate.apply(firstSize);
            System.arraycopy(block, index, first, 0, firstSize);
            index = count;
            block = nextBlock();
            if (block == null) {
                return first;
            }

            final List<A> fullBlocks = new ArrayList<>();
            A tail = allocate.apply(BLOCK_SIZE);
            int used = 0;
            long total = firstSize;
            do {
                final int length = count - index;
                total += length;
                if (total > Integer.MAX_VALUE - 8) {
                    throw new OutOfMemoryError("Required array size too large");
                }

                // One read fits in at most two adjacent blocks.
                final int copied = Math.min(length, BLOCK_SIZE - used);
                System.arraycopy(block, index, tail, used, copied);
                used += copied;
                if (copied < length) {
                    fullBlocks.add(tail);
                    tail = allocate.apply(BLOCK_SIZE);
                    used = length - copied;
                    System.arraycopy(block, index + copied, tail, 0, used);
                }
                index = count;
            } while ((block = nextBlock()) != null);

            final A result = allocate.apply((int) total);
            System.arraycopy(first, 0, result, 0, firstSize);
            int offset = firstSize;
            for (final A full : fullBlocks) {
                System.arraycopy(full, 0, result, offset, BLOCK_SIZE);
                offset += BLOCK_SIZE;
            }
            System.arraycopy(tail, 0, result, offset, used);
            return result;
        }

        @Override
        public void run() {
            final S input;
            synchronized (this) {
                input = source;
                data = null;
                source = null;
            }
            if (owned && input != null) {
                IOUtil.close(input);
            }
        }
    }

    /**
     * The nonempty window of a duplicate NIO buffer without an accessible backing array.
     * Only the reader moves the cursor. Closing, including from another thread, detaches the
     * view without disturbing a read already using its local reference.
     */
    static final class BufferWindow<B extends Buffer> implements LocalRunnable {
        // Close only drops this reference. A read racing with close may finish using the
        // duplicate, which does not own the caller's storage. No path reinstalls the view.
        // Worker cancellation is signalled by the enclosing stream, outside this hot loop.
        private B view;
        private final int end;
        private int cursor;

        BufferWindow(final B view) {
            this.view = view;
            cursor = view.position();
            end = view.limit();
        }

        B view() {
            return view;
        }

        B current() {
            final B current = view;
            if (current == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return current;
        }

        int position() {
            return cursor;
        }

        // CharBuffer.get can invoke a custom CharSequence, which may read through
        // the same cursor. Reserve the current position without detaching the last
        // character until the read succeeds. Close never reinstalls a view.
        int reservePosition() {
            if (cursor >= end) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return cursor++;
        }

        void finishRead(final int position, final boolean success) {
            if (!success && cursor == position + 1) {
                cursor = position; // Keep any later position already consumed by a nested call.
            }
            if (cursor == end) {
                view = null;
            }
        }

        void consumed() {
            if (++cursor == end) {
                view = null;
            }
        }

        void advance(final long n) {
            // A CharSequence callback can see an empty window while the last read is in flight.
            // A no-op must leave the view available if that read fails.
            if (n > 0 && view != null && cursor < end) {
                if (n >= end - cursor) {
                    view = null;
                } else {
                    cursor += (int) n;
                }
            }
        }

        int remaining() {
            return view == null ? 0 : end - cursor;
        }

        long count() {
            final int count = remaining();
            if (count > 0) {
                view = null;
            }
            return count;
        }

        @Override
        public void run() {
            view = null;
        }
    }

    // An infinite cycle can be counted through limit(n), but takeLast and skipLast still need an end.
    // Keep it distinct from a finite source of Long.MAX_VALUE (or more) elements.
    static final long UNBOUNDED_SIZE = -2;

    static long boundedRemaining(final long available, final long limit) {
        return available == UNBOUNDED_SIZE ? limit : Math.min(available, limit);
    }

    // The terminal operation owns this traversal even on failure. Only a retryable iterator
    // count needs to save the first round for replay.
    final <I extends IteratorEx<?>> long countFreshCycle(final long rounds, final long skipped, final long cap, final boolean prefix, final I input,
            final long sizeHint, final Consumer<? super I> readNext) {
        // The first demand for a reordered primitive closes its upstream. Only
        // after that callback can the period be counted without a traversal.
        final long knownSize;
        if (sizeHint == -1 && (!prefix || cap > 0) && openPrimitivePeriod(input)) {
            if (isClosed()) {
                return 0;
            }
            knownSize = ObjIteratorEx.wrappedSize(input);
        } else {
            knownSize = sizeHint;
        }

        if (prefix) {
            return InternalUtil.countCyclePrefix(rounds, skipped, cap, knownSize == UNBOUNDED_SIZE ? Long.MAX_VALUE : knownSize, input::hasNext,
                    () -> readNext.accept(input), input::advance, this::isClosed);
        }

        if (knownSize == Long.MAX_VALUE && cap < Long.MAX_VALUE) {
            // A full-domain long range can contain more than Long.MAX_VALUE elements. With
            // at least two rounds, even a maximum prefix leaves a full cap. Consume the source
            // using bounded arithmetic so its own exact count cannot overflow first.
            ObjIteratorEx.of(input).countForTerminal(0, cap);
            return cap;
        }

        long size;
        if (knownSize >= 0) {
            size = input.count();
        } else {
            // A custom iterator.count() can bypass callbacks. Walk it once, without boxing primitive results.
            size = 0;
            while (input.hasNext()) {
                readNext.accept(input);
                size = Math.incrementExact(size);
                // Folding a long skip into the count must preserve its periodic cancellation check.
                if ((size & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && isClosed()) {
                    return 0;
                }
            }
        }
        return InternalUtil.countCycle(rounds, size, skipped, cap);
    }

    // A single state byte also guards bulk cache fills and size probes. A recursive read
    // before the source returns could freeze a partial round or reverse two elements.
    static final byte CYCLE_NEW = 0;
    static final byte CYCLE_READY = 1;
    static final byte CYCLE_READING = 2;
    static final byte CYCLE_REPLAY = 3;

    // After a reorder has claimed and closed its source, its remaining positions
    // are just as seekable as those of a direct range. Inspecting this state alone
    // must never trigger a close handler on an otherwise unused pipeline.
    private static SeriesOrder<?> seriesOrder(final IteratorEx<?> input) {
        return input instanceof SeriesOrder<?> order ? order : input instanceof PrimitiveOrder typed ? typed.order() : null;
    }

    // A view can expose its backing series only after every pending callback has run.
    // Metadata must not move an alias, open a supplier or pay a skip. On a real demand
    // use the outermost cursor's own probe before treating the view as transparent.
    private static IteratorEx<?> primitivePeriod(final Iterator<?> source, final boolean open) {
        Iterator<?> input = source;
        Iterator<?> checkpoint = input;
        long steps = 0;
        boolean probe = false;

        while (true) {
            if (input instanceof PrimitiveOrder || input instanceof PrimitiveSeries<?>) {
                if (probe) {
                    return source.hasNext() ? primitivePeriod(source, false) : null;
                }
                return (IteratorEx<?>) input;
            } else if (input instanceof ObjIteratorEx<?>) {
                return null;
            } else if (input instanceof ObjIteratorEx.Widening widening) {
                input = widening.input();
            } else if (input instanceof PrimitiveStep step && step.gap() >= 0) {
                input = step.selectedInput(true);
            } else if (input instanceof LimitCursor limit && limit.pending() > 0) {
                input = limit.input();
            } else if (input instanceof SkipCursor skip && skip.pending() >= 0) {
                probe |= skip.pending() > 0;
                input = skip.input();
            } else if (input instanceof EmptyActionCursor<?> action) {
                probe |= action.emptyAction().action != null;
                input = action.selectedInput();
            } else if (input instanceof LazyCursor lazy) {
                input = open && !probe ? lazy.openForRead(false) : lazy.selectedInput();
            } else {
                return null;
            }

            if (probe && !open) {
                return null;
            }
            if (input == checkpoint) {
                throw new IllegalStateException("Recursive cycle input");
            }
            steps++;
            if ((steps & (steps - 1)) == 0) {
                checkpoint = input;
            }
        }
    }

    static boolean openPrimitivePeriod(final IteratorEx<?> input) {
        // Resolve lazy links only on a real demand, inside the cycle's recursion guard.
        final IteratorEx<?> period = primitivePeriod(input, true);
        if (period instanceof PrimitiveOrder ordered) {
            ordered.order().load();
        }
        return period != null;
    }

    static boolean hasDirectPositions(final IteratorEx<?> input) {
        if (input instanceof DirectSelection) {
            return true;
        }
        final IteratorEx<?> period = input instanceof ObjIteratorEx<?> ? input : primitivePeriod(input, false);
        final SeriesOrder<?> order = seriesOrder(period);
        return period instanceof PrimitiveSeries<?> || order != null && order.positions != null;
    }

    // Only direct, callback-free periods can be replayed arithmetically.
    static final class CycleReplay extends InternalUtil.CycleReplay {
        private IteratorEx<?> source;
        private IteratorEx<?> gate;
        private IteratorEx<?> backing;
        private long previousSize;
        private final boolean stepped;

        private static IteratorEx<?> directInput(final IteratorEx<?> source) {
            if (source instanceof Stream.BoxedSeries<?> wrapper) {
                return wrapper.source;
            }
            final IteratorEx<?> period = source instanceof ObjIteratorEx<?> ? source : primitivePeriod(source, false);
            final SeriesOrder<?> order = seriesOrder(period);
            return order == null ? period : order.values;
        }

        static boolean supported(final IteratorEx<?> source) {
            final IteratorEx<?> direct = directInput(source);
            // A wider floating-point conversion can round an integral progression.
            return direct instanceof Stream.RepeatIterator<?> || direct instanceof RepeatedPrimitive<?>
                    || (direct instanceof IntStream.RangeIterator || direct instanceof LongStream.RangeIterator)
                            && (source instanceof IntIteratorEx || source instanceof LongIteratorEx || source instanceof ObjIteratorEx<?>);
        }

        // A pending skip must be able to select bulk advance before the first cache
        // is complete. Inspect wrappers only after they have delivered a value.
        static boolean canSeek(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> src, final IteratorEx<?> input, final boolean started) {
            if (src != null) {
                return large(src.boundInput());
            }
            return large(started ? selected(input, false) : input);
        }

        static IteratorEx<?> selected(final IteratorEx<?> input, final boolean allowFirst) {
            final Iterator<?> active = input instanceof ObjIteratorEx<?> obj ? IteratorStream.directPeriod(obj, allowFirst)
                    : input instanceof LazyCursor ? LazyCursor.unwrap(input, false) : input;
            if (active instanceof IteratorEx<?> it) {
                final SeriesOrder<?> order = seriesOrder(it);
                if (order != null) {
                    order.load();
                } else if (!(it instanceof ObjIteratorEx<?>)) {
                    openPrimitivePeriod(it);
                }
                return it;
            }
            return null;
        }

        static boolean large(final IteratorEx<?> source) {
            // Keep the array-based cache for ordinary periods. Switching to exact
            // arithmetic is useful when even a single round would need millions of slots.
            return hasDirectPositions(source) && supported(source) && ObjIteratorEx.wrappedSize(source) > COMPACT_PERIOD_THRESHOLD;
        }

        CycleReplay(final IteratorEx<?> source, final long rounds, final IntFunction<?> prefix, final int prefixSize, final int cursor) {
            super(rounds, prefix, prefixSize, cursor, isRange(source),
                    source instanceof Stream.BoxedSeries<?> || source instanceof SeriesOrder<?> order && order.values instanceof PrimitiveSeries<?>);
            this.source = source;
            if (!(source instanceof ObjIteratorEx<?> || source instanceof PrimitiveOrder || source instanceof PrimitiveSeries<?>)) {
                backing = primitivePeriod(source, false);
                rememberPosition();
            }
            stepped = backing != null && primitiveSource(source, true) instanceof PrimitiveStep;
        }

        private static boolean isRange(final IteratorEx<?> source) {
            final IteratorEx<?> direct = directInput(source);
            return direct instanceof IntStream.RangeIterator || direct instanceof LongStream.RangeIterator;
        }

        @Override
        protected BigInteger linearRemaining() {
            final SeriesOrder<?> order = seriesOrder(backing == null ? source : backing);
            if (order == null) {
                return null;
            }

            // Upstream gap + stride * downstream offset is the first raw ordinal.
            // It exists in the input, so it fits in an unsigned long.
            // A step can jump over several gaps in an already trimmed rotation.
            BigInteger stride = BigInteger.ONE;
            long offset = 0;

            if (stepped) {
                Iterator<?> input = source;
                while (input != backing) {
                    if (input instanceof PrimitiveStep step) {
                        final BigInteger width = BigInteger.valueOf(step.stride());
                        offset = offset * step.stride() + step.gap();
                        stride = stride.multiply(width);
                        input = step.selectedInput(true);
                    } else {
                        input = ((SelectedInput) input).selectedInput();
                    }
                }
            }

            final long distance = order.untilWrap(offset);
            if (distance == 0) {
                return null;
            }
            final BigInteger span = distance < 0 ? BigInteger.valueOf(distance & Long.MAX_VALUE).setBit(Long.SIZE - 1) : BigInteger.valueOf(distance);
            return stepped ? span.subtract(BigInteger.ONE).divide(stride).add(BigInteger.ONE) : span;
        }

        // Preserve a fresh, retained cursor when the requested position itself
        // is too large for an array. Select lazy inputs once before inspecting them.
        static CycleReplay forPrefix(final IteratorEx<?> input, final long rounds) {
            final IteratorEx<?> direct = selected(input, false);
            return supported(direct) ? new CycleReplay(direct, rounds, null, 0, 0).through(input) : null;
        }

        // A negative round count denotes an unbounded repetition. A first-element
        // transformation belongs to the period and runs only while opening it.
        static CycleReplay unbounded(final IteratorEx<?> input, final IntFunction<?> prefix, final int size) {
            final ObjIteratorEx<?> wrapper = input instanceof ObjIteratorEx<?> obj ? obj : null;
            final IteratorEx<?> direct = selected(input, true);
            if (!large(direct)) {
                return null;
            }
            if (wrapper != null && IteratorStream.directPeriod(wrapper, false) == null) {
                if (!wrapper.hasNext()) {
                    return null;
                }
                final Object first = wrapper.next();
                return new CycleReplay(direct, -1, i -> i == size ? first : prefix.apply(i), size + 1, size).through(wrapper);
            }
            return new CycleReplay(direct, -1, prefix, size, size).through(input);
        }

        CycleReplay through(final IteratorEx<?> wrapper) {
            gate = wrapper == source ? null : wrapper;
            return this;
        }

        boolean probeNext() {
            return hasNext(stepped);
        }

        @Override
        protected BigInteger available(final boolean probe) {
            // The selected range can outlive its deferred or fallback wrapper.
            // If that wrapper stops, only the already read prefix can be replayed.
            if ((gate != null && selected(gate, false) != source) || (backing != null && primitivePeriod(source, false) != backing)) {
                releaseSource();
            }
            if (source == null) {
                return BigInteger.ZERO;
            }
            // An alias can move the raw range without changing a limit or the rounded
            // number of selections. Such a read must split the arithmetic replay run.
            if (backing != null && previousSize != backingSize()) {
                invalidateStride();
            }
            if (probe) {
                if (!source.hasNext()) {
                    releaseSource();
                    return BigInteger.ZERO;
                }
                rememberPosition();
            }
            return directSize(source);
        }

        // The offset is compared only while a value remains, so the unsigned
        // length (including 0 for a full 2^64 values) needs no allocation.
        private long backingSize() {
            if (backing instanceof PrimitiveOrder typed) {
                return typed.order().remainingBits();
            }
            return backing instanceof LongStream.RangeIterator range ? range.remainingBits() : ObjIteratorEx.wrappedSize(backing);
        }

        private void rememberPosition() {
            if (backing != null) {
                previousSize = backingSize();
            }
        }

        @Override
        protected Object readSource() {
            final Object value = source.next();
            rememberPosition();
            return value;
        }

        @Override
        protected void advanceSource(final BigInteger amount) {
            advanceWindow(source, amount);
            rememberPosition();
        }

        @Override
        protected void finishSource(final boolean probe) {
            if (stepped && source != null) {
                if (!probe) {
                    return;
                }
                available(true); // A final unsuccessful probe pays the partial trailing gap.
            }
            releaseSource();
        }

        @Override
        protected void releaseSource() {
            source = null;
            gate = null;
            backing = null;
        }

        int arraySize() {
            return checkedCycleArraySize(remainingForCount(), 0, 0);
        }
    }

    static BigInteger directSize(final IteratorEx<?> input) {
        final SeriesOrder<?> order = seriesOrder(input);
        if (order != null) {
            return order.positions.exactRemaining();
        }
        final IteratorEx<?> series = input instanceof Stream.BoxedSeries<?> boxed ? boxed.source : input;
        if (series instanceof LongStream.RangeIterator range) {
            return range.exactRemaining();
        }
        final long length = ObjIteratorEx.wrappedSize(input);
        return length == Long.MAX_VALUE && !(input instanceof ObjIteratorEx<?> || input instanceof DirectSelection) ? primitiveSeekableSize(input)
                : BigInteger.valueOf(length);
    }

    // A limited terminal can stop early without a replay cache unless an earlier
    // cursor is still visible. Inspect ownership after the first callback because
    // it can expose a previously private cursor while the count is under way.
    record CycleWindow(StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner) {
        boolean needsReplay(final IteratorEx<?> input, final long rounds, final int cached, final int position, final BigInteger skipped, final long limit) {
            if (!hasDirectPositions(input)) {
                return seriesOrder(input) != null; // Let the normal traversal initialize the cursor inside its recursion guard.
            }
            final long remaining = ObjIteratorEx.wrappedSize(input);
            // Even if the entire period cannot fit an array, an exposed cursor
            // can still resume inside a short first-round prefix.
            final BigInteger end = skipped.add(BigInteger.valueOf(limit)).add(BigInteger.valueOf(position));
            if (remaining < 0 || (remaining > Integer.MAX_VALUE - 8L - cached && end.compareTo(BigInteger.valueOf(Integer.MAX_VALUE - 8L)) > 0
                    && !CycleReplay.supported(input))) {
                return false;
            }
            // The complete period can be discarded when nothing remains for an alias.
            if (directSize(input).add(BigInteger.valueOf(cached)).multiply(BigInteger.valueOf(rounds)).compareTo(end) <= 0) {
                return false;
            }

            StreamBase<?, ?, ?, ?, ?, ?, ?, ?> checkpoint = owner;
            long steps = 0;
            for (StreamBase<?, ?, ?, ?, ?, ?, ?, ?> current = owner; current != null;) {
                final Deque<LocalRunnable> handlers = current.closeHandlers;
                if (current.iteratorShared || handlers == null) {
                    return true;
                }
                final IteratorEx<?> cursor = current.boundInput();
                final Runnable last = ownerLink(handlers);
                if (cursor instanceof ObjIteratorEx.DeferredIterator<?> && last instanceof DeferredSupplier<?> lazy) {
                    current = lazy.supplied;
                } else if (last instanceof ParentCloseHandler link) {
                    if (cursor instanceof PartialCycle || cursor instanceof AbstractStream.FiniteCycleIterator<?>) {
                        return false;
                    }
                    final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> fallback = AbstractStream.fallbackOwner(cursor);
                    current = fallback == null ? link.parent : fallback;
                } else {
                    return true;
                }

                if (current == checkpoint) {
                    throw new IllegalStateException("Recursive cycle owner");
                }
                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = current;
                }
            }

            return true;
        }

        // onClose appends a user action and snapshots the previous handlers.
        // A user action changes neither the owner nor the sharing of its cursor.
        private static Runnable ownerLink(final Deque<LocalRunnable> handlers) {
            Runnable last = handlers.peekLast();
            Runnable first = handlers.peekFirst();
            // A single group also stores a parent link appended to two inherited handlers.
            while ((last instanceof RunOnceHandler || last == first) && first instanceof CloseHandlerGroup inherited) {
                final Runnable[] prior = inherited.handlers;
                if (prior == null || prior.length == 0) {
                    return null;
                }
                last = prior[prior.length - 1];
                first = prior[0];
            }
            return last;
        }
    }

    // A cycle or wrapper whose position may still be observed after a bounded prefix count.
    interface RetainedCycleCursor {
        void markRetained();
    }

    // Keep only the slice and its current position. The iterator can then release even
    // a large backing array on its last read, without an enclosing stream reference.
    static final class ArrayCycle<A> {
        final int from;
        final int to;
        final int length;
        A values;
        int cursor;
        long rounds;

        ArrayCycle(final A values, final int from, final int to, final long rounds) {
            this.values = values;
            this.from = from;
            this.to = to;
            this.rounds = rounds;
            length = to - from;
            cursor = from;
        }

        int nextIndex() {
            if (values == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final int index = cursor++;
            if (cursor == to) {
                if (--rounds == 0) {
                    values = null;
                } else {
                    cursor = from;
                }
            }
            return index;
        }

        long remaining() {
            return boundedCycleSize(rounds, length, to - cursor);
        }

        BigInteger wideRemaining() {
            return remaining() == Long.MAX_VALUE ? BigInteger.valueOf(rounds).multiply(BigInteger.valueOf(length)).subtract(BigInteger.valueOf(cursor - from))
                    : null;
        }

        void advance(final long n) {
            if (n <= 0 || values == null) {
                return;
            }

            final int tail = to - cursor;
            if (n < tail) {
                cursor += (int) n;
                return;
            }

            final long rest = n - tail;
            final long full = rest / length;
            if (full >= rounds - 1) {
                clear();
            } else {
                rounds -= full + 1;
                cursor = from + (int) (rest % length);
            }
        }

        void advanceWide(final BigInteger count) {
            if (count.bitLength() < Long.SIZE) {
                advance(count.longValue());
            } else if (values != null) {
                // A single stride can span more than Long.MAX_VALUE elements of a repeated slice.
                final BigInteger[] position = count.add(BigInteger.valueOf(cursor - from)).divideAndRemainder(BigInteger.valueOf(length));
                if (position[0].compareTo(BigInteger.valueOf(rounds)) >= 0) {
                    clear();
                } else {
                    rounds -= position[0].longValue();
                    cursor = from + position[1].intValue();
                }
            }
        }

        long count(final long skipped, final long cap, final boolean prefix) {
            advance(skipped);
            if (prefix) {
                final long taken = Math.min(cap, remaining());
                advance(taken);
                return taken;
            }

            if (values == null) {
                return 0;
            }

            // An overflowing exact count leaves the uncounted suffix available for a retry.
            final long total = cap == Long.MAX_VALUE ? Math.addExact(to - cursor, Math.multiplyExact(rounds - 1, (long) length)) : Math.min(cap, remaining());
            clear();
            return total;
        }

        int arraySize() {
            return values == null ? 0 : checkedCycleArraySize(to - cursor, rounds - 1, length);
        }

        void copyTo(final Object result, final int size) {
            copyCycle(values, from, cursor, to, result, size);
            clear();
        }

        void clear() {
            values = null;
            rounds = 0;
            cursor = to;
        }
    }

    // Both object and primitive cycles have the same partial first round. Only an
    // object-array destination supplied by the caller can alias the source.
    static void copyCycle(final Object source, final int from, final int cursor, final int to, final Object dest, final int total) {
        final int tail = to - cursor;
        final int prefix = cursor - from;
        final Object head = dest == source && prefix > 0 && tail < total ? Arrays.copyOfRange((Object[]) source, from, cursor) : source;
        System.arraycopy(source, cursor, dest, 0, tail);

        if (tail == total) {
            return;
        }

        if (prefix > 0) {
            System.arraycopy(head, head == source ? from : 0, dest, tail, prefix);
        }

        // The first period now starts at the current cursor. Double it in place, truncating the last copy.
        for (int copied = to - from; copied < total;) {
            final int chunk = Math.min(copied, total - copied);
            System.arraycopy(dest, 0, dest, copied, chunk);
            copied += chunk;
        }
    }

    // Inspect selected links without opening suppliers. A pending skip or limit
    // owns its size, but a split also needs to know whether its input walks.
    static Iterator<?> primitiveSource(Iterator<?> input, final boolean traversal) {
        Iterator<?> checkpoint = input;
        long steps = 0;
        while (input instanceof SelectedInput link) {
            if (input instanceof BoundCursor bound) {
                if (!traversal && (!(bound instanceof SkipCursor) || bound.pending() != 0)) {
                    break;
                }
            } else if (input instanceof ObjIteratorEx<?>
                    || !(input instanceof ObjIteratorEx.Widening || input instanceof LazyCursor || input instanceof EmptyActionCursor<?>)) {
                break;
            }
            final Iterator<?> selected = link.selectedInput();
            if (traversal && selected == null && input instanceof LazyCursor) {
                break;
            }
            input = selected;
            if (input == checkpoint) {
                throw new IllegalStateException("Recursive cycle input");
            }
            steps++;
            if ((steps & (steps - 1)) == 0) {
                checkpoint = input;
            }
        }
        return input;
    }

    // Even a bounded step can skip more than Long.MAX_VALUE source values in one call.
    interface UnboundedCycle extends AbstractStream.WidePosition {
        @Override
        default BigInteger wideSize() {
            return null;
        }
    }

    // Typed calls stay on the hot path. The seven primitive iterators share the arithmetic
    // for positioning wide periods and polling an interruptible source during a long gap.
    interface PrimitiveStep extends AbstractStream.WidePosition {
        IteratorEx<?> selectedInput(boolean probed);

        default IteratorEx<?> selectedInput() {
            return selectedInput(false);
        }

        // Widening changes the value, never the position. A pending skip or an
        // unresolved source must still be selected by the ordinary first read.
        static boolean canInspect(final IteratorEx<?> input) {
            final Iterator<?> source = input instanceof ObjIteratorEx.Widening ? primitiveSource(input, false) : input;
            return source instanceof DirectSelection || source instanceof PrimitiveStep || source instanceof PartialCycle || source instanceof UnboundedCycle
                    || source instanceof PrimitiveOrder
                    || (source instanceof BoundCursor || source instanceof LazyCursor || source instanceof EmptyActionCursor<?>)
                            && primitivePeriod(input, false) != null;
        }

        long stride();

        long gap();

        void gap(long value);

        void reading(boolean active);

        // Poll between batches to stop an endless walk after close. Keep the source's original
        // 1024-element capability checks, but grow the batches for fast resumable cursors.
        default boolean skipLongGap(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner, final long[] left, final boolean resumable) {
            if (gap() < 0) {
                return false;
            }

            if (!resumable) {
                return true;
            }

            final IteratorEx<?> input = selectedInput();
            long part = SCAN_CLOSED_CHECK_INTERVAL;
            long parts = 0;
            long next = gap() & (SCAN_CLOSED_CHECK_INTERVAL - 1);

            if (next == 0) {
                next = part;
            }

            while (gap() > next && !ObjIteratorEx.supportsFailureAtomicAdvance(input)) {
                final long rest = gap() - next;

                try {
                    ObjIteratorEx.forwardResumableAdvance(input, next, left);
                } catch (final Throwable failure) {
                    gap(rest + left[0]);
                    throw failure;
                }

                gap(rest);

                if (left[0] == ObjIteratorEx.END_OF_SOURCE || owner.isClosed() || !input.hasNext()) {
                    gap(ObjIteratorEx.END_OF_SOURCE);
                    return false;
                }

                if ((++parts & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && part <= Long.MAX_VALUE / 2) {
                    part <<= 1;
                }

                next = part;
            }

            return true;
        }

        private long available(final boolean draining) {
            final IteratorEx<?> input = selectedInput();

            // A partially opened first period can expose its exact remaining size
            // before the cache is complete. A full count can drain it without replay.
            if (input == null || (!(input instanceof PrimitiveStep) && !(draining && input instanceof PartialCycle)
                    && !ObjIteratorEx.supportsFailureAtomicAdvance(input))) {
                return -1;
            }

            final long size = ObjIteratorEx.wrappedSize(input);
            return size == UNBOUNDED_SIZE && primitiveWidePosition(input) == null ? -1 : size;
        }

        private long outputs(final long size) {
            return size <= gap() ? 0 : (size - gap() - 1) / stride() + 1;
        }

        // An exact size is needed only when the input's long-sized hint saturated.
        private BigInteger exactSize(final boolean draining) {
            final IteratorEx<?> input = selectedInput();

            if (input instanceof PrimitiveStep previous) {
                return previous.wideSize();
            }

            if (draining && input instanceof PartialCycle cycle) {
                return cycle.wideRemainingForCount();
            }

            return primitiveSeekableSize(input);
        }

        private BigInteger outputs(final BigInteger size) {
            return size == null ? null : InternalUtil.countSlidingWindows(size.subtract(BigInteger.valueOf(gap())), stride(), stride());
        }

        // A copy needs the output size, but it still reads every value. Unlike
        // a seek it can use a known first period that is not yet replayable.
        default long copySizeAfterProbe() {
            reading(true);
            try {
                final IteratorEx<?> input = selectedInput(true);
                final long size = primitiveCopySize(input);
                if (size < 0) {
                    return size;
                }

                if (size < Long.MAX_VALUE) {
                    return outputs(size);
                }

                // A saturated count can hide multiple full long-sized periods.
                // Even an oversized inner step can feed a second step that
                // fits. A lower bound suffices only when no exact hint exists.
                final BigInteger total = outputs(primitiveSeekableSize(input));
                return total == null ? outputs(size) : total.bitLength() < Long.SIZE ? total.longValue() : Long.MAX_VALUE;
            } finally {
                reading(false);
            }
        }

        default long selectedSize() {
            if (gap() < 0) {
                return 0;
            }

            reading(true);

            try {
                final long size = available(false);

                if (size < Long.MAX_VALUE) {
                    return size < 0 ? size : outputs(size);
                }

                final BigInteger total = outputs(exactSize(false));
                return total == null ? -1 : total.bitLength() < Long.SIZE ? total.longValue() : Long.MAX_VALUE;
            } finally {
                reading(false);
            }
        }

        @Override
        default BigInteger wideSize() {
            if (gap() < 0) {
                return BigInteger.ZERO;
            }

            reading(true);

            try {
                if (selectedInput() instanceof PrimitiveStep previous) {
                    return outputs(previous.wideSize());
                }

                final long size = available(false);
                return size == Long.MAX_VALUE ? outputs(exactSize(false)) : size < 0 ? null : BigInteger.valueOf(outputs(size));
            } finally {
                reading(false);
            }
        }

        @Override
        default void advanceWide(final BigInteger count) {
            if (count.signum() > 0 && gap() >= 0) {
                reading(true);

                try {
                    advanceSelected(count);
                } finally {
                    reading(false);
                }
            }
        }

        private BigInteger distance(final BigInteger count) {
            return count.subtract(BigInteger.ONE).multiply(BigInteger.valueOf(stride())).add(BigInteger.valueOf(gap() + 1));
        }

        private void advanceSelected(final BigInteger count) {
            advancePrimitivePosition(selectedInput(), distance(count));
            gap(stride() - 1);
        }

        // The selected prefix can span more than two long-sized chunks. Pass its exact
        // distance down to a previous step or to the cycle's ordinary window machinery.
        private boolean advanceFresh(final BigInteger selections) {
            final IteratorEx<?> input = selectedInput();
            final BigInteger distance = distance(selections);
            final long length = distance.min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
            final BigInteger leading = distance.subtract(BigInteger.valueOf(length));

            if (leading.bitLength() < Long.SIZE) {
                return ObjIteratorEx.tryCountCycle(input, leading.longValue(), length, true) >= 0;
            }

            final Iterator<?> source = primitiveSource(input, false);
            if (source instanceof PrimitiveStep previous) {
                previous.reading(true);

                try {
                    if (!previous.advanceFresh(distance)) {
                        return false;
                    }
                    previous.gap(previous.stride() - 1);
                    return true;
                } finally {
                    previous.reading(false);
                }
            }

            return source instanceof PartialCycle cycle && cycle.tryCountCycleRemainder(0, 0, distance, new CycleWindow(null)) >= 0;
        }

        // A known first period can be counted without caching, even when it is wrapped
        // in a limit or widening stage. It cannot necessarily be sought during iteration.
        private BigInteger freshInputSize() {
            final Iterator<?> source = primitiveSource(selectedInput(), false);
            if (source instanceof PrimitiveStep previous) {
                return previous.freshOutputSize();
            }

            return source instanceof PartialCycle cycle ? cycle.freshSizeForCount() : null;
        }

        default BigInteger freshOutputSize() {
            reading(true);

            try {
                return outputs(freshInputSize());
            } finally {
                reading(false);
            }
        }

        default <I extends IteratorEx<?>> long countSteps(final I self, final Consumer<? super I> readNext) {
            long total = 0;
            int batch = 1;
            while (true) {
                final long result = consume(0, Long.MAX_VALUE, false, total);
                if (result >= 0) {
                    return result;
                }

                for (int i = 0; i < batch; i++) {
                    if (!self.hasNext()) {
                        return total;
                    }

                    // A first probe can open a reordered period. Recheck its exact count
                    // before consuming a selection so overflow leaves the cursor intact.
                    if (total == 0 && selectedInput() != null) {
                        final long activated = consume(0, Long.MAX_VALUE, false, 0);
                        if (activated >= 0) {
                            return activated;
                        }
                    }
                    readNext.accept(self);
                    total = Math.incrementExact(total);
                }
                batch = Math.min(SCAN_CLOSED_CHECK_INTERVAL, batch * 2);
            }
        }

        default long countSelections(final long skipped, final long cap, final boolean prefix) {
            final long result = consume(skipped, cap, prefix, 0);

            if (result >= 0 || selectedInput() == null) {
                return result;
            }

            reading(true);

            try {
                return consumeWide(freshInputSize(), skipped, cap, prefix, 0, true);
            } finally {
                reading(false);
            }
        }

        // A prefix stops immediately after its last selected value, leaving the next gap unpaid.
        // A full drain also consumes the partial gap after the final selection, even on nested steps.
        default long consume(final long skipped, final long cap, final boolean prefix, final long counted) {
            if (gap() < 0 || (prefix && skipped == 0 && cap == 0)) {
                return counted;
            }

            reading(true);

            try {
                final IteratorEx<?> input = selectedInput();
                final long size = available(!prefix);

                if (size == -1 || (size == UNBOUNDED_SIZE && !prefix)) {
                    return -1;
                }

                final long total = outputs(size == UNBOUNDED_SIZE ? Long.MAX_VALUE : size);

                if (prefix && skipped <= total && cap <= total - skipped) {
                    // The product fits because the requested last index is inside the long-sized prefix.
                    input.advance(gap() + (skipped + cap - 1) * stride() + 1);
                    gap(stride() - 1);
                    return cap;
                }

                if (size == UNBOUNDED_SIZE) {
                    advanceSelected(BigInteger.valueOf(skipped).add(BigInteger.valueOf(cap)));
                    return cap;
                }

                if (size == Long.MAX_VALUE) {
                    return consumeWide(exactSize(!prefix), skipped, cap, prefix, counted, false);
                }

                final long result = Math.addExact(counted, total <= skipped ? 0 : Math.min(cap, total - skipped));

                if (ObjIteratorEx.tryCountCycle(input, 0, 0) < 0) {
                    input.advance(size);
                }

                gap(ObjIteratorEx.END_OF_SOURCE);
                return result;
            } finally {
                reading(false);
            }
        }

        private long consumeWide(final BigInteger size, final long skipped, final long cap, final boolean prefix, final long counted, final boolean fresh) {
            final IteratorEx<?> input = selectedInput();

            if (size == null) {
                return -1;
            }

            final BigInteger total = outputs(size);
            final BigInteger offset = BigInteger.valueOf(skipped);
            final BigInteger bound = BigInteger.valueOf(cap);

            if (prefix) {
                final BigInteger end = offset.add(bound);
                if (end.compareTo(total) <= 0) {
                    if (fresh) {
                        if (!advanceFresh(end)) {
                            return -1;
                        }
                        gap(stride() - 1);
                    } else {
                        advanceSelected(end);
                    }
                    return cap;
                }
            }

            // Validate before moving the cursor. Even when the physical size overflows, the
            // number of selected values left after a skip may still fit exactly in a long.
            final BigInteger suffix = total.subtract(offset).max(BigInteger.ZERO);
            final long result = Math.addExact(counted, (prefix || cap < Long.MAX_VALUE ? suffix.min(bound) : suffix).longValueExact());

            if (ObjIteratorEx.tryCountCycle(input, 0, 0) < 0) {
                if (fresh) {
                    return -1;
                }
                advancePrimitivePosition(input, size);
            }

            gap(ObjIteratorEx.END_OF_SOURCE);
            return result;
        }
    }

    private static void advancePrimitivePosition(final IteratorEx<?> input, final BigInteger distance) {
        if (distance.bitLength() < Long.SIZE) {
            input.advance(distance.longValue());
        } else {
            primitiveWidePosition(input).advanceWide(distance);
        }
    }

    static AbstractStream.WidePosition primitiveWidePosition(final Iterator<?> input) {
        return primitiveSource(input, false) instanceof AbstractStream.WidePosition position ? position : null;
    }

    static BigInteger primitiveWideCount(final Iterator<?> input) {
        if (!(input instanceof IteratorEx<?>)) {
            return null;
        }

        // A terminal count can resolve a pending skip or fallback. Only then
        // does its input describe the same remaining elements as this view.
        final long known = ObjIteratorEx.wrappedSize(input);
        if (known >= 0 && known < Long.MAX_VALUE) {
            return null;
        }
        final Iterator<?> source = primitiveSource(input, false);
        if (source instanceof PartialCycle cycle) {
            // A count may fill a retryable first period even when a seek would be unsafe.
            return cycle.wideRemainingForCount();
        }
        return source instanceof AbstractStream.WidePosition position ? position.wideSize() : null;
    }

    static BigInteger primitiveSeekableSize(final IteratorEx<?> input) {
        if (!ObjIteratorEx.supportsFailureAtomicAdvance(input)) {
            return null;
        }

        final long known = ObjIteratorEx.wrappedSize(input);
        if (known < Long.MAX_VALUE) {
            return known < 0 ? null : BigInteger.valueOf(known);
        }

        final Iterator<?> selected = primitiveSource(input, false);
        if (selected instanceof LimitCursor || selected instanceof RepeatedPrimitive<?>) {
            return BigInteger.valueOf(known);
        }
        return selected instanceof AbstractStream.WidePosition position ? position.wideSize() : null;
    }

    // A boxed primitive cycle can apply a compound skip without building its replay cache.
    interface PartialCycle extends AbstractStream.WidePosition {
        BigInteger wideRemainingForCount();

        default BigInteger freshSizeForCount() {
            return null;
        }

        default boolean canCountFreshPeriod() {
            return false;
        }

        @Override
        default BigInteger wideSize() {
            final IteratorEx<?> input = (IteratorEx<?>) this;
            return ObjIteratorEx.wrappedSize(input) == Long.MAX_VALUE && ObjIteratorEx.supportsFailureAtomicAdvance(input) ? wideRemainingForCount() : null;
        }

        default long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip) {
            return tryCountCycleRemainder(skipped, cap, wideSkip, null);
        }

        // Array cycles can already seek and replay without a cache. The ordinary
        // terminal count remains responsible for an unrestricted traversal.
        default long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final CycleWindow window) {
            return window != null ? countCycleWindow((IteratorEx<?>) this, wideSkip == null ? BigInteger.valueOf(skipped) : wideSkip, cap) : -1;
        }
    }

    // A primitive skip may wrap several more pending skips. A compact cycle can
    // account for the entire prefix before testing whether the result fits in long.
    static long tryCountWideCycle(IteratorEx<?> input, final long skipped, final long extra, final long cap, final CycleWindow window) {
        BigInteger total = BigInteger.valueOf(skipped).add(BigInteger.valueOf(extra));
        while (input instanceof SkipCursor skip) {
            final long pending = skip.pending();
            if (pending < 0) {
                return -1;
            }
            total = total.add(BigInteger.valueOf(pending));
            input = skip.input();
        }

        return input instanceof PartialCycle cycle && ObjIteratorEx.wrappedSize(input) >= 0 ? cycle.tryCountCycleRemainder(0, cap, total, window) : -1;
    }

    // A limit can leave the replay cursor visible. Move a representable period
    // to the requested position in long-sized steps, even when the total exceeds long.
    static long countCycleWindow(final IteratorEx<?> cycle, final BigInteger skipped, final long limit) {
        advanceWindow(cycle, skipped);
        final long count = Math.min(limit, ObjIteratorEx.wrappedSize(cycle));
        if (count > 0) {
            cycle.advance(count);
        }
        return count;
    }

    // The first bounded seek chooses array caching or arithmetic replay. Both finite
    // and infinite cursors must open the period before applying a wider offset.
    static BigInteger beginCycleAdvance(final IteratorEx<?> input, final BigInteger count, final boolean prepared) {
        if (count.signum() <= 0) {
            return BigInteger.ZERO;
        }
        if (count.bitLength() < Long.SIZE) {
            input.advance(count.longValue());
            return BigInteger.ZERO;
        }
        if (prepared) {
            return count;
        }
        input.advance(Long.MAX_VALUE);
        return count.subtract(BigInteger.valueOf(Long.MAX_VALUE));
    }

    static void advanceWindow(final IteratorEx<?> input, BigInteger amount) {
        if (amount.bitLength() >= Long.SIZE && input instanceof PartialCycle cycle) {
            cycle.advanceWide(amount);
            return;
        }

        final BigInteger max = BigInteger.valueOf(Long.MAX_VALUE);
        while (amount.bitLength() >= Long.SIZE) {
            input.advance(Long.MAX_VALUE);
            amount = amount.subtract(max);
        }
        if (amount.signum() > 0) {
            input.advance(amount.longValue());
        }
    }

    // The full period of a long range can exceed the saturated size hint.
    static long countAfterLargeSkip(final IteratorEx<?> input, final long rounds, final int cached, final int cursor, final BigInteger skipped, final long cap,
            final boolean limited) {
        final SeriesOrder<?> order = seriesOrder(input);
        if (order != null) {
            order.load();
        } else if (!(input instanceof DirectSelection)) {
            // A limit or a widening adapter can hide an oversized period. The bounded
            // count cannot replay it, but its source alias must stop at the exact position.
            if (limited && cap == 0 && cached == 0 && cursor == 0 && skipped.bitLength() >= Long.SIZE && !(input instanceof ObjIteratorEx<?>)) {
                final BigInteger length = knownPeriodSize(input);
                if (length != null && length.compareTo(BigInteger.valueOf(Integer.MAX_VALUE - 8L)) > 0) {
                    advancePrimitivePosition(input, skipped.min(length));
                    return 0;
                }
            }

            return -1;
        }

        final BigInteger unread = directSize(input);
        final BigInteger total = unread.add(BigInteger.valueOf(cached))
                .multiply(BigInteger.valueOf(rounds))
                .subtract(BigInteger.valueOf(cursor))
                .subtract(skipped)
                .max(BigInteger.ZERO);
        final long result = cap == Long.MAX_VALUE && !limited ? total.longValueExact() : total.min(BigInteger.valueOf(cap)).longValueExact();

        // A finite built-in range or repetition needs at most three advances. Check the
        // result before moving so overflow leaves the original source position intact.
        if (limited) {
            // An unrepresentable period cannot be cached. Leave the original source
            // positioned exactly after the requested window, including any buffered rows.
            advanceWindow(input, skipped.add(BigInteger.valueOf(result - (cached - cursor))).min(unread));
        } else {
            while (input.hasNext()) {
                input.advance(Long.MAX_VALUE);
            }
        }
        return result;
    }

    // Only an exact remaining size and an all-or-nothing advance allow a retryable count to
    // bypass the replay cache. A limit may leave a suffix to replay, so it uses the normal cursor.
    static long tryCountFirstRound(final IteratorEx<?> input, final long rounds, final int cached, final int cursor, final long skipped, final long cap,
            final BigInteger wideSkip, final CycleWindow window) {
        if (wideSkip != null) {
            return countAfterLargeSkip(input, rounds, cached, cursor, wideSkip, cap, window != null);
        }
        if (!ObjIteratorEx.supportsFailureAtomicAdvance(input)) {
            return -1;
        }

        final long remaining = ObjIteratorEx.wrappedSize(input);
        if (remaining < 0) {
            return -1;
        }

        if (remaining == Long.MAX_VALUE && (skipped != 0 || cap != Long.MAX_VALUE)) {
            // Only a terminal count has a prefix or cap here. A long range can contain
            // more than Long.MAX_VALUE elements. Drain the actual input, even for a capped result.
            if (cap < Long.MAX_VALUE) {
                ObjIteratorEx.of(input).countForTerminal(0, cap);
                return cap;
            }

            // Validate against the saturated lower bound before draining input so a cycle overflow
            // stays failure-atomic and leaves the first round intact for retry.
            InternalUtil.countPartialCycle(rounds, remaining, cached, cursor, skipped, cap);
            return InternalUtil.countPartialCycle(rounds, input.count(), cached, cursor, skipped, cap);
        }

        // Compute before advancing. A size overflow leaves the first round available for retry.
        final long total = InternalUtil.countPartialCycle(rounds, remaining, cached, cursor, skipped, cap);
        if (primitiveSource(input, true) instanceof PrimitiveStep) {
            // An exact prefix advance stops after the final selection. A complete
            // count must also consume the partial gap up to the next source probe.
            input.count();
        } else if (remaining > 0) {
            input.advance(remaining);
        }
        return total;
    }

    // A raw iterator can be attached to another stream. Closing that stream cannot stop
    // a walk owned by the original cycle. Delegate only when its period has a known size.
    static boolean knownRetainedPeriod(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner) {
        return knownPeriod(owner.boundInput());
    }

    private static boolean knownPeriod(final IteratorEx<?> source) {
        final Iterator<?> input = primitiveSource(source, true);
        return input != null && !(input instanceof LazyCursor) && ObjIteratorEx.wrappedSize(input) >= 0;
    }

    private static BigInteger knownPeriodSize(final IteratorEx<?> input) {
        if (!knownPeriod(input)) {
            return null;
        }

        final long size = ObjIteratorEx.wrappedSize(input);
        return size == Long.MAX_VALUE ? primitiveSeekableSize(input) : size < 0 ? null : BigInteger.valueOf(size);
    }

    static BigInteger freshCycleSize(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner, final long rounds) {
        final BigInteger period = knownPeriodSize(owner.boundInput());
        return period == null ? null : period.multiply(BigInteger.valueOf(rounds));
    }

    // Before a mapFirst callback, skipLast must be able to recognize a built-in series
    // without asking a lazy source to open, walk or buffer its first round.
    static long knownCycleSize(final IteratorEx<?> input, final long rounds, final int cached, final int cursor) {
        if (!hasDirectPositions(input)) {
            return -1;
        }

        final long remaining = ObjIteratorEx.wrappedSize(input);
        if (remaining < 0) {
            return -1;
        }
        if (remaining > Long.MAX_VALUE - cached) {
            return Long.MAX_VALUE;
        }

        final long length = remaining + cached;
        if (length == 0) {
            return 0;
        }

        final long tail = length - cursor;
        return rounds - 1 > (Long.MAX_VALUE - tail) / length ? Long.MAX_VALUE : (rounds - 1) * length + tail;
    }

    static void checkFirstRoundSize(final long rounds, final int cached, final int cursor, final long remaining) {
        if (remaining >= 0 || remaining == UNBOUNDED_SIZE) {
            // A failed bulk read can leave cached elements ahead of the cursor. Only
            // delivered elements are absent from the first round, and later rounds are whole.
            final long length = remaining == UNBOUNDED_SIZE || remaining > Long.MAX_VALUE - cached ? Long.MAX_VALUE : cached + remaining;
            checkedCycleArraySize(length - cursor, rounds - 1, length);
        }
    }

    static int checkedCycleArraySize(final int tail, final long fullRounds, final long roundLength) {
        return checkedCycleArraySize((long) tail, fullRounds, roundLength);
    }

    private static int checkedCycleArraySize(final long tail, final long fullRounds, final long roundLength) {
        final long total;
        try {
            total = Math.addExact(tail, Math.multiplyExact(fullRounds, roundLength));
        } catch (final ArithmeticException e) {
            throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE", e);
        }

        return checkedArraySize(total);
    }

    /**
     * Reuses the caller's array when it fits and otherwise allocates the same runtime array type.
     * Callers validate the array before consuming any input. Assigning the result to an {@code Object[]}
     * for writes preserves the JVM's component type check, including for a narrower destination.
     *
     * @param <A> the declared component type
     * @param target the caller's non-null array
     * @param size the number of slots required
     * @return the original array or a new array with exactly {@code size} slots
     */
    static <A> A[] arrayTarget(final A[] target, final int size) {
        return target.length >= size ? target : N.newArray(target.getClass().getComponentType(), size);
    }

    /**
     * Writes the single trailing null required by {@code ObjIteratorEx.toArray(A[])} implementations in this package.
     * Stream generator terminals leave the entire unused tail untouched.
     *
     * @param <A> the destination component type
     * @param a the array containing the copied elements
     * @param length the number of elements copied
     * @return the same array
     */
    static <A> A[] nullTerminate(final A[] a, final int length) {
        if (a.length > length) {
            a[length] = null;
        }

        return a;
    }

    static int checkedArraySize(final long total) {
        if (total > Integer.MAX_VALUE - 8) {
            throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
        }

        return (int) total;
    }

    // Only a bounded count can saturate. Unbounded count() still reports overflow. Compute the
    // full-round contribution separately so a partial first round can make an otherwise huge count fit.
    static long boundedCycleSize(final long roundsLeft, final int length, final int currentRemaining) {
        if (roundsLeft <= 0 || length == 0) {
            return 0;
        }

        final long fullRounds = roundsLeft - 1;
        return fullRounds > (Long.MAX_VALUE - currentRemaining) / length ? Long.MAX_VALUE : fullRounds * length + currentRemaining;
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
        return InternalUtil.toRuntimeExceptionWithSuppressed(e, throwIfItIsError);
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

    static Object[] toArray(final Collection<?> c) {
        // The copy has the actual size even if the collection shrinks. Its component type
        // is Object. Promising T[] would cause the caller to cast it to e.g. String[].
        return c.toArray();
    }

    static <T> List<T> subList(final List<T> list, final int fromIndex, final int toIndex) {
        return list.subList(fromIndex, N.min(list.size(), toIndex));
    }

    static <T> List<T> slice(final T[] a, final int fromIndex, final int toIndex) {
        if (N.isEmpty(a)) {
            return N.emptyList();
        }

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
     * would take the lock of the default async executor for every submission, create that pool and its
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
     * A failure visible before submission or at worker startup prevents the command from running.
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
     * A failure visible before submission or at worker startup prevents the command from running.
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

        TerminalWorker<R> worker = null;
        try {
            if (futureList != null && asyncExecutorToUse != null && asyncExecutorToUse != DEFAULT_ASYNC_EXECUTOR) {
                worker = new TerminalWorker<>(command, eHolder);
                return execute(asyncExecutorToUse, maxThreadNum, taskIndex, futureList, worker);
            }

            return execute(asyncExecutorToUse, maxThreadNum, taskIndex, futureList, () -> callWithErrorCapture(command, eHolder));
        } catch (final Throwable e) { // NOSONAR: any failure to SUBMIT must go through eHolder, not escape
            // Signal the failure before waiting so an active worker can stop after its current element.
            setError(eHolder, e);
            if (worker != null) {
                worker.reject(e);
            }
            return asyncExecutorToUse;
        }
    }

    // A custom executor can dispatch a task and then throw. No future reaches the terminal's
    // completion loop in that case. Wait for a running callback before closing its input, and
    // detach a task retained by an executor that rejected it before it could start.
    private static final class TerminalWorker<R> implements Callable<R> {
        private Callable<? extends R> command;
        private Holder<Throwable> errors;
        private volatile boolean running;
        private volatile boolean rejected;

        TerminalWorker(final Callable<? extends R> command, final Holder<Throwable> errors) {
            this.command = command;
            this.errors = errors;
        }

        @Override
        public R call() {
            // Publish before checking rejection. Either the submitter sees a running call and
            // waits for it, or this thread sees the rejection and never reads the detached task.
            running = true;
            try {
                return rejected ? null : callWithErrorCapture(command, errors);
            } finally {
                running = false;
                if (rejected) {
                    synchronized (this) {
                        notifyAll();
                    }
                }
            }
        }

        void reject(final Throwable failure) {
            rejected = true;
            Throwable interruption = null;
            synchronized (this) {
                while (running) {
                    try {
                        wait();
                    } catch (final InterruptedException e) {
                        interruption = mergeFailure(interruption, e);
                    }
                }
            }
            command = null;
            errors = null;
            if (interruption != null) {
                Thread.currentThread().interrupt();
                addSuppressedIfDistinct(failure, interruption);
            }
        }
    }

    static <R> R callWithErrorCapture(final Callable<? extends R> command, final Holder<Throwable> eHolder) {
        // A sibling may have failed while this task was queued. Even before its first traversal
        // check, a worker can invoke a user-supplied container or map factory.
        if (eHolder.value() != null) {
            return null;
        }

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
        if (asyncExecutorToUse != null && asyncExecutorToUse != DEFAULT_ASYNC_EXECUTOR && asyncExecutorToUse != specifiedAsyncExecutor) {
            asyncExecutorToUse.shutdown();
        }
    }

    /**
     * Owns the single child supplied for {@code appendIfEmpty} or a deferred join tail.
     * Closing and adoption decide under one lock who owns the child. Neither invokes a
     * supplier or a close handler under that lock.
     *
     * <p>Each {@code flatMap} producer may instead own many children in succession. It uses
     * {@link SequentialMappedStreamHolder} or {@link SequentialFlatMapObjIterator} to let a
     * concurrent pipeline close join the close of an exhausted child.</p>
     */
    static final class MappedStreamHolder {
        private BaseStream<?, ?, ?, ?, ?, ?, ?, ?> current;
        private boolean closed;

        /**
         * A buffered reader may finish evaluating its supplier after a short-circuiting
         * consumer has closed the pipeline. The reader then closes its own late child.
         *
         * @param mapped the supplied stream, possibly {@code null}
         * @return whether the pipeline accepted ownership
         */
        boolean adoptOrClose(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped) {
            synchronized (this) {
                if (!closed) {
                    current = mapped;
                    return true;
                }
            }

            if (mapped != null) {
                mapped.close();
            }

            return false;
        }

        // The pipeline close stack takes an accepted fallback directly, keeping
        // a late supplier responsible for closing a child it could no longer publish.
        private synchronized BaseStream<?, ?, ?, ?, ?, ?, ?, ?> takeForClose() {
            closed = true;
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = current;
            current = null;
            return mapped;
        }

        /** Closes the held stream, if any, and rejects later adoption. */
        @SuppressWarnings("resource")
        void close() {
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = takeForClose();

            if (mapped != null) {
                mapped.close();
            }
        }
    }

    // A lazy stage can select a previous stage, directly or through wrappers.
    // Inspect only links that are already known. Never run a supplier, move a
    // cursor or speculate about a later input of a concatenation here.
    interface SelectedInput {
        Iterator<?> selectedInput();

        static boolean circular(final Iterator<?> owner, Iterator<?> current) {
            Iterator<?> checkpoint = current;
            long steps = 0;
            while (current instanceof SelectedInput link) {
                if (current == owner) {
                    return true;
                }
                current = link.selectedInput();
                // A candidate might already contain a cycle that does not include owner.
                if (current == checkpoint) {
                    return true;
                }
                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = current;
                }
            }
            return false;
        }
    }

    interface LazyCursor extends SelectedInput {
        // A stop invalidates the source used by an enclosing appendIfEmpty probe.
        // Only revisit resolved links if a lazy stage stopped since the last probe.
        // A stop on an unrelated stream causes at most one extra check.
        AtomicLong STOPS = new AtomicLong();

        Iterator<?> openForRead(boolean next);

        static Iterator<?> unwrap(Iterator<?> input, final boolean next) {
            // Opening a supplier checks its already selected links for a back edge.
            // Do not cache the result, as an intermediate view can stop between reads.
            while (input instanceof LazyCursor lazy) {
                input = lazy.openForRead(next);
            }
            return input;
        }
    }

    // A map preserves availability and contributes a block of functions to next().
    // Adjacent maps are balanced by each stream family. A lazy stage between blocks
    // breaks that balance, so follow its chosen input without nesting Java calls.
    interface MappingCursor extends SelectedInput {
        static boolean hasLazyInput(Iterator<?> input) {
            while (input instanceof MappingCursor map) {
                input = map.selectedInput();
            }
            return input instanceof LazyCursor;
        }

        static boolean hasNextThroughMaps(final Iterator<?> source) {
            final long stamp = LazyCursor.STOPS.get();
            Iterator<?> input = LazyCursor.unwrap(source, false);
            while (input instanceof MappingCursor map) {
                input = LazyCursor.unwrap(map.selectedInput(), false);
            }
            return input != null && input.hasNext() && (stamp == LazyCursor.STOPS.get() || !Fallback.stoppedDuringProbe(source));
        }

        static Iterator<?> through(Iterator<?> input, final Class<?> type, final ArrayDeque<MappingCursor> pending) {
            while (type.isInstance(input)) {
                final MappingCursor map = (MappingCursor) input;
                pending.push(map);
                input = LazyCursor.unwrap(map.selectedInput(), true);
            }
            return input;
        }
    }

    // Consecutive ifEmpty stages need one source probe. Keep the links because a caller
    // can close any intermediate iterator between reads.
    interface EmptyActionCursor<I extends IteratorEx<?>> extends SelectedInput {
        EmptyAction<I> emptyAction();

        @Override
        default Iterator<?> selectedInput() {
            return emptyAction().input;
        }
    }

    static final class EmptyAction<I extends IteratorEx<?>> implements LocalRunnable {
        private final I empty;
        private I input;
        private Runnable action;
        private volatile boolean closed;
        private byte skipKind;
        private EmptyAction<I> upstream;

        @SuppressWarnings("unchecked")
        EmptyAction(final I input, final I empty, final Runnable action) {
            this.empty = empty;
            this.input = input == null ? empty : input;
            this.action = action;
            // Only adjacent views of the same iterator type are transparent here.
            upstream = input instanceof EmptyActionCursor<?> cursor ? (EmptyAction<I>) cursor.emptyAction() : null;
        }

        boolean hasNext() {
            if (action != null && initialize()) {
                return true;
            }
            // A source probe can close this view or an earlier stage.
            if (upstream == null) {
                return input.hasNext() && input != empty;
            }
            final I source = active();
            return source != empty && source.hasNext() && active() == source;
        }

        I get() {
            if (action != null) {
                initialize();
            }
            return upstream == null ? input : active();
        }

        I active() {
            EmptyAction<I> stage = this;
            EmptyAction<I> previous;
            while ((previous = stage.upstream) != null) {
                stage = previous;
            }
            return stage.input;
        }

        private boolean initialize() {
            if (closed) {
                return false;
            }

            final EmptyAction<I> previous = upstream;
            return decide(previous == null ? input.hasNext() : probe(previous));
        }

        private static boolean probe(EmptyAction<?> stage) {
            if (stage.action == null || stage.upstream == null) {
                return stage.hasNext();
            }

            // Avoid recursive descent for long chains. A failed source probe leaves all
            // decisions pending. A failed action commits only its own and earlier decisions.
            final Deque<EmptyAction<?>> pending = new ArrayDeque<>(4);
            EmptyAction<?> previous;
            while (stage.action != null && (previous = stage.upstream) != null) {
                pending.push(stage);
                stage = previous;
            }

            boolean present = stage.hasNext();
            while (!pending.isEmpty()) {
                stage = pending.pop();
                present = stage.action == null ? stage.hasNext() : stage.decide(present);
            }
            return present;
        }

        private boolean decide(final boolean present) {
            final Runnable callback = action;
            // A recursive read may have decided first, including consuming the available value.
            if (callback == null || closed) {
                return false;
            }

            action = null;
            if (!present) {
                input = empty;
                upstream = null;
                callback.run();
            }
            return present;
        }

        long remainingForCount() {
            // A pending action must still see an empty source, even when it has a size hint.
            final long available = ObjIteratorEx.wrappedSize(active());
            return available == 0 && action != null ? -1 : available;
        }

        int skipKind(final I source) {
            if (skipKind == 0) {
                skipKind = (byte) ObjIteratorEx.skipKind(source);
            }
            return skipKind;
        }

        void advanceResumably(final long n, final long[] left) {
            if (n <= 0) {
                return;
            }

            if (action != null) {
                left[0] = n; // A failed initial probe did not consume any of the gap.
            }

            final I source = get();
            if (source == empty) {
                return;
            }

            if (skipKind(source) == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                ObjIteratorEx.advanceAsBefore(source, n, left);
            } else {
                ObjIteratorEx.forwardResumableAdvance(source, n, left);
            }
        }

        @Override
        public void run() {
            input = empty;
            upstream = null;
            action = null;
            closed = true;
        }
    }

    interface FallbackCursor<I extends IteratorEx<?>> extends LazyCursor {
        Fallback<?, I> choice();

        @Override
        @SuppressWarnings("unchecked")
        default Iterator<?> openForRead(final boolean next) {
            final Fallback<?, I> stage = choice();
            return next ? stage.forNext((I) this) : stage.get((I) this);
        }

        @Override
        default Iterator<?> selectedInput() {
            return choice().selectedInput();
        }
    }

    /**
     * Selects the input of an appendIfEmpty stage on its first traversal. The specialized iterators
     * read the selected iterator directly, so primitive traversal and bulk skips stay unboxed.
     * Only initialization invokes a supplier or registers a child stream.
     */
    static final class Fallback<S extends BaseStream<?, ?, ?, ?, ?, ?, ?, ?>, I extends IteratorEx<?>> implements LocalRunnable {
        private final I empty;
        private final Function<S, I> iterator;
        private final MappedStreamHolder holder;
        private volatile I source;
        private volatile Supplier<? extends S> supplier;
        private volatile Function<Fallback<S, I>, I> collection;
        private volatile Throwable failure;
        // Once selected, the cursor changes only to the empty sentinel. Volatile publication
        // pairs with stop()'s volatile writes in a Dekker handshake so a concurrent close
        // cannot be reordered past selection or overwritten by choose().
        private volatile I selected;
        private volatile boolean stopped;
        private boolean nested;
        private int skipKind;

        Fallback(final I source, final I empty, final Supplier<? extends S> supplier, final Function<S, I> iterator) {
            this.source = source;
            this.empty = empty;
            this.supplier = supplier;
            this.iterator = iterator;
            holder = new MappedStreamHolder();
        }

        Fallback(final I source, final I empty, final Function<Fallback<S, I>, I> collection) {
            this.source = source;
            this.empty = empty;
            this.collection = collection;
            iterator = null;
            holder = null;
        }

        I selectedInput() {
            final I input = selected;
            final I primary = source;
            return stopped ? empty : input == null ? primary : input;
        }

        I get(final I owner) {
            final I input = selected;
            if (stopped) {
                return empty;
            }
            return input == null || nested ? resolve(owner, false, 0, null) : input;
        }

        I forNext(final I owner) {
            final I input = selected;
            if (stopped) {
                return empty;
            }
            return input == null || nested ? resolve(owner, true, 0, null) : input;
        }

        private I resolve(final I owner, final boolean next, final long n, final long[] left) {
            final I primary = source;
            if (stopped) {
                nested = false;
                return empty;
            }
            if (selected == null && !(primary instanceof LazyCursor || primary instanceof MappingCursor)) {
                final I input = init(owner);
                if (!nested) {
                    return input;
                }
            }

            final I result = resolveChain(owner, next, n, left);
            // A single selected wrapper can dispatch directly to its known leaf.
            // Longer paths must keep checking all intermediate aliases for close.
            final I current = selected;
            if (stopped) {
                nested = false;
                return empty;
            }
            if (nested && current instanceof SelectedInput chosen && result != empty && (current == result || chosen.selectedInput() == result)) {
                nested = false;
                return current;
            }
            return result;
        }

        private record PendingProbe<I extends IteratorEx<?>>(I owner, I source, PendingProbe<I> previous) {
        }

        // An appendIfEmpty stage first asks its original source for an element.
        // Descend through direct lazy stages, then complete those probes inside out.
        // A recursive read may have selected another branch in the meantime.
        @SuppressWarnings("unchecked")
        private I resolveChain(final I owner, final boolean next, final long n, final long[] left) {
            I node = owner;
            I checkpoint = owner;
            long steps = 0;
            I waiting = null;
            I probing = null;
            PendingProbe<I> pending = null;
            boolean mappedProbe = false;

            final long stamp = LazyCursor.STOPS.get();

            descend: while (true) {
                final I input;
                if (node instanceof FallbackCursor<?> cursor) {
                    final Fallback<?, I> stage = (Fallback<?, I>) cursor.choice();
                    final I choice = stage.selected;
                    final I primary = stage.source;
                    if (stage.stopped) {
                        input = stage.empty;
                    } else if (choice != null) {
                        input = choice;
                    } else if (primary instanceof LazyCursor || primary instanceof MappingCursor) {
                        if (waiting != null) {
                            pending = new PendingProbe<>(waiting, probing, pending);
                        }
                        waiting = node;
                        probing = primary;
                        input = primary;
                    } else {
                        input = stage.init(node);
                    }
                } else if (node instanceof MappingCursor map) {
                    input = (I) map.selectedInput();
                    mappedProbe = true;
                } else {
                    final ObjIteratorEx.DeferredInput<?> deferred = (ObjIteratorEx.DeferredInput<?>) node;
                    final Iterator<?> choice = deferred.open(next && waiting == null, n, left);
                    // A raw deferred iterator can supply a different iterator type.
                    // Keep the last adapter for its conversion and bulk operations.
                    input = choice == null ? empty
                            : choice.getClass() == owner.getClass() || choice.getClass() == node.getClass()
                                    || (waiting != null && choice instanceof MappingCursor) ? (I) choice : node;
                }

                if (input != node && (input instanceof LazyCursor || (waiting != null && input instanceof MappingCursor))) {
                    if (input == checkpoint) {
                        throw new IllegalStateException("Recursive appendIfEmpty input");
                    }
                    steps++;
                    if ((steps & (steps - 1)) == 0) {
                        checkpoint = input;
                    }
                    node = input;
                    continue;
                }

                while (waiting != null) {
                    final I parent = waiting;
                    final I primary = probing;
                    if (pending == null) {
                        waiting = null;
                    } else {
                        waiting = pending.owner;
                        probing = pending.source;
                        pending = pending.previous;
                    }
                    final boolean present = input.hasNext() && (stamp == LazyCursor.STOPS.get() || !stoppedDuringProbe(primary));
                    final Fallback<?, I> stage = (Fallback<?, I>) ((FallbackCursor<?>) parent).choice();
                    final I chosen = stage.choose(parent, primary, present);
                    if (present && chosen == primary) {
                        if (waiting != null && stamp != LazyCursor.STOPS.get()) {
                            // A stopped defer can finish the current probe, but the next
                            // outer stage must see its new state before polling again.
                            // Resume from the completed inner choice. The outer call
                            // has already entered its own input, even if it just stopped.
                            checkpoint = node = parent;
                            steps = 0;
                            continue descend;
                        }
                    } else {
                        node = parent;
                        checkpoint = parent;
                        steps = 0;
                        continue descend;
                    }
                }
                if (mappedProbe) {
                    // Availability crossed a map. Return the first mapping stage on the
                    // chosen path so the subsequent read still applies every function.
                    mappedProbe = false;
                    checkpoint = node = owner;
                    steps = 0;
                    continue;
                }
                return stamp != LazyCursor.STOPS.get() && stoppedDuringProbe(selected) ? empty : input;
            }
        }

        boolean isStopped() {
            return stopped || (nested && stoppedDuringProbe(selected));
        }

        // An inner stage may have been closed by the underlying hasNext().
        // Inspect known links only, without reopening or probing the source.
        private static boolean stoppedDuringProbe(Iterator<?> current) {
            Iterator<?> checkpoint = current;
            long steps = 0;
            while (current instanceof SelectedInput link) {
                if (current instanceof FallbackCursor<?> cursor) {
                    if (cursor.choice().stopped) {
                        return true;
                    }
                } else if (!(current instanceof ObjIteratorEx.DeferredInput<?> || current instanceof MappingCursor)) {
                    break;
                }
                current = link.selectedInput();
                if (current == checkpoint) {
                    throw new IllegalStateException("Recursive appendIfEmpty input");
                }
                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = current;
                }
            }
            return false;
        }

        private I init(final I owner) {
            final Throwable previous = failure;
            final I input = source;
            if (stopped) {
                return empty;
            }
            if (previous != null) {
                throw rethrowCachedFailure(previous);
            }

            // The probe can fail, close this stage, or initialize it recursively. Keep any choice
            // made by that nested call. A failure of the probe itself leaves it retryable.
            return choose(owner, input, input != null && input.hasNext());
        }

        @SuppressWarnings("resource")
        private I choose(final I owner, final I input, final boolean present) {
            final I chosen = selected;
            final Throwable nestedFailure = failure;
            final Function<Fallback<S, I>, I> values = collection;
            final Supplier<? extends S> factory = supplier;
            if (stopped) {
                return empty;
            }
            if (chosen != null) {
                return chosen;
            }
            if (nestedFailure != null) {
                throw rethrowCachedFailure(nestedFailure);
            }

            source = null;
            supplier = null;
            final I result;
            if (present) {
                result = input;
            } else {
                selected = empty; // A supplier re-entering the stage sees it empty.
                if (values != null) {
                    try {
                        result = values.apply(this);
                    } catch (final Throwable e) {
                        // Retry collection access without re-probing the exhausted source.
                        selected = null;
                        if (stopped) {
                            selected = empty;
                        }
                        throw e;
                    }
                } else {
                    S child = null;
                    try {
                        child = factory.get();
                        result = child == null || stopped ? empty : iterator.apply(child);
                        if (result == owner) {
                            child = null; // The caller still owns the stream being traversed.
                            throw new IllegalStateException("Stream supplier returned the appendIfEmpty stream itself");
                        }
                    } catch (final Throwable e) {
                        failure = e;
                        selected = null;
                        if (stopped) {
                            stop();
                        }
                        closeOpenedSource(child, e);
                        throw e;
                    }
                    if (!holder.adoptOrClose(child)) {
                        return empty;
                    }
                    if (SelectedInput.circular(owner, result)) {
                        // The child was accepted and remains owned until close.
                        // A retry must fail without opening another stream.
                        final IllegalStateException cycle = new IllegalStateException("Recursive appendIfEmpty input");
                        failure = cycle;
                        selected = null;
                        if (stopped) {
                            stop();
                        }
                        throw cycle;
                    }
                }
            }

            collection = null;
            nested = result instanceof LazyCursor;
            selected = result;
            // A concurrent close may have detached the active cursor before publication.
            if (stopped) {
                nested = false;
                selected = empty;
                return empty;
            }
            return result;
        }

        StreamBase<?, ?, ?, ?, ?, ?, ?, ?> suppliedOwner() {
            if (holder == null) {
                return null;
            }
            synchronized (holder) {
                return holder.current instanceof StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner ? owner : null;
            }
        }

        int skipKind(final I input) {
            if (input == empty) {
                // A reentrant probe may be looking at the temporary empty sentinel.
                return ObjIteratorEx.skipKind(input);
            }
            if (skipKind == 0) {
                skipKind = ObjIteratorEx.skipKind(input);
            }
            return skipKind;
        }

        void advanceResumably(final I owner, final long n, final long[] left) {
            if (n <= 0) {
                return;
            }
            I input = selected;
            if (stopped) {
                return;
            }
            if (input == null || nested) {
                left[0] = n; // A failed initialization has skipped nothing.
                input = resolve(owner, false, n, left);
                if (stopped) {
                    return;
                }
            }
            if (skipKind(input) == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                ObjIteratorEx.advanceAsBefore(input, n, left);
            } else {
                ObjIteratorEx.forwardResumableAdvance(input, n, left);
            }
        }

        void stop() {
            stopped = true;
            selected = empty;
            LazyCursor.STOPS.incrementAndGet();
            source = null;
            supplier = null;
            collection = null;
            failure = null;
        }

        private BaseStream<?, ?, ?, ?, ?, ?, ?, ?> takeForClose() {
            stop();
            return holder == null ? null : holder.takeForClose();
        }

        @Override
        public void run() {
            IOUtil.close(takeForClose());
        }
    }

    /**
     * Owns the children of a single producer in order. A sequential {@code flatMap} iterator is one producer.
     * Each {@link ParallelPrimitiveBuffer.FlatMapWorker} is also the only producer of its own children.
     * Pipeline close may race either producer.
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
     * object-output iterators and {@link ParallelIteratorStream.FlatMapWorker parallel workers} to avoid
     * an extra holder lookup and generic stream-close dispatch per child.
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

    static Logger logger() {
        Logger result = activeLogger;
        if (result == null) {
            result = LoggerFactory.getLogger(StreamBase.class);
            activeLogger = result;
        }
        return result;
    }

    final void warnIfCloseHandlers() {
        if (!isEmptyCloseHandlers(closeHandlers())) {
            final Logger logger = logger();
            if (logger.isWarnEnabled()) {
                logger.warn("Remember to close {} after iteration because it has close handlers", ClassUtil.getSimpleClassName(getClass()));
            }
        }
    }

    static void logActiveThreads(final int activeCount) {
        logger().info(
                "Creating a new thread pool to avoid deadlock when there are too many active threads running in the default thread pool. This new thread pool will be closed or shut down after execution. Core thread pool size: {}, Current active threads: {}",
                CORE_THREAD_POOL_SIZE, activeCount);
    }

    /**
     * How often an iterator scanning without emitting checks for a concurrent close. Examples
     * include repeated empty mappings, duplicate values, filtering, and a long skip. An inlined
     * loop over an endless source can otherwise reuse the initial value of an ordinary field
     * forever, stranding a buffered or parallel worker. The periodic volatile read goes on the
     * unproductive path. A plain check can still detect reentrant close after each callback.
     * The interval must be a power of two for the mask.
     */
    static final int SCAN_CLOSED_CHECK_INTERVAL = 1024;
    static final int SCAN_CLOSED_CHECK_MASK = SCAN_CLOSED_CHECK_INTERVAL - 1;

    // Collection-returning flatmap stages have no child stream to close. Keep the cursor on the iterator
    // itself and specialize by output type so primitive reads need no intermediate stream or extra holder.
    // Let each source scan empty groups in its own loop. This avoids a virtual call per skipped input.
    // A group is ready only after its iterator has reported an element. Store it before probing so
    // traversal can retry the same iterator if a probe fails. Counting must visit it too because a
    // collection size cannot account for callbacks or the unread portion of a group.
    // After a successful probe, count reads the current element directly. Calling next() there
    // would repeat the inner hasNext(), which can itself perform expensive work.
    // The mapper, isEmpty(), iterator() and hasNext() may all close the stream or read the same view.
    // Guard selection through the last probe, then allow downstream reads again. Detach each exhausted
    // iterator before touching the outer source so an exception cannot retain its collection.
    // A close on the producer thread is observed via closed. During long scans without output, also
    // sample the volatile flag written last by closeResource() so a buffered reader can cancel the scan.
    abstract static class CollectionMappedObjIterator<T> extends ObjIteratorEx<T> {
        private Iterator<? extends T> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<? extends T> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<? extends T> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<? extends T> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final T next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private T readCurrent() {
            final Iterator<? extends T> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return it.next();
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    abstract static class CollectionMappedByteIterator extends ByteIteratorEx {
        private Iterator<Byte> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<Byte> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<Byte> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<Byte> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final byte nextByte() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private byte readCurrent() {
            final Iterator<Byte> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final Byte value = it.next();
            return value == null ? (byte) 0 : value;
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    abstract static class CollectionMappedCharIterator extends CharIteratorEx {
        private Iterator<Character> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<Character> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<Character> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<Character> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final char nextChar() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private char readCurrent() {
            final Iterator<Character> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final Character value = it.next();
            return value == null ? (char) 0 : value;
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    abstract static class CollectionMappedShortIterator extends ShortIteratorEx {
        private Iterator<Short> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<Short> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<Short> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<Short> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final short nextShort() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private short readCurrent() {
            final Iterator<Short> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final Short value = it.next();
            return value == null ? (short) 0 : value;
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    abstract static class CollectionMappedIntIterator extends IntIteratorEx {
        private Iterator<Integer> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<Integer> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<Integer> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<Integer> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final int nextInt() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private int readCurrent() {
            final Iterator<Integer> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final Integer value = it.next();
            return value == null ? 0 : value;
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    abstract static class CollectionMappedLongIterator extends LongIteratorEx {
        private Iterator<Long> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<Long> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<Long> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<Long> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final long nextLong() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private long readCurrent() {
            final Iterator<Long> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final Long value = it.next();
            return value == null ? 0L : value;
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    abstract static class CollectionMappedFloatIterator extends FloatIteratorEx {
        private Iterator<Float> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<Float> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<Float> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<Float> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final float nextFloat() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private float readCurrent() {
            final Iterator<Float> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final Float value = it.next();
            return value == null ? 0f : value;
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    abstract static class CollectionMappedDoubleIterator extends DoubleIteratorEx {
        private Iterator<Double> cur;
        boolean closed;
        private boolean selecting;
        private volatile boolean closeRequested;

        abstract boolean mapNextGroup();

        final boolean stopScan(final int scanned) {
            return closed || ((scanned & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested);
        }

        final boolean open(final Collection<Double> group) {
            if (closed || N.isEmpty(group) || closed) {
                return false;
            }

            final Iterator<Double> it = group.iterator();
            if (closed || it == null) {
                return false;
            }

            cur = it;
            if (it.hasNext() && !closed) {
                return true;
            }

            cur = null;
            return false;
        }

        @Override
        public final boolean hasNext() {
            checkSelection(selecting);
            if (closed) {
                return false;
            }

            selecting = true;
            try {
                final Iterator<Double> it = cur;
                if (it != null && it.hasNext()) {
                    return !closed;
                }

                cur = null;
                return !closed && mapNextGroup();
            } finally {
                selecting = false;
            }
        }

        @Override
        public final double nextDouble() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private double readCurrent() {
            final Iterator<Double> it = cur;
            if (closed || it == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final Double value = it.next();
            return value == null ? 0d : value;
        }

        @Override
        public final long count() {
            long result = 0;
            while (hasNext()) {
                readCurrent();
                result = Math.incrementExact(result);
            }

            return result;
        }

        @Override
        public final void closeResource() {
            closed = true;
            cur = null;
            closeRequested = true;
        }
    }

    // Each sequential flatMap stage owns at most one child. The source-specific nextChild methods skip
    // null results, reject views of this cursor or the upstream and return null at the end of the input.
    // Until selection finishes, a nested traversal could replace the owned child and lose its close handler.
    // BUFFERED records the single pending read allowed if a close races a successful hasNext().
    // Wrappers such as cycled() can probe again before reading. After close, revalidate
    // only the pending child: some children discard buffered values, and no new child may open.
    // If a probe closes the pipeline, check that the child still supplies its value before
    // promising it. A child may stop on close, including during a subsequent count size check.
    // Only the producer clears cur. Primitive cursors use a plain close flag on the per-element path
    // to detect same-thread cancellation. The holder's volatile flag stops scans over empty children
    // when another thread closes the pipeline.
    // Keep probes and reads specialized by output type so primitive children need no boxing.
    // Only a known-size child may advance in bulk. A size hint can be capped at Long.MAX_VALUE, so
    // probe again after each skip. Probing also releases the child and runs its close handlers.
    // Start the running total at -skipped and apply a takeLast cap during addition so an oversized
    // intermediate count can still yield a representable result. A cap never stops mapper callbacks.
    // Primitive boxing and skip use the same terminal hook as cycles. A prefix request (limit)
    // must keep the ordinary short-circuiting walk. Only a zero-length prefix is guaranteed.
    abstract static class FlatMappedObjIterator<T> extends SequentialFlatMapObjIterator<T> {
        private ObjIteratorEx<? extends T> cur;
        private byte state;

        abstract Stream<? extends T> nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = isClosed();
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!isClosed() || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    release();
                }

                if (isClosed()) {
                    return false;
                }

                final Stream<? extends T> child = nextChild();
                if (child == null || !adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countForTerminal(0, Long.MAX_VALUE);
        }

        @Override
        protected final boolean preservesCallbacksOnCount() {
            return true;
        }

        @Override
        protected final long countForTerminal(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.next();
                    chunk = 1;
                }
                total = addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final T next() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.next();
        }
    }

    abstract static class FlatMappedByteIterator extends ByteIteratorEx {
        private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
        boolean closed;
        private ByteIteratorEx cur;
        private byte state;

        final boolean isClosed() {
            return mappedStream.isClosed();
        }

        abstract ByteStream nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = closed;
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!closed || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    mappedStream.release();
                }

                if (isClosed()) {
                    return false;
                }

                final ByteStream child = nextChild();
                if (child == null || !mappedStream.adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    mappedStream.releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    mappedStream.release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return length == 0;
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix ? -1 : countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.nextByte();
                    chunk = 1;
                }
                total = ObjIteratorEx.addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final byte nextByte() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.nextByte();
        }

        @Override
        public final void closeResource() {
            closed = true;
            mappedStream.close();
        }
    }

    abstract static class FlatMappedCharIterator extends CharIteratorEx {
        private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
        boolean closed;
        private CharIteratorEx cur;
        private byte state;

        final boolean isClosed() {
            return mappedStream.isClosed();
        }

        abstract CharStream nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = closed;
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!closed || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    mappedStream.release();
                }

                if (isClosed()) {
                    return false;
                }

                final CharStream child = nextChild();
                if (child == null || !mappedStream.adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    mappedStream.releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    mappedStream.release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return length == 0;
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix ? -1 : countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.nextChar();
                    chunk = 1;
                }
                total = ObjIteratorEx.addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final char nextChar() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.nextChar();
        }

        @Override
        public final void closeResource() {
            closed = true;
            mappedStream.close();
        }
    }

    abstract static class FlatMappedShortIterator extends ShortIteratorEx {
        private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
        boolean closed;
        private ShortIteratorEx cur;
        private byte state;

        final boolean isClosed() {
            return mappedStream.isClosed();
        }

        abstract ShortStream nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = closed;
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!closed || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    mappedStream.release();
                }

                if (isClosed()) {
                    return false;
                }

                final ShortStream child = nextChild();
                if (child == null || !mappedStream.adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    mappedStream.releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    mappedStream.release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return length == 0;
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix ? -1 : countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.nextShort();
                    chunk = 1;
                }
                total = ObjIteratorEx.addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final short nextShort() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.nextShort();
        }

        @Override
        public final void closeResource() {
            closed = true;
            mappedStream.close();
        }
    }

    abstract static class FlatMappedIntIterator extends IntIteratorEx {
        private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
        boolean closed;
        private IntIteratorEx cur;
        private byte state;

        final boolean isClosed() {
            return mappedStream.isClosed();
        }

        abstract IntStream nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = closed;
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!closed || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    mappedStream.release();
                }

                if (isClosed()) {
                    return false;
                }

                final IntStream child = nextChild();
                if (child == null || !mappedStream.adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    mappedStream.releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    mappedStream.release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return length == 0;
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix ? -1 : countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.nextInt();
                    chunk = 1;
                }
                total = ObjIteratorEx.addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final int nextInt() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.nextInt();
        }

        @Override
        public final void closeResource() {
            closed = true;
            mappedStream.close();
        }
    }

    abstract static class FlatMappedLongIterator extends LongIteratorEx {
        private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
        boolean closed;
        private LongIteratorEx cur;
        private byte state;

        final boolean isClosed() {
            return mappedStream.isClosed();
        }

        abstract LongStream nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = closed;
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!closed || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    mappedStream.release();
                }

                if (isClosed()) {
                    return false;
                }

                final LongStream child = nextChild();
                if (child == null || !mappedStream.adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    mappedStream.releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    mappedStream.release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return length == 0;
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix ? -1 : countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.nextLong();
                    chunk = 1;
                }
                total = ObjIteratorEx.addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final long nextLong() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.nextLong();
        }

        @Override
        public final void closeResource() {
            closed = true;
            mappedStream.close();
        }
    }

    abstract static class FlatMappedFloatIterator extends FloatIteratorEx {
        private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
        boolean closed;
        private FloatIteratorEx cur;
        private byte state;

        final boolean isClosed() {
            return mappedStream.isClosed();
        }

        abstract FloatStream nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = closed;
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!closed || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    mappedStream.release();
                }

                if (isClosed()) {
                    return false;
                }

                final FloatStream child = nextChild();
                if (child == null || !mappedStream.adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    mappedStream.releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    mappedStream.release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return length == 0;
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix ? -1 : countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.nextFloat();
                    chunk = 1;
                }
                total = ObjIteratorEx.addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final float nextFloat() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.nextFloat();
        }

        @Override
        public final void closeResource() {
            closed = true;
            mappedStream.close();
        }
    }

    abstract static class FlatMappedDoubleIterator extends DoubleIteratorEx {
        private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
        boolean closed;
        private DoubleIteratorEx cur;
        private byte state;

        final boolean isClosed() {
            return mappedStream.isClosed();
        }

        abstract DoubleStream nextChild();

        @Override
        public final boolean hasNext() {
            return select(false);
        }

        private boolean select(final boolean reading) {
            checkSelection(state == SELECTING);
            final boolean stopped = closed;
            if (stopped && state != BUFFERED) {
                cur = null;
                return false;
            }
            if (!stopped && reading && state == BUFFERED) {
                state = UNBUFFERED;
                return true;
            }

            state = SELECTING;
            boolean more = false;
            try {
                more = stopped ? cur.hasNext() : ((cur != null && cur.hasNext()) || advanceMapped()) && (!closed || cur.hasNext());
                return more;
            } finally {
                if (stopped && !more) {
                    cur = null;
                }
                state = more && !reading ? BUFFERED : UNBUFFERED;
            }
        }

        private boolean advanceMapped() {
            do {
                if (cur != null) {
                    cur = null;
                    mappedStream.release();
                }

                if (isClosed()) {
                    return false;
                }

                final DoubleStream child = nextChild();
                if (child == null || !mappedStream.adoptOrClose(child)) {
                    return false;
                }

                try {
                    cur = child.iteratorForPipeline();
                } catch (final Throwable e) { // NOSONAR
                    mappedStream.releaseOnFailure(e);
                    throw e;
                }

                if (cur == null) {
                    mappedStream.release();
                }
            } while (cur == null || !cur.hasNext());

            return true;
        }

        @Override
        public final long count() {
            return countRemaining(0, Long.MAX_VALUE);
        }

        @Override
        final boolean coversPrefixForCount(final long length) {
            return length == 0;
        }

        @Override
        final long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix ? -1 : countRemaining(skipped, cap);
        }

        private long countRemaining(final long skipped, final long cap) {
            long total = -skipped;
            while (hasNext()) {
                long chunk = 0;
                state = SELECTING;
                try {
                    final long available = isClosed() ? 0 : cur.remainingForCount();
                    if (available > 1 && !isClosed()) {
                        cur.advance(available);
                        chunk = available;
                    } else if (isClosed() && !cur.hasNext()) {
                        cur = null;
                        break;
                    }
                } finally {
                    state = UNBUFFERED;
                }

                if (chunk == 0) {
                    cur.nextDouble();
                    chunk = 1;
                }
                total = ObjIteratorEx.addCount(total, chunk, cap);
            }

            return Math.max(0, total);
        }

        @Override
        public final double nextDouble() throws NoSuchElementException {
            if (!select(true)) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return cur.nextDouble();
        }

        @Override
        public final void closeResource() {
            closed = true;
            mappedStream.close();
        }
    }

    // A selection cursor owns a single lookahead. SELECTING also protects the specialized bulk
    // loops, so a recursive callback cannot read a later candidate or steal the pending slot.
    // In a shortest zip, BUFFERED means all inputs have been probed. Keep earlier reads in the
    // cursor if a later one fails. The zip function may advance the next row once this one is complete.
    static final byte UNBUFFERED = 0;
    static final byte SELECTING = 1;
    static final byte BUFFERED = 2;
    static final byte EXHAUSTED = 3;
    // Predicate-controlled iteration can retry a failed test without repeating a successful step.
    static final byte UNTESTED = 4;

    static void checkSelection(final boolean selecting) {
        if (selecting) {
            throw new IllegalStateException("Recursive traversal while selecting the next element");
        }
    }

    // Probing the same iterator twice says nothing about whether it has two values.
    // Only earlier occurrences need a lookahead in a shortest zip. In a padded zip
    // all occurrences share an end marker instead, without reading ahead.
    @FunctionalInterface
    interface ZipAdapter<I extends Iterator<?>> {
        I wrap(I input, boolean padded);
    }

    record ZipInputs<I extends Iterator<?>>(I first, I second, I third) {
        static <I extends Iterator<?>> ZipInputs<I> aliases(final I a, final I b, final I c, final boolean padded, final ZipAdapter<I> adapter) {
            final boolean firstShared = a != null && (a == b || a == c);
            final boolean secondShared = b != null && b == c;
            if ((!firstShared && !secondShared) || (!padded && (knownEmpty(a) || knownEmpty(b) || knownEmpty(c)))) {
                return null;
            }

            if (!padded) {
                return new ZipInputs<>(firstShared ? adapter.wrap(a, false) : a, secondShared ? adapter.wrap(b, false) : b, c);
            }

            // At most one identity can occur twice among three inputs.
            if (firstShared) {
                final I shared = adapter.wrap(a, true);
                return new ZipInputs<>(shared, a == b ? shared : b, a == c ? shared : c);
            }

            final I shared = adapter.wrap(b, true);
            return new ZipInputs<>(a, shared, shared);
        }

        static <I extends Iterator<?>> void prepare(final I[] inputs, final boolean padded, final ZipAdapter<I> adapter) {
            if (inputs.length <= 8 && !hasAliases(inputs)) {
                return;
            }

            // A null stream opens as a shared empty cursor. It precludes a complete
            // row just like a missing iterator, so a repeated column needs no lookahead.
            if (!padded) {
                for (final I input : inputs) {
                    if (input == null || knownEmpty(input)) {
                        return;
                    }
                }
            }

            // Walk backward so each final occurrence stays unwrapped in a shortest zip.
            // An identity map keeps setup linear for wide rows.
            final IdentityHashMap<I, I> seen = new IdentityHashMap<>();
            for (int i = inputs.length - 1; i >= 0; i--) {
                final I input = inputs[i];
                if (input == null) {
                    continue;
                }

                final I later = seen.putIfAbsent(input, input);
                if (later != null) {
                    if (!padded) {
                        inputs[i] = adapter.wrap(input, false);
                    } else if (later == input) {
                        seen.put(input, adapter.wrap(input, true));
                    }
                }
            }

            if (padded) {
                for (int i = 0; i < inputs.length; i++) {
                    inputs[i] = seen.get(inputs[i]);
                }
            }
        }

        // Match only the built-in empty cursors. No user probe or lazy open is safe here.
        private static boolean knownEmpty(final Iterator<?> input) {
            return input instanceof ObjIteratorEx<?> && input == ObjIteratorEx.empty() || input instanceof IntIteratorEx && input == IntIteratorEx.empty()
                    || input instanceof LongIteratorEx && input == LongIteratorEx.empty()
                    || input instanceof DoubleIteratorEx && input == DoubleIteratorEx.empty()
                    || input instanceof CharIteratorEx && input == CharIteratorEx.empty() || input instanceof ByteIteratorEx && input == ByteIteratorEx.empty()
                    || input instanceof ShortIteratorEx && input == ShortIteratorEx.empty()
                    || input instanceof FloatIteratorEx && input == FloatIteratorEx.empty();
        }

        private static boolean hasAliases(final Iterator<?>[] inputs) {
            for (int i = 1; i < inputs.length; i++) {
                for (int j = 0; j < i; j++) {
                    if (inputs[i] != null && inputs[i] == inputs[j]) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    // Keep the source only here. The typed adapters capture the column so the
    // last probe can release a resource even while other columns keep producing.
    private static final class ZipColumn<I extends Iterator<?>> {
        private I input;
        private final boolean padded;
        private final MutableBoolean stopped;
        private boolean ready;

        ZipColumn(final I input, final boolean padded, final MutableBoolean stopped) {
            this.input = input;
            this.padded = padded;
            this.stopped = stopped;
        }

        boolean prefetch() {
            if (ready || input == null) {
                return false;
            }
            // A parallel worker can be closed while the source probe is in progress.
            if (!input.hasNext() || stopped != null && stopped.isTrue()) {
                input = null;
                return false;
            }
            return !padded;
        }

        boolean consume() {
            if (input == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final boolean buffered = ready;
            ready = false;
            return buffered;
        }
    }

    static <T> Iterator<? extends T> zipColumn(final Iterator<? extends T> input, final boolean padded, final MutableBoolean stopped) {
        final ZipColumn<Iterator<? extends T>> column = new ZipColumn<>(input, padded, stopped);

        // A stream collection stores its cursors in an ObjIteratorEx[] even when
        // viewed through the general Iterator[] zip implementation.
        return new ObjIteratorEx<>() {
            private T value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.next();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public T next() {
                if (!column.consume()) {
                    return column.input.next();
                }
                final T next = value;
                value = null;
                return next;
            }
        };
    }

    static ByteIterator zipByteColumn(final ByteIterator input, final boolean padded) {
        final ZipColumn<ByteIterator> column = new ZipColumn<>(input, padded, null);

        return new ByteIterator() {
            private byte value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.nextByte();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public byte nextByte() {
                return column.consume() ? value : column.input.nextByte();
            }
        };
    }

    static CharIterator zipCharColumn(final CharIterator input, final boolean padded) {
        final ZipColumn<CharIterator> column = new ZipColumn<>(input, padded, null);

        return new CharIterator() {
            private char value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.nextChar();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public char nextChar() {
                return column.consume() ? value : column.input.nextChar();
            }
        };
    }

    static ShortIterator zipShortColumn(final ShortIterator input, final boolean padded) {
        final ZipColumn<ShortIterator> column = new ZipColumn<>(input, padded, null);

        return new ShortIterator() {
            private short value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.nextShort();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public short nextShort() {
                return column.consume() ? value : column.input.nextShort();
            }
        };
    }

    static IntIterator zipIntColumn(final IntIterator input, final boolean padded) {
        final ZipColumn<IntIterator> column = new ZipColumn<>(input, padded, null);

        return new IntIterator() {
            private int value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.nextInt();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public int nextInt() {
                return column.consume() ? value : column.input.nextInt();
            }
        };
    }

    static LongIterator zipLongColumn(final LongIterator input, final boolean padded) {
        final ZipColumn<LongIterator> column = new ZipColumn<>(input, padded, null);

        return new LongIterator() {
            private long value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.nextLong();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public long nextLong() {
                return column.consume() ? value : column.input.nextLong();
            }
        };
    }

    static FloatIterator zipFloatColumn(final FloatIterator input, final boolean padded) {
        final ZipColumn<FloatIterator> column = new ZipColumn<>(input, padded, null);

        return new FloatIterator() {
            private float value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.nextFloat();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public float nextFloat() {
                return column.consume() ? value : column.input.nextFloat();
            }
        };
    }

    static DoubleIterator zipDoubleColumn(final DoubleIterator input, final boolean padded) {
        final ZipColumn<DoubleIterator> column = new ZipColumn<>(input, padded, null);

        return new DoubleIterator() {
            private double value;

            @Override
            public boolean hasNext() {
                if (column.prefetch()) {
                    value = column.input.nextDouble();
                    column.ready = true;
                }
                return column.input != null;
            }

            @Override
            public double nextDouble() {
                return column.consume() ? value : column.input.nextDouble();
            }
        };
    }

    // An iterator produced directly by concat. A mapping or filtering stage must still be traversed
    // through its own callbacks, so only a direct nested concat exposes its cursor.
    interface Concatenated extends SelectedInput {
        @Override
        default Iterator<?> selectedInput() {
            final ConcatCursor<?, ?> current = cursor();
            return current == null || current.closed ? null : current.active().input;
        }

        ConcatCursor<?, ?> cursor();
    }

    // Primitive concatenations share the slot and lookahead protocol. Only the final read
    // uses the specialized iterator method, so visiting a value never requires boxing.
    static final class BorrowedIterators<I extends Iterator<?>> {
        private ConcatSources<I> sources;
        private I current;
        private boolean ready;
        private boolean cacheProbe;
        private long version;

        BorrowedIterators(final Collection<? extends I> inputs) {
            sources = new ConcatSources<>(inputs);
        }

        boolean hasNext() {
            while (!ready) {
                if (current != null) {
                    final long before = version;
                    final boolean present = current.hasNext();
                    if (version != before || ready) {
                        continue; // A nested read consumed a value or moved to another occurrence of the same input.
                    }
                    if (present) {
                        ready = cacheProbe;
                        return true;
                    }
                    current = null;
                    version++;
                }
                if (sources == null || !sources.hasInput()) {
                    return false;
                }
                current = sources.take();
                cacheProbe = !canRepeatProbe(current);
                if (!sources.hasInput()) {
                    sources = null;
                }
                version++;
            }

            return true;
        }

        I nextInput() {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            ready = false;
            version++;
            return current;
        }
    }

    // An independently held iterator can consume a value between hasNext() and
    // next(). Only recheck built-in leaves. A successful custom probe can reserve
    // an item or run a callback and must still be delivered exactly once.
    interface ArrayCursor {
    }

    interface ProbeView {
        Iterator<?> probeInput();
    }

    static boolean canRepeatProbe(Iterator<?> input) {
        // These adapters only delegate hasNext() and hold immutable input links.
        while (input != null) {
            if (input instanceof DirectSelection || input instanceof ArrayCursor || input instanceof PrimitiveOrder || input instanceof SeriesOrder<?>) {
                return true;
            } else if (input instanceof ProbeView view) {
                input = view.probeInput();
            } else if (input instanceof ObjIteratorEx.Widening widening) {
                input = widening.input();
            } else if (input instanceof ObjIteratorEx<?> iterator) {
                if (iterator.canReadWithoutCallback()) {
                    return true;
                }
                input = iterator.inputForProbe();
            } else {
                return InternalUtil.isPlainListIterator(input) || InternalUtil.fixedIteratorSize(input) >= 0;
            }
        }
        return false;
    }

    /**
     * Tracks the active input and nested descent for one concatenation. A child has its own
     * cursor, so code called while closing an input can have moved it to the next sibling
     * when an enclosing traversal resumes.
     */
    static final class ConcatCursor<S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I extends Iterator<?>> {
        private static final byte NESTED = 0;
        private static final byte PROBE_ONCE = 1;
        private static final byte RECHECK = 2;

        private final ConcatSources<S> sources;
        private final Function<S, I> open;
        private int slot;
        private long version;
        S source;
        I input;
        private boolean ready;
        private byte leaf;
        private boolean opening;
        volatile boolean closed;
        private ArrayDeque<ConcatCursor<S, I>> path;

        ConcatCursor(final ConcatSources<S> sources, final Function<S, I> open) {
            this.sources = sources;
            this.open = open;
        }

        private boolean selectSource() {
            while (sources.hasInput()) {
                version++;
                slot = sources.claimSlot();
                source = sources.get(slot);
                if (source != null) {
                    opening = true;
                    try {
                        input = open.apply(source);
                    } finally {
                        opening = false;
                    }
                    // Array-backed streams create a fresh cursor on every traversal.
                    final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner = source;
                    leaf = input == null || input instanceof Concatenated ? NESTED
                            : owner.boundInput() == input && canRepeatProbe(input) ? RECHECK : PROBE_ONCE;
                    return true;
                }
            }
            return false;
        }

        private void finishSource() {
            // Detach before invoking user code. A close handler may re-enter this iterator and even
            // advance to the following input, which the caller must recheck on return.
            final S finished = source;
            final int finishedSlot = slot;
            source = null;
            input = null;
            leaf = NESTED;
            // A retained alias may have built a separate descent into this same child.
            if (path != null) {
                path.clear();
            }
            try {
                finished.close();
            } finally {
                // A concurrent pipeline close must be able to find and join this close until it ends.
                sources.release(finishedSlot);
            }
        }

        private ConcatCursor<S, I> active() {
            return path == null || path.isEmpty() ? this : path.peek();
        }

        boolean hasNext() {
            // Flat concatenations can check their current input without consulting the stack.
            if (closed) {
                return false;
            }
            if (leaf != NESTED) {
                if (ready) {
                    return true;
                }
                final I current = input;
                final long before = version;
                final boolean present = current.hasNext();
                // A nested read can consume the last value without moving to the next source.
                if (input == current && version == before) {
                    if (present || ready) {
                        final boolean open = !closed;
                        ready = leaf == PROBE_ONCE && open;
                        return open;
                    }
                    if (closed) {
                        return false;
                    }
                    finishSource();
                }
            }
            return seek();
        }

        @SuppressWarnings("unchecked")
        private boolean seek() {
            while (!closed) {
                final ConcatCursor<S, I> node = active();
                if (!node.closed && node.input == null) {
                    if (node.source != null) {
                        if (node.opening) {
                            throw new IllegalStateException("Recursive traversal while opening a concatenated stream");
                        }
                        // An earlier iterator acquisition failed. Release that input before retrying.
                        node.finishSource();
                        continue;
                    }
                    if (node.selectSource()) {
                        continue; // Activation itself may have closed this pipeline.
                    }
                }
                if (node.closed || node.input == null) {
                    if (node == this) {
                        path = null;
                        return false;
                    }
                    path.pop();
                    final ConcatCursor<S, I> parent = active();
                    // An alias can already have exhausted this child and moved to a sibling.
                    // Only finish the input we actually descended through.
                    if (parent.input instanceof Concatenated child && child.cursor() == node) {
                        parent.finishSource();
                    }
                } else if (node.ready) {
                    return true;
                } else if (node.input instanceof Concatenated child) {
                    // A direct child has the same stream and iterator kind. Keep its cursor, including
                    // any partial traversal, but let the outermost iterator own the active path.
                    final ConcatCursor<S, I> nested = (ConcatCursor<S, I>) child.cursor();
                    if (nested == null) {
                        node.finishSource();
                        continue;
                    }
                    if (path == null) {
                        path = new ArrayDeque<>();
                    }
                    nested.path = null;
                    path.push(nested);
                } else {
                    final I current = node.input;
                    final long before = node.version;
                    final boolean present = current.hasNext();
                    if (node.input == current && node.version == before && !closed && !node.closed) {
                        if (present || node.ready) {
                            node.ready = node.leaf == PROBE_ONCE;
                            return true;
                        }
                        node.finishSource();
                    }
                }
            }
            return false;
        }

        // Skip inside the active leaf without opening the next source. Its cached probe must
        // be invalidated even if this skip reached the end of the leaf.
        long skipSelectedSeries(final long limit) {
            final ConcatCursor<S, I> node = active();
            if (!closed && !node.closed && node.input instanceof IteratorEx<?> selected) {
                final long skipped = ObjIteratorEx.skipBufferedInput(selected, limit);
                if (skipped > 0) {
                    node.ready = false;
                    node.version++;
                    return skipped;
                }
            }
            return 0;
        }

        // A retained tail can discard the interior of one selected run, but only a
        // normal read may close that input and select the following stream.
        void advanceSelectedPrefix(final BigInteger count) {
            final ConcatCursor<S, I> node = active();
            if (!closed && !node.closed && node.input instanceof ObjIteratorEx<?> selected) {
                AbstractStream.advancePosition(selected, count, true);
                node.ready = false;
                node.version++;
            }
        }

        ConcatCursor<S, I> nextInput() {
            if (ready && !closed) {
                ready = false;
                version++;
                return this;
            }
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final ConcatCursor<S, I> node = active();
            node.ready = false;
            node.version++;
            return node;
        }
    }

    // Shared by the primitive concat(List) sources. A list iterator may reuse a single row buffer,
    // fail between rows, or close on its last probe. Read a row only once the previous one is gone.
    static final class ArrayChunks<A> {
        private static final Class<?> ARRAYS_AS_LIST_CLASS = Arrays.asList().getClass();

        private final ToIntFunction<A> lengthOf;
        private Iterator<A> source;
        private List<A> stable;
        private int rowsRead;
        private boolean reading;
        private int length;
        A current;
        int cursor;

        ArrayChunks(final List<A> values, final ToIntFunction<A> lengthOf) {
            this.lengthOf = lengthOf;
            source = values.iterator();

            if (values.getClass() == ArrayList.class || values.getClass() == ARRAYS_AS_LIST_CLASS || InternalUtil.isJdkImmutableList(values)) {
                stable = values;
            }
        }

        boolean hasNext() {
            return cursor < length || loadNext();
        }

        private boolean loadNext() {
            discardRow();
            for (A row = nextRow(); row != null; row = nextRow()) {
                final int size = lengthOf.applyAsInt(row);
                if (size > 0) {
                    current = row;
                    length = size;
                    return true;
                }
            }

            return false;
        }

        void discardRow() {
            current = null;
            cursor = length = 0;
        }

        // Null rows contribute no elements, so a null result always denotes exhaustion.
        A nextRow() {
            if (stable != null) {
                return readRow();
            }

            checkSelection(reading);
            if (source == null) {
                return null;
            }

            reading = true;
            try {
                return readRow();
            } finally {
                reading = false;
            }
        }

        private A readRow() {
            while (source.hasNext()) {
                final A row = source.next();
                rowsRead++;
                if (row != null) {
                    return row;
                }
            }

            source = null;
            stable = null;
            return null;
        }

        // A failed fetch leaves earlier rows consumed. Report that progress so step can
        // finish the rest of its gap without replaying or dropping any positions.
        void advance(final long n, final long[] left) {
            long remaining = n;

            try {
                while (remaining > 0) {
                    if (!hasNext()) {
                        if (left != null) {
                            left[0] = ObjIteratorEx.END_OF_SOURCE;
                        }
                        return;
                    }

                    final int step = (int) Math.min(remaining, length - cursor);
                    cursor += step;
                    remaining -= step;
                }
            } catch (final Throwable failure) {
                if (left != null) {
                    left[0] = remaining;
                }
                throw failure;
            }
        }

        long count() {
            checkSelection(reading);
            if (source == null) {
                return 0;
            }

            long size = length - cursor;
            discardRow();
            reading = true;
            try {
                while (source.hasNext()) {
                    final A row = source.next();
                    rowsRead++;
                    if (row != null) {
                        size = Math.addExact(size, lengthOf.applyAsInt(row));
                    }
                }

                source = null;
                stable = null;
                return size;
            } finally {
                reading = false;
            }
        }

        // Trusted JDK lists allow looking ahead without calling user code or changing the
        // current row. The actual copy still drains the original iterator for fail-fast checks.
        int stableSize() {
            if (stable == null) {
                return -1;
            }

            long size = length - cursor;
            for (int i = rowsRead, end = stable.size(); i < end; i++) {
                final A row = stable.get(i);
                if (row != null) {
                    if (row.getClass() != current.getClass()) {
                        return -1; // Report a malformed raw list when its iterator reaches that row.
                    }
                    size += lengthOf.applyAsInt(row);
                }
            }

            return checkedArraySize(size);
        }
    }

    // A group can be unbounded. If a buffered reader or parallel worker is building one when the consumer
    // closes the pipeline, stop without publishing a partial group or applying its finisher. Check only once
    // per batch. Remember the end seen inside a group so later hasNext() calls cannot reopen its source.
    static final class GroupScan<I extends Iterator<?>> {
        private StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner;
        private I input;
        private boolean scanning;

        GroupScan(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner, final I input) {
            this.owner = owner;
            this.input = input;
        }

        // Callbacks can see the result iterator while we still own the boundary element.
        // Keep it private until the group is complete, then allow the finisher to read ahead.
        boolean ready(final boolean pending) {
            checkSelection(scanning);
            if (pending) {
                return true;
            }

            scanning = true;
            try {
                return hasNext();
            } finally {
                scanning = false;
            }
        }

        I begin() {
            checkSelection(scanning);
            final I iter = input();
            scanning = true;
            return iter;
        }

        void end() {
            scanning = false;
        }

        I input() {
            if (input == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return input;
        }

        boolean hasNext() {
            if (input != null && !input.hasNext()) {
                owner = null;
                input = null;
            }

            return input != null;
        }

        boolean hasNextInGroup(final int size) {
            if ((size & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && owner != null && owner.isClosed()) {
                owner = null;
                input = null;
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return hasNext();
        }
    }

    // Intersection still consumes its input after the last match, including upstream callbacks. An ordinary
    // advance() does not say whether it reached the end. Preserve that signal when walking a batch, otherwise
    // the next hasNext() would poll an exhausted input again. Keep bulk skips for specialized sources.
    final void drainIntersection(final IteratorEx<?> input) {
        int kind = 0;
        long[] left = null;

        while (input.hasNext()) {
            if (ObjIteratorEx.supportsFailureAtomicAdvance(input)) {
                input.advance(Long.MAX_VALUE);
            } else {
                if (kind == 0) {
                    kind = ObjIteratorEx.skipKind(input);
                }

                if (kind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    input.advance(SCAN_CLOSED_CHECK_INTERVAL);
                } else {
                    if (left == null) {
                        left = new long[1];
                    }

                    ObjIteratorEx.forwardResumableAdvance(input, SCAN_CLOSED_CHECK_INTERVAL, left);
                    if (left[0] == ObjIteratorEx.END_OF_SOURCE) {
                        return;
                    }
                }
            }

            // An endless cycled source can skip Long.MAX_VALUE elements and still have more.
            if (isClosed()) {
                return;
            }
        }
    }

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

    // Most pipelines have no gate or inherit exactly one immutable snapshot. Only allocate a set
    // when joining distinct groups. Each close reservation is stored on its own stream.
    private static JdbcRowClose[] jdbcRowsIn(final Collection<? extends Runnable> handlers) {
        if (handlers == null) {
            return null;
        }

        JdbcRowClose[] first = null;
        LinkedHashSet<JdbcRowClose> rows = null;
        for (final Runnable handler : handlers) {
            final JdbcRowClose[] next;
            if (handler instanceof JdbcRowClose row) {
                next = new JdbcRowClose[] { row };
            } else if (handler instanceof CloseHandlerGroup group && group.jdbcRows != null) {
                next = group.jdbcRows;
            } else {
                continue;
            }

            if (first == null) {
                first = next;
            } else if (first != next) {
                if (rows == null) {
                    rows = new LinkedHashSet<>(Arrays.asList(first));
                }
                Collections.addAll(rows, next);
            }
        }
        return rows == null ? first : rows.toArray(new JdbcRowClose[0]);
    }

    /** Orders JDBC or writer cleanup after the outermost active row, and subsequent handlers after cleanup. */
    static final class JdbcRowClose implements LocalRunnable {
        private Runnable release;
        private Thread owner;
        private int depth;
        // deep review 2026-11-30 (round 13, F1): the record (InternalUtil.newCloseWait) of the in-flight row while other
        // threads wait for it, in the record of waiting closers that streams share with Seq.
        private Object rowWait;
        private volatile boolean closed;
        private boolean closedByOwner;
        private LinkedHashMap<Object, Runnable> deferred;

        JdbcRowClose(final Runnable release) {
            this.release = N.checkArgNotNull(release, cs.closeHandler);
        }

        boolean isClosed() {
            return closed;
        }

        // Called only by the row owner. A self-close omits the trailing separator, whereas an
        // external closer waits for the entire line, including its separator.
        boolean closedByOwner() {
            return closedByOwner;
        }

        void begin() {
            if (!tryBegin()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
        }

        synchronized boolean tryBegin() {
            if (closed) {
                return false;
            }

            if (depth++ == 0) {
                owner = Thread.currentThread();
            }

            return true;
        }

        synchronized boolean deferIfOwner(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            if (owner != Thread.currentThread()) {
                return false;
            }
            closed = true;
            closedByOwner = true;
            defer(stream);
            return true;
        }

        synchronized boolean awaitOrDefer(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> stream) {
            closed = true;
            while (depth > 0) {
                final Thread me = Thread.currentThread();
                if (owner == me || me.isInterrupted()) {
                    closedByOwner |= owner == me;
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
                    // Cleanup may have claimed the gate by the time a row waiter wakes. Register
                    // against that new owner before waiting again, so end() can signal this thread.
                    wait();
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
                    notifyAll();
                }
                owner = null;
                pending = deferred;
                deferred = null;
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
        public void run() {
            final Runnable action;
            synchronized (this) {
                if (awaitOrDefer(null) || release == null) {
                    return;
                }

                // A flush can close another pipeline whose own flush closes this one. Publish cleanup
                // as an active row so related stages can wait or defer without holding either monitor.
                action = release;
                release = null;
                owner = Thread.currentThread();
                depth = 1;
            }

            Throwable failure = null;
            try {
                action.run();
            } catch (final Throwable e) {
                failure = e;
                throw e;
            } finally {
                end(failure);
            }
        }
    }

    // The zero-length target never holds an element and can be reused across snapshots.
    private static final Runnable[] EMPTY_HANDLERS = new Runnable[0];

    /** A shared inherited-handler snapshot; its completed contents are released after closing. */
    private static final class CloseHandlerGroup implements LocalRunnable {
        private volatile Runnable[] handlers;

        private final JdbcRowClose[] jdbcRows;

        CloseHandlerGroup(final Collection<? extends Runnable> handlers) {
            this.handlers = handlers.toArray(EMPTY_HANDLERS);
            jdbcRows = jdbcRowsIn(Arrays.asList(this.handlers));
        }

        private CloseHandlerGroup(final LocalRunnable first, final LocalRunnable second, final ParentCloseHandler link) {
            handlers = new Runnable[] { first, second, link };
            jdbcRows = first instanceof CloseHandlerGroup group ? group.jdbcRows : null;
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
    private static class CloseHandlerFrame {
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
     * Memoizes a deferred stream and owns its cleanup. A traversal invokes the supplier at
     * most once. Further traversals see the supplied stream, its original failure, or
     * {@code null} after successful cleanup.
     *
     * <p>Closing stops the associated iterator before visiting the supplied stream. The
     * pipeline uses the same iterative close traversal as concatenation. Calling this handler
     * directly delegates to {@link #closeSupplied()}. Neither path opens an unused stream or
     * retries a failed supplier.</p>
     *
     * @param <S> the type of the supplied stream
     */
    @SuppressWarnings("rawtypes")
    static final class DeferredSupplier<S extends StreamBase> implements Supplier<S>, LocalRunnable {
        private static final VarHandle STOP;

        static {
            try {
                STOP = MethodHandles.lookup().findVarHandle(DeferredSupplier.class, "stop", ObjIteratorEx.DeferredInput.class);
            } catch (final ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private static final int NOT_CALLED = 0;
        private static final int SUCCEEDED = 1;
        private static final int FAILED = 2;
        // The supplied stream was closed and released, or the handler ran before any traversal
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
        @SuppressWarnings("unused") // cleared through STOP
        private volatile ObjIteratorEx.DeferredInput<?> stop;

        DeferredSupplier(final Supplier<? extends S> supplier) {
            this.supplier = supplier;
        }

        // Register the iterator once, before exposing the deferred stream to a caller.
        LocalRunnable closeHandler(final ObjIteratorEx.DeferredInput<?> stop) {
            this.stop = stop;
            return this;
        }

        // Claim the shared handler once, even if a sibling stage closes concurrently.
        // Never wait for the supplier lock until the iterator has been stopped.
        private boolean stopOnce() {
            final ObjIteratorEx.DeferredInput<?> action = (ObjIteratorEx.DeferredInput<?>) STOP.getAndSet(this, null);
            if (action == null) {
                return false;
            }
            action.stop();
            return true;
        }

        @Override
        public void run() {
            if (stopOnce()) {
                closeSupplied(); // direct handler invocation outside the pipeline close stack
            }
        }

        void setDeferredStream(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> deferredStream) {
            this.deferredStream = deferredStream;
        }

        /**
         * Returns the supplied stream, invoking the supplier on the first call; a failure of that call is rethrown on
         * every call. A call that comes after the handler closed the supplied stream, or marked a supplier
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
         * call it is not invoked again. A failed call leaves a stream to close only if the supplier was re-entered and
         * the supplier still returned a stream. That stream is closed here, or immediately by the failing call when this handler is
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
                releaseSupplied();
            }
        }

        private void releaseSupplied() {
            synchronized (lock) {
                if (state == SUCCEEDED) {
                    state = CLOSED; // before clearing supplied, see supply()
                }

                supplied = null;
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
                            addSuppressedIfDistinct(e, recursion); // a fatal error: the recursion failure is kept as context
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
                    addSuppressedIfDistinct(closeFailure, rejection);
                } catch (final Throwable ignored) { //NOSONAR
                    // Recording context must not replace the fatal error, even if it runs out of memory.
                }

                throw closeFailure;
            } catch (final Throwable closeFailure) { // NOSONAR: reported with the rejection
                addSuppressedIfDistinct(rejection, closeFailure);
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
         * AtomicInteger calls = new AtomicInteger();
         * Runnable closeHandler = calls::incrementAndGet;
         * LocalRunnable local = LocalRunnable.wrap(closeHandler);
         * local.run();
         * local.run();
         * calls.get();   // returns 1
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
         * AutoCloseable closeable = new StringReader("example");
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
     * The first call to {@code take()} claims the parent for the close stack or a direct {@code run()}.
     * It clears the shared reference so later calls, from any thread, have nothing to close.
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

        private volatile StreamBase<?, ?, ?, ?, ?, ?, ?, ?> parent;

        ParentCloseHandler(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> parent) {
            this.parent = parent;
        }

        StreamBase<?, ?, ?, ?, ?, ?, ?, ?> take() {
            return (StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) PARENT.getAndSet(this, null);
        }

        @SuppressWarnings("resource") // closed right below; a false positive, as in SequentialMappedStreamHolder.release()
        @Override
        public void run() {
            final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> s = take();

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

    // Primitive symmetric differences consume the left stream first, then emit unmatched
    // right-hand values in encounter order. Keep one primitive value while its run is pending.
    interface SymmetricDifferenceCursor<E> extends IteratorEx<E> {
        boolean selectOccurrences(E value, int occurrences);

        int consumeBuffered(long limit);

        default boolean nextUnmatched(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> owner, final Iterator<? extends E> values,
                final Iterator<? extends Multiset.Entry<? extends E>> entries) {
            int scanned = 0;
            while (entries != null ? entries.hasNext() : values != null && values.hasNext()) {
                if ((++scanned & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && owner.isClosed()) {
                    return false;
                }

                if (entries != null) {
                    final Multiset.Entry<? extends E> entry = entries.next();
                    final int count = entry.count();
                    if (count > 0 && selectOccurrences(entry.element(), count)) {
                        return true;
                    }
                } else if (selectOccurrences(values.next(), 1)) {
                    return true;
                }
            }

            return false;
        }

        default long countOccurrences() {
            long count = 0;
            while (hasNext()) {
                count = Math.addExact(count, consumeBuffered(Long.MAX_VALUE));
            }
            return count;
        }

        // A failed probe can follow an entire compact run. Report just the unconsumed
        // suffix to a step or skip cursor so a retry never replays the successful part.
        default void skipOccurrences(long n, final long[] left) {
            try {
                while (n > 0) {
                    if (!hasNext()) {
                        if (left != null) {
                            left[0] = ObjIteratorEx.END_OF_SOURCE;
                        }
                        return;
                    }

                    n -= consumeBuffered(n);
                }
            } catch (final Throwable e) {
                if (left != null) {
                    left[0] = n;
                }
                throw e;
            }
        }
    }

    /**
     * Direct-addressed frequency table for chars and shorts, grouped by the high byte.
     * A short uses its unsigned bit pattern so all keys fit in the same 16-bit domain.
     */
    static final class Counts16 {
        private int expandedPages;
        long[][] pages;
        // Initial totals for the two-phase iterators. Only the per-key counts change during traversal.
        long total;
        long nullCount;

        private Counts16() {
        }

        /**
         * Counts entries for intersection, difference or symmetric difference. Only symmetric
         * difference needs null occurrences and validates that all other values have the required type.
         *
         * @param c input collection, possibly {@code null}
         * @param type {@code Character.class} or {@code Short.class}
         * @param symmetric whether to retain all unmatched occurrences from the collection
         * @return the initial counts, with no pages allocated if there are no eligible keys
         */
        static Counts16 of(final Collection<?> c, final Class<?> type, final boolean symmetric) {
            final Counts16 result = new Counts16();
            if (N.isEmpty(c)) {
                return result;
            }

            final var entries = InternalUtil.occurrenceEntries(c);
            if (entries != null) {
                for (final Multiset.Entry<?> entry : entries) {
                    final int count = entry.count();
                    if (count > 0) {
                        final Object element = entry.element();
                        if (symmetric || type.isInstance(element)) {
                            result.add(element, count, type);
                        }
                    }
                }
            } else if (symmetric) {
                for (final Object element : c) {
                    result.add(element, 1, type);
                }
            } else if (type == Character.class) {
                for (final Object element : c) {
                    if (element instanceof Character key) {
                        result.addKey(key, 1);
                    }
                }
            } else {
                for (final Object element : c) {
                    if (element instanceof Short key) {
                        result.addKey(key & 0xffff, 1);
                    }
                }
            }

            return result;
        }

        private void add(final Object element, final int count, final Class<?> type) {
            if (element == null) {
                nullCount += count;
                total += count;
            } else {
                addKey(type == Character.class ? (Character) element : (Short) element & 0xffff, count);
            }
        }

        private void addKey(final int key, final int count) {
            final int high = key >>> 8;
            final int low = key & 0xff;
            total += count;

            if (pages == null) {
                pages = new long[256][];
            }

            long[] page = pages[high];
            if (page == null || low >= page.length) {
                page = allocatePage(page, low);
                pages[high] = page;
            }

            page[low] += count;
        }

        private long[] allocatePage(final long[] page, final int low) {
            // Sparse keys often use only the first few slots. Grow each page at most once.
            // After repeated expansions on dense inputs, start subsequent pages at full size.
            if (page == null) {
                return new long[expandedPages >= 4 ? 256 : Math.max(16, low + 1)];
            }

            expandedPages++;
            return Arrays.copyOf(page, 256);
        }

        static boolean removeOne(final long[][] pages, final int key) {
            final long[] page = pages[(key >>> 8) & 0xff];
            final int low = key & 0xff;
            if (page == null || low >= page.length || page[low] == 0) {
                return false;
            }

            page[low]--;
            return true;
        }

        static int removeUpTo(final long[][] pages, final int key, final int limit) {
            final long[] page = pages[(key >>> 8) & 0xff];
            final int low = key & 0xff;
            if (page == null || low >= page.length) {
                return 0;
            }

            final int taken = (int) Math.min(limit, page[low]);
            page[low] -= taken;
            return taken;
        }
    }

    /**
     * Batches additions to a default multiset without reserving 256 KiB for a small alphabet.
     * Preserve first insertion order so hash collisions and table growth match one add per element.
     * Shorts use their unsigned bit pattern while counting and are restored before insertion.
     */
    static final class MultisetCounts16 {
        private char[] order = new char[64];
        private int size;
        private final int[][] pages = new int[256][];

        private int[] pageFor(final char key) {
            final int high = key >>> 8;
            int[] page = pages[high];
            if (page == null) {
                pages[high] = page = new int[256];
            }
            return page;
        }

        private void remember(final char key) {
            if (size == order.length) {
                order = Arrays.copyOf(order, size << 1);
            }

            order[size++] = key;
        }

        // Initial counts come from a prefix, once for each distinct key.
        void seed(final char key, final int count) {
            remember(key);
            pageFor(key)[key & 0xff] = count;
        }

        // An array slice can hold at most Integer.MAX_VALUE elements.
        void increment(final char key) {
            if (pageFor(key)[key & 0xff]++ == 0) {
                remember(key);
            }
        }

        // Single adds must preserve Multiset's own exception when the key is already at the limit.
        boolean tryIncrement(final char key) {
            final int[] page = pageFor(key);
            final int index = key & 0xff;
            final int previous = page[index];
            if (previous == Integer.MAX_VALUE) {
                return false;
            }
            page[index] = previous + 1;
            if (previous == 0) {
                remember(key);
            }
            return true;
        }

        void copyCharsTo(final Multiset<Character> result) {
            for (int i = 0; i < size; i++) {
                final char key = order[i];
                result.setCount(key, pages[key >>> 8][key & 0xff]);
            }
        }

        void copyShortsTo(final Multiset<Short> result) {
            for (int i = 0; i < size; i++) {
                final char key = order[i];
                result.setCount((short) key, pages[key >>> 8][key & 0xff]);
            }
        }
    }

    /** Shared sizing and hash functions for the primitive distinct sets and frequency tables. */
    static final class PrimitiveHash {
        static final int MAX_CAPACITY = 1 << 29;
        static final int MAX_PROBES = 64;

        private PrimitiveHash() {
        }

        static int tableSizeFor(final int expectedSize) {
            // Source size is only an upper bound on distinct keys. Limit speculative allocation.
            final int expected = Math.min(expectedSize, 256);
            int capacity = 16;

            while (threshold(capacity) < expected) {
                capacity <<= 1;
            }

            return capacity;
        }

        // Grow only after this many keys. Twelve distinct keys still fit in the initial 16 slots.
        static int threshold(final int capacity) {
            return capacity - (capacity >>> 2);
        }

        static int mix(int x) {
            x ^= x >>> 16;
            x *= 0x7feb352d;
            x ^= x >>> 15;
            x *= 0x846ca68b;
            return x ^ (x >>> 16);
        }

        static int mix(long x) {
            x ^= x >>> 33;
            x *= 0xff51afd7ed558ccdL;
            x ^= x >>> 33;
            x *= 0xc4ceb9fe1a85ec53L;
            return (int) (x ^ (x >>> 33));
        }
    }

    // Boxing-free primitive open-addressing distinct sets shared by Array/Iterator Int/Float/Long/Double streams,
    // with a bounded probe fallback to HashSet on adversarial hash collisions.
    static final class IntDistinctSet {
        private boolean hasZero;
        private int[] table;
        private int size;
        private int threshold;
        private Set<Integer> fallback;

        IntDistinctSet(final int expectedSize) {
            final int cap = PrimitiveHash.tableSizeFor(expectedSize);
            table = new int[cap];
            threshold = PrimitiveHash.threshold(cap);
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
            int slot = PrimitiveHash.mix(value) & mask;
            int probes = 0;

            while (true) {
                final int existing = t[slot];

                if (existing == 0) {
                    t[slot] = value;

                    if (++size > threshold) {
                        grow();
                    }

                    return true;
                }

                if (existing == value) {
                    return false;
                }

                if (++probes >= PrimitiveHash.MAX_PROBES) {
                    // A 64-slot run is statistically expected on ordinary data once a linear-probing table at load
                    // 0.5..0.75 holds a few thousand values (cluster length grows with log n), so grow first. Only a
                    // long run in a sparse table (load < 1/4) indicates adversarial collisions -> HashSet fallback.
                    if (size >= (t.length >> 2) && t.length < PrimitiveHash.MAX_CAPACITY) {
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

            if (old.length >= PrimitiveHash.MAX_CAPACITY) {
                migrateToFallback();
                return;
            }

            final int newCap = old.length << 1;
            final int[] next = new int[newCap];
            final int mask = newCap - 1;

            for (final int v : old) {
                if (v != 0) {
                    int slot = PrimitiveHash.mix(v) & mask;

                    while (next[slot] != 0) {
                        slot = (slot + 1) & mask;
                    }

                    next[slot] = v;
                }
            }

            table = next;
            threshold = PrimitiveHash.threshold(newCap);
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
        private boolean hasZero;
        private long[] table;
        private int size;
        private int threshold;
        private Set<Long> fallback;

        LongDistinctSet(final int expectedSize) {
            final int cap = PrimitiveHash.tableSizeFor(expectedSize);
            table = new long[cap];
            threshold = PrimitiveHash.threshold(cap);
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
            int slot = PrimitiveHash.mix(value) & mask;
            int probes = 0;

            while (true) {
                final long existing = t[slot];

                if (existing == 0L) {
                    t[slot] = value;

                    if (++size > threshold) {
                        grow();
                    }

                    return true;
                }

                if (existing == value) {
                    return false;
                }

                if (++probes >= PrimitiveHash.MAX_PROBES) {
                    // A 64-slot run is statistically expected on ordinary data once a linear-probing table at load
                    // 0.5..0.75 holds a few thousand values (cluster length grows with log n), so grow first. Only a
                    // long run in a sparse table (load < 1/4) indicates adversarial collisions -> HashSet fallback.
                    if (size >= (t.length >> 2) && t.length < PrimitiveHash.MAX_CAPACITY) {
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

            if (old.length >= PrimitiveHash.MAX_CAPACITY) {
                migrateToFallback();
                return;
            }

            final int newCap = old.length << 1;
            final long[] next = new long[newCap];
            final int mask = newCap - 1;

            for (final long v : old) {
                if (v != 0L) {
                    int slot = PrimitiveHash.mix(v) & mask;

                    while (next[slot] != 0L) {
                        slot = (slot + 1) & mask;
                    }

                    next[slot] = v;
                }
            }

            table = next;
            threshold = PrimitiveHash.threshold(newCap);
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
