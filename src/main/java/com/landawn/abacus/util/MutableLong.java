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
 * A mutable wrapper for a {@code long} value. A method or lambda can update
 * the value through a shared reference, and the caller can read it with {@link #value()}.
 *
 * <p>Updates use Java {@code long} arithmetic. Overflow wraps around.
 * Incrementing {@link Long#MAX_VALUE} produces {@link Long#MIN_VALUE}.</p>
 *
 * <p>The inherited {@link Number#byteValue()} and {@link Number#shortValue()} methods
 * narrow the result of {@link #intValue()} to eight and sixteen bits, respectively.</p>
 *
 * <p><strong>Thread safety.</strong> This class is not thread-safe. If multiple threads
 * access the same instance and any thread modifies it, synchronize all access externally.
 * Operations such as {@link #getAndSet(long)} and {@link #getAndIncrement()} are not atomic.</p>
 *
 * <p><strong>Keys and set elements.</strong> Equality, hashing, and ordering depend on the
 * current value. Changing it while the wrapper is a map key or a set element can make
 * the entry unreachable. Remove the wrapper before changing its value.</p>
 *
 * <pre>{@code
 * MutableLong sum = MutableLong.of(0L);
 * List.of(10L, 20L, 30L).forEach(sum::add);
 * sum.value();  // 60L
 * }</pre>
 *
 * <p>This class is adapted from Apache Commons Lang.</p>
 *
 * @see Long
 * @see Number
 * @see Comparable
 * @see Mutable
 */
public final class MutableLong extends Number implements Comparable<MutableLong>, Mutable {

    /** Identifies compatible versions of this class during deserialization. */
    @Serial
    private static final long serialVersionUID = 62986528375L;

    /**
     * The current {@code long} value.
     */
    private long value;

    /**
     * Creates a wrapper initialized to {@code 0L}.
     *
     * <pre>{@code
     * MutableLong num = new MutableLong();
     * num.value();  // 0L
     * }</pre>
     *
     * @see #of(long)
     */
    MutableLong() {
    }

    /**
     * Creates a wrapper with the specified initial value.
     *
     * <pre>{@code
     * MutableLong num = new MutableLong(10L);
     * num.value();  // 10L
     * }</pre>
     *
     * @param value the initial value
     * @see #of(long)
     */
    MutableLong(final long value) {
        this.value = value;
    }

    /**
     * Creates a new {@code MutableLong} with the specified initial value.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.value();  // 10L
     * }</pre>
     *
     * @param value the initial value
     * @return a new wrapper containing {@code value}
     * @see #value()
     */
    public static MutableLong of(final long value) {
        return new MutableLong(value);
    }

    /**
     * Returns the current {@code long} value.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long current = num.value();  // 10L
     * }</pre>
     *
     * @return the current {@code long} value
     * @see #setValue(long)
     */
    public long value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the current {@code long} value. This method is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.getValue();  // 10L
     * num.setValue(20L);
     * num.getValue();  // 20L
     * }</pre>
     *
     * @return the current {@code long} value
     * @deprecated Use {@link #value()} instead.
     */
    @Deprecated
    public long getValue() {
        return value;
    }

    /**
     * Replaces the current value with {@code newValue}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.setValue(20L);
     * num.value();  // 20L
     * }</pre>
     *
     * @param newValue the value to store
     * @see #value()
     * @see #getAndSet(long)
     * @see #setAndGet(long)
     */
    public void setValue(final long newValue) {
        this.value = newValue;
    }

    /**
     * Stores {@code newValue} and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long previous = num.getAndSet(20L);  // 10L
     * num.value();  // 20L
     * }</pre>
     *
     * @param newValue the value to store
     * @return the value before the assignment
     * @see #setAndGet(long)
     * @see #setValue(long)
     */
    public long getAndSet(final long newValue) {
        final long result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Stores {@code newValue} and returns the assigned value.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long current = num.setAndGet(20L);  // 20L
     * num.value();  // 20L
     * }</pre>
     *
     * @param newValue the value to store
     * @return the assigned value, {@code newValue}
     * @see #getAndSet(long)
     * @see #setValue(long)
     */
    public long setAndGet(final long newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Tests the current value once and stores {@code newValue} if the predicate returns {@code true}.
     * If the predicate returns {@code false} or throws, this method makes no assignment.
     * The test and assignment are separate operations.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.setIf(v -> v < 15, 20L);  // true
     * num.setIf(v -> v < 15, 10L);  // false
     * num.setIf(v -> true, 20L);  // true
     * num.value();  // 20L
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to the current value
     * @param newValue the value to store if the predicate returns {@code true}
     * @return the predicate result, even when {@code newValue} equals the current value
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #setValue(long)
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
     * Increments the current value by one.
     * The value wraps from {@link Long#MAX_VALUE} to {@link Long#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.increment();
     * num.value();  // 11L
     *
     * num.setValue(Long.MAX_VALUE);
     * num.increment();
     * num.value();  // Long.MIN_VALUE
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
     * The value wraps from {@link Long#MIN_VALUE} to {@link Long#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.decrement();
     * num.value();  // 9L
     *
     * num.setValue(Long.MIN_VALUE);
     * num.decrement();
     * num.value();  // Long.MAX_VALUE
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
     * The result wraps around if it falls outside the {@code long} range.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.add(3L);
     * num.value();  // 13L
     * }</pre>
     *
     * @param delta the amount to add
     * @see #subtract(long)
     * @see #getAndAdd(long)
     * @see #addAndGet(long)
     */
    public void add(final long delta) {
        value += delta;
    }

    /**
     * Subtracts {@code delta} from the current value.
     * The result wraps around if it falls outside the {@code long} range.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.subtract(3L);
     * num.value();  // 7L
     * }</pre>
     *
     * @param delta the amount to subtract
     * @see #add(long)
     */
    public void subtract(final long delta) {
        value -= delta;
    }

    /**
     * Increments the current value by one and returns the previous value.
     * The value wraps from {@link Long#MAX_VALUE} to {@link Long#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long previous = num.getAndIncrement();  // 10L
     * num.value();  // 11L
     * }</pre>
     *
     * @return the value before incrementing
     * @see #incrementAndGet()
     * @see #increment()
     */
    public long getAndIncrement() {
        return value++;
    }

    /**
     * Decrements the current value by one and returns the previous value.
     * The value wraps from {@link Long#MIN_VALUE} to {@link Long#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long previous = num.getAndDecrement();  // 10L
     * num.value();  // 9L
     * }</pre>
     *
     * @return the value before decrementing
     * @see #decrementAndGet()
     * @see #decrement()
     */
    public long getAndDecrement() {
        return value--;
    }

    /**
     * Increments the current value by one and returns the new value.
     * The value wraps from {@link Long#MAX_VALUE} to {@link Long#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long current = num.incrementAndGet();  // 11L
     * num.value();  // 11L
     * }</pre>
     *
     * @return the value after incrementing
     * @see #getAndIncrement()
     * @see #increment()
     */
    public long incrementAndGet() {
        return ++value;
    }

    /**
     * Decrements the current value by one and returns the new value.
     * The value wraps from {@link Long#MIN_VALUE} to {@link Long#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long current = num.decrementAndGet();  // 9L
     * num.value();  // 9L
     * }</pre>
     *
     * @return the value after decrementing
     * @see #getAndDecrement()
     * @see #decrement()
     */
    public long decrementAndGet() {
        return --value;
    }

    /**
     * Adds {@code delta} to the current value and returns the previous value.
     * The result wraps around if it falls outside the {@code long} range.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long previous = num.getAndAdd(3L);  // 10L
     * num.value();  // 13L
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value before the addition
     * @see #addAndGet(long)
     * @see #add(long)
     */
    public long getAndAdd(final long delta) {
        final long prev = value;
        value += delta;
        return prev;
    }

    /**
     * Adds {@code delta} to the current value and returns the new value.
     * The result wraps around if it falls outside the {@code long} range.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * long current = num.addAndGet(3L);  // 13L
     * num.value();  // 13L
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value after the addition
     * @see #getAndAdd(long)
     * @see #add(long)
     */
    public long addAndGet(final long delta) {
        return value += delta;
    }

    //-----------------------------------------------------------------------
    // shortValue and byteValue rely on Number implementation

    /**
     * Returns the current value as an {@code int}.
     * The conversion keeps the low 32 bits and discards the high 32 bits, so the sign can change.
     *
     * <pre>{@code
     * MutableLong.of(42L).intValue();  // 42
     * MutableLong.of(2_147_483_648L).intValue();  // Integer.MIN_VALUE
     * MutableLong.of(4_294_967_296L).intValue();  // 0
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
     * Returns the current value as a {@code long}. This is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableLong.of(10L).longValue();  // 10L
     * }</pre>
     *
     * @return the current value as a {@code long}
     * @see #value()
     */
    @Override
    public long longValue() {
        return value;
    }

    /**
     * Returns the current value as a {@code float}.
     * The conversion is exact for every integer from -2<sup>24</sup> through 2<sup>24</sup>.
     * Larger magnitudes may be rounded.
     *
     * <pre>{@code
     * MutableLong.of(42L).floatValue();  // 42.0f
     * MutableLong.of(16_777_217L).floatValue();  // 16_777_216.0f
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
     * The conversion is exact for every integer from -2<sup>53</sup> through 2<sup>53</sup>.
     * Larger magnitudes may be rounded.
     *
     * <pre>{@code
     * MutableLong.of(42L).doubleValue();  // 42.0
     * MutableLong.of(9_007_199_254_740_993L).doubleValue();  // 9_007_199_254_740_992.0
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
     * Compares the current values of the two wrappers using {@link Long#compare(long, long)}.
     *
     * <pre>{@code
     * MutableLong a = MutableLong.of(10L);
     * MutableLong b = MutableLong.of(20L);
     * boolean less = a.compareTo(b) < 0;  // true
     * a.compareTo(MutableLong.of(10L));  // 0
     * }</pre>
     *
     * @param other the wrapper to compare with this one
     * @return a negative integer, zero, or a positive integer if this value is less than,
     *         equal to, or greater than the other value, respectively
     * @throws NullPointerException if {@code other} is {@code null}
     * @see #equals(Object)
     */
    @Override
    public int compareTo(final MutableLong other) throws NullPointerException {
        return Long.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code obj} is a {@code MutableLong} with the same current value.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.equals(MutableLong.of(10L));  // true
     * num.equals(MutableLong.of(20L));  // false
     * num.equals(Long.valueOf(10L));  // false
     * }</pre>
     *
     * @param obj the object to compare with this wrapper
     * @return {@code true} if the wrappers are equal, {@code false} otherwise
     * @see #hashCode()
     * @see #compareTo(MutableLong)
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableLong other && value == other.value;
    }

    /**
     * Returns the hash code of the current value using {@link Long#hashCode(long)}.
     * Both the high and low 32 bits contribute to the hash code.
     *
     * <p>Changing the value can change the hash code. Remove this wrapper from any
     * hash-based map or set that uses it as a key or element before changing it.</p>
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * num.hashCode();  // 10
     * }</pre>
     *
     * @return the hash code of the current value
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the string representation of the current value.
     * The result uses signed decimal notation.
     *
     * <pre>{@code
     * MutableLong num = MutableLong.of(10L);
     * String text = num.toString();  // "10"
     * }</pre>
     *
     * @return the current value as a string
     * @see N#stringOf(long)
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
