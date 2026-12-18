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
 * An immutable pair of a primitive {@code boolean} value and its {@code long} index in a sequence.
 *
 * <p>Both {@link #of(boolean, int)} and {@link #of(boolean, long)} take the value first
 * and require a non-negative index. Use {@link #longIndex()} to read the full index.
 * {@link #index()} throws {@link ArithmeticException} if the index does not fit in an {@code int}.</p>
 *
 * <p>This specialization of {@link Indexed} stores and returns the value without boxing
 * it in a {@link Boolean} object.</p>
 *
 * <p>Two pairs are equal when they have the same concrete class, index, and value.</p>
 *
 * <pre>{@code
 * IndexedBoolean item = IndexedBoolean.of(true, 5);
 * boolean value = item.value();  // true
 * int index = item.index();  // 5
 * item.toString();  // "[5]=true"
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

    /** The {@code boolean} value associated with the index. */
    private final boolean value;

    /**
     * Stores the index and value without checking the sign of the index.
     * The public factories {@link #of(boolean, int)} and {@link #of(boolean, long)} validate the index.
     *
     * @param index the index to store
     * @param value the value to associate with the index
     */
    IndexedBoolean(final long index, final boolean value) {
        super(index);
        this.value = value;
    }

    /**
     * Pairs the supplied value with a non-negative {@code int} index.
     * Use {@link #of(boolean, long)} for indices greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedBoolean item = IndexedBoolean.of(true, 0);
     * int position = item.index();  // 0
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Integer#MAX_VALUE}
     * @return a new {@code IndexedBoolean} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(boolean, long)
     */
    public static IndexedBoolean of(final boolean value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedBoolean(index, value);
    }

    /**
     * Pairs the supplied value with a non-negative {@code long} index.
     * Use {@link #longIndex()} to read an index greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedBoolean item = IndexedBoolean.of(true, 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * item.index();  // throws ArithmeticException
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Long#MAX_VALUE}
     * @return a new {@code IndexedBoolean} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(boolean, int)
     */
    public static IndexedBoolean of(final boolean value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedBoolean(index, value);
    }

    /**
     * Returns the {@code boolean} value associated with this index.
     *
     * <pre>{@code
     * IndexedBoolean item = IndexedBoolean.of(true, 5);
     * boolean value = item.value();  // true
     * }</pre>
     *
     * @return the stored value
     * @see #index()
     * @see #longIndex()
     */
    public boolean value() {
        return value;
    }

    /**
     * Returns a hash code computed from the value and the full {@code long} index.
     * For a given index, {@code true} contributes zero and {@code false} contributes 31
     * to the hash code.
     *
     * <pre>{@code
     * IndexedBoolean item = IndexedBoolean.of(true, 5);
     * boolean sameHash = item.hashCode() == IndexedBoolean.of(true, 5L).hashCode();  // true
     * }</pre>
     *
     * @return the hash code of this pair
     * @see #equals(Object)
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
     * Returns {@code true} if {@code obj} is an {@code IndexedBoolean} with the same
     * index and an equal value.
     *
     * <pre>{@code
     * IndexedBoolean item = IndexedBoolean.of(true, 5);
     * item.equals(IndexedBoolean.of(true, 5L));  // true
     * item.equals(IndexedBoolean.of(true, 6));  // false
     * item.equals(IndexedBoolean.of(false, 5));  // false
     * }</pre>
     *
     * @param obj the object to compare with this pair
     * @return {@code true} if the pairs are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof IndexedBoolean other && other.index == index && other.value == value);
    }

    /**
     * Returns this pair in the format {@code [index]=value}.
     *
     * <pre>{@code
     * IndexedBoolean item = IndexedBoolean.of(true, 5);
     * String text = item.toString();  // "[5]=true"
     * }</pre>
     *
     * @return the full index in brackets, followed by {@code =} and the value
     */
    @Override
    public String toString() {
        return "[" + index + "]=" + value;
    }
}
