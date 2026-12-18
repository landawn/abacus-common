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
import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.common.collect.HashMultiset;
import com.google.common.collect.ImmutableMultiset;
import com.google.common.collect.ImmutableSortedMultiset;
import com.google.common.collect.LinkedHashMultiset;
import com.google.common.collect.Multiset;
import com.google.common.collect.SortedMultiset;
import com.google.common.collect.TreeMultiset;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for Google Guava {@link Multiset} implementations.
 * This class provides serialization and deserialization for Guava multiset types
 * including {@link HashMultiset}, {@link LinkedHashMultiset}, and {@link TreeMultiset}.
 * Multisets are serialized as {@code Map<E, Integer>} structures where the value is the element count.
 *
 * @param <E> the element type of the multiset
 * @param <T> the multiset type (must extend {@code Multiset<E>})
 * @see Multiset
 */
@SuppressWarnings("java:S2160")
public class GuavaMultisetType<E, T extends Multiset<E>> extends AbstractType<T> {

    private final String declaringName;

    private final Class<T> typeClass;

    private final List<Type<?>> parameterTypes;

    private final Type<E> elementType;

    private final JsonDeserConfig jdc;
    private final Type<?> mapViewType;

    /**
     * Package-private constructor for GuavaMultisetType.
     * This constructor is called by the TypeFactory to create Guava Multiset type instances.
     *
     * @param typeClass the concrete or abstract Multiset class to handle
     * @param parameterTypeName the name of the element type parameter
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    GuavaMultisetType(final Class<T> typeClass, final String parameterTypeName) throws IllegalArgumentException {
        this(typeClass, TypeFactory.getType(parameterTypeName));
    }

    GuavaMultisetType(final Class<T> typeClass, final Type<E> element) {
        super(CollectionType.resolvedName(ClassUtil.getCanonicalClassName(typeClass), element, false));

        this.typeClass = typeClass;
        declaringName = CollectionType.resolvedName(ClassUtil.getCanonicalClassName(typeClass), element, true);
        elementType = element;
        parameterTypes = List.of(elementType);

        // Linked/immutable targets can only keep the order they are given: the intermediate map must be linked too.
        jdc = JsonDeserConfig.create()
                .setMapKeyType(elementType)
                .setMapValueType(Integer.class)
                .setElementType(elementType)
                .setMapInstanceType(LinkedHashMap.class);
        mapViewType = MultimapType.mapViewType(jdc);
    }

    /**
     * Returns the declaring name of this multiset type, using the canonical class name for the
     * multiset class and each element type's declaring name for the type parameter
     * (e.g., {@code "com.google.common.collect.HashMultiset<String>"} when the element type is
     * {@code String}).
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
     * @return the {@link Class} object for the multiset type
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the type handler for the elements contained in this multiset.
     *
     * @return the {@link Type} instance representing the element type of this multiset
     */
    @Override
    public Type<E> elementType() {
        return elementType;
    }

    /**
     * Returns an immutable list containing the single parameter type of this generic multiset type
     * (the element type).
     *
     * @return an immutable list containing the element type as the only parameter type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     * Multiset types are always generic types as they have an element type parameter.
     *
     * @return {@code true}, as Multiset is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether instances of this type can be serialized.
     * Guava multisets are serializable through their {@link java.util.Map} representation.
     *
     * <p>By default, a multiset in a bean, map or collection is a quoted JSON string containing
     * {@link #stringOf(Multiset)} (e.g. {@code {"ms": "{\"a\": 2}"}}). XML embeds that text as escaped character content.
     * The JSON and XML parsers read those forms back. At the root of a JSON document or in a
     * {@link com.landawn.abacus.annotation.JsonXmlField#isJsonRawValue() raw JSON property},
     * the multiset is written as a JSON object.</p>
     *
     * @return {@code true}, always, because multisets are serialized as element-to-count maps
     */
    @Override
    public boolean isSerializable() {
        return true;
    }

    /**
     * Indicates whether this handler represents an immutable Guava multiset type.
     *
     * @return {@code true} if {@link #javaType()} is assignable to {@link ImmutableMultiset}, {@code false} otherwise
     */
    @Override
    public boolean isImmutable() {
        return ImmutableMultiset.class.isAssignableFrom(typeClass);
    }

    /**
     * Serializes a multiset to its JSON string representation.
     * The multiset is serialized as a JSON object where each element maps to its count
     * (e.g., {@code {"apple": 3, "banana": 2}}).
     * The entries are always written in the value's own {@code entrySet()} iteration order, whatever this handler's
     * declared multiset class: an ordered multiset ({@link LinkedHashMultiset}, {@link ImmutableMultiset} and
     * {@link SortedMultiset} implementations) keeps its insertion or sort order, also when it is held by a handler for an
     * unordered type such as {@link Multiset} or {@link HashMultiset}, and an unordered multiset is written in its own
     * (unspecified) iteration order. Entries are read directly, so the multiset must remain unchanged
     * during serialization. Explicit element handlers such as {@code BooleanChar} apply to
     * the keys. As in {@link MapType}, null keys are written as {@code "null"} and elements
     * with identical key text cannot be distinguished when read back.
     *
     * @param x the multiset to serialize; may be {@code null}
     * @return the JSON string representation, or {@code null} if {@code x} is {@code null}
     * @throws RuntimeException if an element or bean property cannot be serialized by its selected type handler.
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

        return MultimapType.serializeMapView(x, countView(x), mapViewType, writer, config);
    }

    @Override
    void writeRawJson(final BufferedJsonWriter writer, final T x, final JsonSerConfig config) throws IOException {
        MultimapType.writeRawMap(writer, x, x.isEmpty() ? null : countView(x), mapViewType, config);
    }

    private static <E> Map<E, Integer> countView(final Multiset<E> x) {
        return new MultisetType.CountMap<>(x.entrySet(), entry -> new AbstractMap.SimpleImmutableEntry<>(entry.getElement(), entry.getCount()));
    }

    /**
     * Deserializes a JSON string into a multiset instance.
     * The string must represent a {@code Map<E, Integer>} in JSON format, where each value is the element count.
     * Creates the appropriate multiset implementation based on the type class.
     *
     * <p>The elements are fed to the target in document order, so a target class that keeps insertion order
     * ({@link LinkedHashMultiset}, {@link ImmutableMultiset}) reflects the document order; a sorted target
     * ({@link TreeMultiset}, {@link SortedMultiset}, {@link ImmutableSortedMultiset}) is sorted, and for the other
     * targets ({@link Multiset}, {@link HashMultiset}, ...) the iteration order is unspecified.</p>
     *
     * <p>An element whose count is {@code null} or {@code 0} (e.g. {@code {"a": null}} or {@code {"a": 0}}) is not
     * added, so it is absent from the result. The counts are copied entry by entry, so a large count (up to
     * {@link Integer#MAX_VALUE}) costs no more than a small one, for every target class.</p>
     *
     * @param str the JSON string to parse; may be {@code null} or empty
     * @return the deserialized multiset, or {@code null} if {@code str} is {@code null} or blank
     * @throws ParsingException if {@code str} is not a well-formed JSON object text
     * @throws IllegalArgumentException if a count is negative, a selected factory returns null, or a
     *         custom type has neither a usable constructor nor a public static {@code create} factory.
     *         Both forms accept either no arguments or one {@code int} size hint.
     * @throws NumberFormatException if a count cannot be converted to an integer; unquoted fractional numbers
     *         follow the JSON parser's truncation rules, while quoted fractions are rejected
     * @throws ArithmeticException if a count does not fit in an {@code int}
     * @throws NullPointerException if a JSON entry has a {@code null} element key and the target multiset rejects {@code null}
     *         elements ({@link ImmutableMultiset}, {@link ImmutableSortedMultiset}, {@link TreeMultiset}, {@code ConcurrentHashMultiset})
     * @throws ClassCastException if a sorted multiset target ({@link TreeMultiset}, {@link SortedMultiset},
     *         {@link ImmutableSortedMultiset}) receives elements that are not mutually comparable
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Multiset)
     */
    @MayReturnNull
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public T valueOf(final String str) throws ParsingException, IllegalArgumentException, NumberFormatException, ArithmeticException, NullPointerException,
            ClassCastException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        }

        if ("{}".equals(str) && ImmutableMultiset.class.isAssignableFrom(typeClass)) {
            return ImmutableSortedMultiset.class.isAssignableFrom(typeClass) ? (T) ImmutableSortedMultiset.of() : (T) ImmutableMultiset.of();
        }

        // jdc targets a LinkedHashMap (see the constructor), so the entries below are in document order.
        final Map<E, Integer> map = Utils.Json.PARSER.deserialize(str, jdc, Map.class);

        if (map == null) {
            return null;
        }

        if (ImmutableMultiset.class.isAssignableFrom(typeClass)) {
            // Build directly from the ordered map to preserve the document order for unsorted targets.
            final ImmutableMultiset.Builder builder = ImmutableSortedMultiset.class.isAssignableFrom(typeClass) ? ImmutableSortedMultiset.naturalOrder()
                    : ImmutableMultiset.builder();

            for (final Map.Entry<E, Integer> entry : map.entrySet()) {
                // Skip zero before a builder checks for a null element. Negative counts still fail.
                final Integer count = entry.getValue();
                if (isAddedCount(count)) {
                    builder.addCopies(entry.getKey(), count);
                }
            }

            return (T) builder.build();
        }

        final T multiset = newInstance(map.size());

        for (final Map.Entry<E, Integer> entry : map.entrySet()) {
            final Integer count = entry.getValue();
            if (isAddedCount(count)) {
                multiset.add(entry.getKey(), count);
            }
        }

        return multiset;
    }

    /**
     * Tells whether a parsed count adds occurrences: {@code null} and {@code 0} add nothing and are skipped, while a
     * negative count is passed on so the multiset rejects it with {@link IllegalArgumentException}.
     *
     * @param count the parsed count; may be {@code null}
     * @return {@code true} if {@code count} is non-null and not {@code 0}
     */
    private static boolean isAddedCount(final Integer count) {
        return count != null && count != 0;
    }

    /**
     * Generates a type name string for a multiset type with the specified element type.
     *
     * @param typeClass the multiset class
     * @param parameterTypeName the name of the element type
     * @param isDeclaringName {@code true} to build the declaring name using the element type's
     *        declaring name; {@code false} to build the registered name using the element type's
     *        full name. In both cases the multiset class itself is rendered with its canonical class name.
     * @return the formatted type name
     *         (e.g., {@code "com.google.common.collect.HashMultiset<String>"})
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String parameterTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        return CollectionType.resolvedName(ClassUtil.getCanonicalClassName(typeClass), TypeFactory.getType(parameterTypeName), isDeclaringName);
    }

    /**
     * Creates a new instance of the appropriate multiset implementation.
     * Selects the concrete implementation based on the type class:
     * <ul>
     *   <li>{@link TreeMultiset} for sorted multisets assignable from {@link TreeMultiset} (including {@link SortedMultiset})</li>
     *   <li>{@link LinkedHashMultiset} for {@link LinkedHashMultiset} types</li>
     *   <li>{@link HashMultiset} for types assignable from {@link HashMultiset} (including {@link Multiset})</li>
     * </ul>
     * Falls back to reflection-based instantiation (constructors for concrete classes and public static {@code create}
     * factory methods) for custom implementations.
     *
     * @param size the expected number of distinct elements
     * @return a new multiset instance
     * @throws IllegalArgumentException if no suitable constructor or factory is found, or a factory returns null.
     */
    protected T newInstance(final int size) throws IllegalArgumentException {
        if (SortedMultiset.class.isAssignableFrom(typeClass) && typeClass.isAssignableFrom(TreeMultiset.class)) {
            return (T) TreeMultiset.create();
        } else if (LinkedHashMultiset.class.isAssignableFrom(typeClass)) {
            return (T) LinkedHashMultiset.create(size);
        } else if (typeClass.isAssignableFrom(HashMultiset.class)) {
            return (T) HashMultiset.create(size);
        } else {
            return GuavaMultimapType.newCustomCollection(typeClass, size);
        }
    }
}
