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
 * A mutable wrapper for a {@code float} value. A method or lambda can update
 * the value through a shared reference, and the caller can read it with {@link #value()}.
 *
 * <p>Updates use Java {@code float} arithmetic. Rounding can leave the value unchanged,
 * and overflow can produce an infinity. Equality and ordering follow
 * {@link Float#compare(float, float)}. All NaNs compare equal, and negative zero
 * precedes positive zero.</p>
 *
 * <p>The inherited {@link Number#byteValue()} and {@link Number#shortValue()} methods
 * narrow the result of {@link #intValue()} to eight and sixteen bits, respectively.</p>
 *
 * <p><strong>Thread safety.</strong> This class is not thread-safe. If multiple threads
 * access the same instance and any thread modifies it, synchronize all access externally.
 * Operations such as {@link #getAndSet(float)} and {@link #getAndIncrement()} are not atomic.</p>
 *
 * <p><strong>Keys and set elements.</strong> Equality, hashing, and ordering depend on the
 * current value. Changing it while the wrapper is a map key or a set element can make
 * the entry unreachable. Remove the wrapper before changing its value.</p>
 *
 * <pre>{@code
 * MutableFloat sum = MutableFloat.of(0.0f);
 * List.of(1.5f, 2.0f, 0.5f).forEach(sum::add);
 * sum.value();  // 4.0f
 * }</pre>
 *
 * <p>This class is adapted from Apache Commons Lang.</p>
 *
 * @see Float
 * @see Number
 * @see Comparable
 * @see Mutable
 */
public final class MutableFloat extends Number implements Comparable<MutableFloat>, Mutable {

    /** Identifies compatible versions of this class during deserialization. */
    @Serial
    private static final long serialVersionUID = 5787169186L;

    /**
     * The current {@code float} value.
     */
    private float value;

    /**
     * Creates a wrapper initialized to {@code 0.0f}.
     *
     * <pre>{@code
     * MutableFloat num = new MutableFloat();
     * num.value();  // 0.0f
     * }</pre>
     *
     * @see #of(float)
     */
    MutableFloat() {
    }

    /**
     * Creates a wrapper with the specified initial value.
     *
     * <pre>{@code
     * MutableFloat num = new MutableFloat(10.5f);
     * num.value();  // 10.5f
     * }</pre>
     *
     * @param value the initial value
     * @see #of(float)
     */
    MutableFloat(final float value) {
        this.value = value;
    }

    /**
     * Creates a new {@code MutableFloat} with the specified initial value.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.value();  // 10.5f
     * }</pre>
     *
     * @param value the initial value
     * @return a new wrapper containing {@code value}
     * @see #value()
     */
    public static MutableFloat of(final float value) {
        return new MutableFloat(value);
    }

    /**
     * Returns the current {@code float} value.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float current = num.value();  // 10.5f
     * }</pre>
     *
     * @return the current {@code float} value
     * @see #setValue(float)
     */
    public float value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the current {@code float} value. This method is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.getValue();  // 10.5f
     * num.setValue(20.5f);
     * num.getValue();  // 20.5f
     * }</pre>
     *
     * @return the current {@code float} value
     * @deprecated Use {@link #value()} instead.
     */
    @Deprecated
    public float getValue() {
        return value;
    }

    /**
     * Replaces the current value with {@code newValue}.
     * The new value may be NaN or either infinity.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.setValue(20.5f);
     * num.value();  // 20.5f
     * }</pre>
     *
     * @param newValue the value to store
     * @see #value()
     * @see #getAndSet(float)
     * @see #setAndGet(float)
     */
    public void setValue(final float newValue) {
        this.value = newValue;
    }

    /**
     * Stores {@code newValue} and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float previous = num.getAndSet(20.5f);  // 10.5f
     * num.value();  // 20.5f
     * }</pre>
     *
     * @param newValue the value to store
     * @return the value before the assignment
     * @see #setAndGet(float)
     * @see #setValue(float)
     */
    public float getAndSet(final float newValue) {
        final float result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Stores {@code newValue} and returns the assigned value.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float current = num.setAndGet(20.5f);  // 20.5f
     * num.value();  // 20.5f
     * }</pre>
     *
     * @param newValue the value to store
     * @return the assigned value, {@code newValue}
     * @see #getAndSet(float)
     * @see #setValue(float)
     */
    public float setAndGet(final float newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Tests the current value once and stores {@code newValue} if the predicate returns {@code true}.
     * If the predicate returns {@code false} or throws, this method makes no assignment.
     * The test and assignment are separate operations.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.setIf(v -> v < 15, 20.5f);  // true
     * num.setIf(v -> v < 15, 10.5f);  // false
     * num.setIf(v -> true, 20.5f);  // true
     * num.value();  // 20.5f
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to the current value
     * @param newValue the value to store if the predicate returns {@code true}
     * @return the predicate result, even when {@code newValue} equals the current value
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #setValue(float)
     */
    public <E extends Exception> boolean setIf(final Throwables.FloatPredicate<E> predicate, final float newValue) throws IllegalArgumentException, E {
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
     * MutableFloat.of(Float.NaN).isNaN();  // true
     * MutableFloat.of(Float.POSITIVE_INFINITY).isNaN();  // false
     * }</pre>
     *
     * @return {@code true} for NaN, {@code false} otherwise
     * @see Float#isNaN(float)
     * @see #isInfinite()
     */
    public boolean isNaN() {
        return Float.isNaN(value);
    }

    /**
     * Returns {@code true} if the current value is positive or negative infinity.
     *
     * <pre>{@code
     * MutableFloat.of(Float.POSITIVE_INFINITY).isInfinite();  // true
     * MutableFloat.of(Float.NEGATIVE_INFINITY).isInfinite();  // true
     * MutableFloat.of(Float.NaN).isInfinite();  // false
     * }</pre>
     *
     * @return {@code true} for either infinity, {@code false} otherwise
     * @see Float#isInfinite(float)
     * @see #isNaN()
     */
    public boolean isInfinite() {
        return Float.isInfinite(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Increments the current value by one.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.increment();
     * num.value();  // 11.5f
     *
     * num.setValue(16_777_216.0f);
     * num.increment();
     * num.value();  // 16_777_216.0f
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
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.decrement();
     * num.value();  // 9.5f
     *
     * num.setValue(-16_777_216.0f);
     * num.decrement();
     * num.value();  // -16_777_216.0f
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
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.add(2.25f);
     * num.value();  // 12.75f
     *
     * num.setValue(Float.MAX_VALUE);
     * num.add(Float.MAX_VALUE);
     * num.value();  // Float.POSITIVE_INFINITY
     * }</pre>
     *
     * @param delta the amount to add
     * @see #subtract(float)
     * @see #getAndAdd(float)
     * @see #addAndGet(float)
     */
    public void add(final float delta) {
        value += delta;
    }

    /**
     * Subtracts {@code delta} from the current value.
     * Rounding can leave the value unchanged. Overflow can produce an infinity.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.subtract(2.25f);
     * num.value();  // 8.25f
     *
     * num.setValue(-Float.MAX_VALUE);
     * num.subtract(Float.MAX_VALUE);
     * num.value();  // Float.NEGATIVE_INFINITY
     * }</pre>
     *
     * @param delta the amount to subtract
     * @see #add(float)
     */
    public void subtract(final float delta) {
        value -= delta;
    }

    /**
     * Increments the current value by one and returns the previous value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float previous = num.getAndIncrement();  // 10.5f
     * num.value();  // 11.5f
     * }</pre>
     *
     * @return the value before incrementing
     * @see #incrementAndGet()
     * @see #increment()
     */
    public float getAndIncrement() {
        return value++;
    }

    /**
     * Decrements the current value by one and returns the previous value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float previous = num.getAndDecrement();  // 10.5f
     * num.value();  // 9.5f
     * }</pre>
     *
     * @return the value before decrementing
     * @see #decrementAndGet()
     * @see #decrement()
     */
    public float getAndDecrement() {
        return value--;
    }

    /**
     * Increments the current value by one and returns the new value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float current = num.incrementAndGet();  // 11.5f
     * num.value();  // 11.5f
     * }</pre>
     *
     * @return the value after incrementing
     * @see #getAndIncrement()
     * @see #increment()
     */
    public float incrementAndGet() {
        return ++value;
    }

    /**
     * Decrements the current value by one and returns the new value.
     * Rounding can leave a large value unchanged.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float current = num.decrementAndGet();  // 9.5f
     * num.value();  // 9.5f
     * }</pre>
     *
     * @return the value after decrementing
     * @see #getAndDecrement()
     * @see #decrement()
     */
    public float decrementAndGet() {
        return --value;
    }

    /**
     * Adds {@code delta} to the current value and returns the previous value.
     * Rounding can leave the value unchanged. Overflow can produce an infinity.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float previous = num.getAndAdd(2.25f);  // 10.5f
     * num.value();  // 12.75f
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value before the addition
     * @see #addAndGet(float)
     * @see #add(float)
     */
    public float getAndAdd(final float delta) {
        final float prev = value;
        value += delta;
        return prev;
    }

    /**
     * Adds {@code delta} to the current value and returns the new value.
     * Rounding can leave the value unchanged. Overflow can produce an infinity.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * float current = num.addAndGet(2.25f);  // 12.75f
     * num.value();  // 12.75f
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value after the addition
     * @see #getAndAdd(float)
     * @see #add(float)
     */
    public float addAndGet(final float delta) {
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
     * MutableFloat.of(-3.75f).intValue();  // -3
     * MutableFloat.of(Float.NaN).intValue();  // 0
     * MutableFloat.of(Float.POSITIVE_INFINITY).intValue();  // Integer.MAX_VALUE
     * MutableFloat.of(Float.NEGATIVE_INFINITY).intValue();  // Integer.MIN_VALUE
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
     * MutableFloat.of(-3.75f).longValue();  // -3L
     * MutableFloat.of(Float.NaN).longValue();  // 0L
     * MutableFloat.of(Float.POSITIVE_INFINITY).longValue();  // Long.MAX_VALUE
     * MutableFloat.of(Float.NEGATIVE_INFINITY).longValue();  // Long.MIN_VALUE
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
     * Returns the current value as a {@code float}. This is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableFloat.of(10.5f).floatValue();  // 10.5f
     * }</pre>
     *
     * @return the current value as a {@code float}
     * @see #value()
     */
    @Override
    public float floatValue() {
        return value;
    }

    /**
     * Returns the current value as a {@code double}.
     * Every finite {@code float} is exactly representable as a {@code double}.
     * The conversion preserves signed zeros, infinities, and NaN.
     *
     * <pre>{@code
     * MutableFloat.of(3.5f).doubleValue();  // 3.5
     * MutableFloat.of(Float.NEGATIVE_INFINITY).doubleValue();  // Double.NEGATIVE_INFINITY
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
     * Compares the current values of the two wrappers using {@link Float#compare(float, float)}.
     * Negative zero precedes positive zero. All NaNs compare equal and follow positive infinity.
     *
     * <pre>{@code
     * MutableFloat a = MutableFloat.of(10.5f);
     * MutableFloat b = MutableFloat.of(20.5f);
     * boolean less = a.compareTo(b) < 0;  // true
     * a.compareTo(MutableFloat.of(10.5f));  // 0
     * boolean nanLast = MutableFloat.of(Float.NaN).compareTo(MutableFloat.of(Float.POSITIVE_INFINITY)) > 0;  // true
     * }</pre>
     *
     * @param other the wrapper to compare with this one
     * @return a negative integer, zero, or a positive integer if this value is less than,
     *         equal to, or greater than the other value, respectively
     * @throws NullPointerException if {@code other} is {@code null}
     * @see #equals(Object)
     */
    @Override
    public int compareTo(final MutableFloat other) throws NullPointerException {
        return Float.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code obj} is a {@code MutableFloat} with a value that compares equal
     * to the current value under {@link Float#compare(float, float)}.
     * All NaNs compare equal, and the two signed zeros are distinct.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * num.equals(MutableFloat.of(10.5f));  // true
     * num.equals(MutableFloat.of(20.5f));  // false
     * num.equals(Float.valueOf(10.5f));  // false
     * MutableFloat.of(Float.NaN).equals(MutableFloat.of(Float.NaN));  // true
     * MutableFloat.of(-0.0f).equals(MutableFloat.of(0.0f));  // false
     * }</pre>
     *
     * @param obj the object to compare with this wrapper
     * @return {@code true} if the wrappers are equal, {@code false} otherwise
     * @see #hashCode()
     * @see #compareTo(MutableFloat)
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableFloat other && Float.compare(other.value, value) == 0;
    }

    /**
     * Returns the hash code of the current value using {@link Float#hashCode(float)}.
     * All NaNs have the same hash code. Positive and negative zero have different hash codes.
     *
     * <p>Changing the value can change the hash code. Remove this wrapper from any
     * hash-based map or set that uses it as a key or element before changing it.</p>
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * boolean sameHash = num.hashCode() == Float.hashCode(10.5f);  // true
     * }</pre>
     *
     * @return the hash code of the current value
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return Float.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the string representation of the current value.
     * The format follows {@link Float#toString(float)}.
     *
     * <pre>{@code
     * MutableFloat num = MutableFloat.of(10.5f);
     * String text = num.toString();  // "10.5"
     * MutableFloat.of(-0.0f).toString();  // "-0.0"
     * MutableFloat.of(Float.NaN).toString();  // "NaN"
     * }</pre>
     *
     * @return the current value as a string
     * @see N#stringOf(float)
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
