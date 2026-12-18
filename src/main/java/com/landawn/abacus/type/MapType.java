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

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Immutable;
import com.landawn.abacus.util.ImmutableBiMap;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.Map} objects with generic key and value types.
 * This class handles serialization and deserialization of {@code Map} instances,
 * converting them to and from their JSON object representation.
 *
 * <p>Spring's {@code MultiValueMap<K, V>} uses {@code K} and {@code V} in type names and exposes
 * {@code List<V>} as the map value. A subclass may fix or reorder these arguments.
 * Use a {@code TypeReference} to specify Java type arguments for such a subclass.
 * An explicit type name uses the inherited slots in {@code <K, V>} order.</p>
 *
 * @param <K> the key type
 * @param <V> the value type
 * @param <T> the specific Map implementation type
 */
@SuppressWarnings("java:S2160")
public class MapType<K, V, T extends Map<K, V>> extends AbstractType<T> {

    private static final Class<?> GUAVA_IMMUTABLE_MAP_CLASS;

    static {
        Class<?> guavaImmutableMapClass = null;

        try {
            guavaImmutableMapClass = Class.forName("com.google.common.collect.ImmutableMap");
        } catch (final ClassNotFoundException | LinkageError e) {
            // Guava is optional on the classpath.
        }

        GUAVA_IMMUTABLE_MAP_CLASS = guavaImmutableMapClass;
    }

    private final String declaringName;

    private final Class<T> typeClass;

    private final List<Type<?>> parameterTypes;

    /** Whether {@link #typeClass} is a Spring {@code MultiValueMap}, whose second parameter type is stored as {@code List<V>}. */
    private final boolean springMultiValueMap;

    private final boolean isImmutable;

    final boolean inheritedParameters;

    /**
     * Package-private constructor for {@code MapType}.
     * This constructor is called by the {@code TypeFactory} to create
     * {@code Map<K, V>} type instances for the given implementation class.
     *
     * @param typeClass the concrete {@code Map} implementation class to handle
     * @param keyTypeName the name of the key type parameter
     * @param valueTypeName the name of the value type parameter
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    MapType(final Class<T> typeClass, final String keyTypeName, final String valueTypeName) throws IllegalArgumentException {
        this(typeClass, TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName), valueTypeName, false);
    }

    // Preserve the inherited handlers themselves. Their display names include resolved
    // parameters, which would make a bare class look like an explicit conversion target.
    MapType(final Class<T> typeClass, final Type<?> keyType, final Type<?> valueType, final String requestedValueTypeName, final boolean inherited) {
        super(resolvedName(typeClass, keyType, valueType, false));

        declaringName = resolvedName(typeClass.isInterface() ? typeClass : Map.class, keyType, valueType, true);

        this.typeClass = typeClass;
        inheritedParameters = inherited;
        springMultiValueMap = InternalUtil.mapParameterSource(typeClass) != Map.class;

        if (springMultiValueMap) {
            // Spring declares V but exposes List<V> in the Map view.
            final Type<?> values = CollectionType.readType(List.class, valueType, requestedValueTypeName);
            parameterTypes = List.of(keyType, values);
        } else {
            parameterTypes = List.of(keyType, valueType);
        }

        isImmutable = Immutable.class.isAssignableFrom(this.typeClass)
                || (GUAVA_IMMUTABLE_MAP_CLASS != null && GUAVA_IMMUTABLE_MAP_CLASS.isAssignableFrom(this.typeClass));
    }

    /**
     * Returns whether this handler describes a Spring {@code MultiValueMap}. Its {@link #parameterTypes()} are
     * {@code [K, List<V>]} (the map's value type), while the Java declaration's type arguments are {@code <K, V>}.
     *
     * @return {@code true} for a Spring {@code MultiValueMap} type
     */
    boolean isSpringMultiValueMap() {
        return springMultiValueMap;
    }

    /**
     * Returns the declaring name of this {@code Map} type.
     * The declaring name uses simple (non-fully-qualified) class names; for concrete
     * implementation classes it is rendered using the {@code Map} interface (e.g., a
     * {@code LinkedHashMap} type yields {@code "Map<KeyDeclaringName, ValueDeclaringName>"}).
     * Map interfaces (e.g., {@code SortedMap}) keep their own simple name.
     *
     * @return the declaring name in the format {@code "MapInterface<KeyDeclaringName, ValueDeclaringName>"}
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the {@link Class} object representing the specific {@link java.util.Map} implementation type.
     *
     * @return the class of the concrete {@code Map} implementation backing this type (e.g., {@code LinkedHashMap.class})
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the parameter types for this generic {@code Map} type.
     * The list always contains exactly two elements: the declared key type at index 0 and the value type at index 1.
     * For Spring's {@code MultiValueMap<K, V>}, the second parameter is {@code List<V>}, matching
     * the map's internal {@code Map<K, List<V>>} structure.
     *
     * @return an immutable two-element list containing the key type and the value type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type represents a {@link java.util.Map}.
     * Always returns {@code true} for {@code MapType}.
     *
     * @return {@code true}
     */
    @Override
    public boolean isMap() {
        return true;
    }

    /**
     * Indicates whether maps handled by this type are immutable (e.g., {@link ImmutableBiMap}
     * or Guava {@code ImmutableMap} subtypes).
     *
     * @return {@code true} if {@link #javaType()} is a known immutable map type, {@code false} otherwise
     */
    @Override
    public boolean isImmutable() {
        return isImmutable;
    }

    /**
     * Indicates whether this is a parameterized type.
     * Always returns {@code true} because {@code Map} is parameterized with key and value types.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether instances of this type support direct scalar serialization.
     * {@code Map} objects are converted to/from JSON string form rather than using
     * direct scalar serialization.
     *
     * @return {@code false}
     */
    @Override
    public boolean isSerializable() {
        return false;
    }

    /**
     * Returns the serialization type category for {@code Map}.
     * This value informs the serialization framework how to handle {@code Map} instances.
     *
     * @return {@link SerializationType#MAP}
     */
    @Override
    public SerializationType serializationType() {
        return SerializationType.MAP;
    }

    /**
     * Converts a {@link java.util.Map} object to its JSON string representation.
     * An empty map is represented as {@code "{}"}.
     * Declared key and value handlers, such as {@code BooleanChar} and {@code Base64Encoded},
     * apply to matching values, including those in nested maps and lists. Open {@code Object}
     * slots, incompatible raw values and more specific bean subclasses use their runtime handlers.
     *
     * <p>A {@code null} key is written as the quoted string {@code "null"} (JSON object keys must be strings). Reading
     * that text back yields the String key {@code "null"} when the key type is {@code String}, and follows the selected key handler's conversion of {@code "null"} for other key types (which may fail).
     * A null key therefore is not guaranteed to round-trip. An unquoted {@code null} key in the input
     * text (e.g. {@code {null: 1}}) is parsed directly as a null key, if the target map permits it.</p>
     *
     * @param x the {@code Map} object to convert, may be {@code null}
     * @return the map's JSON representation, or {@code null} if {@code x} is {@code null}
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
     * Parses a JSON string to create a {@link java.util.Map} object of the appropriate implementation type.
     * The Spring {@code MultiValueMap} interface defaults to {@code LinkedMultiValueMap} when available.
     * A supplier registered for the interface takes precedence.
     * Handles the following cases:
     * <ul>
     *   <li>{@code null} or blank string — returns {@code null}</li>
     *   <li>{@code "{}"} — returns an empty {@code Map} of the appropriate implementation type</li>
     *   <li>Any other valid JSON object string — deserializes into a populated {@code Map}</li>
     * </ul>
     *
     * @param str the JSON string to parse, may be {@code null} or blank
     * @return the parsed {@code Map} object, or {@code null} if the input is {@code null} or blank
     * @throws ParsingException if {@code str} is not a well-formed JSON object text
     * @throws IllegalArgumentException if the map class cannot be instantiated (an interface without a known implementation, an abstract class, or a
     *         class without an accessible no-arg constructor)
     * @throws NumberFormatException if a key in the text cannot be converted to a numeric declared key type; a JSON array text such as {@code "[]"}
     *         is read as one key, so it fails this way for {@code Map<Integer, String>} and as a {@code ParsingException} for {@code Map<String,
     *         Integer>}
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Map)
     */
    @MayReturnNull
    @Override
    public T valueOf(final String str) throws ParsingException, IllegalArgumentException, NumberFormatException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if ("{}".equals(str) && !EnumMap.class.isAssignableFrom(typeClass) && !ImmutableBiMap.class.isAssignableFrom(typeClass)
                && !typeClass.isAnonymousClass()) {
            // Delegate EnumMap (N.newMap falls back to HashMap), ImmutableBiMap (N.newMap throws while jsonParser
            // returns ImmutableBiMap.empty()), and anonymous classes (rejected by N.newMap) to jsonParser.
            // Also check isInstance because N.newMap returns a mutable fallback for ImmutableMap/ImmutableSortedMap.
            final Map<?, ?> result = N.newMap(typeClass);
            if (typeClass.isInstance(result)) {
                return (T) result;
            }
        }

        // A raw class can supply inherited slots, including List<Object> for a
        // MultiValueMap. Such defaults would win over configured handler hints.
        return Utils.Json.PARSER.deserialize(str, this);
    }

    /**
     * Appends the map as display text, for example {@code {k:{a:1}}}.
     * A null map, key or value appears as the literal {@code null}.
     *
     * <p>Each key or value uses its declared handler. A non-null key or value declared as
     * {@code Object} uses the handler for its runtime class. This keeps nested maps,
     * collections and arrays in their plain text form.
     * For a serialized representation, see {@link #stringOf(Map)}.</p>
     *
     * <p>When appending a non-null map to an unbuffered {@link java.io.Writer},
     * this method flushes its temporary buffer before returning. The caller retains
     * ownership of the destination.</p>
     *
     * @param appendable the target to write to
     * @param x the {@code Map} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException, RuntimeException {
        appendMap(appendable, x, parameterTypes.get(0), parameterTypes.get(1));
    }

    static <K, V> void appendMap(final Appendable appendable, final Map<K, V> x, final Type<?> keyType, final Type<?> valueType) throws IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
            return;
        }

        AbstractTupleType.enterAppendContainer(x);
        try {
            appendEntries(appendable, x, keyType, valueType);
        } finally {
            AbstractTupleType.exitAppendContainer(x);
        }
    }

    private static <K, V> void appendEntries(final Appendable appendable, final Map<K, V> x, final Type<?> keyType, final Type<?> valueType)
            throws IOException {
        if (appendable instanceof Writer writer) {
            final BufferedWriter bw = Utils.appendWriter(writer);
            Throwable failure = null;

            try {
                bw.write(SK._BRACE_L);

                boolean hasPrevious = false;
                for (final Map.Entry<K, V> entry : x.entrySet()) {
                    if (hasPrevious) {
                        bw.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                    }
                    hasPrevious = true;

                    final K key = entry.getKey();
                    if (key == null) {
                        bw.write(NULL_CHAR_ARRAY);
                    } else {
                        AbstractTupleType.appendElement(bw, keyType, key);
                    }

                    bw.write(SK._COLON);

                    final V value = entry.getValue();
                    if (value == null) {
                        bw.write(NULL_CHAR_ARRAY);
                    } else {
                        AbstractTupleType.appendElement(bw, valueType, value);
                    }
                }

                bw.write(SK._BRACE_R);
            } catch (final IOException | RuntimeException | Error e) {
                failure = e;
                throw e;
            } finally {
                if (bw != writer) {
                    Utils.recycle(bw, failure);
                }
            }
        } else {
            appendable.append(SK._BRACE_L);

            boolean hasPrevious = false;
            for (final Map.Entry<K, V> entry : x.entrySet()) {
                if (hasPrevious) {
                    appendable.append(ELEMENT_SEPARATOR);
                }
                hasPrevious = true;

                final K key = entry.getKey();
                if (key == null) {
                    appendable.append(NULL_STRING);
                } else {
                    AbstractTupleType.appendElement(appendable, keyType, key);
                }

                appendable.append(SK._COLON);

                final V value = entry.getValue();
                if (value == null) {
                    appendable.append(NULL_STRING);
                } else {
                    AbstractTupleType.appendElement(appendable, valueType, value);
                }
            }

            appendable.append(SK._BRACE_R);
        }
    }

    /**
     * Generates the type name for a {@code Map} with the specified implementation class, key, and value types.
     *
     * @param typeClass the Map implementation class
     * @param keyTypeName the name of the key type
     * @param valueTypeName the name of the value type
     * @param isDeclaringName {@code true} to use declaring (simple) names; {@code false} for canonical names
     * @return the formatted type name string, e.g. {@code "Map<String, Integer>"}
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String keyTypeName, final String valueTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        return resolvedName(typeClass, TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName), isDeclaringName);
    }

    static String resolvedName(final Class<?> type, final Type<?> key, final Type<?> value, final boolean declaring) {
        return resolvedName(declaring ? ClassUtil.getSimpleClassName(type) : ClassUtil.getCanonicalClassName(type), key, value, declaring);
    }

    static String resolvedName(final String prefix, final Type<?> key, final Type<?> value, final boolean declaring) {
        return declaring ? prefix + SK.LESS_THAN + key.declaringName() + SK.COMMA_SPACE + value.declaringName() + SK.GREATER_THAN
                : prefix + SK.LESS_THAN + key.name() + SK.COMMA_SPACE + value.name() + SK.GREATER_THAN;
    }
}
