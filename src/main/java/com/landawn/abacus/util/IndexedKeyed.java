/*
 * Copyright (C) 2024 HaiYang Li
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
 * An immutable holder of {@code index}, {@code key}, and {@code val}.
 *
 * <p>This type extends {@link Keyed} and adds positional information. Equality and hash code are
 * based on {@code index} and {@code key} only; {@code val} is intentionally ignored.</p>
 *
 * <p><b>&#9888;&#65039; Array keys compare by identity</b>, exactly as in {@link Keyed}; wrap an array
 * key in {@link Wrapper#of(Object)} first if you need content-based equality.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * IndexedKeyed<String, Integer> indexed = IndexedKeyed.of("user123", 42, 0);
 * System.out.println(indexed.index());  // prints 0
 * System.out.println(indexed.key());    // prints user123
 * System.out.println(indexed.val());    // prints 42
 *
 * // val is excluded from equality: these two are equal
 * IndexedKeyed.of("user123", 42, 0).equals(IndexedKeyed.of("user123", 99, 0)); // true
 * }</pre>
 *
 * @param <K> the type of the key component
 * @param <T> the type of the value component
 * @see Keyed
 * @see Wrapper
 * @see Indexed
 */
@com.landawn.abacus.annotation.Immutable
public final class IndexedKeyed<K, T> extends Keyed<K, T> {

    /** The index position associated with this object. */
    private final int index;

    /**
     * Constructs a new {@code IndexedKeyed} with the specified key, value, and index.
     * This constructor has package-private visibility; use {@link #of(Object, Object, int)} to create instances.
     *
     * @param key the key component (can be {@code null})
     * @param value the value component (can be {@code null})
     * @param index the index component
     */
    IndexedKeyed(final K key, final T value, final int index) {
        super(key, value);
        this.index = index;
    }

    /**
     * Creates an {@code IndexedKeyed} with the specified key, value, and index.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IndexedKeyed<String, Integer> ik = IndexedKeyed.of("user123", 42, 5);
     * ik.key();    // returns "user123"
     * ik.val();    // returns 42
     * ik.index();  // returns 5
     * }</pre>
     *
     * @param <K> the type of the key component
     * @param <T> the type of the value component
     * @param key the key component (can be {@code null})
     * @param value the value component (can be {@code null})
     * @param index the index component; must not be negative
     * @return a new immutable {@code IndexedKeyed} containing the specified key, value, and index
     * @throws IllegalArgumentException if {@code index} is negative
     */
    public static <K, T> IndexedKeyed<K, T> of(final K key, final T value, final int index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        return new IndexedKeyed<>(key, value, index);
    }

    /**
     * Returns the index component of this {@code IndexedKeyed}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IndexedKeyed<String, Integer> ik = IndexedKeyed.of("k", 1, 7);
     * int idx = ik.index();   // returns 7
     * }</pre>
     *
     * @return the index value
     */
    public int index() {
        return index;
    }

    /**
     * Returns a hash code based on {@code index} and {@code key}.
     *
     * <p>The {@code val} component is not included in the hash code computation,
     * consistent with the equality contract of this class.</p>
     *
     * @return hash code for this object
     */
    @Override
    public int hashCode() {
        return index * 31 + N.hashCode(key);
    }

    /**
     * Returns {@code true} if {@code obj} is an {@code IndexedKeyed} with the same {@code index} and {@code key}.
     *
     * <p>The {@code val} component is intentionally excluded from equality comparison. A plain {@link Keyed}
     * instance that is not an {@code IndexedKeyed} is never equal to an {@code IndexedKeyed}.</p>
     *
     * @param obj the object to compare with
     * @return {@code true} if equal by index and key; {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        if (obj == this) {
            return true;
        }

        if (obj instanceof IndexedKeyed<?, ?> another) {
            return another.index == index && N.equals(another.key, key);
        }

        return false;
    }

    /**
     * Returns a string representation in the form {@code "{index=<index>, key=<key>, val=<val>}"}.
     *
     * <p>Both {@code key} and {@code val} are formatted via {@link N#toString(Object) N.toString} (for example,
     * {@code {index=0, key=user123, val=John}}).</p>
     *
     * @return a string representation of this object
     */
    @Override
    public String toString() {
        return "{index=" + index + ", key=" + N.toString(key) + ", val=" + N.toString(val) + "}";
    }
}
