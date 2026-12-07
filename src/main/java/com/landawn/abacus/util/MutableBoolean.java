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
 * A mutable wrapper for a {@code boolean} value, providing methods to modify the wrapped value.
 *
 * <p>This class is useful in scenarios where you need to pass a boolean by reference,
 * negate flags in lambda expressions, or store changing boolean values in collections
 * without creating new Boolean objects.</p>
 *
 * <p><strong>Thread Safety:</strong> The internal {@code boolean} field is declared {@code volatile}
 * so that individual reads ({@link #value()}, {@link #isTrue()}, {@link #isFalse()}) and writes
 * ({@link #setValue(boolean)}, {@link #setTrue()}, {@link #setFalse()}) are immediately visible across
 * threads (for example, when used as a shared flag in parallel stream operations). However, compound
 * operations such as {@link #getAndSet(boolean)}, {@link #getAndNegate()}, {@link #negateAndGet()},
 * {@link #negate()}, and {@link #setIf(Throwables.BooleanPredicate, boolean)} are <strong>NOT atomic</strong>.
 * If multiple threads perform concurrent compound updates, external synchronization or
 * {@link java.util.concurrent.atomic.AtomicBoolean} is required.</p>
 *
 * <p><strong>Note:</strong> This class has value-based {@code equals}/{@code hashCode} but is
 * mutable. Do not mutate an instance while it is in use as a key in a hash-based collection or as
 * an element of a hash set; changing the value can make the entry unreachable in its current
 * bucket.</p>
 *
 * <p>Note that MutableBoolean does not extend Boolean, so it is not treated by
 * {@code String.format} as a Boolean parameter.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * MutableBoolean flag = MutableBoolean.of(false);
 * list.forEach(item -> {
 *     if (item.meetsCondition()) {
 *         flag.setTrue();
 *     }
 * });
 * System.out.println("Condition met: " + flag.value());
 * }</pre>
 *
 * <p>Note: This class is adapted from Apache Commons Lang.</p>
 *
 * @see Boolean
 * @see Serializable
 * @see Comparable
 * @see Mutable
 */
public final class MutableBoolean implements Mutable, Serializable, Comparable<MutableBoolean> {

    @Serial
    private static final long serialVersionUID = -4830728138360036487L;

    /**
     * The mutable boolean value. Volatile to ensure cross-thread visibility
     * when used as a shared flag in parallel stream operations (e.g., takeWhile/dropWhile).
     */
    private volatile boolean value;

    /**
     * Constructs a new MutableBoolean with the default value of {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * }</pre>
     *
     */
    MutableBoolean() {
    }

    /**
     * Constructs a new MutableBoolean with the specified initial value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * }</pre>
     *
     * @param value the initial value to store
     */
    MutableBoolean(final boolean value) {
        this.value = value;
    }

    /**
     * Creates a new MutableBoolean instance with the specified value.
     * This is a factory method that provides a more fluent way to create instances.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean enabled = MutableBoolean.of(true);
     * }</pre>
     *
     * @param value the initial value
     * @return a new MutableBoolean instance containing the specified value
     */
    public static MutableBoolean of(final boolean value) {
        return new MutableBoolean(value);
    }

    /**
     * Returns the current boolean value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * boolean val = flag.value();   // returns true
     * }</pre>
     *
     * @return the current boolean value
     */
    public boolean value() {
        return value;
    }

    //-----------------------------------------------------------------------

    /**
     * Gets the value as a primitive boolean.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * boolean val = flag.getValue();   // returns true, value is unchanged
     *
     * flag.setFalse();
     * val = flag.getValue();           // returns false, value is unchanged
     *
     * MutableBoolean def = MutableBoolean.of(false);
     * val = def.getValue();            // returns false (the default value)
     * }</pre>
     *
     * @return the current boolean value
     * @deprecated replaced by {@link #value()}.
     */
    @Deprecated
    public boolean getValue() { // NOSONAR
        return value;
    }

    /**
     * Sets the value to the specified boolean.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.setValue(true);   // value is now true
     * }</pre>
     *
     * @param newValue the value to set
     */
    public void setValue(final boolean newValue) {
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
     * MutableBoolean flag = MutableBoolean.of(true);
     * boolean old = flag.getAndSet(false);   // returns true, value is now false
     * }</pre>
     *
     * @param newValue the new value to set
     * @return the value before it was updated
     */
    public boolean getAndSet(final boolean newValue) { // NOSONAR
        final boolean result = this.value;
        this.value = newValue;
        return result;
    }

    /**
     * Sets the value and then returns it.
     * This is useful when you want to update and immediately use the new value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * boolean newVal = flag.setAndGet(true);   // returns true, value is now true
     * }</pre>
     *
     * @param newValue the new value to set
     * @return the new value after it has been set
     */
    public boolean setAndGet(final boolean newValue) {
        this.value = newValue;
        return newValue;
    }

    /**
     * Returns the current value and then inverts it ({@code true} becomes {@code false}, {@code false} becomes {@code true}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * boolean old = flag.getAndNegate();   // returns true, value is now false
     * }</pre>
     *
     * @return the value before negating
     */
    public boolean getAndNegate() { // NOSONAR
        final boolean result = value;
        value = !result;
        return result;
    }

    /**
     * Inverts the current value and then returns it ({@code true} becomes {@code false}, {@code false} becomes {@code true}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * boolean newVal = flag.negateAndGet();   // returns false, value is now false
     * }</pre>
     *
     * @return the value after negating
     */
    public boolean negateAndGet() {
        final boolean next = !value;
        value = next;
        return next;
    }

    /**
     * Sets the value to {@code newValue} if the predicate evaluates to {@code true} when testing the current value.
     * If the predicate returns {@code false}, the value remains unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * boolean updated = flag.setIf(v -> !v, true);  // returns true, value is now true
     * updated = flag.setIf(v -> !v, false);         // returns false, value remains true
     * }</pre>
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to test the current value
     * @param newValue the new value to set if the condition is met
     * @return {@code true} if the value was updated, {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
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
     * Sets the value to {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * flag.setFalse();   // value is now false
     * }</pre>
     *
     */
    public void setFalse() {
        value = false;
    }

    /**
     * Sets the value to {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * flag.setTrue();   // value is now true
     * }</pre>
     *
     */
    public void setTrue() {
        value = true;
    }

    //-----------------------------------------------------------------------

    /**
     * Checks if the current value is {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * if (flag.isTrue()) {
     *     // execute when true
     * }
     * }</pre>
     *
     * @return {@code true} if the current value is {@code true}
     */
    public boolean isTrue() { //NOSONAR
        return value;
    }

    /**
     * Checks if the current value is {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(false);
     * if (flag.isFalse()) {
     *     // execute when false
     * }
     * }</pre>
     *
     * @return {@code true} if the current value is {@code false}
     */
    public boolean isFalse() {
        return !value;
    }

    /**
     * Inverts the current value ({@code true} becomes {@code false}, {@code false} becomes {@code true}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * flag.negate();  // value is now false
     * flag.negate();  // value is now true again
     * }</pre>
     *
     */
    public void negate() {
        value = !value;
    }

    //-----------------------------------------------------------------------

    /**
     * Compares this MutableBoolean to another MutableBoolean in ascending order.
     * {@code false} is considered less than {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean a = MutableBoolean.of(false);
     * MutableBoolean b = MutableBoolean.of(true);
     * int result = a.compareTo(b);   // returns negative value (false < true)
     * }</pre>
     *
     * @param other the other MutableBoolean to compare to, not {@code null}
     * @return negative if this is less (false &lt; true), zero if equal, positive if greater
     * @throws NullPointerException if {@code other} is {@code null}
     */
    @Override
    public int compareTo(final MutableBoolean other) throws NullPointerException {
        return Boolean.compare(value, other.value);
    }

    //-----------------------------------------------------------------------

    /**
     * Compares this object to the specified object. The result is {@code true} if and only if
     * the argument is not {@code null} and is a {@code MutableBoolean} object that contains the
     * same {@code boolean} value as this object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean a = MutableBoolean.of(true);
     * MutableBoolean b = MutableBoolean.of(true);
     * boolean equal = a.equals(b);   // returns true
     * }</pre>
     *
     * @param obj the object to compare with, {@code null} returns false
     * @return {@code true} if the objects represent the same boolean value; {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        return obj instanceof MutableBoolean other && value == other.value;
    }

    /**
     * Returns a hash code for this MutableBoolean.
     * The hash code is computed using {@link Boolean#hashCode(boolean)} ({@code 1231} for {@code true}
     * and {@code 1237} for {@code false}), matching {@code Boolean.TRUE.hashCode()} and
     * {@code Boolean.FALSE.hashCode()}.
     *
     * <p>Note, however, that the value is mutable: do not mutate an instance while it is in use as a
     * key in a hash-based collection, because changing the value can make the entry unreachable in
     * its current bucket (see {@link Mutable}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * int hash = flag.hashCode();   // returns Boolean.hashCode(true)
     * }</pre>
     *
     * @return a suitable hash code
     */
    @Override
    public int hashCode() {
        return Boolean.hashCode(value);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns the String representation of this MutableBoolean's value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MutableBoolean flag = MutableBoolean.of(true);
     * String str = flag.toString();   // returns "true"
     * }</pre>
     *
     * @return the String representation of the current value ("true" or "false")
     */
    @Override
    public String toString() {
        return N.stringOf(value);
    }

}
