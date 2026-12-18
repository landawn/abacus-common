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
 * Base class for immutable pairs of a value and a {@code long} index.
 * This class stores the index. Each subclass stores the associated value.
 *
 * <p>The public {@code of} factories accept non-negative indices. The constructor
 * stores the supplied index without checking its sign. Use {@link #index()} for
 * an exact {@code int} conversion or {@link #longIndex()} for the full index.</p>
 *
 * @see Indexed
 * @see IndexedBoolean
 * @see IndexedByte
 * @see IndexedChar
 * @see IndexedShort
 * @see IndexedInt
 * @see IndexedLong
 * @see IndexedFloat
 * @see IndexedDouble
 */
@com.landawn.abacus.annotation.Immutable
abstract class AbstractIndexed implements Immutable {

    /** The index associated with the value. */
    protected final long index;

    /**
     * Stores the supplied index without checking its sign.
     *
     * @param index the index to store
     */
    protected AbstractIndexed(final long index) {
        this.index = index;
    }

    /**
     * Computes the hash contribution of a {@code long} index or value.
     * Values in the {@code int} range retain their original hash. For larger or smaller
     * values, both halves of the {@code long} contribute to the hash.
     *
     * @param value the index or value to hash
     * @return the value itself if it fits in an {@code int}, otherwise a hash of both 32-bit halves
     */
    protected static int hashLong(final long value) {
        final int lowBits = (int) value;

        return value == lowBits ? lowBits : lowBits + 31 * (int) (value >>> 32);
    }

    /**
     * Returns the index as an {@code int} using {@link Math#toIntExact(long)}.
     * Use {@link #longIndex()} when the index may fall outside the {@code int} range.
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 5);
     * int position = item.index();  // 5
     * }</pre>
     *
     * @return the exact index as an {@code int}
     * @throws ArithmeticException if the index is less than {@link Integer#MIN_VALUE}
     *         or greater than {@link Integer#MAX_VALUE}
     * @see #longIndex()
     */
    public int index() throws ArithmeticException {
        return Math.toIntExact(index);
    }

    /**
     * Returns the full index as a {@code long}, even when it exceeds the {@code int} range.
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * }</pre>
     *
     * @return the stored index
     * @see #index()
     */
    public long longIndex() {
        return index;
    }
}
