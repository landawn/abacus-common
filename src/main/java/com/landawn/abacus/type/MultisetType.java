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

import java.util.List;
import java.util.Map;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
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

    /**
     * Package-private constructor for {@code MultisetType}.
     * This constructor is called by the {@code TypeFactory} to create
     * {@code Multiset<E>} type instances.
     *
     * @param parameterTypeName the name of the element type parameter
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    @SuppressWarnings("unchecked")
    MultisetType(final String parameterTypeName) throws IllegalArgumentException {
        super(getTypeName(typeClass, parameterTypeName, false));

        declaringName = getTypeName(typeClass, parameterTypeName, true);
        elementType = TypeFactory.getType(parameterTypeName);
        parameterTypes = List.of(elementType);

        jdc = JsonDeserConfig.create().setMapKeyType(elementType).setMapValueType(Integer.class);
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
     * <p>Because this type is reported as serializable and does not override {@code serializeTo}, a multiset that is
     * nested in a bean property, a map value or a collection element is written as a quoted JSON <i>string</i> holding
     * the value of {@link #stringOf(Multiset)} (e.g. {@code {"ms": "{\"a\": 2}"}}), not as a JSON object; in XML the
     * same text is written as the element's escaped character content. The JSON and XML parsers read that form back.
     * Only a multiset serialized as the root value is emitted as a plain JSON object.</p>
     *
     * @return {@code true}
     */
    @Override
    public boolean isSerializable() {
        return true;
    }

    /**
     * Converts a {@link Multiset} object to its JSON string representation.
     * The {@code Multiset} is first converted to a {@link java.util.Map} via {@link Multiset#toMap()}
     * where each element maps to its occurrence count, and the resulting map is then serialized as JSON.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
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
        if (x == null) {
            return null;
        } else if (x.isEmpty()) {
            return "{}";
        }

        return Utils.jsonParser.serialize(x.toMap(), Utils.jsc);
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
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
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

        final Map<E, Integer> map = Utils.jsonParser.deserialize(str, jdc, Map.class);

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
        if (isDeclaringName) {
            return ClassUtil.getSimpleClassName(typeClass) + SK.LESS_THAN + TypeFactory.getType(parameterTypeName).declaringName() + SK.GREATER_THAN;
        } else {
            return ClassUtil.getCanonicalClassName(typeClass) + SK.LESS_THAN + TypeFactory.getType(parameterTypeName).name() + SK.GREATER_THAN;

        }
    }
}
