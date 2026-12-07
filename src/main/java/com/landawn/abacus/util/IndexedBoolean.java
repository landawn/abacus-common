/*
 * Copyright (C) 2016 HaiYang Li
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
 * Represents a primitive boolean value paired with an index position.
 *
 * <p>This class is a specialized version of {@code Indexed<Boolean>} for primitive boolean
 * values, providing better performance by avoiding boxing/unboxing overhead.</p>
 *
 * <p>This class is immutable. The index is stored as a {@code long}; read it as an {@code int} via
 * {@link #index()} (which throws {@link ArithmeticException} on overflow) or as a {@code long} via
 * {@link #longIndex()}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * IndexedBoolean indexedBool = IndexedBoolean.of(true, 5);
 * boolean value = indexedBool.value();  // returns true
 * int index = indexedBool.index();      // returns 5
 * }</pre>
 *
 * @see Indexed
 * @see IndexedByte
 * @see IndexedChar
 * @see IndexedShort
 * @see IndexedInt
 * @see IndexedLong
 * @see IndexedFloat
 * @see IndexedDouble
 */
@com.landawn.abacus.annotation.Immutable
public final class IndexedBoolean extends AbstractIndexed {

    /** The boolean value associated with the index. */
    private final boolean value;

    /**
     * Constructs an IndexedBoolean instance with the specified index and value.
     * This is a package-private constructor; use {@link #of(boolean, int)} or
     * {@link #of(boolean, long)} factory methods for creating instances.
     *
     * @param index the index position (non-negative long value)
     * @param value the boolean value to be associated with the index
     */
    IndexedBoolean(final long index, final boolean value) {
        super(index);
        this.value = value;
    }

    /**
     * Creates a new IndexedBoolean instance with the specified value and index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IndexedBoolean indexed = IndexedBoolean.of(true, 5);
     * }</pre>
     *
     * @param value the boolean value to be associated with the index
     * @param index the index position (must be non-negative, 0 to Integer.MAX_VALUE)
     * @return a new immutable IndexedBoolean instance containing the specified value and index
     * @throws IllegalArgumentException if index is negative (index &lt; 0).
     */
    public static IndexedBoolean of(final boolean value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedBoolean(index, value);
    }

    /**
     * Creates a new IndexedBoolean instance with the specified value and index.
     *
     * <p>This overload accepts a long index for cases where the index might exceed Integer.MAX_VALUE.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IndexedBoolean indexed = IndexedBoolean.of(true, 5000000000L);
     * }</pre>
     *
     * @param value the boolean value to be associated with the index
     * @param index the index position (must be non-negative, 0 to Long.MAX_VALUE)
     * @return a new immutable IndexedBoolean instance containing the specified value and index
     * @throws IllegalArgumentException if index is negative (index &lt; 0).
     */
    public static IndexedBoolean of(final boolean value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedBoolean(index, value);
    }

    /**
     * Returns the boolean value stored in this IndexedBoolean instance.
     *
     * <p>The index associated with this value can be retrieved through {@link #index()}
     * or {@link #longIndex()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IndexedBoolean indexed = IndexedBoolean.of(true, 5);
     * boolean value = indexed.value();   // returns true
     * }</pre>
     *
     * @return the boolean value associated with this index
     */
    public boolean value() {
        return value;
    }

    /**
     * Returns the hash code of this {@code IndexedBoolean} instance.
     *
     * <p>The hash code is computed from both the index and the boolean value,
     * so instances that differ only by value will produce different hash codes.</p>
     *
     * @return the hash code value for this object
     */
    @Override
    public int hashCode() {
        // Deliberately NOT the sibling Indexed* template `31 * Boolean.hashCode(value) + hashLong(index)`:
        // the compact 0/1 form is this class's published hash (of(true, 10) -> 10, of(false, 10) -> 41, pinned
        // by IndexedBooleanTest#testHashCode_SpecificValues), so regenerating it from the template would
        // silently change every stored hash. equals/hashCode stay mutually consistent either way.
        return 31 * (value ? 0 : 1) + hashLong(index);
    }

    /**
     * Checks if this IndexedBoolean instance is equal to another object.
     *
     * <p>Two IndexedBoolean instances are equal if they have the same index and value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IndexedBoolean indexed1 = IndexedBoolean.of(true, 5);
     * IndexedBoolean indexed2 = IndexedBoolean.of(true, 5);
     * IndexedBoolean indexed3 = IndexedBoolean.of(false, 5);
     *
     * indexed1.equals(indexed2);  // returns true
     * indexed1.equals(indexed3);  // returns false
     * }</pre>
     *
     * @param obj the object to compare with this IndexedBoolean instance for equality
     * @return {@code true} if the specified object is an IndexedBoolean with the same
     *         index and value, {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof IndexedBoolean other && other.index == index && other.value == value);
    }

    /**
     * Returns a string representation of this IndexedBoolean instance.
     *
     * <p>The format is: {@code [index]=value}</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IndexedBoolean indexed = IndexedBoolean.of(true, 5);
     * System.out.println(indexed);   // prints [5]=true
     * }</pre>
     *
     * @return a string representation in the format {@code [index]=value}
     */
    @Override
    public String toString() {
        return "[" + index + "]=" + value;
    }
}
