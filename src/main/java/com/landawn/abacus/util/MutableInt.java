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
 * A mutable wrapper for an {@code int} value. A method or lambda can update
 * the value through a shared reference, and the caller can read it with {@link #value()}.
 *
 * <p>Updates use Java {@code int} arithmetic. Overflow wraps around.
 * Incrementing {@link Integer#MAX_VALUE} produces {@link Integer#MIN_VALUE}.</p>
 *
 * <p>The inherited {@link Number#byteValue()} and {@link Number#shortValue()} methods
 * narrow the result of {@link #intValue()} to eight and sixteen bits, respectively.</p>
 *
 * <p><strong>Thread safety.</strong> This class is not thread-safe. If multiple threads
 * access the same instance and any thread modifies it, synchronize all access externally.
 * Operations such as {@link #getAndSet(int)} and {@link #getAndIncrement()} are not atomic.</p>
 *
 * <p><strong>Keys and set elements.</strong> Equality, hashing, and ordering depend on the
 * current value. Changing it while the wrapper is a map key or a set element can make
 * the entry unreachable. Remove the wrapper before changing its value.</p>
 *
 * <pre>{@code
 * MutableInt count = MutableInt.of(0);
 * List.of("one", "two", "three").forEach(word -> count.increment());
 * count.value();  // 3
 * }</pre>
 *
 * <p>This class is adapted from Apache Commons Lang.</p>
 *
 * @see Integer
 * @see Number
 * @see Comparable
 * @see Mutable
 */
public final class MutableInt extends Number implements Comparable<MutableInt>, Mutable {

    /** Identifies compatible versions of this class during deserialization. */
    @Serial
    private static final long serialVersionUID = 512176391864L;

    /**
     * The current {@code int} value.
     */
    private int value;

    /**
     * Creates a wrapper initialized to {@code 0}.
     *
     * <pre>{@code
     * MutableInt num = new MutableInt();
     * num.value();  // 0
     * }</pre>
     *
     * @see #of(int)
     */
    MutableInt() {
    }

    /**
     * Creates a wrapper with the specified initial value.
     *
     * <pre>{@code
     * MutableInt num = new MutableInt(10);
     * num.value();  // 10
     * }</pre>
     *
     * @param value the initial value
     * @see #of(int)
     */
    MutableInt(final int value) {
        this.value = value;
    }

    /**
     * Creates a new {@code MutableInt} with the specified initial value.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.value();  // 10
     * }</pre>
     *
     * @param value the initial value
     * @return a new wrapper containing {@code value}
     * @see #value()
     */
    public static MutableInt of(final int value) {
        return new MutableInt(value);
    }

    /**
     * Returns the current {@code int} value.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int current = num.value();  // 10
     * }</pre>
     *
     * @return the current {@code int} value
     * @see #setValue(int)
     */
    public int value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the current {@code int} value. This method is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.getValue();  // 10
     * num.setValue(20);
     * num.getValue();  // 20
     * }</pre>
     *
     * @return the current {@code int} value
     * @deprecated Use {@link #value()} instead.
     */
    @Deprecated
    public int getValue() {
        return value;
    }

    /**
     * Replaces the current value with {@code newValue}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.setValue(20);
     * num.value();  // 20
     * }</pre>
     *
     * @param newValue the value to store
     * @see #value()
     * @see #getAndSet(int)
     * @see #setAndGet(int)
     */
    public void setValue(final int newValue) {
        this.value = newValue;
    }

    /**
     * Stores {@code newValue} and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int previous = num.getAndSet(20);  // 10
     * num.value();  // 20
     * }</pre>
     *
     * @param newValue the value to store
     * @return the value before the assignment
     * @see #setAndGet(int)
     * @see #setValue(int)
     */
    public int getAndSet(final int newValue) {
        final int result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Stores {@code newValue} and returns the assigned value.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int current = num.setAndGet(20);  // 20
     * num.value();  // 20
     * }</pre>
     *
     * @param newValue the value to store
     * @return the assigned value, {@code newValue}
     * @see #getAndSet(int)
     * @see #setValue(int)
     */
    public int setAndGet(final int newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Tests the current value once and stores {@code newValue} if the predicate returns {@code true}.
     * If the predicate returns {@code false} or throws, this method makes no assignment.
     * The test and assignment are separate operations.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.setIf(v -> v < 15, 20);  // true
     * num.setIf(v -> v < 15, 10);  // false
     * num.setIf(v -> true, 20);  // true
     * num.value();  // 20
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to the current value
     * @param newValue the value to store if the predicate returns {@code true}
     * @return the predicate result, even when {@code newValue} equals the current value
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #setValue(int)
     */
    public <E extends Exception> boolean setIf(final Throwables.IntPredicate<E> predicate, final int newValue) throws IllegalArgumentException, E {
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
     * The value wraps from {@link Integer#MAX_VALUE} to {@link Integer#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.increment();
     * num.value();  // 11
     *
     * num.setValue(Integer.MAX_VALUE);
     * num.increment();
     * num.value();  // Integer.MIN_VALUE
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
     * The value wraps from {@link Integer#MIN_VALUE} to {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.decrement();
     * num.value();  // 9
     *
     * num.setValue(Integer.MIN_VALUE);
     * num.decrement();
     * num.value();  // Integer.MAX_VALUE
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
     * The result wraps around if it falls outside the {@code int} range.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.add(3);
     * num.value();  // 13
     * }</pre>
     *
     * @param delta the amount to add
     * @see #subtract(int)
     * @see #getAndAdd(int)
     * @see #addAndGet(int)
     */
    public void add(final int delta) {
        value += delta;
    }

    /**
     * Subtracts {@code delta} from the current value.
     * The result wraps around if it falls outside the {@code int} range.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.subtract(3);
     * num.value();  // 7
     * }</pre>
     *
     * @param delta the amount to subtract
     * @see #add(int)
     */
    public void subtract(final int delta) {
        value -= delta;
    }

    /**
     * Increments the current value by one and returns the previous value.
     * The value wraps from {@link Integer#MAX_VALUE} to {@link Integer#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int previous = num.getAndIncrement();  // 10
     * num.value();  // 11
     * }</pre>
     *
     * @return the value before incrementing
     * @see #incrementAndGet()
     * @see #increment()
     */
    public int getAndIncrement() {
        return value++;
    }

    /**
     * Decrements the current value by one and returns the previous value.
     * The value wraps from {@link Integer#MIN_VALUE} to {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int previous = num.getAndDecrement();  // 10
     * num.value();  // 9
     * }</pre>
     *
     * @return the value before decrementing
     * @see #decrementAndGet()
     * @see #decrement()
     */
    public int getAndDecrement() {
        return value--;
    }

    /**
     * Increments the current value by one and returns the new value.
     * The value wraps from {@link Integer#MAX_VALUE} to {@link Integer#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int current = num.incrementAndGet();  // 11
     * num.value();  // 11
     * }</pre>
     *
     * @return the value after incrementing
     * @see #getAndIncrement()
     * @see #increment()
     */
    public int incrementAndGet() {
        return ++value;
    }

    /**
     * Decrements the current value by one and returns the new value.
     * The value wraps from {@link Integer#MIN_VALUE} to {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int current = num.decrementAndGet();  // 9
     * num.value();  // 9
     * }</pre>
     *
     * @return the value after decrementing
     * @see #getAndDecrement()
     * @see #decrement()
     */
    public int decrementAndGet() {
        return --value;
    }

    /**
     * Adds {@code delta} to the current value and returns the previous value.
     * The result wraps around if it falls outside the {@code int} range.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int previous = num.getAndAdd(3);  // 10
     * num.value();  // 13
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value before the addition
     * @see #addAndGet(int)
     * @see #add(int)
     */
    public int getAndAdd(final int delta) {
        final int prev = value;
        value += delta;
        return prev;
    }

    /**
     * Adds {@code delta} to the current value and returns the new value.
     * The result wraps around if it falls outside the {@code int} range.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * int current = num.addAndGet(3);  // 13
     * num.value();  // 13
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value after the addition
     * @see #getAndAdd(int)
     * @see #add(int)
     */
    public int addAndGet(final int delta) {
        return value += delta;
    }

    //-----------------------------------------------------------------------
    // shortValue and byteValue rely on Number implementation

    /**
     * Returns the current value as an {@code int}. This is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableInt.of(10).intValue();  // 10
     * }</pre>
     *
     * @return the current value as an {@code int}
     * @see #value()
     */
    @Override
    public int intValue() {
        return value;
    }

    /**
     * Returns the current value as a {@code long}. The conversion preserves the sign and value.
     *
     * <pre>{@code
     * MutableInt.of(-42).longValue();  // -42L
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
     * MutableInt.of(42).floatValue();  // 42.0f
     * MutableInt.of(16_777_217).floatValue();  // 16_777_216.0f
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
     * Returns the current value as a {@code double}. Every {@code int} value is exactly representable
     * as a {@code double}.
     *
     * <pre>{@code
     * MutableInt.of(42).doubleValue();  // 42.0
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
     * Compares the current values of the two wrappers using {@link Integer#compare(int, int)}.
     *
     * <pre>{@code
     * MutableInt a = MutableInt.of(10);
     * MutableInt b = MutableInt.of(20);
     * boolean less = a.compareTo(b) < 0;  // true
     * a.compareTo(MutableInt.of(10));  // 0
     * }</pre>
     *
     * @param other the wrapper to compare with this one
     * @return a negative integer, zero, or a positive integer if this value is less than,
     *         equal to, or greater than the other value, respectively
     * @throws NullPointerException if {@code other} is {@code null}
     * @see #equals(Object)
     */
    @Override
    public int compareTo(final MutableInt other) throws NullPointerException {
        return Integer.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code obj} is a {@code MutableInt} with the same current value.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.equals(MutableInt.of(10));  // true
     * num.equals(MutableInt.of(20));  // false
     * num.equals(Integer.valueOf(10));  // false
     * }</pre>
     *
     * @param obj the object to compare with this wrapper
     * @return {@code true} if the wrappers are equal, {@code false} otherwise
     * @see #hashCode()
     * @see #compareTo(MutableInt)
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableInt other && value == other.value;
    }

    /**
     * Returns the hash code of the current value using {@link Integer#hashCode(int)}.
     * The value itself is the hash code.
     *
     * <p>Changing the value can change the hash code. Remove this wrapper from any
     * hash-based map or set that uses it as a key or element before changing it.</p>
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * num.hashCode();  // 10
     * }</pre>
     *
     * @return the hash code of the current value
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return Integer.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the string representation of the current value.
     * The result uses signed decimal notation.
     *
     * <pre>{@code
     * MutableInt num = MutableInt.of(10);
     * String text = num.toString();  // "10"
     * }</pre>
     *
     * @return the current value as a string
     * @see N#stringOf(int)
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
