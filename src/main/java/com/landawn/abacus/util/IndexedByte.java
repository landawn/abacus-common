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
 * An immutable pair of a primitive {@code byte} value and its {@code long} index in a sequence.
 *
 * <p>Both {@link #of(byte, int)} and {@link #of(byte, long)} take the value first
 * and require a non-negative index. Use {@link #longIndex()} to read the full index.
 * {@link #index()} throws {@link ArithmeticException} if the index does not fit in an {@code int}.</p>
 *
 * <p>This specialization of {@link Indexed} stores and returns the value without boxing
 * it in a {@link Byte} object.</p>
 *
 * <p>Two pairs are equal when they have the same concrete class, index, and value.</p>
 *
 * <pre>{@code
 * IndexedByte item = IndexedByte.of((byte) 42, 5);
 * byte value = item.value();  // 42
 * int index = item.index();  // 5
 * item.toString();  // "[5]=42"
 * }</pre>
 *
 * @see Indexed
 * @see IndexedBoolean
 * @see IndexedChar
 * @see IndexedShort
 * @see IndexedInt
 * @see IndexedLong
 * @see IndexedFloat
 * @see IndexedDouble
 */
@com.landawn.abacus.annotation.Immutable
public final class IndexedByte extends AbstractIndexed {

    /** The {@code byte} value associated with the index. */
    private final byte value;

    /**
     * Stores the index and value without checking the sign of the index.
     * The public factories {@link #of(byte, int)} and {@link #of(byte, long)} validate the index.
     *
     * @param index the index to store
     * @param value the value to associate with the index
     */
    IndexedByte(final long index, final byte value) {
        super(index);
        this.value = value;
    }

    /**
     * Pairs the supplied value with a non-negative {@code int} index.
     * Use {@link #of(byte, long)} for indices greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedByte item = IndexedByte.of((byte) 42, 0);
     * int position = item.index();  // 0
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Integer#MAX_VALUE}
     * @return a new {@code IndexedByte} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(byte, long)
     */
    public static IndexedByte of(final byte value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedByte(index, value);
    }

    /**
     * Pairs the supplied value with a non-negative {@code long} index.
     * Use {@link #longIndex()} to read an index greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * IndexedByte item = IndexedByte.of((byte) 42, 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * item.index();  // throws ArithmeticException
     * }</pre>
     *
     * @param value the value to associate with the index
     * @param index the position, from zero through {@link Long#MAX_VALUE}
     * @return a new {@code IndexedByte} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(byte, int)
     */
    public static IndexedByte of(final byte value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedByte(index, value);
    }

    /**
     * Returns the {@code byte} value associated with this index.
     *
     * <pre>{@code
     * IndexedByte item = IndexedByte.of((byte) 42, 5);
     * byte value = item.value();  // 42
     * }</pre>
     *
     * @return the stored value
     * @see #index()
     * @see #longIndex()
     */
    public byte value() {
        return value;
    }

    /**
     * Returns a hash code computed from the value and the full {@code long} index.
     *
     * <pre>{@code
     * IndexedByte item = IndexedByte.of((byte) 42, 5);
     * boolean sameHash = item.hashCode() == IndexedByte.of((byte) 42, 5L).hashCode();  // true
     * }</pre>
     *
     * @return the hash code of this pair
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return 31 * Byte.hashCode(value) + hashLong(index);
    }

    /**
     * Returns {@code true} if {@code obj} is an {@code IndexedByte} with the same
     * index and an equal value.
     *
     * <pre>{@code
     * IndexedByte item = IndexedByte.of((byte) 42, 5);
     * item.equals(IndexedByte.of((byte) 42, 5L));  // true
     * item.equals(IndexedByte.of((byte) 42, 6));  // false
     * item.equals(IndexedByte.of((byte) 43, 5));  // false
     * }</pre>
     *
     * @param obj the object to compare with this pair
     * @return {@code true} if the pairs are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof IndexedByte other && other.index == index && other.value == value);
    }

    /**
     * Returns this pair in the format {@code [index]=value}.
     *
     * <pre>{@code
     * IndexedByte item = IndexedByte.of((byte) 42, 5);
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
