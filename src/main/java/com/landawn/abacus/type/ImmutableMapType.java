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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ImmutableNavigableMap;
import com.landawn.abacus.util.ImmutableSortedMap;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link ImmutableMap} objects with generic key and value types.
 * This class handles serialization and deserialization of {@code ImmutableMap} instances.
 *
 * @param <K> the key type
 * @param <V> the value type
 * @param <T> the specific {@code ImmutableMap} implementation type
 * @see ImmutableMap
 */
@SuppressWarnings("java:S2160")
public class ImmutableMapType<K, V, T extends ImmutableMap<K, V>> extends AbstractType<T> {

    private final String declaringName;

    private final Class<T> typeClass;

    private final List<Type<?>> parameterTypes;

    private final JsonDeserConfig jdc;

    /**
     * Package-private constructor for ImmutableMapType.
     * This constructor is called by the TypeFactory to create ImmutableMap&lt;K,V&gt; type instances.
     *
     * @param keyTypeName the name of the key type parameter
     * @param valueTypeName the name of the value type parameter
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    ImmutableMapType(final String keyTypeName, final String valueTypeName) throws IllegalArgumentException {
        this(ImmutableMap.class, keyTypeName, valueTypeName);
    }

    /**
     * Package-private constructor for ImmutableMapType with an explicit target class.
     * Sorted/navigable subclasses are routed here by the TypeFactory and must produce the declared
     * subtype from {@link #valueOf(String)}.
     *
     * @param typeClass the concrete ImmutableMap (sub)class this handler produces
     * @param keyTypeName the name of the key type parameter
     * @param valueTypeName the name of the value type parameter
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    ImmutableMapType(final Class<?> typeClass, final String keyTypeName, final String valueTypeName) throws IllegalArgumentException {
        this(typeClass, TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName));
    }

    @SuppressWarnings("rawtypes")
    ImmutableMapType(final Class<?> typeClass, final Type<?> key, final Type<?> value) {
        super(MapType.resolvedName(typeClass, key, value, false));

        declaringName = MapType.resolvedName(typeClass, key, value, true);
        this.typeClass = (Class) typeClass;
        parameterTypes = List.of(key, value);

        jdc = JsonDeserConfig.create().setMapKeyType(parameterTypes.get(0)).setMapValueType(parameterTypes.get(1));
    }

    /**
     * Returns the declaring name of this ImmutableMap type.
     * The declaring name uses simple class names (rather than fully qualified names) for the map class
     * and its key/value type parameters.
     *
     * @return the declaring name in the format "MapClass&lt;KeyDeclaringName, ValueDeclaringName&gt;"
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the specific ImmutableMap implementation type.
     *
     * @return the Class object for the ImmutableMap implementation
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the parameter types for this generic ImmutableMap type.
     * The list always contains exactly two elements: the key type at index 0 and the value type at index 1.
     *
     * @return an immutable two-element list containing the key type and the value type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type represents an {@link ImmutableMap}.
     *
     * @return {@code true}, always, because this handler is dedicated to {@link ImmutableMap} objects
     */
    @Override
    public boolean isMap() {
        return true;
    }

    /**
     * Indicates whether this is a generic type with type parameters.
     * {@link ImmutableMap} is always parameterized with key and value types.
     *
     * @return {@code true}, always, because {@link ImmutableMap} is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether this type uses string-based serialization.
     * Returns {@code false} because ImmutableMap values are serialized structurally as a
     * {@link SerializationType#MAP} rather than as opaque strings.
     *
     * @return {@code false}, indicating that ImmutableMap uses structural map serialization
     */
    @Override
    public boolean isSerializable() {
        return false;
    }

    /**
     * Indicates that this handler treats the container structure as immutable.
     * The container prevents mutation through its own API; contained objects may still be mutable.
     * A container created by wrapping an existing collection or map may also reflect changes to that backing data.
     *
     * @return {@code true}, always
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Returns the serialization type category for this ImmutableMap type.
     * ImmutableMap values are serialized and deserialized as structured map objects.
     *
     * @return {@link SerializationType#MAP}
     */
    @Override
    public SerializationType serializationType() {
        return SerializationType.MAP;
    }

    /**
     * Serializes an {@link ImmutableMap} to its JSON string representation.
     * An empty map is represented as {@code "{}"}.
     *
     * <p>Declared key and value handlers, such as {@code BooleanChar} and {@code Base64Encoded},
     * apply to matching values, including those in nested maps and lists. Open {@code Object}
     * slots, incompatible raw values and more specific bean subclasses use their runtime handlers.</p>
     *
     * <p>A {@code null} key is written as the quoted string {@code "null"} (JSON object keys must be strings). Reading
     * that text back yields the String key {@code "null"} when the key type is {@code String}, and follows the selected key handler's conversion of {@code "null"} for other key types (which may fail).
     * A null key therefore is not guaranteed to round-trip. An unquoted {@code null} key in the input
     * text (e.g. {@code {null: 1}}) is parsed directly as a null key, if the target map permits it.</p>
     *
     * @param x the {@link ImmutableMap} to serialize; may be {@code null}
     * @return the JSON string representation of the map, or {@code null} if {@code x} is {@code null}
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final T x) throws RuntimeException {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.isEmpty()) {
            return "{}";
        }

        return ParserUtil.serializeContainer(Utils.Json.PARSER, x, this, Utils.Json.CONFIG);
    }

    /**
     * Parses a JSON string back into an {@link ImmutableMap} object.
     * <ul>
     *   <li>{@code null} or blank string: returns {@code null}</li>
     *   <li>{@code "{}"}: returns an empty {@link ImmutableMap}</li>
     *   <li>Valid JSON object string: deserialized into an {@link ImmutableMap}</li>
     * </ul>
     *
     * @param str the JSON string to parse; may be {@code null} or blank
     * @return the parsed {@link ImmutableMap}, or {@code null} if {@code str} is {@code null} or blank
     * @throws ParsingException if {@code str} is not a well-formed JSON object text
     * @throws ClassCastException if a sorted-map target receives keys that are not mutually comparable.
     * @throws NullPointerException if a sorted-map target receives a null key that its comparator does not support.
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(ImmutableMap)
     */
    @MayReturnNull
    @Override
    public T valueOf(final String str) throws ParsingException, ClassCastException, NullPointerException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if ("{}".equals(str)) {
            // Sorted/navigable subclasses route here too (TypeFactory dispatches on assignability).
            if (ImmutableNavigableMap.class.isAssignableFrom(typeClass)) {
                return (T) ImmutableNavigableMap.empty();
            } else if (ImmutableSortedMap.class.isAssignableFrom(typeClass)) {
                return (T) ImmutableSortedMap.empty();
            }

            return (T) ImmutableMap.empty();
        } else {
            // Dispatch sorted/navigable targets to their declared class so AbstractParser uses a TreeMap backing map,
            // resolving compareTo-equivalent duplicate keys in document order; plain ImmutableMap deserializes via
            // LinkedHashMap to preserve JSON entry encounter order (matching ImmutableMap.of/copyOf/builder).
            if (ImmutableNavigableMap.class.isAssignableFrom(typeClass)) {
                final ImmutableNavigableMap<K, V> res = Utils.Json.PARSER.deserialize(str, jdc, ImmutableNavigableMap.class);
                return res != null && res.isEmpty() ? (T) ImmutableNavigableMap.empty() : (T) res;
            } else if (ImmutableSortedMap.class.isAssignableFrom(typeClass)) {
                final ImmutableSortedMap<K, V> res = Utils.Json.PARSER.deserialize(str, jdc, ImmutableSortedMap.class);
                return res != null && res.isEmpty() ? (T) ImmutableSortedMap.empty() : (T) res;
            } else {
                @SuppressWarnings("unchecked")
                final Map<K, V> map = Utils.Json.PARSER.deserialize(str, jdc, LinkedHashMap.class);
                return map == null ? null : (map.isEmpty() ? (T) ImmutableMap.empty() : (T) ImmutableMap.wrap(map));
            }
        }
    }

    /**
     * Appends the immutable map as display text, for example {@code {k:{a:1}}}.
     * A null map, key or value appears as the literal {@code null}.
     *
     * <p>Each key or value uses its declared handler. A non-null key or value declared as
     * {@code Object} uses the handler for its runtime class. This keeps nested maps,
     * collections and arrays in their plain text form.
     * For a serialized representation, see {@link #stringOf(ImmutableMap)}.</p>
     *
     * <p>When appending a non-null immutable map to an unbuffered {@link java.io.Writer},
     * this method flushes its temporary buffer before returning. The caller retains
     * ownership of the destination.</p>
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@link ImmutableMap} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException, RuntimeException {
        // An immutable view can still contain a reference to itself through the backing map.
        MapType.appendMap(appendable, x, parameterTypes.get(0), parameterTypes.get(1));
    }

    /**
     * Generates the type name for an {@link ImmutableMap} with the specified implementation class,
     * key type, and value type.
     *
     * @param typeClass       the {@link ImmutableMap} implementation class
     * @param keyTypeName     the name of the key type
     * @param valueTypeName   the name of the value type
     * @param isDeclaringName {@code true} to use declaring names (simple class names),
     *                        {@code false} to use regular names (canonical class names)
     * @return the formatted type name string
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String keyTypeName, final String valueTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        return MapType.resolvedName(typeClass, TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName), isDeclaringName);
    }
}
