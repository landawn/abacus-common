/*
 * Copyright (C) 2025 HaiYang Li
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
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.HashMultimap;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.LinkedListMultimap;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Multimap;
import com.google.common.collect.SetMultimap;
import com.google.common.collect.SortedSetMultimap;
import com.google.common.collect.TreeMultimap;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for Google Guava {@link Multimap} implementations.
 * This class provides serialization and deserialization for Guava multimap types
 * including {@link ListMultimap}, {@link SetMultimap}, and their concrete implementations.
 * Multimaps are serialized as {@code Map<K, Collection<V>>} structures.
 *
 * @param <K> the key type of the multimap
 * @param <V> the value type of the multimap
 * @param <T> the multimap type (must extend {@code Multimap<K, V>})
 * @see Multimap
 */
@SuppressWarnings("java:S2160")
public class GuavaMultimapType<K, V, T extends Multimap<K, V>> extends AbstractType<T> {

    private final String declaringName;

    private final Class<T> typeClass;

    private final List<Type<?>> parameterTypes;

    private final JsonDeserConfig jdc;
    private final Type<?> mapViewType;

    /**
     * Package-private constructor for GuavaMultimapType.
     * This constructor is called by the TypeFactory to create Guava Multimap type instances.
     *
     * @param typeClass the concrete or abstract Multimap class to handle
     * @param keyTypeName the name of the key type parameter
     * @param valueTypeName the name of the value type parameter
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    GuavaMultimapType(final Class<T> typeClass, final String keyTypeName, final String valueTypeName) throws IllegalArgumentException {
        this(typeClass, TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName), valueTypeName);
    }

    GuavaMultimapType(final Class<T> typeClass, final Type<?> key, final Type<?> value, final String requestedName) {
        super(MapType.resolvedName(ClassUtil.getCanonicalClassName(typeClass), key, value, false));

        declaringName = MapType.resolvedName(ClassUtil.getCanonicalClassName(typeClass), key, value, true);
        this.typeClass = typeClass;
        parameterTypes = List.of(key, value);

        // Linked/immutable targets can only keep the order they are given: the intermediate map and the
        // intermediate value set must be linked too, otherwise the JSON document order is scrambled before the copy.
        final Class<?> target = SetMultimap.class.isAssignableFrom(typeClass) ? LinkedHashSet.class : List.class;
        final Type<?> collectionValueType = CollectionType.readType(target, value, requestedName);

        jdc = JsonDeserConfig.create()
                .setMapKeyType(parameterTypes.get(0))
                .setMapValueType(collectionValueType)
                .setElementType(parameterTypes.get(1))
                .setMapInstanceType(LinkedHashMap.class);
        mapViewType = MultimapType.mapViewType(jdc);
    }

    /**
     * Returns the declaring name of this multimap type. The multimap class is rendered with its
     * canonical class name, while each type parameter uses its own declaring name
     * (e.g., {@code "com.google.common.collect.Multimap<String, Integer>"}).
     *
     * @return the declaring name of this type
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return the {@link Class} object for the multimap type
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the two declared generic arguments of this Guava multimap type: the key type
     * and the individual value type. The collection used internally for each key is a
     * serialization detail and is not a declared {@code Multimap<K, V>} type argument.
     *
     * @return an immutable list containing {@code [KeyType, ValueType]}
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     * Multimap types are always generic types as they have key and value type parameters.
     *
     * @return {@code true}, as Multimap is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether instances of this type can be serialized.
     * Guava multimaps are serializable through their {@link java.util.Map} representation.
     *
     * <p>By default, a multimap in a bean, map or collection is a quoted JSON string containing
     * {@link #stringOf(Multimap)} (e.g. {@code {"gm": "{\"a\": [1]}"}}). XML embeds that text as escaped character content.
     * The JSON and XML parsers read those forms back. At the root of a JSON document or in a
     * {@link com.landawn.abacus.annotation.JsonXmlField#isJsonRawValue() raw JSON property},
     * the multimap is written as a JSON object.</p>
     *
     * @return {@code true}, always, because multimaps are serialized via their map view
     */
    @Override
    public boolean isSerializable() {
        return true;
    }

    /**
     * Indicates whether this handler represents an immutable Guava multimap type.
     *
     * @return {@code true} if {@link #javaType()} is assignable to {@link ImmutableMultimap}, {@code false} otherwise
     */
    @Override
    public boolean isImmutable() {
        return ImmutableMultimap.class.isAssignableFrom(typeClass);
    }

    /**
     * Serializes a multimap to its JSON string representation.
     * The multimap is serialized as a JSON object where each key maps to a collection of values,
     * using the multimap's {@code asMap()} view (e.g., {@code {"colors": [1, 2], "sizes": [10]}}).
     * Explicit key and element handlers such as {@code BooleanChar} and {@code Base64Encoded}
     * apply to this view. As in {@link MapType}, null keys are written as {@code "null"} and
     * keys with identical text cannot be distinguished when read back.
     *
     * @param x the multimap to serialize; may be {@code null}
     * @return the JSON string representation, or {@code null} if {@code x} is {@code null}
     * @throws RuntimeException if a key, value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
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

        return MultimapType.serializeMapView(x, x.asMap(), mapViewType, writer, config);
    }

    @Override
    void writeRawJson(final BufferedJsonWriter writer, final T x, final JsonSerConfig config) throws IOException {
        MultimapType.writeRawMap(writer, x, x.isEmpty() ? null : x.asMap(), mapViewType, config);
    }

    /**
     * Deserializes a JSON string into a multimap instance.
     * The string must represent a {@code Map<K, Collection<V>>} in JSON format.
     * For immutable multimap types, an immutable multimap built from the parsed entries is returned.
     *
     * <p>The keys and values of the JSON document are fed to the target in document order, so a target class that
     * keeps insertion order ({@link LinkedHashMultimap}, {@link LinkedListMultimap}, the immutable multimaps) reflects
     * the document order; for the other targets ({@link Multimap}, {@link ListMultimap}, {@link SetMultimap},
     * {@link ArrayListMultimap}, {@link HashMultimap}, ...) the iteration order is unspecified, and a sorted target
     * ({@link TreeMultimap}, {@link SortedSetMultimap}) is sorted.</p>
     *
     * <p>A key whose JSON value is {@code null} or an empty array (e.g. {@code {"k": null}} or {@code {"k": []}}) is
     * dropped: a multimap never holds a key without values. A duplicate key keeps the position of its first occurrence
     * and the values of its last one.</p>
     *
     * @param str the JSON string to parse; may be {@code null} or empty
     * @return a new multimap instance containing the parsed data, or {@code null} if {@code str} is {@code null}, empty or blank
     * @throws ParsingException if {@code str} is not blank and is not a well-formed JSON object text
     * @throws IllegalArgumentException if the custom type has neither a usable constructor nor a public
     *         static {@code create} factory, or the selected factory returns null. Both forms accept
     *         either no arguments or two {@code int} capacity hints.
     * @throws NullPointerException if a JSON entry has a {@code null} key or a JSON array contains {@code null} and the target
     *         multimap rejects {@code null} keys or values (the immutable multimaps and {@link TreeMultimap})
     * @throws ClassCastException if a sorted multimap target ({@link TreeMultimap}, {@link SortedSetMultimap}) receives keys or
     *         values that are not mutually comparable
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Multimap)
     */
    @MayReturnNull
    @Override
    public T valueOf(final String str) throws ParsingException, IllegalArgumentException, NullPointerException, ClassCastException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        }

        if ("{}".equals(str) && ImmutableMultimap.class.isAssignableFrom(typeClass)) {
            return ImmutableSetMultimap.class.isAssignableFrom(typeClass) ? (T) ImmutableSetMultimap.of() : (T) ImmutableListMultimap.of();
        }

        // jdc targets a LinkedHashMap (see the constructor), so the entries below are in document order.
        final Map<K, Collection<V>> map = Utils.Json.PARSER.deserialize(str, jdc, Map.class);

        if (map == null) {
            return null;
        }

        if (ImmutableMultimap.class.isAssignableFrom(typeClass)) {
            // Build directly from the ordered map. A temporary hash multimap would lose
            // the input order. ImmutableMultimap itself uses list semantics.
            final ImmutableMultimap.Builder<K, V> builder = ImmutableSetMultimap.class.isAssignableFrom(typeClass) ? ImmutableSetMultimap.builder()
                    : ImmutableListMultimap.builder();

            for (final Map.Entry<K, Collection<V>> entry : map.entrySet()) {
                final Collection<V> values = entry.getValue();
                if (N.notEmpty(values)) {
                    builder.putAll(entry.getKey(), values);
                }
            }

            return (T) builder.build();
        }

        int keyCount = 0;
        long valueCount = 0;

        for (final Collection<V> values : map.values()) {
            if (N.notEmpty(values)) {
                keyCount++;
                valueCount += values.size();
            }
        }

        final int avgValueSize = keyCount == 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, valueCount / keyCount);
        final T multimap = newInstance(keyCount, avgValueSize);

        for (final Map.Entry<K, Collection<V>> entry : map.entrySet()) {
            // A null or empty collection drops the key.
            final Collection<V> values = entry.getValue();
            if (N.notEmpty(values)) {
                multimap.putAll(entry.getKey(), values);
            }
        }

        return multimap;
    }

    /**
     * Generates a type name string for a multimap type with the specified key and value types.
     *
     * @param typeClass the multimap class
     * @param keyTypeName the name of the key type
     * @param valueTypeName the name of the value type
     * @param isDeclaringName {@code true} to build the declaring name using each type parameter's
     *        declaring name; {@code false} to build the registered name using each type parameter's
     *        full name. In both cases the multimap class itself is rendered with its canonical class name.
     * @return the formatted type name
     *         (e.g., {@code "com.google.common.collect.Multimap<String, Integer>"})
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String keyTypeName, final String valueTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        return MapType.resolvedName(ClassUtil.getCanonicalClassName(typeClass), TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName),
                isDeclaringName);
    }

    /**
     * Creates a new instance of the appropriate multimap implementation.
     * Selects the concrete implementation based on the type class:
     * <ul>
     *   <li>{@link ArrayListMultimap} for {@link ListMultimap} types</li>
     *   <li>{@link HashMultimap} for {@link SetMultimap} types</li>
     *   <li>{@link TreeMultimap} for {@link SortedSetMultimap} types</li>
     *   <li>{@link LinkedHashMultimap}/{@link LinkedListMultimap} for ordered types</li>
     * </ul>
     * Falls back to reflection-based instantiation for custom implementations.
     *
     * @param keySize the expected number of keys
     * @param avgValueSize the expected average number of values per key
     * @return a new multimap instance
     * @throws IllegalArgumentException if no suitable constructor or factory is found, or a factory returns null.
     */
    private T newInstance(final int keySize, final int avgValueSize) throws IllegalArgumentException {
        final boolean isAbstract = Modifier.isAbstract(typeClass.getModifiers());

        if (ArrayListMultimap.class.isAssignableFrom(typeClass) || Multimap.class.equals(typeClass)
                || (isAbstract && ListMultimap.class.isAssignableFrom(typeClass) && typeClass.isAssignableFrom(ArrayListMultimap.class))) {
            return (T) ArrayListMultimap.create(keySize, avgValueSize);
        } else if (LinkedListMultimap.class.isAssignableFrom(typeClass)) {
            return (T) LinkedListMultimap.create(keySize);
        } else if (TreeMultimap.class.isAssignableFrom(typeClass)
                || (isAbstract && SortedSetMultimap.class.isAssignableFrom(typeClass) && typeClass.isAssignableFrom(TreeMultimap.class))) {
            return (T) TreeMultimap.create();
        } else if (HashMultimap.class.isAssignableFrom(typeClass)
                || (isAbstract && SetMultimap.class.isAssignableFrom(typeClass) && typeClass.isAssignableFrom(HashMultimap.class))) {
            return (T) HashMultimap.create(keySize, avgValueSize);
        } else if (LinkedHashMultimap.class.isAssignableFrom(typeClass)) {
            return (T) LinkedHashMultimap.create(keySize, avgValueSize);
        } else {
            return newCustomCollection(typeClass, keySize, avgValueSize);
        }
    }

    /**
     * Constructs a custom Guava collection. Public constructors take precedence, followed
     * by public static factories (also available on abstract types) and finally non-public
     * constructors. Each lookup tries the no-argument form before the sized form.
     *
     * @param <C> the requested collection type
     * @param target the declared multiset or multimap class
     * @param sizes distinct elements for a multiset, or key count and average values per key for a multimap
     * @return the new collection
     * @throws IllegalArgumentException if no constructor or factory is suitable, or a factory returns null
     */
    static <C> C newCustomCollection(final Class<C> target, final Object... sizes) {
        final boolean isAbstract = Modifier.isAbstract(target.getModifiers());
        final Constructor<C> noArgs = isAbstract ? null : ClassUtil.getDeclaredConstructor(target);
        if (noArgs != null && Modifier.isPublic(noArgs.getModifiers())) {
            ClassUtil.setAccessibleQuietly(noArgs, true);
            return ClassUtil.invokeConstructor(noArgs);
        }

        final Class<?>[] parameters = sizes.length == 1 ? new Class<?>[] { int.class } : new Class<?>[] { int.class, int.class };
        final Constructor<C> sized = isAbstract ? null : ClassUtil.getDeclaredConstructor(target, parameters);
        if (sized != null && Modifier.isPublic(sized.getModifiers())) {
            ClassUtil.setAccessibleQuietly(sized, true);
            return ClassUtil.invokeConstructor(sized, sizes);
        }

        final Method create = createFactory(target);
        final Method factory = create == null ? createFactory(target, parameters) : create;
        if (factory != null) {
            ClassUtil.setAccessibleQuietly(factory, true);
            final C value = create == null ? ClassUtil.invokeMethod(factory, sizes) : ClassUtil.invokeMethod(factory);
            if (value == null) {
                // A null result used to escape unnoticed for an empty document and fail on the first insertion otherwise.
                throw new IllegalArgumentException("Factory returned null for " + target.getName());
            }
            return value;
        }

        if (noArgs != null) {
            ClassUtil.setAccessibleQuietly(noArgs, true);
            return ClassUtil.invokeConstructor(noArgs);
        }
        if (sized != null) {
            ClassUtil.setAccessibleQuietly(sized, true);
            return ClassUtil.invokeConstructor(sized, sizes);
        }

        final String kind = sizes.length == 1 ? "Multiset" : "Multimap";
        throw new IllegalArgumentException("Unsupported " + kind + " type: " + target.getName() + ". No constructor or static factory method found.");
    }

    private static Method createFactory(final Class<?> target, final Class<?>... parameters) {
        final Method method = ClassUtil.getDeclaredMethod(target, "create", parameters);
        return method != null && Modifier.isStatic(method.getModifiers()) && Modifier.isPublic(method.getModifiers())
                && target.isAssignableFrom(method.getReturnType()) ? method : null;
    }
}
