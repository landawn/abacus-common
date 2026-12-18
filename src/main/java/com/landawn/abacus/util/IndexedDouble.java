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
 * An immutable pair of a primitive {@code double} value and its {@code long} index in a sequence.
 *
 * <p>Both {@link #of(double, int)} and {@link #of(double, long)} take the value first
 * and require a non-negative index. Use {@link #longIndex()} to read the full index.
 * {@link #index()} throws {@link ArithmeticException} if the index does not fit in an {@code int}.</p>
 *
 * <p>This specialization of {@link Indexed} stores and returns the value without boxing
 * it in a {@link Double} object.</p>
 *
 * <p>Two pairs are equal when they have the same concrete class, index, and value.
 * All NaNs compare equal, and positive and negative zero are distinct.</p>
 *
 * <pre>{@code
 * IndexedDouble item = IndexedDouble.of(3.5, 5);
 * double value = item.value();  // 3.5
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
 * @see IndexedFloat
 */
@com.landawn.abacus.annotation.Immutable
public final class IndexedDouble extends AbstractIndexed {

    /** The {@code double} value associated with the index. */
    private final double value;

    /**
     * Stores the index and value without checking the sign of the index.
     * The public factories {@link #of(double, int)} and {@link #of(double, long)} validate the index.
     *
     * @param index the index to store
     * @param value the value to associate with the index
     */
    IndexedDouble(final long index, final double value) {
        super(index);
        this.value = value;
    }

    /**
     * Pairs the supplied value with a non-negative {@code int} index.
     * Use {@link #of(double, long)} for indices greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedDouble item = IndexedDouble.of(3.5, 0);
     * int position = item.index();  // 0
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Integer#MAX_VALUE}
     * @return a new {@code IndexedDouble} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(double, long)
     */
    public static IndexedDouble of(final double value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedDouble(index, value);
    }

    /**
     * Pairs the supplied value with a non-negative {@code long} index.
     * Use {@link #longIndex()} to read an index greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedDouble item = IndexedDouble.of(3.5, 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * item.index();  // throws ArithmeticException
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Long#MAX_VALUE}
     * @return a new {@code IndexedDouble} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(double, int)
     */
    public static IndexedDouble of(final double value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedDouble(index, value);
    }

    /**
     * Returns the {@code double} value associated with this index.
     *
     * <pre>{@code
     * IndexedDouble item = IndexedDouble.of(3.5, 5);
     * double value = item.value();  // 3.5
     * }</pre>
     *
     * @return the stored value
     * @see #index()
     * @see #longIndex()
     */
    public double value() {
        return value;
    }

    /**
     * Returns a hash code computed from the value and the full {@code long} index.
     * {@link Double#hashCode(double)} gives all NaNs the same hash code and
     * distinguishes positive and negative zero.
     *
     * <pre>{@code
     * IndexedDouble item = IndexedDouble.of(3.5, 5);
     * boolean sameHash = item.hashCode() == IndexedDouble.of(3.5, 5L).hashCode();  // true
     * }</pre>
     *
     * @return the hash code of this pair
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return 31 * Double.hashCode(value) + hashLong(index);
    }

    /**
     * Returns {@code true} if {@code obj} is an {@code IndexedDouble} with the same
     * index and an equal value.
     *
     * <p>{@link N#equals(double, double)} compares values using {@link Double#compare(double, double)}.
     * All NaNs compare equal, and positive and negative zero are distinct.</p>
     *
     * <pre>{@code
     * IndexedDouble item = IndexedDouble.of(3.5, 5);
     * item.equals(IndexedDouble.of(3.5, 5L));  // true
     * item.equals(IndexedDouble.of(3.5, 6));  // false
     * item.equals(IndexedDouble.of(4.5, 5));  // false
     * IndexedDouble.of(Double.NaN, 5).equals(IndexedDouble.of(Double.NaN, 5));  // true
     * IndexedDouble.of(0.0d, 5).equals(IndexedDouble.of(-0.0d, 5));  // false
     * }</pre>
     *
     * @param obj the object to compare with this pair
     * @return {@code true} if the pairs are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof IndexedDouble other && other.index == index && N.equals(other.value, value));
    }

    /**
     * Returns this pair in the format {@code [index]=value}.
     *
     * <pre>{@code
     * IndexedDouble item = IndexedDouble.of(3.5, 5);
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
