/*
 * Copyright (C) 2018, 2019 HaiYang Li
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

import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalUnit;

/**
 * An immutable, thread-safe amount of time measured in whole milliseconds.
 * A signed {@code long} holds the entire value, covering about 292 million years
 * in either direction. Days are always 24 hours.
 *
 * <p>Factories and arithmetic operations throw {@link ArithmeticException} when the
 * result exceeds the millisecond range. Conversion to larger units and division
 * truncate toward zero, including for negative values. The part accessors use signed
 * remainders, so {@code ofMillis(-1500).toMillisPart()} is {@code -500}.</p>
 *
 * <p>Use {@link #toJdkDuration()} for an exact conversion to {@link java.time.Duration}.
 * The reverse conversion with {@link #from(java.time.Duration)} discards any
 * sub-millisecond precision.</p>
 *
 * <pre>{@code
 * Duration shift = Duration.ofHours(8).minusMinutes(30);
 * shift.toMinutes();                     // 450
 * shift.toString();                      // "PT7H30M"
 * Duration.ofMillis(-500).toString();    // "-PT0.500S"
 * }</pre>
 *
 * @see #between(Temporal, Temporal)
 * @see #toString()
 */
@com.landawn.abacus.annotation.Immutable
public final class Duration implements Comparable<Duration>, Immutable {

    /** A Duration constant representing zero duration (0 milliseconds). */
    public static final Duration ZERO = new Duration(0);

    private static final long MILLIS_PER_SECOND = 1000L;

    private static final long MILLIS_PER_MINUTE = MILLIS_PER_SECOND * 60;

    private static final long MILLIS_PER_HOUR = MILLIS_PER_MINUTE * 60;

    private static final long MILLIS_PER_DAY = MILLIS_PER_HOUR * 24;

    private final long milliseconds;

    /**
     * Constructs a {@code Duration} holding the given signed millisecond amount.
     *
     * <p>Package-private on purpose: outside code creates instances through the named
     * factory methods ({@link #ofDays(long)}, {@link #ofHours(long)}, {@link #ofMinutes(long)},
     * {@link #ofSeconds(long)}, {@link #ofMillis(long)}), which also return the shared
     * {@link #ZERO} instance for a zero amount.</p>
     *
     * @param milliseconds the length of this duration in milliseconds, positive, negative or zero
     */
    Duration(final long milliseconds) {
        this.milliseconds = milliseconds;
    }

    private static Duration create(final long milliseconds) {
        if (milliseconds == 0) {
            return ZERO;
        }

        return new Duration(milliseconds);
    }

    /**
     * Creates a Duration representing the specified number of days.
     * <p>
     * The duration is calculated by multiplying the days by 86,400,000 milliseconds (24 hours × 60 minutes × 60 seconds × 1000 milliseconds).
     * This method will throw an ArithmeticException if the multiplication would cause an overflow.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneDay = Duration.ofDays(1);
     * Duration oneWeek = Duration.ofDays(7);
     * Duration negativeDuration = Duration.ofDays(-3);  // returns -3 days
     * long millis = oneWeek.toMillis();                 // returns 604800000
     * }</pre>
     *
     * @param days the number of days, positive or negative.
     * @return a Duration representing the specified number of days.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public static Duration ofDays(final long days) throws ArithmeticException {
        return create(Numbers.multiplyExact(days, MILLIS_PER_DAY));
    }

    /**
     * Creates a Duration representing the specified number of hours.
     * <p>
     * The duration is calculated by multiplying the hours by 3,600,000 milliseconds (60 minutes × 60 seconds × 1000 milliseconds).
     * This method will throw an ArithmeticException if the multiplication would cause an overflow.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * Duration workDay = Duration.ofHours(8);
     * Duration negativeHour = Duration.ofHours(-1);  // returns -1 hour
     * long minutes = twoHours.toMinutes();           // returns 120
     * }</pre>
     *
     * @param hours the number of hours, positive or negative.
     * @return a Duration representing the specified number of hours.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public static Duration ofHours(final long hours) throws ArithmeticException {
        return create(Numbers.multiplyExact(hours, MILLIS_PER_HOUR));
    }

    /**
     * Creates a Duration representing the specified number of minutes.
     * <p>
     * The duration is calculated by multiplying the minutes by 60,000 milliseconds (60 seconds × 1000 milliseconds).
     * This method will throw an ArithmeticException if the multiplication would cause an overflow.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration fiveMinutes = Duration.ofMinutes(5);
     * Duration oneHourThirty = Duration.ofMinutes(90);
     * Duration negativeMinutes = Duration.ofMinutes(-15);  // returns -15 minutes
     * long seconds = fiveMinutes.toSeconds();              // returns 300
     * }</pre>
     *
     * @param minutes the number of minutes, positive or negative.
     * @return a Duration representing the specified number of minutes.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public static Duration ofMinutes(final long minutes) throws ArithmeticException {
        return create(Numbers.multiplyExact(minutes, MILLIS_PER_MINUTE));
    }

    /**
     * Creates a Duration representing the specified number of seconds.
     * <p>
     * The duration is calculated by multiplying the seconds by 1,000 milliseconds.
     * This method will throw an ArithmeticException if the multiplication would cause an overflow.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration thirtySeconds = Duration.ofSeconds(30);
     * Duration twoMinutes = Duration.ofSeconds(120);
     * Duration negativeSeconds = Duration.ofSeconds(-10);  // returns -10 seconds
     * long millis = thirtySeconds.toMillis();              // returns 30000
     * }</pre>
     *
     * @param seconds the number of seconds, positive or negative.
     * @return a Duration representing the specified number of seconds.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public static Duration ofSeconds(final long seconds) throws ArithmeticException {
        return create(Numbers.multiplyExact(seconds, MILLIS_PER_SECOND));
    }

    /**
     * Creates a Duration representing the specified number of milliseconds.
     * <p>
     * This is the most direct factory method as the Duration class internally stores time in milliseconds.
     * If the milliseconds value is 0, this method returns the constant ZERO instance for efficiency.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration halfSecond = Duration.ofMillis(500);
     * Duration oneSecond = Duration.ofMillis(1000);
     * Duration negativeMillis = Duration.ofMillis(-250);  // returns -250 milliseconds
     * boolean isZero = Duration.ofMillis(0).isZero();     // returns true
     * }</pre>
     *
     * @param millis the number of milliseconds, positive or negative.
     * @return a Duration representing the specified number of milliseconds.
     */
    public static Duration ofMillis(final long millis) {
        return create(millis);
    }

    /**
     * Converts a JDK duration to whole milliseconds, truncating any fraction toward zero.
     * For example, both 900 microseconds and -900 microseconds convert to zero.
     *
     * @param duration the JDK duration to convert
     * @return the duration in whole milliseconds
     * @throws IllegalArgumentException if {@code duration} is {@code null}
     * @throws ArithmeticException if the whole milliseconds do not fit in a {@code long}
     * @see #toJdkDuration()
     */
    public static Duration from(final java.time.Duration duration) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(duration, cs.duration);

        try {
            return ofMillis(duration.toMillis());
        } catch (final ArithmeticException cause) {
            // HotSpot can reuse a suppression-disabled exception for frequent overflows. Callers closing
            // a resource on conversion failure need an independent exception to retain any close failure.
            final ArithmeticException overflow = new ArithmeticException("Duration overflows milliseconds: " + duration);
            overflow.initCause(cause);
            throw overflow;
        }
    }

    /**
     * Calculates the duration between two dates by determining the time difference from the first date to the second.
     * The result represents the time interval as a {@link Duration} object, which can be positive (if {@code end} is
     * after {@code start}), negative (if {@code end} is before {@code start}), or zero (if both dates represent the same instant).
     *
     * <p><b>Calculation:</b> {@code Duration = end.getTime() - start.getTime()}</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Measuring elapsed time
     * Date start = new Date(1_000L);
     * Date end = new Date(1_250L);
     * Duration elapsed = Duration.between(start, end);
     * long millisElapsed = elapsed.toMillis();   // returns 250
     *
     * // Calculating age
     * Date birthDate = Dates.parseToJUDate("1990-05-15");
     * Date today = new Date();
     * Duration age = Duration.between(birthDate, today);
     * long ageInDays = age.toDays();
     *
     * // Time until deadline
     * Date now = new Date();
     * Date deadline = Dates.parseToJUDate("2024-12-31");
     * Duration remaining = Duration.between(now, deadline);
     * if (remaining.isNegative()) {
     *     System.out.println("Deadline has passed");
     * } else {
     *     System.out.println("Days remaining: " + remaining.toDays());
     * }
     * }</pre>
     *
     * <p><b>Time Zone:</b> Operates on UTC millisecond timestamps, unaffected by time zones.</p>
     *
     * @param start the start date, must not be {@code null}.
     * @param end the end date, must not be {@code null}.
     * @return a {@link Duration} representing the time difference from {@code start} to {@code end},
     *         positive if {@code end} is after {@code start}, negative if {@code end} is before {@code start}.
     * @throws IllegalArgumentException if either date is {@code null}.
     * @throws ArithmeticException if the millisecond difference between the two dates overflows a {@code long}.
     * @see #between(java.util.Calendar, java.util.Calendar)
     * @see #between(java.time.temporal.Temporal, java.time.temporal.Temporal)
     * @see java.time.Duration#between(java.time.temporal.Temporal, java.time.temporal.Temporal)
     */
    public static Duration between(final java.util.Date start, final java.util.Date end) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(start, cs.start);
        N.checkArgNotNull(end, cs.end);

        return Duration.ofMillis(Numbers.subtractExact(end.getTime(), start.getTime()));
    }

    /**
     * Calculates the duration between two calendar instances by determining the time difference from the first calendar to the second.
     * The result represents the time interval as a {@link Duration} object, which can be positive (if {@code end} is
     * after {@code start}), negative (if {@code end} is before {@code start}), or zero (if both calendars represent the same instant).
     *
     * <p><b>Calculation:</b> {@code Duration = end.getTimeInMillis() - start.getTimeInMillis()}</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Measuring elapsed time
     * Calendar start = Calendar.getInstance();
     * start.setTimeInMillis(1_000L);
     * Calendar end = Calendar.getInstance();
     * end.setTimeInMillis(1_250L);
     * Duration elapsed = Duration.between(start, end);
     * long millisElapsed = elapsed.toMillis();   // returns 250
     *
     * // Calculating age
     * Calendar birthDate = Calendar.getInstance();
     * birthDate.set(1990, Calendar.MAY, 15);
     * Calendar today = Calendar.getInstance();
     * Duration age = Duration.between(birthDate, today);
     * long ageInDays = age.toDays();
     *
     * // Time until deadline
     * Calendar now = Calendar.getInstance();
     * Calendar deadline = Calendar.getInstance();
     * deadline.set(2024, Calendar.DECEMBER, 31);
     * Duration remaining = Duration.between(now, deadline);
     * if (remaining.isNegative()) {
     *     System.out.println("Deadline has passed");
     * } else {
     *     System.out.println("Days remaining: " + remaining.toDays());
     * }
     * }</pre>
     *
     * <p><b>Time Zone:</b> Operates on UTC millisecond timestamps, unaffected by time zones.</p>
     *
     * @param start the start calendar, must not be {@code null}.
     * @param end the end calendar, must not be {@code null}.
     * @return a {@link Duration} representing the time difference from {@code start} to {@code end},
     *         positive if {@code end} is after {@code start}, negative if {@code end} is before {@code start}.
     * @throws IllegalArgumentException if either calendar is {@code null}, or a non-lenient calendar contains invalid fields when its time is computed
     * @throws ArithmeticException if the millisecond difference between the two calendars overflows a {@code long}.
     * @see #between(java.util.Date, java.util.Date)
     * @see #between(java.time.temporal.Temporal, java.time.temporal.Temporal)
     * @see java.time.Duration#between(java.time.temporal.Temporal, java.time.temporal.Temporal)
     */
    public static Duration between(final java.util.Calendar start, final java.util.Calendar end) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(start, cs.start);
        N.checkArgNotNull(end, cs.end);

        return Duration.ofMillis(Numbers.subtractExact(end.getTimeInMillis(), start.getTimeInMillis()));
    }

    /**
     * Calculates the duration between two temporal objects by determining the time difference from the first temporal to the second.
     * The result represents the time interval as a {@link Duration} object, which can be positive (if {@code end} is
     * after {@code start}), negative (if {@code end} is before {@code start}), or zero (if both temporals represent the same instant).
     *
     * <p>An {@link Instant} start measures elapsed time on the UTC timeline, converting the end with
     * {@link Instant#from(java.time.temporal.TemporalAccessor)}. Other start types determine the interval
     * through {@code start.until(end, ChronoUnit.MILLIS)}.</p>
     *
     * <p><b>Sub-millisecond precision is discarded, truncating towards zero.</b> For example,
     * a 999-microsecond gap between two {@link java.time.Instant}
     * values yields {@link #ZERO}, and {@code -1999999} nanoseconds yields {@code -1} millisecond, not
     * {@code -2}. Use {@link java.time.Duration#between(Temporal, Temporal)} when the sub-millisecond part
     * matters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Measuring elapsed time
     * Instant start = Instant.ofEpochMilli(1_000L);
     * Instant end = Instant.ofEpochMilli(1_250L);
     * Duration elapsed = Duration.between(start, end);
     * long millisElapsed = elapsed.toMillis();   // returns 250
     *
     * // Calculating age
     * LocalDateTime birthDate = LocalDateTime.of(1990, java.time.Month.MAY, 15, 0, 0);
     * LocalDateTime today = LocalDateTime.now();
     * Duration age = Duration.between(birthDate, today);
     * long ageInDays = age.toDays();
     *
     * // Time until deadline
     * LocalDateTime now = LocalDateTime.now();
     * LocalDateTime deadline = LocalDateTime.of(2024, java.time.Month.DECEMBER, 31, 0, 0);
     * Duration remaining = Duration.between(now, deadline);
     * if (remaining.isNegative()) {
     *     System.out.println("Deadline has passed");
     * } else {
     *     System.out.println("Days remaining: " + remaining.toDays());
     * }
     * }</pre>
     *
     * @param start the start temporal, must not be {@code null}.
     * @param end the end temporal, must not be {@code null}.
     * @return a {@link Duration} representing the time difference from {@code start} to {@code end},
     *         positive if {@code end} is after {@code start}, negative if {@code end} is before {@code start}.
     * @throws IllegalArgumentException if either temporal is {@code null}.
     * @throws DateTimeException if the duration cannot be calculated (e.g., the temporal types are incompatible
     *         or do not support {@link ChronoUnit#MILLIS}).
     * @throws ArithmeticException if the calculated number of milliseconds overflows a {@code long}.
     * @see #between(java.util.Date, java.util.Date)
     * @see #between(java.util.Calendar, java.util.Calendar)
     * @see Temporal#until(java.time.temporal.Temporal, java.time.temporal.TemporalUnit)
     * @see TemporalUnit#between(Temporal, Temporal)
     * @see ChronoUnit#between(Temporal, Temporal)
     * @see java.time.Duration#between(java.time.temporal.Temporal, java.time.temporal.Temporal)
     */
    public static Duration between(final Temporal start, final Temporal end) throws IllegalArgumentException, DateTimeException, ArithmeticException {
        N.checkArgNotNull(start, cs.start);
        N.checkArgNotNull(end, cs.end);

        if (start instanceof Instant first) {
            final Instant last = Instant.from(end);
            long seconds = last.getEpochSecond() - first.getEpochSecond();
            int nanos = last.getNano() - first.getNano();
            // Give both components the same sign before truncating toward zero.
            if (seconds > 0 && nanos < 0) {
                seconds--;
                nanos += 1_000_000_000;
            } else if (seconds < 0 && nanos > 0) {
                seconds++;
                nanos -= 1_000_000_000;
            }
            if (Math.abs(seconds) < Long.MAX_VALUE / MILLIS_PER_SECOND) {
                return create(seconds * MILLIS_PER_SECOND + nanos / 1_000_000);
            }
            // Keep the exact overflow diagnostic and cause at the millisecond limits.
            return from(java.time.Duration.ofSeconds(seconds, nanos));
        }

        return Duration.ofMillis(start.until(end, ChronoUnit.MILLIS));
    }

    /**
     * Checks if this duration represents zero time.
     * <p>
     * A duration is considered zero if its internal milliseconds value is exactly 0.
     * This is useful for checking if a duration represents no elapsed time.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration zero = Duration.ZERO;
     * boolean isZero = zero.isZero();  // returns true
     *
     * Duration fiveMinutes = Duration.ofMinutes(5);
     * boolean notZero = fiveMinutes.isZero();  // returns false
     *
     * Duration result = fiveMinutes.minus(fiveMinutes);
     * boolean isResultZero = result.isZero();  // returns true
     * }</pre>
     *
     * @return {@code true} if this duration is zero, {@code false} otherwise.
     */
    public boolean isZero() {
        return milliseconds == 0;
    }

    /**
     * Checks if this duration represents a negative amount of time.
     * <p>
     * A duration is considered negative if its internal milliseconds value is less than 0.
     * Negative durations can represent time intervals going backwards or time deficits.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration positive = Duration.ofHours(2);
     * boolean isNegative = positive.isNegative();  // returns false
     *
     * Duration negative = Duration.ofMinutes(-30);
     * boolean isNeg = negative.isNegative();  // returns true
     *
     * Duration diff = Duration.ofMinutes(10).minus(Duration.ofHours(1));
     * boolean isDiffNegative = diff.isNegative();  // returns true (-50 minutes)
     * }</pre>
     *
     * @return {@code true} if this duration is negative, {@code false} otherwise.
     */
    public boolean isNegative() {
        return milliseconds < 0;
    }

    /**
     * Returns a copy of this duration with the specified duration added.
     * <p>
     * This method adds the milliseconds value of the specified duration to this duration.
     * The addition is performed with overflow checking, throwing an ArithmeticException if the result would overflow.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * Duration thirtyMinutes = Duration.ofMinutes(30);
     * Duration total = twoHours.plus(thirtyMinutes);  // returns 2 hours 30 minutes
     *
     * Duration oneDay = Duration.ofDays(1);
     * Duration oneAndHalfDays = oneDay.plus(Duration.ofHours(12));  // returns 1.5 days
     * }</pre>
     *
     * @param duration the duration to add, must not be {@code null}.
     * @return a Duration based on this duration with the specified duration added.
     * @throws IllegalArgumentException if {@code duration} is {@code null}.
     * @throws ArithmeticException if numeric overflow occurs.
     */
    public Duration plus(final Duration duration) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(duration, cs.duration);

        return milliseconds == 0 && duration.milliseconds != 0 ? duration : plusMillis(duration.milliseconds);
    }

    /**
     * Returns a copy of this duration with the specified number of days added.
     * <p>
     * This method adds the specified number of days to this duration, where each day is treated as exactly 24 hours.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneWeek = Duration.ofDays(7);
     * Duration tenDays = oneWeek.plusDays(3);  // returns 10 days
     *
     * Duration twoHours = Duration.ofHours(2);
     * Duration oneDayTwoHours = twoHours.plusDays(1);  // returns 26 hours
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param daysToAdd the days to add, may be negative.
     * @return a Duration based on this duration with the specified days added.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration plusDays(final long daysToAdd) throws ArithmeticException {
        return addUnits(daysToAdd, MILLIS_PER_DAY, false);
    }

    /**
     * Returns a copy of this duration with the specified number of hours added.
     * <p>
     * This method adds the specified number of hours to this duration, where each hour is treated as exactly 60 minutes.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneDay = Duration.ofDays(1);
     * Duration oneDayThreeHours = oneDay.plusHours(3);  // returns 27 hours
     *
     * Duration twoHours = Duration.ofHours(2);
     * Duration fiveHours = twoHours.plusHours(3);  // returns 5 hours
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param hoursToAdd the hours to add, may be negative.
     * @return a Duration based on this duration with the specified hours added.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration plusHours(final long hoursToAdd) throws ArithmeticException {
        return addUnits(hoursToAdd, MILLIS_PER_HOUR, false);
    }

    /**
     * Returns a copy of this duration with the specified number of minutes added.
     * <p>
     * This method adds the specified number of minutes to this duration, where each minute is treated as exactly 60 seconds.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneHour = Duration.ofHours(1);
     * Duration oneHourFifteen = oneHour.plusMinutes(15);  // returns 75 minutes
     *
     * Duration thirtyMinutes = Duration.ofMinutes(30);
     * Duration twoHours = thirtyMinutes.plusMinutes(90);  // returns 120 minutes
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param minutesToAdd the minutes to add, may be negative.
     * @return a Duration based on this duration with the specified minutes added.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration plusMinutes(final long minutesToAdd) throws ArithmeticException {
        return addUnits(minutesToAdd, MILLIS_PER_MINUTE, false);
    }

    /**
     * Returns a copy of this duration with the specified number of seconds added.
     * <p>
     * This method adds the specified number of seconds to this duration, where each second is treated as exactly 1000 milliseconds.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneMinute = Duration.ofMinutes(1);
     * Duration oneMinuteFifteen = oneMinute.plusSeconds(15);  // returns 75 seconds
     *
     * Duration tenSeconds = Duration.ofSeconds(10);
     * Duration oneMinuteTen = tenSeconds.plusSeconds(60);  // returns 70 seconds
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param secondsToAdd the seconds to add, may be negative.
     * @return a Duration based on this duration with the specified seconds added.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration plusSeconds(final long secondsToAdd) throws ArithmeticException {
        return addUnits(secondsToAdd, MILLIS_PER_SECOND, false);
    }

    /**
     * Returns a copy of this duration with the specified number of milliseconds added.
     * <p>
     * This method performs the addition with overflow checking, throwing an ArithmeticException if the result would overflow.
     * If the millisToAdd parameter is 0, this method returns the current instance for efficiency.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneSecond = Duration.ofSeconds(1);
     * Duration onePointFive = oneSecond.plusMillis(500);  // returns 1500 milliseconds
     *
     * Duration halfSecond = Duration.ofMillis(500);
     * Duration twoSeconds = halfSecond.plusMillis(1500);  // returns 2000 milliseconds
     * }</pre>
     *
     * @param millisToAdd the milliseconds to add, may be negative.
     * @return a Duration based on this duration with the specified milliseconds added, or this instance if millisToAdd is 0.
     * @throws ArithmeticException if numeric overflow occurs during the addition.
     */
    public Duration plusMillis(final long millisToAdd) throws ArithmeticException {
        if (millisToAdd == 0) {
            return this;
        }

        return create(Numbers.addExact(milliseconds, millisToAdd));
    }

    /**
     * Returns a copy of this duration with the specified duration subtracted.
     * <p>
     * This method subtracts the milliseconds value of the specified duration from this duration.
     * The subtraction is performed with overflow checking, throwing an ArithmeticException if the result would overflow.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * Duration thirtyMinutes = Duration.ofMinutes(30);
     * Duration oneHourThirty = twoHours.minus(thirtyMinutes);  // returns 90 minutes
     *
     * Duration oneDay = Duration.ofDays(1);
     * Duration twentyTwoHours = oneDay.minus(Duration.ofHours(2));  // returns 22 hours
     * }</pre>
     *
     * @param duration the duration to subtract, must not be {@code null}.
     * @return a Duration based on this duration with the specified duration subtracted.
     * @throws IllegalArgumentException if {@code duration} is {@code null}.
     * @throws ArithmeticException if numeric overflow occurs.
     */
    public Duration minus(final Duration duration) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(duration, cs.duration);

        return minusMillis(duration.milliseconds);
    }

    /**
     * Returns a copy of this duration with the specified number of days subtracted.
     * <p>
     * This method subtracts the specified number of days from this duration, where each day is treated as exactly 24 hours.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration tenDays = Duration.ofDays(10);
     * Duration sevenDays = tenDays.minusDays(3);  // returns 7 days
     *
     * Duration oneDay = Duration.ofDays(1);
     * Duration negativeDay = oneDay.minusDays(2);  // returns -1 day
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param daysToSubtract the days to subtract, may be negative.
     * @return a Duration based on this duration with the specified days subtracted.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration minusDays(final long daysToSubtract) throws ArithmeticException {
        return addUnits(daysToSubtract, MILLIS_PER_DAY, true);
    }

    /**
     * Returns a copy of this duration with the specified number of hours subtracted.
     * <p>
     * This method subtracts the specified number of hours from this duration, where each hour is treated as exactly 60 minutes.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneDay = Duration.ofDays(1);
     * Duration twentyHours = oneDay.minusHours(4);  // returns 20 hours
     *
     * Duration twoHours = Duration.ofHours(2);
     * Duration negativeHour = twoHours.minusHours(3);  // returns -1 hour
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param hoursToSubtract the hours to subtract, may be negative.
     * @return a Duration based on this duration with the specified hours subtracted.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration minusHours(final long hoursToSubtract) throws ArithmeticException {
        return addUnits(hoursToSubtract, MILLIS_PER_HOUR, true);
    }

    /**
     * Returns a copy of this duration with the specified number of minutes subtracted.
     * <p>
     * This method subtracts the specified number of minutes from this duration, where each minute is treated as exactly 60 seconds.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneHour = Duration.ofHours(1);
     * Duration fortyFiveMinutes = oneHour.minusMinutes(15);  // returns 45 minutes
     *
     * Duration thirtyMinutes = Duration.ofMinutes(30);
     * Duration negativeMinutes = thirtyMinutes.minusMinutes(45);  // returns -15 minutes
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param minutesToSubtract the minutes to subtract, may be negative.
     * @return a Duration based on this duration with the specified minutes subtracted.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration minusMinutes(final long minutesToSubtract) throws ArithmeticException {
        return addUnits(minutesToSubtract, MILLIS_PER_MINUTE, true);
    }

    /**
     * Returns a copy of this duration with the specified number of seconds subtracted.
     * <p>
     * This method subtracts the specified number of seconds from this duration, where each second is treated as exactly 1000 milliseconds.
     * The calculation rejects only a final millisecond result outside the signed long range.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoMinutes = Duration.ofMinutes(2);
     * Duration oneMinuteFortyFive = twoMinutes.minusSeconds(15);  // returns 105 seconds
     *
     * Duration thirtySeconds = Duration.ofSeconds(30);
     * Duration negativeSeconds = thirtySeconds.minusSeconds(45);  // returns -15 seconds
     * }</pre>
     *
     * <p>Overflow is checked on the complete millisecond result; an oversized intermediate unit conversion alone does not cause failure.</p>
     *
     * @param secondsToSubtract the seconds to subtract, may be negative.
     * @return a Duration based on this duration with the specified seconds subtracted.
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    public Duration minusSeconds(final long secondsToSubtract) throws ArithmeticException {
        return addUnits(secondsToSubtract, MILLIS_PER_SECOND, true);
    }

    /**
     * @throws ArithmeticException if the resulting duration in milliseconds is outside the {@code long} range
     */
    private Duration addUnits(final long amount, final long unitMillis, final boolean subtract) throws ArithmeticException {
        if (amount == 0) {
            return this;
        }

        final long scaled;
        try {
            scaled = Math.multiplyExact(amount, unitMillis);
        } catch (final ArithmeticException overflow) {
            // The scaled operand may overflow even when cancellation makes the complete result fit.
            final java.math.BigInteger bigScaled = java.math.BigInteger.valueOf(amount).multiply(java.math.BigInteger.valueOf(unitMillis));
            final java.math.BigInteger base = java.math.BigInteger.valueOf(milliseconds);
            return create((subtract ? base.subtract(bigScaled) : base.add(bigScaled)).longValueExact());
        }

        return subtract ? minusMillis(scaled) : plusMillis(scaled);
    }

    /**
     * Returns a copy of this duration with the specified number of milliseconds subtracted.
     * <p>
     * This method performs the subtraction with overflow checking, throwing an ArithmeticException if the result would overflow.
     * If the millisToSubtract parameter is 0, this method returns the current instance for efficiency.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneSecond = Duration.ofSeconds(1);
     * Duration halfSecond = oneSecond.minusMillis(500);  // returns 500 milliseconds
     *
     * Duration base = Duration.ofMillis(500);
     * Duration negativeMillis = base.minusMillis(750);  // returns -250 milliseconds
     * }</pre>
     *
     * @param millisToSubtract the milliseconds to subtract, may be negative.
     * @return a Duration based on this duration with the specified milliseconds subtracted, or this instance if millisToSubtract is 0.
     * @throws ArithmeticException if numeric overflow occurs during the subtraction.
     */
    public Duration minusMillis(final long millisToSubtract) throws ArithmeticException {
        if (millisToSubtract == 0) {
            return this;
        }

        return create(Numbers.subtractExact(milliseconds, millisToSubtract));
    }

    /**
     * Returns a copy of this duration multiplied by the scalar.
     * <p>
     * This method multiplies the duration by the specified value with overflow checking.
     * Special cases:
     * </p>
     * <ul>
     *   <li>If the multiplicand is 0, returns the ZERO constant</li>
     *   <li>If the multiplicand is 1, returns this instance</li>
     *   <li>Otherwise, returns a Duration with the multiplied value</li>
     * </ul>
     * <p>This instance is immutable and unaffected by this method call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneHour = Duration.ofHours(1);
     * Duration threeHours = oneHour.multipliedBy(3);  // returns 3 hours
     *
     * Duration fiveMinutes = Duration.ofMinutes(5);
     * Duration twentyMinutes = fiveMinutes.multipliedBy(4);  // returns 20 minutes
     *
     * Duration twoHours = Duration.ofHours(2);
     * Duration negativeTwoHours = twoHours.multipliedBy(-1);  // returns -2 hours
     * }</pre>
     *
     * @param multiplicand the value to multiply the duration by, positive or negative.
     * @return a Duration based on this duration multiplied by the specified scalar.
     * @throws ArithmeticException if numeric overflow occurs during the multiplication.
     */
    public Duration multipliedBy(final long multiplicand) throws ArithmeticException {
        if (multiplicand == 0) {
            return ZERO;
        } else if (multiplicand == 1) {
            return this;
        }

        return create(Numbers.multiplyExact(milliseconds, multiplicand));
    }

    /**
     * Returns a copy of this duration divided by the specified value.
     * <p>
     * This method divides the duration by the specified value using integer division, which truncates towards zero.
     * Special cases:
     * </p>
     * <ul>
     *   <li>If the divisor is 0, throws ArithmeticException</li>
     *   <li>If the divisor is 1, returns this instance</li>
     *   <li>Otherwise, returns a Duration with the divided value (truncated)</li>
     * </ul>
     * <p>This instance is immutable and unaffected by this method call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * Duration oneHour = twoHours.dividedBy(2);  // returns 1 hour
     *
     * Duration tenMinutes = Duration.ofMinutes(10);
     * Duration twoMinutes = tenMinutes.dividedBy(5);  // returns 2 minutes
     *
     * Duration fiveSeconds = Duration.ofSeconds(5);
     * Duration oneSecond = fiveSeconds.dividedBy(5);  // returns 1 second
     * }</pre>
     *
     * @param divisor the value to divide the duration by, positive or negative but not zero.
     * @return a Duration based on this duration divided by the specified divisor.
     * @throws ArithmeticException if the divisor is zero, or if the divisor is {@code -1} and this
     *         duration equals {@code Long.MIN_VALUE} milliseconds (negation would overflow).
     */
    public Duration dividedBy(final long divisor) throws ArithmeticException {
        if (divisor == 0) {
            throw new ArithmeticException("Cannot divide by zero");
        } else if (divisor == 1) {
            return this;
        } else if (divisor == -1) {
            // Long.MIN_VALUE / -1 overflows silently (JLS 15.17.2); negated() routes through
            // checked negation and throws ArithmeticException per the class contract.
            return negated();
        }

        return create(milliseconds / divisor);
    }

    /**
     * Returns a copy of this duration with the length negated.
     * <p>
     * This method returns a duration with the opposite sign. For example:
     * </p>
     * <ul>
     *   <li>A positive duration becomes negative</li>
     *   <li>A negative duration becomes positive</li>
     *   <li>Zero remains zero</li>
     * </ul>
     * <p>This method is equivalent to {@code multipliedBy(-1)}.
     * This instance is immutable and unaffected by this method call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * Duration negativeTwoHours = twoHours.negated();  // returns -2 hours
     *
     * Duration negativeOneHour = Duration.ofHours(-1);
     * Duration oneHour = negativeOneHour.negated();   // returns 1 hour
     *
     * Duration zero = Duration.ZERO.negated();        // returns 0 (zero stays zero)
     * }</pre>
     *
     * @return a Duration based on this duration with the amount negated.
     * @throws ArithmeticException if numeric overflow occurs (only when the duration equals Long.MIN_VALUE milliseconds).
     */
    public Duration negated() throws ArithmeticException {
        if (milliseconds == 0) {
            return ZERO;
        }

        return create(Math.negateExact(milliseconds));
    }

    /**
     * Returns the non-negative magnitude of this duration.
     * <p>
     * This method returns the absolute value of the duration. If the duration is already positive or zero,
     * it returns this instance. If the duration is negative, it returns a negated copy.
     * This instance is immutable and unaffected by this method call.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * Duration absTwoHours = twoHours.abs();  // returns 2 hours (unchanged)
     *
     * Duration negativeOneHour = Duration.ofHours(-1);
     * Duration oneHour = negativeOneHour.abs();  // returns 1 hour (now positive)
     *
     * Duration diff = Duration.ofMinutes(30).minus(Duration.ofHours(1));
     * Duration absoluteDiff = diff.abs();  // returns 30 minutes (positive)
     * }</pre>
     *
     * @return a Duration based on this duration with an absolute length.
     * @throws ArithmeticException if numeric overflow occurs (only when the duration equals Long.MIN_VALUE milliseconds).
     */
    public Duration abs() throws ArithmeticException {
        return isNegative() ? negated() : this;
    }

    /**
     * Gets the number of days in this duration.
     * <p>
     * This returns the total number of days in the duration by dividing the total milliseconds by 86,400,000.
     * The result is truncated towards zero, so partial days are ignored.
     * For example, a duration of 25 hours would return 1 day.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneWeek = Duration.ofDays(7);
     * long days = oneWeek.toDays();  // returns 7
     *
     * Duration thirtyHours = Duration.ofHours(30);
     * long daysInThirtyHours = thirtyHours.toDays();  // returns 1 (truncated)
     *
     * Duration oneDay = Duration.ofDays(1).plusHours(12);
     * long daysCount = oneDay.toDays();  // returns 1 (partial day ignored)
     * }</pre>
     *
     * @return the number of days in the duration, may be negative.
     */
    public long toDays() {
        return milliseconds / MILLIS_PER_DAY;
    }

    /**
     * Gets the number of hours in this duration.
     * <p>
     * This returns the total number of hours in the duration by dividing the total milliseconds by 3,600,000.
     * The result is truncated towards zero, so partial hours are ignored.
     * For example, a duration of 90 minutes would return 1 hour.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * long hours = twoHours.toHours();  // returns 2
     *
     * Duration ninetyMinutes = Duration.ofMinutes(90);
     * long hoursInNinety = ninetyMinutes.toHours();  // returns 1 (truncated)
     *
     * Duration oneDay = Duration.ofDays(1);
     * long hoursInDay = oneDay.toHours();  // returns 24
     * }</pre>
     *
     * @return the number of hours in the duration, may be negative.
     */
    public long toHours() {
        return milliseconds / MILLIS_PER_HOUR;
    }

    /**
     * Gets the number of minutes in this duration.
     * <p>
     * This returns the total number of minutes in the duration by dividing the total milliseconds by 60,000.
     * The result is truncated towards zero, so partial minutes are ignored.
     * For example, a duration of 90 seconds would return 1 minute.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration twoHours = Duration.ofHours(2);
     * long minutes = twoHours.toMinutes();  // returns 120
     *
     * Duration ninetySeconds = Duration.ofSeconds(90);
     * long minutesInNinety = ninetySeconds.toMinutes();  // returns 1 (truncated)
     *
     * Duration fiveMinutes = Duration.ofMinutes(5);
     * long minutesCount = fiveMinutes.toMinutes();  // returns 5
     * }</pre>
     *
     * @return the number of minutes in the duration, may be negative.
     */
    public long toMinutes() {
        return milliseconds / MILLIS_PER_MINUTE;
    }

    /**
     * Gets the number of seconds in this duration.
     * <p>
     * This returns the total number of seconds in the duration by dividing the total milliseconds by 1,000.
     * The result is truncated towards zero, so partial seconds are ignored.
     * For example, a duration of 1,500 milliseconds would return 1 second.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration fiveMinutes = Duration.ofMinutes(5);
     * long seconds = fiveMinutes.toSeconds();  // returns 300
     *
     * Duration fifteenHundredMillis = Duration.ofMillis(1500);
     * long secondsInFifteen = fifteenHundredMillis.toSeconds();  // returns 1 (truncated)
     *
     * Duration oneHour = Duration.ofHours(1);
     * long secondsInHour = oneHour.toSeconds();  // returns 3600
     * }</pre>
     *
     * @return the number of seconds in the duration, may be negative.
     */
    public long toSeconds() {
        return milliseconds / MILLIS_PER_SECOND;
    }

    /**
     * Gets the number of milliseconds in this duration.
     * <p>
     * This returns the total length of the duration in milliseconds, which is how the duration
     * is internally stored. This is the most precise representation of the duration.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneSecond = Duration.ofSeconds(1);
     * long millis = oneSecond.toMillis();  // returns 1000
     *
     * Duration halfSecond = Duration.ofMillis(500);
     * long millisCount = halfSecond.toMillis();  // returns 500
     *
     * Duration fiveMinutes = Duration.ofMinutes(5);
     * long millisInFive = fiveMinutes.toMillis();  // returns 300000
     * }</pre>
     *
     * @return the number of milliseconds in the duration, may be negative.
     */
    public long toMillis() {
        return milliseconds;
    }

    /**
     * Gets the number of days in this duration (whole days component).
     * <p>
     * This is identical to {@link #toDays()} and is provided for naming symmetry with the part-based accessors
     * {@link #toHoursPart()}, {@link #toMinutesPart()}, {@link #toSecondsPart()}, and {@link #toMillisPart()}.
     * Days are the largest unit handled by this class, so there is no enclosing unit to take a remainder against.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration d = Duration.ofDays(1).plusHours(2);
     * long daysPart = d.toDaysPart();  // returns 1
     * }</pre>
     *
     * @return the number of whole days in the duration, may be negative.
     * @see #toDays()
     * @see java.time.Duration#toDaysPart()
     */
    public long toDaysPart() {
        return milliseconds / MILLIS_PER_DAY;
    }

    /**
     * Gets the number of hours within a day in this duration (the part of the hour count that does not form a whole day).
     * <p>
     * The returned value is in the range -23 to 23 (inclusive). For example, a duration of 25 hours returns 1.
     * Total milliseconds are divided into hours with truncation toward zero, then reduced modulo 24.
     * Unlike the JDK's normalized seconds representation, negative fractional seconds do not round down:
     * {@code Duration.ofMillis(-3599999).toHoursPart()} returns 0; the JDK equivalent returns -1.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration d = Duration.ofDays(1).plusHours(2);
     * int hoursPart = d.toHoursPart();  // returns 2 (not 26)
     * }</pre>
     *
     * @return the hours-of-day part of the duration, from -23 to 23.
     * @see #toHours()
     * @see java.time.Duration#toHoursPart()
     */
    public int toHoursPart() {
        return (int) (toHours() % 24);
    }

    /**
     * Gets the number of minutes within an hour in this duration (the part of the minute count that does not form a whole hour).
     * <p>
     * The returned value is in the range -59 to 59 (inclusive). Total milliseconds are divided into minutes
     * with truncation toward zero, then reduced modulo 60. Unlike the JDK's normalized seconds representation,
     * {@code Duration.ofMillis(-59999).toMinutesPart()} returns 0; the JDK equivalent returns -1.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration d = Duration.ofHours(1).plusMinutes(30);
     * int minutesPart = d.toMinutesPart();  // returns 30 (not 90)
     * }</pre>
     *
     * @return the minutes-of-hour part of the duration, from -59 to 59.
     * @see #toMinutes()
     * @see java.time.Duration#toMinutesPart()
     */
    public int toMinutesPart() {
        return (int) (toMinutes() % 60);
    }

    /**
     * Gets the number of seconds within a minute in this duration (the part of the second count that does not form a whole minute).
     * <p>
     * The returned value is in the range -59 to 59 (inclusive). It is calculated from
     * {@link #toSeconds()}, which truncates fractional seconds toward zero. Consequently, for a
     * negative duration with a fractional second this can differ from
     * {@code java.time.Duration.toSecondsPart()}, whose internal seconds field is floor-normalized.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration d = Duration.ofMinutes(1).plusSeconds(15);
     * int secondsPart = d.toSecondsPart();  // returns 15 (not 75)
     * }</pre>
     *
     * @return the seconds-of-minute part of the duration, from -59 to 59.
     * @see #toSeconds()
     * @see java.time.Duration#toSecondsPart()
     */
    public int toSecondsPart() {
        return (int) (toSeconds() % 60);
    }

    /**
     * Gets the number of milliseconds within a second in this duration (the part of the millisecond count that does not form a whole second).
     * <p>
     * The returned value is in the range -999 to 999 (inclusive) and is the signed remainder of
     * the total millisecond value. For a negative duration with a sub-second remainder this differs from
     * {@code java.time.Duration.toMillisPart()}, which derives a non-negative part from its
     * normalized nanosecond field.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration d = Duration.ofSeconds(1).plusMillis(500);
     * int millisPart = d.toMillisPart();  // returns 500 (not 1500)
     * }</pre>
     *
     * @return the milliseconds-of-second part of the duration, from -999 to 999.
     * @see #toMillis()
     * @see java.time.Duration#toMillisPart()
     */
    public int toMillisPart() {
        return (int) (milliseconds % MILLIS_PER_SECOND);
    }

    /**
     * Converts this {@code Duration} to a {@code java.time.Duration}.
     * <p>
     * This method creates a new {@code java.time.Duration} instance representing the same amount of time
     * as this Duration. The resulting JDK object can represent finer precision, but this conversion
     * contributes only the millisecond value stored here.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration d = Duration.ofHours(2);
     * java.time.Duration jdkDuration = d.toJdkDuration();   // returns 2 hours
     * }</pre>
     *
     * @return a {@code java.time.Duration} with the same milliseconds value, not {@code null}.
     */
    public java.time.Duration toJdkDuration() {
        return java.time.Duration.ofMillis(milliseconds);
    }

    /**
     * Compares this duration to another duration based on their length.
     * <p>
     * The comparison is based on the total length of the durations in milliseconds.
     * The comparison uses the signed millisecond values: any negative duration compares
     * less than any positive duration.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Duration oneHour = Duration.ofHours(1);
     * Duration thirtyMinutes = Duration.ofMinutes(30);
     *
     * int cmp = oneHour.compareTo(thirtyMinutes);            // returns > 0 (1 hour > 30 min)
     * int cmp2 = thirtyMinutes.compareTo(oneHour);           // returns < 0 (30 min < 1 hour)
     * int cmp3 = oneHour.compareTo(Duration.ofMinutes(60));  // returns == 0 (equal)
     *
     * // Sorting durations
     * List<Duration> times = Arrays.asList(
     *     Duration.ofHours(2), Duration.ofMinutes(30), Duration.ofSeconds(10));
     * Collections.sort(times);   // times is now ordered: [10s, 30m, 2h]
     * }</pre>
     *
     * @param other the other duration to compare to, must not be {@code null}.
     * @return the comparator value, negative if less, positive if greater, zero if equal.
     * @throws NullPointerException if {@code other} is {@code null}, as required by
     *         {@link Comparable#compareTo(Object)}.
     */
    @Override
    public int compareTo(final Duration other) throws NullPointerException {
        // NullPointerException, not this library's usual IllegalArgumentException: Comparable#compareTo
        // specifies NPE for a null argument, and generic code (sorting, TreeMap) is written against that.
        N.requireNonNull(other, cs.other);

        return Long.compare(milliseconds, other.milliseconds);
    }

    /**
     * Checks if this duration is equal to another duration.
     * <p>
     * The comparison is based on the total length of the durations in milliseconds.
     * Two durations are considered equal if they represent the exact same amount of time.
     * </p>
     *
     * @param obj the object to check, {@code null} returns {@code false}.
     * @return {@code true} if {@code obj} is a {@code Duration} representing the same length of time, {@code false} otherwise.
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        return obj instanceof Duration other && other.milliseconds == milliseconds;
    }

    /**
     * Returns a hash code for this duration.
     * <p>
     * The hash code is calculated based on the total milliseconds value of the duration.
     * Equal durations will have the same hash code.
     * </p>
     *
     * @return a suitable hash code.
     */
    @Override
    public int hashCode() {
        return Long.hashCode(milliseconds);
    }

    /**
     * Returns a string representation of this duration using ISO-8601 seconds based representation.
     * <p>
     * The format of the returned string will be {@code [-]PTnHnMnS}, where:
     * </p>
     * <ul>
     *   <li>P is the duration designator (historically called "period") placed at the start</li>
     *   <li>An optional leading minus sign before P negates the entire duration</li>
     *   <li>T is the time designator that precedes the time components</li>
     *   <li>H represents hours and is shown only if non-zero</li>
     *   <li>M represents minutes and is shown only if non-zero</li>
     *   <li>S represents seconds. The seconds component is omitted when seconds and milliseconds are both zero and at least one of hours or minutes has been emitted; otherwise it is shown (even if zero)</li>
     * </ul>
     * <p>Examples:</p>
     * <ul>
     *   <li>"PT0S" - zero duration</li>
     *   <li>"PT1H" - 1 hour</li>
     *   <li>"PT1H30M" - 1 hour and 30 minutes</li>
     *   <li>"PT1H30M25S" - 1 hour, 30 minutes and 25 seconds</li>
     *   <li>"PT25.500S" - 25.5 seconds (25 seconds and 500 milliseconds); milliseconds are always padded to 3 digits</li>
     *   <li>"-PT0.500S" - negative 500 milliseconds; the leading '-' negates the whole duration</li>
     * </ul>
     *
     * <p><b>Difference from {@code java.time.Duration.toString()}:</b> the JDK signs each component
     * individually, so {@code java.time.Duration.ofMillis(-90500)} prints {@code "PT-1M-30.5S"}, while
     * this class emits a single leading sign and non-negative components: {@code "-PT1M30.500S"}. The
     * JDK also trims trailing zeros in the fractional second where this class always pads to three
     * digits.</p>
     *
     * <p>This representation round-trips through the JDK parser.
     * {@code java.time.Duration.parse(d.toString())} reproduces {@code d} exactly for every
     * {@code Duration}, including {@link Long#MIN_VALUE} and {@link Long#MAX_VALUE} milliseconds.</p>
     *
     * @return an ISO-8601 representation of this duration, not {@code null}.
     * @see java.time.Duration#parse(CharSequence)
     * @see #toJdkDuration()
     */
    @Override
    public String toString() {
        if (milliseconds == 0) {
            return "PT0S";
        }

        // Use the absolute value for component decomposition so that each field is non-negative.
        // A single sign before P negates the whole ISO-8601 duration. Placing that sign after
        // "PT" would only negate the first component when parsed (for example,
        // "PT-1M30.500S" represents -29.5 seconds, not -90.5 seconds).
        // Both components fit even when the magnitude of milliseconds itself exceeds Long.MAX_VALUE.
        final long hours = Math.abs(milliseconds / MILLIS_PER_HOUR);
        final long remainder = Math.abs(milliseconds % MILLIS_PER_HOUR);

        final int minutes = (int) (remainder / MILLIS_PER_MINUTE);
        final int seconds = (int) ((remainder % MILLIS_PER_MINUTE) / MILLIS_PER_SECOND);
        final int millis = (int) (remainder % MILLIS_PER_SECOND);

        final String prefix = milliseconds < 0 ? "-PT" : "PT";
        if (seconds == 0 && millis == 0) {
            if (minutes == 0) {
                return prefix + hours + 'H';
            }
            return hours == 0 ? prefix + minutes + 'M' : prefix + hours + 'H' + minutes + 'M';
        }
        final String padding = millis < 10 ? "00" : millis < 100 ? "0" : "";
        if (hours == 0 && minutes == 0) {
            return millis == 0 ? prefix + seconds + 'S' : prefix + seconds + '.' + padding + millis + 'S';
        }

        final StringBuilder sb = new StringBuilder(28).append(prefix);

        if (hours != 0) {
            sb.append(hours).append('H');
        }

        if (minutes != 0) {
            sb.append(minutes).append('M');
        }

        sb.append(seconds);

        if (millis > 0) {
            sb.append('.').append(padding).append(millis);
        }

        sb.append('S');

        return sb.toString();
    }
}
