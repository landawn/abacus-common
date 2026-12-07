/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.landawn.abacus.util;

import java.io.Serial;

/**
 * A mutable wrapper for a {@code long} value, providing methods to modify the wrapped value.
 *
 * <p>This class is useful in scenarios where you need to pass a long by reference,
 * accumulate values in lambda expressions, or store frequently changing long values
 * in collections without creating new Long objects.</p>
 *
 * <p><strong>Note: This class is NOT thread-safe.</strong> If multiple threads access a
 * MutableLong instance concurrently, and at least one thread modifies it, external
 * synchronization is required.</p>
 *
 * <p><strong>Note:</strong> This class has value-based {@code equals}/{@code hashCode} but is
 * mutable. Do not mutate an instance while it is in use as a key in a hash-based collection or as
 * an element of a hash set; changing the value can make the entry unreachable in its current
 * bucket.</p>
 *
 * <p>Arithmetic methods use ordinary Java {@code long} arithmetic; overflow and underflow
 * wrap around rather than throwing.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * MutableLong sum = MutableLong.of(0L);
 * list.forEach(item -> sum.add(item.getValue()));
 * System.out.println("Total: " + sum.value());
 * }</pre>
 *
 * <p>Note: This class is adapted from Apache Commons Lang.</p>
 *
 * @see Long
 * @see Number
 * @see Comparable
 * @see Mutable
 */
public final class MutableLong extends Number implements Comparable<MutableLong>, Mutable {

    @Serial
    private static final long serialVersionUID = 62986528375L;

    /**
     * The mutable long value.
     */
    private long value;

    /**
     * Constructs a new MutableLong with the default value of zero.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(0L);
     * }</pre>
     *
     */
    MutableLong() {
    }

    /**
     * Constructs a new MutableLong with the specified initial value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(1000000L);
     * }</pre>
     *
     * @param value the initial value to store
     */
    MutableLong(final long value) {
        this.value = value;
    }

    /**
     * Creates a new MutableLong instance with the specified value.
     * This is a factory method that provides a more fluent way to create instances.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong timestamp = MutableLong.of(System.currentTimeMillis());
     * }</pre>
     *
     * @param value the initial value
     * @return a new MutableLong instance containing the specified value
     */
    public static MutableLong of(final long value) {
        return new MutableLong(value);
    }

    /**
     * Returns the current long value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * long val = num.value();   // returns 42L
     * }</pre>
     *
     * @return the current long value
     */
    public long value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Gets the value as a primitive long.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * long val = num.getValue();         // returns 42L, value is unchanged
     *
     * num.setValue(7L);
     * val = num.getValue();              // returns 7L, value is unchanged
     *
     * MutableLong max = MutableLong.of(Long.MAX_VALUE);
     * val = max.getValue();              // returns 9223372036854775807L (Long.MAX_VALUE)
     * }</pre>
     *
     * @return the current long value
     * @deprecated replaced by {@link #value()}.
     */
    @Deprecated
    public long getValue() {
        return value;
    }

    /**
     * Sets the value to the specified long.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.setValue(20L);   // value is now 20L
     * }</pre>
     *
     * @param newValue the value to set
     */
    public void setValue(final long newValue) {
        this.value = newValue;
    }

    /**
     * Returns the current value and then sets the new value.
     *
     * <p><strong>Note:</strong> this is not atomic; it simply returns the previous value
     * and assigns the new one within a single method call. External synchronization is
     * required for concurrent use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long old = num.getAndSet(20L);   // returns 10L, value is now 20L
     * }</pre>
     *
     * @param newValue the new value to set
     * @return the value before it was updated
     */
    public long getAndSet(final long newValue) {
        final long result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Sets the value and then returns it.
     * This is useful when you want to update and immediately use the new value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long newVal = num.setAndGet(20L);   // returns 20L, value is now 20L
     * }</pre>
     *
     * @param newValue the new value to set
     * @return the new value after it has been set
     */
    public long setAndGet(final long newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Sets the value to {@code newValue} if the predicate evaluates to {@code true} when testing the current value.
     * If the predicate returns {@code false}, the value remains unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * boolean updated = num.setIf(v -> v < 15L, 20L);  // returns true, value is now 20L
     * updated = num.setIf(v -> v < 15L, 30L);          // returns false, value remains 20L
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to test the current value
     * @param newValue the new value to set if the condition is met
     * @return {@code true} if the value was updated, {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    public <E extends Exception> boolean setIf(final Throwables.LongPredicate<E> predicate, final long newValue) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(value)) {
            value = newValue;
            return true;
        }

        return false;
    }

    //-----------------------------------------------------------------------

    /**
     * Increments the value by one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.increment();   // value is now 11L
     * }</pre>
     *
     */
    public void increment() {
        value++;
    }

    /**
     * Decrements the value by one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.decrement();   // value is now 9L
     * }</pre>
     *
     */
    public void decrement() {
        value--;
    }

    //-----------------------------------------------------------------------

    /**
     * Adds the specified delta to the current value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.add(5L);   // value is now 15L
     * }</pre>
     *
     * @param delta the value to add to the current value
     */
    public void add(final long delta) {
        value += delta;
    }

    /**
     * Subtracts the specified delta from the current value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.subtract(3L);   // value is now 7L
     * }</pre>
     *
     * @param delta the value to subtract from the current value
     */
    public void subtract(final long delta) {
        value -= delta;
    }

    /**
     * Returns the current value and then increments it by one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long old = num.getAndIncrement();   // returns 10L, value is now 11L
     * }</pre>
     *
     * @return the value before incrementing
     */
    public long getAndIncrement() {
        return value++;
    }

    /**
     * Returns the current value and then decrements it by one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long old = num.getAndDecrement();   // returns 10L, value is now 9L
     * }</pre>
     *
     * @return the value before decrementing
     */
    public long getAndDecrement() {
        return value--;
    }

    /**
     * Increments the value by one and then returns it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long newVal = num.incrementAndGet();   // returns 11L, value is now 11L
     * }</pre>
     *
     * @return the value after incrementing
     */
    public long incrementAndGet() {
        return ++value;
    }

    /**
     * Decrements the value by one and then returns it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long newVal = num.decrementAndGet();   // returns 9L, value is now 9L
     * }</pre>
     *
     * @return the value after decrementing
     */
    public long decrementAndGet() {
        return --value;
    }

    /**
     * Returns the current value and then adds the specified delta to it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long old = num.getAndAdd(5L);   // returns 10L, value is now 15L
     * }</pre>
     *
     * @param delta the value to add to the current value
     * @return the previous value before adding
     */
    public long getAndAdd(final long delta) {
        final long prev = value;
        value += delta;
        return prev;
    }

    /**
     * Adds the specified delta to the current value and then returns it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long newVal = num.addAndGet(5L);   // returns 15L, value is now 15L
     * }</pre>
     *
     * @param delta the value to add to the current value
     * @return the new value after adding
     */
    public long addAndGet(final long delta) {
        return value += delta;
    }

    //-----------------------------------------------------------------------
    // shortValue and byteValue rely on Number implementation

    /**
     * Returns the value of this MutableLong as an int.
     * This may involve truncation of the high-order bits if the value exceeds the range
     * of an int ({@link Integer#MIN_VALUE} to {@link Integer#MAX_VALUE}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * int intVal = num.intValue();   // returns 42
     * }</pre>
     *
     * @return the numeric value represented by this object after conversion to type int
     */
    @Override
    public int intValue() {
        return (int) value;
    }

    /**
     * Returns the value of this MutableLong as a long.
     * This is the natural and exact representation since the internal value is stored as a long.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * long longVal = num.longValue();   // returns 42L
     * }</pre>
     *
     * @return the numeric value represented by this object after conversion to type long
     */
    @Override
    public long longValue() {
        return value;
    }

    /**
     * Returns the value of this MutableLong as a float.
     * This conversion may involve rounding and precision loss for large values due to
     * float's limited precision (24 significant bits).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * float val = num.floatValue();   // returns 42.0f
     * }</pre>
     *
     * @return the numeric value represented by this object after conversion to type float
     */
    @Override
    public float floatValue() {
        return value;
    }

    /**
     * Returns the value of this MutableLong as a double.
     * This conversion may involve rounding and precision loss for long values beyond the
     * exact representable range in double (approximately beyond 2^53).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * double val = num.doubleValue();   // returns 42.0
     * }</pre>
     *
     * @return the numeric value represented by this object after conversion to type double
     */
    @Override
    public double doubleValue() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Compares this MutableLong to another MutableLong in ascending order.
     * Returns a negative value if this value is less than the other, zero if equal,
     * or a positive value if this value is greater than the other.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong a = MutableLong.of(10L);
     * MutableLong b = MutableLong.of(20L);
     * int result = a.compareTo(b);   // returns negative value
     * }</pre>
     *
     * @param other the other MutableLong to compare to, not {@code null}
     * @return a negative integer, zero, or a positive integer as this value
     *         is less than, equal to, or greater than the specified MutableLong
     * @throws NullPointerException if {@code other} is {@code null}
     */
    @Override
    public int compareTo(final MutableLong other) throws NullPointerException {
        return Long.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Compares this object to the specified object for equality.
     * The result is {@code true} if and only if the argument is not {@code null},
     * is a {@code MutableLong} object, and contains the same {@code long} value as this object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong a = MutableLong.of(10L);
     * MutableLong b = MutableLong.of(10L);
     * boolean equal = a.equals(b);   // returns true
     * }</pre>
     *
     * @param obj the object to compare with, {@code null} returns false
     * @return {@code true} if the objects represent the same long value; {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableLong other && value == other.value;
    }

    /**
     * Returns a hash code for this MutableLong.
     * The hash code is computed using {@link Long#hashCode(long)} on the wrapped value,
     * ensuring consistency with the {@link #equals(Object)} method.
     *
     * <p>Note, however, that the value is mutable: do not mutate an instance while it is in use as a
     * key in a hash-based collection, because changing the value can make the entry unreachable in
     * its current bucket (see {@link Mutable}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * int hash = num.hashCode();   // returns Long.hashCode(42L)
     * }</pre>
     *
     * @return a hash code value for this object
     */
    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the String representation of this MutableLong's value.
     * The returned string is produced by calling {@link N#stringOf(long)} on the wrapped value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableLong num = MutableLong.of(42L);
     * String str = num.toString();   // returns "42"
     * }</pre>
     *
     * @return the string representation of the current value
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
