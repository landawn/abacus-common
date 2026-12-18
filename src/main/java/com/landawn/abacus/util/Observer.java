/*
 * Copyright (C) 2017 HaiYang Li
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

package com.landawn.abacus.util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RunnableScheduledFuture;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A reactive stream implementation that provides asynchronous event processing with operators
 * similar to RxJava's Observable. This class supports various stream operations including
 * filtering, mapping, throttling, and time-based operations.
 *
 * <p>The Observer pattern implementation allows for asynchronous data streams with cooperative
 * cancellation (via {@link #limit(long)}). Event delivery by the built-in timed operators is
 * serialized where required, but pipeline construction is not thread-safe. An instance is a
 * single-use pipeline and accepts exactly one subscription.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Observer.of(Arrays.asList(1, 2, 3, 4, 5))
 *     .filter(n -> n % 2 == 0)
 *     .map(n -> n * 2)
 *     .observe(System.out::println);
 * }</pre>
 *
 * <p>The pipeline is mutable and construction is not thread-safe. Same-type operators return the
 * current stage; type-changing operators return a new typed stage and invalidate previous handles.
 * Continue and subscribe through the returned stage. Stale handles and all operators after subscription
 * throw {@link IllegalStateException}, including no-op operators. Invalid arguments preserve the current
 * stage; an unexpected failure while appending a type-changing operator seals the pipeline.</p>
 *
 * <p>Custom sources must use the protected subscription and dispatcher hooks and deliver terminal values
 * generically. Typed stages forward subscription to the source owner with authorization limited to the
 * calling thread and cleared on return. Intermediate operators on a typed stage use private owner
 * implementations; custom public operator overrides on the original source are not reinvoked.</p>
 *
 * <p>Source and timed operator callbacks are serialized for each subscription. Reaching a limit or
 * encountering an exception stops source scheduling, wakes a pending queue poll, releases timed
 * operator state, and delivers at most one terminal callback. Normal completion flushes downstream
 * buffers within their limits; errors discard pending values. Caller-owned queues are not closed.
 * Already-running caller code, including iterator methods and callbacks, must return cooperatively.</p>
 * <p>Outside Android, queue and iterator sources run each subscription on its own platform daemon thread.
 * There is no fixed source-thread limit; each active source occupies an OS thread, including while waiting.
 * Timer and interval sources use the scheduled executors. Distinct operators retain their uniqueness
 * history during an active subscription and release it when the subscription terminates. Built-in sources
 * release their callback chain at termination. An active queue or iterator task retains its input only
 * until the task returns.</p>
 * <p>A fatal {@link Error} also stops the subscription and releases timed state, then propagates
 * unchanged from the failing task. It does not invoke an additional terminal callback. Failures
 * while submitting or starting source work likewise release resources before propagating.</p>
 *
 * <p>Every thread an observer runs on is a daemon thread, and the shared pools are stopped without waiting
 * when the JVM exits: a subscription that is still running is interrupted, receives no terminal callback,
 * and does not delay the exit. Complete a queue source with {@link #complete(BlockingQueue)}, or bound the
 * subscription with {@link #limit(long)}, when a subscriber has to finish before the JVM goes away.</p>
 *
 * @param <T> the type of elements emitted by this Observer
 * @see Timed
 */
public abstract class Observer<T> {

    private static final AtomicInteger WORKER_ID = new AtomicInteger();

    private static final Object NONE = new ClassUtil.None();

    private static final Object COMPLETE_FLAG = new ClassUtil.None();

    /**
     * Legacy interval multiplier retained for source and binary compatibility. Current timed
     * operators schedule against their exact configured interval and do not use this value.
     */
    protected static final double INTERVAL_FACTOR = 3;

    /** A no-op {@code Runnable} used as the default completion handler when none is specified. */
    protected static final Runnable EMPTY_ACTION = () -> {
        // Do nothing;
    };

    /**
     * Default error handler used when no {@code onError} consumer is supplied by the caller.
     * Rethrows the received {@code Exception} wrapped in a {@code RuntimeException}.
     */
    protected static final Consumer<Exception> ON_ERROR_MISSING = t -> {
        throw new RuntimeException(t);
    };

    /**
     * Shared executor for {@link #of(BlockingQueue) queue}, {@link #of(Collection) collection} and
     * {@link #of(Iterator) iterator} subscriptions. Each asynchronous emission loop uses its own
     * daemon platform thread, except on Android where it uses {@link AndroidUtil#getThreadPoolExecutor()}.
     */
    protected static final Executor asyncExecutor;

    /**
     * Set by the shutdown hook installed by {@link #stopOnJvmExit(ExecutorService)} immediately before the pool
     * threads are interrupted, so that the interrupt is recognised as a library-initiated stop rather than a
     * failure of the source being observed.
     */
    private static volatile boolean jvmShuttingDown = false;

    static {
        if (IOUtil.IS_PLATFORM_ANDROID) {
            asyncExecutor = AndroidUtil.getThreadPoolExecutor();
        } else {
            // Queue sources can wait indefinitely, so each subscription needs its own thread. Callbacks
            // run under eventGate and can block; platform threads avoid pinning virtual-thread carriers
            // on JDK 21-23. This deliberately costs one OS thread per active source.
            final ExecutorService sourceExecutor = Executors.newThreadPerTaskExecutor(daemonThreadFactory("abacus-observer-async-"));
            asyncExecutor = sourceExecutor;
            stopOnJvmExit(sourceExecutor);
        }
    }

    /**
     * Scheduled executor used by intermediate operators (debounce, throttleLast and buffer)
     * to schedule deferred or periodic tasks within the processing pipeline.
     */
    protected static final ScheduledThreadPoolExecutor schedulerForIntermediateOp = new ObserverScheduler("abacus-observer-intermediate-");

    /**
     * Schedules emissions from {@link #timer(long) timers} and {@link #interval(long) periodic sources}.
     */
    protected static final ScheduledThreadPoolExecutor schedulerForObserveOp = new ObserverScheduler("abacus-observer-terminal-");

    static {
        stopOnJvmExit(schedulerForIntermediateOp);
        stopOnJvmExit(schedulerForObserveOp);
    }

    static final class ObserverScheduler extends ScheduledThreadPoolExecutor {
        ObserverScheduler(final String threadNamePrefix) {
            super(IOUtil.IS_PLATFORM_ANDROID ? Math.max(8, IOUtil.CPU_CORES) : N.max(64, IOUtil.CPU_CORES * 8), daemonThreadFactory(threadNamePrefix));
            setRemoveOnCancelPolicy(true);
        }

        @Override
        protected void afterExecute(final Runnable task, final Throwable failure) {
            super.afterExecute(task, failure);

            // A periodic task can be cancelled after its callback returns but before the executor
            // requeues it. At cancellation time there is nothing in the delay queue to remove.
            if (task instanceof RunnableScheduledFuture<?> scheduled && scheduled.isPeriodic() && scheduled.isCancelled() && getRemoveOnCancelPolicy()) {
                remove(task);
            }
        }
    }

    /**
     * Registers a JVM shutdown hook that stops the specified observer pool without waiting for its tasks.
     *
     * @param pool the observer pool to stop when the JVM exits
     */
    private static void stopOnJvmExit(final ExecutorService pool) {
        // A delayed hook (shutdown() then awaitTermination) cannot end these tasks, so it burned its whole
        // timeout on every exit: shutdown() interrupts only IDLE workers, so an emission parked in
        // pollSource(BlockingQueue) keeps running, and it keeps pending one-shot tasks, so a timer() with a
        // long delay keeps its scheduler alive too. Every thread these pools create is a daemon, so no
        // graceful window is needed here: interrupt whatever is still running, wait for nothing, and let the
        // JVM exit at once.
        MoreExecutors.addShutdownHook(MoreExecutors.newThread("abacus-observer-shutdown-hook", () -> {
            jvmShuttingDown = true;

            pool.shutdownNow();
        }));
    }

    private static ThreadFactory daemonThreadFactory(final String namePrefix) {
        return task -> {
            final Thread thread = MoreExecutors.newThread(namePrefix + WORKER_ID.incrementAndGet(), task);
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * Periodic buffer tasks tracked for cancellation when a subscription terminates. The mapped
     * delay is retained for binary/source compatibility with the existing internal representation.
     */
    protected final Map<ScheduledFuture<?>, Long> scheduledFutures;

    /** The head of the dispatcher chain that receives items from the upstream source. */
    protected final Dispatcher<Object> dispatcher;

    /**
     * Flag that indicates whether the upstream source should continue producing items.
     * Set to {@code false} by the {@link #limit(long)} operator once the configured maximum
     * number of items has been emitted, causing the emission loop to exit.
     */
    protected volatile boolean hasMore = true;

    /** Guards the single-use subscription contract. Access is synchronized by {@link #beginSubscription}. */
    private boolean subscribed;

    // Always acquire this gate before an operator's local lock, including in scheduled callbacks.
    private final Object eventGate;
    private boolean lifecycleFinished;
    private boolean terminalDelivered;
    private Exception terminalFailure;
    private final List<Runnable> terminationActions;
    private final Object waitGate;
    private Thread pollingThread;
    private boolean internalWakeup;
    private ScheduledFuture<?> sourceFuture;

    private void runEvent(final Runnable action) {
        synchronized (eventGate) {
            if (lifecycleFinished) {
                return;
            }
            try {
                action.run();
            } catch (final Error fatal) {
                abortSubscription(fatal);
                throw fatal;
            } catch (final Exception e) {
                if (terminalDelivered) {
                    throw e;
                }
                finishSubscription(e);
                return;
            } finally {
                if (!hasMore && !lifecycleFinished) {
                    finishSubscription(terminalFailure);
                }
            }
        }
    }

    private void emitSource(final Object value) {
        runEvent(() -> {
            if (hasMore) {
                dispatcher.onNext(value);
            }
        });
    }

    private void finishSubscription(final Exception error) {
        synchronized (eventGate) {
            if (lifecycleFinished) {
                return;
            }

            // Close the lifecycle before flushing. A downstream limit can reenter the terminal path.
            lifecycleFinished = true;
            hasMore = false;

            try {
                stopSource();

                if (!terminalDelivered) {
                    if (error == null) {
                        dispatcher.onComplete();
                    } else {
                        dispatcher.onError(error);
                    }
                }
            } catch (final Throwable failure) {
                releaseSubscription(failure);
                throw failure;
            }

            releaseSubscription(null);
        }
    }

    // Aborting a failed task must not send another terminal signal.
    private void abortSubscription(final Throwable failure) {
        synchronized (eventGate) {
            if (lifecycleFinished) {
                return;
            }

            lifecycleFinished = true;
            hasMore = false;

            try {
                stopSource();
            } catch (final Throwable cleanupFailure) {
                combineFailures(failure, cleanupFailure);
            }

            releaseSubscription(failure);
        }
    }

    // Called once under eventGate. Retrying the entire list after a cleanup throws can
    // release an already returned resource twice and hide the first exception.
    private void releaseSubscription(final Throwable primary) {
        Throwable failure = primary;

        for (final Runnable cleanup : terminationActions) {
            try {
                cleanup.run();
            } catch (final Throwable cleanupFailure) {
                failure = combineFailures(failure, cleanupFailure);
            }
        }

        terminationActions.clear();

        try {
            cancelScheduledFutures();
        } catch (final Throwable cleanupFailure) {
            failure = combineFailures(failure, cleanupFailure);
        } finally {
            // The single-use handle can outlive its callbacks and any values they captured.
            dispatcher.downDispatcher = null;
            lastOperator = null;
            terminalFailure = null;
        }

        if (primary == null) {
            rethrowCleanupFailure(failure);
        }
    }

    private static void rethrowCleanupFailure(final Throwable failure) {
        // Unwrapping a runtime wrapper here would also discard its suppressed failures.
        if (failure instanceof RuntimeException e) {
            throw e;
        }

        if (failure != null) {
            throw ExceptionUtil.toRuntimeException(failure, true, true);
        }
    }

    private static Throwable combineFailures(final Throwable first, final Throwable next) {
        if (first == null) {
            return next;
        }

        if (first != next) {
            first.addSuppressed(next);
        }

        return first;
    }

    private static <T> void installSubscription(final Observer<T> source, final Consumer<? super T> action, final Consumer<? super Exception> onError,
            final Runnable onComplete) {
        source.appendOperator(new DispatcherBase<>(e -> source.deliverError(onError, e), () -> source.deliverComplete(onComplete)) {
            @Override
            public void onNext(final Object param) {
                action.accept((T) param);
            }
        });

        source.startSubscriptionActions();
    }

    private void startSource(final Runnable submission) {
        try {
            submission.run();
        } catch (final Throwable failure) {
            abortSubscription(failure);
            throw failure;
        }
    }

    private void stopSource() {
        synchronized (waitGate) {
            if (sourceFuture != null) {
                sourceFuture.cancel(false);
            }

            // Interrupt only a queue poll, never a user's onNext callback.
            if (pollingThread != null && pollingThread != Thread.currentThread()) {
                internalWakeup = true;
                pollingThread.interrupt();
            }
        }
    }

    private void reportSourceFailure(final Exception error) {
        // The interrupt sent by the shutdown hook is a library-initiated stop, not a failure of the source:
        // delivering it would run a terminal callback while the JVM is exiting and, with no onError supplied,
        // ON_ERROR_MISSING would rethrow it out of a pool thread and print an uncaught stack trace at exit.
        if (jvmShuttingDown && error instanceof InterruptedException) {
            return;
        }

        synchronized (eventGate) {
            if (terminalDelivered) {
                throw ExceptionUtil.toRuntimeException(error, true);
            }
            finishSubscription(error);
        }
    }

    private void publishSourceFuture(final ScheduledFuture<?> future) {
        // A zero-delay callback can already hold eventGate and wait for observe() to return.
        // Serialize publication with stopSource instead. Each stop closes hasMore before taking waitGate.
        synchronized (waitGate) {
            sourceFuture = future;
            if (!hasMore) {
                future.cancel(false);
            }
        }
    }

    private <E> E pollSource(final BlockingQueue<E> queue) throws InterruptedException {
        synchronized (waitGate) {
            if (!hasMore) {
                return null;
            }
            pollingThread = Thread.currentThread();
        }
        try {
            return queue.poll(Long.MAX_VALUE, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException e) {
            synchronized (waitGate) {
                if (!internalWakeup) {
                    throw e;
                }
            }
            return null;
        } finally {
            synchronized (waitGate) {
                pollingThread = null;
                if (internalWakeup) {
                    Thread.interrupted();
                    internalWakeup = false;
                }
            }
        }
    }

    private void deliverError(final Consumer<? super Exception> callback, final Exception error) {
        if (terminalDelivered) {
            return;
        }
        terminalDelivered = true;
        terminalFailure = error;
        hasMore = false;
        stopSource();
        callback.accept(error);
    }

    private void deliverComplete(final Runnable callback) {
        if (terminalDelivered) {
            return;
        }
        terminalDelivered = true;
        callback.run();
    }

    /** Deferred initializers for timed intermediate operators. They run only after a terminal dispatcher is installed. */
    private final List<Runnable> subscriptionActions;

    // One owner holds all source/lifecycle state. Facades change only the element type advertised to
    // callers; the current-stage guard prevents a retained earlier type from reaching the new tail.
    private final Observer<?> pipelineOwner;
    private Observer<?> currentStage = this;
    private final ThreadLocal<Observer<?>> subscriptionDelegate;

    private Observer(final Observer<?> owner) {
        dispatcher = owner.dispatcher;
        pipelineOwner = owner;
        scheduledFutures = owner.scheduledFutures;
        eventGate = owner.eventGate;
        waitGate = owner.waitGate;
        terminationActions = owner.terminationActions;
        subscriptionActions = owner.subscriptionActions;
        subscriptionDelegate = owner.subscriptionDelegate;
    }

    @SuppressWarnings("unchecked")
    private Observer<T> ownerForStage() {
        return (Observer<T>) pipelineOwner;
    }

    /**
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     */
    private void checkCurrentStage() throws IllegalStateException {
        N.checkState(pipelineOwner.currentStage == this, "This Observer stage was replaced by a type-changing operator");
        N.checkState(!pipelineOwner.subscribed, "This Observer has already been subscribed");
    }

    private <R> Observer<R> nextStage(final Runnable mutation) {
        final Observer<R> next = new TypedStage<>(pipelineOwner);
        // Allocate first, then seal during mutation. A partial append must never resurrect the old type.
        pipelineOwner.currentStage = null;
        mutation.run();
        pipelineOwner.currentStage = next;
        return next;
    }

    // The built-in head only appends operators. Remember the last one we attached, while
    // continuing to honor any custom head's append override and its own chain management.
    private Dispatcher<Object> lastOperator;

    private void appendOperator(final Dispatcher<Object> operator) {
        if (dispatcher.getClass() == Dispatcher.class) {
            (lastOperator == null ? dispatcher : lastOperator).append(operator);
            lastOperator = operator;
        } else {
            dispatcher.append(operator);
        }
    }

    private void appendTransform(final Function<Object, ?> transform) {
        if (lastOperator instanceof Transforms steps && steps.downDispatcher == null) {
            steps.add(transform);
        } else {
            appendOperator(new Transforms(transform));
        }
    }

    // Run adjacent maps and filters in order without adding a stack frame per operation.
    // A private sentinel keeps a rejected item distinct from a mapper returning null.
    private static final class Transforms extends Dispatcher<Object> {
        private static final Object REJECTED = new Object();
        private final Function<Object, ?> first;
        private List<Function<Object, ?>> rest;

        Transforms(final Function<Object, ?> first) {
            this.first = first;
        }

        void add(final Function<Object, ?> transform) {
            if (rest == null) {
                rest = new ArrayList<>(4);
            }

            rest.add(transform);
        }

        @Override
        public void onNext(final Object input) {
            if (downDispatcher == null) {
                return;
            }

            Object value = first.apply(input);

            if (rest != null) {
                for (int i = 0, n = rest.size(); i < n && value != REJECTED; i++) {
                    value = rest.get(i).apply(value);
                }
            }

            if (value != REJECTED) {
                downDispatcher.onNext(value);
            }
        }
    }

    private static final class TypedStage<R> extends Observer<R> {
        private TypedStage(final Observer<?> owner) {
            super(owner);
        }

        @SuppressWarnings("rawtypes")
        @Override
        public void observe(final Consumer<? super R> action, final Consumer<? super Exception> onError, final Runnable onComplete)
                throws IllegalStateException, IllegalArgumentException {
            final Observer<?> self = this;
            self.checkCurrentStage();
            N.checkArgNotNull(action, cs.action);
            N.checkArgNotNull(onError, cs.onError);
            N.checkArgNotNull(onComplete, cs.onComplete);
            final Observer<?> owner = self.pipelineOwner;
            owner.subscriptionDelegate.set(this);
            // Do not hold the owner monitor across user source startup or callbacks.
            try {
                ((Observer) owner).observe(action, onError, onComplete);
            } finally {
                owner.subscriptionDelegate.remove();
            }
        }
    }

    /** Creates a new Observer with a fresh, empty {@link Dispatcher} chain. */
    protected Observer() {
        this(new Dispatcher<>());
    }

    /**
     * Creates a new Observer that uses the given dispatcher as the head of its chain.
     *
     * @param dispatcher the head dispatcher for this Observer's pipeline; must not be {@code null}
     * @throws IllegalArgumentException if {@code dispatcher} is {@code null}.
     */
    protected Observer(final Dispatcher<Object> dispatcher) throws IllegalArgumentException {
        this.dispatcher = N.checkArgNotNull(dispatcher, cs.dispatcher);
        pipelineOwner = this;
        scheduledFutures = new LinkedHashMap<>();
        eventGate = new Object();
        waitGate = new Object();
        terminationActions = new ArrayList<>();
        subscriptionActions = new ArrayList<>();
        subscriptionDelegate = new ThreadLocal<>();
    }

    /**
     * Validates and records the single subscription permitted for this observer.
     *
     * @param action the action to invoke for each emitted item
     * @param onError the action to invoke when observation fails
     * @param onComplete the action to invoke when observation completes
     * @throws IllegalStateException if this observer has already been subscribed or this source is
     *         a stale stage being subscribed without current-stage forwarding authorization
     * @throws IllegalArgumentException if {@code action}, {@code onError}, or {@code onComplete} is {@code null}
     */
    @SuppressWarnings("unused")
    protected final synchronized void beginSubscription(final Consumer<? super T> action, final Consumer<? super Exception> onError, final Runnable onComplete)
            throws IllegalStateException, IllegalArgumentException {
        N.checkState(currentStage == this || (currentStage != null && subscriptionDelegate.get() == currentStage), "This Observer stage was replaced");
        N.checkState(!subscribed, "This Observer has already been subscribed");
        N.checkArgNotNull(action, cs.action);
        N.checkArgNotNull(onError, cs.onError);
        N.checkArgNotNull(onComplete, cs.onComplete);
        subscribed = true;
    }

    /**
     * Registers work that must not start until this pipeline is subscribed. Custom sources may call
     * this during authorized forwarded startup, before {@link #beginSubscription}; stale direct calls
     * and calls after subscription are rejected.
     *
     * @param action work to run when the subscription starts; must not be {@code null}
     * @throws IllegalStateException if this stage is stale or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     */
    protected final void addSubscriptionAction(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        synchronized (pipelineOwner) {
            N.checkState(
                    pipelineOwner.currentStage == this
                            || (pipelineOwner.currentStage != null && pipelineOwner.subscriptionDelegate.get() == pipelineOwner.currentStage),
                    "This Observer stage was replaced");
            pipelineOwner.addSubscriptionActionInternal(action);
        }
    }

    /**
     * @throws IllegalStateException if the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     */
    private synchronized void addSubscriptionActionInternal(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        N.checkState(!subscribed, "This Observer has already been subscribed");
        N.checkArgNotNull(action, cs.action);

        subscriptionActions.add(action);
    }

    /** Starts deferred intermediate work after the terminal dispatcher has been appended. */
    protected final void startSubscriptionActions() {
        if (this != pipelineOwner) {
            pipelineOwner.startSubscriptionActions();
            return;
        }

        final List<Runnable> actions;

        synchronized (this) {
            if (subscriptionActions.isEmpty()) {
                return;
            }

            actions = new ArrayList<>(subscriptionActions);
            subscriptionActions.clear();
        }

        // Install the whole chain and keep eventGate held through abortSubscription(e) on failure
        // so a timer started by an earlier action cannot deliver into a half-started pipeline.
        synchronized (eventGate) {
            try {
                for (final Runnable action : actions) {
                    if (!hasMore || lifecycleFinished) {
                        break;
                    }

                    action.run();
                }
            } catch (final Throwable e) {
                abortSubscription(e);
                throw e;
            }
        }
    }

    /**
     * Signals completion to a {@code BlockingQueue} by adding a special internal completion
     * flag. This method is used to indicate that no more elements will be added to the queue,
     * causing an Observer created via {@link #of(BlockingQueue)} to stop polling and invoke
     * its completion handler. The flag is first offered to the queue and, if the queue is
     * full, is inserted with a blocking {@code put}.
     * The marker is a control message. Moving it to another observed queue also signals completion there.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BlockingQueue<String> queue = new LinkedBlockingQueue<>();
     * queue.add("alpha");
     * queue.add("beta");
     * Observer.complete(queue);   // signals completion
     * }</pre>
     *
     * @param queue the {@code BlockingQueue} to complete
     * @throws IllegalArgumentException if {@code queue} is {@code null}.
     * @throws ClassCastException if the queue orders or otherwise restricts its elements and
     *         cannot accept the private completion marker
     * @throws RuntimeException if the current thread is interrupted while waiting to insert
     *         the completion flag into a full queue
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static void complete(final BlockingQueue<?> queue) throws IllegalArgumentException, ClassCastException, RuntimeException {
        N.checkArgNotNull(queue, cs.queue);

        if (!((Queue) queue).offer(COMPLETE_FLAG)) {
            try {
                ((BlockingQueue) queue).put(COMPLETE_FLAG);
            } catch (final InterruptedException e) {
                throw ExceptionUtil.toRuntimeException(e, true);
            }
        }
    }

    /**
     * Creates an Observer from a BlockingQueue. A background worker waits for elements
     * and emits each one until it encounters the completion flag (added via
     * {@link #complete(BlockingQueue)}) or until emission is stopped by a downstream operator
     * such as {@link #limit(long)}. An empty queue does not stop emission; the Observer waits
     * indefinitely for the next element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BlockingQueue<Integer> queue = new LinkedBlockingQueue<>();
     * queue.offer(1);
     * queue.offer(2);
     * Observer.complete(queue);
     *
     * Observer.of(queue)
     *     .observe(System.out::println);
     * }</pre>
     *
     * @param <T> the type of elements in the queue
     * @param queue the {@code BlockingQueue} to create an Observer from
     * @return a new Observer that emits elements from the queue
     * @throws IllegalArgumentException if {@code queue} is {@code null}.
     * @see #complete(BlockingQueue)
     */
    public static <T> Observer<T> of(final BlockingQueue<T> queue) throws IllegalArgumentException {
        N.checkArgNotNull(queue, cs.queue);

        return new BlockingQueueObserver<>(queue);
    }

    /**
     * Creates an Observer from a Collection. The Observer will emit all elements
     * from the collection in iteration order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * Observer.of(list)
     *     .observe(System.out::println);
     * }</pre>
     *
     * @param <T> the type of elements in the collection
     * @param c the Collection to create an Observer from; may be {@code null} or empty, in
     *        which case the resulting Observer emits no elements
     * @return a new Observer that emits elements from the collection
     */
    public static <T> Observer<T> of(final Collection<? extends T> c) {
        return of(N.isEmpty(c) ? ObjIterator.empty() : c.iterator());
    }

    /**
     * Creates an Observer from an Iterator. The Observer will emit all elements
     * from the iterator until hasNext() returns {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3).iterator();
     * Observer.of(iter)
     *     .map(n -> n * 2)
     *     .observe(System.out::println);
     * }</pre>
     *
     * @param <T> the type of elements in the iterator
     * @param iterator the Iterator to create an Observer from
     * @return a new Observer that emits elements from the iterator
     * @throws IllegalArgumentException if {@code iterator} is {@code null}.
     */
    public static <T> Observer<T> of(final Iterator<? extends T> iterator) throws IllegalArgumentException {
        N.checkArgNotNull(iterator, cs.iterator);

        return new IteratorObserver<>(iterator);
    }

    /**
     * Creates an Observer that emits a single value (0L) after the specified delay in milliseconds.
     * This is useful for creating delayed actions or timeouts.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.timer(1000)
     *     .observe(value -> System.out.println("Timer fired!"));
     * }</pre>
     *
     * @param delayInMillis the delay in milliseconds before emitting
     * @return a new Observer that emits a single {@code 0L} after the delay and then completes
     * @throws IllegalArgumentException if {@code delayInMillis} is negative.
     * @see #timer(long, TimeUnit)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#timer(long,%20java.util.concurrent.TimeUnit)">RxJava#timer</a>
     */
    public static Observer<Long> timer(final long delayInMillis) throws IllegalArgumentException {
        return timer(delayInMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Creates an Observer that emits a single value (0L) after the specified delay.
     * This is useful for creating delayed actions or timeouts with custom time units.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.timer(5, TimeUnit.SECONDS)
     *     .observe(value -> System.out.println("5 seconds elapsed!"));
     * }</pre>
     *
     * @param delay the delay before emitting
     * @param unit the time unit of the delay
     * @return a new Observer that emits a single {@code 0L} after the delay and then completes
     * @throws IllegalArgumentException if {@code delay} is negative or {@code unit} is {@code null}.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#timer(long,%20java.util.concurrent.TimeUnit)">RxJava#timer</a>
     */
    public static Observer<Long> timer(final long delay, final TimeUnit unit) throws IllegalArgumentException {
        N.checkArgument(delay >= 0, "delay cannot be negative");
        N.checkArgNotNull(unit, "Time unit cannot be null"); //NOSONAR

        return new TimerObserver<>(delay, unit);
    }

    /**
     * Creates an Observer that emits sequential numbers (0, 1, 2, ...) periodically
     * with the specified interval in milliseconds.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.interval(1000)
     *     .limit(5)
     *     .observe(System.out::println);   // Prints 0, 1, 2, 3, 4
     * }</pre>
     *
     * @param periodInMillis the period between emissions in milliseconds; the first value
     *        ({@code 0L}) is emitted immediately with no initial delay
     * @return a new Observer that emits sequential {@code Long} values periodically
     * @throws IllegalArgumentException if {@code periodInMillis} is zero or negative.
     * @see #interval(long, TimeUnit)
     * @see #interval(long, long)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#interval(long,%20long,%20java.util.concurrent.TimeUnit)">RxJava#interval</a>
     */
    public static Observer<Long> interval(final long periodInMillis) throws IllegalArgumentException {
        return interval(0, periodInMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Creates an Observer that emits sequential numbers periodically with an initial delay
     * and specified interval in milliseconds.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.interval(2000, 1000) // wait 2s, then emit every 1s
     *     .limit(3)
     *     .observe(System.out::println);
     * }</pre>
     *
     * @param initialDelayInMillis the initial delay before the first emission in milliseconds
     * @param periodInMillis the period between subsequent emissions in milliseconds
     * @return a new Observer that emits sequential {@code Long} values periodically
     * @throws IllegalArgumentException if {@code initialDelayInMillis} is negative or {@code periodInMillis} is zero
     *         or negative.
     * @see #interval(long, long, TimeUnit)
     * @see #interval(long)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#interval(long,%20long,%20java.util.concurrent.TimeUnit)">RxJava#interval</a>
     */
    public static Observer<Long> interval(final long initialDelayInMillis, final long periodInMillis) throws IllegalArgumentException {
        return interval(initialDelayInMillis, periodInMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Creates an Observer that emits sequential numbers periodically with the specified
     * period and time unit.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.interval(2, TimeUnit.SECONDS)
     *     .observe(n -> System.out.println("Tick: " + n));
     * }</pre>
     *
     * @param period the period between emissions; the first value ({@code 0L}) is emitted
     *        immediately with no initial delay
     * @param unit the time unit of the period
     * @return a new Observer that emits sequential {@code Long} values periodically
     * @throws IllegalArgumentException if {@code period} is zero or negative or {@code unit} is {@code null}.
     * @see #interval(long, long, TimeUnit)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#interval(long,%20long,%20java.util.concurrent.TimeUnit)">RxJava#interval</a>
     */
    public static Observer<Long> interval(final long period, final TimeUnit unit) throws IllegalArgumentException {
        return interval(0, period, unit);
    }

    /**
     * Creates an Observer that emits sequential numbers periodically with an initial delay,
     * period, and time unit.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.interval(5, 2, TimeUnit.SECONDS) // wait 5s, then emit every 2s
     *     .map(n -> "Event " + n)
     *     .observe(System.out::println);
     * }</pre>
     *
     * @param initialDelay the initial delay before the first emission
     * @param period the period between subsequent emissions
     * @param unit the time unit for both delay and period
     * @return a new Observer that emits periodically
     * @throws IllegalArgumentException if initialDelay is negative, period is non-positive, or unit is null.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#interval(long,%20long,%20java.util.concurrent.TimeUnit)">RxJava#interval</a>
     */
    public static Observer<Long> interval(final long initialDelay, final long period, final TimeUnit unit) throws IllegalArgumentException {
        N.checkArgument(initialDelay >= 0, "initialDelay cannot be negative");
        N.checkArgument(period > 0, "period cannot be 0 or negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");

        return new IntervalObserver<>(initialDelay, period, unit);
    }

    /**
     * Applies debounce operator that only emits an item if a particular timespan has passed
     * without emitting another item. On normal completion, the most recent pending item is
     * emitted immediately; an error discards any pending item. This is useful for handling
     * rapid events like user input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * userInputObserver
     *     .debounce(300)
     *     .observe(text -> performSearch(text));
     * }</pre>
     *
     * @param intervalDurationInMillis the debounce interval in milliseconds; if zero, this
     *        Observer is returned unchanged with no debounce applied
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code intervalDurationInMillis} is negative.
     * @see #debounce(long, TimeUnit)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#debounce(long,%20java.util.concurrent.TimeUnit,%20io.reactivex.Scheduler)">RxJava#debounce</a>
     */
    public Observer<T> debounce(final long intervalDurationInMillis) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().sampleLatest(intervalDurationInMillis, TimeUnit.MILLISECONDS, Sampling.DEBOUNCE);
        return this;
    }

    /**
     * Applies debounce operator that only emits an item if a particular timespan has passed
     * without emitting another item. On normal completion, the most recent pending item is
     * emitted immediately; an error discards any pending item. The time interval can be
     * specified with custom units.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * sensorDataObserver
     *     .debounce(1, TimeUnit.SECONDS)
     *     .observe(data -> processSensorData(data));
     * }</pre>
     *
     * @param intervalDuration the debounce interval; if zero, this Observer is returned
     *        unchanged with no debounce applied
     * @param unit the time unit of the interval
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code intervalDuration} is negative or {@code unit} is {@code null}.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#debounce(long,%20java.util.concurrent.TimeUnit,%20io.reactivex.Scheduler)">RxJava#debounce</a>
     */
    public Observer<T> debounce(final long intervalDuration, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().sampleLatest(intervalDuration, unit, Sampling.DEBOUNCE);
        return this;
    }

    /**
     * Applies throttleFirst operator that immediately emits the first item received, then ignores
     * subsequent items until the specified duration has elapsed. Each accepted item starts the
     * next suppression window.
     *
     * <p>Accepted items and terminal signals are delivered in reservation order by one drain, outside the
     * throttle state monitor. Reentrant or concurrent signals are queued behind the current callback; under
     * contention, a queued item runs on the active drain's thread rather than necessarily its producer's
     * thread, and its producer may return before delivery. An {@code Exception} from a nonterminal
     * downstream callback discards queued signals and is sent to {@code onError}. An {@code Error}, or an
     * exception from a terminal callback, propagates on the drain thread. These rules apply when throttling
     * is enabled; a zero interval leaves the pipeline unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * buttonClickObserver
     *     .throttleFirst(1000)
     *     .observe(click -> handleButtonClick());
     * }</pre>
     *
     * @param intervalDurationInMillis the throttle window duration in milliseconds; if zero,
     *        this Observer is returned unchanged with no throttling applied
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code intervalDurationInMillis} is negative.
     * @see #throttleFirst(long, TimeUnit)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#throttleFirst(long,%20java.util.concurrent.TimeUnit)">RxJava#throttleFirst</a>
     */
    public Observer<T> throttleFirst(final long intervalDurationInMillis) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().throttleFirstInternal(intervalDurationInMillis, TimeUnit.MILLISECONDS);
        return this;
    }

    /**
     * Applies throttleFirst operator that immediately emits the first item received, then ignores
     * subsequent items until the specified duration has elapsed. Each accepted item starts the
     * next suppression window. The duration can be specified with custom time units.
     *
     * <p>Delivery follows the same ordered-drain, callback-thread and failure rules as
     * {@link #throttleFirst(long)}: callbacks run outside the throttle state monitor, queued signals may
     * run on another producer's active drain thread, and nonterminal callback {@code Exception}s
     * are routed to {@code onError}. Terminal callback failures and {@code Error}s propagate on that thread.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * apiCallObserver
     *     .throttleFirst(5, TimeUnit.SECONDS) // rate limit API calls
     *     .observe(request -> makeApiCall(request));
     * }</pre>
     *
     * @param intervalDuration the throttle window duration; if zero, this Observer is returned
     *        unchanged with no throttling applied
     * @param unit the time unit of the interval
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code intervalDuration} is negative or {@code unit} is {@code null}.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#throttleFirst(long,%20java.util.concurrent.TimeUnit)">RxJava#throttleFirst</a>
     */
    public Observer<T> throttleFirst(final long intervalDuration, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().throttleFirstInternal(intervalDuration, unit);
        return this;
    }

    /**
     * @throws IllegalArgumentException if {@code intervalDuration} is negative or {@code unit} is {@code null}
     */
    private void throttleFirstInternal(final long intervalDuration, final TimeUnit unit) throws IllegalArgumentException {
        N.checkArgument(intervalDuration >= 0, "Interval cannot be negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");

        if (intervalDuration == 0) {
            return;
        }

        final long intervalDurationInNanos = unit.toNanos(intervalDuration);

        appendOperator(new Dispatcher<>() {
            private long lastEmissionTime;
            private boolean hasEmitted;
            private boolean terminated;
            private volatile boolean failed;
            private boolean draining;
            private final ArrayDeque<Runnable> signals = new ArrayDeque<>();
            private Runnable terminalSignal;

            @Override
            boolean isLimitReached() {
                return failed || super.isLimitReached();
            }

            @Override
            public void onNext(final Object param) {
                synchronized (holder) {
                    if (terminated) {
                        return;
                    }
                    final long now = System.nanoTime();
                    if (hasEmitted && now - lastEmissionTime < intervalDurationInNanos) {
                        return;
                    }
                    hasEmitted = true;
                    lastEmissionTime = now;
                    signals.add(() -> super.onNext(param));
                    if (draining) {
                        return;
                    }
                    draining = true;
                }
                drain();
            }

            @Override
            public void onError(final Exception error) {
                terminate(() -> super.onError(error));
            }

            @Override
            public void onComplete() {
                terminate(() -> super.onComplete());
            }

            private void terminate(final Runnable terminal) {
                synchronized (holder) {
                    if (terminated) {
                        return;
                    }
                    terminated = true;
                    terminalSignal = terminal;
                    signals.add(terminal);
                    if (draining) {
                        return;
                    }
                    draining = true;
                }
                drain();
            }

            // A single drain preserves reservation order, including reentrant and concurrent terminal signals.
            // No downstream callback holds the state monitor, and a producer never waits for a running callback.
            private void drain() {
                while (true) {
                    final Runnable signal;
                    synchronized (holder) {
                        signal = signals.poll();
                        if (signal == null) {
                            draining = false;
                            return;
                        }
                    }
                    try {
                        signal.run();
                    } catch (final Error fatal) {
                        synchronized (holder) {
                            signals.clear();
                            draining = false;
                            terminated = true;
                            failed = true;
                            hasMore = false;
                        }
                        throw fatal;
                    } catch (final Exception exception) {
                        synchronized (holder) {
                            // Fail the current drain permanently before notifying downstream. Accepted items
                            // and a queued terminal signal must not follow a failed onNext callback, including
                            // when a downstream callback sneaky-throws a checked Exception.
                            signals.clear();
                            draining = false;
                            terminated = true;
                            failed = true;
                            hasMore = false;
                        }
                        // A terminal callback's own failure must propagate, never trigger a second onError.
                        // Review 2026-11-26 (B14): that includes a terminal callback that already ran further
                        // downstream - e.g. the user's onError throwing inside a second throttleFirst stage. Without the
                        // terminalDelivered check this stage routed that failure to onError, where the already
                        // terminated downstream dropped it; debounce/throttleLast/buffer already check it the same way.
                        if (signal != terminalSignal && !terminalDelivered) {
                            super.onError(exception);
                            return;
                        }
                        throw ExceptionUtil.toRuntimeException(exception, true);
                    }
                }
            }
        });
    }

    /**
     * Applies throttleLast operator that emits the most recent item after each full sampling
     * window. A pending item from an incomplete window is discarded on completion or error.
     * Also known as "sample" in some reactive libraries.
     *
     * <p>Unlike RxJava's periodic {@code sample}, windows are not aligned to a fixed clock: a window opens
     * when an item arrives while no item is pending, and the latest item received in it is emitted when the
     * window closes. No window is open, and nothing is emitted, while no items arrive.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * mousePositionObserver
     *     .throttleLast(100)
     *     .observe(pos -> updateCursorPosition(pos));
     * }</pre>
     *
     * @param intervalDurationInMillis the sampling window duration in milliseconds; if zero,
     *        this Observer is returned unchanged with no throttling applied
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code intervalDurationInMillis} is negative.
     * @see #throttleLast(long, TimeUnit)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#throttleLast(long,%20java.util.concurrent.TimeUnit)">RxJava#throttleLast</a>
     */
    public Observer<T> throttleLast(final long intervalDurationInMillis) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().sampleLatest(intervalDurationInMillis, TimeUnit.MILLISECONDS, Sampling.THROTTLE_LAST);
        return this;
    }

    /**
     * Applies throttleLast operator that emits the most recent item after each full sampling
     * window. A pending item from an incomplete window is discarded on completion or error.
     * The duration can be specified with custom time units. Windows follow the same item-triggered
     * timing as {@link #throttleLast(long)}: each one opens when an item arrives while none is pending.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * temperatureSensor
     *     .throttleLast(1, TimeUnit.MINUTES) // sample every minute
     *     .observe(temp -> logTemperature(temp));
     * }</pre>
     *
     * @param intervalDuration the sampling window duration; if zero, this Observer is returned
     *        unchanged with no throttling applied
     * @param unit the time unit of the interval
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code intervalDuration} is negative or {@code unit} is {@code null}.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#throttleLast(long,%20java.util.concurrent.TimeUnit)">RxJava#throttleLast</a>
     */
    public Observer<T> throttleLast(final long intervalDuration, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().sampleLatest(intervalDuration, unit, Sampling.THROTTLE_LAST);
        return this;
    }

    private enum Sampling {
        DEBOUNCE, THROTTLE_LAST
    }

    // Both operators retain the latest item. Only debounce restarts the delay on every arrival
    // and flushes an incomplete window on normal completion.
    private void sampleLatest(final long intervalDuration, final TimeUnit unit, final Sampling mode) {
        N.checkArgument(intervalDuration >= 0, "Interval cannot be negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");

        if (intervalDuration == 0) {
            return;
        }

        final long intervalDurationInNanos = unit.toNanos(intervalDuration);

        appendOperator(new Dispatcher<>() {
            private ScheduledFuture<?> future;
            private long generation;
            private boolean terminated;

            {
                terminationActions.add(this::terminate);
            }

            @Override
            public void onNext(final Object value) {
                Exception failure = null;

                synchronized (holder) {
                    if (terminated) {
                        return;
                    }

                    // The protected holder's initial value and null can both be data.
                    // The outstanding task, independent of the payload, identifies an open window.
                    holder.setValue(value);
                    if (future != null) {
                        if (mode == Sampling.THROTTLE_LAST) {
                            return;
                        }

                        future.cancel(false);
                        future = null;
                    }

                    final long scheduledGeneration = ++generation;
                    try {
                        future = schedulerForIntermediateOp.schedule(() -> runEvent(() -> emitPending(scheduledGeneration)), intervalDurationInNanos,
                                TimeUnit.NANOSECONDS);
                    } catch (final Exception e) {
                        terminate();
                        hasMore = false;
                        failure = e;
                    }
                }

                if (failure != null) {
                    super.onError(failure);
                }
            }

            @Override
            public void onError(final Exception error) {
                if (terminate()) {
                    super.onError(error);
                }
            }

            @Override
            public void onComplete() {
                final boolean flush;
                final Object pending;
                synchronized (holder) {
                    if (terminated) {
                        return;
                    }

                    flush = mode == Sampling.DEBOUNCE && future != null;
                    pending = holder.value();
                    terminate();
                }

                if (flush && downDispatcher != null && !isLimitReached()) {
                    try {
                        downDispatcher.onNext(pending);
                    } catch (final Exception e) {
                        reportFailure(e);
                        return;
                    }
                }

                super.onComplete();
            }

            private void emitPending(final long scheduledGeneration) {
                Exception failure = null;
                synchronized (holder) {
                    // Cancellation cannot withdraw an earlier callback already waiting at the event gate.
                    if (terminated || future == null || scheduledGeneration != generation) {
                        return;
                    }

                    final Object pending = holder.value();
                    holder.setValue(NONE);
                    future = null;
                    if (downDispatcher != null && !isLimitReached()) {
                        try {
                            // A terminal signal must not overtake the reserved item.
                            downDispatcher.onNext(pending);
                        } catch (final Exception e) {
                            terminate();
                            hasMore = false;
                            failure = e;
                        }
                    }
                }

                if (failure != null) {
                    reportFailure(failure);
                }
            }

            private void reportFailure(final Exception failure) {
                if (terminalDelivered) {
                    throw ExceptionUtil.toRuntimeException(failure, true);
                }

                super.onError(failure);
            }

            private boolean terminate() {
                synchronized (holder) {
                    if (terminated) {
                        return false;
                    }

                    terminated = true;
                    holder.setValue(NONE);

                    if (future != null) {
                        future.cancel(false);
                        future = null;
                    }

                    return true;
                }
            }
        });
    }

    /**
     * Delays the start of emissions by the specified duration in milliseconds. The delay is
     * measured from the time this operator is applied; once the initial delay has elapsed,
     * the first and all subsequent items are emitted without further per-item delay.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList("A", "B", "C"))
     *     .delay(1000)
     *     .observe(System.out::println);
     * }</pre>
     *
     * @param delayInMillis the delay duration in milliseconds; if zero, this Observer is
     *        returned unchanged with no delay applied
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code delayInMillis} is negative.
     * @see #delay(long, TimeUnit)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#delay(long,%20java.util.concurrent.TimeUnit)">RxJava#delay</a>
     */
    public Observer<T> delay(final long delayInMillis) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().delayInternal(delayInMillis, TimeUnit.MILLISECONDS);
        return this;
    }

    /**
     * Delays the emission of items by the specified duration with custom time units.
     * The delay is measured from the time this operator is applied; subsequent items
     * are emitted immediately after the initial delay has elapsed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.timer(0)
     *     .delay(3, TimeUnit.SECONDS)
     *     .observe(n -> System.out.println("Delayed action"));
     * }</pre>
     *
     * @param delay the delay duration; if zero, this Observer is returned unchanged with no
     *        delay applied
     * @param unit the time unit of the delay
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code delay} is negative or {@code unit} is {@code null}.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#delay(long,%20java.util.concurrent.TimeUnit)">RxJava#delay</a>
     */
    public Observer<T> delay(final long delay, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().delayInternal(delay, unit);
        return this;
    }

    /**
     * @throws IllegalArgumentException if {@code delay} is negative or {@code unit} is {@code null}
     */
    private void delayInternal(final long delay, final TimeUnit unit) throws IllegalArgumentException {
        N.checkArgument(delay >= 0, "Delay cannot be negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");

        if (delay == 0) {
            return;
        }

        final long delayInNanos = unit.toNanos(delay);

        appendOperator(new Dispatcher<>() {
            private final long startTimeInNanos = System.nanoTime();
            private volatile boolean isDelayed = false;

            @Override
            public void onNext(final Object param) {
                if (!isDelayed) {
                    final long elapsedTimeInNanos = System.nanoTime() - startTimeInNanos;
                    final long remainingDelayInNanos = delayInNanos - elapsedTimeInNanos;

                    if (remainingDelayInNanos > 0) {
                        N.sleepUninterruptibly(remainingDelayInNanos, TimeUnit.NANOSECONDS);
                    }

                    isDelayed = true;
                }

                if (downDispatcher != null) {
                    downDispatcher.onNext(param);
                }
            }
        });
    }

    /**
     * Transforms items into Timed objects that contain the time interval between
     * consecutive emissions in milliseconds. For the first item the interval is measured from
     * the moment this operator was applied, not from the start of the subscription.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.interval(1000)
     *     .timeInterval()
     *     .observe(timed -> System.out.println("Value: " + timed.value() +
     *                                          ", Interval: " + timed.timestamp() + "ms"));
     * }</pre>
     *
     * @return a new current typed stage, invalidating prior handles, emitting {@code Timed<T>} objects whose
     *         timestamp field holds the elapsed interval in milliseconds since the previous
     *         emission
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @see Timed
     * @see #timestamp()
     * @see <a href="http://reactivex.io/RxJava/javadoc/io/reactivex/Observable.html#timeInterval()">RxJava#timeInterval</a>
     */
    public Observer<Timed<T>> timeInterval() throws IllegalStateException {
        checkCurrentStage();
        return nextStage(() -> ownerForStage().timeIntervalInternal());
    }

    private void timeIntervalInternal() {
        appendOperator(new Dispatcher<>() {
            private long startTimeInNanos = System.nanoTime();

            @Override
            public synchronized void onNext(final Object param) {
                if (downDispatcher != null) {
                    final long now = System.nanoTime();
                    final long intervalInMillis = TimeUnit.NANOSECONDS.toMillis(now - startTimeInNanos);
                    startTimeInNanos = now;

                    downDispatcher.onNext(Timed.of(param, intervalInMillis));
                }
            }
        });
    }

    /**
     * Transforms items into Timed objects that contain the timestamp of emission
     * in milliseconds since epoch.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * eventObserver
     *     .timestamp()
     *     .observe(timed -> System.out.println("Event: " + timed.value() +
     *                                          " at " + new Date(timed.timestamp())));
     * }</pre>
     *
     * @return a new current typed stage, invalidating prior handles, emitting {@code Timed<T>} objects whose
     *         timestamp field holds the emission time in milliseconds since the epoch
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @see Timed
     * @see #timeInterval()
     * @see <a href="http://reactivex.io/RxJava/javadoc/io/reactivex/Observable.html#timestamp()">RxJava#timestamp</a>
     */
    public Observer<Timed<T>> timestamp() throws IllegalStateException {
        checkCurrentStage();
        return nextStage(() -> pipelineOwner.appendTransform(value -> Timed.of(value, System.currentTimeMillis())));
    }

    /**
     * Skips the first n items emitted by this Observer and emits the remaining items.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList(1, 2, 3, 4, 5))
     *     .skip(2)
     *     .observe(System.out::println);   // prints 3, 4, 5
     * }</pre>
     *
     * <p>After the requested number of items has been skipped, all subsequent items
     * are forwarded, including when {@code n} is {@link Long#MAX_VALUE}. An earlier
     * {@link #limit(long)} still counts the items skipped here.</p>
     *
     * @param n the number of items to skip; if zero, no items are skipped (a negative
     *        value is rejected as described below)
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public Observer<T> skip(final long n) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgNotNegative(n, cs.n);

        if (n > 0) {
            pipelineOwner.appendSlice(n, true);
        }
        return this;
    }

    /**
     * Limits the number of items emitted by this Observer to at most maxSize items.
     * After emitting maxSize items, the Observer completes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.interval(100)
     *     .limit(5)
     *     .observe(System.out::println);   // prints 0, 1, 2, 3, 4
     * }</pre>
     *
     * @param maxSize the maximum number of items to emit; once this count is reached the
     *        upstream source is signaled to stop producing further items
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    public Observer<T> limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgNotNegative(maxSize, cs.maxSize);
        pipelineOwner.appendSlice(maxSize, false);
        return this;
    }

    // Adjacent skips and limits describe a single half-open range. Keep another stage
    // only when the combined position would overflow a long.
    private void appendSlice(final long count, final boolean skip) {
        if (!skip && count == 0) {
            // Custom sources can push directly into the dispatcher even after hasMore is false.
            hasMore = false;
        }

        if (lastOperator instanceof Slice slice && slice.downDispatcher == null) {
            if (!skip && count == 0) {
                slice.from = slice.to = 0;
                return;
            }

            final long amount = slice.to < 0 ? count : Math.min(count, slice.to - slice.from);
            if (amount <= Long.MAX_VALUE - slice.from) {
                if (skip) {
                    slice.from += amount;
                } else {
                    slice.to = slice.from + amount;
                }
                return;
            }
        }

        appendOperator(new Slice(this, skip ? count : 0, skip ? -1 : count));
    }

    private static final class Slice extends Dispatcher<Object> {
        private final Observer<?> owner;
        private final AtomicLong counter = new AtomicLong();
        private long from;
        private long to; // -1 means unbounded. Long.MAX_VALUE is a valid finite limit.

        Slice(final Observer<?> owner, final long from, final long to) {
            this.owner = owner;
            this.from = from;
            this.to = to;
        }

        @Override
        boolean isLimitReached() {
            return (to >= 0 && counter.get() >= to) || super.isLimitReached();
        }

        @Override
        public void onNext(final Object param) {
            // Saturate to prevent extra custom signals from wrapping the counter.
            // An unbounded slice needs no further updates once the prefix is skipped.
            final long cap = to < 0 ? from : to;
            final long previous = counter.get() >= cap ? cap : counter.getAndUpdate(n -> n < cap ? n + 1 : n);
            if (previous >= from && (to < 0 || previous < to) && downDispatcher != null) {
                downDispatcher.onNext(param);
            }

            if (to >= 0 && previous >= to - 1) {
                owner.hasMore = false;
            }
        }
    }

    /**
     * Filters out duplicate items, ensuring each unique item is emitted only once.
     * Uniqueness is determined by the item's {@code hashCode()} and {@code equals()}
     * methods (a {@code HashSet} of seen items is maintained).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList(1, 2, 2, 3, 1, 3))
     *     .distinct()
     *     .observe(System.out::println);   // prints 1, 2, 3
     * }</pre>
     *
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @see #distinctBy(Function)
     */
    public Observer<T> distinct() throws IllegalStateException {
        checkCurrentStage();
        ownerForStage().distinctByInternal(Function.identity());
        return this;
    }

    /**
     * Filters out items with duplicate keys as determined by the keyExtractor function.
     * Only the first item with each unique key is emitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList("apple", "banana", "apricot", "blueberry"))
     *     .distinctBy(s -> s.charAt(0))   // distinct by first letter
     *     .observe(System.out::println);  // prints apple, banana
     * }</pre>
     *
     * @param keyExtractor function to extract the key used to determine uniqueness; key
     *        equality is based on {@code hashCode()} and {@code equals()}
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #distinct()
     */
    public Observer<T> distinctBy(final Function<? super T, ?> keyExtractor) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        ownerForStage().distinctByInternal(keyExtractor);
        return this;
    }

    /**
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}
     */
    private void distinctByInternal(final Function<? super T, ?> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        appendOperator(new Dispatcher<>() {
            private volatile Set<Object> set = N.newHashSet();

            {
                // Release the backing table as well as its keys when this single-use pipeline finishes.
                terminationActions.add(() -> {
                    synchronized (holder) {
                        set = null;
                    }
                });
            }

            @Override
            public void onNext(final Object param) {
                if (downDispatcher == null || set == null) {
                    return;
                }

                final Object key = keyExtractor.apply((T) param);
                final boolean added;
                synchronized (holder) {
                    if (set == null) {
                        return;
                    }
                    added = set.add(key);
                }

                if (added) {
                    downDispatcher.onNext(param);
                }
            }

            @Override
            public void onError(final Exception error) {
                synchronized (holder) {
                    set = null;
                }

                super.onError(error);
            }

            @Override
            public void onComplete() {
                synchronized (holder) {
                    set = null;
                }

                super.onComplete();
            }
        });
    }

    /**
     * Filters items emitted by this Observer, only emitting those that satisfy the predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList(1, 2, 3, 4, 5))
     *     .filter(n -> n % 2 == 0)
     *     .observe(System.out::println);   // prints 2, 4
     * }</pre>
     *
     * @param filter the predicate used to test each item; items for which the predicate returns
     *               {@code true} are forwarded downstream
     * @return this Observer instance for method chaining
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     */
    public Observer<T> filter(final Predicate<? super T> filter) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgNotNull(filter, cs.filter);
        pipelineOwner.appendTransform(value -> filter.test((T) value) ? value : Transforms.REJECTED);
        return this;
    }

    /**
     * Transforms each item emitted by this Observer by applying a mapper function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList(1, 2, 3))
     *     .map(n -> n * n)
     *     .observe(System.out::println);   // prints 1, 4, 9
     * }</pre>
     *
     * @param <R> the type of items emitted after transformation
     * @param mapper the function to transform each item
     * @return a new current {@code Observer<R>} stage, invalidating prior handles, emitting the
     *         transformed items
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #flatMap(Function)
     */
    public <R> Observer<R> map(final Function<? super T, R> mapper) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgNotNull(mapper, cs.mapper);
        return nextStage(() -> pipelineOwner.appendTransform((Function<Object, ?>) mapper));
    }

    /**
     * Transforms each item into a collection and flattens the results into a single sequence.
     * This is useful for one-to-many transformations.
     * Traversal of a mapped collection stops when a downstream {@link #limit(long)} is reached,
     * and subsequent inputs are not passed to the mapper.
     * An upstream limit still allows all mapped items from each accepted input to be emitted,
     * including inputs emitted by a buffer during normal completion.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList("Hello World", "Foo Bar"))
     *     .flatMap(s -> Arrays.asList(s.split(" ")))
     *     .observe(System.out::println);   // prints Hello, World, Foo, Bar
     * }</pre>
     *
     * @param <R> the type of items in the flattened sequence
     * @param mapper function that transforms each item into a collection; if it returns
     *        {@code null} or an empty collection, no items are emitted for that input
     * @return a new current {@code Observer<R>} stage, invalidating prior handles, emitting the
     *         flattened items
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #map(Function)
     */
    public <R> Observer<R> flatMap(final Function<? super T, ? extends Collection<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgNotNull(mapper, cs.mapper);
        return nextStage(() -> ownerForStage().flatMapInternal(mapper));
    }

    private <R> void flatMapInternal(final Function<? super T, ? extends Collection<? extends R>> mapper) {
        appendOperator(new Dispatcher<>() {
            @Override
            public void onNext(final Object param) {
                if (downDispatcher != null && !terminalDelivered && !downDispatcher.isLimitReached()) {
                    final Collection<? extends R> c = mapper.apply((T) param);

                    if (N.notEmpty(c)) {
                        final Iterator<? extends R> iter = c.iterator();

                        while (!terminalDelivered && !downDispatcher.isLimitReached() && iter.hasNext()) {
                            downDispatcher.onNext(iter.next());
                        }
                    }
                }
            }
        });
    }

    /**
     * Buffers items into lists based on a time window. Emits a list of items
     * every timespan period. Normal completion emits a final non-empty partial
     * buffer; an error discards it.
     * Each emitted list is independently mutable. The elements themselves are shared.
     *
     * <p>A window that expires with no items buffered still emits an empty list; the periodic emission is
     * never suppressed. Only the final partial buffer delivered on normal completion is suppressed when it
     * is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * eventObserver
     *     .buffer(1000, TimeUnit.MILLISECONDS)
     *     .observe(list -> System.out.println("Events in last second: " + list.size()));
     * }</pre>
     *
     * @param timespan the time window duration
     * @param unit the time unit of the timespan
     * @return a new current typed stage, invalidating prior handles, emitting {@code List<T>} buffers of items
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code timespan} is zero or negative or {@code unit} is {@code null}.
     * @see #buffer(long, TimeUnit, int)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#buffer(long,%20java.util.concurrent.TimeUnit)">RxJava#buffer(long, java.util.concurrent.TimeUnit)</a>
     */
    public Observer<List<T>> buffer(final long timespan, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgument(timespan > 0, "timespan cannot be 0 or negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");
        return nextStage(() -> ownerForStage().bufferInternal(timespan, unit, Integer.MAX_VALUE));
    }

    /**
     * Buffers items into lists based on time windows or item count, whichever occurs first.
     * Emits when either the time window expires or the buffer reaches the specified count.
     * Normal completion emits a final non-empty partial buffer; an error discards it.
     * Each emitted list is independently mutable. The elements themselves are shared.
     *
     * <p>A window that expires with no items buffered still emits an empty list; the periodic emission is
     * never suppressed. Only the final partial buffer delivered on normal completion is suppressed when it
     * is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * dataObserver
     *     .buffer(5000, TimeUnit.MILLISECONDS, 10)
     *     .observe(batch -> processBatch(batch));
     * }</pre>
     *
     * @param timespan the time window duration
     * @param unit the time unit of the timespan
     * @param count the maximum number of items per buffer
     * @return a new current typed stage, invalidating prior handles, emitting {@code List<T>} buffers of items
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code timespan} or {@code count} is zero or negative, or {@code unit} is
     *         {@code null}.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#buffer(long,%20java.util.concurrent.TimeUnit,%20int)">RxJava#buffer(long, java.util.concurrent.TimeUnit, int)</a>
     */
    public Observer<List<T>> buffer(final long timespan, final TimeUnit unit, final int count) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgument(timespan > 0, "timespan cannot be 0 or negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");
        N.checkArgument(count > 0, "count cannot be 0 or negative");
        return nextStage(() -> ownerForStage().bufferInternal(timespan, unit, count));
    }

    private void bufferInternal(final long timespan, final TimeUnit unit, final int count) {
        appendOperator(new Dispatcher<>() {
            private ArrayList<T> queue = new ArrayList<>();
            private volatile ScheduledFuture<?> scheduledFuture;
            private boolean terminated = false;

            { //NOSONAR
                addSubscriptionActionInternal(this::startScheduling);
                terminationActions.add(() -> terminate(false));
            }

            private void startScheduling() {
                final ScheduledFuture<?> future = schedulerForIntermediateOp.scheduleAtFixedRate(() -> runEvent(this::emitPeriodically), timespan, timespan,
                        unit);
                scheduledFuture = future;
                scheduledFutures.put(future, Math.max(1L, unit.toMillis(timespan)));
            }

            @Override
            public void onNext(final Object param) {
                synchronized (holder) {
                    if (terminated) {
                        return;
                    }

                    // Allocate a count-sized batch only once that many elements have actually
                    // arrived. Time-only buffers use Integer.MAX_VALUE as their count.
                    if (queue == null) {
                        queue = new ArrayList<>(count);
                    }

                    queue.add((T) param);

                    if (queue.size() == count) {
                        // Transfer ownership before calling user code, which can reenter onNext.
                        final ArrayList<T> list = queue;
                        queue = null;
                        list.trimToSize();

                        if (downDispatcher != null && !isLimitReached()) {
                            // Serialize count-triggered delivery with terminal signals.
                            downDispatcher.onNext(list);
                        }
                    }
                }
            }

            @Override
            public void onError(final Exception error) {
                if (terminate(false) != TERMINATED_BUFFER) {
                    super.onError(error);
                }
            }

            @Override
            public void onComplete() {
                final List<T> pending = terminate(true);

                if (pending == TERMINATED_BUFFER) {
                    return;
                }

                if (N.notEmpty(pending) && downDispatcher != null && !isLimitReached()) {
                    try {
                        downDispatcher.onNext(pending);
                    } catch (final Exception e) {
                        if (terminalDelivered) {
                            throw ExceptionUtil.toRuntimeException(e, true);
                        }
                        super.onError(e);
                        return;
                    }
                }

                super.onComplete();
            }

            private final List<T> TERMINATED_BUFFER = new ArrayList<>(0);

            private void emitPeriodically() {
                Exception failure = null;

                synchronized (holder) {
                    if (terminated) {
                        return;
                    }

                    final List<T> list;

                    if (N.isEmpty(queue)) {
                        list = new ArrayList<>(0);
                        // An idle window ends a burst. Forget the peak capacity before the next one.
                        if (queue == null) {
                            queue = new ArrayList<>();
                        } else {
                            queue.trimToSize();
                        }
                    } else {
                        list = new ArrayList<>(queue);
                        queue.clear();
                    }

                    if (downDispatcher != null && !isLimitReached()) {
                        try {
                            // Serialize scheduled delivery with terminal signals.
                            downDispatcher.onNext(list);
                        } catch (final Exception e) {
                            terminated = true;
                            hasMore = false;
                            queue = null;
                            failure = e;
                        }
                    }
                }

                if (failure != null) {
                    cancelScheduledFuture();
                    if (terminalDelivered) {
                        throw ExceptionUtil.toRuntimeException(failure, true);
                    }
                    super.onError(failure);
                }
            }

            private List<T> terminate(final boolean takePending) {
                cancelScheduledFuture();

                synchronized (holder) {
                    if (terminated) {
                        return TERMINATED_BUFFER;
                    }

                    terminated = true;
                    final ArrayList<T> pending = takePending && N.notEmpty(queue) ? queue : null;
                    queue = null;

                    if (pending != null) {
                        pending.trimToSize();
                    }

                    return pending;
                }
            }

            private void cancelScheduledFuture() {
                final ScheduledFuture<?> future = scheduledFuture;

                if (future != null) {
                    future.cancel(false);
                }
            }
        });
    }

    /**
     * Buffers items into lists based on sliding time windows. Creates overlapping or
     * gapped windows based on the timespan and timeskip parameters. Normal completion
     * emits each active non-empty partial window; an error discards active windows.
     *
     * <p>Each emitted list is independent and is no longer modified by this operator. Overlapping lists
     * can contain the same element objects; the elements themselves are not copied.</p>
     *
     * <p>A window that expires with no items buffered still emits an empty list; the periodic emission is
     * never suppressed. Only the active partial windows delivered on normal completion are suppressed when
     * they are empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Overlapping windows: every 3 seconds, emit items from last 5 seconds
     * observer.buffer(5, 3, TimeUnit.SECONDS)
     *     .observe(window -> System.out.println("Window: " + window));
     * }</pre>
     *
     * @param timespan the duration of each buffer window
     * @param timeskip the interval between starting new buffers
     * @param unit the time unit for both timespan and timeskip
     * @return a new current typed stage, invalidating prior handles, emitting {@code List<T>} buffers of items
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code timespan} or {@code timeskip} is zero or negative, or {@code unit}
     *         is {@code null}.
     * @see #buffer(long, long, TimeUnit, int)
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#buffer(long,%20long,%20java.util.concurrent.TimeUnit)">RxJava#buffer(long, long, java.util.concurrent.TimeUnit)</a>
     */
    public Observer<List<T>> buffer(final long timespan, final long timeskip, final TimeUnit unit) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgument(timespan > 0, "timespan cannot be 0 or negative");
        N.checkArgument(timeskip > 0, "timeskip cannot be 0 or negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");
        return nextStage(() -> ownerForStage().bufferInternal(timespan, timeskip, unit, Integer.MAX_VALUE));
    }

    /**
     * Buffers items into lists based on sliding time windows with a maximum count per buffer.
     * Creates overlapping or gapped windows that emit when either the window duration
     * expires or the count is reached. Normal completion emits each active non-empty partial
     * window; an error discards active windows.
     *
     * <p>Each emitted list is independent and is no longer modified by this operator. Overlapping lists
     * can contain the same element objects; the elements themselves are not copied. A downstream limit
     * can stop delivery partway through several windows completed by the same input item.</p>
     *
     * <p>A window that expires with no items buffered still emits an empty list; the periodic emission is
     * never suppressed. Only the active partial windows delivered on normal completion are suppressed when
     * they are empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * sensorData
     *     .buffer(10, 5, TimeUnit.SECONDS, 100) // 10s windows every 5s, max 100 items
     *     .observe(window -> analyzeWindow(window));
     * }</pre>
     *
     * @param timespan the duration of each buffer window
     * @param timeskip the interval between starting new buffers
     * @param unit the time unit for both timespan and timeskip
     * @param count the maximum number of items per buffer
     * @return a new current typed stage, invalidating prior handles, emitting {@code List<T>} buffers of items
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code timespan}, {@code timeskip}, or {@code count} is zero or negative,
     *         or {@code unit} is {@code null}.
     * @see <a href="http://reactivex.io/RxJava/2.x/javadoc/io/reactivex/Observable.html#buffer(long,%20long,%20java.util.concurrent.TimeUnit)">RxJava#buffer(long, long, java.util.concurrent.TimeUnit)</a>
     */
    public Observer<List<T>> buffer(final long timespan, final long timeskip, final TimeUnit unit, final int count)
            throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgument(timespan > 0, "timespan cannot be 0 or negative");
        N.checkArgument(timeskip > 0, "timeskip cannot be 0 or negative");
        N.checkArgNotNull(unit, "Time unit cannot be null");
        N.checkArgument(count > 0, "count cannot be 0 or negative");
        return nextStage(() -> ownerForStage().bufferInternal(timespan, timeskip, unit, count));
    }

    private void bufferInternal(final long timespan, final long timeskip, final TimeUnit unit, final int count) {
        appendOperator(new Dispatcher<>() {
            private final List<List<T>> TERMINATED_WINDOWS = new ArrayList<>(0);
            private final List<List<T>> windows = new ArrayList<>();
            private final Map<List<T>, ScheduledFuture<?>> windowFutures = new IdentityHashMap<>();
            private volatile ScheduledFuture<?> windowStarter;
            private boolean terminated = false;

            { //NOSONAR
                addSubscriptionActionInternal(this::startScheduling);
                terminationActions.add(() -> terminate(false));
            }

            private void startScheduling() {
                synchronized (windows) {
                    final List<T> initialWindow = new ArrayList<>();
                    windows.add(initialWindow);

                    try {
                        windowFutures.put(initialWindow, schedulerForIntermediateOp.schedule(() -> runEvent(() -> emitWindow(initialWindow)), timespan, unit));

                        final ScheduledFuture<?> future = schedulerForIntermediateOp.scheduleAtFixedRate(() -> runEvent(this::startWindow), timeskip, timeskip,
                                unit);
                        windowStarter = future;
                        scheduledFutures.put(future, Math.max(1L, unit.toMillis(timeskip)));
                    } catch (final RuntimeException | Error e) {
                        terminateLocked();
                        throw e;
                    }
                }
            }

            @Override
            public void onNext(final Object param) {
                synchronized (windows) {
                    if (terminated) {
                        return;
                    }

                    List<List<T>> fullWindows = null;

                    for (final Iterator<List<T>> iter = windows.iterator(); iter.hasNext();) {
                        final List<T> window = iter.next();
                        window.add((T) param);

                        if (window.size() == count) {
                            iter.remove();

                            final ScheduledFuture<?> future = windowFutures.remove(window);

                            if (future != null) {
                                future.cancel(false);
                            }

                            if (fullWindows == null) {
                                fullWindows = new ArrayList<>();
                            }

                            // Removed windows are no longer mutated by the source, so ownership can pass downstream.
                            fullWindows.add(window);
                        }
                    }

                    if (fullWindows != null && downDispatcher != null) {
                        // Serialize count-triggered delivery with scheduled and terminal signals.
                        for (final List<T> window : fullWindows) {
                            // One input may complete several windows; a limit or terminal failure can stop delivery early.
                            if (terminalDelivered || isLimitReached()) {
                                break;
                            }
                            downDispatcher.onNext(window);
                        }
                    }
                }
            }

            @Override
            public void onError(final Exception error) {
                if (terminate(false) != TERMINATED_WINDOWS) {
                    super.onError(error);
                }
            }

            @Override
            public void onComplete() {
                final List<List<T>> pending = terminate(true);

                if (pending == TERMINATED_WINDOWS) {
                    return;
                }

                if (downDispatcher != null) {
                    try {
                        for (final List<T> window : pending) {
                            if (terminalDelivered || isLimitReached()) {
                                break;
                            }
                            downDispatcher.onNext(window);
                        }
                    } catch (final Exception e) {
                        if (terminalDelivered) {
                            throw ExceptionUtil.toRuntimeException(e, true);
                        }
                        super.onError(e);
                        return;
                    }
                }

                super.onComplete();
            }

            private void startWindow() {
                Exception failure = null;

                synchronized (windows) {
                    if (terminated) {
                        return;
                    }

                    final List<T> window = new ArrayList<>();
                    windows.add(window);

                    try {
                        windowFutures.put(window, schedulerForIntermediateOp.schedule(() -> runEvent(() -> emitWindow(window)), timespan, unit));
                    } catch (final Exception e) {
                        windows.remove(window);
                        hasMore = false;
                        terminateLocked();
                        failure = e;
                    }
                }

                if (failure != null) {
                    super.onError(failure);
                }
            }

            private void emitWindow(final List<T> window) {
                Exception failure = null;

                synchronized (windows) {
                    if (terminated) {
                        return;
                    }

                    // Equal contents do not identify the same overlapping window or scheduled callback.
                    int windowIndex = -1;
                    for (int i = 0, len = windows.size(); i < len; i++) {
                        if (windows.get(i) == window) {
                            windowIndex = i;
                            break;
                        }
                    }

                    if (windowIndex < 0) {
                        return;
                    }

                    windows.remove(windowIndex);

                    windowFutures.remove(window);

                    if (downDispatcher != null && !isLimitReached()) {
                        try {
                            // Serialize scheduled delivery with source and terminal signals.
                            downDispatcher.onNext(window);
                        } catch (final Exception e) {
                            hasMore = false;
                            terminateLocked();
                            failure = e;
                        }
                    }
                }

                if (failure != null) {
                    if (terminalDelivered) {
                        throw ExceptionUtil.toRuntimeException(failure, true);
                    }
                    super.onError(failure);
                }
            }

            private List<List<T>> terminate(final boolean takePending) {
                synchronized (windows) {
                    if (terminated) {
                        return TERMINATED_WINDOWS;
                    }

                    final List<List<T>> pending = new ArrayList<>();

                    if (takePending) {
                        for (final List<T> window : windows) {
                            if (N.notEmpty(window)) {
                                pending.add(window);
                            }
                        }
                    }

                    terminateLocked();
                    return pending;
                }
            }

            private void terminateLocked() {
                terminated = true;

                final ScheduledFuture<?> starter = windowStarter;

                if (starter != null) {
                    starter.cancel(false);
                }

                for (final ScheduledFuture<?> future : windowFutures.values()) {
                    future.cancel(false);
                }

                windows.clear();
                windowFutures.clear();
            }
        });
    }

    /**
     * Subscribes to this Observer with an action to be performed on each emitted item.
     * If an error occurs, it is rethrown as a {@code RuntimeException} (the default missing
     * error handler). Subscription is asynchronous; this method returns immediately and
     * items are delivered on a background thread.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Observer.of(Arrays.asList(1, 2, 3))
     *     .observe(System.out::println);
     * }</pre>
     *
     * @param action the action to perform on each item
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @see #observe(Consumer, Consumer)
     * @see #observe(Consumer, Consumer, Runnable)
     */
    public void observe(final Consumer<? super T> action) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgNotNull(action, cs.action);

        observe(action, ON_ERROR_MISSING);
    }

    /**
     * Subscribes to this Observer with actions for items and errors.
     * The completion action is an empty no-op action. Subscription is asynchronous; this
     * method returns immediately and items are delivered on a background thread.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * dataObserver.observe(
     *     data -> processData(data),
     *     error -> logger.error("Error processing data", error)
     * );
     * }</pre>
     *
     * @param action the action to perform on each item
     * @param onError the action to perform on error
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if any of {@code action}, {@code onError} is {@code null}.
     * @see #observe(Consumer, Consumer, Runnable)
     */
    public void observe(final Consumer<? super T> action, final Consumer<? super Exception> onError) throws IllegalStateException, IllegalArgumentException {
        checkCurrentStage();
        N.checkArgNotNull(action, cs.action);
        N.checkArgNotNull(onError, cs.onError);

        observe(action, onError, EMPTY_ACTION);
    }

    /**
     * Subscribes to this Observer with actions for items, errors, and completion.
     * This is the most complete form of subscription. Subscription is asynchronous; this
     * method returns immediately and items are delivered on a background thread. Concrete
     * implementations validate their arguments.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * fileProcessor.observe(
     *     line -> processLine(line),
     *     error -> logger.error("Error reading file", error),
     *     () -> logger.info("File processing completed")
     * );
     * }</pre>
     *
     * @param action the action to perform on each item
     * @param onError the action to perform on error
     * @param onComplete the action to perform on completion
     * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
     * @throws IllegalArgumentException if any callback is {@code null}.
     */
    public abstract void observe(final Consumer<? super T> action, final Consumer<? super Exception> onError, final Runnable onComplete)
            throws IllegalStateException, IllegalArgumentException;

    /** Cancels and forgets all periodic intermediate-operation tasks associated with this Observer. */
    void cancelScheduledFutures() {
        if (scheduledFutures.isEmpty()) {
            return;
        }

        // Custom sources can register futures whose cancellation throws or calls back here.
        // Detach them first so reentrant cleanup never retries a task in this batch.
        final ScheduledFuture<?>[] tasks = scheduledFutures.keySet().toArray(ScheduledFuture<?>[]::new);
        scheduledFutures.clear();
        Throwable failure = null;

        for (final ScheduledFuture<?> future : tasks) {
            try {
                future.cancel(false);
            } catch (final Throwable cancellationFailure) {
                failure = combineFailures(failure, cancellationFailure);
            }
        }

        rethrowCleanupFailure(failure);
    }

    /**
     * Internal dispatcher class that handles the chaining of operators and event propagation
     * through the Observer pipeline. Adjacent maps, filters and timestamps can share a dispatcher.
     *
     * @param <T> the type of items handled by this dispatcher
     */
    protected static class Dispatcher<T> {

        /** Creates an empty dispatcher with no downstream dispatcher. */
        protected Dispatcher() {
            // Empty by design.
        }

        /** Mutable value for timed operators. Its initial value is also legal as ordinary data. */
        protected final Holder<Object> holder = Holder.of(NONE);

        /** The next dispatcher in the chain, or {@code null} if this is the last dispatcher. */
        protected Dispatcher<T> downDispatcher;

        // Only limits later in the pipeline constrain this dispatcher's output. The observer's
        // hasMore flag also represents upstream completion and cannot distinguish that case.
        boolean isLimitReached() {
            return downDispatcher != null && downDispatcher.isLimitReached();
        }

        /**
         * Propagates an item to the next dispatcher in the chain.
         *
         * @param value the item to propagate
         */
        public void onNext(final T value) {
            if (downDispatcher != null) {
                downDispatcher.onNext(value);
            }
        }

        /**
         * Signals an exception to the next dispatcher in the chain.
         *
         * @param error the exception to signal; must not be {@code null}
         */
        public void onError(final Exception error) {
            if (downDispatcher != null) {
                downDispatcher.onError(error);
            }
        }

        /**
         * Signals completion to the next dispatcher in the chain.
         */
        public void onComplete() {
            if (downDispatcher != null) {
                downDispatcher.onComplete();
            }
        }

        /**
         * Appends the given dispatcher to the tail of this dispatcher chain,
         * making it the new last element.
         *
         * @param downDispatcher the dispatcher to append; must not be {@code null}
         * @throws IllegalArgumentException if {@code downDispatcher} is {@code null}.
         */
        public void append(final Dispatcher<T> downDispatcher) throws IllegalArgumentException {
            N.checkArgNotNull(downDispatcher, cs.downDispatcher);

            Dispatcher<T> tmp = this;

            while (tmp.downDispatcher != null) {
                tmp = tmp.downDispatcher;
            }

            tmp.downDispatcher = downDispatcher;
        }
    }

    /**
     * Base class for terminal dispatchers that handle the final subscription callbacks
     * including onError and onComplete handlers.
     *
     * @param <T> the type of items handled by this dispatcher
     */
    protected abstract static class DispatcherBase<T> extends Dispatcher<T> {

        /** The consumer invoked when an error is signalled. */
        private final Consumer<? super Exception> onError;

        /** The runnable invoked when the stream completes normally. */
        private final Runnable onComplete;

        /**
         * Constructs a terminal dispatcher with the given error and completion handlers.
         *
         * @param onError the consumer to invoke when an error is signalled
         * @param onComplete the runnable to invoke when the stream completes
         * @throws IllegalArgumentException if {@code onError} or {@code onComplete} is {@code null}
         */
        protected DispatcherBase(final Consumer<? super Exception> onError, final Runnable onComplete) throws IllegalArgumentException {
            N.checkArgNotNull(onError, cs.onError);
            N.checkArgNotNull(onComplete, cs.onComplete);

            this.onError = onError;
            this.onComplete = onComplete;
        }

        @Override
        public void onError(final Exception error) {
            onError.accept(error);
        }

        @Override
        public void onComplete() {
            onComplete.run();
        }
    }

    /**
     * Base class for concrete Observer implementations. Provides a foundation
     * for specific Observer types like BlockingQueueObserver and IteratorObserver.
     *
     * @param <T> the type of items emitted by this Observer
     */
    protected abstract static class ObserverBase<T> extends Observer<T> {

        /** Creates a new {@code ObserverBase} instance with a default empty dispatcher chain. */
        protected ObserverBase() {

        }
    }

    /** An asynchronous subscription transfers its single-use input to the source task. */
    private abstract static class AsyncObserver<T, S> extends ObserverBase<T> {
        private S input;

        AsyncObserver(final S input) {
            this.input = input;
        }

        @Override
        public final void observe(final Consumer<? super T> action, final Consumer<? super Exception> onError, final Runnable onComplete)
                throws IllegalStateException, IllegalArgumentException {
            beginSubscription(action, onError, onComplete);

            // Transfer only after validation. A rejected subscription must leave the source
            // available, and a blocked read must keep a stable reference during cancellation.
            final S source = input;
            input = null;
            installSubscription(this, action, onError, onComplete);
            final Observer<T> self = this;

            self.startSource(() -> asyncExecutor.execute(() -> {
                try {
                    drain(source);
                    self.finishSubscription(null);
                } catch (final Error fatal) {
                    self.abortSubscription(fatal);
                    throw fatal;
                } catch (final Exception e) {
                    self.reportSourceFailure(e);
                }
            }));
        }

        abstract void drain(S source) throws InterruptedException;
    }

    /** Polls until a completion flag or a downstream stop. An empty queue keeps waiting. */
    static final class BlockingQueueObserver<T> extends AsyncObserver<T, BlockingQueue<T>> {
        BlockingQueueObserver(final BlockingQueue<T> queue) {
            super(queue);
        }

        @Override
        void drain(final BlockingQueue<T> queue) throws InterruptedException {
            final Observer<T> self = this;

            while (hasMore) {
                final T next = self.pollSource(queue);

                if (!hasMore || next == COMPLETE_FLAG) {
                    break;
                }

                if (next != null) {
                    self.emitSource(next);
                }
            }
        }
    }

    /** Pulls from an iterator until exhaustion or a downstream stop. */
    static final class IteratorObserver<T> extends AsyncObserver<T, Iterator<? extends T>> {
        IteratorObserver(final Iterator<? extends T> iterator) {
            super(iterator);
        }

        @Override
        void drain(final Iterator<? extends T> iter) {
            final Observer<T> self = this;

            while (hasMore && iter.hasNext()) {
                // A timer can terminate the subscription while hasNext() is blocked.
                if (!hasMore) {
                    break;
                }

                self.emitSource(iter.next());
            }
        }
    }

    /**
     * Observer implementation that emits a single value after a specified delay.
     * Used by the timer() factory method to create delayed emissions.
     *
     * @param <T> the type of items emitted (always Long for timers)
     */
    static final class TimerObserver<T> extends ObserverBase<T> {

        /** The delay before the single emission, expressed in {@link #unit}. */
        private final long delay;

        /** The time unit for {@link #delay}. */
        private final TimeUnit unit;

        TimerObserver(final long delay, final TimeUnit unit) {
            this.delay = delay;
            this.unit = unit;
        }

        /**
         * Subscribes to the timer with the specified handlers.
         * Schedules a single emission of {@code 0L} after the configured delay on
         * {@link Observer#schedulerForObserveOp}, then signals completion. If an upstream
         * stop condition (for example {@code limit(0)}) is already in effect, no value is
         * emitted and completion is signalled asynchronously without waiting for the timer.
         *
         * @param action the action to perform when the timer fires
         * @param onError the consumer invoked if an exception occurs during the scheduled emission
         * @param onComplete the runnable invoked immediately after the single emission
         * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
         * @throws IllegalArgumentException if any of {@code action}, {@code onError}, or {@code onComplete} is
         *         {@code null}.
         */
        @Override
        public void observe(final Consumer<? super T> action, final Consumer<? super Exception> onError, final Runnable onComplete)
                throws IllegalStateException, IllegalArgumentException {
            beginSubscription(action, onError, onComplete);
            installSubscription(this, action, onError, onComplete);

            final Runnable task = () -> {
                ((Observer<?>) this).emitSource(0L);
                ((Observer<?>) this).finishSubscription(null);
            };
            ((Observer<?>) this).startSource(() -> {
                if (hasMore) {
                    ((Observer<?>) this).publishSourceFuture(schedulerForObserveOp.schedule(task, delay, unit));
                } else {
                    schedulerForObserveOp.execute(task);
                }
            });
        }
    }

    /**
     * Observer implementation that emits sequential numbers at fixed intervals.
     * Used by the interval() factory methods to create periodic emissions.
     *
     * @param <T> the type of items emitted (always Long for intervals)
     */
    static final class IntervalObserver<T> extends ObserverBase<T> {

        /** The delay before the first emission, expressed in {@link #unit}. */
        private final long initialDelay;

        /** The period between successive emissions, expressed in {@link #unit}. */
        private final long period;

        /** The time unit for {@link #initialDelay} and {@link #period}. */
        private final TimeUnit unit;

        IntervalObserver(final long initialDelay, final long period, final TimeUnit unit) {
            this.initialDelay = initialDelay;
            this.period = period;
            this.unit = unit;
        }

        /**
         * Subscribes to the interval with the specified handlers.
         * Schedules a fixed-rate task on {@link Observer#schedulerForObserveOp} that emits
         * sequential {@code Long} values starting from {@code 0} after {@code initialDelay},
         * then every {@code period}. Cancels the task when {@link #hasMore} becomes {@code false}.
         * If production was stopped before subscription (for example by {@code limit(0)}),
         * completion is signalled asynchronously without waiting for {@code initialDelay}.
         *
         * @param action the action to perform on each emission
         * @param onError the consumer invoked if an exception occurs during an emission
         * @param onComplete the runnable invoked when the interval is cancelled
         * @throws IllegalStateException if this stage has been replaced or the pipeline has already been subscribed
         * @throws IllegalArgumentException if any of {@code action}, {@code onError}, or {@code onComplete} is
         *         {@code null}.
         */
        @Override
        public void observe(final Consumer<? super T> action, final Consumer<? super Exception> onError, final Runnable onComplete)
                throws IllegalStateException, IllegalArgumentException {
            beginSubscription(action, onError, onComplete);
            installSubscription(this, action, onError, onComplete);

            ((Observer<?>) this).startSource(() -> {
                if (!hasMore) {
                    schedulerForObserveOp.execute(() -> ((Observer<?>) this).finishSubscription(null));
                    return;
                }
                final AtomicLong value = new AtomicLong();
                final ScheduledFuture<?> task = schedulerForObserveOp.scheduleAtFixedRate(() -> ((Observer<?>) this).emitSource(value.getAndIncrement()),
                        initialDelay, period, unit);
                ((Observer<?>) this).publishSourceFuture(task);
            });
        }

    }
}
