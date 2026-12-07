/*
 * Copyright (C) 2008 The Guava Authors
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

import static java.util.concurrent.TimeUnit.DAYS;
import static java.util.concurrent.TimeUnit.HOURS;
import static java.util.concurrent.TimeUnit.MICROSECONDS;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
 *
 * <p>An object that measures elapsed time in nanoseconds. It is useful to measure elapsed time using
 * this class instead of direct calls to {@link System#nanoTime} for a few reasons:</p>
 *
 * <ul>
 *   <li>An alternate time source can be substituted, for testing or performance reasons.</li>
 *   <li>As documented by {@code nanoTime}, the value returned has no absolute meaning, and can only
 *       be interpreted as relative to another timestamp returned by {@code nanoTime} at a different
 *       time. {@code Stopwatch} is a more effective abstraction because it exposes only these
 *       relative values, not the absolute ones.</li>
 * </ul>
 *
 * <p><b>Basic usage:</b></p>
 * <pre>{@code
 * Stopwatch stopwatch = Stopwatch.createStarted();
 * doSomething();
 * stopwatch.stop();   // stops timing
 *
 * java.time.Duration duration = stopwatch.elapsed();
 *
 * log.info("time: " + stopwatch);   // logs formatted string like "12.30 ms"
 * }</pre>
 *
 * <p>Stopwatch methods are not idempotent; it is an error to start or stop a stopwatch that is
 * already in the desired state.</p>
 *
 * <p>When testing code that uses this class, use {@link #createUnstarted(Ticker)} or {@link
 * #createStarted(Ticker)} to supply a fake or mock ticker. This allows you to simulate any valid
 * behavior of the stopwatch.</p>
 *
 * <p><b>Note:</b> This class is not thread-safe.</p>
 *
 * <p><b>⚠️ {@code elapsed()} returns {@link java.time.Duration}, not
 * {@link com.landawn.abacus.util.Duration}.</b> Both types are named {@code Duration} and this class
 * lives in the same package as the Abacus one, so a caller with {@code import
 * com.landawn.abacus.util.*;} will not compile {@code Duration d = stopwatch.elapsed();}. Either
 * import {@code java.time.Duration} explicitly, or convert with
 * {@code com.landawn.abacus.util.Duration.ofMillis(stopwatch.elapsed(TimeUnit.MILLISECONDS))} &mdash;
 * which discards the sub-millisecond part that this stopwatch measures.</p>
 *
 * <p><b>Warning for Android users:</b> a stopwatch with default behavior may not continue to keep
 * time while the device is asleep. Instead, create one like this:</p>
 *
 * <pre>{@code
 * Stopwatch.createStarted(
 *      new Ticker() {
 *        public long read() {
 *          return android.os.SystemClock.elapsedRealtimeNanos();
 *        }
 *      });
 * }</pre>
 *
 * @author Kevin Bourrillion
 */
public final class Stopwatch {

    private final Ticker ticker;

    private boolean isRunning;

    private long elapsedNanos;

    private long startTick;

    /**
     * Creates (but does not start) a new stopwatch using {@link System#nanoTime} as its time source.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createUnstarted();  // returns Stopwatch, not running
     * sw.isRunning();                              // returns false
     * sw.elapsed(TimeUnit.NANOSECONDS);            // returns 0
     * sw.elapsed();                                // returns java.time.Duration.ZERO
     *
     * sw.start();
     * doSomething();
     * sw.stop();
     * sw.elapsed(TimeUnit.MILLISECONDS);   // returns elapsed time
     *
     * sw.start();                          // resumes accumulation after stop
     *
     * sw.reset();
     * sw.elapsed(TimeUnit.MILLISECONDS);                   // returns 0 after reset
     * }</pre>
     *
     * @return a new stopwatch instance that is not running
     */
    public static Stopwatch createUnstarted() {
        return new Stopwatch();
    }

    /**
     * Creates (but does not start) a new stopwatch, using the specified time source.
     * This is useful for testing or when you need to use an alternative time source.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Ticker ticker = Ticker.systemTicker();
     * Stopwatch sw = Stopwatch.createUnstarted(ticker);  // returns Stopwatch using given ticker
     * sw.isRunning();                                    // returns false
     *
     * sw.start();
     * doSomething();
     * sw.stop();
     * sw.elapsed(TimeUnit.MILLISECONDS);                   // returns elapsed based on ticker
     *
     * Ticker mockTicker = new Ticker() {
     *     private long time = 0;
     *     public long read() { return time += 1000000; }
     * };
     * Stopwatch sw2 = Stopwatch.createUnstarted(mockTicker);
     * sw2.start();
     * sw2.stop();
     * sw2.elapsed(TimeUnit.MILLISECONDS);         // returns elapsed based on mock ticker
     *
     * Stopwatch.createUnstarted((Ticker) null);   // throws IllegalArgumentException
     * }</pre>
     *
     * @param ticker the time source to use for measuring elapsed time
     * @return a new stopwatch instance that is not running
     * @throws IllegalArgumentException if {@code ticker} is {@code null}.
     */
    public static Stopwatch createUnstarted(final Ticker ticker) throws IllegalArgumentException {
        return new Stopwatch(ticker);
    }

    /**
     * Creates (and starts) a new stopwatch using {@link System#nanoTime} as its time source.
     * This is a convenience method equivalent to calling {@code createUnstarted().start()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createStarted();  // starts immediately
     * sw.isRunning();                            // returns true
     * doSomething();
     * sw.elapsed(TimeUnit.MILLISECONDS);                   // returns elapsed time
     *
     * sw.stop();
     * sw.elapsed();                        // returns a java.time.Duration of the elapsed time
     *
     * sw.start();                          // resumes accumulation after stop (no reset needed)
     *
     * Stopwatch.createStarted().start();   // throws IllegalStateException (already running)
     *
     * sw.reset();
     * sw.elapsed(TimeUnit.NANOSECONDS);  // returns 0 after reset
     * sw.start();                        // OK, can restart after reset
     * }</pre>
     *
     * @return a new stopwatch instance that is already running
     */
    public static Stopwatch createStarted() {
        return new Stopwatch().start();
    }

    /**
     * Creates (and starts) a new stopwatch, using the specified time source.
     * This is a convenience method equivalent to calling {@code createUnstarted(ticker).start()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Ticker ticker = Ticker.systemTicker();
     * Stopwatch sw = Stopwatch.createStarted(ticker);  // starts immediately with given ticker
     * sw.isRunning();                                  // returns true
     * doSomething();
     * sw.stop();
     * sw.elapsed(TimeUnit.MILLISECONDS);                   // returns elapsed based on ticker
     *
     * Ticker mockTicker = new Ticker() {
     *     private long time = 0;
     *     public long read() { return time += 1000000; }
     * };
     * Stopwatch sw2 = Stopwatch.createStarted(mockTicker);  // starts with mock ticker
     * sw2.elapsed(TimeUnit.MILLISECONDS);                   // returns elapsed based on mock
     *
     * Stopwatch.createStarted((Ticker) null);                // throws IllegalArgumentException
     * }</pre>
     *
     * @param ticker the time source to use for measuring elapsed time
     * @return a new stopwatch instance that is already running
     * @throws IllegalArgumentException if {@code ticker} is {@code null}.
     */
    public static Stopwatch createStarted(final Ticker ticker) throws IllegalArgumentException {
        return new Stopwatch(ticker).start();
    }

    /**
     * Creates an unstarted stopwatch that uses the system ticker.
     */
    Stopwatch() {
        ticker = Ticker.systemTicker();
    }

    /**
     * Creates an unstarted stopwatch that uses the specified ticker.
     *
     * @param ticker the time source to use
     * @throws IllegalArgumentException if {@code ticker} is {@code null}.
     */
    Stopwatch(final Ticker ticker) throws IllegalArgumentException {
        this.ticker = N.checkArgNotNull(ticker, cs.ticker);
    }

    /**
     * Returns {@code true} if {@link #start()} has been called on this stopwatch, and neither {@link #stop()}
     * nor {@link #reset()} has been called since the last call to {@code start()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createUnstarted();
     * sw.isRunning();                                      // returns false
     *
     * sw.start();
     * sw.isRunning();                                      // returns true
     *
     * sw.stop();
     * sw.isRunning();                                      // returns false
     *
     * sw.reset();
     * sw.isRunning();                                      // returns false after reset
     *
     * if (sw.isRunning()) { sw.stop(); }
     * }</pre>
     *
     * @return {@code true} if the stopwatch is currently running, {@code false} otherwise
     */
    public boolean isRunning() {
        return isRunning;
    }

    /**
     * Starts the stopwatch. Time measurement begins with this call.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createUnstarted();
     * Stopwatch same = sw.start();  // returns this for method chaining
     * sw.isRunning();               // returns true
     *
     * sw.stop();
     * sw.elapsed(TimeUnit.MILLISECONDS);   // returns elapsed for first period
     *
     * sw.start();                          // resumes accumulation after stop (no reset needed)
     * sw.stop();
     * sw.elapsed(TimeUnit.MILLISECONDS);   // returns total accumulated time
     *
     * Stopwatch.createStarted().start();   // throws IllegalStateException (already running)
     *
     * sw.start().stop().reset().start();   // chain: start → stop → reset → start fresh
     * }</pre>
     *
     * @return this {@code Stopwatch} instance for method chaining
     * @throws IllegalStateException if the stopwatch is already running
     * @see #stop()
     * @see #isRunning()
     */
    public Stopwatch start() throws IllegalStateException {
        N.checkState(!isRunning, "This stopwatch is already running.");
        final long tick = ticker.read();

        // Commit the state change only after the external time source succeeds. A custom ticker
        // is allowed to throw an unchecked exception; in that case this stopwatch stays stopped.
        isRunning = true;
        startTick = tick;
        return this;
    }

    /**
     * Stops the stopwatch. Future reads will return the fixed duration that had elapsed up to this
     * point. Calling {@code elapsed()} after stopping will return the same duration until
     * {@link #start()} or {@link #reset()} is called again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createStarted();
     * doSomething();
     * Stopwatch same = sw.stop();                       // returns this for method chaining
     * sw.isRunning();                                   // returns false
     * long millis = sw.elapsed(TimeUnit.MILLISECONDS);  // returns elapsed at stop time
     *
     * Thread.sleep(10);
     * long millis2 = sw.elapsed(TimeUnit.MILLISECONDS);   // returns same as millis (stopped, no advance)
     *
     * sw.stop();                                          // throws IllegalStateException (already stopped)
     *
     * Stopwatch.createUnstarted().stop();                 // throws IllegalStateException (never started)
     * }</pre>
     *
     * @return this {@code Stopwatch} instance for method chaining
     * @throws IllegalStateException if the stopwatch is already stopped
     * @throws ArithmeticException if adding this interval would overflow the signed
     * {@code long} nanosecond representation; in that case the stopwatch remains running
     * @see #start()
     * @see #isRunning()
     */
    public Stopwatch stop() throws IllegalStateException, ArithmeticException {
        N.checkState(isRunning, "This stopwatch is already stopped.");
        final long tick = ticker.read();
        final long newElapsedNanos = Math.addExact(elapsedNanos, tick - startTick);

        // As in start(), commit only after both the external time source and arithmetic succeed.
        // This preserves the running state if a custom ticker fails or the total overflows.
        elapsedNanos = newElapsedNanos;
        isRunning = false;
        return this;
    }

    /**
     * Sets the elapsed time for this stopwatch to zero, and places it in a stopped state.
     * This is useful for reusing a stopwatch instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createStarted();
     * doSomeWork();
     * Stopwatch same = sw.reset();       // returns this for method chaining
     * sw.isRunning();                    // returns false
     * sw.elapsed(TimeUnit.NANOSECONDS);  // returns 0
     *
     * sw.start();                         // start fresh after reset
     * doMoreWork();
     * sw.stop();
     * sw.elapsed(TimeUnit.MILLISECONDS);          // returns elapsed for second period only
     *
     * Stopwatch.createStarted().stop().reset();   // reset while stopped, no exception
     *
     * sw.start().stop().reset().start();          // method chaining: start → stop → reset → start
     * }</pre>
     *
     * @return this {@code Stopwatch} instance for method chaining
     * @see #start()
     */
    public Stopwatch reset() {
        elapsedNanos = 0;
        isRunning = false;
        return this;
    }

    private long elapsedNanos() {
        return isRunning ? Math.addExact(elapsedNanos, ticker.read() - startTick) : elapsedNanos;
    }

    /**
     * Returns the current elapsed time shown on this stopwatch, expressed in the desired time unit,
     * with any fraction rounded down. This method can be called whether the stopwatch is running or stopped.
     *
     * <p><b>Note:</b> the overhead of measurement can be more than a microsecond, so it is generally
     * not useful to specify {@link TimeUnit#NANOSECONDS} precision here.</p>
     *
     * <p>It is generally not a good idea to use an ambiguous, unitless {@code long} to represent
     * elapsed time. Therefore, we recommend using {@link #elapsed()} instead, which returns a
     * strongly-typed {@link java.time.Duration} instance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createStarted();
     * doSomething();
     * sw.elapsed(TimeUnit.MILLISECONDS);  // returns elapsed in milliseconds
     * sw.elapsed(TimeUnit.NANOSECONDS);   // returns elapsed in nanoseconds
     * sw.elapsed(TimeUnit.SECONDS);       // returns elapsed in seconds (rounded down)
     *
     * Stopwatch.createUnstarted().elapsed(TimeUnit.MILLISECONDS);   // returns 0 (never started)
     *
     * sw.elapsed((TimeUnit) null);                                  // throws IllegalArgumentException
     * }</pre>
     *
     * @param desiredUnit the unit of time to express the elapsed time in; must not be {@code null}
     * @return the elapsed time in the specified unit, rounded down
     * @throws IllegalArgumentException if {@code desiredUnit} is {@code null}
     * @throws ArithmeticException if the accumulated running time cannot be represented as a
     *         signed {@code long} number of nanoseconds
     * @see #elapsed()
     */
    public long elapsed(final TimeUnit desiredUnit) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(desiredUnit, cs.desiredUnit);

        return desiredUnit.convert(elapsedNanos(), NANOSECONDS);
    }

    /**
     * Returns the current elapsed time shown on this stopwatch as a {@link java.time.Duration}.
     * Unlike {@link #elapsed(TimeUnit)}, this method returns a strongly-typed
     * {@code java.time.Duration} instance that preserves nanosecond precision.
     *
     * <p><b>Note the type:</b> this is {@code java.time.Duration}, <em>not</em> the same-named
     * {@link com.landawn.abacus.util.Duration} declared in this package.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createStarted();
     * doSomething();
     * java.time.Duration d = sw.elapsed();  // nanosecond precision
     * d.toNanos();                          // returns total nanoseconds
     * d.toMillis();                         // returns total milliseconds
     *
     * java.time.Duration d2 = sw.elapsed();    // returns an updated value if still running
     *
     * Stopwatch.createUnstarted().elapsed();   // returns java.time.Duration.ZERO
     *
     * if (d.compareTo(java.time.Duration.ofSeconds(5)) > 0) {
     *     System.out.println("Took more than 5 seconds");
     * }
     * }</pre>
     *
     * @return a {@code java.time.Duration} representing the elapsed time
     * @throws ArithmeticException if the accumulated running time cannot be represented as a
     *         signed {@code long} number of nanoseconds
     */
    public java.time.Duration elapsed() throws ArithmeticException {
        return java.time.Duration.ofNanos(elapsedNanos());
    }

    /**
     * Returns a string representation of the current elapsed time.
     * The string uses the most appropriate unit and shows up to 4 significant figures.
     *
     * <p>Example outputs:</p>
     * <ul>
     *   <li>{@code "38.00 ns"} for 38 nanoseconds</li>
     *   <li>{@code "1.234 μs"} for 1234 nanoseconds</li>
     *   <li>{@code "5.678 ms"} for 5678123 nanoseconds</li>
     *   <li>{@code "1.234 s"} for 1.234 seconds</li>
     *   <li>{@code "2.500 min"} for 150 seconds</li>
     *   <li>{@code "1.500 h"} for 90 minutes</li>
     *   <li>{@code "2.000 d"} for 48 hours</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Stopwatch sw = Stopwatch.createStarted();
     * doSomething();
     * sw.toString();                                       // returns e.g. "12.34 ms"
     *
     * sw.stop();
     * sw.toString();                            // returns same formatted string while stopped
     *
     * Stopwatch.createUnstarted().toString();   // returns e.g. "0.000 ns" (not null)
     *
     * String s = sw.toString();                 // the returned string is never null
     * }</pre>
     *
     * @return a string representation of the elapsed time with appropriate unit
     * @throws ArithmeticException if the accumulated running time cannot be represented as a
     *         signed {@code long} number of nanoseconds
     */
    @Override
    public String toString() throws ArithmeticException {
        final long nanos = elapsedNanos();

        final TimeUnit unit = chooseUnit(nanos);
        final double value = (double) nanos / NANOSECONDS.convert(1, unit);

        // Too bad this functionality is not exposed as a regular method call
        return formatCompact4Digits(value) + " " + abbreviate(unit);
    }

    /**
     * Formats a double value to 4 significant figures using the {@code "%.4g"} format,
     * which automatically chooses between fixed-point and exponential notation.
     *
     * <p>Example outputs:</p>
     * <ul>
     *   <li>{@code "1.234"} for {@code 1.234}</li>
     *   <li>{@code "1234"} for {@code 1234.0}</li>
     *   <li>{@code "1.234e+06"} for {@code 1234000.0}</li>
     *   <li>{@code "0.001234"} for {@code 0.001234}</li>
     * </ul>
     *
     * @param value the value to format
     * @return the formatted string with up to 4 significant figures
     */
    static String formatCompact4Digits(final double value) {
        return String.format(Locale.ROOT, "%.4g", value);
    }

    /**
     * Chooses the most appropriate time unit for displaying the given nanoseconds value.
     * The unit is selected to ensure the magnitude of the value is at least 1 in that unit,
     * preferring larger units when possible for better readability.
     *
     * <p>Selection logic (by magnitude):</p>
     * <ul>
     *   <li>DAYS if {@code |nanos| >= 1 day}</li>
     *   <li>HOURS if {@code |nanos| >= 1 hour}</li>
     *   <li>MINUTES if {@code |nanos| >= 1 minute}</li>
     *   <li>SECONDS if {@code |nanos| >= 1 second}</li>
     *   <li>MILLISECONDS if {@code |nanos| >= 1 millisecond}</li>
     *   <li>MICROSECONDS if {@code |nanos| >= 1 microsecond}</li>
     *   <li>NANOSECONDS otherwise</li>
     * </ul>
     *
     * @param nanos the elapsed time in nanoseconds
     * @return the most appropriate {@code TimeUnit} for displaying the given duration
     */
    private static TimeUnit chooseUnit(final long nanos) {
        // "!= 0" rather than "> 0": convert(..) truncates toward zero and keeps the sign, so with the previous "> 0"
        // tests every negative elapsed value (a ticker that went backwards) fell through to NANOSECONDS regardless of magnitude.
        if (DAYS.convert(nanos, NANOSECONDS) != 0) {
            return DAYS;
        }
        if (HOURS.convert(nanos, NANOSECONDS) != 0) {
            return HOURS;
        }
        if (MINUTES.convert(nanos, NANOSECONDS) != 0) {
            return MINUTES;
        }
        if (SECONDS.convert(nanos, NANOSECONDS) != 0) {
            return SECONDS;
        }
        if (MILLISECONDS.convert(nanos, NANOSECONDS) != 0) {
            return MILLISECONDS;
        }
        if (MICROSECONDS.convert(nanos, NANOSECONDS) != 0) {
            return MICROSECONDS;
        }
        return NANOSECONDS;
    }

    /**
     * Returns the abbreviated string representation for the given time unit.
     * This is used for formatting the stopwatch's {@code toString()} output.
     *
     * <p>Abbreviations:</p>
     * <ul>
     *   <li>NANOSECONDS → "ns"</li>
     *   <li>MICROSECONDS → "μs"</li>
     *   <li>MILLISECONDS → "ms"</li>
     *   <li>SECONDS → "s"</li>
     *   <li>MINUTES → "min"</li>
     *   <li>HOURS → "h"</li>
     *   <li>DAYS → "d"</li>
     * </ul>
     *
     * @param unit the time unit to abbreviate
     * @return the abbreviated string representation of the time unit
     * @throws NullPointerException if {@code unit} is {@code null}
     */
    private static String abbreviate(final TimeUnit unit) {
        return switch (unit) {
            case NANOSECONDS -> "ns";
            //noinspection UnnecessaryUnicodeEscape
            case MICROSECONDS -> "\u03bcs"; // μs  // NOSONAR
            case MILLISECONDS -> "ms";
            case SECONDS -> "s";
            case MINUTES -> "min";
            case HOURS -> "h";
            case DAYS -> "d";
        };
    }
}
