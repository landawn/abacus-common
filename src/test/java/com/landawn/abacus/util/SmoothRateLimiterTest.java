package com.landawn.abacus.util;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class SmoothRateLimiterTest extends TestBase {

    @Test
    public void testSmoothBurstyDoSetRate() {
        RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        SmoothRateLimiter.SmoothBursty limiter = new SmoothRateLimiter.SmoothBursty(stopwatch, 1.0);

        limiter.doSetRate(10.0, 100000);

        Assertions.assertEquals(10.0, limiter.maxPermits);
        Assertions.assertEquals(0.0, limiter.storedPermits);
    }

    @Test
    public void testSmoothWarmingUpDoSetRate() {
        RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        SmoothRateLimiter.SmoothWarmingUp limiter = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1000, TimeUnit.MILLISECONDS, 3.0);

        limiter.doSetRate(5.0, 200000);

        Assertions.assertTrue(limiter.maxPermits > 0);
    }

    @Test
    public void testSmoothWarmingUpStoredPermitsToWaitTime() {
        RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        SmoothRateLimiter.SmoothWarmingUp limiter = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1000, TimeUnit.MILLISECONDS, 3.0);
        limiter.doSetRate(5.0, 200000);

        limiter.addStoredPermitsWaitTime(limiter.maxPermits, 1.0);
        Assertions.assertTrue(limiter.queryEarliestAvailable(0) > 0);
    }

    @Test
    public void testSmoothWarmingUpCoolDownIntervalMicros() {
        RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        SmoothRateLimiter.SmoothWarmingUp limiter = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1000, TimeUnit.MILLISECONDS, 3.0);
        limiter.doSetRate(5.0, 200000);

        double coolDown = limiter.coolDownIntervalMicros();
        Assertions.assertTrue(coolDown > 0);
    }

    @Test
    public void testSmoothBurstyStoredPermitsToWaitTime() {
        RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        SmoothRateLimiter.SmoothBursty limiter = new SmoothRateLimiter.SmoothBursty(stopwatch, 1.0);

        limiter.addStoredPermitsWaitTime(5.0, 2.0);
        Assertions.assertEquals(0L, limiter.queryEarliestAvailable(0));
    }

    @Test
    public void testSmoothBurstyCoolDownIntervalMicros() {
        RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        SmoothRateLimiter.SmoothBursty limiter = new SmoothRateLimiter.SmoothBursty(stopwatch, 1.0);
        limiter.stableIntervalMicros = 100000;

        double coolDown = limiter.coolDownIntervalMicros();
        Assertions.assertEquals(100000, coolDown);
    }

    @Test
    public void testResync() {
        RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        SmoothRateLimiter.SmoothBursty limiter = new SmoothRateLimiter.SmoothBursty(stopwatch, 1.0);
        limiter.doSetRate(1.0, TimeUnit.SECONDS.toMicros(1));

        long nowMicros = stopwatch.readMicros();
        limiter.resync(nowMicros + TimeUnit.SECONDS.toMicros(2));

        Assertions.assertTrue(limiter.storedPermits > 0);
    }

    @Test
    public void testHugeReservationSaturatesInsteadOfWrappingSchedule() {
        SmoothRateLimiter limiter = (SmoothRateLimiter) RateLimiter.create(0.000001, Long.MAX_VALUE, TimeUnit.MICROSECONDS);

        limiter.reserve(Integer.MAX_VALUE);

        Assertions.assertEquals(Long.MAX_VALUE, limiter.queryEarliestAvailable(0));
    }

    @Test
    public void testSmoothWarmingUpRampIsMeasuredAboveThresholdPermits() {
        // permitsToTime(p) evaluates the climbing segment p permits ABOVE thresholdPermits: stableIntervalMicros
        // at 0 and exactly the cold interval at maxPermits - thresholdPermits. With warmupPeriod = 1,000,000us
        // and stableInterval = 200,000us, thresholdPermits = 0.5 * 1,000,000 / 200,000 = 2.5 and maxPermits =
        // 2.5 + 2 * 1,000,000 / (200,000 + 600,000) = 5.0. Each case measures the DEBT ADDED, because
        // doSetRate(rate, nowMicros) resyncs nextFreeTicketMicros to nowMicros first.
        final RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();

        final SmoothRateLimiter.SmoothWarmingUp full = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1000, TimeUnit.MILLISECONDS, 3.0);
        full.doSetRate(5.0, 200000);
        Assertions.assertEquals(5.0, full.maxPermits);
        Assertions.assertEquals(200000.0, full.stableIntervalMicros);

        // draining every stored permit costs the ramp (warmupPeriod) plus the flat part (warmupPeriod / 2)
        long before = full.queryEarliestAvailable(0);
        full.addStoredPermitsWaitTime(full.maxPermits, full.maxPermits);
        Assertions.assertEquals(1500000L, full.queryEarliestAvailable(0) - before);

        // the ramp alone, i.e. maxPermits down to thresholdPermits, is exactly the warmup period - which holds
        // only because the interval at maxPermits - thresholdPermits is the cold interval, not the interval at
        // maxPermits
        final SmoothRateLimiter.SmoothWarmingUp ramp = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1000, TimeUnit.MILLISECONDS, 3.0);
        ramp.doSetRate(5.0, 200000);
        before = ramp.queryEarliestAvailable(0);
        ramp.addStoredPermitsWaitTime(ramp.maxPermits, 2.5);
        Assertions.assertEquals(1000000L, ramp.queryEarliestAvailable(0) - before);

        // below thresholdPermits the function is flat at the stable interval
        final SmoothRateLimiter.SmoothWarmingUp flat = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1000, TimeUnit.MILLISECONDS, 3.0);
        flat.doSetRate(5.0, 200000);
        before = flat.queryEarliestAvailable(0);
        flat.addStoredPermitsWaitTime(2.5, 2.5);
        Assertions.assertEquals(500000L, flat.queryEarliestAvailable(0) - before);
    }

    @Test
    public void testRescaleEmptyStoredPermitsToInfiniteRateDoesNotProduceNaN() {
        final long[] now = { 0L };
        final RateLimiter.SleepingStopwatch clock = new RateLimiter.SleepingStopwatch() {
            @Override
            protected long readMicros() {
                return now[0];
            }

            @Override
            protected void sleepMicrosUninterruptibly(final long micros) {
                now[0] += micros;
            }
        };

        final SmoothRateLimiter bursty = (SmoothRateLimiter) RateLimiter.create(5.0, clock);
        Assertions.assertEquals(0.0, bursty.storedPermits);
        bursty.setRate(Double.POSITIVE_INFINITY);
        Assertions.assertFalse(Double.isNaN(bursty.storedPermits));
        Assertions.assertEquals(0.0, bursty.storedPermits);
        now[0] = 1_000_000L;
        bursty.setRate(2.0);
        Assertions.assertEquals(2.0, bursty.storedPermits);

        now[0] = 0L;
        final SmoothRateLimiter warming = (SmoothRateLimiter) RateLimiter.create(10.0, 1, TimeUnit.SECONDS, 3.0, clock);
        Assertions.assertTrue(warming.tryAcquire(10));
        Assertions.assertEquals(0.0, warming.storedPermits);
        warming.setRate(Double.POSITIVE_INFINITY);
        Assertions.assertFalse(Double.isNaN(warming.storedPermits));
        Assertions.assertEquals(0.0, warming.storedPermits);
    }

    @Test
    public void testZeroMaxBurstSecondsWithInfiniteRateDoesNotProduceNaN() {
        final long[] now = { 0L };
        final RateLimiter.SleepingStopwatch clock = new RateLimiter.SleepingStopwatch() {
            @Override
            protected long readMicros() {
                return now[0];
            }

            @Override
            protected void sleepMicrosUninterruptibly(final long micros) {
                now[0] += micros;
            }
        };

        final SmoothRateLimiter.SmoothBursty limiter = new SmoothRateLimiter.SmoothBursty(clock, 0.0);
        limiter.setRate(Double.POSITIVE_INFINITY);
        Assertions.assertEquals(0.0, limiter.maxPermits);
        Assertions.assertEquals(0.0, limiter.storedPermits);

        now[0] = 1_000_000L;
        Assertions.assertTrue(limiter.tryAcquire());
        Assertions.assertFalse(Double.isNaN(limiter.storedPermits));
        limiter.setRate(5.0);
        Assertions.assertEquals(0.0, limiter.maxPermits);
        Assertions.assertEquals(0.0, limiter.storedPermits);
    }

    @Test
    public void testSmoothWarmingUpWithZeroWarmupAndColdFactorOneDoesNotCorruptPermits() {
        final RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();

        final SmoothRateLimiter.SmoothWarmingUp zeroWarmup = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 0, TimeUnit.MILLISECONDS, 3.0);
        zeroWarmup.doSetRate(5.0, 0L);
        zeroWarmup.resync(1_000_000L);
        Assertions.assertFalse(Double.isNaN(zeroWarmup.storedPermits));
        Assertions.assertEquals(0.0, zeroWarmup.storedPermits);
        zeroWarmup.reserveEarliestAvailable(2, 1_000_000L);
        Assertions.assertEquals(1_400_000L, zeroWarmup.queryEarliestAvailable(1_000_000L));

        final SmoothRateLimiter.SmoothWarmingUp flatColdFactor = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1000, TimeUnit.MILLISECONDS, 1.0);
        flatColdFactor.doSetRate(5.0, 0L);
        Assertions.assertEquals(7.5, flatColdFactor.maxPermits);
        flatColdFactor.addStoredPermitsWaitTime(flatColdFactor.maxPermits, flatColdFactor.maxPermits);
        Assertions.assertEquals(1_500_000L, flatColdFactor.queryEarliestAvailable(0));
    }

    @Test
    public void testSmoothWarmingUpOverflowingSlopeInterpolatesWithoutNaNOrPrematureInfinity() {
        final RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        final double exactRate = Math.scalb(1_000_000.0, -700); // stableIntervalMicros = 2^700, rampPermits = 2^-699 -> slope = 2^1400 (+Infinity)

        final SmoothRateLimiter.SmoothWarmingUp halfRamp = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 4, TimeUnit.MICROSECONDS, 3.0);
        halfRamp.doSetRate(exactRate, 0L);
        // Draining the upper half of the 4us ramp costs exactly 2.5us -> 2 whole microseconds (not +Infinity / Long.MAX_VALUE).
        halfRamp.addStoredPermitsWaitTime(halfRamp.maxPermits, Math.scalb(1.0, -700));
        Assertions.assertEquals(2L, halfRamp.queryEarliestAvailable(0));

        final SmoothRateLimiter.SmoothWarmingUp fullRamp = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 4, TimeUnit.MICROSECONDS, 3.0);
        fullRamp.doSetRate(exactRate, 0L);
        // Draining the entire 4us ramp costs exactly 4.0us (not 0 from 0.0 * +Infinity == NaN).
        fullRamp.addStoredPermitsWaitTime(fullRamp.maxPermits, Math.scalb(1.0, -699));
        Assertions.assertEquals(4L, fullRamp.queryEarliestAvailable(0));
    }

    @Test
    public void testSmoothWarmingUpZeroWarmupWithInfiniteRateAvoidsNaN() {
        final RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        final SmoothRateLimiter.SmoothWarmingUp zeroWarmup = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 0, TimeUnit.MILLISECONDS, 3.0);

        zeroWarmup.doSetRate(Double.POSITIVE_INFINITY, 0L);
        Assertions.assertEquals(0.0, zeroWarmup.maxPermits);
        Assertions.assertEquals(0.0, zeroWarmup.storedPermits);
        Assertions.assertFalse(Double.isNaN(zeroWarmup.maxPermits));
        Assertions.assertFalse(Double.isNaN(zeroWarmup.storedPermits));

        zeroWarmup.resync(1_000_000L);
        Assertions.assertEquals(0.0, zeroWarmup.storedPermits);
        zeroWarmup.reserveEarliestAvailable(5, 1_000_000L);
        Assertions.assertEquals(1_000_000L, zeroWarmup.queryEarliestAvailable(1_000_000L));

        // Transitioning back to a finite rate keeps permits well-defined.
        zeroWarmup.doSetRate(5.0, 2_000_000L);
        Assertions.assertEquals(0.0, zeroWarmup.maxPermits);
        Assertions.assertEquals(0.0, zeroWarmup.storedPermits);
        zeroWarmup.reserveEarliestAvailable(2, 2_000_000L);
        Assertions.assertEquals(2_400_000L, zeroWarmup.queryEarliestAvailable(2_000_000L));
    }

    @Test
    public void testSmoothWarmingUpOverflowingIntervalSumUsesHalfSumBranch() {
        final RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();
        // stableIntervalMicros = 2^1021, coldFactor = 6.0 -> coldIntervalMicros = 6 * 2^1021 (finite),
        // stable + cold = 7 * 2^1021 (finite), warmup = 14us -> rampPermits = 2^-1019.
        // Upper half endpoints are highInterval = 6 * 2^1021 and lowInterval = 3.5 * 2^1021:
        // both are finite, but highInterval + lowInterval = 9.5 * 2^1021 > Double.MAX_VALUE (+Infinity).
        final double exactRate = Math.scalb(1_000_000.0, -1021);
        final SmoothRateLimiter.SmoothWarmingUp limiter = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 14, TimeUnit.MICROSECONDS, 6.0);
        limiter.doSetRate(exactRate, 0L);

        // Draining the upper half (2^-1020 permits) has meanInterval = 4.75 * 2^1021 -> exact cost 9.5us (9 whole micros, not Long.MAX_VALUE).
        limiter.addStoredPermitsWaitTime(limiter.maxPermits, Math.scalb(1.0, -1020));
        Assertions.assertEquals(9L, limiter.queryEarliestAvailable(0));
    }

    @Test
    public void testConstructorValidation() {
        final RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();

        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothWarmingUp(null, 1, TimeUnit.SECONDS, 3.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothWarmingUp(stopwatch, -1, TimeUnit.SECONDS, 3.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1, null, 3.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1, TimeUnit.SECONDS, 0.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1, TimeUnit.SECONDS, -1.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1, TimeUnit.SECONDS, Double.NaN));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1, TimeUnit.SECONDS, Double.POSITIVE_INFINITY));

        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothBursty(null, 1.0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothBursty(stopwatch, -0.1));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new SmoothRateLimiter.SmoothBursty(stopwatch, Double.NaN));
    }

    @Test
    public void testSmoothWarmingUpExtremeLowAndHighRatesAvoidOverflowAndNaN() {
        final RateLimiter.SleepingStopwatch stopwatch = RateLimiter.SleepingStopwatch.createFromSystemTimer();

        final SmoothRateLimiter.SmoothWarmingUp ultraLow = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1, TimeUnit.SECONDS, 3.0);
        ultraLow.doSetRate(1e-308, TimeUnit.SECONDS.toMicros(1) / 1e-308);
        Assertions.assertFalse(Double.isNaN(ultraLow.maxPermits));
        Assertions.assertFalse(Double.isNaN(ultraLow.storedPermits));
        ultraLow.addStoredPermitsWaitTime(ultraLow.storedPermits, 1.0);
        Assertions.assertTrue(ultraLow.queryEarliestAvailable(0) >= 0L);

        final SmoothRateLimiter.SmoothWarmingUp ultraHigh = new SmoothRateLimiter.SmoothWarmingUp(stopwatch, 1, TimeUnit.NANOSECONDS, 3.0);
        ultraHigh.doSetRate(1e300, 1e-294);
        Assertions.assertFalse(Double.isNaN(ultraHigh.maxPermits));
        Assertions.assertFalse(Double.isNaN(ultraHigh.storedPermits));
        ultraHigh.addStoredPermitsWaitTime(ultraHigh.maxPermits, 1.0);
        Assertions.assertTrue(ultraHigh.queryEarliestAvailable(0) >= 0L);
    }
}
