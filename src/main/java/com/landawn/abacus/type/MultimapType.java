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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.SetMultimap;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;

/**
 * Type handler for {@link Multimap} objects with generic key, element, and collection value types.
 * A {@code Multimap} is a map where each key can be associated with multiple values stored in a {@link Collection}.
 * This class handles serialization and deserialization of {@code Multimap} instances.
 *
 * @param <K> the key type
 * @param <E> the element type (individual values in the collection)
 * @param <V> the value collection type (e.g., List&lt;E&gt;, Set&lt;E&gt;, or Queue&lt;E&gt;)
 * @param <T> the specific Multimap implementation type
 */
@SuppressWarnings("java:S2160")
public class MultimapType<K, E, V extends Collection<E>, T extends Multimap<K, E, V>> extends AbstractType<T> {

    private final Class<?> typeClass;

    private final String declaringName;

    private final List<Type<?>> parameterTypes;

    /**
     * The JSON deserialization configuration for this multimap's key, value-collection, and element types.
     * This field is never {@code null}.
     */
    protected final JsonDeserConfig jdc;

    private final boolean useSet;

    private final boolean useList;

    private final Supplier<? extends Collection<E>> valueSupplier;
    private final Type<?> mapViewType;

    /**
     * Package-private constructor for {@code MultimapType}.
     * This constructor is called by the {@code TypeFactory} (and by {@link ListMultimapType}/
     * {@link SetMultimapType}) to create {@code Multimap} type instances.
     *
     * @param typeClass the concrete {@code Multimap} implementation class to handle
     * @param keyTypeName the name of the key type parameter
     * @param valueElementTypeName the name of the element type parameter; may be empty
     *        when the value collection type is specified instead
     * @param valueTypeName the name of the value collection type parameter; may be empty
     *        when the element type is specified instead
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, a supplied type name is {@code null}, blank, or
     *         structurally invalid, a supplied value collection type is not a mutable collection type, or if only the
     *         element type is given and {@code typeClass} is neither a {@link ListMultimap} nor a {@link SetMultimap}.
     */
    MultimapType(final Class<?> typeClass, final String keyTypeName, final String valueElementTypeName, final String valueTypeName)
            throws IllegalArgumentException {
        this(typeClass, TypeFactory.getType(keyTypeName), optionalType(valueElementTypeName), optionalType(valueTypeName), false);
    }

    private static Type<?> optionalType(final String name) {
        return Strings.isEmpty(name) ? null : TypeFactory.getType(name);
    }

    MultimapType(final Class<?> typeClass, final Type<?> key, final Type<?> element, final Type<?> values, final boolean resolved) {
        super(getTypeName(typeClass, key, element, values, false));

        if (element == null && values == null) {
            throw new IllegalArgumentException("Missing multimap value type");
        }
        parameterTypes = element == null ? List.of(key, values) : values == null ? List.of(key, element) : List.of(key, element, values);
        this.typeClass = typeClass;
        declaringName = getTypeName(typeClass, key, element, values, true);

        // The multimaps built by valueOf are linked, but they can only keep the order they are given:
        // the intermediate map (and, for a SetMultimap, the intermediate value set) must be linked too,
        // otherwise the JSON document order is scrambled before it is copied.
        jdc = JsonDeserConfig.create().setMapKeyType(parameterTypes.get(0)).setMapInstanceType(LinkedHashMap.class);

        if (element == null) {
            final Type<?> valColType = parameterTypes.get(1);

            if (!valColType.isCollection() || (valColType.isImmutable() && valColType.javaType() != ImmutableCollection.class)) {
                throw new IllegalArgumentException("The value type of Multimap must be a collection type: " + values.name());
            }

            jdc.setMapValueType(valColType);
            jdc.setElementType(valColType.elementType());
        } else if (values == null) {
            if (ListMultimap.class.isAssignableFrom(typeClass)) {
                jdc.setMapValueType(CollectionType.readType(List.class, element, resolved ? null : element.name()));
            } else if (SetMultimap.class.isAssignableFrom(typeClass)) {
                jdc.setMapValueType(CollectionType.readType(LinkedHashSet.class, element, resolved ? null : element.name()));
            } else {
                throw new IllegalArgumentException("Unsupported Multimap type: " + typeClass);
            }

            jdc.setElementType(parameterTypes.get(1));
        } else {
            final Type<?> valColType = parameterTypes.get(2);

            if (!valColType.isCollection() || (valColType.isImmutable() && valColType.javaType() != ImmutableCollection.class)) {
                throw new IllegalArgumentException("The value type of Multimap must be a collection type: " + values.name());
            }

            jdc.setMapValueType(valColType);
            jdc.setElementType(parameterTypes.get(1));
        }

        final Class<?> valueClass = jdc.getMapValueType().javaType();
        this.useSet = Set.class.isAssignableFrom(valueClass);
        this.useList = List.class.isAssignableFrom(valueClass);
        // The default LinkedHashSet/ArrayList values are kept whenever they are instances of the declared value collection.
        // Otherwise (TreeSet, SortedSet, LinkedList, a Queue, a custom class, ...) they would break a typed get() and the
        // ordering/queue behaviour of later puts, so the declared class's own factory creates the values of every key; a
        // declared class without a factory (ImmutableCollection, which the reader builds through a converter) keeps them.
        this.valueSupplier = valueClass.isAssignableFrom(useSet ? LinkedHashSet.class : ArrayList.class) ? null : getDeclaredValueSupplier(valueClass);
        mapViewType = mapViewType(jdc);
    }

    /**
     * Returns the declaring name of this {@code Multimap} type.
     * The declaring name uses simple (non-fully-qualified) class names for the multimap class
     * and its key, element, and value collection type parameters.
     *
     * @return the declaring name, e.g. {@code "ListMultimap<String, Integer>"}
     *         or {@code "Multimap<String, Integer, List<Integer>>"}
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the {@link Class} object representing the specific {@link Multimap} implementation type.
     *
     * @return the class of the concrete {@code Multimap} implementation (e.g., {@code ListMultimap.class})
     */
    @SuppressWarnings("rawtypes")
    @Override
    public Class<T> javaType() {
        return (Class) typeClass;
    }

    /**
     * Returns the parameter types for this generic {@code Multimap} type.
     * The returned list has either two or three elements depending on how the type was constructed:
     * <ul>
     *   <li>Two elements {@code [keyType, collectionType/elementType]} when only the key type and
     *       either the element type or the collection value type are specified.</li>
     *   <li>Three elements {@code [keyType, elementType, collectionType]} when all three are specified.</li>
     * </ul>
     *
     * @return an immutable list containing the parameter types
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this is a parameterized type.
     * Always returns {@code true} because {@link Multimap} is parameterized with key, element, and value types.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether instances of this type support serialization.
     * {@link Multimap} objects are serialized to and deserialized from JSON through this type handler.
     *
     * <p>By default, a multimap in a bean, map or collection is a quoted JSON string containing
     * {@link #stringOf(Multimap)} (e.g. {@code {"lm": "{\"a\": [1]}"}}). XML embeds that text as escaped character content.
     * The JSON and XML parsers read those forms back. At the root of a JSON document or in a
     * {@link com.landawn.abacus.annotation.JsonXmlField#isJsonRawValue() raw JSON property},
     * the multimap is written as a JSON object.</p>
     *
     * @return {@code true}
     */
    @Override
    public boolean isSerializable() {
        return true;
    }

    /**
     * Converts a {@link Multimap} object to its JSON string representation.
     * The {@code Multimap} is exposed through a lightweight read-only {@link java.util.Map} view
     * where each key maps to its collection of values,
     * and that map view is serialized as JSON. Explicit key and element handlers such as
     * {@code BooleanChar} and {@code Base64Encoded} also apply to this view. Resolved
     * declarations preserve the classes of nested keys and elements across class loaders.
     * As in {@link MapType}, a null key is written as {@code "null"} and keys with identical text
     * cannot be distinguished when read back. When the multimap is nested inside a bean, map or collection,
     * this string is what the JSON/XML serializers embed (as a quoted, escaped string value; see {@link #isSerializable()}).
     *
     * @param x the {@code Multimap} object to convert, may be {@code null}
     * @return the JSON string representation of the {@code Multimap}
     *         (e.g., {@code {"colors": ["red", "blue"], "sizes": ["large"]}}),
     *         or {@code null} if the input is {@code null}
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) throws RuntimeException {
        return textForWriter(x, null, null);
    }

    @Override
    String textForWriter(final T x, final CharacterWriter writer, final JsonXmlSerConfig<?> config) {
        if (x == null) {
            return null;
        } else if (x.isEmpty()) {
            return "{}";
        }

        return serializeMapView(x, asReadOnlyMapView(x), mapViewType, writer, config);
    }

    @Override
    void writeRawJson(final BufferedJsonWriter writer, final T x, final JsonSerConfig config) throws IOException {
        writeRawMap(writer, x, x.isEmpty() ? null : asReadOnlyMapView(x), mapViewType, config);
    }

    // The map is only a view. A recursive visit can create another view of the same source.
    static void writeRawMap(final BufferedJsonWriter writer, final Object source, final Map<?, ?> view, final Type<?> mapViewType, final JsonSerConfig config)
            throws IOException {
        if (view == null) {
            writer.write("{}");
        } else if (!AbstractTupleType.enterMutableContainer(source, config)) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            try {
                ParserUtil.serializeContainer(Utils.Json.PARSER, view, mapViewType, config, writer);
            } finally {
                AbstractTupleType.exitMutableContainer(source);
            }
        }
    }

    // A multimap exposes collections, including live Guava views that need not implement the
    // concrete type used to read the values. A multiset exposes integer counts instead.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static Type<?> mapViewType(final JsonDeserConfig config) {
        final Type<?> key = config.getMapKeyType();
        final Type<?> value = config.getMapValueType();
        final Type<?> element = value.isCollection() ? config.getElementType() : value;

        if (!TypeFactory.containsNamedValueHandler(key) && (element == null || !TypeFactory.containsNamedValueHandler(element))) {
            return null;
        }

        // Keep the actual handlers, even inside a List or Holder whose reflectType() is only
        // its raw class. Re-parsing the view's name can select a different loader's element.
        final Type<?> values = value.isCollection() ? new CollectionType(Collection.class, element == null ? Type.of(Object.class) : element) : value;
        return new MapType(Map.class, key, values, null, false);
    }

    static String serializeMapView(final Object source, final Map<?, ?> view, final Type<?> mapViewType, final CharacterWriter writer,
            final JsonXmlSerConfig<?> config) {
        // A nested view is quoted, so its JSON needs a separate buffer. Retain the
        // enclosing writer's path and also track the original source across new views.
        final JsonSerConfig settings = rawJsonConfig(config);
        final BufferedJsonWriter parent = writer instanceof BufferedJsonWriter json && settings.isCircularReferenceSupported() ? json : null;
        if (!AbstractTupleType.enterMutableContainer(source, settings)) {
            return null;
        }
        try {
            if (parent != null) {
                return ParserUtil.serializeEmbeddedContainer(Utils.Json.PARSER, view, mapViewType, settings, parent);
            }
            return mapViewType == null ? Utils.Json.PARSER.serialize(view, settings)
                    : ParserUtil.serializeContainer(Utils.Json.PARSER, view, mapViewType, settings);
        } finally {
            AbstractTupleType.exitMutableContainer(source);
        }
    }

    /**
     * Wraps a {@link Multimap} in a lightweight read-only {@link Map} view for JSON serialization without
     * deep-copying its backing map and value collections via {@link Multimap#toMap()}.
     */
    static <K, E, V extends Collection<E>> Map<K, V> asReadOnlyMapView(final Multimap<K, E, V> multimap) {
        return new MultimapMapView<>(multimap);
    }

    private static final class MultimapMapView<K, E, V extends Collection<E>> extends AbstractMap<K, V> {

        private final Multimap<K, E, V> multimap;
        private Set<Entry<K, V>> entrySet;

        MultimapMapView(final Multimap<K, E, V> multimap) {
            this.multimap = multimap;
        }

        @Override
        public int size() {
            return multimap.keyCount();
        }

        @Override
        public boolean isEmpty() {
            return multimap.isEmpty();
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            if (entrySet == null) {
                entrySet = new AbstractSet<>() {
                    @Override
                    public Iterator<Entry<K, V>> iterator() {
                        return multimap.iterator();
                    }

                    @Override
                    public int size() {
                        return multimap.keyCount();
                    }
                };
            }

            return entrySet;
        }
    }

    /**
     * Parses a JSON string to create a {@link Multimap} object.
     * The JSON must be an object where each key maps to an array of values,
     * e.g. {@code {"colors":["red","blue"],"sizes":["large"]}}.
     * The values of each key are held in a {@code LinkedHashSet} (for a {@link java.util.Set} value collection) or an
     * {@code ArrayList} (for any other) when that class is an instance of the declared value collection type, e.g.
     * {@code Set}, {@code HashSet}, {@code List} or {@code Collection}; any other declared class, e.g. {@code TreeSet},
     * {@code SortedSet}, {@code LinkedList}, {@code Queue} or {@code ArrayDeque}, is created by its own factory, for the
     * parsed keys and for keys added later (a class without a collection factory, such as {@code ImmutableCollection},
     * keeps the default). The result is a {@link com.landawn.abacus.util.SetMultimap SetMultimap} for
     * set value collections, a {@link com.landawn.abacus.util.ListMultimap ListMultimap} for list value collections and
     * for the default {@code ArrayList} values (e.g. of a declared {@code Collection}), and a general {@link Multimap}
     * for other collections such as queues. All results keep keys in the order of the JSON document.
     * The values of each key keep the order of their JSON array when the value collection is implied by the
     * multimap class ({@code ListMultimap<K, E>}, {@code SetMultimap<K, E>}) or is declared as a {@code List} or a
     * {@code LinkedHashSet}; when an unordered value collection is declared explicitly (e.g.
     * {@code Multimap<K, E, Set<E>>} or {@code Multimap<K, Set<E>>}), the values are collected into that declared
     * collection first and their order is unspecified.
     *
     * <p>A key whose JSON value is {@code null} or an empty array (e.g. {@code {"k": null}} or {@code {"k": []}}) is
     * dropped: a multimap never holds a key without values. A duplicate key keeps the position of its first occurrence
     * and the values of its last one.</p>
     *
     * @param str the JSON string to parse; may be {@code null} or blank
     * @return the parsed {@code Multimap} object, or {@code null} if the input is {@code null} or blank
     * @throws ParsingException if {@code str} is not a well-formed JSON object text
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Multimap)
     */
    @MayReturnNull
    @Override
    public T valueOf(final String str) throws ParsingException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        }

        if ("{}".equals(str)) {
            return (T) createMultimap(0);
        }

        // jdc targets a LinkedHashMap (see the constructor), so the entries below are in document order.
        final Map<K, Collection<E>> map = Utils.Json.PARSER.deserialize(str, jdc, Map.class);

        if (map == null) {
            return null; // NOSONAR
        }

        final Multimap<K, E, V> multiMap = createMultimap(map.size());

        for (final Map.Entry<K, Collection<E>> entry : map.entrySet()) {
            multiMap.putValues(entry.getKey(), entry.getValue());
        }

        return (T) multiMap;
    }

    @SuppressWarnings("unchecked")
    private Multimap<K, E, V> createMultimap(final int size) {
        if (valueSupplier == null) {
            return useSet ? (Multimap<K, E, V>) N.newLinkedSetMultimap(size) : (Multimap<K, E, V>) N.newLinkedListMultimap(size);
        } else if (useSet) {
            return (Multimap<K, E, V>) N.newSetMultimap(LinkedHashMap::new, (Supplier<? extends Set<E>>) valueSupplier);
        } else if (useList) {
            return (Multimap<K, E, V>) N.newListMultimap(LinkedHashMap::new, (Supplier<? extends List<E>>) valueSupplier);
        } else {
            return N.newMultimap(LinkedHashMap::new, (Supplier<? extends V>) valueSupplier);
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <E> Supplier<? extends Collection<E>> getDeclaredValueSupplier(final Class<?> valueClass) {
        try {
            return Suppliers.ofCollection((Class<? extends Collection>) valueClass);
        } catch (final IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Generates the type name for a Multimap with the specified implementation class, key, element and value types.
     * This is an internal method used by the type system.
     *
     * @param typeClass the Multimap implementation class
     * @param keyTypeName the name of the key type
     * @param valueElementTypeName the name of the element type (can be empty)
     * @param valueTypeName the name of the value collection type (can be empty)
     * @param isDeclaringName {@code true} to use declaring (simple) names; {@code false} for canonical names
     * @return the formatted type name string
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied non-empty type name is
     *         {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String keyTypeName, final String valueElementTypeName, final String valueTypeName,
            final boolean isDeclaringName) throws IllegalArgumentException {
        return getTypeName(typeClass, TypeFactory.getType(keyTypeName), optionalType(valueElementTypeName), optionalType(valueTypeName), isDeclaringName);
    }

    private static String getTypeName(final Class<?> typeClass, final Type<?> key, final Type<?> element, final Type<?> values, final boolean declaring) {
        if (declaring) {
            return ClassUtil.getSimpleClassName(typeClass) + SK.LESS_THAN + key.declaringName()
                    + (element == null ? "" : SK.COMMA_SPACE + element.declaringName()) + (values == null ? "" : SK.COMMA_SPACE + values.declaringName())
                    + SK.GREATER_THAN;
        }
        return ClassUtil.getCanonicalClassName(typeClass) + SK.LESS_THAN + key.name() + (element == null ? "" : SK.COMMA_SPACE + element.name())
                + (values == null ? "" : SK.COMMA_SPACE + values.name()) + SK.GREATER_THAN;
    }
}
