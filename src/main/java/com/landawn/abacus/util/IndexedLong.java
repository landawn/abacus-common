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
 * An immutable pair of a primitive {@code long} value and its {@code long} index in a sequence.
 *
 * <p>Both {@link #of(long, int)} and {@link #of(long, long)} take the value first
 * and require a non-negative index. Use {@link #longIndex()} to read the full index.
 * {@link #index()} throws {@link ArithmeticException} if the index does not fit in an {@code int}.</p>
 *
 * <p>This specialization of {@link Indexed} stores and returns the value without boxing
 * it in a {@link Long} object.</p>
 *
 * <p>Two pairs are equal when they have the same concrete class, index, and value.</p>
 *
 * <pre>{@code
 * IndexedLong item = IndexedLong.of(42L, 5);
 * long value = item.value();  // 42
 * int index = item.index();  // 5
 * item.toString();  // "[5]=42"
 * }</pre>
 *
 * @see Indexed
 * @see IndexedBoolean
 * @see IndexedByte
 * @see IndexedChar
 * @see IndexedShort
 * @see IndexedInt
 * @see IndexedFloat
 * @see IndexedDouble
 */
@com.landawn.abacus.annotation.Immutable
public final class IndexedLong extends AbstractIndexed {

    /** The {@code long} value associated with the index. */
    private final long value;

    /**
     * Stores the index and value without checking the sign of the index.
     * The public factories {@link #of(long, int)} and {@link #of(long, long)} validate the index.
     *
     * @param index the index to store
     * @param value the value to associate with the index
     */
    IndexedLong(final long index, final long value) {
        super(index);
        this.value = value;
    }

    /**
     * Pairs the supplied value with a non-negative {@code int} index.
     * Use {@link #of(long, long)} for indices greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedLong item = IndexedLong.of(42L, 0);
     * int position = item.index();  // 0
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Integer#MAX_VALUE}
     * @return a new {@code IndexedLong} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(long, long)
     */
    public static IndexedLong of(final long value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedLong(index, value);
    }

    /**
     * Pairs the supplied value with a non-negative {@code long} index.
     * Use {@link #longIndex()} to read an index greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedLong item = IndexedLong.of(42L, 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * item.index();  // throws ArithmeticException
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Long#MAX_VALUE}
     * @return a new {@code IndexedLong} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(long, int)
     */
    public static IndexedLong of(final long value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedLong(index, value);
    }

    /**
     * Returns the {@code long} value associated with this index.
     *
     * <pre>{@code
     * IndexedLong item = IndexedLong.of(42L, 5);
     * long value = item.value();  // 42
     * }</pre>
     *
     * @return the stored value
     * @see #index()
     * @see #longIndex()
     */
    public long value() {
        return value;
    }

    /**
     * Returns a hash code computed from the value and the full {@code long} index.
     * Both the value and the index contribute their high and low 32 bits when
     * they fall outside the {@code int} range.
     *
     * <pre>{@code
     * IndexedLong item = IndexedLong.of(42L, 5);
     * boolean sameHash = item.hashCode() == IndexedLong.of(42L, 5L).hashCode();  // true
     * }</pre>
     *
     * @return the hash code of this pair
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return 31 * hashLong(value) + hashLong(index);
    }

    /**
     * Returns {@code true} if {@code obj} is an {@code IndexedLong} with the same
     * index and an equal value.
     *
     * <pre>{@code
     * IndexedLong item = IndexedLong.of(42L, 5);
     * item.equals(IndexedLong.of(42L, 5L));  // true
     * item.equals(IndexedLong.of(42L, 6));  // false
     * item.equals(IndexedLong.of(43L, 5));  // false
     * }</pre>
     *
     * @param obj the object to compare with this pair
     * @return {@code true} if the pairs are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof IndexedLong other && other.index == index && other.value == value);
    }

    /**
     * Returns this pair in the format {@code [index]=value}.
     *
     * <pre>{@code
     * IndexedLong item = IndexedLong.of(42L, 5);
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
