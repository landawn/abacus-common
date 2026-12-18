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
 * An immutable pair of a primitive {@code int} value and its {@code long} index in a sequence.
 *
 * <p>Both {@link #of(int, int)} and {@link #of(int, long)} take the value first
 * and require a non-negative index. Use {@link #longIndex()} to read the full index.
 * {@link #index()} throws {@link ArithmeticException} if the index does not fit in an {@code int}.</p>
 *
 * <p>This specialization of {@link Indexed} stores and returns the value without boxing
 * it in an {@link Integer} object.</p>
 *
 * <p>Two pairs are equal when they have the same concrete class, index, and value.</p>
 *
 * <pre>{@code
 * IndexedInt item = IndexedInt.of(42, 5);
 * int value = item.value();  // 42
 * int index = item.index();  // 5
 * item.toString();  // "[5]=42"
 * }</pre>
 *
 * @see Indexed
 * @see IndexedBoolean
 * @see IndexedByte
 * @see IndexedChar
 * @see IndexedShort
 * @see IndexedLong
 * @see IndexedFloat
 * @see IndexedDouble
 */
@com.landawn.abacus.annotation.Immutable
public final class IndexedInt extends AbstractIndexed {

    /** The {@code int} value associated with the index. */
    private final int value;

    /**
     * Stores the index and value without checking the sign of the index.
     * The public factories {@link #of(int, int)} and {@link #of(int, long)} validate the index.
     *
     * @param index the index to store
     * @param value the value to associate with the index
     */
    IndexedInt(final long index, final int value) {
        super(index);
        this.value = value;
    }

    /**
     * Pairs the supplied value with a non-negative {@code int} index.
     * Use {@link #of(int, long)} for indices greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedInt item = IndexedInt.of(42, 0);
     * int position = item.index();  // 0
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Integer#MAX_VALUE}
     * @return a new {@code IndexedInt} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(int, long)
     */
    public static IndexedInt of(final int value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedInt(index, value);
    }

    /**
     * Pairs the supplied value with a non-negative {@code long} index.
     * Use {@link #longIndex()} to read an index greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedInt item = IndexedInt.of(42, 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * item.index();  // throws ArithmeticException
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Long#MAX_VALUE}
     * @return a new {@code IndexedInt} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(int, int)
     */
    public static IndexedInt of(final int value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedInt(index, value);
    }

    /**
     * Returns the {@code int} value associated with this index.
     *
     * <pre>{@code
     * IndexedInt item = IndexedInt.of(42, 5);
     * int value = item.value();  // 42
     * }</pre>
     *
     * @return the stored value
     * @see #index()
     * @see #longIndex()
     */
    public int value() {
        return value;
    }

    /**
     * Returns a hash code computed from the value and the full {@code long} index.
     *
     * <pre>{@code
     * IndexedInt item = IndexedInt.of(42, 5);
     * boolean sameHash = item.hashCode() == IndexedInt.of(42, 5L).hashCode();  // true
     * }</pre>
     *
     * @return the hash code of this pair
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return 31 * Integer.hashCode(value) + hashLong(index);
    }

    /**
     * Returns {@code true} if {@code obj} is an {@code IndexedInt} with the same
     * index and an equal value.
     *
     * <pre>{@code
     * IndexedInt item = IndexedInt.of(42, 5);
     * item.equals(IndexedInt.of(42, 5L));  // true
     * item.equals(IndexedInt.of(42, 6));  // false
     * item.equals(IndexedInt.of(43, 5));  // false
     * }</pre>
     *
     * @param obj the object to compare with this pair
     * @return {@code true} if the pairs are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof IndexedInt other && other.index == index && other.value == value);
    }

    /**
     * Returns this pair in the format {@code [index]=value}.
     *
     * <pre>{@code
     * IndexedInt item = IndexedInt.of(42, 5);
     * String text = item.toString();  // "[5]=42"
     * }</pre>
     *
     * @return the full index in brackets, followed by {@code =} and the value
     */
    @Override
    public String toString() {
        return "[" + index + "]=" + value;
    }

}
