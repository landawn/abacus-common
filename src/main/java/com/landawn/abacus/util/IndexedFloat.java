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
 * An immutable pair of a primitive {@code float} value and its {@code long} index in a sequence.
 *
 * <p>Both {@link #of(float, int)} and {@link #of(float, long)} take the value first
 * and require a non-negative index. Use {@link #longIndex()} to read the full index.
 * {@link #index()} throws {@link ArithmeticException} if the index does not fit in an {@code int}.</p>
 *
 * <p>This specialization of {@link Indexed} stores and returns the value without boxing
 * it in a {@link Float} object.</p>
 *
 * <p>Two pairs are equal when they have the same concrete class, index, and value.
 * All NaNs compare equal, and positive and negative zero are distinct.</p>
 *
 * <pre>{@code
 * IndexedFloat item = IndexedFloat.of(3.5f, 5);
 * float value = item.value();  // 3.5
 * int index = item.index();  // 5
 * item.toString();  // "[5]=3.5"
 * }</pre>
 *
 * @see Indexed
 * @see IndexedBoolean
 * @see IndexedByte
 * @see IndexedChar
 * @see IndexedShort
 * @see IndexedInt
 * @see IndexedLong
 * @see IndexedDouble
 */
@com.landawn.abacus.annotation.Immutable
public final class IndexedFloat extends AbstractIndexed {

    /** The {@code float} value associated with the index. */
    private final float value;

    /**
     * Stores the index and value without checking the sign of the index.
     * The public factories {@link #of(float, int)} and {@link #of(float, long)} validate the index.
     *
     * @param index the index to store
     * @param value the value to associate with the index
     */
    IndexedFloat(final long index, final float value) {
        super(index);
        this.value = value;
    }

    /**
     * Pairs the supplied value with a non-negative {@code int} index.
     * Use {@link #of(float, long)} for indices greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedFloat item = IndexedFloat.of(3.5f, 0);
     * int position = item.index();  // 0
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Integer#MAX_VALUE}
     * @return a new {@code IndexedFloat} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(float, long)
     */
    public static IndexedFloat of(final float value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedFloat(index, value);
    }

    /**
     * Pairs the supplied value with a non-negative {@code long} index.
     * Use {@link #longIndex()} to read an index greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedFloat item = IndexedFloat.of(3.5f, 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * item.index();  // throws ArithmeticException
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Long#MAX_VALUE}
     * @return a new {@code IndexedFloat} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(float, int)
     */
    public static IndexedFloat of(final float value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedFloat(index, value);
    }

    /**
     * Returns the {@code float} value associated with this index.
     *
     * <pre>{@code
     * IndexedFloat item = IndexedFloat.of(3.5f, 5);
     * float value = item.value();  // 3.5
     * }</pre>
     *
     * @return the stored value
     * @see #index()
     * @see #longIndex()
     */
    public float value() {
        return value;
    }

    /**
     * Returns a hash code computed from the value and the full {@code long} index.
     * {@link Float#hashCode(float)} gives all NaNs the same hash code and
     * distinguishes positive and negative zero.
     *
     * <pre>{@code
     * IndexedFloat item = IndexedFloat.of(3.5f, 5);
     * boolean sameHash = item.hashCode() == IndexedFloat.of(3.5f, 5L).hashCode();  // true
     * }</pre>
     *
     * @return the hash code of this pair
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return 31 * Float.hashCode(value) + hashLong(index);
    }

    /**
     * Returns {@code true} if {@code obj} is an {@code IndexedFloat} with the same
     * index and an equal value.
     *
     * <p>{@link N#equals(float, float)} compares values using {@link Float#compare(float, float)}.
     * All NaNs compare equal, and positive and negative zero are distinct.</p>
     *
     * <pre>{@code
     * IndexedFloat item = IndexedFloat.of(3.5f, 5);
     * item.equals(IndexedFloat.of(3.5f, 5L));  // true
     * item.equals(IndexedFloat.of(3.5f, 6));  // false
     * item.equals(IndexedFloat.of(4.5f, 5));  // false
     * IndexedFloat.of(Float.NaN, 5).equals(IndexedFloat.of(Float.NaN, 5));  // true
     * IndexedFloat.of(0.0f, 5).equals(IndexedFloat.of(-0.0f, 5));  // false
     * }</pre>
     *
     * @param obj the object to compare with this pair
     * @return {@code true} if the pairs are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof IndexedFloat other && other.index == index && N.equals(other.value, value));
    }

    /**
     * Returns this pair in the format {@code [index]=value}.
     *
     * <pre>{@code
     * IndexedFloat item = IndexedFloat.of(3.5f, 5);
     * String text = item.toString();  // "[5]=3.5"
     * }</pre>
     *
     * @return the full index in brackets, followed by {@code =} and the value
     */
    @Override
    public String toString() {
        return "[" + index + "]=" + value;
    }
}
