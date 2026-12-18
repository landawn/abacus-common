/*
 * Copyright (C) 2016 HaiYang Li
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

import java.util.function.BiPredicate;
import java.util.function.Predicate;

import com.landawn.abacus.exception.RetryExhaustedException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;

/**
 * Retries an operation after selected failures or rejected results, with a fixed delay between
 * attempts. The retry count excludes the first attempt.
 *
 * <p>Use {@link #withFixedDelay(int, long, Predicate)} for failures alone, or
 * {@link #withFixedDelay(int, long, BiPredicate)} to inspect returned values as well.
 * A direct {@link InterruptedException} from the operation ends the loop immediately,
 * restores the current thread's interrupt status and bypasses the predicate.
 * A timeout or an interruption reported by a different task through
 * {@link java.util.concurrent.ExecutionException} is still eligible for retry.</p>
 *
 * <pre>{@code
 * AtomicInteger attempts = new AtomicInteger();
 * Retry<String> retry = Retry.withFixedDelay(2, 0,
 *     (result, ex) -> ex instanceof java.io.IOException || (ex == null && result == null));
 * String data = retry.call(() -> {
 *     int attempt = attempts.incrementAndGet();
 *     if (attempt == 1) {
 *         throw new java.io.IOException("temporarily unavailable");
 *     }
 *     return attempt == 2 ? null : "ready";
 * });
 * // data is "ready" after three attempts.
 * }</pre>
 *
 * <p><b>Thread safety:</b> a {@code Retry} is immutable and holds no per-execution state, so one instance may
 * be shared as a constant and used concurrently. Each {@code run}/{@code call} keeps its own attempt counters
 * on the stack. Whether concurrent execution is <i>safe</i> beyond that depends entirely on the supplied
 * operation and predicates.</p>
 *
 * @param <R> the type of the result returned by the operation to be retried;
 *            use {@code Void} for operations that do not return a value
 * @see Predicate
 * @see BiPredicate
 * @see RetryExhaustedException
 */
@SuppressWarnings("java:S1192")
public final class Retry<R> {

    // Successful first attempts should not have to initialize a logging backend.
    private static final class RetryLog {
        static final Logger LOGGER = LoggerFactory.getLogger(Retry.class);
    }

    private final int retryTimes;

    private final long retryIntervalInMillis;

    private final Predicate<? super Exception> retryCondition;

    private final BiPredicate<? super R, ? super Exception> retryCondition2;

    /**
     * Creates a retry policy. Exactly one retry predicate is normally non-{@code null}.
     *
     * @param retryTimes the maximum number of additional attempts
     * @param retryIntervalInMillis the fixed delay between attempts, in milliseconds
     * @param retryCondition the exception-only predicate, or {@code null}
     * @param retryCondition2 the result/exception predicate, or {@code null}
     */
    Retry(final int retryTimes, final long retryIntervalInMillis, final Predicate<? super Exception> retryCondition,
            final BiPredicate<? super R, ? super Exception> retryCondition2) {

        this.retryTimes = retryTimes;
        this.retryIntervalInMillis = retryIntervalInMillis;
        this.retryCondition = retryCondition;
        this.retryCondition2 = retryCondition2;
    }

    /**
     * Creates a policy that retries an operation when the exception predicate returns
     * {@code true} and attempts remain. A direct {@link InterruptedException} always stops
     * the operation. Use {@link #withFixedDelay(int, long, BiPredicate)} to inspect results too.
     *
     * <p>Between retry attempts, the thread will sleep for the specified interval. If {@code retryIntervalInMillis} is 0,
     * retries will be executed immediately without delay.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * AtomicInteger attempts = new AtomicInteger();
     * Retry<Void> retry = Retry.withFixedDelay(1, 0, e -> e instanceof java.io.IOException);
     * retry.run(() -> {
     *     if (attempts.incrementAndGet() == 1) {
     *         throw new java.io.IOException("busy");
     *     }
     * });
     * // attempts.get() is 2.
     * }</pre>
     *
     * @param <T> the type of the result returned by the operation to be retried; use {@code Void} for operations
     *            that do not return a value. It is not referenced by {@code retryCondition}.
     * @param retryTimes the maximum number of times to retry the operation if it fails. Must be non-negative. A value of 0 means no retries.
     * @param retryIntervalInMillis the interval in milliseconds to wait between retries. Must be non-negative. A value of 0 means no delay between retries.
     * @param retryCondition tests an eligible exception when another attempt is available
     * @return a new {@code Retry} instance configured with the specified parameters.
     * @throws IllegalArgumentException if {@code retryTimes} or {@code retryIntervalInMillis} is negative, or if
     *         {@code retryCondition} is {@code null}.
     */
    public static <T> Retry<T> withFixedDelay(final int retryTimes, final long retryIntervalInMillis, final Predicate<? super Exception> retryCondition)
            throws IllegalArgumentException {
        N.checkArgNotNegative(retryTimes, cs.retryTimes);
        N.checkArgNotNegative(retryIntervalInMillis, cs.retryIntervalInMillis);
        N.checkArgNotNull(retryCondition, cs.retryCondition);

        return new Retry<>(retryTimes, retryIntervalInMillis, retryCondition, null);
    }

    /**
     * Creates a policy that can reject a returned value or retry after an exception.
     * A direct {@link InterruptedException} stops the operation without invoking the predicate.
     *
     * <p>Between retry attempts, the thread will sleep for the specified interval. If {@code retryIntervalInMillis} is 0,
     * retries will be executed immediately without delay.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Retry a transient status once. A real call can also time out.
     * Queue<Integer> replies = new ArrayDeque<>(List.of(503, 200));
     * Retry<Integer> retry = Retry.withFixedDelay(1, 0, (status, ex) ->
     *     Integer.valueOf(503).equals(status) || ex instanceof java.net.SocketTimeoutException);
     * int status = retry.call(replies::remove);   // 200
     * }</pre>
     *
     * @param <T> the type of the result returned by the operation to be retried.
     * @param retryTimes the maximum number of times to retry the operation if it fails or returns an unsatisfactory result. Must be non-negative. A value of 0 means no retries.
     * @param retryIntervalInMillis the interval in milliseconds to wait between retries. Must be non-negative. A value of 0 means no delay between retries.
     * @param retryCondition a non-null predicate returning {@code true} to retry. It receives
     *        {@code (result, null)} for every successful call, including the last, and
     *        {@code (null, exception)} for eligible failures only when another attempt is available.
     *        A successful {@link #run(Throwables.Runnable)} skips the predicate.
     * @return a new {@code Retry<T>} instance configured with the specified parameters.
     * @throws IllegalArgumentException if {@code retryTimes} or {@code retryIntervalInMillis} is negative, or if
     *         {@code retryCondition} is {@code null}.
     */
    public static <T> Retry<T> withFixedDelay(final int retryTimes, final long retryIntervalInMillis,
            final BiPredicate<? super T, ? super Exception> retryCondition) throws IllegalArgumentException {
        N.checkArgNotNegative(retryTimes, cs.retryTimes);
        N.checkArgNotNegative(retryIntervalInMillis, cs.retryIntervalInMillis);
        N.checkArgNotNull(retryCondition, cs.retryCondition);

        return new Retry<>(retryTimes, retryIntervalInMillis, null, retryCondition);
    }

    /**
     * Executes the specified runnable operation and retries it if it fails according to the
     * configured retry conditions.
     *
     * <p>When an attempt fails and retries remain, the exception predicate receives the
     * failure. A result-aware predicate receives {@code (null, failure)}. A successful command
     * returns immediately. A rejected failure or a final failure is rethrown unchanged.</p>
     *
     * <p>If {@code command} throws {@link InterruptedException}, the exception is rethrown
     * immediately, the current thread's interrupted status is restored and the predicate is skipped.</p>
     *
     * <p><b>Interruption:</b> the delay between attempts is interruptible. If the calling thread is
     * interrupted before or during a delay, no further attempt is started, the thread's interrupted
     * status is left set, and the last exception thrown by {@code command} is rethrown with the
     * {@link InterruptedException} attached to it as a suppressed exception. A cancelled caller
     * therefore never has to wait out the remaining {@code retryTimes * retryIntervalInMillis}.</p>
     *
     * <p>If {@code retryTimes} is 0, the operation is executed exactly once without any retries,
     * and the retry predicates are not evaluated.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Queue<String> replies = new ArrayDeque<>(List.of("busy", "ready"));
     * Retry<Void> retry = Retry.withFixedDelay(1, 0, e -> e instanceof java.io.IOException);
     * retry.run(() -> {
     *     if ("busy".equals(replies.remove())) {
     *         throw new java.io.IOException("busy");
     *     }
     * });
     * }</pre>
     *
     * @param command the runnable operation to execute
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws InterruptedException if the command throws it directly
     * @throws RuntimeException if a configured retry predicate throws a runtime exception; predicate
     *         failures are propagated immediately, with the operation's own exception attached to them as a
     *         suppressed exception so it is not lost
     * @throws Exception the exception thrown by {@code command} if the retry condition is not satisfied,
     *                   or the last exception thrown if all retry attempts are exhausted (or if the
     *                   thread was interrupted before the retries were exhausted).
     */
    public void run(final Throwables.Runnable<? extends Exception> command) throws IllegalArgumentException, RuntimeException, Exception {
        N.checkArgNotNull(command, cs.command);

        for (int retriedTimes = 0;; retriedTimes++) {
            try {
                command.run();
                return;
            } catch (final Exception failure) {
                if (!shouldRetryAfter(retriedTimes, failure)) {
                    throw failure;
                }

                beforeRetry(retriedTimes + 1, failure);
            }
        }
    }

    // Both entry points keep the most recent operation failure primary on cancellation.
    // A result-only loop has no failure to attach the interruption to.
    private void beforeRetry(final int attempt, final Exception lastException) throws Exception {
        final InterruptedException interrupted = awaitBeforeRetry();

        if (interrupted != null) {
            if (lastException == null) {
                throw interrupted;
            }

            lastException.addSuppressed(interrupted);
            throw lastException;
        }

        final Logger logger = RetryLog.LOGGER;
        if (logger.isDebugEnabled()) {
            logger.debug("Starting retry attempt {} of {}", attempt, retryTimes);
        }
    }

    // Blocking operations clear the interrupt flag before throwing. Looking at the flag
    // only during the retry delay can therefore restart a task after Future.cancel(true).
    private boolean shouldRetryAfter(final int retriedTimes, final Exception operationFailure) throws RuntimeException {
        if (operationFailure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            return false;
        }

        // A predicate failure must never replace a final operation failure.
        if (retriedTimes >= retryTimes) {
            return false;
        }

        try {
            return (retryCondition != null && retryCondition.test(operationFailure))
                    || (retryCondition2 != null && retryCondition2.test(null, operationFailure));
        } catch (final RuntimeException | Error predicateFailure) {
            if (predicateFailure != operationFailure) {
                predicateFailure.addSuppressed(operationFailure);
            }

            throw predicateFailure;
        }
    }

    // Keep the predicate failure primary and retain an earlier operation failure
    // as context, just as for an exception predicate.
    private boolean shouldRetryResult(final R result, final Exception lastException) throws RuntimeException {
        try {
            return retryCondition2 != null && retryCondition2.test(result, null);
        } catch (final RuntimeException | Error predicateFailure) {
            // Self-suppression throws: a predicate is free to rethrow the operation's own exception.
            if (lastException != null && predicateFailure != lastException) {
                predicateFailure.addSuppressed(lastException);
            }

            throw predicateFailure;
        }
    }

    /**
     * Waits {@code retryIntervalInMillis} before the next attempt, and reports whether the retry loop
     * must stop because the calling thread was interrupted.
     *
     * <p>This deliberately does <i>not</i> use an uninterruptible sleep. Swallowing the interrupt made a
     * retry loop uncancellable: an already-interrupted thread still slept out every remaining attempt,
     * so cancelling a task with {@code retryTimes = 5, retryIntervalInMillis = 2000} left the caller
     * waiting ten seconds for the task to notice. The interrupted status is always left set for the
     * caller, whether it was already set on entry or raised by {@link Thread#sleep(long)} (which clears
     * it before throwing).</p>
     *
     * <p>The status is also checked when the interval is 0, so that a zero-delay retry loop is
     * cancellable too.</p>
     *
     * @return the {@link InterruptedException} that ended the wait, or {@code null} if the caller
     *         should proceed with the next attempt
     */
    private InterruptedException awaitBeforeRetry() {
        if (Thread.currentThread().isInterrupted()) {
            // Already interrupted: do not start another attempt. isInterrupted() does not clear the flag,
            // so nothing needs restoring here.
            return new InterruptedException("Retry abandoned: the thread was already interrupted");
        }

        if (retryIntervalInMillis > 0) {
            try {
                Thread.sleep(retryIntervalInMillis);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt(); // Thread.sleep clears the flag; put it back for the caller.
                return e;
            }
        }

        return null;
    }

    /**
     * Executes the specified callable operation and retries it if it fails or returns an
     * unsatisfactory result according to the configured retry conditions.
     *
     * <p>With retries remaining, a failure is passed to the exception predicate or to
     * the result-aware predicate as {@code (null, exception)}. An {@link InterruptedException}
     * thrown directly by the operation always bypasses both predicates and is rethrown
     * with the thread's interrupted status restored.</p>
     *
     * <p>A result-aware predicate receives {@code (result, null)} after every successful
     * invocation, including the final one. Its answer determines whether to return or reject
     * the result.</p>
     * <p>If the condition is not satisfied the exception is rethrown (or the result returned)
     * immediately. Otherwise the thread sleeps for {@code retryIntervalInMillis} milliseconds
     * (if positive) and the operation is attempted again, up to {@code retryTimes} additional
     * times.</p>
     *
     * <p>A final exception is rethrown unchanged. If the predicate rejects the final result,
     * {@link RetryExhaustedException} reports the number of attempts. The exception omits
     * the rejected value, which may be large or sensitive. The most recent operation failure,
     * if any, is attached as a suppressed exception.</p>
     *
     * <p>If interrupted while waiting between attempts, the thread keeps its interrupted
     * status. If an earlier attempt threw an exception, the most recent such failure is
     * rethrown with the interruption suppressed. Otherwise the interruption itself is thrown.</p>
     *
     * <p>If {@code retryTimes} is 0, the operation is executed exactly once without any retries,
     * and its result is still checked by the result predicate. A rejected result throws
     * {@link RetryExhaustedException}; an operation exception is rethrown directly without evaluating
     * an exception predicate.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Queue<String> replies = new ArrayDeque<>(List.of("pending", "ready"));
     * Retry<String> retry = Retry.withFixedDelay(2, 0, (value, ex) -> "pending".equals(value));
     * String result = retry.call(replies::remove);  // "ready"
     * }</pre>
     *
     * @param callable the callable operation to execute
     * @return the result of the first invocation whose outcome does not satisfy the retry condition.
     * @throws IllegalArgumentException if {@code callable} is {@code null}.
     * @throws InterruptedException if thrown directly by {@code callable}, or if interrupted
     *         between attempts without an earlier exception to carry the interruption
     * @throws RetryExhaustedException if the result predicate rejects the final result
     * @throws RuntimeException if a configured retry predicate itself throws a runtime exception. Predicate failures
     *                          are propagated immediately and do not trigger another operation attempt; the
     *                          operation's own exception, if any, is attached to them as a suppressed exception.
     *                          That attachment mutates the instance the predicate threw, so a predicate must
     *                          throw a fresh exception rather than a shared or cached one, whose suppressed
     *                          list would otherwise grow by one entry on every call.
     * @throws Exception the exception thrown by {@code callable} if the retry condition is not
     *                   satisfied, or the last exception thrown if all retry attempts are exhausted
     *                   (or if the thread was interrupted before the retries were exhausted).
     */
    public R call(final java.util.concurrent.Callable<? extends R> callable)
            throws IllegalArgumentException, InterruptedException, RetryExhaustedException, RuntimeException, Exception {
        N.checkArgNotNull(callable, cs.callable);

        Exception lastException = null;

        for (int retriedTimes = 0;; retriedTimes++) {
            if (retriedTimes > 0) {
                beforeRetry(retriedTimes, lastException);
            }

            R result;

            try {
                result = callable.call();
            } catch (final Exception e) {
                if (!shouldRetryAfter(retriedTimes, e)) {
                    throw e;
                }

                lastException = e;
                continue;
            }

            // Keep predicate failures outside the operation's catch. Even the final
            // successful invocation needs this check before its value can be returned.
            if (!shouldRetryResult(result, lastException)) {
                return result;
            }

            if (retriedTimes >= retryTimes) {
                // Keep potentially large or sensitive rejected values out of the exception.
                final RetryExhaustedException exhausted = new RetryExhaustedException(
                        "The final result still matched the retry condition after " + (retryTimes + 1L) + " attempts (" + retryTimes + " retries)",
                        retryTimes + 1L, retryTimes);

                // Earlier failures are history. They did not cause the result to be rejected.
                if (lastException != null) {
                    exhausted.addSuppressed(lastException);
                }

                throw exhausted;
            }

            // Release the rejected result before sleeping or invoking the next attempt so it can be reclaimed.
            result = null;
        }
    }

}
