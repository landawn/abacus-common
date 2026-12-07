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

import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link com.landawn.abacus.util.ListMultimap} serialization and deserialization.
 * This type handles conversion between {@code ListMultimap} instances and their JSON string
 * representations, treating the multimap as a {@code Map<K, List<E>>} structure.
 *
 * @param <K> the key type of the multimap
 * @param <E> the element type stored in the lists of the multimap
 */
@SuppressWarnings("java:S2160")
public class ListMultimapType<K, E> extends MultimapType<K, E, List<E>, ListMultimap<K, E>> {

    /**
     * Package-private constructor for ListMultimapType.
     * Creates a type handler for ListMultimap instances with the specified key and value types.
     * This constructor is called by the TypeFactory to create ListMultimap&lt;K, E&gt; type instances.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Obtained via TypeFactory
     * Type<ListMultimap<String, Integer>> type = TypeFactory.getType("ListMultimap<String, Integer>");
     * ListMultimap<String, Integer> multimap = N.newLinkedListMultimap();
     * multimap.put("key", 1);
     * multimap.put("key", 2);
     * String json = type.stringOf(multimap);  // {"key": [1, 2]}
     * }</pre>
     *
     * @param typeClass the Class object for ListMultimap
     * @param keyTypeName the name of the key type
     * @param valueElementTypeName the name of the value element type
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    ListMultimapType(final Class<?> typeClass, final String keyTypeName, final String valueElementTypeName) throws IllegalArgumentException {
        super(typeClass, keyTypeName, valueElementTypeName, null);
    }

    /**
     * Converts a ListMultimap to its JSON string representation.
     *
     * The multimap is exposed through a lightweight read-only {@code Map<K, List<E>>} view,
     * then serialized to JSON using the default JSON parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ListMultimap<String, Integer>> type = TypeFactory.getType("ListMultimap<String, Integer>");
     * ListMultimap<String, Integer> multimap = N.newLinkedListMultimap();
     * multimap.put("scores", 85);
     * multimap.put("scores", 90);
     * multimap.put("scores", 78);
     * multimap.put("grades", 95);
     *
     * String json = type.stringOf(multimap);
     * // Returns: {"scores": [85, 90, 78], "grades": [95]}
     *
     * json = type.stringOf(null);
     * // Returns: null
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the ListMultimap to convert to JSON string
     * @return the JSON string representation of the multimap, or {@code null} if the input is null
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final ListMultimap<K, E> x) throws RuntimeException {
        if (x == null) {
            return null;
        } else if (x.isEmpty()) {
            return "{}";
        }

        return Utils.jsonParser.serialize(asReadOnlyMapView(x), Utils.jsc);
    }

    /**
     * Parses a JSON string into a ListMultimap instance.
     *
     * This method deserializes the JSON string as an insertion-ordered Map&lt;K, Collection&lt;E&gt;&gt;,
     * then populates a new LinkedListMultimap with the entries.
     * The resulting multimap preserves the document order for both keys and values.
     * A key whose value is {@code null} or an empty array is dropped (a multimap never holds a key without values);
     * a duplicate key keeps the position of its first occurrence and the values of its last one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ListMultimap<String, Integer>> type = TypeFactory.getType("ListMultimap<String, Integer>");
     *
     * ListMultimap<String, Integer> multimap = type.valueOf("{\"scores\":[85,90,78],\"grades\":[95]}");
     * // Returns: ListMultimap with "scores" -> [85, 90, 78] and "grades" -> [95]
     * // multimap.get("scores") returns [85, 90, 78]
     *
     * multimap = type.valueOf(null);
     * // Returns: null
     *
     * multimap = type.valueOf("{}");
     * // Returns: empty ListMultimap
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the JSON string to parse
     * @return a ListMultimap instance populated with the parsed data, or {@code null} if the string is {@code null}, empty, or blank
     * @throws ParsingException if the JSON string is malformed
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(ListMultimap)
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    @Override
    public ListMultimap<K, E> valueOf(final String str) throws ParsingException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if ("{}".equals(str)) {
            return N.newLinkedListMultimap();
        }

        final Map<K, Collection<E>> map = Utils.jsonParser.deserialize(str, jdc, Map.class);

        if (map == null) {
            return null;
        }

        final ListMultimap<K, E> multiMap = N.newLinkedListMultimap(map.size());

        for (final Map.Entry<K, Collection<E>> entry : map.entrySet()) {
            multiMap.putValues(entry.getKey(), entry.getValue());
        }

        return multiMap;
    }

}
