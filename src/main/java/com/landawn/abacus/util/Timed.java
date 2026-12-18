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

/**
 * An immutable container that holds a value paired with a timestamp.
 * This class is useful for tracking when a value was created or last updated,
 * implementing caching mechanisms, or maintaining temporal data.
 *
 * <p>{@link #of(Object)} and {@link Observer#timestamp()} record milliseconds since the Unix
 * epoch. {@link Observer#timeInterval()} stores elapsed milliseconds in the same field.
 * The producer determines which interpretation applies.</p>
 *
 * <p>The value reference and millisecond count are fixed. The container retains the original
 * value, which may itself be mutable.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a timed value with current timestamp
 * Timed<String> timedData = Timed.of("Hello World");
 *
 * // Create a timed value with specific timestamp
 * long specificTime = System.currentTimeMillis() - 3600000;  // 1 hour ago
 * Timed<Integer> timedCount = Timed.of(42, specificTime);
 *
 * // Access value and timestamp
 * String data = timedData.value();
 * long when = timedData.timestamp();
 * }</pre>
 *
 * @param <T> the type of the value being timed
 */
@com.landawn.abacus.annotation.Immutable
public final class Timed<T> implements Immutable {

    private final long timeInMillis;

    private final T value;

    /**
     * Package-private constructor. Use the static factory methods {@link #of(Object)} or
     * {@link #of(Object, long)} to create instances.
     *
     * @param value the value to associate with a timestamp; can be {@code null}.
     * @param timeInMillis the time in milliseconds, recorded as supplied
     */
    Timed(final T value, final long timeInMillis) {
        this.value = value;
        this.timeInMillis = timeInMillis;
    }

    /**
     * Creates a new Timed instance with the specified value and the current system time.
     * The timestamp is captured at the moment this method is called.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Timed<String> message = Timed.of("System started");
     * Timed<List<String>> snapshot = Timed.of(List.of("alice", "bob"));
     * }</pre>
     *
     * @param <T> the type of the value.
     * @param value the value to associate with the current timestamp; can be {@code null}.
     * @return a new Timed instance containing the value and current timestamp.
     * @see #of(Object, long)
     */
    public static <T> Timed<T> of(final T value) {
        return new Timed<>(value, System.currentTimeMillis());
    }

    /**
     * Creates a new Timed instance with the specified value and timestamp.
     * This allows creating timed values with historical timestamps or timestamps
     * from external sources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create with a past timestamp
     * long yesterday = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1);
     * Timed<String> historicalEvent = Timed.of("Event occurred", yesterday);
     *
     * // Create from a database-style timestamp
     * long dbTimestamp = java.sql.Timestamp.valueOf("2025-01-15 10:30:00").getTime();
     * Timed<String> timedUser = Timed.of("Alice", dbTimestamp);
     * }</pre>
     *
     * @param <T> the type of the value.
     * @param value the value to associate with the timestamp; can be {@code null}.
     * @param timeInMillis the time in milliseconds, recorded as supplied
     * @return a new Timed instance containing the value and specified timestamp.
     * @see #of(Object)
     */
    public static <T> Timed<T> of(final T value, final long timeInMillis) {
        return new Timed<>(value, timeInMillis);
    }

    /**
     * Returns the timestamp associated with this timed value.
     * The result is an epoch timestamp for {@link #of(Object)} and the supplied count
     * for {@link #of(Object, long)}, including elapsed intervals from {@link Observer#timeInterval()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Timed<String> timedData = Timed.of("data");
     * long age = System.currentTimeMillis() - timedData.timestamp();
     * System.out.println("Data is " + age + " milliseconds old");
     * }</pre>
     *
     * @return the stored time in milliseconds
     * @see #value()
     */
    public long timestamp() {
        return timeInMillis;
    }

    /**
     * Returns the value contained in this timed instance.
     * The returned value may be {@code null} if {@code null} was provided when creating the instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Timed<String> timedUser = Timed.of("Alice");
     * String user = timedUser.value();
     * System.out.println(user);
     * }</pre>
     *
     * @return the value associated with the timestamp; can be {@code null}.
     * @see #timestamp()
     */
    public T value() {
        return value;
    }

    /**
     * Returns a hash code value for this timed instance.
     * The hash code is computed based on both the timestamp and the value,
     * following the standard hash code contract for consistent behavior.
     *
     * <p>The hash code is calculated by combining the timestamp's hash code
     * (computed using XOR of its upper and lower 32 bits) with the value's hash code
     * using the standard multiplier of 31. If the value is {@code null}, its hash code is 0.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Timed<String> t1 = Timed.of("data", 1000L);
     * Timed<String> t2 = Timed.of("data", 1000L);
     * // t1.hashCode() == t2.hashCode() (equal objects have equal hash codes)
     * }</pre>
     *
     * @return a hash code value for this object.
     */
    @Override
    public int hashCode() {
        return 31 * Long.hashCode(timeInMillis) + N.hashCode(value);
    }

    /**
     * Indicates whether some other object is "equal to" this one.
     * Two {@code Timed} instances are considered equal if they have the same timestamp
     * and their values are equal (or both {@code null}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Timed<String> t1 = Timed.of("hello", 1000L);
     * Timed<String> t2 = Timed.of("hello", 1000L);
     * Timed<String> t3 = Timed.of("hello", 2000L);
     *
     * boolean same = t1.equals(t2);       // true: same value and timestamp
     * boolean different = t1.equals(t3);  // false: same value, different timestamp
     * }</pre>
     *
     * @param obj the reference object with which to compare.
     * @return {@code true} if this object is equal to the obj argument; {@code false} otherwise.
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof Timed<?> other) {
            return timeInMillis == other.timeInMillis && N.equals(value, other.value);
        }

        return false;
    }

    /**
     * Returns a string representation of this timed instance.
     * The string representation consists of the timestamp followed by a colon,
     * a space, and the string representation of the value.
     *
     * <p>Format: {@code "timestamp: value"}</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Timed<String> t = Timed.of("Hello", 1609459200000L);
     * System.out.println(t);   // prints "1609459200000: Hello"
     * }</pre>
     *
     * @return a string representation of this timed instance.
     */
    @Override
    public String toString() {
        return timeInMillis + ": " + N.toString(value);
    }
}
