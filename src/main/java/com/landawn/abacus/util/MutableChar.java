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
import java.io.Serializable;

/**
 * A mutable wrapper for a {@code char} value. A method or lambda can update
 * the value through a shared reference, and the caller can read it with {@link #value()}.
 *
 * <p>The value is one UTF-16 code unit. Arithmetic wraps between {@link Character#MIN_VALUE}
 * and {@link Character#MAX_VALUE}. Stepping through code units can split a surrogate pair.
 * Pass {@link #value()} to {@code String.format("%c", ...)}.</p>
 *
 * <p><strong>Thread safety.</strong> This class is not thread-safe. If multiple threads
 * access the same instance and any thread modifies it, synchronize all access externally.
 * Operations such as {@link #getAndSet(char)} and {@link #getAndIncrement()} are not atomic.</p>
 *
 * <p><strong>Keys and set elements.</strong> Equality, hashing, and ordering depend on the
 * current value. Changing it while the wrapper is a map key or a set element can make
 * the entry unreachable. Remove the wrapper before changing its value.</p>
 *
 * <pre>{@code
 * MutableChar letter = MutableChar.of('A');
 * letter.increment();
 * char current = letter.incrementAndGet();  // 'C'
 * char previous = letter.getAndSet('Z');    // 'C'
 * letter.value();  // 'Z'
 * }</pre>
 *
 * <p>This class is adapted from Apache Commons Lang.</p>
 *
 * @see Character
 * @see Serializable
 * @see Comparable
 * @see Mutable
 */
public final class MutableChar implements Mutable, Serializable, Comparable<MutableChar> {
    /** Identifies compatible versions of this class during deserialization. */
    @Serial
    private static final long serialVersionUID = 6807507696378901820L;

    /**
     * The current {@code char} value.
     */
    private char value;

    /**
     * Creates a wrapper initialized to the null character ({@code U+0000}).
     *
     * <pre>{@code
     * MutableChar letter = new MutableChar();
     * letter.value();  // '\0'
     * }</pre>
     *
     * @see #of(char)
     */
    MutableChar() {
    }

    /**
     * Creates a wrapper with the specified initial value.
     *
     * <pre>{@code
     * MutableChar letter = new MutableChar('C');
     * letter.value();  // 'C'
     * }</pre>
     *
     * @param value the initial value
     * @see #of(char)
     */
    MutableChar(final char value) {
        this.value = value;
    }

    /**
     * Creates a new {@code MutableChar} with the specified initial value.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.value();  // 'C'
     * }</pre>
     *
     * @param value the initial value
     * @return a new wrapper containing {@code value}
     * @see #value()
     */
    public static MutableChar of(final char value) {
        return new MutableChar(value);
    }

    /**
     * Returns the current {@code char} value.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char current = letter.value();  // 'C'
     * }</pre>
     *
     * @return the current {@code char} value
     * @see #setValue(char)
     */
    public char value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the current {@code char} value. This method is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.getValue();  // 'C'
     * letter.setValue('Q');
     * letter.getValue();  // 'Q'
     * }</pre>
     *
     * @return the current {@code char} value
     * @deprecated Use {@link #value()} instead.
     */
    @Deprecated
    public char getValue() {
        return value;
    }

    /**
     * Replaces the current value with {@code newValue}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.setValue('Q');
     * letter.value();  // 'Q'
     * }</pre>
     *
     * @param newValue the value to store
     * @see #value()
     * @see #getAndSet(char)
     * @see #setAndGet(char)
     */
    public void setValue(final char newValue) {
        this.value = newValue;
    }

    /**
     * Stores {@code newValue} and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char previous = letter.getAndSet('Q');  // 'C'
     * letter.value();  // 'Q'
     * }</pre>
     *
     * @param newValue the value to store
     * @return the value before the assignment
     * @see #setAndGet(char)
     * @see #setValue(char)
     */
    public char getAndSet(final char newValue) {
        final char result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Stores {@code newValue} and returns the assigned value.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char current = letter.setAndGet('Q');  // 'Q'
     * letter.value();  // 'Q'
     * }</pre>
     *
     * @param newValue the value to store
     * @return the assigned value, {@code newValue}
     * @see #getAndSet(char)
     * @see #setValue(char)
     */
    public char setAndGet(final char newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Tests the current value once and stores {@code newValue} if the predicate returns {@code true}.
     * If the predicate returns {@code false} or throws, this method makes no assignment.
     * The test and assignment are separate operations.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.setIf(c -> c < 'M', 'Q');  // true
     * letter.setIf(c -> c < 'M', 'C');  // false
     * letter.setIf(v -> true, 'Q');  // true
     * letter.value();  // 'Q'
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to the current value
     * @param newValue the value to store if the predicate returns {@code true}
     * @return the predicate result, even when {@code newValue} equals the current value
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #setValue(char)
     */
    public <E extends Exception> boolean setIf(final Throwables.CharPredicate<E> predicate, final char newValue) throws IllegalArgumentException, E {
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
     * The value wraps from {@link Character#MAX_VALUE} to {@link Character#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.increment();
     * letter.value();  // 'D'
     *
     * letter.setValue(Character.MAX_VALUE);
     * letter.increment();
     * letter.value();  // Character.MIN_VALUE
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
     * The value wraps from {@link Character#MIN_VALUE} to {@link Character#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.decrement();
     * letter.value();  // 'B'
     *
     * letter.setValue(Character.MIN_VALUE);
     * letter.decrement();
     * letter.value();  // Character.MAX_VALUE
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
     * The result wraps modulo 65,536 in UTF-16 code unit order.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.add((char) 2);
     * letter.value();  // 'E'
     * }</pre>
     *
     * @param delta the number of code units to add
     * @deprecated Use {@link MutableInt} for numeric arithmetic or {@link #increment()}
     *             to advance by one UTF-16 code unit.
     */
    @Deprecated
    public void add(final char delta) {
        value += delta;
    }

    /**
     * Subtracts {@code delta} from the current value.
     * The result wraps modulo 65,536 in UTF-16 code unit order.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.subtract((char) 2);
     * letter.value();  // 'A'
     * }</pre>
     *
     * @param delta the number of code units to subtract
     * @deprecated Use {@link MutableInt} for numeric arithmetic or {@link #decrement()}
     *             to move back by one UTF-16 code unit.
     */
    @Deprecated
    public void subtract(final char delta) {
        value -= delta;
    }

    //-----------------------------------------------------------------------

    /**
     * Increments the current value by one and returns the previous value.
     * The value wraps from {@link Character#MAX_VALUE} to {@link Character#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char previous = letter.getAndIncrement();  // 'C'
     * letter.value();  // 'D'
     * }</pre>
     *
     * @return the value before incrementing
     * @see #incrementAndGet()
     * @see #increment()
     */
    public char getAndIncrement() {
        return value++;
    }

    /**
     * Decrements the current value by one and returns the previous value.
     * The value wraps from {@link Character#MIN_VALUE} to {@link Character#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char previous = letter.getAndDecrement();  // 'C'
     * letter.value();  // 'B'
     * }</pre>
     *
     * @return the value before decrementing
     * @see #decrementAndGet()
     * @see #decrement()
     */
    public char getAndDecrement() {
        return value--;
    }

    /**
     * Increments the current value by one and returns the new value.
     * The value wraps from {@link Character#MAX_VALUE} to {@link Character#MIN_VALUE}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char current = letter.incrementAndGet();  // 'D'
     * letter.value();  // 'D'
     * }</pre>
     *
     * @return the value after incrementing
     * @see #getAndIncrement()
     * @see #increment()
     */
    public char incrementAndGet() {
        return ++value;
    }

    /**
     * Decrements the current value by one and returns the new value.
     * The value wraps from {@link Character#MIN_VALUE} to {@link Character#MAX_VALUE}.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char current = letter.decrementAndGet();  // 'B'
     * letter.value();  // 'B'
     * }</pre>
     *
     * @return the value after decrementing
     * @see #getAndDecrement()
     * @see #decrement()
     */
    public char decrementAndGet() {
        return --value;
    }

    /**
     * Adds {@code delta} to the current value and returns the previous value.
     * The result wraps modulo 65,536 in UTF-16 code unit order.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char previous = letter.getAndAdd((char) 2);  // 'C'
     * letter.value();  // 'E'
     * }</pre>
     *
     * @param delta the number of code units to add
     * @return the value before the addition
     * @deprecated Use {@link MutableInt} for numeric arithmetic or {@link #getAndIncrement()}
     *             to advance by one UTF-16 code unit.
     */
    @Deprecated
    public char getAndAdd(final char delta) {
        final char prev = value;
        value += delta;
        return prev;
    }

    /**
     * Adds {@code delta} to the current value and returns the new value.
     * The result wraps modulo 65,536 in UTF-16 code unit order.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * char current = letter.addAndGet((char) 2);  // 'E'
     * letter.value();  // 'E'
     * }</pre>
     *
     * @param delta the number of code units to add
     * @return the value after the addition
     * @deprecated Use {@link MutableInt} for numeric arithmetic or {@link #incrementAndGet()}
     *             to advance by one UTF-16 code unit.
     */
    @Deprecated
    public char addAndGet(final char delta) {
        return value += delta;
    }

    //-----------------------------------------------------------------------

    /**
     * Compares the current values of the two wrappers using {@link Character#compare(char, char)}.
     * Characters are ordered by the unsigned values of their UTF-16 code units.
     *
     * <pre>{@code
     * MutableChar a = MutableChar.of('C');
     * MutableChar b = MutableChar.of('Q');
     * boolean less = a.compareTo(b) < 0;  // true
     * a.compareTo(MutableChar.of('C'));  // 0
     * }</pre>
     *
     * @param other the wrapper to compare with this one
     * @return a negative integer, zero, or a positive integer if this value is less than,
     *         equal to, or greater than the other value, respectively
     * @throws NullPointerException if {@code other} is {@code null}
     * @see #equals(Object)
     */
    @Override
    public int compareTo(final MutableChar other) throws NullPointerException {
        return Character.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code obj} is a {@code MutableChar} with the same current value.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.equals(MutableChar.of('C'));  // true
     * letter.equals(MutableChar.of('Q'));  // false
     * letter.equals(Character.valueOf('C'));  // false
     * }</pre>
     *
     * @param obj the object to compare with this wrapper
     * @return {@code true} if the wrappers are equal, {@code false} otherwise
     * @see #hashCode()
     * @see #compareTo(MutableChar)
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableChar other && value == other.value;
    }

    /**
     * Returns the hash code of the current value using {@link Character#hashCode(char)}.
     * The hash is the numeric value of the UTF-16 code unit.
     *
     * <p>Changing the value can change the hash code. Remove this wrapper from any
     * hash-based map or set that uses it as a key or element before changing it.</p>
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * letter.hashCode();  // 67
     * }</pre>
     *
     * @return the hash code of the current value
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return Character.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the string representation of the current value.
     * The result contains exactly one UTF-16 code unit.
     *
     * <pre>{@code
     * MutableChar letter = MutableChar.of('C');
     * String text = letter.toString();  // "C"
     * }</pre>
     *
     * @return the current value as a string
     * @see N#stringOf(char)
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }
}
