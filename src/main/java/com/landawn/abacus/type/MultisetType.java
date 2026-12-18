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

import java.io.IOException;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Iterators;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link Multiset} objects with a generic element type.
 * A {@code Multiset} is a collection that allows duplicate elements and tracks each element's count.
 * This class handles serialization and deserialization of {@code Multiset} instances.
 *
 * @param <E> the element type
 * @see Multiset
 */
@SuppressWarnings("java:S2160")
public class MultisetType<E> extends AbstractType<Multiset<E>> {

    private final String declaringName;

    private static final Class<?> typeClass = Multiset.class;

    private final List<Type<?>> parameterTypes;

    private final Type<E> elementType;

    private final JsonDeserConfig jdc;
    private final Type<?> mapViewType;

    /**
     * Package-private constructor for {@code MultisetType}.
     * This constructor is called by the {@code TypeFactory} to create
     * {@code Multiset<E>} type instances.
     *
     * @param parameterTypeName the name of the element type parameter
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    MultisetType(final String parameterTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(parameterTypeName));
    }

    MultisetType(final Type<E> elementType) {
        super(CollectionType.resolvedName(typeClass, elementType, false));

        declaringName = CollectionType.resolvedName(typeClass, elementType, true);
        this.elementType = elementType;
        parameterTypes = List.of(elementType);

        jdc = JsonDeserConfig.create().setMapKeyType(elementType).setMapValueType(Integer.class);
        mapViewType = MultimapType.mapViewType(jdc);
    }

    /**
     * Returns the declaring name of this {@link Multiset} type.
     * The declaring name uses the simple (non-fully-qualified) class names for the
     * multiset class and its element type parameter.
     *
     * @return the declaring name, e.g. {@code "Multiset<String>"}
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the {@link Class} object representing the {@link Multiset} type.
     *
     * @return {@code Multiset.class}
     */
    @Override
    public Class<Multiset<E>> javaType() {
        return (Class<Multiset<E>>) typeClass;
    }

    /**
     * Returns the type handler for the elements contained in this {@link Multiset}.
     *
     * @return the {@code Type} instance representing the element type
     */
    @Override
    public Type<E> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types for this generic {@link Multiset} type.
     * The list always contains a single element: the element type.
     *
     * @return an immutable single-element list containing the element type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this is a parameterized type.
     * Always returns {@code true} because {@link Multiset} is parameterized with an element type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether instances of this type support serialization.
     * {@link Multiset} objects are serialized to and deserialized from JSON through this type handler.
     *
     * <p>By default, a multiset in a bean, map or collection is a quoted JSON string containing
     * {@link #stringOf(Multiset)} (e.g. {@code {"ms": "{\"a\": 2}"}}). XML embeds that text as escaped character content.
     * The JSON and XML parsers read those forms back. At the root of a JSON document or in a
     * {@link com.landawn.abacus.annotation.JsonXmlField#isJsonRawValue() raw JSON property},
     * the multiset is written as a JSON object.</p>
     *
     * @return {@code true}
     */
    @Override
    public boolean isSerializable() {
        return true;
    }

    /**
     * Converts a {@link Multiset} object to its JSON string representation.
     * Each distinct element maps to its occurrence count. Entries are written in the multiset's
     * iteration order without copying them into a second map. The multiset must remain unchanged
     * during serialization. Explicit element handlers such as {@code BooleanChar} apply to
     * the keys. As in {@link MapType}, a null key is written as {@code "null"} and elements
     * with identical key text cannot be distinguished when read back.
     *
     * @param x the {@code Multiset} object to convert, may be {@code null}
     * @return the JSON string representation of the {@code Multiset} as an element-to-count map
     *         (e.g., {@code {"apple": 3, "orange": 2}}), or {@code null} if the input is {@code null}
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Multiset<E> x) throws RuntimeException {
        return textForWriter(x, null, null);
    }

    @Override
    String textForWriter(final Multiset<E> x, final CharacterWriter writer, final JsonXmlSerConfig<?> config) {
        if (x == null) {
            return null;
        } else if (x.isEmpty()) {
            return "{}";
        }

        return MultimapType.serializeMapView(x, countView(x), mapViewType, writer, config);
    }

    @Override
    void writeRawJson(final BufferedJsonWriter writer, final Multiset<E> x, final JsonSerConfig config) throws IOException {
        MultimapType.writeRawMap(writer, x, x.isEmpty() ? null : countView(x), mapViewType, config);
    }

    private static <E> Map<E, Integer> countView(final Multiset<E> x) {
        return new CountMap<>(x.entrySet(), entry -> new AbstractMap.SimpleImmutableEntry<>(entry.element(), entry.count()));
    }

    // Copying into a hash map can recurse in hashCode() before a self-referential element
    // reaches the parser. A live view lets the same identity guard as Multimap handle cycles.
    static final class CountMap<E> extends AbstractMap<E, Integer> {
        private final Set<Map.Entry<E, Integer>> counts;

        <T> CountMap(final Set<T> entries, final Function<T, Map.Entry<E, Integer>> toEntry) {
            counts = new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<E, Integer>> iterator() {
                    return Iterators.map(entries.iterator(), toEntry);
                }

                @Override
                public int size() {
                    return entries.size();
                }
            };
        }

        @Override
        public Set<Map.Entry<E, Integer>> entrySet() {
            return counts;
        }
    }

    /**
     * Parses a JSON string to create a {@link Multiset} object.
     * The JSON must be an object where each key is an element and its value is the occurrence count,
     * e.g. {@code {"apple":3,"orange":2,"banana":1}}.
     * The returned multiset is hash-based: its iteration order is unspecified.
     *
     * <p>An element whose count is {@code null} or {@code 0} (e.g. {@code {"a": null}} or {@code {"a": 0}}) is not
     * added, so it is absent from the result.</p>
     *
     * @param str the JSON string to parse; may be {@code null} or blank
     * @return the parsed {@code Multiset} object, or {@code null} if the input is {@code null} or blank
     * @throws ParsingException if {@code str} is not a well-formed JSON object text
     * @throws IllegalArgumentException if a count is negative
     * @throws NumberFormatException if a count cannot be converted to an integer; unquoted fractional numbers
     *         follow the JSON parser's truncation rules, while quoted fractions are rejected
     * @throws ArithmeticException if a count does not fit in an {@code int}
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Multiset)
     */
    @MayReturnNull
    @Override
    public Multiset<E> valueOf(final String str)
            throws ParsingException, IllegalArgumentException, NumberFormatException, ArithmeticException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if ("{}".equals(str)) {
            return N.newMultiset();
        }

        final Map<E, Integer> map = Utils.Json.PARSER.deserialize(str, jdc, Map.class);

        if (map == null) {
            return null; // NOSONAR
        }

        final Multiset<E> multiset = N.newMultiset(map.size());

        for (final Map.Entry<E, Integer> entry : map.entrySet()) {
            // A null count ({"a": null}) adds nothing, like a 0 count (an unboxing NPE before).
            if (entry.getValue() != null) {
                multiset.add(entry.getKey(), entry.getValue());
            }
        }

        return multiset;
    }

    /**
     * Generates the type name for a Multiset with the specified element type.
     * This is an internal method used by the type system.
     *
     * @param typeClass the Multiset class
     * @param parameterTypeName the name of the element type
     * @param isDeclaringName {@code true} to use declaring (simple) names; {@code false} for canonical names
     * @return the formatted type name string
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    @SuppressWarnings("hiding")
    protected static String getTypeName(final Class<?> typeClass, final String parameterTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        return CollectionType.resolvedName(typeClass, TypeFactory.getType(parameterTypeName), isDeclaringName);
    }
}
