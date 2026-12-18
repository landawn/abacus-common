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
 * A mutable wrapper for a {@code short} value. A method or lambda can update
 * the value through a shared reference, and the caller can read it with {@link #value()}.
 *
 * <p>Arithmetic results are narrowed to {@code short}. Overflow wraps around.
 * Incrementing {@link Short#MAX_VALUE} produces {@link Short#MIN_VALUE}.</p>
 *
 * <p>The inherited {@link Number#byteValue()} keeps the low eight bits of the value.
 * For example, {@code MutableShort.of((short) 255).byteValue()} returns {@code -1}.</p>
 *
 * <p><strong>Thread safety.</strong> This class is not thread-safe. If multiple threads
 * access the same instance and any thread modifies it, synchronize all access externally.
 * Operations such as {@link #getAndSet(short)} and {@link #getAndIncrement()} are not atomic.</p>
 *
 * <p><strong>Keys and set elements.</strong> Equality, hashing, and ordering depend on the
 * current value. Changing it while the wrapper is a map key or a set element can make
 * the entry unreachable. Remove the wrapper before changing its value.</p>
 *
 * <pre>{@code
 * MutableShort sum = MutableShort.of((short) 0);
 * for (short value : new short[] {1, 2, 3}) {
 *     sum.add(value);
 * }
 * sum.value();  // 6
 * }</pre>
 *
 * <p>This class is adapted from Apache Commons Lang.</p>
 *
 * @see Short
 * @see Number
 * @see Comparable
 * @see Mutable
 */
public final class MutableShort extends Number implements Comparable<MutableShort>, Mutable {

    /** Identifies compatible versions of this class during deserialization. */
    @Serial
    private static final long serialVersionUID = -2135791679L;

    /**
     * The current {@code short} value.
     */
    private short value;

    /**
     * Creates a wrapper initialized to {@code 0}.
     *
     * <pre>{@code
     * MutableShort num = new MutableShort();
     * num.value();  // 0
     * }</pre>
     *
     * @see #of(short)
     */
    MutableShort() {
    }

    /**
     * Creates a wrapper with the specified initial value.
     *
     * <pre>{@code
     * MutableShort num = new MutableShort((short) 10);
     * num.value();  // 10
     * }</pre>
     *
     * @param value the initial value
     * @see #of(short)
     */
    MutableShort(final short value) {
        this.value = value;
    }

    /**
     * Creates a new {@code MutableShort} with the specified initial value.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.value();  // 10
     * }</pre>
     *
     * @param value the initial value
     * @return a new wrapper containing {@code value}
     * @see #value()
     */
    public static MutableShort of(final short value) {
        return new MutableShort(value);
    }

    /**
     * Returns the current {@code short} value.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short current = num.value();  // 10
     * }</pre>
     *
     * @return the current {@code short} value
     * @see #setValue(short)
     */
    public short value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the current {@code short} value. This method is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.getValue();  // 10
     * num.setValue((short) 20);
     * num.getValue();  // 20
     * }</pre>
     *
     * @return the current {@code short} value
     * @deprecated Use {@link #value()} instead.
     */
    @Deprecated
    public short getValue() {
        return value;
    }

    /**
     * Replaces the current value with {@code newValue}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.setValue((short) 20);
     * num.value();  // 20
     * }</pre>
     *
     * @param newValue the value to store
     * @see #value()
     * @see #getAndSet(short)
     * @see #setAndGet(short)
     */
    public void setValue(final short newValue) {
        this.value = newValue;
    }

    /**
     * Stores {@code newValue} and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short previous = num.getAndSet((short) 20);  // 10
     * num.value();  // 20
     * }</pre>
     *
     * @param newValue the value to store
     * @return the value before the assignment
     * @see #setAndGet(short)
     * @see #setValue(short)
     */
    public short getAndSet(final short newValue) {
        final short result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Stores {@code newValue} and returns the assigned value.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short current = num.setAndGet((short) 20);  // 20
     * num.value();  // 20
     * }</pre>
     *
     * @param newValue the value to store
     * @return the assigned value, {@code newValue}
     * @see #getAndSet(short)
     * @see #setValue(short)
     */
    public short setAndGet(final short newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Tests the current value once and stores {@code newValue} if the predicate returns {@code true}.
     * If the predicate returns {@code false} or throws, this method makes no assignment.
     * The test and assignment are separate operations.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.setIf(v -> v < 15, (short) 20);  // true
     * num.setIf(v -> v < 15, (short) 10);  // false
     * num.setIf(v -> true, (short) 20);  // true
     * num.value();  // 20
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to the current value
     * @param newValue the value to store if the predicate returns {@code true}
     * @return the predicate result, even when {@code newValue} equals the current value
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #setValue(short)
     */
    public <E extends Exception> boolean setIf(final Throwables.ShortPredicate<E> predicate, final short newValue) throws IllegalArgumentException, E {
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
     * The value wraps from {@link Short#MAX_VALUE} to {@link Short#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.increment();
     * num.value();  // 11
     *
     * num.setValue(Short.MAX_VALUE);
     * num.increment();
     * num.value();  // Short.MIN_VALUE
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
     * The value wraps from {@link Short#MIN_VALUE} to {@link Short#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.decrement();
     * num.value();  // 9
     *
     * num.setValue(Short.MIN_VALUE);
     * num.decrement();
     * num.value();  // Short.MAX_VALUE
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
     * The result wraps around if it falls outside the {@code short} range.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.add((short) 3);
     * num.value();  // 13
     * }</pre>
     *
     * @param delta the amount to add
     * @see #subtract(short)
     * @see #getAndAdd(short)
     * @see #addAndGet(short)
     */
    public void add(final short delta) {
        value += delta;
    }

    /**
     * Subtracts {@code delta} from the current value.
     * The result wraps around if it falls outside the {@code short} range.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.subtract((short) 3);
     * num.value();  // 7
     * }</pre>
     *
     * @param delta the amount to subtract
     * @see #add(short)
     */
    public void subtract(final short delta) {
        value -= delta;
    }

    /**
     * Increments the current value by one and returns the previous value.
     * The value wraps from {@link Short#MAX_VALUE} to {@link Short#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short previous = num.getAndIncrement();  // 10
     * num.value();  // 11
     * }</pre>
     *
     * @return the value before incrementing
     * @see #incrementAndGet()
     * @see #increment()
     */
    public short getAndIncrement() {
        return value++;
    }

    /**
     * Decrements the current value by one and returns the previous value.
     * The value wraps from {@link Short#MIN_VALUE} to {@link Short#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short previous = num.getAndDecrement();  // 10
     * num.value();  // 9
     * }</pre>
     *
     * @return the value before decrementing
     * @see #decrementAndGet()
     * @see #decrement()
     */
    public short getAndDecrement() {
        return value--;
    }

    /**
     * Increments the current value by one and returns the new value.
     * The value wraps from {@link Short#MAX_VALUE} to {@link Short#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short current = num.incrementAndGet();  // 11
     * num.value();  // 11
     * }</pre>
     *
     * @return the value after incrementing
     * @see #getAndIncrement()
     * @see #increment()
     */
    public short incrementAndGet() {
        return ++value;
    }

    /**
     * Decrements the current value by one and returns the new value.
     * The value wraps from {@link Short#MIN_VALUE} to {@link Short#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short current = num.decrementAndGet();  // 9
     * num.value();  // 9
     * }</pre>
     *
     * @return the value after decrementing
     * @see #getAndDecrement()
     * @see #decrement()
     */
    public short decrementAndGet() {
        return --value;
    }

    /**
     * Adds {@code delta} to the current value and returns the previous value.
     * The result wraps around if it falls outside the {@code short} range.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short previous = num.getAndAdd((short) 3);  // 10
     * num.value();  // 13
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value before the addition
     * @see #addAndGet(short)
     * @see #add(short)
     */
    public short getAndAdd(final short delta) {
        final short prev = value;
        value += delta;
        return prev;
    }

    /**
     * Adds {@code delta} to the current value and returns the new value.
     * The result wraps around if it falls outside the {@code short} range.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * short current = num.addAndGet((short) 3);  // 13
     * num.value();  // 13
     * }</pre>
     *
     * @param delta the amount to add
     * @return the value after the addition
     * @see #getAndAdd(short)
     * @see #add(short)
     */
    public short addAndGet(final short delta) {
        return value += delta;
    }

    //-----------------------------------------------------------------------
    // byteValue relies on Number implementation

    /**
     * Returns the current value as a {@code short}. This is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableShort.of((short) 10).shortValue();  // 10
     * }</pre>
     *
     * @return the current value as a {@code short}
     * @see #value()
     */
    @Override
    public short shortValue() {
        return value;
    }

    /**
     * Returns the current value as an {@code int}. The conversion preserves the sign and value.
     *
     * <pre>{@code
     * MutableShort.of((short) -42).intValue();  // -42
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
     * MutableShort.of((short) -42).longValue();  // -42L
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
     * Returns the current value as a {@code float}. Every {@code short} value is exactly representable
     * as a {@code float}.
     *
     * <pre>{@code
     * MutableShort.of((short) 42).floatValue();  // 42.0f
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
     * Returns the current value as a {@code double}. Every {@code short} value is exactly representable
     * as a {@code double}.
     *
     * <pre>{@code
     * MutableShort.of((short) 42).doubleValue();  // 42.0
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
     * Compares the current values of the two wrappers using {@link Short#compare(short, short)}.
     * The comparison uses signed values.
     *
     * <pre>{@code
     * MutableShort a = MutableShort.of((short) 10);
     * MutableShort b = MutableShort.of((short) 20);
     * boolean less = a.compareTo(b) < 0;  // true
     * a.compareTo(MutableShort.of((short) 10));  // 0
     * }</pre>
     *
     * @param other the wrapper to compare with this one
     * @return a negative integer, zero, or a positive integer if this value is less than,
     *         equal to, or greater than the other value, respectively
     * @throws NullPointerException if {@code other} is {@code null}
     * @see #equals(Object)
     */
    @Override
    public int compareTo(final MutableShort other) throws NullPointerException {
        return Short.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code obj} is a {@code MutableShort} with the same current value.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.equals(MutableShort.of((short) 10));  // true
     * num.equals(MutableShort.of((short) 20));  // false
     * num.equals(Short.valueOf((short) 10));  // false
     * }</pre>
     *
     * @param obj the object to compare with this wrapper
     * @return {@code true} if the wrappers are equal, {@code false} otherwise
     * @see #hashCode()
     * @see #compareTo(MutableShort)
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableShort other && value == other.value;
    }

    /**
     * Returns the hash code of the current value using {@link Short#hashCode(short)}.
     * The hash is the signed value widened to {@code int}.
     *
     * <p>Changing the value can change the hash code. Remove this wrapper from any
     * hash-based map or set that uses it as a key or element before changing it.</p>
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * num.hashCode();  // 10
     * }</pre>
     *
     * @return the hash code of the current value
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return Short.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the string representation of the current value.
     * The result uses signed decimal notation.
     *
     * <pre>{@code
     * MutableShort num = MutableShort.of((short) 10);
     * String text = num.toString();  // "10"
     * }</pre>
     *
     * @return the current value as a string
     * @see N#stringOf(short)
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
