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

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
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
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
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

    /**
     * Package-private constructor for GuavaMultisetType.
     * This constructor is called by the TypeFactory to create Guava Multiset type instances.
     *
     * @param typeClass the concrete or abstract Multiset class to handle
     * @param parameterTypeName the name of the element type parameter
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    @SuppressWarnings("unchecked")
    GuavaMultisetType(final Class<T> typeClass, final String parameterTypeName) throws IllegalArgumentException {
        super(getTypeName(typeClass, parameterTypeName, false));

        this.typeClass = typeClass;
        declaringName = getTypeName(typeClass, parameterTypeName, true);
        elementType = TypeFactory.getType(parameterTypeName);
        parameterTypes = List.of(elementType);

        // Linked/immutable targets can only keep the order they are given: the intermediate map must be linked too.
        jdc = JsonDeserConfig.create()
                .setMapKeyType(elementType)
                .setMapValueType(Integer.class)
                .setElementType(elementType)
                .setMapInstanceType(LinkedHashMap.class);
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
     * <p>Because this type is reported as serializable and does not override {@code serializeTo}, a multiset that is
     * nested in a bean property, a map value or a collection element is written as a quoted JSON <i>string</i> holding
     * the value of {@link #stringOf(Multiset)} (e.g. {@code {"ms": "{\"a\": 2}"}}), not as a JSON object; in XML the
     * same text is written as the element's escaped character content. The JSON and XML parsers read that form back.
     * Only a multiset serialized as the root value is emitted as a plain JSON object.</p>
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
     * (unspecified) iteration order.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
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
        if (x == null) {
            return null;
        } else if (x.isEmpty()) {
            return "{}";
        }

        final int distinctElementCount = x.elementSet().size();
        final Map<E, Integer> map = N.newLinkedHashMap(distinctElementCount);

        for (final Multiset.Entry<E> entry : x.entrySet()) {
            map.put(entry.getElement(), entry.getCount());
        }

        return Utils.jsonParser.serialize(map, Utils.jsc);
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
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the JSON string to parse; may be {@code null} or empty
     * @return the deserialized multiset, or {@code null} if {@code str} is {@code null} or blank
     * @throws ParsingException if {@code str} is not a well-formed JSON object text
     * @throws IllegalArgumentException if a count is negative, or the target is a custom multiset class with no no-arg or
     *         {@code (int)} constructor and no public static {@code create()} or {@code create(int)} factory returning it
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
        final Map<E, Integer> map = Utils.jsonParser.deserialize(str, jdc, Map.class);

        if (map == null) {
            return null;
        }

        if (ImmutableSortedMultiset.class.isAssignableFrom(typeClass)) {
            final ImmutableSortedMultiset.Builder builder = ImmutableSortedMultiset.naturalOrder();

            for (final Map.Entry<E, Integer> entry : map.entrySet()) {
                // Bug fix: skip a 0 count before the builder sees the element. The builder checks the element for null
                // before the count, so {null: 0} threw NullPointerException although a 0 count adds nothing (the
                // TreeMultiset path used before returned an empty multiset). A negative count still fails.
                if (isAddedCount(entry.getValue())) {
                    builder.addCopies(entry.getKey(), entry.getValue());
                }
            }

            return (T) builder.build();
        } else if (ImmutableMultiset.class.isAssignableFrom(typeClass)) {
            // Build the immutable result straight from the ordered map: the builder keeps put order,
            // whereas the HashMultiset temporary newInstance() would return scrambles it.
            final ImmutableMultiset.Builder<E> builder = ImmutableMultiset.builder();

            for (final Map.Entry<E, Integer> entry : map.entrySet()) {
                // A null or 0 count ({"a": null}, {"a": 0}) adds nothing; skipping it also keeps {null: 0} from failing.
                if (isAddedCount(entry.getValue())) {
                    builder.addCopies(entry.getKey(), entry.getValue());
                }
            }

            return (T) builder.build();
        }

        final T multiset = newInstance(map.size());

        for (final Map.Entry<E, Integer> entry : map.entrySet()) {
            // A null or 0 count ({"a": null}, {"a": 0}) adds nothing.
            if (isAddedCount(entry.getValue())) {
                multiset.add(entry.getKey(), entry.getValue());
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
        if (isDeclaringName) {
            return ClassUtil.getCanonicalClassName(typeClass) + SK.LESS_THAN + TypeFactory.getType(parameterTypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(typeClass) + SK.LESS_THAN + TypeFactory.getType(parameterTypeName).name() + SK.GREATER_THAN;
        }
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
     * @throws IllegalArgumentException if no suitable constructor or factory method is found.
     */
    protected T newInstance(int size) throws IllegalArgumentException {
        if (SortedMultiset.class.isAssignableFrom(typeClass) && typeClass.isAssignableFrom(TreeMultiset.class)) {
            return (T) TreeMultiset.create();
        } else if (LinkedHashMultiset.class.isAssignableFrom(typeClass)) {
            return (T) LinkedHashMultiset.create(size);
        } else if (typeClass.isAssignableFrom(HashMultiset.class)) {
            return (T) HashMultiset.create(size);
        } else {
            final boolean isAbstract = Modifier.isAbstract(typeClass.getModifiers());
            // Prefer public constructors first (for concrete types), then Guava-idiomatic public static create(...)
            // factories (which also support abstract custom subtypes), and finally non-public declared constructors.
            final Constructor<T> noArgCtor = isAbstract ? null : ClassUtil.getDeclaredConstructor(typeClass);

            if (noArgCtor != null && Modifier.isPublic(noArgCtor.getModifiers())) {
                ClassUtil.setAccessibleQuietly(noArgCtor, true);
                return ClassUtil.invokeConstructor(noArgCtor);
            }

            final Constructor<T> sizedCtor = isAbstract ? null : ClassUtil.getDeclaredConstructor(typeClass, int.class);

            if (sizedCtor != null && Modifier.isPublic(sizedCtor.getModifiers())) {
                ClassUtil.setAccessibleQuietly(sizedCtor, true);
                return ClassUtil.invokeConstructor(sizedCtor, size);
            }

            Method method = ClassUtil.getDeclaredMethod(typeClass, "create");

            if (method != null && Modifier.isStatic(method.getModifiers()) && Modifier.isPublic(method.getModifiers())
                    && typeClass.isAssignableFrom(method.getReturnType())) {
                ClassUtil.setAccessibleQuietly(method, true);
                return ClassUtil.invokeMethod(method);
            }

            method = ClassUtil.getDeclaredMethod(typeClass, "create", int.class);

            if (method != null && Modifier.isStatic(method.getModifiers()) && Modifier.isPublic(method.getModifiers())
                    && typeClass.isAssignableFrom(method.getReturnType())) {
                ClassUtil.setAccessibleQuietly(method, true);
                return ClassUtil.invokeMethod(method, size);
            }

            if (noArgCtor != null) {
                ClassUtil.setAccessibleQuietly(noArgCtor, true);
                return ClassUtil.invokeConstructor(noArgCtor);
            }

            if (sizedCtor != null) {
                ClassUtil.setAccessibleQuietly(sizedCtor, true);
                return ClassUtil.invokeConstructor(sizedCtor, size);
            }

            throw new IllegalArgumentException("Unsupported Multiset type: " + typeClass.getName() + ". No constructor or static factory method found.");
        }
    }
}
