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
 * An immutable pair of a value and its {@code long} index in a sequence.
 *
 * <p>Both {@link #of(Object, int)} and {@link #of(Object, long)} take the value first
 * and require a non-negative index. Use {@link #longIndex()} to read the full index.
 * {@link #index()} throws {@link ArithmeticException} if the index does not fit in an {@code int}.</p>
 *
 * <p>The value may be {@code null}. The pair holds the original reference, so changes to
 * a mutable value are visible through {@link #value()}. If those changes affect equality
 * or hashing, avoid making them while the pair is a map key or a set element.</p>
 *
 * <p>Two pairs are equal when they have the same concrete class, index, and value.
 * Arrays compare by identity. {@link #toString()} displays their contents.</p>
 *
 * <pre>{@code
 * Indexed<String> item = Indexed.of("apple", 5);
 * String value = item.value();  // "apple"
 * int index = item.index();  // 5
 * item.toString();  // "[5]=apple"
 * }</pre>
 *
 * <p>Pairing each value with its position before filtering or sorting preserves
 * the original index of every retained element.</p>
 *
 * <pre>{@code
 * List<String> words = List.of("pear", "a", "apple");
 * List<Indexed<String>> selected = java.util.stream.IntStream.range(0, words.size())
 *         .mapToObj(i -> Indexed.of(words.get(i), i))
 *         .filter(word -> word.value().length() > 1)
 *         .sorted(Comparator.comparing(Indexed::value))
 *         .toList();
 * selected.get(0).value();  // "apple"
 * selected.get(0).index();  // 2
 * }</pre>
 *
 * <p>Use a primitive specialization such as {@link IndexedInt} to avoid boxing.</p>
 *
 * @param <T> the type of the indexed value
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
public final class Indexed<T> extends AbstractIndexed {

    /** The value reference associated with the index, which may be {@code null}. */
    private final T value;

    /**
     * Stores the index and value without checking the sign of the index.
     * The public factories {@link #of(Object, int)} and {@link #of(Object, long)} validate the index.
     *
     * @param index the index to store
     * @param value the value to associate with the index, which may be {@code null}
     */
    Indexed(final long index, final T value) {
        super(index);
        this.value = value;
    }

    /**
     * Pairs the supplied value with a non-negative {@code int} index.
     * Use {@link #of(Object, long)} for indices greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 0);
     * int position = item.index();  // 0
     * Indexed<String> missing = Indexed.of(null, 1);
     * }</pre>
     *
     * @param <T> the type of the indexed value
     * @param value the value to associate with the index, which may be {@code null}
     * @param index the position, from zero through {@link Integer#MAX_VALUE}
     * @return a new {@code Indexed<T>} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(Object, long)
     */
    public static <T> Indexed<T> of(final T value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new Indexed<>(index, value);
    }

    /**
     * Pairs the supplied value with a non-negative {@code long} index.
     * Use {@link #longIndex()} to read an index greater than {@link Integer#MAX_VALUE}.
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 5_000_000_000L);
     * long position = item.longIndex();  // 5_000_000_000L
     * item.index();  // throws ArithmeticException
     * }</pre>
     *
     * @param <T> the type of the indexed value
     * @param value the value to associate with the index, which may be {@code null}
     * @param index the position, from zero through {@link Long#MAX_VALUE}
     * @return a new {@code Indexed<T>} containing the supplied value and index
     * @throws IllegalArgumentException if {@code index} is negative
     * @see #of(Object, int)
     */
    public static <T> Indexed<T> of(final T value, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new Indexed<>(index, value);
    }

    /**
     * Returns the value associated with this index.
     * This method returns the original reference, so changes to a mutable value remain visible.
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 5);
     * String value = item.value();  // "apple"
     * Indexed<String> missing = Indexed.of(null, 0);
     * missing.value();  // null
     *
     * int[] data = {1, 2};
     * Indexed<int[]> pair = Indexed.of(data, 0);
     * data[0] = 3;
     * int first = pair.value()[0];  // 3
     * }</pre>
     *
     * @return the stored value, which may be {@code null}
     * @see #index()
     * @see #longIndex()
     */
    public T value() {
        return value;
    }

    /**
     * Returns a hash code computed from the value and the full {@code long} index.
     * {@link N#hashCode(Object)} returns the value's hash code or zero for {@code null}.
     * Arrays use their identity hash codes.
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 5);
     * boolean sameHash = item.hashCode() == Indexed.of("apple", 5L).hashCode();  // true
     * }</pre>
     *
     * @return the hash code of this pair
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return 31 * hashLong(index) + N.hashCode(value);
    }

    /**
     * Returns {@code true} if {@code obj} is an {@code Indexed<?>} with the same
     * index and an equal value.
     *
     * <p>Values are compared using {@link N#equals(Object, Object)}. Two {@code null} values
     * are equal. Two arrays compare equal only when they are the same array.</p>
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 5);
     * item.equals(Indexed.of("apple", 5L));  // true
     * item.equals(Indexed.of("apple", 6));  // false
     * item.equals(Indexed.of("pear", 5));  // false
     * Indexed.of(null, 5).equals(Indexed.of(null, 5));  // true
     * int[] data = {1, 2};
     * Indexed.of(data, 5).equals(Indexed.of(data.clone(), 5));  // false
     * }</pre>
     *
     * @param obj the object to compare with this pair
     * @return {@code true} if the pairs are equal, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof Indexed<?> other) {
            return index == other.index && N.equals(value, other.value);
        }

        return false;
    }

    /**
     * Returns this pair in the format {@code [index]=value}.
     * {@link N#toString(Object)} formats the value. It renders {@code null} as
     * {@code "null"} and displays arrays and collections by their contents.
     *
     * <pre>{@code
     * Indexed<String> item = Indexed.of("apple", 5);
     * String text = item.toString();  // "[5]=apple"
     * Indexed.of(null, 0).toString();  // "[0]=null"
     * Indexed.of(new int[] {1, 2}, 3).toString();  // "[3]=[1, 2]"
     * }</pre>
     *
     * @return the full index in brackets, followed by {@code =} and the value
     */
    @Override
    public String toString() {
        return "[" + index + "]=" + N.toString(value);
    }
}
