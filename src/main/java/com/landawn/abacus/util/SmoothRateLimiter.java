/*
 * Copyright (C) 2012 The Guava Authors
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

import static java.lang.Math.min;
import static java.util.concurrent.TimeUnit.SECONDS;

import java.util.concurrent.TimeUnit;

/**
 * Abstract base class for smooth rate-limiter implementations that manage stored permits
 * and throttling time calculations. Two concrete subclasses are provided:
 * {@link SmoothBursty} for a bursty rate limiter that gives out stored permits with zero
 * throttling, and {@link SmoothWarmingUp} for a warming-up rate limiter that increases
 * throughput gradually from a cold start.
 *
 * <p>The limiter tracks a "next free ticket" time rather than the last granted time. The size of a
 * request adds no extra delay to that same request, although an existing scheduling debt can still
 * make it wait; its permit cost instead delays subsequent requests. Stored permits accumulate during
 * idle periods up to {@code maxPermits}.</p>
 *
 * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
 */
abstract class SmoothRateLimiter extends RateLimiter {
    /*
     * How is the RateLimiter designed, and why?
     *
     * The primary feature of a RateLimiter is its "stable rate", the maximum rate that should
     * allow at normal conditions. This is enforced by "throttling" incoming requests as needed, i.e.,
     * compute, for an incoming request, the appropriate throttle time, and make the calling thread
     * wait as much.
     *
     * The simplest way to maintain a rate of QPS is to keep the timestamp of the last granted
     * request, and ensure that (1/QPS) seconds have elapsed since then. For example, for a rate of
     * QPS=5 (5 tokens per second), if we ensure that a request isn't granted earlier than 200ms after
     * the last one, then we achieve the intended rate. If a request comes and the last request was
     * granted only 100ms ago, then we wait for another 100ms. At this rate, serving 15 fresh permits
     * (i.e., for an acquire(15) request) naturally takes 3 seconds.
     *
     * It is important to realize that such a RateLimiter has a very superficial memory of the past:
     * it only remembers the last request. What if the RateLimiter was unused for a long period of
     * time, then a request arrived and was immediately granted? This RateLimiter would immediately
     * forget about that past underutilization. This may result in either underutilization or
     * overflow, depending on the real world consequences of not using the expected rate.
     *
     * Past underutilization could mean that excess resources are available. Then, the RateLimiter
     * should speed up for a while, to take advantage of these resources. This is important when the
     * rate is applied to networking (limiting bandwidth), where past underutilization typically
     * translates to "almost empty buffers", which can be filled immediately.
     *
     * On the other hand, past underutilization could mean that "the server responsible for handling
     * the request has become less ready for future requests", i.e., its caches become stale, and
     * requests become more likely to trigger expensive operations (a more extreme case of this
     * example is when a server has just booted, and it is mostly busy with getting itself up to
     * speed).
     *
     * To deal with such scenarios, we add an extra dimension, that of "past underutilization",
     * modeled by "storedPermits" variable. This variable is zero when there is no underutilization,
     * and it can grow up to maxStoredPermits, for sufficiently large underutilization. So, the
     * requested permits, by an invocation acquire(permits), are served from:
     *
     * - stored permits (if available)
     *
     * - fresh permits (for any remaining permits)
     *
     * How this works is best explained with an example:
     *
     * For a RateLimiter that produces 1 token per second, every second that goes by with the
     * RateLimiter being unused, we increase storedPermits by 1. Say we leave the RateLimiter unused
     * for 10 seconds (i.e., we expected a request at time X, but we are at time X + 10 seconds before
     * a request actually arrives; this is also related to the point made in the last paragraph), thus
     * storedPermits becomes 10.0 (assuming maxStoredPermits &gt;= 10.0). At that point, a request of
     * acquire(3) arrives. We serve this request out of storedPermits, and reduce that to 7.0 (how
     * this is translated to throttling time is discussed later). Immediately after, assume that an
     * acquire(10) request arriving. We serve the request partly from storedPermits, using all the
     * remaining 7.0 permits, and the remaining 3.0, we serve them by fresh permits produced by the
     * rate limiter.
     *
     * We already know how much time it takes to serve 3 fresh permits: if the rate is
     * "1 token per second", then this will take 3 seconds. But what does it mean to serve 7 stored
     * permits? As explained above, there is no unique answer. If we are primarily interested to deal
     * with underutilization, then we want stored permits to be given out /faster/ than fresh ones,
     * because underutilization = free resources for the taking. If we are primarily interested to
     * deal with overflow, then stored permits could be given out /slower/ than fresh ones. Thus, we
     * require a (different in each case) function that translates storedPermits to throttling time.
     *
     * This role is played by addStoredPermitsWaitTime(double storedPermits, double permitsToTake). The
     * underlying model is a continuous function mapping storedPermits (from 0.0 to maxStoredPermits)
     * onto the 1/rate (i.e., intervals) that is effective at the given storedPermits. "storedPermits"
     * essentially measure unused time; we spend unused time buying/storing permits. Rate is
     * "permits / time", thus "1 / rate = time / permits". Thus, "1/rate" (time / permits) times
     * "permits" gives time, i.e., integrals on this function (which is what addStoredPermitsWaitTime()
     * computes) correspond to minimum intervals between subsequent requests, for the specified number
     * of requested permits.
     *
     * Here is an example of addStoredPermitsWaitTime: If storedPermits == 10.0, and we want 3 permits,
     * we take them from storedPermits, reducing them to 7.0, and compute the throttling for these as
     * a call to addStoredPermitsWaitTime(storedPermits = 10.0, permitsToTake = 3.0), which will
     * evaluate the integral of the function from 7.0 to 10.0.
     *
     * Using integrals guarantees that the effect of a single acquire(3) is equivalent to {
     * acquire(1); acquire(1); acquire(1); }, or { acquire(2); acquire(1); }, etc, since the integral
     * of the function in [7.0, 10.0] is equivalent to the sum of the integrals of [7.0, 8.0], [8.0,
     * 9.0], [9.0, 10.0] (and so on), no matter what the function is. This guarantees that we handle
     * correctly requests of varying weight (permits), /no matter/ what the actual function is - so we
     * can tweak the latter freely. (The only requirement is that we can compute its
     * integrals).
     *
     * Note well that if, for this function, we chose a horizontal line, at height of exactly (1/QPS),
     * then the effect of the function is non-existent: we serve storedPermits at exactly the same
     * cost as fresh ones (1/QPS is the cost for each). We use this trick later.
     *
     * If we pick a function that goes /below/ that horizontal line, it means that we reduce the area
     * of the function, thus time. Thus, the RateLimiter becomes /faster/ after a period of
     * underutilization. If, on the other hand, we pick a function that goes /above/ that horizontal
     * line, then it means that the area (time) is increased, thus storedPermits are more costly than
     * fresh permits, thus the RateLimiter becomes /slower/ after a period of underutilization.
     *
     * Last, but not least: consider a RateLimiter with a rate of 1 permit per second, currently
     * completely unused, and an expensive acquire(100) request comes. It would be nonsensical to just
     * wait for 100 seconds, and /then/ start the actual task. Why wait without doing anything? A much
     * better approach is to /allow/ the request right away (as if it was an acquire(1) request
     * instead), and postpone /subsequent/ requests as needed. In this version, we allow starting the
     * task immediately, and postpone by 100 seconds future requests, thus we allow for work to get
     * done in the meantime instead of waiting idly.
     *
     * This has important consequences: it means that the RateLimiter doesn't remember the time of the
     * _last_ request, but it remembers the (expected) time of the _next_ request. This also enables
     * us to tell immediately (see tryAcquire(timeout)) whether a particular timeout is enough to get
     * us to the point of the next scheduling time, since we always maintain that. And what we mean by
     * "an unused RateLimiter" is also defined by that notion: when we observe that the
     * "expected arrival time of the next request" is actually in the past, then the difference (now -
     * past) is the amount of time that the RateLimiter was formally unused, and it is that amount of
     * time which we translate to storedPermits. (We increase storedPermits with the amount of permits
     * that would have been produced in that idle time). So, if rate == 1 permit per second, and
     * arrivals come exactly one second after the previous, then storedPermits is _never_ increased --
     * we would only increase it for arrivals _later_ than the expected one second.
     */

    /**
     * This implements the following function where coldInterval = coldFactor * stableInterval.
     *
     * <pre>{@code
     *          ^ throttling
     *          |
     *    cold  +                  /
     * interval |                 /.
     *          |                / .
     *          |               /  .   ← "warmup period" is the area of the trapezoid between
     *          |              /   .     thresholdPermits and maxPermits
     *          |             /    .
     *          |            /     .
     *          |           /      .
     *   stable +----------/  WARM .
     * interval |          .   UP  .
     *          |          . PERIOD.
     *          |          .       .
     *        0 +----------+-------+--------------→ storedPermits
     *          0 thresholdPermits maxPermits
     * }</pre>
     *
     * <p>Before going into the details of this particular function, let's keep in mind the basics:</p>
     *
     * <ol>
     *   <li>The state of the RateLimiter (storedPermits) is a vertical line in this figure.</li>
     *   <li>When the RateLimiter is not used, this goes right (up to maxPermits).</li>
     *   <li>When the RateLimiter is used, this goes left (down to zero), since if we have
     *       storedPermits, we serve from those first.</li>
     *   <li>When _unused_, we go right at a constant rate! The rate at which we move to the right is
     *       chosen as maxPermits / warmupPeriod. This ensures that the time it takes to go from 0 to
     *       maxPermits is equal to warmupPeriod.</li>
     *   <li>When _used_, the time it takes, as explained in the introductory class note, is equal to
     *       the integral of our function, between X permits and X-K permits, assuming we want to
     *       spend K saved permits.</li>
     * </ol>
     *
     * <p>In summary, the time it takes to move to the left (spend K permits), is equal to the area of
     * the function of width == K.</p>
     *
     * <p>Assuming we have saturated demand, the time to go from maxPermits to thresholdPermits is
     * equal to warmupPeriod. And the time to go from thresholdPermits to 0 is warmupPeriod/2. (The
     * reason that this is warmupPeriod/2 is to maintain the behavior of the original implementation
     * where coldFactor was hard coded as 3.)</p>
     *
     * <p>It remains to calculate thresholdPermits and maxPermits.</p>
     *
     * <ul>
     *   <li>The time to go from thresholdPermits to 0 is equal to the integral of the function
     *       between 0 and thresholdPermits. This is thresholdPermits * stableIntervals. By (5) it is
     *       also equal to warmupPeriod/2. Therefore
     *       <blockquote>
     *       thresholdPermits = 0.5 * warmupPeriod / stableInterval
     *       </blockquote>
     *   </li>
     *   <li>The time to go from maxPermits to thresholdPermits is equal to the integral of the
     *       function between thresholdPermits and maxPermits. This is the area of the pictured
     *       trapezoid, and it is equal to 0.5 * (stableInterval + coldInterval) * (maxPermits -
     *       thresholdPermits). It is also equal to warmupPeriod, so
     *       <blockquote>
     *       maxPermits = thresholdPermits + 2 * warmupPeriod / (stableInterval + coldInterval)
     *       </blockquote>
     *   </li>
     * </ul>
     */
    static final class SmoothWarmingUp extends SmoothRateLimiter {

        /** The warmup period in microseconds. */
        private final long warmupPeriodMicros;

        /** The slope of the line from the stable interval at thresholdPermits to the cold interval at maxPermits. */
        private double slope;

        /** The cold interval in microseconds corresponding to the current rate. */
        private double coldIntervalMicros;

        /** The threshold permits. */
        private double thresholdPermits;

        /** The cold factor. */
        private final double coldFactor;

        /**
         * Constructs a {@code SmoothWarmingUp} rate limiter.
         *
         * @param stopwatch     the stopwatch used to measure elapsed time
         * @param warmupPeriod  the duration of the warmup period; must be non-negative
         * @param timeUnit      the time unit of {@code warmupPeriod}; must not be {@code null}
         * @param coldFactor    the ratio of the cold interval to the stable interval; must be positive and finite
         * @throws IllegalArgumentException if {@code stopwatch} or {@code timeUnit} is {@code null},
         *         if {@code warmupPeriod} is negative, or if {@code coldFactor} is not positive and finite
         */
        SmoothWarmingUp(final SleepingStopwatch stopwatch, final long warmupPeriod, final TimeUnit timeUnit, final double coldFactor)
                throws IllegalArgumentException {
            super(stopwatch);
            N.checkArgument(warmupPeriod >= 0, "warmupPeriod must not be negative: %s", warmupPeriod);
            N.checkArgNotNull(timeUnit, cs.timeUnit);
            N.checkArgument(coldFactor > 0.0 && Double.isFinite(coldFactor), "coldFactor must be positive and finite: %s", coldFactor);
            warmupPeriodMicros = timeUnit.toMicros(warmupPeriod);
            this.coldFactor = coldFactor;
        }

        /**
         * Recalculates {@code thresholdPermits}, {@code maxPermits}, {@code slope}, and
         * {@code storedPermits} whenever the rate changes.
         *
         * @param permitsPerSecond    the new target rate in permits per second
         * @param stableIntervalMicros the stable interval corresponding to the new rate, in microseconds
         */
        @Override
        void doSetRate(final double permitsPerSecond, final double stableIntervalMicros) {
            final double oldMaxPermits = maxPermits;
            final double coldIntervalMicros = stableIntervalMicros * coldFactor;
            this.coldIntervalMicros = coldIntervalMicros;
            if (warmupPeriodMicros == 0L) {
                // Avoid 0.0 / 0.0 == NaN when permitsPerSecond is Double.POSITIVE_INFINITY (stableIntervalMicros == 0.0).
                thresholdPermits = 0.0;
                maxPermits = 0.0;
            } else {
                thresholdPermits = 0.5 * warmupPeriodMicros / stableIntervalMicros;
                final double intervalSum = stableIntervalMicros + coldIntervalMicros;
                // Avoid premature overflow to +Infinity when two large finite intervals sum past Double.MAX_VALUE.
                final double rampDelta = (Double.isInfinite(intervalSum) && Double.isFinite(stableIntervalMicros) && Double.isFinite(coldIntervalMicros))
                        ? (warmupPeriodMicros / (0.5 * stableIntervalMicros + 0.5 * coldIntervalMicros))
                        : (2.0 * warmupPeriodMicros / intervalSum);
                maxPermits = thresholdPermits + rampDelta;
            }
            final double rampPermits = maxPermits - thresholdPermits;
            // Avoid 0.0 / 0.0 (e.g., warmupPeriodMicros == 0 or coldFactor == 1.0 with infinite interval) and NaN / 0.0.
            slope = (rampPermits > 0.0 && Double.isFinite(rampPermits) && Double.isFinite(coldIntervalMicros))
                    ? (coldIntervalMicros - stableIntervalMicros) / rampPermits
                    : 0.0;
            if (oldMaxPermits == Double.POSITIVE_INFINITY) { // NOSONAR
                // if we don't special-case this, we would get storedPermits == NaN, below
                storedPermits = 0.0;
            } else {
                storedPermits = (oldMaxPermits == 0.0) ? maxPermits // initial state is cold // NOSONAR
                        : rescaleStoredPermits(storedPermits, oldMaxPermits, maxPermits);
            }
        }

        /**
         * Adds the throttling debt for consuming {@code permitsToTake} permits from stored permits,
         * integrating over the trapezoidal region of the warmup function.
         *
         * @param storedPermits  the current number of stored permits before consumption
         * @param permitsToTake  the number of stored permits to consume
         */
        @Override
        void addStoredPermitsWaitTime(final double storedPermits, double permitsToTake) {
            final double availablePermitsAboveThreshold = storedPermits - thresholdPermits;

            // measuring the integral on the right part of the function (the climbing line)
            if (availablePermitsAboveThreshold > 0.0) {
                final double permitsAboveThresholdToTake = min(availablePermitsAboveThreshold, permitsToTake);
                final double highInterval = permitsToTime(availablePermitsAboveThreshold);
                final double lowInterval = permitsToTime(availablePermitsAboveThreshold - permitsAboveThresholdToTake);
                final double length = highInterval + lowInterval;
                // Halve before summing only if the sum of two finite endpoint intervals overflows Double.MAX_VALUE.
                final double meanInterval = Double.isInfinite(length) ? (0.5 * highInterval + 0.5 * lowInterval) : (length / 2.0);
                addWaitMicros(permitsAboveThresholdToTake * meanInterval);
                permitsToTake -= permitsAboveThresholdToTake;
            }
            // measuring the integral on the left part of the function (the horizontal line)
            addWaitMicros(stableIntervalMicros * permitsToTake);
        }

        /**
         * Returns the throttling interval (in microseconds per permit) on the climbing segment of the warmup
         * function, at a point {@code permits} permits <b>above</b> {@code thresholdPermits}; the value is
         * interpolated linearly from {@code stableIntervalMicros} at {@code 0} to the cold interval at
         * {@code maxPermits - thresholdPermits}.
         *
         * @param permits the number of stored permits above {@code thresholdPermits} at which to evaluate the interval
         * @return the throttling interval in microseconds per permit at that point on the ramp
         */
        private double permitsToTime(final double permits) {
            final double rampPermits = maxPermits - thresholdPermits;
            if (permits == 0.0 || coldIntervalMicros == stableIntervalMicros || !(rampPermits > 0.0 && Double.isFinite(rampPermits))) { // NOSONAR
                return stableIntervalMicros;
            }
            final double absSlope = Math.abs(slope);
            if (!(absSlope >= Double.MIN_NORMAL && absSlope <= Double.MAX_VALUE)) {
                // When slope overflows Double.MAX_VALUE or underflows below Double.MIN_NORMAL,
                // ratio interpolation stays well-conditioned and avoids 0*Inf or lost warmup ramp.
                return stableIntervalMicros + (permits / rampPermits) * (coldIntervalMicros - stableIntervalMicros);
            }
            return stableIntervalMicros + permits * slope;
        }

        /**
         * Returns the microseconds per permit during the cooldown (idle accumulation) phase.
         * Stored permits are accumulated at a rate of {@code maxPermits / warmupPeriodMicros}
         * permits per microsecond, so the inverse is the cooldown interval.
         *
         * @return the cooldown interval in microseconds per permit
         */
        @Override
        double coolDownIntervalMicros() {
            return warmupPeriodMicros == 0L ? stableIntervalMicros : warmupPeriodMicros / maxPermits;
        }
    }

    /**
     * This implements a "bursty" RateLimiter, where storedPermits are translated to zero throttling.
     * The maximum number of permits that can be saved (when the RateLimiter is unused) is defined in
     * terms of time, in this sense: if a RateLimiter is 2qps, and this time is specified as 10
     * seconds, we can save up to 2 * 10 = 20 permits.
     */
    static final class SmoothBursty extends SmoothRateLimiter {

        /** The maximum number of seconds' worth of permits that can accumulate while the limiter is idle. */
        final double maxBurstSeconds;

        /**
         * Constructs a {@code SmoothBursty} rate limiter.
         *
         * @param stopwatch       the stopwatch used to measure elapsed time
         * @param maxBurstSeconds the maximum number of seconds' worth of permits that can be saved
         *                        while the limiter is idle; must be &gt;= 0.0
         * @throws IllegalArgumentException if {@code stopwatch} is {@code null}, or if {@code maxBurstSeconds} is negative or NaN
         */
        SmoothBursty(final SleepingStopwatch stopwatch, final double maxBurstSeconds) throws IllegalArgumentException {
            super(stopwatch);
            N.checkArgument(maxBurstSeconds >= 0.0, "maxBurstSeconds must not be negative: %s", maxBurstSeconds);
            this.maxBurstSeconds = maxBurstSeconds;
        }

        /**
         * Recalculates {@code maxPermits} and {@code storedPermits} whenever the rate changes.
         *
         * @param permitsPerSecond     the new target rate in permits per second
         * @param stableIntervalMicros the stable interval corresponding to the new rate, in microseconds
         *                             (unused by this implementation)
         */
        @Override
        void doSetRate(final double permitsPerSecond, final double stableIntervalMicros) {
            final double oldMaxPermits = maxPermits;
            maxPermits = maxBurstSeconds == 0.0 ? 0.0 : maxBurstSeconds * permitsPerSecond; // NOSONAR - avoid 0.0 * Infinity == NaN
            if (oldMaxPermits == Double.POSITIVE_INFINITY) { // NOSONAR
                // if we don't special-case this, we would get storedPermits == NaN, below
                storedPermits = maxPermits;
            } else {
                storedPermits = (oldMaxPermits == 0.0) ? 0.0 // initial state // NOSONAR
                        : rescaleStoredPermits(storedPermits, oldMaxPermits, maxPermits);
            }
        }

        /**
         * Adds no debt because stored permits in a bursty limiter are given out at no throttling cost.
         *
         * @param storedPermits the current number of stored permits (unused)
         * @param permitsToTake the number of stored permits to consume (unused)
         */
        @Override
        void addStoredPermitsWaitTime(final double storedPermits, final double permitsToTake) {
            // Stored burst permits carry no debt.
        }

        /**
         * Returns the stable interval as the cooldown interval, meaning that stored permits
         * accumulate at the same rate as they are consumed at the stable rate.
         *
         * @return the stable interval in microseconds per permit
         */
        @Override
        double coolDownIntervalMicros() {
            return stableIntervalMicros;
        }
    }

    /**
     * Rescales a permit store while preserving its fraction of the previous capacity.
     * Full stores and unchanged capacities have exact answers. Other finite products retain
     * their original rounding unless overflow or underflow requires dividing first.
     *
     * @param storedPermits the current store, no greater than the previous capacity
     * @param oldMaxPermits the previous capacity
     * @param maxPermits the new capacity
     * @return the store scaled to the new capacity
     */
    private static double rescaleStoredPermits(final double storedPermits, final double oldMaxPermits, final double maxPermits) {
        if (storedPermits == 0.0 || maxPermits == 0.0) { // NOSONAR - avoid 0.0 * Infinity == NaN
            return 0.0;
        }

        // Multiplying and dividing even by the same value can move a full store past
        // capacity (0.1 * 3 / 0.1) or leave a spurious fraction after spending it.
        if (storedPermits == oldMaxPermits) { // NOSONAR - exact state, not a proximity check
            return maxPermits;
        }

        if (maxPermits == oldMaxPermits) { // NOSONAR
            return storedPermits;
        }

        final double product = storedPermits * maxPermits;

        if ((product < Double.MIN_NORMAL || product == Double.POSITIVE_INFINITY) && Double.isFinite(maxPermits)) {
            // Callers handle zero and infinite old capacities, so the ratio is finite and at most one.
            return (storedPermits / oldMaxPermits) * maxPermits;
        }

        return product / oldMaxPermits;
    }

    /**
     * The currently stored permits.
     */
    double storedPermits;

    /**
     * The maximum number of stored permits.
     */
    double maxPermits;

    /**
     * The interval between two unit requests, at our stable rate. E.g., a stable rate of 5 permits
     * per second has a stable interval of 200ms.
     */
    double stableIntervalMicros;

    /**
     * The time when the next request (no matter its size) will be granted. After granting a request,
     * this is pushed further in the future. Large requests push this further than small requests.
     */
    private long nextFreeTicketMicros = 0L; // could be either in the past or future

    // Together these retain a fraction in [0, 1); compensation prevents tiny later costs from
    // disappearing. The high component alone may equal one when the low component is negative.
    private double fractionalMicros;
    private double fractionalMicrosLow;

    /**
     * Constructs a {@code SmoothRateLimiter} backed by the given stopwatch.
     *
     * @param stopwatch the stopwatch used to measure elapsed time
     * @throws IllegalArgumentException if {@code stopwatch} is {@code null}
     */
    private SmoothRateLimiter(final SleepingStopwatch stopwatch) throws IllegalArgumentException {
        super(stopwatch);
    }

    /**
     * Updates the stable rate by resyncing stored permits and delegating to the subclass
     * implementation of {@link #doSetRate(double, double)}.
     *
     * @param permitsPerSecond the new target rate in permits per second
     * @param nowMicros        the current time in microseconds from the stopwatch epoch
     */
    @Override
    final void doSetRate(final double permitsPerSecond, final long nowMicros) {
        resync(nowMicros);
        final double stableIntervalMicros = SECONDS.toMicros(1L) / permitsPerSecond;//NOSONAR
        this.stableIntervalMicros = stableIntervalMicros;
        doSetRate(permitsPerSecond, stableIntervalMicros);
    }

    /**
     * Updates the rate-limiter state (stored permits, thresholds, etc.) for the new target rate.
     * Called by {@link #doSetRate(double, long)} after computing the stable interval.
     *
     * @param permitsPerSecond     the new target rate in permits per second
     * @param stableIntervalMicros the stable interval (microseconds per permit) for the new rate
     */
    abstract void doSetRate(double permitsPerSecond, double stableIntervalMicros);

    /**
     * Returns the current stable rate in permits per second.
     *
     * @return the number of permits per second
     */
    @Override
    final double doGetRate() {
        return SECONDS.toMicros(1L) / stableIntervalMicros;
    }

    /**
     * Returns the earliest time at which a permit is available, which is simply the time of the
     * next free ticket regardless of {@code nowMicros}.
     *
     * @param nowMicros the current time in microseconds (unused by this implementation)
     * @return {@code nextFreeTicketMicros}, i.e. the time when the next permit becomes available
     */
    @Override
    final long queryEarliestAvailable(final long nowMicros) {
        return nextFreeTicketMicros;
    }

    /**
     * Reserves the earliest available time for the specified number of permits, advancing
     * {@code nextFreeTicketMicros} by the computed wait time, and returns the time at which
     * the caller may proceed (i.e., the value of {@code nextFreeTicketMicros} before the update).
     *
     * @param requiredPermits the number of permits to reserve; must be positive
     * @param nowMicros       the current time in microseconds
     * @return the microsecond timestamp at which the reserved permits become available
     */
    @Override
    final long reserveEarliestAvailable(final int requiredPermits, final long nowMicros) {
        resync(nowMicros);
        final long returnValue = nextFreeTicketMicros;
        final double storedPermitsToSpend = min(requiredPermits, storedPermits);
        final double freshPermits = requiredPermits - storedPermitsToSpend;
        addStoredPermitsWaitTime(storedPermits, storedPermitsToSpend);
        addWaitMicros(freshPermits * stableIntervalMicros);
        storedPermits -= storedPermitsToSpend;
        return returnValue;
    }

    /**
     * Adds the throttling debt for the stored permits being spent to the reservation schedule,
     * retaining fractional microseconds. Conceptually, this evaluates the integral of the underlying function we
     * use, for the range of [(storedPermits - permitsToTake), storedPermits].
     *
     * <p>This always holds: {@code 0 <= permitsToTake <= storedPermits}</p>
     *
     * @param storedPermits the number of stored permits
     * @param permitsToTake the number of permits to take
     */
    abstract void addStoredPermitsWaitTime(double storedPermits, double permitsToTake);

    final void addWaitMicros(final double micros) {
        // The old long casts treat zero/NaN costs as zero. In particular +Infinity rate
        // has zero cost even when warmup/store arithmetic produces 0*Infinity or NaN.
        if (!(micros > 0.0)) {
            return;
        }
        if (micros >= Long.MAX_VALUE) {
            nextFreeTicketMicros = Long.MAX_VALUE;
            fractionalMicros = 0;
            fractionalMicrosLow = 0;
            return;
        }
        final long whole = (long) micros;
        nextFreeTicketMicros = Numbers.saturatedAdd(nextFreeTicketMicros, whole);
        final double part = micros - whole;
        final double sum = fractionalMicros + part;
        final double virtualPart = sum - fractionalMicros;
        final double error = (fractionalMicros - (sum - virtualPart)) + (part - virtualPart) + fractionalMicrosLow;
        double high = sum + error;
        double low = error - (high - sum);
        // A high component of 1 with a negative low component is still below one.
        if (high > 1 || high == 1 && low >= 0) {
            nextFreeTicketMicros = Numbers.saturatedAdd(nextFreeTicketMicros, 1);
            high -= 1;
            final double normalized = high + low;
            low -= normalized - high;
            high = normalized;
        }
        fractionalMicros = nextFreeTicketMicros == Long.MAX_VALUE ? 0 : high;
        fractionalMicrosLow = nextFreeTicketMicros == Long.MAX_VALUE ? 0 : low;
    }

    /**
     * Returns the number of microseconds during cooldown that we have to wait to accumulate a single
     * permit, i.e. the cooldown interval in microseconds per permit.
     *
     * @return the cooldown interval in microseconds per permit
     */
    abstract double coolDownIntervalMicros();

    /**
     * Updates {@code storedPermits} and {@code nextFreeTicketMicros} based on the current time.
     *
     * @param nowMicros the current time in microseconds
     */
    void resync(final long nowMicros) {
        // if nextFreeTicket is in the past, resync to now
        if (nowMicros > nextFreeTicketMicros) {
            final double newPermits = (((nowMicros - nextFreeTicketMicros) - fractionalMicros) - fractionalMicrosLow) / coolDownIntervalMicros();
            storedPermits = min(maxPermits, storedPermits + newPermits);
            nextFreeTicketMicros = nowMicros;
            fractionalMicros = 0;
            fractionalMicrosLow = 0;
        }
    }
}
