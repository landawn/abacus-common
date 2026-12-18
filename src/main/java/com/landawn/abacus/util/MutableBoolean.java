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
 * A mutable wrapper for a {@code boolean} value. A method or lambda can update
 * the value through a shared reference, and the caller can read it with {@link #value()}.
 *
 * <p>Pass {@link #value()} to {@code String.format("%b", ...)}. The formatter treats
 * a non-null wrapper as {@code true} even when the stored value is {@code false}.</p>
 *
 * <p><strong>Thread safety.</strong> The flag is {@code volatile}, so individual writes are
 * visible to other threads. Updates that depend on the previous value, such as
 * {@link #getAndSet(boolean)}, {@link #negate()} and {@link #setIf(Throwables.BooleanPredicate, boolean)},
 * are not atomic. Use external synchronization or {@link java.util.concurrent.atomic.AtomicBoolean}
 * when concurrent updates must be atomic.</p>
 *
 * <p><strong>Keys and set elements.</strong> Equality, hashing, and ordering depend on the
 * current value. Changing it while the wrapper is a map key or a set element can make
 * the entry unreachable. Remove the wrapper before changing its value.</p>
 *
 * <pre>{@code
 * MutableBoolean flag = MutableBoolean.of(false);
 * List.of("one", "", "two").forEach(word -> {
 *     if (word.isEmpty()) {
 *         flag.setTrue();
 *     }
 * });
 * flag.value();  // true
 * }</pre>
 *
 * <p>This class is adapted from Apache Commons Lang.</p>
 *
 * @see Boolean
 * @see Serializable
 * @see Comparable
 * @see Mutable
 */
public final class MutableBoolean implements Mutable, Serializable, Comparable<MutableBoolean> {

    /** Identifies compatible versions of this class during deserialization. */
    @Serial
    private static final long serialVersionUID = -4830728138360036487L;

    /**
     * The current {@code boolean} value. The {@code volatile} field makes writes visible across threads.
     */
    private volatile boolean value;

    /**
     * Creates a wrapper initialized to {@code false}.
     *
     * <pre>{@code
     * MutableBoolean flag = new MutableBoolean();
     * flag.value();  // false
     * }</pre>
     *
     * @see #of(boolean)
     */
    MutableBoolean() {
    }

    /**
     * Creates a wrapper with the specified initial value.
     *
     * <pre>{@code
     * MutableBoolean flag = new MutableBoolean(false);
     * flag.value();  // false
     * }</pre>
     *
     * @param value the initial value
     * @see #of(boolean)
     */
    MutableBoolean(final boolean value) {
        this.value = value;
    }

    /**
     * Creates a new {@code MutableBoolean} with the specified initial value.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.value();  // false
     * }</pre>
     *
     * @param value the initial value
     * @return a new wrapper containing {@code value}
     * @see #value()
     */
    public static MutableBoolean of(final boolean value) {
        return new MutableBoolean(value);
    }

    /**
     * Returns the current {@code boolean} value.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * boolean current = flag.value();  // false
     * }</pre>
     *
     * @return the current {@code boolean} value
     * @see #setValue(boolean)
     */
    public boolean value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the current {@code boolean} value. This method is equivalent to {@link #value()}.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.getValue();  // false
     * flag.setValue(true);
     * flag.getValue();  // true
     * }</pre>
     *
     * @return the current {@code boolean} value
     * @deprecated Use {@link #value()} instead.
     */
    @Deprecated
    public boolean getValue() { // NOSONAR
        return value;
    }

    /**
     * Replaces the current value with {@code newValue}.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.setValue(true);
     * flag.value();  // true
     * }</pre>
     *
     * @param newValue the value to store
     * @see #value()
     * @see #getAndSet(boolean)
     * @see #setAndGet(boolean)
     */
    public void setValue(final boolean newValue) {
        this.value = newValue;
    }

    /**
     * Stores {@code newValue} and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * boolean previous = flag.getAndSet(true);  // false
     * flag.value();  // true
     * }</pre>
     *
     * @param newValue the value to store
     * @return the value before the assignment
     * @see #setAndGet(boolean)
     * @see #setValue(boolean)
     */
    public boolean getAndSet(final boolean newValue) { // NOSONAR
        final boolean result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Stores {@code newValue} and returns the assigned value.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * boolean current = flag.setAndGet(true);  // true
     * flag.value();  // true
     * }</pre>
     *
     * @param newValue the value to store
     * @return the assigned value, {@code newValue}
     * @see #getAndSet(boolean)
     * @see #setValue(boolean)
     */
    public boolean setAndGet(final boolean newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Inverts the current value and returns the previous value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * boolean previous = flag.getAndNegate();  // true
     * flag.value();  // false
     * }</pre>
     *
     * @return the value before negation
     * @see #negateAndGet()
     * @see #negate()
     */
    public boolean getAndNegate() { // NOSONAR
        final boolean result = value;
        value = !result;
        return result;
    }

    /**
     * Inverts the current value and returns the new value.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * boolean current = flag.negateAndGet();  // false
     * flag.value();  // false
     * }</pre>
     *
     * @return the value after negation
     * @see #getAndNegate()
     * @see #negate()
     */
    public boolean negateAndGet() {
        final boolean next = !value;
        value = next;
        return next;
    }

    /**
     * Tests the current value once and stores {@code newValue} if the predicate returns {@code true}.
     * If the predicate returns {@code false} or throws, this method makes no assignment.
     * The test and assignment are separate operations.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.setIf(v -> !v, true);  // true
     * flag.setIf(v -> !v, false);  // false
     * flag.setIf(v -> true, true);  // true
     * flag.value();  // true
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to the current value
     * @param newValue the value to store if the predicate returns {@code true}
     * @return the predicate result, even when {@code newValue} equals the current value
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #setValue(boolean)
     */
    public <E extends Exception> boolean setIf(final Throwables.BooleanPredicate<E> predicate, final boolean newValue) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(value)) {
            value = newValue;
            return true;
        }

        return false;
    }

    /**
     * Sets the current value to {@code false}.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * flag.setFalse();
     * flag.value();  // false
     * }</pre>
     *
     * @see #setTrue()
     * @see #setValue(boolean)
     */
    public void setFalse() {
        value = false;
    }

    /**
     * Sets the current value to {@code true}.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.setTrue();
     * flag.value();  // true
     * }</pre>
     *
     * @see #setFalse()
     * @see #setValue(boolean)
     */
    public void setTrue() {
        value = true;
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if the current value is {@code true}.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * flag.isTrue();  // true
     * flag.setFalse();
     * flag.isTrue();  // false
     * }</pre>
     *
     * @return {@code true} if the current value is {@code true}, {@code false} otherwise
     * @see #isFalse()
     * @see #value()
     */
    public boolean isTrue() { //NOSONAR
        return value;
    }

    /**
     * Returns {@code true} if the current value is {@code false}.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.isFalse();  // true
     * flag.setTrue();
     * flag.isFalse();  // false
     * }</pre>
     *
     * @return {@code true} if the current value is {@code false}, {@code false} otherwise
     * @see #isTrue()
     * @see #value()
     */
    public boolean isFalse() {
        return !value;
    }

    /**
     * Inverts the current value, changing {@code true} to {@code false} and vice versa.
     * The read and write are separate operations. Use external synchronization for an atomic update.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * flag.negate();
     * flag.value();  // false
     * }</pre>
     *
     * @see #getAndNegate()
     * @see #negateAndGet()
     */
    public void negate() {
        value = !value;
    }

    //-----------------------------------------------------------------------

    /**
     * Compares the current values of the two wrappers using {@link Boolean#compare(boolean, boolean)}.
     * The value {@code false} precedes {@code true}.
     *
     * <pre>{@code
     * MutableBoolean a = MutableBoolean.of(false);
     * MutableBoolean b = MutableBoolean.of(true);
     * boolean less = a.compareTo(b) < 0;  // true
     * a.compareTo(MutableBoolean.of(false));  // 0
     * }</pre>
     *
     * @param other the wrapper to compare with this one
     * @return a negative integer, zero, or a positive integer if this value is less than,
     *         equal to, or greater than the other value, respectively
     * @throws NullPointerException if {@code other} is {@code null}
     * @see #equals(Object)
     */
    @Override
    public int compareTo(final MutableBoolean other) throws NullPointerException {
        // Identity short-circuit preserves reflexivity: value is volatile, so two reads of this could differ under concurrent mutation.
        return this == other ? 0 : Boolean.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns {@code true} if {@code obj} is a {@code MutableBoolean} with the same current value.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.equals(MutableBoolean.of(false));  // true
     * flag.equals(MutableBoolean.of(true));  // false
     * flag.equals(Boolean.valueOf(false));  // false
     * }</pre>
     *
     * @param obj the object to compare with this wrapper
     * @return {@code true} if the wrappers are equal, {@code false} otherwise
     * @see #hashCode()
     * @see #compareTo(MutableBoolean)
     */
    @Override
    public boolean equals(final Object obj) {
        // Identity short-circuit preserves reflexivity: value is volatile, so two reads of this could differ under concurrent mutation.
        return obj == this || obj instanceof MutableBoolean other && value == other.value;
    }

    /**
     * Returns the hash code of the current value using {@link Boolean#hashCode(boolean)}.
     * The hash is {@code 1231} for {@code true} and {@code 1237} for {@code false}.
     *
     * <p>Changing the value can change the hash code. Remove this wrapper from any
     * hash-based map or set that uses it as a key or element before changing it.</p>
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.hashCode();  // 1237
     * }</pre>
     *
     * @return the hash code of the current value
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return Boolean.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the string representation of the current value.
     * The result is {@code "true"} or {@code "false"}.
     *
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * String text = flag.toString();  // "false"
     * }</pre>
     *
     * @return the current value as a string
     * @see N#stringOf(boolean)
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
