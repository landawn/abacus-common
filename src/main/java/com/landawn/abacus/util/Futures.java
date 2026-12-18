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

import java.lang.ref.WeakReference;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.Tuple.Tuple5;
import com.landawn.abacus.util.Tuple.Tuple6;
import com.landawn.abacus.util.Tuple.Tuple7;

/**
 * Coordinates already-started computations. Collection overloads take a snapshot in encounter order.
 * {@code allOf} returns results in that order, {@code anyOf} returns the first observed success, and
 * {@code iterate} exposes individual outcomes to a single consumer.
 * Iteration follows the order in which completion observers publish results, not necessarily the
 * original completion times: inputs already complete when registered and relay scheduling can
 * affect that order.
 * If an {@code iterate} factory fails during registration, already-submitted blocking relay tasks
 * are cancelled without cancelling the caller's input futures. Already-attached CompletableFuture callbacks
 * may remain registered until their inputs complete, but release the abandoned result queue and stop publishing.
 *
 * <p><b>Choosing a callback</b></p>
 * <ul>
 *   <li><b>{@code compose(...)}:</b> the zip/action function receives the {@link Future} handles themselves
 *       (call {@code get()} inside when you need values). Use this for conditional retrieval, short-circuiting,
 *       or custom timeout strategies against the futures.</li>
 *   <li><b>{@code combine(...)}:</b> the action receives the <b>unwrapped result values</b> after the inputs
 *       complete (or packs them into a {@code Tuple}). Prefer this for ordinary map/aggregate of completed results.</li>
 * </ul>
 *
 * <p><b>Common Usage Patterns:</b></p>
 * <pre>{@code
 * Future<String> name = CompletableFuture.completedFuture("Alice");
 * Future<Integer> count = CompletableFuture.completedFuture(3);
 *
 * // Collect values in input order or keep the distinct result types in a tuple.
 * List<Object> values = Futures.<Object>allOf(name, count).get();   // ["Alice", 3]
 * Tuple2<String, Integer> pair = Futures.combine(name, count).get();
 *
 * // Ignore an earlier failure if another source succeeds.
 * Future<String> missing = CompletableFuture.failedFuture(new IllegalStateException("offline"));
 * String available = Futures.anyOf(missing, name).get();   // "Alice"
 *
 * // Process each result as it becomes available.
 * ObjIterator<Integer> results = Futures.iterate(count, CompletableFuture.completedFuture(5));
 * while (results.hasNext()) {
 *     System.out.println(results.next());
 * }
 * }</pre>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>Construction:</b> Capturing the input handles normally takes O(n) time and space.
 *       A {@link Collections#nCopies(int, Object)} list needs only one handle and its repetition count.</li>
 *   <li><b>Memory Usage:</b> Results and completion observers can still take O(n) space.
 *       {@code anyOf} and {@code iterate} share one observer for a plain {@code CompletableFuture} or
 *       {@code FutureTask} repeated by {@code nCopies}. Iteration still delivers one result per position.
 *       Lazy mappings may produce a different result on each read and are observed separately.</li>
 *   <li><b>Thread Safety:</b> Aggregate state is isolated per call; completion observers may use shared thread-safe relay executors</li>
 *   <li><b>Completion Detection:</b> {@code isDone()}/{@code isCancelled()} scan the inputs linearly.
 *       {@code anyOf()} and {@code iterate()} register callbacks on {@code CompletableFuture} inputs, including
 *       pending exact instances wrapped directly by {@link ContinuableFuture#wrap(Future)}. They read completed
 *       plain tasks inline. Each remaining input needs one daemon relay thread blocked in {@code get()},
 *       so a large fan-out of such inputs can occupy many threads.</li>
 *   <li><b>Iterator Behavior:</b> Results are consumed lazily, while all input futures are registered when the iterator is created</li>
 * </ul>
 *
 * <p><b>Timeout and Cancellation Behavior:</b></p>
 * <ul>
 *   <li><b>Timed get:</b> a single-function {@code compose} passes deadline-bounded views to its callback.
 *       A two-function {@code compose} delegates timeout handling to its timed callback. Deadlines limit
 *       waits on the inputs but cannot preempt arbitrary callback code.</li>
 *   <li><b>Relay release:</b> relay threads are released when an outcome is published, when the last waiting caller
 *       leaves ({@code anyOf}) or when iteration ends, times out or is interrupted ({@code iterate}). Releasing a
 *       relay cancels only the relay's own wrapper task, never the input it was observing. Cancelling an {@code anyOf}
 *       aggregate attempts to cancel every input (see below); its relays are then released as those inputs complete</li>
 * </ul>
 *
 * <p><b>Composite cancellation:</b> {@code cancel} attempts every distinct input task and returns {@code true}
 * only if all of them accept cancellation. A {@code false} result can still mean some inputs were cancelled.
 * A plain {@link ContinuableFuture#wrap(Future)} and the transparent {@code map} and {@code thenUse} views share
 * their source's cancellation. {@code compose} requests cancellation for every listed handle, counting the
 * first answer for each task. Other composites request cancellation once per task.
 * If cancellation throws a runtime exception, later inputs are still attempted and distinct later exceptions are suppressed
 * on the first. {@code allOf} (and {@code combine}) reports cancellation once all inputs are done and
 * at least one was cancelled, and its {@code get} then throws {@link CancellationException} even when an input
 * <i>failure</i> is met first in input order (that failure is attached to the cancellation as suppressed);
 * {@code anyOf} requires every input to be cancelled. When a custom future throws from a status
 * check, these aggregates treat the corresponding status as unconfirmed when deciding cancellation.
 * This preserves observed failures even if a cancellation check fails. {@code compose}
 * reports cancellation only after its own successful {@code cancel} call, since its function may ignore
 * cancelled inputs. Cancelling a composite also affects inputs shared with other consumers.</p>
 *
 * <p><b>Null inputs:</b> {@code allOf}, {@code anyOf}, {@code combine} and {@code iterate} reject a {@code null} input
 * future with {@link NullPointerException} when they are created, before any input is observed; {@code compose}
 * hands its handles - a {@code null} one included - to the zip function, which owns them. The input collection
 * itself must always be non-null and non-empty ({@link IllegalArgumentException}).</p>
 *
 * <p><b>Iterator interruption:</b> interruption while waiting for the next result restores the
 * consumer thread's interrupt flag and ends iteration with one final failure. A result handler receives
 * that {@link InterruptedException}; an iterator without a handler wraps it in a runtime exception.
 * Pending relay tasks are released without cancelling the input futures.</p>
 *
 * @see ContinuableFuture
 * @see CompletableFuture
 * @see Future
 * @see ExecutorCompletionService
 * @see java.util.concurrent.Executor
 * @see com.landawn.abacus.util.Tuple
 * @see com.landawn.abacus.util.ObjIterator
 * @see java.util.function.Function
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/Future.html">Future Documentation</a>
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/CompletableFuture.html">CompletableFuture Documentation</a>
 */
public final class Futures {

    /**
     * Dedicated pool for the relay tasks created by {@code iterate(...)} and {@code anyOf(...)}.
     * Those tasks block in {@code Future.get()} and publish to an iterator queue or a shared aggregate
     * outcome, so they must never share a pool with the tasks that consume their results.
     *
     * <p>The default async executor is backed by an unbounded queue, and a {@link ThreadPoolExecutor}
     * only creates threads beyond its core size once its queue is full - so that pool never grows past
     * its core size. Running the relays there deadlocked permanently as soon as core-many consumers
     * (for example {@code ContinuableFuture#runAsyncAfterEither} continuations, which run on that same
     * pool and then block waiting for these relays) were in flight: every thread was parked waiting for
     * a relay that could never be scheduled. This pool uses direct hand-off, so submitting a relay
     * always starts or reuses a thread immediately and can never queue behind its own consumer.
     * Threads are daemon and idle out after 60 seconds. A relay can outlive its submitter and serve
     * unrelated future inputs, so workers never copy the first submitter's inheritable thread locals.</p>
     */
    private static final Executor RELAY_EXECUTOR = new ThreadPoolExecutor(0, Integer.MAX_VALUE, 60L, TimeUnit.SECONDS, new SynchronousQueue<>(),
            Thread.ofPlatform().name("abacus-futures-relay-", 1).daemon(true).priority(Thread.NORM_PRIORITY).inheritInheritableThreadLocals(false).factory());

    private Futures() {
        // Utility class - prevent instantiation
    }

    /**
     * Releases the background relay tasks still owned by an iterator returned by {@code iterate(...)},
     * for a consumer that deliberately stops early (for example an "either"/"first success" combinator
     * that only needs the first one or two outcomes). Without this, each abandoned input keeps a relay
     * thread blocked in {@code Future.get()} until that input completes on its own.
     *
     * @param iterator an iterator previously returned by one of the {@code iterate(...)} methods; anything
     *             else (including {@code null}) is ignored
     */
    static void cancelPendingRelays(final Iterator<?> iterator) {
        if (iterator instanceof ResultIterator<?> results) {
            results.cancelPending();
        }
    }

    /**
     * An {@link ObjIterator} over future outcomes that owns background relay tasks.
     *
     * @param <R> the element type produced by the result handler
     */
    abstract static class ResultIterator<R> extends ObjIterator<R> {

        /** Best-effort cancellation of the relay tasks whose results have not been consumed yet. */
        abstract void cancelPending();
    }

    /**
     * Composes two futures into a new ContinuableFuture by applying a zip function to the Future objects themselves.
     * This method allows you to create custom logic that operates on the Future objects directly, enabling
     * advanced composition patterns. The zip function receives the Future objects and can call get() on them
     * to retrieve their values.
     *
     * <p><b>Vs {@link #combine(Future, Future, Throwables.BiFunction)}:</b> {@code compose} passes
     * <b>{@code Future} handles</b> into the function; {@code combine} waits for completion and passes
     * <b>unwrapped values</b>. Prefer {@code combine} for simple value aggregation; use {@code compose}
     * when you need conditional {@code get()}, short-circuiting, or custom timeout handling on the futures.</p>
     *
     * <p>This overload uses the same function for both regular get() and timeout-based get() operations.
     * The function is executed when get() or get(timeout, unit) is called on the returned future, allowing
     * lazy evaluation of the composition logic. This provides maximum flexibility for orchestrating the
     * completion of multiple futures with custom coordination strategies.</p>
     *
     * <p><b>Key Characteristics:</b></p>
     * <ul>
     *   <li><b>Lazy Execution:</b> The zip function is not executed until get() is called on the returned future</li>
     *   <li><b>Custom Coordination:</b> Full control over how and when to retrieve values from input futures</li>
     *   <li><b>Exception Handling:</b> InterruptedException and ExecutionException are propagated directly</li>
     *   <li><b>Unified Behavior:</b> Same logic applies to both timed and untimed get operations</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic arithmetic combination
     * Future<Integer> future1 = CompletableFuture.completedFuture(5);
     * Future<Integer> future2 = CompletableFuture.completedFuture(10);
     *
     * ContinuableFuture<Integer> sum = Futures.compose(future1, future2,
     *     (f1, f2) -> f1.get() + f2.get());
     *
     * System.out.println(sum.get());   // prints 15
     *
     * // Custom error handling (note: under a timed get() the same catch also turns an input that is
     * // still pending when the budget runs out - a TimeoutException from its view - into the fallback)
     * Future<String> mayFail1 = riskyOperation1();
     * Future<String> mayFail2 = riskyOperation2();
     *
     * ContinuableFuture<String> combined = Futures.compose(mayFail1, mayFail2,
     *     (f1, f2) -> {
     *         try {
     *             return f1.get() + " " + f2.get();
     *         } catch (InterruptedException e) {
     *             throw e;
     *         } catch (Exception e) {
     *             return "Fallback value";
     *         }
     *     });
     *
     * // Conditional retrieval based on one future's result
     * Future<Boolean> condition = checkCondition();
     * Future<Data> expensiveData = loadExpensiveData();
     *
     * ContinuableFuture<Data> result = Futures.compose(condition, expensiveData,
     *     (condFuture, dataFuture) -> {
     *         if (condFuture.get()) {
     *             return dataFuture.get();
     *         } else {
     *             return Data.DEFAULT;
     *         }
     *     });
     * }</pre>
     *
     * <p>Each get runs the zip function on the calling thread and recomputes the result.
     * For {@code get(timeout, unit)}, the zip receives views that share a single deadline.
     * Each non-null input position gets its own view with identity-based equality, even when
     * several positions refer to the same future. A later timed get creates fresh
     * views. Each null input is passed through unchanged.</p>
     *
     * <p>The zip decides which inputs to read. Reading a still-pending input after the budget
     * expires throws {@link TimeoutException}, even from a view's no-argument {@code get()}.
     * Since {@link Future#get()} does not declare that exception, the zip can handle it by
     * using the view's timed get or by catching {@code Exception}. Otherwise the composed
     * future propagates the timeout directly. Unread inputs never delay the zip. The deadline
     * limits waits on the inputs and does not interrupt the zip's own work. Use the overload
     * with a separate timeout function to select a different strategy for timed calls.</p>
     *
     * <p>The returned future's get methods propagate InterruptedException, ExecutionException and
     * CancellationException directly. Other exceptions from the zip function are wrapped in
     * ExecutionException. The timed get method also propagates TimeoutException directly.</p>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <R> the result type of the composed future.
     * @param cf1 the first future to compose; may be {@code null} (passed to {@code zipFunctionForGet} unchanged;
     *            see {@code @throws NullPointerException}).
     * @param cf2 the second future to compose; may be {@code null} (passed to {@code zipFunctionForGet} unchanged;
     *            see {@code @throws NullPointerException}).
     * @param zipFunctionForGet the function that combines the futures' results. Receives both Future objects
     *                         as parameters and returns the composed result.
     * @return a lazy {@code ContinuableFuture} whose {@code get()} invokes the supplied zip function;
     *         the function decides whether and how to wait for the inputs, while {@code isDone()} is
     *         {@code true} once both input futures are done or this composite was successfully cancelled.
     * @throws IllegalArgumentException if {@code zipFunctionForGet} is {@code null}.
     * @throws NullPointerException from {@code isDone()}/{@code cancel()} of the returned future when a handle is
     *         {@code null} ({@code isCancelled()} reports only the composite's own cancellation and never dereferences a
     *         handle); a {@code null} handle is otherwise passed to the zip function unchanged, by the timed and the
     *         untimed get alike.
     * @see #compose(Future, Future, Throwables.BiFunction, Throwables.Function)
     * @see #combine(Future, Future, Throwables.BiFunction)
     * @see ContinuableFuture
     */
    public static <T1, T2, R> ContinuableFuture<R> compose(final Future<T1> cf1, final Future<T2> cf2,
            final Throwables.BiFunction<? super Future<T1>, ? super Future<T2>, ? extends R, ? extends Exception> zipFunctionForGet)
            throws IllegalArgumentException {
        // The timed get runs the same zip over deadline-bounded views of the inputs, so Future.get(timeout, unit)
        // cannot block past its budget while the zip still decides which inputs it reads (see DeadlineBoundedFuture).
        // zipFunctionForGet is validated by the two-function overload.
        return compose(cf1, cf2, zipFunctionForGet, t -> {
            final Deadline deadline = new Deadline(t._3, t._4);
            return zipFunctionForGet.apply(DeadlineBoundedFuture.over(t._1, deadline), DeadlineBoundedFuture.over(t._2, deadline));
        });
    }

    /**
     * Composes two futures into a new ContinuableFuture with separate functions for regular and timeout-based operations.
     * This method provides maximum flexibility by allowing different logic for get() and get(timeout, unit) calls.
     * The timeout function receives a Tuple4 containing both futures, the timeout value, and the time unit, enabling
     * time-aware coordination strategies.
     *
     * <p>This is useful when you need different behavior for time-constrained operations, such as returning
     * a default value or using a different computation strategy when under time pressure. This enables
     * sophisticated patterns like graceful degradation, partial results, or fallback strategies when
     * operating under strict time constraints.</p>
     *
     * <p><b>Key Characteristics:</b></p>
     * <ul>
     *   <li><b>Dual Strategies:</b> Different execution paths for time-unlimited and time-limited scenarios</li>
     *   <li><b>Timeout Awareness:</b> Timeout function receives exact timeout parameters for precise control</li>
     *   <li><b>Graceful Degradation:</b> Supports returning partial or cached results when time is limited</li>
     *   <li><b>Performance Optimization:</b> Allows skipping expensive operations when under time pressure</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic timeout handling with fallback
     * Future<String> slowFuture = ContinuableFuture.call(() -> {
     *     Thread.sleep(5000);
     *     return "Slow Result";
     * });
     * Future<String> fastFuture = CompletableFuture.completedFuture("Fast Result");
     *
     * ContinuableFuture<String> composed = Futures.compose(slowFuture, fastFuture,
     *     (f1, f2) -> f1.get() + " + " + f2.get(),
     *     tuple -> {
     *         // For timeout, just use the fast future
     *         return "Timeout: " + tuple._2.get(tuple._3, tuple._4);
     *     });
     *
     * // Will return quickly with timeout logic
     * String result = composed.get(100, TimeUnit.MILLISECONDS);
     *
     * // Sophisticated timeout handling with partial results
     * Future<List<Data>> primaryData = fetchPrimaryData();
     * Future<List<Data>> cachedData = fetchCachedData();
     *
     * ContinuableFuture<Report> report = Futures.compose(primaryData, cachedData,
     *     // Full computation when time unlimited
     *     (primary, cached) -> {
     *         List<Data> all = new ArrayList<>(primary.get());
     *         all.addAll(cached.get());
     *         return generateFullReport(all);
     *     },
     *     // Quick computation when time limited
     *     tuple -> {
     *         try {
     *             // Try primary first with available time
     *             List<Data> data = tuple._1.get(tuple._3, tuple._4);
     *             return generateQuickReport(data);
     *         } catch (TimeoutException e) {
     *             // Fall back to cache if primary times out
     *             if (tuple._2.isDone()) {
     *                 return generateQuickReport(tuple._2.get());
     *             }
     *             return Report.EMPTY;
     *         }
     *     });
     *
     * // Conditional expensive operation
     * Future<Boolean> shouldProcess = checkProcessingFlag();
     * Future<ExpensiveData> expensiveOperation = performExpensiveOperation();
     *
     * ContinuableFuture<Outcome> outcome = Futures.compose(shouldProcess, expensiveOperation,
     *     (flag, data) -> flag.get() ? processData(data.get()) : Outcome.SKIPPED,
     *     tuple -> {
     *         // Under timeout, skip expensive operation if flag is false
     *         boolean process = tuple._1.get(tuple._3 / 2, tuple._4);
     *         if (!process) {
     *             return Outcome.SKIPPED;
     *         }
     *         return processData(tuple._2.get(tuple._3 / 2, tuple._4));
     *     });
     * }</pre>
     *
     * <p>Each call to a get method runs the corresponding zip function on the calling thread; its result is
     * not cached. {@code get(timeout, unit)} hands {@code zipFunctionTimeoutGet} the raw input handles together
     * with the requested timeout: enforcing that budget is the timeout function's responsibility.</p>
     *
     * <p>The returned future's get methods propagate InterruptedException, ExecutionException and
     * CancellationException directly. Other exceptions from the zip function are wrapped in
     * ExecutionException. The timed get method also propagates TimeoutException directly.</p>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <R> the result type of the composed future.
     * @param cf1 the first future to compose; may be {@code null} (passed to both zip functions unchanged;
     *            see {@code @throws NullPointerException}).
     * @param cf2 the second future to compose; may be {@code null} (passed to both zip functions unchanged;
     *            see {@code @throws NullPointerException}).
     * @param zipFunctionForGet the function that combines the futures' results for regular get() operations.
     *                         Receives both Future objects.
     * @param zipFunctionTimeoutGet the function for get(timeout, unit) operations. Receives a Tuple4 containing:
     *                              (_1: future1, _2: future2, _3: timeout value, _4: TimeUnit)
     *
     * @return a ContinuableFuture with custom logic for both regular and timeout operations; its
     *         {@code get(timeout, unit)} rejects a {@code null} unit with {@link NullPointerException} before running
     *         the timeout function.
     * @throws IllegalArgumentException if any of {@code zipFunctionForGet}, {@code zipFunctionTimeoutGet} is
     *         {@code null}.
     * @throws NullPointerException from {@code isDone()}/{@code cancel()} of the returned future when a handle is
     *         {@code null} ({@code isCancelled()} reports only the composite's own cancellation and never dereferences a
     *         handle); a {@code null} handle is otherwise passed to the zip function unchanged, by the timed and the
     *         untimed get alike.
     * @see #compose(Future, Future, Throwables.BiFunction)
     * @see Tuple4
     * @see TimeUnit
     */
    public static <T1, T2, R> ContinuableFuture<R> compose(final Future<T1> cf1, final Future<T2> cf2,
            final Throwables.BiFunction<? super Future<T1>, ? super Future<T2>, ? extends R, ? extends Exception> zipFunctionForGet,
            final Throwables.Function<? super Tuple4<Future<T1>, Future<T2>, Long, TimeUnit>, ? extends R, ? extends Exception> zipFunctionTimeoutGet)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunctionForGet, cs.zipFunctionForGet);
        N.checkArgNotNull(zipFunctionTimeoutGet, cs.zipFunctionTimeoutGet);

        final List<Future<?>> cfs = Arrays.asList(cf1, cf2);

        return composeSnapshot(cfs, c -> zipFunctionForGet.apply((Future<T1>) c.get(0), (Future<T2>) c.get(1)),
                t -> zipFunctionTimeoutGet.apply(Tuple.of((Future<T1>) t._1.get(0), (Future<T2>) t._1.get(1), t._2, t._3)));
    }

    /**
     * Composes three futures into a new ContinuableFuture by applying a tri-function to the Future objects.
     * This method extends the composition pattern to three futures, allowing complex three-way combinations.
     * The function receives all three Future objects and can orchestrate their completion as needed, enabling
     * sophisticated coordination strategies for multiple asynchronous operations.
     *
     * <p>This overload uses the same function for both regular get() and timeout-based get() operations,
     * providing a unified composition strategy regardless of whether a timeout is specified.</p>
     *
     * <p><b>Key Characteristics:</b></p>
     * <ul>
     *   <li><b>Three-Way Composition:</b> Combines three independent asynchronous operations efficiently</li>
     *   <li><b>Flexible Coordination:</b> Full control over retrieval order and error handling strategy</li>
     *   <li><b>Lazy Evaluation:</b> Function executes only when result is requested</li>
     *   <li><b>Unified Behavior:</b> Same composition logic for timed and untimed operations</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic three-way string combination
     * Future<String> nameFuture = CompletableFuture.completedFuture("John");
     * Future<Integer> ageFuture = CompletableFuture.completedFuture(30);
     * Future<String> cityFuture = CompletableFuture.completedFuture("New York");
     *
     * ContinuableFuture<String> profile = Futures.compose(nameFuture, ageFuture, cityFuture,
     *     (f1, f2, f3) -> String.format(java.util.Locale.ROOT, "%s, %d years old, from %s",
     *         f1.get(), f2.get(), f3.get()));
     *
     * System.out.println(profile.get());   // prints "John, 30 years old, from New York"
     *
     * // Complex data aggregation from multiple sources
     * Future<UserData> userData = fetchUserData(userId);
     * Future<Preferences> preferences = fetchPreferences(userId);
     * Future<ActivityLog> activityLog = fetchActivityLog(userId);
     *
     * ContinuableFuture<Dashboard> dashboard = Futures.compose(
     *     userData, preferences, activityLog,
     *     (user, prefs, activity) -> {
     *         UserData u = user.get();
     *         Preferences p = prefs.get();
     *         ActivityLog a = activity.get();
     *         return new Dashboard(u, p, a);
     *     });
     *
     * // Conditional logic based on first future's result
     * Future<Boolean> featureEnabled = checkFeatureFlag("newFeature");
     * Future<NewData> newFeatureData = fetchNewFeatureData();
     * Future<LegacyData> legacyData = fetchLegacyData();
     *
     * ContinuableFuture<Response> response = Futures.compose(
     *     featureEnabled, newFeatureData, legacyData,
     *     (flag, newData, legacy) -> {
     *         if (flag.get()) {
     *             return Response.fromNew(newData.get());
     *         } else {
     *             return Response.fromLegacy(legacy.get());
     *         }
     *     });
     * }</pre>
     *
     * <p>Each get runs the zip function on the calling thread and recomputes the result.
     * For {@code get(timeout, unit)}, the zip receives views that share a single deadline.
     * Each non-null input position gets its own view with identity-based equality, even when
     * several positions refer to the same future. A later timed get creates fresh
     * views. Each null input is passed through unchanged.</p>
     *
     * <p>The zip decides which inputs to read. Reading a still-pending input after the budget
     * expires throws {@link TimeoutException}, even from a view's no-argument {@code get()}.
     * Since {@link Future#get()} does not declare that exception, the zip can handle it by
     * using the view's timed get or by catching {@code Exception}. Otherwise the composed
     * future propagates the timeout directly. Unread inputs never delay the zip. The deadline
     * limits waits on the inputs and does not interrupt the zip's own work. Use the overload
     * with a separate timeout function to select a different strategy for timed calls.</p>
     *
     * <p>The returned future's get methods propagate InterruptedException, ExecutionException and
     * CancellationException directly. Other exceptions from the zip function are wrapped in
     * ExecutionException. The timed get method also propagates TimeoutException directly.</p>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param <R> the result type of the composed future.
     * @param cf1 the first future to compose; may be {@code null} (passed to {@code zipFunctionForGet} unchanged;
     *            see {@code @throws NullPointerException}).
     * @param cf2 the second future to compose; may be {@code null} (passed to {@code zipFunctionForGet} unchanged;
     *            see {@code @throws NullPointerException}).
     * @param cf3 the third future to compose; may be {@code null} (passed to {@code zipFunctionForGet} unchanged;
     *            see {@code @throws NullPointerException}).
     * @param zipFunctionForGet the function that combines the futures' results. Receives all three Future objects
     *                         and returns the composed result.
     * @return a lazy {@code ContinuableFuture} whose {@code get()} invokes the supplied zip function;
     *         the function decides whether and how to wait for the inputs, while {@code isDone()} is
     *         {@code true} once all three input futures are done or this composite was successfully cancelled.
     * @throws IllegalArgumentException if {@code zipFunctionForGet} is {@code null}.
     * @throws NullPointerException from {@code isDone()}/{@code cancel()} of the returned future when a handle is
     *         {@code null} ({@code isCancelled()} reports only the composite's own cancellation and never dereferences a
     *         handle); a {@code null} handle is otherwise passed to the zip function unchanged, by the timed and the
     *         untimed get alike.
     * @see #compose(Future, Future, Future, Throwables.TriFunction, Throwables.Function)
     * @see #combine(Future, Future, Future, Throwables.TriFunction)
     */
    public static <T1, T2, T3, R> ContinuableFuture<R> compose(final Future<T1> cf1, final Future<T2> cf2, final Future<T3> cf3,
            final Throwables.TriFunction<? super Future<T1>, ? super Future<T2>, ? super Future<T3>, ? extends R, ? extends Exception> zipFunctionForGet)
            throws IllegalArgumentException {
        // Timed get: same zip over deadline-bounded views (see the two-future overload); zipFunctionForGet is
        // validated by the two-function overload.
        return compose(cf1, cf2, cf3, zipFunctionForGet, t -> {
            final Deadline deadline = new Deadline(t._4, t._5);
            return zipFunctionForGet.apply(DeadlineBoundedFuture.over(t._1, deadline), DeadlineBoundedFuture.over(t._2, deadline),
                    DeadlineBoundedFuture.over(t._3, deadline));
        });
    }

    /**
     * Composes three futures with separate functions for regular and timeout-based operations.
     * Similar to the two-future version, this provides different logic paths for time-constrained scenarios.
     * The timeout function receives a Tuple5 containing all three futures plus timeout information, enabling
     * sophisticated time-aware coordination strategies for three-way compositions.
     *
     * <p>This is particularly useful for complex operations where you might want to skip expensive
     * computations or use cached/default values when operating under time constraints. The method enables
     * patterns like partial data aggregation, priority-based retrieval, or graceful degradation when
     * coordinating three asynchronous operations under time pressure.</p>
     *
     * <p><b>Key Characteristics:</b></p>
     * <ul>
     *   <li><b>Dual Execution Paths:</b> Separate strategies for unlimited and time-limited scenarios</li>
     *   <li><b>Priority Handling:</b> Can prioritize which futures to retrieve first under time pressure</li>
     *   <li><b>Partial Results:</b> Supports returning results from subset of futures when time constrained</li>
     *   <li><b>Timeout Distribution:</b> Function receives timeout parameters for dynamic time allocation</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic timeout with cache fallback
     * Future<List<String>> dbQuery = queryDatabase();
     * Future<Map<String, Object>> cache = checkCache();
     * Future<String> config = loadConfig();
     *
     * ContinuableFuture<Outcome> composed = Futures.compose(dbQuery, cache, config,
     *     (f1, f2, f3) -> processAllData(f1.get(), f2.get(), f3.get()),
     *     tuple -> {
     *         // Under time pressure, just use cache
     *         try {
     *             return processCacheOnly(tuple._2.get(tuple._4, tuple._5));
     *         } catch (TimeoutException e) {
     *             return Outcome.DEFAULT;
     *         }
     *     });
     *
     * // Priority-based retrieval with time allocation
     * Future<CriticalData> critical = fetchCriticalData();
     * Future<ImportantData> important = fetchImportantData();
     * Future<OptionalData> optional = fetchOptionalData();
     *
     * ContinuableFuture<AggregatedData> result = Futures.compose(
     *     critical, important, optional,
     *     // Full aggregation when time unlimited
     *     (c, i, o) -> new AggregatedData(c.get(), i.get(), o.get()),
     *     // Priority-based retrieval under timeout
     *     tuple -> {
     *         long timePerFuture = tuple._4 / 5;
     *         TimeUnit unit = tuple._5;
     *
     *         try {
     *             // Critical data first (40% of time)
     *             CriticalData c = tuple._1.get(timePerFuture * 2, unit);
     *
     *             // Important data second (40% of time)
     *             ImportantData i = tuple._2.get(timePerFuture * 2, unit);
     *
     *             // Use optional data only if it is already complete
     *             OptionalData o = tuple._3.isDone() ?
     *                 tuple._3.get() : OptionalData.EMPTY;
     *
     *             return new AggregatedData(c, i, o);
     *         } catch (TimeoutException e) {
     *             // Return partial results
     *             return AggregatedData.partial(e.getMessage());
     *         }
     *     });
     *
     * // Conditional logic with multiple data sources
     * Future<Boolean> shouldUseNewAPI = checkAPIVersion();
     * Future<NewAPIData> newAPI = callNewAPI();
     * Future<OldAPIData> oldAPI = callOldAPI();
     *
     * ContinuableFuture<APIResponse> response = Futures.compose(
     *     shouldUseNewAPI, newAPI, oldAPI,
     *     (flag, newData, oldData) ->
     *         flag.get() ? APIResponse.from(newData.get()) :
     *                     APIResponse.from(oldData.get()),
     *     tuple -> {
     *         // Quick check with timeout
     *         boolean useNew = tuple._1.get(tuple._4 / 4, tuple._5);
     *         if (useNew) {
     *             return APIResponse.from(tuple._2.get(tuple._4 - tuple._4 / 4, tuple._5));
     *         } else {
     *             return APIResponse.from(tuple._3.get(tuple._4 - tuple._4 / 4, tuple._5));
     *         }
     *     });
     * }</pre>
     *
     * <p>Each call to a get method runs the corresponding zip function on the calling thread; its result is
     * not cached. {@code get(timeout, unit)} hands {@code zipFunctionTimeoutGet} the raw input handles together
     * with the requested timeout: enforcing that budget is the timeout function's responsibility.</p>
     *
     * <p>The returned future's get methods propagate InterruptedException, ExecutionException and
     * CancellationException directly. Other exceptions from the zip function are wrapped in
     * ExecutionException. The timed get method also propagates TimeoutException directly.</p>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param <R> the result type of the composed future.
     * @param cf1 the first future to compose; may be {@code null} (passed to both zip functions unchanged;
     *            see {@code @throws NullPointerException}).
     * @param cf2 the second future to compose; may be {@code null} (passed to both zip functions unchanged;
     *            see {@code @throws NullPointerException}).
     * @param cf3 the third future to compose; may be {@code null} (passed to both zip functions unchanged;
     *            see {@code @throws NullPointerException}).
     * @param zipFunctionForGet the function that combines the futures' results for regular get() operations.
     *                         Receives all three Future objects.
     * @param zipFunctionTimeoutGet the function for get(timeout, unit) operations. Receives a Tuple5 containing:
     *                              (_1: future1, _2: future2, _3: future3, _4: timeout value, _5: TimeUnit)
     *
     * @return a ContinuableFuture with custom logic for both regular and timeout operations; its
     *         {@code get(timeout, unit)} rejects a {@code null} unit with {@link NullPointerException} before running
     *         the timeout function.
     * @throws IllegalArgumentException if any of {@code zipFunctionForGet}, {@code zipFunctionTimeoutGet} is
     *         {@code null}.
     * @throws NullPointerException from {@code isDone()}/{@code cancel()} of the returned future when a handle is
     *         {@code null} ({@code isCancelled()} reports only the composite's own cancellation and never dereferences a
     *         handle); a {@code null} handle is otherwise passed to the zip function unchanged, by the timed and the
     *         untimed get alike.
     * @see #compose(Future, Future, Future, Throwables.TriFunction)
     * @see Tuple5
     * @see TimeUnit
     */
    public static <T1, T2, T3, R> ContinuableFuture<R> compose(final Future<T1> cf1, final Future<T2> cf2, final Future<T3> cf3,
            final Throwables.TriFunction<? super Future<T1>, ? super Future<T2>, ? super Future<T3>, ? extends R, ? extends Exception> zipFunctionForGet,
            final Throwables.Function<? super Tuple5<Future<T1>, Future<T2>, Future<T3>, Long, TimeUnit>, ? extends R, ? extends Exception> zipFunctionTimeoutGet)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunctionForGet, cs.zipFunctionForGet);
        N.checkArgNotNull(zipFunctionTimeoutGet, cs.zipFunctionTimeoutGet);

        final List<Future<?>> cfs = Arrays.asList(cf1, cf2, cf3);

        return composeSnapshot(cfs, c -> zipFunctionForGet.apply((Future<T1>) c.get(0), (Future<T2>) c.get(1), (Future<T3>) c.get(2)),
                t -> zipFunctionTimeoutGet.apply(Tuple.of((Future<T1>) t._1.get(0), (Future<T2>) t._1.get(1), (Future<T3>) t._1.get(2), t._2, t._3)));
    }

    /**
     * Composes a nonempty collection of futures into a {@code ContinuableFuture}.
     * Each call to {@code get()} or {@code get(timeout, unit)} runs the given function on
     * the calling thread. It chooses which inputs to read and how to combine their results.
     *
     * <p>Membership is captured in an immutable list in encounter order. Both callbacks and lifecycle
     * methods use that snapshot, including duplicate and null handles. A {@code null} handle reaches the
     * function unchanged. {@code isDone()} throws {@link NullPointerException} if it reaches such a handle.
     * {@code cancel(boolean)} records a {@link NullPointerException} for each null handle and still attempts
     * to cancel every other entry. The first cancellation failure is thrown with later failures suppressed.
     * Every occurrence receives a cancellation request. When several handles share one task as described in
     * the class documentation, only the first answer counts toward the result. Later changes to the source
     * collection have no effect. Callbacks needing mutable working storage must copy the list.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic sum aggregation
     * List<Future<Integer>> numbers = Arrays.asList(
     *     CompletableFuture.completedFuture(1),
     *     CompletableFuture.completedFuture(2),
     *     CompletableFuture.completedFuture(3)
     * );
     *
     * ContinuableFuture<Integer> totalFuture = Futures.compose(numbers, list -> {
     *     int total = 0;
     *     for (Future<? extends Integer> f : list) {
     *         total += f.get();
     *     }
     *     return total;
     * });
     *
     * System.out.println(totalFuture.get());   // prints 6
     *
     * // Complex data aggregation with error handling
     * List<Future<DataPoint>> dataFutures = sensors.stream()
     *     .map(sensor -> fetchDataAsync(sensor))
     *     .collect(Collectors.toList());
     *
     * ContinuableFuture<AggregatedReport> report = Futures.compose(dataFutures,
     *     futures -> {
     *         List<DataPoint> successfulData = new ArrayList<>();
     *         List<Exception> errors = new ArrayList<>();
     *
     *         for (Future<? extends DataPoint> f : futures) {
     *             try {
     *                 successfulData.add(f.get());
     *             } catch (InterruptedException e) {
     *                 throw e;
     *             } catch (Exception e) {
     *                 errors.add(e);
     *             }
     *         }
     *
     *         return new AggregatedReport(successfulData, errors);
     *     });
     *
     * // Set-based uniqueness preservation
     * Set<Future<String>> uniqueQueries = new HashSet<>(queryFutures);
     *
     * ContinuableFuture<Set<String>> uniqueResults = Futures.compose(uniqueQueries,
     *     futureSet -> {
     *         Set<String> results = new HashSet<>();
     *         for (Future<? extends String> f : futureSet) {
     *             results.add(f.get());
     *         }
     *         return results;
     *     });
     *
     * // Statistical analysis
     * List<Future<Double>> measurements = performMeasurements();
     *
     * ContinuableFuture<Statistics> stats = Futures.compose(measurements,
     *     futures -> {
     *         List<Double> values = new ArrayList<>();
     *         for (Future<? extends Double> f : futures) {
     *             values.add(f.get());
     *         }
     *
     *         double sum = values.stream().mapToDouble(Double::doubleValue).sum();
     *         double avg = sum / values.size();
     *         double max = values.stream().mapToDouble(Double::doubleValue).max().orElse(0);
     *         double min = values.stream().mapToDouble(Double::doubleValue).min().orElse(0);
     *
     *         return new Statistics(avg, max, min, values.size());
     *     });
     * }</pre>
     *
     * <p>Each get runs the zip function on the calling thread and recomputes the result.
     * For {@code get(timeout, unit)}, the zip receives views that share a single deadline.
     * Each non-null input position gets its own view with identity-based equality, even when
     * several positions refer to the same future. Reading the same list index again returns
     * the same view during that call. A later timed get creates fresh views.
     * Each null input is passed through unchanged.</p>
     *
     * <p>The zip decides which inputs to read. Reading a still-pending input after the budget
     * expires throws {@link TimeoutException}, even from a view's no-argument {@code get()}.
     * Since {@link Future#get()} does not declare that exception, the zip can handle it by
     * using the view's timed get or by catching {@code Exception}. Otherwise the composed
     * future propagates the timeout directly. Unread inputs never delay the zip. The deadline
     * limits waits on the inputs and does not interrupt the zip's own work. Use the overload
     * with a separate timeout function to select a different strategy for timed calls.</p>
     *
     * <p>The returned future's get methods propagate InterruptedException, ExecutionException and
     * CancellationException directly. Other exceptions from the zip function are wrapped in
     * ExecutionException. The timed get method also propagates TimeoutException directly.</p>
     *
     * @param <T> the result type of the input futures.
     * @param <R> the result type of the composed future.
     * @param futures the collection of input futures, must not be {@code null} or empty.
     * @param zipFunctionForGet the function that combines the futures' results. Receives an immutable list snapshot
     *                         of Future objects in encounter order and returns the composed result.
     * @return a lazy {@code ContinuableFuture} whose {@code get()} invokes the supplied zip function;
     *         the function decides whether and how to wait for the inputs, while {@code isDone()} is
     *         {@code true} once all input futures are done or this composite was successfully cancelled.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty, or {@code zipFunctionForGet} is {@code null}.
     * @throws NullPointerException from {@code isDone()}/{@code cancel()} of the returned future when a handle is
     *         {@code null} ({@code isCancelled()} reports only the composite's own cancellation and never dereferences a
     *         handle); a {@code null} handle is otherwise passed to the zip function unchanged, by the timed and the
     *         untimed get alike.
     * @see #compose(Collection, Throwables.Function, Throwables.Function)
     * @see #combine(Collection, Throwables.Function)
     */
    public static <T, R> ContinuableFuture<R> compose(final Collection<? extends Future<? extends T>> futures,
            final Throwables.Function<? super List<Future<? extends T>>, ? extends R, ? extends Exception> zipFunctionForGet) throws IllegalArgumentException {
        // Timed get: same zip over deadline-bounded views (see the two-future overload); zipFunctionForGet is
        // validated by the two-function overload.
        return compose(futures, zipFunctionForGet, t -> {
            final Deadline deadline = new Deadline(t._2, t._3);

            if (N.isCopiesList(t._1) && t._1.size() > BoundedCopies.PAGE_SIZE) {
                final Future<? extends T> input = t._1.getFirst();
                return zipFunctionForGet.apply(input == null ? t._1 : Collections.unmodifiableList(new BoundedCopies<>(input, t._1.size(), deadline)));
            }

            final List<Future<? extends T>> bounded = new ArrayList<>(t._1.size());

            for (final Future<? extends T> future : t._1) {
                bounded.add(DeadlineBoundedFuture.over(future, deadline));
            }

            return zipFunctionForGet.apply(Collections.unmodifiableList(bounded));
        });
    }

    /**
     * Composes a nonempty collection of futures with separate functions for {@code get()}
     * and {@code get(timeout, unit)}. Both functions receive the same unmodifiable,
     * encounter-order list of input futures, including duplicate and {@code null} handles.
     * The timed function also receives the requested timeout and unit. It can use these
     * to share a time budget across inputs or return a partial result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Basic partial aggregation under timeout
     * Set<Future<DataPoint>> dataFutures = collectDataPointFutures();
     *
     * ContinuableFuture<Summary> summary = Futures.compose(dataFutures,
     *     futures -> {
     *         // Full aggregation when we have time
     *         List<DataPoint> allData = new ArrayList<>();
     *         for (Future<? extends DataPoint> f : futures) {
     *             allData.add(f.get());
     *         }
     *         return computeFullSummary(allData);
     *     },
     *     tuple -> {
     *         // Quick summary using only completed futures
     *         List<DataPoint> available = new ArrayList<>();
     *         for (Future<? extends DataPoint> f : tuple._1) {
     *             if (f.isDone()) {
     *                 try {
     *                     available.add(f.get());
     *                 } catch (ExecutionException | CancellationException e) {
     *                     // Skip failed or cancelled futures
     *                 }
     *             }
     *         }
     *         return computeQuickSummary(available);
     *     });
     *
     * // Time-budgeted distributed query aggregation
     * List<Future<QueryResult>> distributedQueries = servers.stream()
     *     .map(server -> queryServer(server, query))
     *     .collect(Collectors.toList());
     *
     * ContinuableFuture<AggregatedResult> result = Futures.compose(
     *     distributedQueries,
     *     // Full wait for all servers
     *     futures -> {
     *         List<QueryResult> results = new ArrayList<>();
     *         for (Future<? extends QueryResult> f : futures) {
     *             results.add(f.get());
     *         }
     *         return AggregatedResult.complete(results);
     *     },
     *     // Time-budgeted collection
     *     tuple -> {
     *         List<Future<? extends QueryResult>> futures = tuple._1;
     *         long timePerQuery = tuple._3.toNanos(tuple._2) / futures.size();
     *         List<QueryResult> collected = new ArrayList<>();
     *
     *         for (Future<? extends QueryResult> f : futures) {
     *             try {
     *                 collected.add(f.get(timePerQuery, TimeUnit.NANOSECONDS));
     *             } catch (TimeoutException e) {
     *                 // Skip slow servers
     *             }
     *         }
     *
     *         return AggregatedResult.partial(collected);
     *     });
     *
     * // Priority-based processing with fallback
     * List<Future<CacheEntry>> cacheChecks = checkMultipleCaches(key);
     *
     * ContinuableFuture<CacheEntry> entry = Futures.compose(
     *     cacheChecks,
     *     futures -> {
     *         // Try all caches, return first successful
     *         for (Future<? extends CacheEntry> f : futures) {
     *             CacheEntry e = f.get();
     *             if (e != null) return e;
     *         }
     *         return CacheEntry.MISS;
     *     },
     *     tuple -> {
     *         // Under timeout, check caches sequentially with time limit
     *         long budget = Math.max(0, tuple._3.toNanos(tuple._2));
     *         long startTime = System.nanoTime();
     *
     *         for (Future<? extends CacheEntry> f : tuple._1) {
     *             long elapsed = System.nanoTime() - startTime;
     *             long timeLeft = budget - elapsed;
     *
     *             if (timeLeft <= 0) break;
     *
     *             try {
     *                 CacheEntry e = f.get(timeLeft, TimeUnit.NANOSECONDS);
     *                 if (e != null) return e;
     *             } catch (TimeoutException e) {
     *                 continue;
     *             }
     *         }
     *
     *         return CacheEntry.MISS;
     *     });
     * }</pre>
     *
     * <p>Each call to a get method runs the corresponding zip function on the calling thread; its result is
     * not cached. {@code get(timeout, unit)} hands {@code zipFunctionTimeoutGet} the raw input handles together
     * with the requested timeout: enforcing that budget is the timeout function's responsibility.</p>
     *
     * <p>The returned future's get methods propagate InterruptedException, ExecutionException and
     * CancellationException directly. Other exceptions from the zip function are wrapped in
     * ExecutionException. The timed get method also propagates TimeoutException directly.</p>
     *
     * @param <T> the result type of the input futures.
     * @param <R> the result type of the composed future.
     * @param futures the collection of input futures, must not be {@code null} or empty.
     * @param zipFunctionForGet the function that combines the futures' results for regular get() operations.
     *                         Receives an immutable list snapshot of Future objects.
     * @param zipFunctionTimeoutGet the function for get(timeout, unit) operations. Receives a Tuple3 containing:
     *                              (_1: futures collection, _2: timeout value, _3: TimeUnit).
     * @return a ContinuableFuture with custom logic for both regular and timeout operations; its
     *         {@code get(timeout, unit)} rejects a {@code null} unit with {@link NullPointerException} before running
     *         the timeout function.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty, or if any of
     *         {@code zipFunctionForGet}, {@code zipFunctionTimeoutGet} is {@code null}.
     * @throws NullPointerException from {@code isDone()}/{@code cancel()} of the returned future when a handle is
     *         {@code null} ({@code isCancelled()} reports only the composite's own cancellation and never dereferences a
     *         handle); a {@code null} handle is otherwise passed to the zip function unchanged, by the timed and the
     *         untimed get alike.
     * @see #compose(Collection, Throwables.Function)
     * @see Tuple3
     * @see TimeUnit
     */
    public static <T, R> ContinuableFuture<R> compose(final Collection<? extends Future<? extends T>> futures,
            final Throwables.Function<? super List<Future<? extends T>>, ? extends R, ? extends Exception> zipFunctionForGet,
            final Throwables.Function<? super Tuple3<List<Future<? extends T>>, Long, TimeUnit>, ? extends R, ? extends Exception> zipFunctionTimeoutGet)
            throws IllegalArgumentException {
        N.checkArgNotEmpty(futures, cs.futures);
        N.checkArgNotNull(zipFunctionForGet, cs.zipFunctionForGet);
        N.checkArgNotNull(zipFunctionTimeoutGet, cs.zipFunctionTimeoutGet); //NOSONAR

        // Viewed with a concrete Exception type so the getters below can name the checked exceptions they pass
        // through; with the captured `? extends Exception` javac rejects those catch clauses as unreachable.
        final Throwables.Function<? super List<Future<? extends T>>, ? extends R, Exception> zipFunctionForGetToUse = (Throwables.Function<? super List<Future<? extends T>>, ? extends R, Exception>) zipFunctionForGet;

        final Throwables.Function<? super Tuple3<List<Future<? extends T>>, Long, TimeUnit>, ? extends R, Exception> zipFunctionTimeoutGetToUse = (Throwables.Function<? super Tuple3<List<Future<? extends T>>, Long, TimeUnit>, ? extends R, Exception>) zipFunctionTimeoutGet;
        // Keep encounter order and duplicate/null handles while preventing either caller or callback mutations from
        // changing the computation's membership. Unlike allOf/anyOf, compose hands the handles to the zip function
        // itself, so a null handle stays the zip's business (test-locked contract; a null is only a problem for
        // isDone()/cancel(), which have to dereference every handle).
        return composeSnapshot(snapshot(futures, false), zipFunctionForGetToUse, zipFunctionTimeoutGetToUse);
    }

    // Fixed arities already own a private list and only pass its elements to user code.
    private static <T, R> ContinuableFuture<R> composeSnapshot(final List<Future<? extends T>> futureList,
            final Throwables.Function<? super List<Future<? extends T>>, ? extends R, Exception> zipFunctionForGetToUse,
            final Throwables.Function<? super Tuple3<List<Future<? extends T>>, Long, TimeUnit>, ? extends R, Exception> zipFunctionTimeoutGetToUse) {
        return ContinuableFuture.wrap(new Future<>() {
            private volatile boolean cancelled;

            /**
             * {@inheritDoc}
             * @throws RuntimeException if cancellation of an input future throws a runtime exception; subsequent cancellation failures are suppressed on the first.
             */
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) throws RuntimeException {
                // Keep the snapshot's repeated cancel calls without letting a second false answer
                // for the same task leave this composite runnable after successful cancellation.
                final boolean res = cancelAll(futureList, mayInterruptIfRunning, false);

                if (res) {
                    cancelled = true;
                }

                return res;
            }

            @Override
            public boolean isCancelled() {
                // A compose function may ignore cancelled inputs and still return successfully, so
                // cancellation is a property of this composite's successful cancel(...) call.
                return cancelled;
            }

            @Override
            public boolean isDone() {
                if (cancelled) {
                    return true;
                }

                for (final Future<?> future : N.setElements(futureList)) {
                    if (!future.isDone()) {
                        return false;
                    }
                }

                return true;
            }

            /**
             * {@inheritDoc}
             * @throws CancellationException if this composed future has been cancelled or the result-combining callback reports cancellation.
             * @throws InterruptedException if the wait or result-combining callback is interrupted.
             * @throws ExecutionException if an input computation or result-combining callback fails.
             */
            @Override
            public R get() throws CancellationException, InterruptedException, ExecutionException {
                if (cancelled) {
                    throw new CancellationException();
                }

                try {
                    return zipFunctionForGetToUse.apply(futureList);
                } catch (final InterruptedException | ExecutionException | CancellationException e) {
                    // Pass-through: cancellation is signalled unchecked, never via ExecutionException.
                    throw e;
                } catch (final Throwable e) {
                    // The zip function IS this future's computation, so a failure inside it has to reach the caller
                    // as ExecutionException - an Error included, exactly as FutureTask reports one (a raw Error here
                    // would make this composite the only Future whose get() lets it escape).
                    throw new ExecutionException("Result combination failed", e);
                }
            }

            /**
             * {@inheritDoc}
             * @throws NullPointerException if {@code unit} is {@code null}.
             * @throws CancellationException if this composed future has been cancelled or the result-combining callback reports cancellation.
             * @throws InterruptedException if the wait or result-combining callback is interrupted.
             * @throws TimeoutException if the requested wait expires before a result can be obtained.
             * @throws ExecutionException if an input computation or result-combining callback fails.
             */
            @Override
            public R get(final long timeout, final TimeUnit unit)
                    throws NullPointerException, CancellationException, InterruptedException, TimeoutException, ExecutionException {
                N.requireNonNull(unit, cs.unit);

                if (cancelled) {
                    throw new CancellationException();
                }

                final Tuple3<List<Future<? extends T>>, Long, TimeUnit> t = Tuple.of(futureList, timeout, unit);

                try {
                    return zipFunctionTimeoutGetToUse.apply(t);
                } catch (final InterruptedException | ExecutionException | TimeoutException | CancellationException e) {
                    throw e;
                } catch (final Throwable e) {
                    // See get(): a zip-function failure is a computation failure of this future.
                    throw new ExecutionException("Result combination failed", e);
                }
            }
        });
    }

    /**
     * Captures a stable list of input futures in encounter order and checks that the snapshot is not empty (a
     * collection whose {@code size()} disagrees with its iterator must not turn into an empty aggregate - every
     * aggregate counts and registers the same snapshot). With {@code rejectNulls}, a {@code null} handle is an
     * argument error here, before any input is observed, rather than a {@code NullPointerException} thrown later
     * from whichever lifecycle method happens to reach it first ({@code allOf}, {@code anyOf}, {@code iterate});
     * {@code compose} keeps null handles for its zip function.
     *
     * @param <T> the result type of the futures
     * @param futures the inputs; must not be {@code null}
     * @param rejectNulls whether a {@code null} element is rejected
     * @return a non-empty snapshot in encounter order, unmodifiable when exposed to a compose callback
     * @throws IllegalArgumentException if the snapshot is empty
     * @throws NullPointerException if {@code rejectNulls} and any element is {@code null}
     */
    @SuppressWarnings("unchecked")
    private static <T> List<Future<? extends T>> snapshot(final Collection<? extends Future<? extends T>> futures, final boolean rejectNulls)
            throws IllegalArgumentException, NullPointerException {
        final List<? extends Future<? extends T>> list = InternalUtil.copiesList(futures);
        if (list != null) {
            final Future<? extends T> handle = list.getFirst();
            return Collections.nCopies(list.size(), rejectNulls ? N.requireNonNull(handle, cs.future) : handle);
        }

        // Full List.of lists are already snapshots. isIndexReadable has already excluded immutable sublists
        // (they can retain unrelated parent data); the ArrayList test only skips the class check for the
        // common case and never changes the result. Keep a fresh list for the compose callback.
        if (rejectNulls && InternalUtil.isIndexReadable(futures)) {
            final List<Future<? extends T>> handles = (List<Future<? extends T>>) futures;
            if (handles.getClass() != ArrayList.class && InternalUtil.isJdkImmutableList(handles)) {
                for (int i = 0, count = handles.size(); i < count; i++) {
                    N.requireNonNull(handles.get(i), cs.future);
                }
                return handles;
            }

            if (handles.size() == 1) {
                return List.of(N.requireNonNull(handles.getFirst(), cs.future));
            } else if (handles.size() == 2) {
                return List.of(N.requireNonNull(handles.get(0), cs.future), N.requireNonNull(handles.get(1), cs.future));
            }
        }

        final List<Future<? extends T>> futureList = new ArrayList<>(futures);

        if (rejectNulls) {
            for (final Future<? extends T> future : futureList) {
                N.requireNonNull(future, cs.future);
            }
        }

        N.checkArgNotEmpty(futureList, cs.futures);

        return rejectNulls ? futureList : Collections.unmodifiableList(futureList);
    }

    private static <T> List<Future<? extends T>> observationTargets(final List<Future<? extends T>> inputs) {
        return N.isCopiesList(inputs) && ContinuableFuture.readsStoredOutcome(inputs.getFirst()) ? List.of(inputs.getFirst()) : inputs;
    }

    static long remainingNanos(final long startNanos, final long budgetNanos) {
        if (budgetNanos <= 0L) {
            return 0L;
        }
        final long elapsed = System.nanoTime() - startNanos;
        return elapsed <= 0L ? budgetNanos : (elapsed >= budgetNanos ? 0L : budgetNanos - elapsed);
    }

    /**
     * The budget of one timed {@code get(timeout, unit)} call, shared by the {@link DeadlineBoundedFuture} views
     * handed to a single-zip {@code compose} function.
     */
    private static final class Deadline {
        private final long startNanos = System.nanoTime();
        private final long budgetNanos;

        Deadline(final long timeout, final TimeUnit unit) {
            // unit was validated by the composite's timed get.
            budgetNanos = timeout <= 0 ? 0 : unit.toNanos(timeout);
        }

        /**
         * @return the nanoseconds left in the budget, never negative
         */
        long remainingNanos() {
            return Futures.remainingNanos(startNanos, budgetNanos);
        }
    }

    // The zip can compare handles by identity and read them concurrently. Repeated positions therefore
    // need distinct, stable views. Allocate them on demand in small pages so reading only the last of
    // Integer.MAX_VALUE copies doesn't allocate an array for every preceding position.
    private static final class BoundedCopies<T> extends AbstractList<Future<? extends T>> implements RandomAccess {
        static final int PAGE_SIZE = 32;

        private final Future<? extends T> input;
        private final int size;
        private final Deadline deadline;
        private HashMap<Integer, Page> pages;
        // All pages are immutable once published. Sequential reads need only a
        // volatile read. Sparse reads create one view per page until we see reuse.
        private volatile Page recent;

        BoundedCopies(final Future<? extends T> input, final int size, final Deadline deadline) {
            this.input = input;
            this.size = size;
            this.deadline = deadline;
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Future<? extends T> get(final int index) {
            Objects.checkIndex(index, size);
            final Page page = recent;
            final Future<?> view = page != null && page.number() == index / PAGE_SIZE ? page.at(index) : null;
            return (Future<? extends T>) (view != null ? view : load(index));
        }

        private synchronized Future<?> load(final int index) {
            final int number = index / PAGE_SIZE;
            final Page previous = recent;
            Page page = previous;
            if (previous != null && previous.number() != number) {
                if (pages == null) {
                    pages = new HashMap<>();
                    pages.put(previous.number(), previous);
                }
                page = pages.get(number);
            }

            if (page == null || page.at(index) == null) {
                // On a second position in a page, keep the original view and fill the
                // remaining slots. Continue filling pages eagerly during dense reads.
                if (page != null || previous != null && previous.views() != null) {
                    final int start = number * PAGE_SIZE;
                    final Future<?>[] views = new Future<?>[Math.min(PAGE_SIZE, size - start)];
                    for (int i = 0; i < views.length; i++) {
                        views[i] = page != null && start + i == page.index() ? page.first() : DeadlineBoundedFuture.over(input, deadline);
                    }
                    page = new Page(index, null, views);
                } else {
                    page = new Page(index, DeadlineBoundedFuture.over(input, deadline), null);
                }
                if (pages != null) {
                    pages.put(number, page);
                }
            }

            recent = page;
            return page.at(index);
        }

        private record Page(int index, Future<?> first, Future<?>[] views) {
            int number() {
                return index / PAGE_SIZE;
            }

            Future<?> at(final int position) {
                return views != null ? views[position % PAGE_SIZE] : position == index ? first : null;
            }
        }
    }

    /**
     * A view of an input future whose blocking reads are bounded by the remaining budget of the timed
     * {@code get(timeout, unit)} that created it. It is what the single-zip {@code compose} overloads hand to
     * their zip function on a timed get: the zip still decides <i>which</i> inputs it reads (so a conditional or
     * short-circuiting zip keeps returning without waiting for an input it ignores), but a read of an input that
     * is still pending when the budget runs out throws {@link TimeoutException}, which the composite's timed get
     * propagates. That is what keeps {@code Future.get(long, TimeUnit)} from blocking past its timeout while the
     * zip runs, without prescribing an order in which the inputs must be read. Failures and cancellation reach the
     * zip exactly as from the original handle; {@code cancel}, {@code isDone} and {@code isCancelled} delegate.
     *
     * @param <V> the result type of the input future
     */
    private static final class DeadlineBoundedFuture<V> implements Future<V> {
        private final Future<V> delegate;
        private final Deadline deadline;

        private DeadlineBoundedFuture(final Future<V> delegate, final Deadline deadline) {
            this.delegate = delegate;
            this.deadline = deadline;
        }

        /**
         * The view over {@code input}, or {@code null} for a {@code null} handle: {@code compose} hands null handles
         * to its zip unchanged (a test-locked contract), and the timed get must show the zip exactly what the
         * untimed get shows it - not a non-null view over nothing.
         *
         * @param <V> the result type of the input future
         * @param input the input future, may be {@code null}
         * @param deadline the budget of the current timed get
         * @return the view, or {@code null} if {@code input} is {@code null}
         */
        static <V> Future<V> over(final Future<V> input, final Deadline deadline) {
            return input == null ? null : new DeadlineBoundedFuture<>(input, deadline);
        }

        @Override
        public boolean cancel(final boolean mayInterruptIfRunning) {
            return delegate.cancel(mayInterruptIfRunning);
        }

        @Override
        public boolean isCancelled() {
            return delegate.isCancelled();
        }

        @Override
        public boolean isDone() {
            return delegate.isDone();
        }

        /**
         * Waits for the input using the time left on the composite's deadline.
         *
         * @return the input's result
         * @throws InterruptedException if the calling thread is interrupted while waiting
         * @throws ExecutionException if the input failed
         * @throws CancellationException if the input was cancelled
         * @implNote If the deadline expires first, the enclosing timed operation must receive
         *           the original {@link TimeoutException} even though {@link Future#get()} cannot declare it.
         */
        @Override
        public V get() throws InterruptedException, ExecutionException {
            try {
                return ContinuableFuture.readResult(delegate, deadline.remainingNanos(), TimeUnit.NANOSECONDS);
            } catch (final TimeoutException e) {
                // Future.get() cannot declare the timeout that the timed composite must propagate.
                throw ExceptionUtil.sneakyThrow(e);
            }
        }

        /**
         * Waits until the earlier of the caller's timeout and the shared deadline.
         *
         * @param timeout the maximum wait, with nonpositive values requesting an immediate check
         * @param unit the unit of the timeout
         * @return the input's result
         * @throws InterruptedException if the calling thread is interrupted while waiting
         * @throws ExecutionException if the input failed
         * @throws CancellationException if the input was cancelled
         * @throws TimeoutException if the input is still pending when either time limit expires
         * @throws NullPointerException if {@code unit} is null
         */
        @Override
        public V get(final long timeout, final TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
            N.requireNonNull(unit, cs.unit);

            return ContinuableFuture.readResult(delegate, Math.min(Math.max(0L, unit.toNanos(timeout)), deadline.remainingNanos()), TimeUnit.NANOSECONDS);
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }

    /**
     * Combines two futures into a Tuple2 containing both results.
     * On a successful {@code get()}, both results are packaged into a tuple in input order. If an
     * earlier input fails, that failure can be reported without waiting for a later input.
     *
     * <p>This method is particularly useful when you need both results but don't want to transform
     * them immediately, or when passing multiple results to another function.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<String> name = CompletableFuture.completedFuture("Ava");
     * Future<List<Integer>> orders = CompletableFuture.completedFuture(List.of(17, 29));
     * ContinuableFuture<Tuple2<String, List<Integer>>> combined = Futures.combine(name, orders);
     *
     * Tuple2<String, List<Integer>> pair = combined.get();
     * String summary = pair._1 + " has " + pair._2.size() + " orders";   // "Ava has 2 orders"
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @return a {@code ContinuableFuture} whose successful result is a {@code Tuple2} holding both
     *         results in input order. {@code get()} may throw {@link InterruptedException} or
     *         {@link ExecutionException} before a later input completes if an earlier input fails.
     * @throws NullPointerException if any input future is {@code null}.
     * @see #combine(Future, Future, Future)
     * @see #combine(Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future, Future)
     */
    public static <T1, T2> ContinuableFuture<Tuple2<T1, T2>> combine(final Future<? extends T1> cf1, final Future<? extends T2> cf2) {
        return allOfOwned(cf1, cf2).map(t -> Tuple.of((T1) t.get(0), (T2) t.get(1)));
    }

    /**
     * Combines three futures into a Tuple3 containing all three results.
     * Similar to the two-argument version, but for three futures. Results are packaged in order
     * into a Tuple3 for convenient access to all values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<String> nameFuture = fetchName();
     * Future<Integer> ageFuture = fetchAge();
     * Future<Address> addressFuture = fetchAddress();
     *
     * ContinuableFuture<Tuple3<String, Integer, Address>> profile =
     *     Futures.combine(nameFuture, ageFuture, addressFuture);
     *
     * Tuple3<String, Integer, Address> result = profile.get();
     * System.out.printf("%s, age %d, lives at %s%n",
     *     result._1, result._2, result._3);
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @param cf3 the third future, must not be {@code null}.
     * @return a {@code ContinuableFuture} whose successful result is a {@code Tuple3} holding all
     *         three results in input order. {@code get()} may fail before a later input completes.
     * @throws NullPointerException if any input future is {@code null}.
     * @see #combine(Future, Future)
     * @see #combine(Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future, Future)
     */
    public static <T1, T2, T3> ContinuableFuture<Tuple3<T1, T2, T3>> combine(final Future<? extends T1> cf1, final Future<? extends T2> cf2,
            final Future<? extends T3> cf3) {
        return allOfOwned(cf1, cf2, cf3).map(t -> Tuple.of((T1) t.get(0), (T2) t.get(1), (T3) t.get(2)));
    }

    /**
     * Combines four futures into a Tuple4 containing all four results.
     * Extends the pattern to four futures, useful for operations that need to coordinate
     * four independent asynchronous operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<Config> configFuture = loadConfig();
     * Future<Database> dbFuture = connectDatabase();
     * Future<Cache> cacheFuture = initCache();
     * Future<Logger> loggerFuture = setupLogger();
     *
     * ContinuableFuture<Tuple4<Config, Database, Cache, Logger>> deps =
     *     Futures.combine(configFuture, dbFuture, cacheFuture, loggerFuture);
     *
     * deps.thenRunAsync(tuple -> {
     *     initializeApplication(tuple._1, tuple._2, tuple._3, tuple._4);
     * });
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param <T4> the result type of the fourth future.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @param cf3 the third future, must not be {@code null}.
     * @param cf4 the fourth future, must not be {@code null}.
     * @return a {@code ContinuableFuture} whose successful result is a {@code Tuple4} holding all
     *         four results in input order. {@code get()} may fail before a later input completes.
     * @throws NullPointerException if any input future is {@code null}.
     * @see #combine(Future, Future)
     * @see #combine(Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future, Future)
     */
    public static <T1, T2, T3, T4> ContinuableFuture<Tuple4<T1, T2, T3, T4>> combine(final Future<? extends T1> cf1, final Future<? extends T2> cf2,
            final Future<? extends T3> cf3, final Future<? extends T4> cf4) {
        return allOfOwned(cf1, cf2, cf3, cf4).map(t -> Tuple.of((T1) t.get(0), (T2) t.get(1), (T3) t.get(2), (T4) t.get(3)));
    }

    /**
     * Combines five futures into a Tuple5 containing all five results.
     * Useful for coordinating five independent operations where you need all results
     * before proceeding.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Gathering data from multiple microservices
     * Future<UserInfo> userService = callUserService(id);
     * Future<OrderHistory> orderService = callOrderService(id);
     * Future<Preferences> prefService = callPreferenceService(id);
     * Future<Recommendations> recService = callRecommendationService(id);
     * Future<ActivityLog> logService = callActivityService(id);
     *
     * ContinuableFuture<Tuple5<UserInfo, OrderHistory, Preferences,
     *                          Recommendations, ActivityLog>> allData =
     *     Futures.combine(userService, orderService, prefService,
     *                     recService, logService);
     *
     * allData.thenRunAsync(data -> renderDashboard(data));
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param <T4> the result type of the fourth future.
     * @param <T5> the result type of the fifth future.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @param cf3 the third future, must not be {@code null}.
     * @param cf4 the fourth future, must not be {@code null}.
     * @param cf5 the fifth future, must not be {@code null}.
     * @return a {@code ContinuableFuture} whose successful result is a {@code Tuple5} holding all
     *         five results in input order. {@code get()} may fail before a later input completes.
     * @throws NullPointerException if any input future is {@code null}.
     * @see #combine(Future, Future)
     * @see #combine(Future, Future, Future)
     * @see #combine(Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future, Future)
     */
    public static <T1, T2, T3, T4, T5> ContinuableFuture<Tuple5<T1, T2, T3, T4, T5>> combine(final Future<? extends T1> cf1, final Future<? extends T2> cf2,
            final Future<? extends T3> cf3, final Future<? extends T4> cf4, final Future<? extends T5> cf5) {
        return allOfOwned(cf1, cf2, cf3, cf4, cf5).map(t -> Tuple.of((T1) t.get(0), (T2) t.get(1), (T3) t.get(2), (T4) t.get(3), (T5) t.get(4)));
    }

    /**
     * Combines six futures into a Tuple6 containing all six results.
     * Supports coordination of six independent asynchronous operations, useful for complex
     * initialization or data gathering scenarios.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Initializing a complex system with multiple components
     * Future<NetworkConfig> network = setupNetwork();
     * Future<StorageSystem> storage = initStorage();
     * Future<SecurityContext> security = loadSecurity();
     * Future<MetricsCollector> metrics = startMetrics();
     * Future<EventBus> events = createEventBus();
     * Future<SchedulerService> scheduler = initScheduler();
     *
     * ContinuableFuture<Tuple6<NetworkConfig, StorageSystem, SecurityContext,
     *                          MetricsCollector, EventBus, SchedulerService>> system =
     *     Futures.combine(network, storage, security, metrics, events, scheduler);
     *
     * system.thenRunAsync(components -> startApplication(components));
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param <T4> the result type of the fourth future.
     * @param <T5> the result type of the fifth future.
     * @param <T6> the result type of the sixth future.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @param cf3 the third future, must not be {@code null}.
     * @param cf4 the fourth future, must not be {@code null}.
     * @param cf5 the fifth future, must not be {@code null}.
     * @param cf6 the sixth future, must not be {@code null}.
     * @return a {@code ContinuableFuture} whose successful result is a {@code Tuple6} holding all
     *         six results in input order. {@code get()} may fail before a later input completes.
     * @throws NullPointerException if any input future is {@code null}.
     * @see #combine(Future, Future)
     * @see #combine(Future, Future, Future)
     * @see #combine(Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future, Future)
     */
    public static <T1, T2, T3, T4, T5, T6> ContinuableFuture<Tuple6<T1, T2, T3, T4, T5, T6>> combine(final Future<? extends T1> cf1,
            final Future<? extends T2> cf2, final Future<? extends T3> cf3, final Future<? extends T4> cf4, final Future<? extends T5> cf5,
            final Future<? extends T6> cf6) {
        return allOfOwned(cf1, cf2, cf3, cf4, cf5, cf6)
                .map(t -> Tuple.of((T1) t.get(0), (T2) t.get(1), (T3) t.get(2), (T4) t.get(3), (T5) t.get(4), (T6) t.get(5)));
    }

    /**
     * Combines seven futures into a Tuple7 containing all seven results.
     * The maximum tuple size supported, useful for very complex coordination scenarios
     * where seven independent operations must complete before proceeding.
     *
     * <p>For more than seven futures, use the collection-based methods or create nested tuples.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Complex data aggregation from multiple sources
     * Future<CustomerData> customer = fetchCustomerData();
     * Future<AccountInfo> account = fetchAccountInfo();
     * Future<TransactionHistory> transactions = fetchTransactions();
     * Future<CreditScore> credit = fetchCreditScore();
     * Future<RiskProfile> risk = calculateRisk();
     * Future<ComplianceStatus> compliance = checkCompliance();
     * Future<MarketingPrefs> marketing = getMarketingPrefs();
     *
     * ContinuableFuture<Tuple7<CustomerData, AccountInfo, TransactionHistory,
     *                          CreditScore, RiskProfile, ComplianceStatus,
     *                          MarketingPrefs>> fullProfile =
     *     Futures.combine(customer, account, transactions, credit,
     *                     risk, compliance, marketing);
     *
     * fullProfile.thenRunAsync(data -> generateComprehensiveReport(data));
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param <T4> the result type of the fourth future.
     * @param <T5> the result type of the fifth future.
     * @param <T6> the result type of the sixth future.
     * @param <T7> the result type of the seventh future.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @param cf3 the third future, must not be {@code null}.
     * @param cf4 the fourth future, must not be {@code null}.
     * @param cf5 the fifth future, must not be {@code null}.
     * @param cf6 the sixth future, must not be {@code null}.
     * @param cf7 the seventh future, must not be {@code null}.
     * @return a {@code ContinuableFuture} whose successful result is a {@code Tuple7} holding all
     *         seven results in input order. {@code get()} may fail before a later input completes.
     * @throws NullPointerException if any input future is {@code null}.
     * @see #combine(Future, Future)
     * @see #combine(Future, Future, Future)
     * @see #combine(Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future)
     * @see #combine(Future, Future, Future, Future, Future, Future)
     */
    public static <T1, T2, T3, T4, T5, T6, T7> ContinuableFuture<Tuple7<T1, T2, T3, T4, T5, T6, T7>> combine(final Future<? extends T1> cf1,
            final Future<? extends T2> cf2, final Future<? extends T3> cf3, final Future<? extends T4> cf4, final Future<? extends T5> cf5,
            final Future<? extends T6> cf6, final Future<? extends T7> cf7) {
        return allOfOwned(cf1, cf2, cf3, cf4, cf5, cf6, cf7)
                .map(t -> Tuple.of((T1) t.get(0), (T2) t.get(1), (T3) t.get(2), (T4) t.get(3), (T5) t.get(4), (T6) t.get(5), (T7) t.get(6)));
    }

    /**
     * Combines two futures and applies a bi-function to their results.
     * A successful {@code get()} retrieves both results in input order and applies the provided
     * function. If the first input fails, that failure can be reported without waiting for the second.
     *
     * <p><b>Vs {@link #compose(Future, Future, Throwables.BiFunction)}:</b> {@code combine} passes
     * <b>unwrapped values</b> into {@code action}; {@code compose} passes the <b>{@code Future}
     * handles</b> so the function controls when/whether to call {@code get()}. Prefer this method for
     * ordinary value aggregation.</p>
     *
     * <p><b>The action runs lazily, on every {@code get()}.</b> It is applied by
     * {@link ContinuableFuture#map(Throwables.Function)} inside each call to {@code get()} on the returned
     * future - on the calling thread, and again for each further call. {@code isDone()} therefore reports the
     * inputs' state, not the action's. Keep {@code action} pure, or call {@code get()} once and reuse the value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<Integer> priceFuture = fetchPrice();
     * Future<Double> taxRateFuture = fetchTaxRate();
     *
     * ContinuableFuture<Double> totalPrice = Futures.combine(
     *     priceFuture,
     *     taxRateFuture,
     *     (price, rate) -> price * (1 + rate)
     * );
     *
     * System.out.println("Total with tax: " + totalPrice.get());
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <R> the result type after applying the action.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @param action the function to apply to both results. Receives the actual values (not the
     *               futures).
     * @return a {@code ContinuableFuture} whose successful result is produced by {@code action}
     *         after both results are retrieved. {@code get()} may fail before a later input completes;
     *         if {@code action} throws, {@code get()} reports it as an {@link ExecutionException} whose cause is
     *         that exception - checked or unchecked alike - per the {@link Future} contract.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws NullPointerException if {@code cf1} or {@code cf2} is {@code null}.
     * @see #compose(Future, Future, Throwables.BiFunction)
     */
    public static <T1, T2, R> ContinuableFuture<R> combine(final Future<? extends T1> cf1, final Future<? extends T2> cf2,
            final Throwables.BiFunction<? super T1, ? super T2, ? extends R, ? extends Exception> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        return allOfOwned(cf1, cf2).map(t -> action.apply((T1) t.get(0), (T2) t.get(1)));
    }

    /**
     * Combines three futures and applies a tri-function to their results.
     * Similar to the two-argument version but for three futures: a successful {@code get()} retrieves the three
     * results in input order and applies the function; an earlier input's failure is reported without waiting for
     * a later input.
     *
     * <p><b>The action runs lazily, on every {@code get()}.</b> It is applied by
     * {@link ContinuableFuture#map(Throwables.Function)} inside each call to {@code get()} on the returned
     * future - on the calling thread, and again for each further call. {@code isDone()} therefore reports the
     * inputs' state, not the action's. Keep {@code action} pure, or call {@code get()} once and reuse the value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<Double> length = measureLength();
     * Future<Double> width = measureWidth();
     * Future<Double> height = measureHeight();
     *
     * ContinuableFuture<Double> volume = Futures.combine(
     *     length, width, height,
     *     (l, w, h) -> l * w * h
     * );
     *
     * System.out.println("Volume: " + volume.get());
     * }</pre>
     *
     * @param <T1> the result type of the first future.
     * @param <T2> the result type of the second future.
     * @param <T3> the result type of the third future.
     * @param <R> the result type after applying the action.
     * @param cf1 the first future, must not be {@code null}.
     * @param cf2 the second future, must not be {@code null}.
     * @param cf3 the third future, must not be {@code null}.
     * @param action the function to apply to all three results. Receives the actual values (not
     *               the futures).
     * @return a {@code ContinuableFuture} whose successful result is produced by {@code action}
     *         after all three results are retrieved. {@code get()} may fail before a later input
     *         completes; if {@code action} throws, {@code get()} reports it as an {@link ExecutionException}
     *         whose cause is that exception - checked or unchecked alike - per the {@link Future} contract.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws NullPointerException if any of {@code cf1}, {@code cf2}, {@code cf3} is {@code null}.
     */
    public static <T1, T2, T3, R> ContinuableFuture<R> combine(final Future<? extends T1> cf1, final Future<? extends T2> cf2, final Future<? extends T3> cf3,
            final Throwables.TriFunction<? super T1, ? super T2, ? super T3, ? extends R, ? extends Exception> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        return allOfOwned(cf1, cf2, cf3).map(t -> action.apply((T1) t.get(0), (T2) t.get(1), (T3) t.get(2)));
    }

    /**
     * Combines a collection of futures and applies a function to all their results.
     * On a successful {@code get()}, this method retrieves all results in input iteration order
     * and applies the provided function. A failure is reported when encountered, without necessarily
     * waiting for later inputs. This is useful for aggregating a dynamic number of futures.
     *
     * <p><b>The action runs lazily, on every {@code get()}.</b> It is applied by
     * {@link ContinuableFuture#map(Throwables.Function)} inside each call to {@code get()} on the returned
     * future - on the calling thread, and again for each further call. {@code isDone()} therefore reports the
     * inputs' state, not the action's. Keep {@code action} pure, or call {@code get()} once and reuse the value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Future<Integer>> scoreFutures = players.stream()
     *     .map(player -> calculateScore(player))
     *     .collect(Collectors.toList());
     *
     * ContinuableFuture<Integer> totalScore = Futures.combine(
     *     scoreFutures,
     *     scores -> scores.stream().mapToInt(Integer::intValue).sum()
     * );
     *
     * System.out.println("Team total: " + totalScore.get());
     * }</pre>
     *
     * @param <T> the result type of the input futures.
     * @param <R> the result type after applying the action.
     * @param futures the collection of futures to combine, must not be {@code null} or empty.
     * @param action the function to apply to the list of results, in iteration order of
     *               {@code futures}.
     * @return a {@code ContinuableFuture} whose result is the value produced by {@code action}
     *         applied to the list of all completed results. A successful {@code get()} waits
     *         for all input futures; a failed input may be reported earlier. It may throw {@link InterruptedException} or
     *         {@link ExecutionException}; if {@code action} throws, that same {@link ExecutionException} carries
     *         it as the cause - checked or unchecked alike - per the {@link Future} contract.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty, or if {@code action} is {@code null}.
     * @throws NullPointerException if {@code futures} contains a {@code null} future; checked before any input is observed.
     * @see #combine(Future, Future, Throwables.BiFunction)
     * @see #combine(Future, Future, Future, Throwables.TriFunction)
     */
    public static <T, R> ContinuableFuture<R> combine(final Collection<? extends Future<? extends T>> futures,
            final Throwables.Function<? super List<T>, ? extends R, ? extends Exception> action) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(action, cs.action);

        return allOf(futures).map(action);
    }

    /**
     * Creates a {@code ContinuableFuture} whose {@code isDone()} reports {@code true} when all of
     * the given futures are done. {@code get()} retrieves results in input order and stops at the
     * first failure encountered, so a failure can be reported before later inputs complete.
     * A cancelled input throws {@link CancellationException} directly from {@code get()}, even while
     * the aggregate's {@code isDone()} and {@code isCancelled()} remain {@code false}.
     *
     * <p>This method is useful when you have multiple independent operations that all need
     * to complete before proceeding, and you need all their results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<String> future1 = fetchDataFromService1();
     * Future<String> future2 = fetchDataFromService2();
     * Future<String> future3 = fetchDataFromService3();
     *
     * ContinuableFuture<List<String>> allData = Futures.allOf(
     *     future1, future2, future3
     * );
     *
     * allData.thenRunAsync(results -> {
     *     System.out.println("All services returned: " + results);
     * });
     * }</pre>
     *
     * @param <T> the result type of the futures.
     * @param futures the array of futures to wait for, must not be {@code null} or empty.
     * @return a {@code ContinuableFuture} whose successful result lists all results in the same
     *         order as {@code futures}. {@code get()} processes inputs in order and stops at the first
     *         failure (reported as {@link CancellationException} once the aggregate itself reports cancelled);
     *         {@code get(timeout, unit)} shares one budget across the inputs, may additionally throw
     *         {@link TimeoutException}, polls without waiting for a non-positive timeout and rejects a
     *         {@code null} unit with {@link NullPointerException}.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty.
     * @throws NullPointerException if {@code futures} contains a {@code null} future; checked before any input is observed.
     */
    @SafeVarargs
    public static <T> ContinuableFuture<List<T>> allOf(final Future<? extends T>... futures) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotEmpty(futures, cs.futures);

        return allOfSnapshot(checkedHandles(futures, false));
    }

    /**
     * Creates a {@code ContinuableFuture} whose {@code isDone()} reports {@code true} when all
     * futures in the collection are done. {@code get()} retrieves results in input iteration order
     * and stops at the first failure encountered.
     * A cancelled input throws {@link CancellationException} directly from {@code get()}, even while
     * the aggregate's {@code isDone()} and {@code isCancelled()} remain {@code false}.
     *
     * <p>The returned future's list will have the same size as the input collection, with
     * results in corresponding positions. If any future fails, the returned future fails
     * with the first exception encountered <i>in input order</i> (a later input's earlier failure is not
     * reported until the inputs before it are done). Once every input is done and at least one was cancelled the
     * aggregate reports {@code isCancelled()}, and {@code get()} then throws {@link CancellationException} even when a
     * failed input precedes the cancelled one - that failure is attached to the cancellation as suppressed.
     * The collection's membership and iteration order are captured when this method is called;
     * later structural changes to {@code futures} do not affect the returned future.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Future<Boolean>> checks = List.of(
     *         CompletableFuture.completedFuture(true),
     *         CompletableFuture.completedFuture(false));
     * List<Boolean> results = Futures.allOf(checks).get();   // [true, false]
     * boolean allValid = results.stream().allMatch(Boolean::booleanValue);   // false
     * }</pre>
     *
     * @param <T> the result type of the futures.
     * @param futures the collection of futures to wait for, must not be {@code null} or empty.
     * @return a {@code ContinuableFuture} whose successful result lists all results in iteration
     *         order of {@code futures}. {@code get()} processes inputs in order and stops at the first
     *         failure (reported as {@link CancellationException} once the aggregate itself reports cancelled);
     *         {@code get(timeout, unit)} shares one budget across the inputs, may additionally throw
     *         {@link TimeoutException}, polls without waiting for a non-positive timeout and rejects a
     *         {@code null} unit with {@link NullPointerException}.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty.
     * @throws NullPointerException if {@code futures} contains a {@code null} future; checked before any input is observed.
     */
    public static <T> ContinuableFuture<List<T>> allOf(final Collection<? extends Future<? extends T>> futures)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotEmpty(futures, cs.futures);
        return allOfSnapshot(snapshot(futures, true));
    }

    @SafeVarargs
    private static <T> ContinuableFuture<List<T>> allOfOwned(final Future<? extends T>... futures) {
        return allOfSnapshot(checkedHandles(futures, true));
    }

    // A list of one or two handles can capture the references without retaining an array.
    // Larger inputs require a private array. Only the fixed-arity overloads transfer ownership.
    private static <T> List<Future<? extends T>> checkedHandles(final Future<? extends T>[] input, final boolean owned) {
        if (input.length == 1) {
            return List.of(N.requireNonNull(input[0], cs.future));
        } else if (input.length == 2) {
            return List.of(N.requireNonNull(input[0], cs.future), N.requireNonNull(input[1], cs.future));
        }

        final Future<? extends T>[] futures = owned ? input : input.clone();
        for (final Future<?> future : futures) {
            N.requireNonNull(future, cs.future);
        }
        return Arrays.asList(futures);
    }

    private static <T> ContinuableFuture<List<T>> allOfSnapshot(final List<Future<? extends T>> futureList) {
        // Avoid allocating the whole result before a possible timeout, failure or cancellation.
        final int initialCapacity = N.isCopiesList(futureList) ? Math.min(futureList.size(), 1024) : futureList.size();

        return ContinuableFuture.wrap(new Future<>() {
            /**
             * {@inheritDoc}
             * @throws RuntimeException if cancellation of an input future throws a runtime exception; subsequent cancellation failures are suppressed on the first.
             */
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) throws RuntimeException {
                return cancelAll(futureList, mayInterruptIfRunning, true);
            }

            @Override
            public boolean isCancelled() {
                // Future contract: isCancelled() implies isDone(). Report cancelled only when every
                // constituent is done and at least one was cancelled (composite cannot succeed).
                boolean sawCancelled = false;

                for (final Future<?> future : N.setElements(futureList)) {
                    try {
                        if (!future.isDone()) {
                            return false;
                        }
                    } catch (final Throwable ignored) {
                        return false; // Cannot establish that the aggregate is done. Preserve any observed failure.
                    }
                    sawCancelled = sawCancelled || reportsCancellation(future);
                }

                return sawCancelled;
            }

            @Override
            public boolean isDone() {
                for (final Future<?> future : N.setElements(futureList)) {
                    if (!future.isDone()) {
                        return false;
                    }
                }

                return true;
            }

            /**
             * {@inheritDoc}
             * @throws CancellationException if an input future whose result is requested has been cancelled, or if this
             *         composite reports {@code isCancelled()} when an input failure is met.
             * @throws InterruptedException if the caller is interrupted while waiting for an input result.
             * @throws ExecutionException if an input computation whose result is requested failed.
             */
            @Override
            public List<T> get() throws CancellationException, InterruptedException, ExecutionException {
                if (canRepeatStoredResult()) {
                    return N.fillRepeatList(futureList.getFirst().resultNow(), futureList.size());
                }
                final List<T> result = new ArrayList<>(initialCapacity);

                for (final Future<? extends T> future : futureList) {
                    try {
                        result.add(ContinuableFuture.readResult(future));
                    } catch (final ExecutionException e) {
                        throw failureOrCancellation(e);
                    }
                }

                return result;
            }

            /**
             * {@inheritDoc}
             * @throws NullPointerException if {@code unit} is {@code null}.
             * @throws CancellationException if an input future whose result is requested has been cancelled, or if this
             *         composite reports {@code isCancelled()} when an input failure is met.
             * @throws InterruptedException if the caller is interrupted while waiting for an input result.
             * @throws TimeoutException if the requested wait expires before a result can be obtained.
             * @throws ExecutionException if an input computation whose result is requested failed.
             */
            @Override
            public List<T> get(final long timeout, final TimeUnit unit)
                    throws NullPointerException, CancellationException, InterruptedException, TimeoutException, ExecutionException {
                N.requireNonNull(unit, cs.unit);

                if (canRepeatStoredResult()) {
                    return N.fillRepeatList(futureList.getFirst().resultNow(), futureList.size());
                }
                final long timeoutInNanos = unit.toNanos(timeout);
                final long startTimeInNanos = System.nanoTime();

                final List<T> result = new ArrayList<>(initialCapacity);

                for (final Future<? extends T> future : futureList) {
                    try {
                        result.add(ContinuableFuture.readResult(future, remainingNanos(startTimeInNanos, timeoutInNanos), TimeUnit.NANOSECONDS));
                    } catch (final ExecutionException e) {
                        throw failureOrCancellation(e);
                    }
                }

                return result;
            }

            // Only a repeated input can exceed the initial capacity. A custom or lazy
            // getter must still run for every position, even if the task is complete.
            private boolean canRepeatStoredResult() {
                return futureList.size() > initialCapacity && futureList.size() <= N.MAX_ARRAY_SIZE
                        && ContinuableFuture.hasStoredSuccess(futureList.getFirst());
            }

            /**
             * Future contract: {@code isCancelled() == true} implies that {@code get()} throws
             * {@link CancellationException}. Inputs are read in order, so for {@code [failed, cancelled]} the failure
             * is met first while this composite already reports cancelled (all inputs done, one of them cancelled);
             * report the cancellation in that case and keep the failure visible as a suppressed exception.
             *
             * @param failure the input failure that was met
             * @return {@code failure} itself, to be rethrown, when this composite is not cancelled
             * @throws CancellationException if this composite reports cancelled
             */
            private ExecutionException failureOrCancellation(final ExecutionException failure) throws CancellationException {
                if (isCancelled()) {
                    final CancellationException cancellation = new CancellationException("An input future was cancelled");
                    final Throwable cause = wrapperCause(failure);
                    cancellation.addSuppressed(cause == null ? failure : cause);
                    throw cancellation;
                }

                return failure;
            }
        });
    }

    /**
     * Creates a ContinuableFuture that implements the "any of" semantics by returning the result of the first
     * successful result observed by the aggregate. The published result (including null) or terminal
     * failure is retained for every later get. When multiple inputs are already complete, observation
     * order decides the winner; completion history cannot be reconstructed from arbitrary Future handles.
     * Caller timeout and interruption do not publish a terminal outcome, but the {@link TimeoutException} /
     * {@link InterruptedException} they throw carries the input failures observed so far as suppressed exceptions,
     * and when {@code get()} / {@code get(timeout, unit)} throws {@link InterruptedException} the calling thread's
     * interrupt status is restored before propagating.
     * If all futures complete exceptionally, {@code get()} throws an
     * {@link ExecutionException} whose cause is the first failure, with the remaining failures attached to
     * that cause as suppressed exceptions. If <i>every</i> input future was cancelled, {@code get()} instead
     * throws {@link CancellationException}, matching {@code isCancelled()}.
     * A {@link CompletableFuture} completed exceptionally with an {@link ExecutionException} retains
     * that exception as the task failure, whether observed through a callback or a poll.
     * A timed {@code get(timeout, unit)} treats an input future's {@link TimeoutException} as an ordinary
     * computation failure and continues waiting for a successful sibling within the aggregate deadline.
     * Only expiration of that deadline is reported directly as {@code TimeoutException} - except on the
     * non-positive-timeout poll described below, where a done input whose {@code get(0, unit)} still times out is
     * simply skipped as pending.
     *
     * <p><b>How inputs are observed.</b> The first blocking {@code get} registers observers.
     * Blocking getters share their observations. Each {@code CompletableFuture} input and each pending exact
     * {@code CompletableFuture} wrapped directly by {@link ContinuableFuture#wrap(Future)} gets one listener.
     * Completed plain tasks (exact {@link FutureTask} instances or plain {@code ContinuableFuture} wrappers over
     * them, completed exact {@link CompletableFuture} instances or {@code ContinuableFuture.completed(..)}) are
     * read inline. Each other input, including a lazily mapped or delayed {@code ContinuableFuture} or a custom
     * {@code Future}, is observed by a <i>relay thread</i> that blocks in its
     * {@code get()} while any caller waits, and is released after publication or when the last waiting caller
     * leaves. Later calls can retry those relays without cancelling the input futures. Listener registration or
     * relay submission failures propagate to the caller and can also be retried. A result already published
     * before registration failed remains available. A late callback from the failed registration is ignored.</p>
     *
     * <p>A completed {@code CompletableFuture} publishes during registration. A relayed input publishes when
     * its thread runs. The winner among several already-complete inputs therefore depends on their kinds.
     * The non-positive-timeout poll prefers input order.
     * {@code isDone()} returns immediately when all inputs report done; otherwise it polls for a
     * successful result (restoring the calling thread's interrupt status and returning {@code false} if that poll
     * catches {@link InterruptedException}). That poll, like a nonpositive-timeout {@code get}, may invoke a lazy mapper.
     * A mapper that ignores timeouts can block that poll; a failing mapper can run again on a later poll.</p>
     *
     * <p>This method is useful for scenarios where you have multiple ways to get a result
     * and want to use whichever succeeds first, such as querying multiple replicas or
     * implementing fallbacks. Unlike {@code CompletableFuture.anyOf}, a failed input does not decide the race.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<Data> primarySource = fetchFromPrimary();
     * Future<Data> secondarySource = fetchFromSecondary();
     * Future<Data> cacheSource = fetchFromCache();
     *
     * ContinuableFuture<Data> firstAvailable = Futures.anyOf(
     *     cacheSource, primarySource, secondarySource
     * );
     *
     * Data result = firstAvailable.get();   // the first success the aggregate observes
     * }</pre>
     *
     * @param <T> the result type of the futures.
     * @param futures the array of futures to race, must not be {@code null} or empty.
     * @return a {@code ContinuableFuture} whose {@code get()} returns the result of the first
     *         input success observed and published by the aggregate. If every input future fails, {@code get()}
     *         throws an {@link ExecutionException} whose cause is the first failure, with the
     *         remaining failures attached to that cause as suppressed exceptions; if every input
     *         future was cancelled, {@link CancellationException} is thrown instead. If the thread
     *         calling {@code get()} is interrupted while waiting, the interrupt status is restored and
     *         {@link InterruptedException} is thrown.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty.
     * @throws NullPointerException if {@code futures} contains a {@code null} future; checked before any input is observed.
     */
    @SafeVarargs
    public static <T> ContinuableFuture<T> anyOf(final Future<? extends T>... futures) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotEmpty(futures, cs.futures);

        return anyOfSnapshot(checkedHandles(futures, false));
    }

    /**
     * Creates a ContinuableFuture that implements the "any of" semantics by returning the result of the first
     * successful result observed by the aggregate. The published result (including null) or terminal
     * failure is retained for every later get. When multiple inputs are already complete, observation
     * order decides the winner; completion history cannot be reconstructed from arbitrary Future handles.
     * Caller timeout and interruption do not publish a terminal outcome, but the {@link TimeoutException} /
     * {@link InterruptedException} they throw carries the input failures observed so far as suppressed exceptions,
     * and when {@code get()} / {@code get(timeout, unit)} throws {@link InterruptedException} the calling thread's
     * interrupt status is restored before propagating.
     * If all futures complete exceptionally, {@code get()} throws an
     * {@link ExecutionException} whose cause is the first failure, with the remaining failures attached to
     * that cause as suppressed exceptions. If <i>every</i> input future was cancelled, {@code get()} instead
     * throws {@link CancellationException}, matching {@code isCancelled()}.
     * A {@link CompletableFuture} completed exceptionally with an {@link ExecutionException} retains
     * that exception as the task failure, whether observed through a callback or a poll.
     * A timed {@code get(timeout, unit)} treats an input future's {@link TimeoutException} as an ordinary
     * computation failure and continues waiting for a successful sibling within the aggregate deadline.
     * Only expiration of that deadline is reported directly as {@code TimeoutException} - except on the
     * non-positive-timeout poll, where a done input whose {@code get(0, unit)} still times out is simply skipped
     * as pending.
     *
     * <p>As described for {@link #anyOf(Future...)}, blocking callers share listeners for
     * {@code CompletableFuture} inputs and plain wrappers over pending exact instances. Completed plain tasks
     * are read inline. Each other input uses one relay thread while a caller waits. Registration and relay
     * failures propagate and can be retried. Among
     * already-complete inputs the winner depends on their kinds, while the non-positive-timeout poll prefers input
     * order. {@code isDone()} returns immediately when all inputs report done; otherwise it polls for a
     * successful result (restoring the calling thread's interrupt status and returning {@code false} if that poll
     * catches {@link InterruptedException}). That poll, like a nonpositive-timeout {@code get}, may invoke a lazy mapper.
     * A mapper that ignores timeouts can block that poll; a failing mapper can run again on a later poll.</p>
     *
     * <p>This is particularly useful for redundancy and fallbacks: the first <i>success</i> observed wins, a failed
     * input does not decide the race (unlike {@code CompletableFuture.anyOf}).
     * The input collection's membership is captured when this method is called; later structural
     * changes to {@code futures} do not affect the returned future.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Future<Price>> priceQueries = suppliers.stream()
     *     .map(supplier -> supplier.getQuote(item))
     *     .collect(Collectors.toList());
     *
     * ContinuableFuture<Price> firstQuote = Futures.anyOf(priceQueries);
     *
     * firstQuote.thenRunAsync(price -> {
     *     System.out.println("First price received: " + price);
     *     // Losing queries keep running. Cancel individual queries only if no other consumer needs them.
     *     // firstQuote.cancel(...) attempts to cancel every input query.
     * });
     * }</pre>
     *
     * @param <T> the result type of the futures.
     * @param futures the collection of futures to race, must not be {@code null} or empty.
     * @return a {@code ContinuableFuture} whose {@code get()} returns the result of the first
     *         input success observed and published by the aggregate. If every input future fails, {@code get()}
     *         throws an {@link ExecutionException} whose cause is the first failure, with the
     *         remaining failures attached to that cause as suppressed exceptions; if every input
     *         future was cancelled, {@link CancellationException} is thrown instead. If the thread
     *         calling {@code get()} is interrupted while waiting, the interrupt status is restored and
     *         {@link InterruptedException} is thrown.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty.
     * @throws NullPointerException if {@code futures} contains a {@code null} future; checked before any input is observed.
     */
    public static <T> ContinuableFuture<T> anyOf(final Collection<? extends Future<? extends T>> futures)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotEmpty(futures, cs.futures);
        return anyOfSnapshot(observationTargets(snapshot(futures, true)));
    }

    /**
     * Counts the first cancellation result for each distinct task. A duplicate is still called
     * when composing an explicit list of handles, including each occurrence of a null handle.
     */
    private static <T> boolean cancelAll(final List<Future<? extends T>> futureList, final boolean mayInterruptIfRunning, final boolean deduplicate)
            throws RuntimeException {
        final boolean repeated = N.isCopiesList(futureList);
        if (deduplicate && repeated) {
            return futureList.getFirst().cancel(mayInterruptIfRunning);
        }

        boolean res = true;
        RuntimeException failure = null;
        List<RuntimeException> laterFailures = null;
        final int size = futureList.size();
        final IdentityHashMap<Future<?>, Boolean> seen = !repeated && size > 8 ? new IdentityHashMap<>(size) : null;

        try {
            for (int i = 0; i < size; i++) {
                final Future<? extends T> future = futureList.get(i);

                try {
                    if (future == null) {
                        throw new NullPointerException("futures[" + i + "]");
                    }

                    final Future<?> key = ContinuableFuture.cancellationKey(future);
                    boolean duplicate = false;

                    if (repeated) {
                        duplicate = i != 0;
                    } else if (seen != null) {
                        duplicate = seen.put(key, Boolean.TRUE) != null;
                    } else {
                        for (int j = 0; j < i; j++) {
                            if (ContinuableFuture.cancellationKey(futureList.get(j)) == key) {
                                duplicate = true;
                                break;
                            }
                        }
                    }

                    if (!duplicate) {
                        res &= future.cancel(mayInterruptIfRunning);
                    } else if (!deduplicate) {
                        future.cancel(mayInterruptIfRunning);
                    }
                } catch (final RuntimeException e) {
                    if (failure == null) {
                        failure = e;
                    } else if (failure != e) {
                        if (laterFailures == null) {
                            laterFailures = new ArrayList<>();
                        }

                        laterFailures.add(e);
                    }
                }
            }
        } finally {
            if (laterFailures != null) {
                // Copy the primary's suppressed list once, even when thousands of cancellations fail.
                // A later Error can interrupt the traversal. Preserve the failures already observed.
                attachSuppressed(failure, laterFailures.toArray(new Throwable[0]), false);
            }
        }

        if (failure != null) {
            throw failure;
        }

        return res;
    }

    private static boolean reportsCancellation(final Future<?> input) {
        try {
            return input.isCancelled();
        } catch (final Throwable ignored) {
            // A broken probe must not replace an input failure or strand a listener before it publishes the outcome.
            return false;
        }
    }

    private static <T> CompletableFuture<? extends T> completionSource(final Future<? extends T> input) {
        if (input instanceof CompletableFuture<? extends T> completable) {
            return completable;
        }

        return input instanceof ContinuableFuture<? extends T> cf ? cf.pendingCompletionSource() : null;
    }

    private static <T> void observeCompletion(final CompletableFuture<? extends T> source, final BiFunction<T, Throwable, Void> listener) {
        if (source.getClass() != CompletableFuture.class) {
            // Custom sources may implement their own registration and retry behavior.
            source.whenComplete(listener::apply);
            return;
        }

        // On JDK 21 whenComplete can invoke a failure's toString() after delivering it, throwing
        // on the completing thread. Complete the observer normally. Leave even cause lookup
        // to the listener so a late callback can be discarded without touching the failure.
        source.handle(listener);
    }

    // A pending input must not keep an abandoned or completed aggregate alive.
    private static <T> void registerWeakCompletion(final CompletableFuture<? extends T> source, final BiConsumer<T, Throwable> listener) {
        final WeakReference<BiConsumer<T, Throwable>> reference = new WeakReference<>(listener);
        try {
            observeCompletion(source, (value, error) -> {
                final BiConsumer<T, Throwable> callback = reference.get();
                if (callback != null) {
                    callback.accept(value, error);
                }
                return null;
            });
        } catch (final Throwable failure) {
            // A custom source can retain the callback even after rejecting it.
            reference.clear();
            throw failure;
        }
    }

    private static <T> ContinuableFuture<T> anyOfSnapshot(final List<Future<? extends T>> futureList) {
        return ContinuableFuture.wrap(new Future<>() {
            // Complete normally with a Result so cancellation and failure retain their exact exception shape.
            private final CompletableFuture<Result<T, Exception>> terminal = new CompletableFuture<>();
            // A pending slot holds its listener or relay until settlement (this) or release (null).
            // Compare the registration itself: a callback already in flight when registration
            // failed must not complete a later retry for the same input.
            private Object[] observers = N.EMPTY_OBJECT_ARRAY;
            private List<Throwable> failures = List.of();
            private int remaining = futureList.size();
            private int waiters;
            private boolean registered;

            /**
             * @throws CancellationException if all inputs were cancelled and the recorded failure is cancellation.
             * @throws ExecutionException if no input completed successfully and a failure was recorded.
             */
            private T terminalValue() throws CancellationException, ExecutionException {
                final Result<T, Exception> result = terminal.getNow(null);
                if (result.isSuccess()) {
                    return result.orElseIfFailure(null);
                }
                if (result.getException() instanceof CancellationException cancelled) {
                    throw cancelled;
                }
                throw (ExecutionException) result.getException();
            }

            private synchronized void finish(final Result<T, Exception> result) {
                if (!terminal.isDone()) {
                    terminal.complete(result);
                    releaseObservers();

                    if (waiters == 0) {
                        failures = List.of();
                    }
                }
            }

            private synchronized void fail(final List<Throwable> observedFailures) {
                if (!terminal.isDone()) {
                    // A computation can itself throw CancellationException. Only consult input status when
                    // every recorded outcome could be cancellation, including on the zero-timeout poll.
                    final boolean allCancelled = N.allMatch(observedFailures, CancellationException.class::isInstance) && isCancelled();
                    finish(Result.failure(anyOfFailure(observedFailures, allCancelled)));
                }
            }

            private void record(final int index, final Object observer, final T value, final Throwable error, final boolean fromCompletion) {
                if (terminal.isDone()) {
                    return;
                }

                // Resolve once before taking the monitor. A custom Throwable may override or lock in getCause().
                final Throwable failure = error == null ? null : observedFailure(error, fromCompletion);

                synchronized (this) {
                    if (terminal.isDone() || observers[index] != observer) {
                        return; // A cancelled/superseded relay must not publish its own interruption.
                    }
                    observers[index] = this;
                    remaining--;
                    if (failure == null) {
                        finish(Result.success(value));
                    } else {
                        if (failures.isEmpty()) {
                            failures = new ArrayList<>(Math.min(futureList.size(), 8));
                        }
                        failures.add(failure);
                        if (remaining == 0) {
                            fail(failures);
                        }
                    }
                }
            }

            /** Called under this monitor; only relay wrappers are cancelled, never the input futures. */
            private void releaseObservers() {
                final boolean done = terminal.isDone();
                for (int i = 0; i < observers.length; i++) {
                    if (observers[i] instanceof FutureTask<?> relay) {
                        observers[i] = null;
                        registered = false;
                        relay.cancel(true);
                    }
                }
                if (done) {
                    observers = N.EMPTY_OBJECT_ARRAY;
                }
            }

            /**
             * Called under this monitor; registration never runs a lazy input's get on a waiting caller.
             * @throws RejectedExecutionException if the relay executor rejects a task submitted to observe an input.
             */
            private void register() throws RejectedExecutionException {
                if (registered) {
                    return;
                }
                // A poll can settle the aggregate without registration. Keep a local reference
                // because a synchronous callback may complete it and release the slots here.
                if (observers.length == 0) {
                    final Future<? extends T> first = futureList.getFirst();
                    if (ContinuableFuture.hasStoredSuccess(first)) {
                        finish(Result.success(first.resultNow()));
                        return;
                    }
                    observers = new Object[futureList.size()];
                }
                final Object[] slots = observers;
                for (int i = 0; i < futureList.size() && !terminal.isDone(); i++) {
                    if (slots[i] != null) {
                        continue;
                    }
                    final int index = i;
                    final Future<? extends T> input = futureList.get(i);
                    try {
                        final CompletableFuture<? extends T> source = completionSource(input);
                        if (source != null) {
                            final BiConsumer<T, Throwable> listener = new BiConsumer<>() {
                                @Override
                                public void accept(final T value, final Throwable error) {
                                    record(index, this, value, error, true);
                                }
                            };
                            slots[i] = listener;
                            registerWeakCompletion(source, listener);
                        } else if (hasInstantOutcome(input)) {
                            // A completed plain task (see hasInstantOutcome) just reads its stored outcome; FutureTask subclasses and
                            // ContinuableFuture mappings/delays may still execute user code and need a relay.
                            slots[i] = this;
                            try {
                                record(i, this, ContinuableFuture.readResult(input), null, false);
                            } catch (final Throwable e) {
                                record(i, this, null, e, false);
                            }
                        } else {
                            final FutureTask<T> relay = new FutureTask<>(() -> ContinuableFuture.readResult(input)) {
                                @Override
                                protected void done() {
                                    try {
                                        // The relay is complete. Read its original failure directly, without a
                                        // diagnostic call to toString() or an extra ExecutionException wrapper.
                                        if (state() == State.FAILED) {
                                            record(index, this, null, exceptionNow(), false);
                                        } else {
                                            record(index, this, super.get(), null, false);
                                        }
                                    } catch (final Throwable e) {
                                        record(index, this, null, e, false);
                                    }
                                }
                            };
                            slots[i] = relay; // Claim before execute: completion can be immediate.
                            RELAY_EXECUTOR.execute(relay);
                        }
                    } catch (final Throwable e) {
                        // Failed listener registration/submission must be retryable. Keep an outcome if a
                        // callback already delivered it; otherwise nobody is watching this input yet.
                        if (slots[i] != this) {
                            slots[i] = null;
                        }
                        throw e;
                    }
                }
                registered = true;
            }

            /**
             * @throws RejectedExecutionException if the relay executor rejects observation of an input.
             * @throws InterruptedException if interrupted while awaiting a terminal result; the interrupt status is restored.
             * @throws TimeoutException if {@code timed} is true and the wait expires before a terminal result.
             * @throws CancellationException if all inputs were cancelled and cancellation is the recorded failure.
             * @throws ExecutionException if no input completed successfully.
             */
            private T await(final boolean timed, final long timeoutNanos)
                    throws RejectedExecutionException, InterruptedException, TimeoutException, CancellationException, ExecutionException {
                final long start = timed ? System.nanoTime() : 0L;
                synchronized (this) {
                    waiters++;
                }
                try {
                    synchronized (this) {
                        if (!terminal.isDone()) {
                            register();
                        }
                    }
                    // CompletableFuture supplies precise timed waits and wakes every getter, including
                    // when a zero-timeout poll publishes. Never hold the observer monitor while waiting.
                    if (timed) {
                        terminal.get(remainingNanos(start, timeoutNanos), TimeUnit.NANOSECONDS);
                    } else {
                        terminal.get();
                    }
                    return terminalValue();
                } catch (final InterruptedException | TimeoutException e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    final List<Throwable> snapshot;
                    synchronized (this) {
                        snapshot = failures.isEmpty() ? List.of() : new ArrayList<>(failures);
                    }
                    addSuppressedFailures(e, snapshot);
                    throw e;
                } finally {
                    synchronized (this) {
                        if (--waiters == 0) {
                            releaseObservers();

                            if (terminal.isDone()) {
                                failures = List.of();
                            }
                        }
                    }
                }
            }

            /**
             * {@inheritDoc}
             * @throws RuntimeException if cancellation of an input future throws a runtime exception; subsequent cancellation failures are suppressed on the first.
             */
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) throws RuntimeException {
                final boolean res = cancelAll(futureList, mayInterruptIfRunning, true);
                return res && (!terminal.isDone() || terminal.getNow(null).getException() instanceof CancellationException);
            }

            @Override
            public boolean isCancelled() {
                if (terminal.isDone()) {
                    return terminal.getNow(null).getException() instanceof CancellationException;
                }

                for (final Future<?> future : N.setElements(futureList)) {
                    if (!reportsCancellation(future)) {
                        return false;
                    }
                }
                return true;
            }

            @Override
            public boolean isDone() {
                if (terminal.isDone()) {
                    return true;
                }
                if (N.isCopiesList(futureList)) {
                    return futureList.getFirst().isDone();
                }
                boolean allDone = true;
                for (final Future<?> future : futureList) {
                    if (!future.isDone()) {
                        allDone = false;
                        break;
                    }
                }
                if (allDone) {
                    return true; // Do not run a lazy mapper when all inputs already report done.
                }
                // The same poll as get(0, NANOSECONDS), without the TimeoutException that get builds for a pending
                // aggregate: filling in its stack trace made every pending isDone() cost microseconds, only for this
                // method to discard it. A published outcome of either kind means done, as before.
                try {
                    return terminal.isDone() || pollInputs(null);
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }

            /**
             * {@inheritDoc}
             * @throws CancellationException if all input futures were cancelled and the recorded terminal failure is a cancellation.
             * @throws RejectedExecutionException if the relay executor rejects observation of an unfinished input future.
             * @throws InterruptedException if the caller is interrupted while waiting for a result.
             * @throws ExecutionException if all inputs fail to produce a successful result and the terminal failure is not represented as a cancellation.
             */
            @Override
            public T get() throws CancellationException, RejectedExecutionException, InterruptedException, ExecutionException {
                if (terminal.isDone()) {
                    return terminalValue();
                }
                try {
                    return await(false, 0);
                } catch (final TimeoutException unreachable) {
                    throw new AssertionError(unreachable); // An untimed wait cannot expire.
                }
            }

            /**
             * {@inheritDoc}
             * @throws NullPointerException if {@code unit} is {@code null}.
             * @throws CancellationException if all input futures were cancelled and the recorded terminal failure is a cancellation.
             * @throws RejectedExecutionException if the relay executor rejects observation of an unfinished input future.
             * @throws InterruptedException if the caller is interrupted while waiting for a result.
             * @throws TimeoutException if the requested wait expires before a result can be obtained.
             * @throws ExecutionException if all inputs fail to produce a successful result and the terminal failure is not represented as a cancellation.
             */
            @Override
            public T get(final long timeout, final TimeUnit unit)
                    throws NullPointerException, CancellationException, RejectedExecutionException, InterruptedException, TimeoutException, ExecutionException {
                N.requireNonNull(unit, cs.unit);
                if (terminal.isDone()) {
                    return terminalValue();
                }
                if (timeout > 0) {
                    return await(true, unit.toNanos(timeout));
                }

                // Poll inputs directly: newly submitted relays need not have run yet. A timed get(0)
                // avoids an unbounded read, though a lazy mapper can itself ignore the input deadline.
                final List<Throwable> observedFailures = new ArrayList<>();
                if (pollInputs(observedFailures)) {
                    return terminalValue();
                }
                // Same contract as the blocking path: the caller's own timeout carries the input failures observed so
                // far - those recorded by earlier blocking getters and those this poll just met.
                final TimeoutException expired = new TimeoutException();
                final List<Throwable> snapshot;
                synchronized (this) {
                    snapshot = failures.isEmpty() ? List.of() : new ArrayList<>(failures);
                }
                addSuppressedFailures(expired, snapshot);
                addSuppressedFailures(expired, observedFailures);
                throw expired;
            }

            /**
             * One non-blocking pass over the inputs, shared by the non-positive-timeout {@code get} and {@code isDone()}:
             * publishes the first success read from a done input, or the aggregated failure when every input failed in
             * this pass.
             *
             * @param observedFailures collects the failures met by this pass, in input order; may be {@code null} when
             *        the caller does not inspect partial failures (lazily allocated if an input failure is encountered)
             * @return {@code true} if the aggregate has a terminal outcome, {@code false} if it is still pending
             * @throws InterruptedException if polling an input throws it; the interrupt status is restored and the failures
             *         observed so far are attached to it as suppressed exceptions
             */
            private boolean pollInputs(List<Throwable> observedFailures) throws InterruptedException {
                for (final Future<? extends T> future : futureList) {
                    if (future.isDone()) {
                        final T value;
                        try {
                            value = ContinuableFuture.readResult(future, 0, TimeUnit.NANOSECONDS);
                        } catch (final TimeoutException pending) {
                            continue;
                        } catch (final InterruptedException e) {
                            Thread.currentThread().interrupt(); // as in await(): the status is restored before propagating
                            // The caller's interruption carries both earlier relay observations and this poll's
                            // failures, just like its timeout. The shared helper avoids duplicates and self-suppression.
                            final List<Throwable> snapshot;
                            synchronized (this) {
                                snapshot = failures.isEmpty() ? List.of() : new ArrayList<>(failures);
                            }
                            addSuppressedFailures(e, snapshot);
                            if (observedFailures != null) {
                                addSuppressedFailures(e, observedFailures);
                            }
                            throw e;
                        } catch (final Throwable e) {
                            if (observedFailures == null) {
                                observedFailures = new ArrayList<>();
                            }
                            observedFailures.add(observedFailure(e, false));
                            continue;
                        }
                        finish(Result.success(value));
                        return true;
                    }
                }
                if (observedFailures != null && observedFailures.size() == futureList.size()) {
                    fail(observedFailures);
                }
                return terminal.isDone();
            }
        });
    }

    // Listeners receive the stored failure directly. CompletableFuture.get() unwraps
    // one CompletionException and adds an ExecutionException around the task failure.
    static Throwable completionCause(final Throwable failure) {
        final Throwable cause = failure instanceof CompletionException ? wrapperCause(failure) : null;
        return cause == null ? failure : cause;
    }

    private static Throwable observedFailure(final Throwable failure, final boolean fromCompletion) {
        // Preserve the task's own exception. A second getCause() can even produce a different answer.
        if (fromCompletion) {
            return completionCause(failure);
        }

        final Throwable cause = wrapperCause(failure);
        return cause == null ? failure : cause;
    }

    /**
     * Builds the one published failure, preserving cancellation and the original (possibly Error) cause.
     *
     * @param failures the observed input failures in encounter order; must not be {@code null}.
     * @param allCancelled whether every input future reports cancellation.
     * @return the first failure if it is a {@link CancellationException} and all inputs are cancelled;
     *         otherwise an {@link ExecutionException} carrying the aggregated failure.
     */
    private static Exception anyOfFailure(final List<Throwable> failures, final boolean allCancelled) {
        if (failures.isEmpty()) {
            return new ExecutionException(new IllegalStateException("No result was produced by any of the given futures")); //NOSONAR
        }
        final Throwable first = failures.get(0);
        addSuppressedFailures(first, failures.subList(1, failures.size()));
        // An explicit message avoids invoking arbitrary failure.toString() on the completion thread.
        return allCancelled && first instanceof CancellationException cancelled ? cancelled : new ExecutionException("No input completed successfully", first);
    }

    /**
     * Creates an iterator that yields results from futures as they complete (in completion-observation order).
     * This method allows processing results as soon as they become available, without waiting
     * for all futures to complete. Failed futures will throw their exceptions when their result
     * is requested via next().
     *
     * <p>The iterator will continue until all futures have been processed. Each call to next()
     * blocks until at least one more future completes. Inputs are observed the way {@link #anyOf(Future...)}
     * observes them, from the moment this method is called. A {@code CompletableFuture} and a plain wrapper
     * over a pending exact {@code CompletableFuture} get a listener. Completed plain tasks are read inline on
     * the calling thread. Each other input uses a relay thread that blocks in its {@code get()}, so a done
     * lazily mapped or delayed {@code ContinuableFuture}
     * never stalls this factory. Already-complete inputs of different kinds are therefore not guaranteed to be
     * yielded in input order; completed plain tasks are, among themselves.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Future<Data> slowQuery = performSlowQuery();
     * Future<Data> mediumQuery = performMediumQuery();
     * Future<Data> fastQuery = performFastQuery();
     *
     * ObjIterator<Data> results = Futures.iterate(
     *     slowQuery, mediumQuery, fastQuery
     * );
     *
     * while (results.hasNext()) {
     *     Data data = results.next();
     *     processDataImmediately(data);
     *     // Process each result as soon as it's available
     * }
     * }</pre>
     *
     * @param <T> the result type of the futures.
     * @param futures the array of futures to iterate over, must not be {@code null} or empty.
     * @return an {@code ObjIterator} that yields results in completion-observation order. Calling {@code next()} on a failed future rethrows a {@link RuntimeException}
     *         directly, or wraps another exception in a runtime exception.
     *         If the consumer is interrupted while waiting, its interrupt flag is restored, pending relays
     *         are released without cancelling inputs, and {@code next()} throws one final runtime exception
     *         wrapping an {@link InterruptedException} before iteration ends.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty.
     * @throws NullPointerException if the input contains a {@code null} future; checked before any completion observer is registered.
     * @throws RejectedExecutionException if the relay executor rejects a task for an input requiring a relay.
     */
    @SafeVarargs
    public static <T> ObjIterator<T> iterate(final Future<? extends T>... futures)
            throws IllegalArgumentException, NullPointerException, RejectedExecutionException {
        N.checkArgNotEmpty(futures, cs.futures);

        return iterateSnapshot(checkedHandles(futures, false), 0L, 0L, Futures::valueOrThrow, false);
    }

    /**
     * Creates an iterator that yields results from futures in the collection as they complete.
     * Similar to the array version but accepts any Collection. Results are returned in the
     * order in which completion observers publish them, not necessarily the input collection
     * order or the historical order in which the futures completed.
     *
     * <p>This is useful for processing results incrementally, implementing progress updates,
     * or handling results with different processing times.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Future<ProcessedFile>> fileFutures = files.stream()
     *     .map(file -> processFileAsync(file))
     *     .collect(Collectors.toList());
     *
     * ObjIterator<ProcessedFile> processedFiles = Futures.iterate(fileFutures);
     *
     * int completed = 0;
     * while (processedFiles.hasNext()) {
     *     ProcessedFile result = processedFiles.next();
     *     saveResult(result);
     *     completed++;
     *     updateProgress(completed, files.size());
     * }
     * }</pre>
     *
     * @param <T> the result type of the futures.
     * @param futures the collection of futures to iterate over, must not be {@code null} or empty.
     * @return an {@code ObjIterator} that yields results in completion-observation order. Calling {@code next()} on a failed future rethrows a {@link RuntimeException}
     *         directly, or wraps another exception in a runtime exception.
     *         If the consumer is interrupted while waiting, its interrupt flag is restored, pending relays
     *         are released without cancelling inputs, and {@code next()} throws one final runtime exception
     *         wrapping an {@link InterruptedException} before iteration ends.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty.
     * @throws NullPointerException if the input contains a {@code null} future; checked before any completion observer is registered.
     * @throws RejectedExecutionException if the relay executor rejects a task for an input requiring a relay.
     * @see #iterate(Collection, long, TimeUnit)
     * @see #iterate(Collection, Function)
     */
    public static <T> ObjIterator<T> iterate(final Collection<? extends Future<? extends T>> futures)
            throws IllegalArgumentException, NullPointerException, RejectedExecutionException {
        return iterate02(futures, 0L, null, Futures::valueOrThrow, false);
    }

    /**
     * Creates an iterator with a total timeout for all futures.
     * Similar to the regular iterate method, but enforces a maximum total time for retrieving
     * all results. Results observed within the budget remain available after the deadline;
     * later results are excluded. After draining those results, if any inputs remain unobserved,
     * the iterator yields one final TimeoutException wrapped in a RuntimeException.
     *
     * <p>This is useful when you need to process as many results as possible within a time
     * budget, or when implementing overall operation timeouts.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<Future<SearchResult>> searches = performParallelSearches();
     *
     * // Process results for up to 5 seconds total
     * ObjIterator<SearchResult> results = Futures.iterate(
     *     searches, 5, TimeUnit.SECONDS
     * );
     *
     * List<SearchResult> collected = new ArrayList<>();
     * try {
     *     while (results.hasNext()) {
     *         collected.add(results.next());
     *     }
     * } catch (RuntimeException e) {
     *     if (e.getCause() instanceof TimeoutException) {
     *         System.out.println("Timeout reached, got " +
     *                            collected.size() + " results");
     *     }
     * }
     * }</pre>
     *
     * @param <T> the result type of the futures.
     * @param futures the collection of futures to iterate over, must not be {@code null} or empty.
     * @param totalTimeoutForAll the maximum time to wait for all results; must be positive. The clock starts
     *        when this method is called, not at the first {@code hasNext()}, so an iterator that is built and
     *        then held before being consumed has already spent part of its budget.
     * @param unit the time unit of {@code totalTimeoutForAll}, must not be {@code null}.
     * @return an {@code ObjIterator} that yields results in completion-observation order
     *         with timeout enforcement. Calling {@code next()} on a failed future
     *         rethrows a {@link RuntimeException} directly, or wraps another exception in a runtime
     *         exception. After draining results observed in time, an expired deadline with unobserved
     *         inputs produces one final runtime exception wrapping a {@link TimeoutException}.
     *         If the consumer is interrupted while waiting, its interrupt flag is restored, pending relays
     *         are released without cancelling inputs, and {@code next()} throws one final runtime exception
     *         wrapping an {@link InterruptedException} before iteration ends.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty, {@code totalTimeoutForAll} is not positive, or {@code unit} is {@code null}.
     * @throws NullPointerException if the input contains a {@code null} future; checked before any completion observer is registered.
     * @throws RejectedExecutionException if the relay executor rejects a task for an input requiring a relay.
     * @see #iterate(Collection)
     * @see #iterate(Collection, long, TimeUnit, Function)
     */
    public static <T> ObjIterator<T> iterate(final Collection<? extends Future<? extends T>> futures, final long totalTimeoutForAll, final TimeUnit unit)
            throws IllegalArgumentException, NullPointerException, RejectedExecutionException {
        return iterate02(futures, totalTimeoutForAll, unit, Futures::valueOrThrow, true);
    }

    // The result iterator restores a genuine consumer interrupt. A worker's
    // InterruptedException must not interrupt the thread consuming its outcome.
    private static <T> T valueOrThrow(final Result<T, Exception> result) {
        return result.orElseThrow(ExceptionUtil::toRuntimeException);
    }

    /**
     * Creates an iterator that yields transformed results from futures as they complete.
     * The resultHandler function receives Result objects that encapsulate either success values
     * or exceptions, allowing custom handling of both cases. This is useful for logging,
     * error recovery, or transforming results.
     * A task that completes a {@link CompletableFuture} with an {@link ExecutionException} supplies
     * that exception to the handler, including when the future is wrapped by {@link ContinuableFuture}.
     *
     * <p>The Result object provides methods like {@code isSuccess()}, {@code isFailure()},
     * {@code orElseThrow()}, {@code orElseIfFailure(defaultValue)}, and {@code getException()}
     * for handling both success and failure cases elegantly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<Future<Integer>> calculations = startCalculations();
     *
     * ObjIterator<String> results = Futures.iterate(calculations,
     *     result -> {
     *         if (result.isSuccess()) {
     *             return "Success: " + result.orElseIfFailure(null);
     *         } else {
     *             return "Failed: " + result.getException().getMessage();
     *         }
     *     });
     *
     * while (results.hasNext()) {
     *     System.out.println(results.next());
     * }
     * }</pre>
     *
     * @param <T> the result type of the input futures.
     * @param <R> the result type after transformation.
     * @param futures the collection of futures to iterate over, must not be {@code null} or empty.
     * @param resultHandler the function to transform each {@code Result} (success value or
     *                      failure exception) into the desired output type. Must not be
     *                      {@code null}.
     * @return an {@code ObjIterator} that yields transformed results in completion-observation order.
     *         If the consumer is interrupted while waiting, its interrupt flag is restored, pending relays
     *         are released without cancelling inputs, and one final {@code Result} carrying an
     *         {@link InterruptedException} is passed to {@code resultHandler} before iteration ends.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty, or {@code resultHandler} is {@code null}.
     * @throws NullPointerException if the input contains a {@code null} future; checked before any completion observer is registered.
     * @throws RejectedExecutionException if the relay executor rejects a task for an input requiring a relay.
     * @see #iterate(Collection)
     * @see #iterate(Collection, long, TimeUnit, Function)
     */
    public static <T, R> ObjIterator<R> iterate(final Collection<? extends Future<? extends T>> futures,
            final Function<? super Result<T, Exception>, ? extends R> resultHandler)
            throws IllegalArgumentException, NullPointerException, RejectedExecutionException {
        N.checkArgNotNull(resultHandler, cs.resultHandler);

        return iterate02(futures, 0L, null, resultHandler, false);
    }

    /**
     * Creates an iterator with custom result handling and a total timeout.
     * Combines the features of timeout enforcement and custom result transformation.
     * The resultHandler can process both successful results and failures, including
     * timeout exceptions.
     *
     * <p>This is the most flexible iteration method, suitable for complex scenarios
     * requiring both error handling and time constraints.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<Future<DataPoint>> dataFutures = collectDataAsync();
     *
     * ObjIterator<ProcessedData> processed = Futures.iterate(
     *     dataFutures,
     *     10, TimeUnit.SECONDS,
     *     result -> {
     *         if (result.isSuccess()) {
     *             return processDataPoint(result.orElseIfFailure(null));
     *         } else if (result.getException() instanceof TimeoutException) {
     *             return ProcessedData.timeout();
     *         } else {
     *             logError(result.getException());
     *             return ProcessedData.error();
     *         }
     *     });
     *
     * // Process available results within time budget
     * List<ProcessedData> results = new ArrayList<>();
     * while (processed.hasNext()) {
     *     results.add(processed.next());
     * }
     * }</pre>
     *
     * @param <T> the result type of the input futures.
     * @param <R> the result type after transformation.
     * @param futures the collection of futures to iterate over, must not be {@code null} or empty.
     * @param totalTimeoutForAll the maximum time to wait for all results; must be positive. The clock starts
     *        when this method is called, not at the first {@code hasNext()}, so an iterator that is built and
     *        then held before being consumed has already spent part of its budget.
     * @param unit the time unit of {@code totalTimeoutForAll}, must not be {@code null}.
     * @param resultHandler the function to transform each {@code Result}, including
     *                      timeout-failure handling.
     * @return an {@code ObjIterator} that yields transformed results in completion-observation order
     *         with timeout enforcement. Results observed within the budget
     *         remain available after the deadline; later results are excluded. After draining those
     *         results, an expired deadline with unobserved inputs passes one final {@code Result}
     *         carrying a {@link TimeoutException} to {@code resultHandler}.
     *         If the consumer is interrupted while waiting, its interrupt flag is restored, pending relays
     *         are released without cancelling inputs, and one final {@code Result} carrying an
     *         {@link InterruptedException} is passed to {@code resultHandler} before iteration ends.
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty, {@code totalTimeoutForAll} is not positive, or {@code unit} is {@code null}, or {@code resultHandler} is {@code null}.
     * @throws NullPointerException if the input contains a {@code null} future; checked before any completion observer is registered.
     * @throws RejectedExecutionException if the relay executor rejects a task for an input requiring a relay.
     * @see #iterate(Collection, Function)
     * @see #iterate(Collection, long, TimeUnit)
     */
    public static <T, R> ObjIterator<R> iterate(final Collection<? extends Future<? extends T>> futures, final long totalTimeoutForAll, final TimeUnit unit,
            final Function<? super Result<T, Exception>, ? extends R> resultHandler)
            throws IllegalArgumentException, NullPointerException, RejectedExecutionException {
        N.checkArgNotNull(resultHandler, cs.resultHandler);

        return iterate02(futures, totalTimeoutForAll, unit, resultHandler, true);
    }

    /**
     * @throws IllegalArgumentException if {@code futures} is {@code null} or empty, or if {@code hasTimeout} is {@code true} and either {@code totalTimeoutForAll} is not positive or {@code unit} is {@code null}.
     * @throws NullPointerException if the input contains a {@code null} future; checked before any completion observer is registered.
     * @throws RejectedExecutionException if the relay executor rejects a task for an input requiring a relay.
     */
    private static <T, R> ObjIterator<R> iterate02(final Collection<? extends Future<? extends T>> futures, final long totalTimeoutForAll, final TimeUnit unit,
            final Function<? super Result<T, Exception>, ? extends R> resultHandler, final boolean hasTimeout)
            throws IllegalArgumentException, NullPointerException, RejectedExecutionException {
        N.checkArgNotEmpty(futures, cs.futures);
        if (hasTimeout) {
            N.checkArgPositive(totalTimeoutForAll, cs.totalTimeoutForAll);
            N.checkArgNotNull(unit, cs.unit);
        }

        final long startTimeInNanos = hasTimeout ? System.nanoTime() : 0L;
        final long totalTimeoutForAllInNanos = hasTimeout ? unit.toNanos(totalTimeoutForAll) : 0L;
        // The complete snapshot is validated before any callback is attached or blocking relay task started:
        // otherwise a later null input would leave observers running without an iterator to release them.
        return iterateSnapshot(snapshot(futures, true), startTimeInNanos, totalTimeoutForAllInNanos, resultHandler, hasTimeout);
    }

    private static <T, R> ObjIterator<R> iterateSnapshot(final List<Future<? extends T>> inputs, final long startTimeInNanos,
            final long totalTimeoutForAllInNanos, final Function<? super Result<T, Exception>, ? extends R> resultHandler, final boolean hasTimeout) {
        final List<Future<? extends T>> futureList = observationTargets(inputs);
        final int futureCount = inputs.size();
        final boolean repeated = futureCount != futureList.size();
        // At most one outcome is consumed per observer. Bound the initial reservation
        // even for a compact list advertising a very large number of pending tasks.
        final BlockingQueue<Result<T, Exception>> initialQueue = futureList.size() <= 64 ? new ArrayBlockingQueue<>(futureList.size())
                : new LinkedBlockingQueue<>();
        final IterationCompletion<T> complete = new IterationCompletion<>(initialQueue, hasTimeout, startTimeInNanos, totalTimeoutForAllInNanos);
        // Pending inputs must not keep an abandoned iterator's queued outcomes alive.
        // The iterator owns the strong reference while its results can still be consumed.
        final WeakReference<IterationCompletion<T>> completionRef = new WeakReference<>(complete);

        // Track every submitted wrapper task so we can cancel still-running ones when
        // the global timeout fires or the consumer is interrupted. Without this, blocked
        // future.get() calls keep occupying relay threads long after the caller has stopped
        // consuming results.
        final List<Future<?>> submitted = new ArrayList<>();

        // Two passes on purpose. Pass 1 registers listeners and starts relays for other inputs whose get() may
        // block or run user code. Pass 2 then reads the completed plain tasks on this thread. Only a
        // completed plain task (an exact FutureTask, or a plain ContinuableFuture over one / over a done exact
        // CompletableFuture / over completed())
        // is read inline: a done lazily-mapped or delayed ContinuableFuture - every Futures.combine result, for
        // one - reports the upstream's isDone() but still applies its mapper (or waits out its delay) inside get(),
        // and reading that inline used to stall this factory past the timed budget and withhold the already
        // queued siblings behind it. Same rule as anyOf's fast path, so the budget and cancelPending() cover it.
        // Most batches of completed tasks need only a length. A later inline
        // result after a listener or relay needs its original position.
        int inlinePrefix = 0;
        BitSet laterInline = null;
        BiFunction<T, Throwable, Void> publisher = null;

        try {
            for (int i = 0; i < futureList.size(); i++) {
                final Future<? extends T> future = futureList.get(i);
                final CompletableFuture<? extends T> source = completionSource(future);
                if (source != null) {
                    // Exact CompletableFuture inputs can share a stateless publisher. A custom
                    // registration still receives a distinct callback for each position.
                    if (publisher == null) {
                        publisher = (value, error) -> {
                            publish(completionRef, value, error, true);
                            return null;
                        };
                    }
                    observeCompletion(source, publisher);
                } else if (hasInstantOutcome(future)) {
                    // No relay thread needed: the outcome is available now and get() will not block.
                    if (i == inlinePrefix) {
                        inlinePrefix++;
                    } else {
                        if (laterInline == null) {
                            laterInline = new BitSet();
                        }
                        laterInline.set(i);
                    }
                } else {
                    final FutureTask<Void> submittedTask = new FutureTask<>(() -> {
                        // Acquire the weak publisher only after the potentially blocking get().
                        final T value;
                        try {
                            value = ContinuableFuture.readResult(future);
                        } catch (final Throwable failure) {
                            publish(completionRef, null, failure, false);
                            return;
                        }
                        publish(completionRef, value, null, false);
                    }, null);

                    submitted.add(submittedTask);
                    RELAY_EXECUTOR.execute(submittedTask);
                }
            }
        } catch (final Throwable failure) {
            // Detach callback state before interrupting relays, which can themselves publish failures.
            // No iterator is returned to consume queued results or release the owned wrapper tasks.
            complete.abandon();
            // Cancel only our relay tasks; the caller still owns the input futures.
            for (final Future<?> task : submitted) {
                task.cancel(true);
            }

            throw failure;
        }

        // When every task is read inline there are no producers and the original
        // queue has not escaped. Reserve one slot per outcome for these batches only.
        if (inlinePrefix == futureList.size() && inlinePrefix > 64 && inlinePrefix <= 4096) {
            complete.results = new ArrayBlockingQueue<>(inlinePrefix);
        }

        for (int i = 0; i < futureList.size(); i++) {
            if (i >= inlinePrefix && (laterInline == null || (i = laterInline.nextSetBit(i)) < 0)) {
                break;
            }
            final Future<? extends T> future = futureList.get(i);
            try {
                complete.accept(Result.of(ContinuableFuture.readResult(future), null));
            } catch (final Throwable e) {
                complete.accept(Result.of(null, convertException(e)));
            }
        }

        return new ResultIterator<>() {
            private int remainingCount = futureCount;
            private boolean resultReady = false;
            private boolean noMore = false;
            private Result<T, Exception> nextResult = null;

            @Override
            public boolean hasNext() {
                if (resultReady) {
                    return true;
                }

                if (noMore) {
                    return false;
                }

                if (remainingCount <= 0) {
                    // Every input has published its result, so no blocking relay remains to release.
                    // A relay may still be finishing its FutureTask bookkeeping; let it finish normally.
                    // Interruption and timeout cancel relays because those paths abandon pending results.
                    submitted.clear();
                    noMore = true;
                    return false;
                }

                final BlockingQueue<Result<T, Exception>> completedResults = complete.results;
                try {
                    if (!hasTimeout) {
                        nextResult = completedResults.take();
                    } else {
                        final long remainingTimeInNanos = remainingNanos(startTimeInNanos, totalTimeoutForAllInNanos);
                        nextResult = remainingTimeInNanos > 0L ? completedResults.poll(remainingTimeInNanos, TimeUnit.NANOSECONDS) : null;
                    }
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    cancelPending();
                    resultReady = true;
                    nextResult = Result.of(null, e);
                    return true;
                }

                if (nextResult == null) {
                    // The deadline has passed. In-budget results remain available after it, so drain one more
                    // under the completion's monitor before declaring the timeout: a relay whose accept() passed
                    // the in-budget check just before the deadline but had not offered yet has done so by the time
                    // the monitor is ours, and closing the completion in the same critical section keeps any later
                    // (out-of-budget) outcome from slipping in behind this decision.
                    synchronized (complete) {
                        nextResult = completedResults.poll();

                        if (nextResult == null) {
                            complete.abandon();
                        }
                    }
                }

                if (nextResult == null) {
                    cancelPending();
                    resultReady = true;
                    nextResult = Result.of(null, new TimeoutException());
                    return true;
                }

                if (--remainingCount == 0 || repeated) {
                    // The last observation has been taken. No queue elements remain.
                    synchronized (complete) {
                        complete.results = null;
                    }
                }
                resultReady = true;
                return true;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if no more results are available.
             * @throws RuntimeException if {@code resultHandler} throws while processing the next result.
             */
            @Override
            public R next() throws NoSuchElementException, RuntimeException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Result<T, Exception> result = nextResult;
                if (repeated && remainingCount > 0 && !noMore) {
                    // Reuse the observed outcome, but invoke the handler for each position.
                    // A timeout or interruption ends the entire iteration after one failure.
                    remainingCount--;
                } else {
                    nextResult = null;
                    resultReady = false;
                }
                return resultHandler.apply(result);
            }

            @Override
            void cancelPending() {
                complete.abandon();
                nextResult = null;
                resultReady = false;
                noMore = true;
                for (final Future<?> f : submitted) {
                    if (!f.isDone()) {
                        // Best-effort interrupt-and-cancel of the wrapper task. The underlying
                        // user-supplied future is not cancelled (we don't own it).
                        f.cancel(true);
                    }
                }
                submitted.clear();
            }
        };
    }

    private static <T> void publish(final WeakReference<IterationCompletion<T>> reference, final T value, final Throwable error, final boolean fromCompletion) {
        final IterationCompletion<T> completion = reference.get();
        if (completion == null) {
            return;
        }

        if (error == null) {
            completion.accept(Result.success(value));
        } else if (completion.acceptingResults()) {
            if (fromCompletion) {
                final Throwable failure = completionCause(error);
                completion.accept(Result.failure(failure instanceof Exception ex ? ex : new ExecutionException("Future failed", failure)));
            } else {
                completion.accept(Result.failure(convertException(error)));
            }
        }
    }

    /**
     * Publishes in-budget results while allowing failed registration to release its abandoned queue.
     * Pending callbacks refer weakly to this holder, whose queue reference is detached on explicit abandonment.
     * Publication and detachment share a monitor so no callback can enqueue after the queue is cleared.
     *
     * @param <T> the result type of the input futures
     */
    private static final class IterationCompletion<T> implements Consumer<Result<T, Exception>> {
        private volatile BlockingQueue<Result<T, Exception>> results;
        private final boolean hasTimeout;
        private final long startTimeInNanos;
        private final long timeoutInNanos;

        private IterationCompletion(final BlockingQueue<Result<T, Exception>> results, final boolean hasTimeout, final long startTimeInNanos,
                final long timeoutInNanos) {
            this.results = results;
            this.hasTimeout = hasTimeout;
            this.startTimeInNanos = startTimeInNanos;
            this.timeoutInNanos = timeoutInNanos;
        }

        // Check before invoking any user-defined getCause(), then again under the publication lock.
        private boolean acceptingResults() {
            return results != null && (!hasTimeout || System.nanoTime() - startTimeInNanos <= timeoutInNanos);
        }

        @Override
        public synchronized void accept(final Result<T, Exception> outcome) {
            // Keep results observed in budget available even when the iterator is consumed after its deadline.
            if (acceptingResults()) {
                results.offer(outcome);
            }
        }

        private synchronized void abandon() {
            if (results != null) {
                results.clear();
                results = null;
            }
        }
    }

    /**
     * Unwraps an {@link ExecutionException} or {@link CompletionException} to its underlying cause
     * when the cause is itself an {@link Exception}. Used by iteration and continuations to
     * avoid presenting callers with double-wrapped exceptions.
     *
     * <p>Conversion rules:</p>
     * <ul>
     *   <li>If {@code e} is an {@link ExecutionException} or {@link CompletionException} and its
     *       cause is an {@code Exception}, returns the cause.</li>
     *   <li>Otherwise, if {@code e} is itself an {@code Exception} (including an
     *       {@link ExecutionException}/{@link CompletionException} whose cause is not an
     *       {@code Exception}), returns {@code e} unchanged.</li>
     *   <li>Otherwise (e.g., {@code e} is an {@link Error}), returns a new {@link ExecutionException}
     *       wrapping {@code e}.</li>
     * </ul>
     *
     * @param e the throwable to convert; must not be {@code null}.
     * @return the unwrapped cause when applicable, otherwise {@code e} itself or, for a non-{@code Exception}
     *         throwable, a new {@link ExecutionException} wrapping it; never {@code null}.
     * @see ExecutionException
     */
    static Exception convertException(final Throwable e) {
        if (wrapperCause(e) instanceof Exception ex) {
            return ex;
        }

        return e instanceof Exception ex ? ex : new ExecutionException("Future failed", e);
    }

    /**
     * Reads the cause of an asynchronous exception wrapper without masking the observed failure.
     *
     * @param failure the exception to inspect
     * @return the cause, or {@code null} for other failures and missing or inaccessible causes
     */
    static Throwable wrapperCause(final Throwable failure) {
        // A custom wrapper can throw or consume an interrupt on the completing thread.
        return failure instanceof ExecutionException || failure instanceof CompletionException ? ExceptionUtil.diagnosticCause(failure, null) : null;
    }

    /**
     * Attaches previously resolved input failures in order. A cancelled task can return
     * a fresh CancellationException on every get, so one representative is sufficient.
     */
    private static void addSuppressedFailures(final Throwable primary, final List<? extends Throwable> failures) {
        if (!failures.isEmpty()) {
            attachSuppressed(primary, failures.toArray(new Throwable[0]), primary instanceof CancellationException);
        }
    }

    /**
     * Adds distinct failures atomically with other aggregates and ContinuableFuture. Direct
     * exceptions thrown by cancel() are kept intact, including one secondary cancellation
     * even if the first failure is itself a cancellation.
     */
    private static void attachSuppressed(final Throwable primary, final Throwable[] causes, boolean hasCancellation) {
        synchronized (ContinuableFuture.SUPPRESSION_LOCK) {
            final Throwable[] existing = primary.getSuppressed();
            final IdentityHashMap<Throwable, Boolean> seen = new IdentityHashMap<>(existing.length + causes.length + 1);

            seen.put(primary, Boolean.TRUE);

            for (final Throwable item : existing) {
                seen.put(item, Boolean.TRUE);
                hasCancellation |= item instanceof CancellationException;
            }

            for (final Throwable cause : causes) {
                if (hasCancellation && cause instanceof CancellationException) {
                    continue;
                }

                if (seen.put(cause, Boolean.TRUE) == null && !ContinuableFuture.reachesThroughSuppressed(cause, primary)) {
                    hasCancellation |= cause instanceof CancellationException;
                    primary.addSuppressed(cause);
                }
            }
        }
    }

    /**
     * Exposes a non-Exception cause that {@code convertException} must carry in a wrapper. Shared with
     * {@link ContinuableFuture}, which rethrows input failures with the same single-wrapper rule.
     *
     * @param failure the observed failure to inspect; must not be {@code null}.
     * @return the non-null, non-Exception cause of an {@link ExecutionException} or {@link CompletionException},
     *         or {@code failure} itself otherwise.
     */
    static Throwable unwrapErrorCarrier(final Throwable failure) {
        final Throwable cause = wrapperCause(failure);
        return cause != null && !(cause instanceof Exception) ? cause : failure;
    }

    /**
     * Tells whether a completed input can be read on the caller's thread by {@code anyOf}
     * or {@code iterate}. A plain {@link FutureTask}, a library terminal task and the delegates
     * recognized by {@link ContinuableFuture#hasInstantOutcome()} only read stored outcomes.
     * Other inputs, including mapped and delayed futures, can run user code or block in
     * {@code get()} and therefore need a relay thread.
     *
     * @param input the input future; must not be {@code null}
     * @return {@code true} if {@code input} is done and its outcome can be read inline
     */
    static boolean hasInstantOutcome(final Future<?> input) {
        // isDone() first, exactly once, on every input (a ContinuableFuture answers through its own hasInstantOutcome,
        // which also calls isDone() first, wrapper subclasses included): a registration failure raised by a custom
        // isDone() must surface (and be retryable) exactly as it did when every non-CompletableFuture input was
        // classified by isDone() alone.
        return input instanceof ContinuableFuture<?> cf ? cf.hasInstantOutcome() : input.isDone() && ContinuableFuture.hasStandardTaskAccess(input);
    }

}
