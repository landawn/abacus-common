/*
 * Copyright (C) 2015 HaiYang Li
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

package com.landawn.abacus.type;

import java.util.Set;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.util.SetMultimap;

/**
 * Type handler for {@link SetMultimap}, a multimap implementation that maps each key to a
 * {@link java.util.Set} of values (i.e., duplicate values for the same key are not stored).
 * This class handles serialization and deserialization of {@code SetMultimap} instances,
 * converting them to and from a JSON object where each key maps to a JSON array of unique values.
 *
 * @param <K> the key type
 * @param <E> the element type in the value sets
 */
@SuppressWarnings("java:S2160")
public class SetMultimapType<K, E> extends MultimapType<K, E, Set<E>, SetMultimap<K, E>> {

    /**
     * Package-private constructor for SetMultimapType.
     * Creates a type handler for SetMultimap instances with the specified key and value types.
     * This constructor is called by the TypeFactory to create SetMultimap&lt;K, E&gt; type instances.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Obtained via TypeFactory
     * Type<SetMultimap<String, Integer>> type = TypeFactory.getType("SetMultimap<String, Integer>");
     * SetMultimap<String, Integer> multimap = N.newLinkedSetMultimap();
     * multimap.put("key", 1);
     * multimap.put("key", 2);
     * String json = type.stringOf(multimap);  // {"key": [1, 2]}
     * }</pre>
     *
     * @param typeClass the Class object for SetMultimap
     * @param keyTypeName the name of the key type
     * @param valueElementTypeName the name of the value element type
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    SetMultimapType(final Class<?> typeClass, final String keyTypeName, final String valueElementTypeName) throws IllegalArgumentException {
        super(typeClass, keyTypeName, valueElementTypeName, null);
    }

    SetMultimapType(final Class<?> typeClass, final Type<?> key, final Type<?> element, final boolean resolved) {
        super(typeClass, key, element, null, resolved);
    }

    /**
     * Converts a SetMultimap to its JSON string representation.
     * The multimap is exposed through a lightweight read-only {@code Map<K, Collection<E>>} view where each key
     * maps to its associated values, then serialized to JSON.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<SetMultimap<String, Integer>> type = TypeFactory.getType("SetMultimap<String, Integer>");
     * SetMultimap<String, Integer> multimap = N.newLinkedSetMultimap();
     * multimap.put("tags", 1);
     * multimap.put("tags", 2);
     * multimap.put("tags", 1);   // Duplicate, will be ignored in Set
     * multimap.put("ids", 100);
     *
     * String json = type.stringOf(multimap);
     * // Returns: {"tags": [1, 2], "ids": [100]} (note: only unique values)
     *
     * json = type.stringOf(null);
     * // Returns: null
     * }</pre>
     *
     * @param x the SetMultimap to convert to string
     * @return the JSON string representation of the multimap, or {@code null} if the input is null
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final SetMultimap<K, E> x) throws RuntimeException {
        return super.stringOf(x);
    }

    /**
     * Parses a JSON string representation and returns the corresponding SetMultimap.
     * The string should represent a map where each key maps to a collection of values.
     * The resulting SetMultimap is backed by a {@code LinkedHashMap}, so keys keep the order of the JSON
     * document; each key's values are stored in a {@code LinkedHashSet} (unique, in the order of their JSON array).
     * A key whose value is {@code null} or an empty array is dropped (a multimap never holds a key without values);
     * a duplicate key keeps the position of its first occurrence and the values of its last one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<SetMultimap<String, Integer>> type = TypeFactory.getType("SetMultimap<String, Integer>");
     *
     * SetMultimap<String, Integer> multimap = type.valueOf("{\"tags\":[1,2,1],\"ids\":[100]}");
     * // Returns: SetMultimap with "tags" -> [1, 2] (duplicates removed) and "ids" -> [100]
     * // multimap.get("tags") returns a Set containing [1, 2]
     *
     * multimap = type.valueOf(null);
     * // Returns: null
     *
     * multimap = type.valueOf("{}");
     * // Returns: empty SetMultimap
     * }</pre>
     *
     * @param str the JSON string to parse
     * @return the parsed SetMultimap, or {@code null} if the input string is {@code null}, empty, or blank
     * @throws ParsingException if the JSON string is malformed
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(SetMultimap)
     */
    @MayReturnNull
    @Override
    public SetMultimap<K, E> valueOf(final String str) throws ParsingException, RuntimeException {
        return super.valueOf(str);
    }
}
