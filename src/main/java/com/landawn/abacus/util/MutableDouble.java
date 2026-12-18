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
 * A mutable wrapper for a {@code double} value. A method or lambda can update
 * the value through a shared reference, and the caller can read it with {@link #value()}.
 *
 * <p>Updates use Java {@code double} arithmetic. Rounding can leave the value unchanged,
 * and overflow can produce an infinity. Equality and ordering follow
 * {@link Double#compare(double, double)}. All NaNs compare equal, and negative zero
 * precedes positive zero.</p>
 *
 * <p>The inherited {@link Number#byteValue()} and {@link Number#shortValue()} methods
 * narrow the result of {@link #intValue()} to eight and sixteen bits, respectively.</p>
 *
 * <p><strong>Thread safety.</strong> This class is not thread-safe. If multiple threads
 * access the same instance and any thread modifies it, synchronize all access externally.
 * Operations such as {@link #getAndSet(double)} and {@link #getAndIncrement()} are not atomic.</p>
 *
 * <p><strong>Keys and set elements.</strong> Equality, hashing, and ordering depend on the
 * current value. Changing it while the wrapper is a map key or a set element can make
 * the entry unreachable. Remove the wrapper before changing its value.</p>
 *
 * <pre>{@code
 * MutableDouble sum = MutableDouble.of(0.0);
 * List.of(1.5, 2.0, 0.5).forEach(sum::add);
 * sum.value();  // 4.0
 * }</pre>
 *
 * <p>This class is adapted from Apache Commons Lang.</p>
 *
 * @see Double
 * @see Number
 * @see Comparable
 * @see Mutable
 */
public final class MutableDouble extends Number implements Comparable<MutableDouble>, Mutable {

    /** Identifies compatible versions of this class during deserialization. */
    @Serial
    private static final long serialVersionUID = 1587163916L;

    /**
     * The current {@code double} value.
     */
    private double value;

    /**
     * Creates a wrapper initialized to {@code 0.0}.
     *
     * <pre>{@code
     * MutableDouble num = new MutableDouble();
     * num.value();  // 0.0
     * }</pre>
     *
     * @see #of(double)
     */
    MutableDouble() {
    }

    /**
     * Creates a wrapper with the specified initial value.
     *
     * <pre>{@code
     * MutableDouble num = new MutableDouble(10.5);
     * num.value();  // 10.5
     * }</pre>
     *
     * @param value the initial value
     * @see #of(double)
     */
    MutableDouble(final double value) {
        this.value = value;
    }

    /**
     * Creates a new {@code MutableDouble} with the specified initial value.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.value();  // 10.5
     * }</pre>
     *
     * @param value the initial value
     * @return a new wrapper containing {@code value}
     * @see #value()
     */
    public static MutableDouble of(final double value) {
        return new MutableDouble(value);
    }

    /**
     * Returns the current {@code double} value.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double current = num.value();  // 10.5
     * }</pre>
     *
     * @return the current {@code double} value
     * @see #setValue(double)
     */
    public double value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the current {@code double} value. This method is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.getValue();  // 10.5
     * num.setValue(20.5);
     * num.getValue();  // 20.5
     * }</pre>
     *
     * @return the current {@code double} value
     * @deprecated Use {@link #value()} instead.
     */
    @Deprecated
    public double getValue() {
        return value;
    }

    /**
     * Replaces the current value with {@code newValue}.
     * The new value may be NaN or either infinity.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.setValue(20.5);
     * num.value();  // 20.5
     * }</pre>
     *
     * @param newValue the value to store
     * @see #value()
     * @see #getAndSet(double)
     * @see #setAndGet(double)
     */
    public void setValue(final double newValue) {
        this.value = newValue;
    }

    /**
     * Stores {@code newValue} and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double previous = num.getAndSet(20.5);  // 10.5
     * num.value();  // 20.5
     * }</pre>
     *
     * @param newValue the value to store
     * @return the value before the assignment
     * @see #setAndGet(double)
     * @see #setValue(double)
     */
    public double getAndSet(final double newValue) {
        final double result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Stores {@code newValue} and returns the assigned value.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double current = num.setAndGet(20.5);  // 20.5
     * num.value();  // 20.5
     * }</pre>
     *
     * @param newValue the value to store
     * @return the assigned value, {@code newValue}
     * @see #getAndSet(double)
     * @see #setValue(double)
     */
    public double setAndGet(final double newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Tests the current value once and stores {@code newValue} if the predicate returns {@code true}.
     * If the predicate returns {@code false} or throws, this method makes no assignment.
     * The test and assignment are separate operations.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.setIf(v -> v < 15, 20.5);  // true
     * num.setIf(v -> v < 15, 10.5);  // false
     * num.setIf(v -> true, 20.5);  // true
     * num.value();  // 20.5
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to the current value
     * @param newValue the value to store if the predicate returns {@code true}
     * @return the predicate result, even when {@code newValue} equals the current value
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #setValue(double)
     */
    public <E extends Exception> boolean setIf(final Throwables.DoublePredicate<E> predicate, final double newValue) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(value)) {
            value = newValue;
            return true;
        }

        return false;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if the current value is NaN (not a number).
     *
     * <pre>{@code
     * MutableDouble.of(Double.NaN).isNaN();  // true
     * MutableDouble.of(Double.POSITIVE_INFINITY).isNaN();  // false
     * }</pre>
     *
     * @return {@code true} for NaN, {@code false} otherwise
     * @see Double#isNaN(double)
     * @see #isInfinite()
     */
    public boolean isNaN() {
        return Double.isNaN(value);
    }

    /**
     * Returns {@code true} if the current value is positive or negative infinity.
     *
     * <pre>{@code
     * MutableDouble.of(Double.POSITIVE_INFINITY).isInfinite();  // true
     * MutableDouble.of(Double.NEGATIVE_INFINITY).isInfinite();  // true
     * MutableDouble.of(Double.NaN).isInfinite();  // false
     * }</pre>
     *
     * @return {@code true} for either infinity, {@code false} otherwise
     * @see Double#isInfinite(double)
     * @see #isNaN()
     */
    public boolean isInfinite() {
        return Double.isInfinite(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Increments the current value by one.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.increment();
     * num.value();  // 11.5
     *
     * num.setValue(9_007_199_254_740_992.0);
     * num.increment();
     * num.value();  // 9_007_199_254_740_992.0
     * }</pre>
     *
     * @see #getAndIncrement()
     * @see #incrementAndGet()
     */
    public void increment() {
        value++;
    }

    /**
     * Decrements the current value by one.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.decrement();
     * num.value();  // 9.5
     *
     * num.setValue(-9_007_199_254_740_992.0);
     * num.decrement();
     * num.value();  // -9_007_199_254_740_992.0
     * }</pre>
     *
     * @see #getAndDecrement()
     * @see #decrementAndGet()
     */
    public void decrement() {
        value--;
    }

    //-----------------------------------------------------------------------

    /**
     * Adds {@code delta} to the current value.
     * Rounding can leave the value unchanged. Overflow can produce an infinity.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.add(2.25);
     * num.value();  // 12.75
     *
     * num.setValue(Double.MAX_VALUE);
     * num.add(Double.MAX_VALUE);
     * num.value();  // Double.POSITIVE_INFINITY
     * }</pre>
     *
     * @param delta the amount to add
     * @see #subtract(double)
     * @see #getAndAdd(double)
     * @see #addAndGet(double)
     */
    public void add(final double delta) {
        value += delta;
    }

    /**
     * Subtracts {@code delta} from the current value.
     * Rounding can leave the value unchanged. Overflow can produce an infinity.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.subtract(2.25);
     * num.value();  // 8.25
     *
     * num.setValue(-Double.MAX_VALUE);
     * num.subtract(Double.MAX_VALUE);
     * num.value();  // Double.NEGATIVE_INFINITY
     * }</pre>
     *
     * @param delta the amount to subtract
     * @see #add(double)
     */
    public void subtract(final double delta) {
        value -= delta;
    }

    /**
     * Increments the current value by one and returns the previous value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double previous = num.getAndIncrement();  // 10.5
     * num.value();  // 11.5
     * }</pre>
     *
     * @return the value before incrementing
     * @see #incrementAndGet()
     * @see #increment()
     */
    public double getAndIncrement() {
        return value++;
    }

    /**
     * Decrements the current value by one and returns the previous value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double previous = num.getAndDecrement();  // 10.5
     * num.value();  // 9.5
     * }</pre>
     *
     * @return the value before decrementing
     * @see #decrementAndGet()
     * @see #decrement()
     */
    public double getAndDecrement() {
        return value--;
    }

    /**
     * Increments the current value by one and returns the new value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double current = num.incrementAndGet();  // 11.5
     * num.value();  // 11.5
     * }</pre>
     *
     * @return the value after incrementing
     * @see #getAndIncrement()
     * @see #increment()
     */
    public double incrementAndGet() {
        return ++value;
    }

    /**
     * Decrements the current value by one and returns the new value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double current = num.decrementAndGet();  // 9.5
     * num.value();  // 9.5
     * }</pre>
     *
     * @return the value after decrementing
     * @see #getAndDecrement()
     * @see #decrement()
     */
    public double decrementAndGet() {
        return --value;
    }

    /**
     * Adds {@code delta} to the current value and returns the previous value.
     * Rounding can leave the value unchanged. Overflow can produce an infinity.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double previous = num.getAndAdd(2.25);  // 10.5
     * num.value();  // 12.75
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value before the addition
     * @see #addAndGet(double)
     * @see #add(double)
     */
    public double getAndAdd(final double delta) {
        final double prev = value;
        value += delta;
        return prev;
    }

    /**
     * Adds {@code delta} to the current value and returns the new value.
     * Rounding can leave the value unchanged. Overflow can produce an infinity.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * double current = num.addAndGet(2.25);  // 12.75
     * num.value();  // 12.75
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value after the addition
     * @see #getAndAdd(double)
     * @see #add(double)
     */
    public double addAndGet(final double delta) {
        return value += delta;
    }

    //-----------------------------------------------------------------------
    // shortValue and byteValue rely on Number implementation

    /**
     * Returns the current value as an {@code int}.
     * The conversion truncates toward zero. NaN becomes zero. Values below
     * {@link Integer#MIN_VALUE}, including negative infinity, become that minimum.
     * Values above {@link Integer#MAX_VALUE}, including positive infinity, become that maximum.
     *
     * <pre>{@code
     * MutableDouble.of(-3.75).intValue();  // -3
     * MutableDouble.of(Double.NaN).intValue();  // 0
     * MutableDouble.of(Double.POSITIVE_INFINITY).intValue();  // Integer.MAX_VALUE
     * MutableDouble.of(Double.NEGATIVE_INFINITY).intValue();  // Integer.MIN_VALUE
     * }</pre>
     *
     * @return the current value as an {@code int}
     * @see #value()
     */
    @Override
    public int intValue() {
        return (int) value;
    }

    /**
     * Returns the current value as a {@code long}.
     * The conversion truncates toward zero. NaN becomes zero. Values below
     * {@link Long#MIN_VALUE}, including negative infinity, become that minimum.
     * Values above {@link Long#MAX_VALUE}, including positive infinity, become that maximum.
     *
     * <pre>{@code
     * MutableDouble.of(-3.75).longValue();  // -3L
     * MutableDouble.of(Double.NaN).longValue();  // 0L
     * MutableDouble.of(Double.POSITIVE_INFINITY).longValue();  // Long.MAX_VALUE
     * MutableDouble.of(Double.NEGATIVE_INFINITY).longValue();  // Long.MIN_VALUE
     * }</pre>
     *
     * @return the current value as a {@code long}
     * @see #value()
     */
    @Override
    public long longValue() {
        return (long) value;
    }

    /**
     * Returns the current value as a {@code float}.
     * The conversion rounds to {@code float} precision. A finite value can become an infinity
     * or a signed zero. NaN remains NaN.
     *
     * <pre>{@code
     * MutableDouble.of(3.5).floatValue();  // 3.5f
     * MutableDouble.of(16_777_217.0).floatValue();  // 16_777_216.0f
     * MutableDouble.of(Double.MAX_VALUE).floatValue();  // Float.POSITIVE_INFINITY
     * MutableDouble.of(Double.MIN_VALUE).floatValue();  // 0.0f
     * }</pre>
     *
     * @return the current value as a {@code float}
     * @see #value()
     */
    @Override
    public float floatValue() {
        return (float) value;
    }

    /**
     * Returns the current value as a {@code double}. This is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableDouble.of(10.5).doubleValue();  // 10.5
     * }</pre>
     *
     * @return the current value as a {@code double}
     * @see #value()
     */
    @Override
    public double doubleValue() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Compares the current values of the two wrappers using {@link Double#compare(double, double)}.
     * Negative zero precedes positive zero. All NaNs compare equal and follow positive infinity.
     *
     * <pre>{@code
     * MutableDouble a = MutableDouble.of(10.5);
     * MutableDouble b = MutableDouble.of(20.5);
     * boolean less = a.compareTo(b) < 0;  // true
     * a.compareTo(MutableDouble.of(10.5));  // 0
     * boolean nanLast = MutableDouble.of(Double.NaN).compareTo(MutableDouble.of(Double.POSITIVE_INFINITY)) > 0;  // true
     * }</pre>
     *
     * @param other the wrapper to compare with this one
     * @return a negative integer, zero, or a positive integer if this value is less than,
     *         equal to, or greater than the other value, respectively
     * @throws NullPointerException if {@code other} is {@code null}
     * @see #equals(Object)
     */
    @Override
    public int compareTo(final MutableDouble other) throws NullPointerException {
        return Double.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code obj} is a {@code MutableDouble} with a value that compares equal
     * to the current value under {@link Double#compare(double, double)}.
     * All NaNs compare equal, and the two signed zeros are distinct.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * num.equals(MutableDouble.of(10.5));  // true
     * num.equals(MutableDouble.of(20.5));  // false
     * num.equals(Double.valueOf(10.5));  // false
     * MutableDouble.of(Double.NaN).equals(MutableDouble.of(Double.NaN));  // true
     * MutableDouble.of(-0.0).equals(MutableDouble.of(0.0));  // false
     * }</pre>
     *
     * @param obj the object to compare with this wrapper
     * @return {@code true} if the wrappers are equal, {@code false} otherwise
     * @see #hashCode()
     * @see #compareTo(MutableDouble)
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableDouble other && Double.compare(other.value, value) == 0;
    }

    /**
     * Returns the hash code of the current value using {@link Double#hashCode(double)}.
     * All NaNs have the same hash code. Positive and negative zero have different hash codes.
     *
     * <p>Changing the value can change the hash code. Remove this wrapper from any
     * hash-based map or set that uses it as a key or element before changing it.</p>
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * boolean sameHash = num.hashCode() == Double.hashCode(10.5);  // true
     * }</pre>
     *
     * @return the hash code of the current value
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return Double.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the string representation of the current value.
     * The format follows {@link Double#toString(double)}.
     *
     * <pre>{@code
     * MutableDouble num = MutableDouble.of(10.5);
     * String text = num.toString();  // "10.5"
     * MutableDouble.of(-0.0).toString();  // "-0.0"
     * MutableDouble.of(Double.NaN).toString();  // "NaN"
     * }</pre>
     *
     * @return the current value as a string
     * @see N#stringOf(double)
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
