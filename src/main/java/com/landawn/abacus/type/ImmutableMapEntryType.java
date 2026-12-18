/*
 * Copyright (C) 2020 HaiYang Li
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
import java.util.List;
import java.util.Map;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ImmutableEntry;

/**
 * Type handler for immutable {@link java.util.Map.Entry} objects.
 * This class provides serialization and deserialization for {@link AbstractMap.SimpleImmutableEntry}
 * instances (immutable key-value pairs). Entries are serialized as single-entry JSON objects.
 *
 * @param <K> the key type
 * @param <V> the value type
 * @see AbstractMap.SimpleImmutableEntry
 */
@SuppressWarnings("java:S2160")
public class ImmutableMapEntryType<K, V> extends AbstractType<AbstractMap.SimpleImmutableEntry<K, V>> {

    /** The base type name for immutable map entries, equal to {@code "Map.ImmutableEntry"}. */
    static final String MAP_IMMUTABLE_ENTRY = "Map.ImmutableEntry";

    private final String declaringName;

    private final Type<K> keyType;

    private final Type<V> valueType;

    private final List<Type<?>> parameterTypes;

    private final JsonDeserConfig jdc;

    /**
     * Package-private constructor for ImmutableMapEntryType.
     * This constructor is called by the TypeFactory to create
     * {@code Map.ImmutableEntry<K, V>} type instances.
     *
     * @param keyTypeName the name of the key type parameter
     * @param valueTypeName the name of the value type parameter
     * @throws IllegalArgumentException if {@code keyTypeName} or {@code valueTypeName} is {@code null}, blank, or
     *         structurally invalid.
     */
    ImmutableMapEntryType(final String keyTypeName, final String valueTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName));
    }

    ImmutableMapEntryType(final Type<K> key, final Type<V> value) {
        super(MapType.resolvedName(MAP_IMMUTABLE_ENTRY, key, value, false));

        declaringName = MapType.resolvedName(MAP_IMMUTABLE_ENTRY, key, value, true);
        keyType = key;
        valueType = value;
        parameterTypes = List.of(keyType, valueType);
        jdc = JsonDeserConfig.create().setMapKeyType(keyType).setMapValueType(valueType);
    }

    /**
     * Returns the declaring name of this immutable map entry type.
     * The declaring name represents the type in a simplified format suitable for type declarations.
     *
     * @return the declaring name of this type (e.g., "Map.ImmutableEntry&lt;String, Integer&gt;")
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the SimpleImmutableEntry type handled by this type handler.
     *
     * @return the Class object for AbstractMap.SimpleImmutableEntry
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public Class<AbstractMap.SimpleImmutableEntry<K, V>> javaType() {
        return (Class) AbstractMap.SimpleImmutableEntry.class;
    }

    /**
     * Returns an immutable list containing the parameter types of this generic map entry type.
     * The list always contains exactly two elements: the key type at index 0 and the value type at index 1.
     *
     * @return an immutable two-element list containing the key type and the value type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     * ImmutableMapEntry types are always parameterized with key and value types.
     *
     * @return {@code true}, as {@code Map.ImmutableEntry} is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Indicates whether values of this type are immutable.
     * An {@link AbstractMap.SimpleImmutableEntry} cannot be modified after construction - its key and value fields
     * are {@code final} and {@link AbstractMap.SimpleImmutableEntry#setValue(Object) setValue} always throws - so
     * its values are immutable by construction. As with the other immutable handlers, this describes the entry
     * itself; it makes no promise about the key and value objects it holds.
     *
     * @return {@code true}, always
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Serializes an immutable map entry to its JSON string representation as a single-entry object
     * (e.g., {@code {"age": 25}}).
     * The declared key and value handlers also apply to this text form. For example,
     * {@code Map.ImmutableEntry<String, Base64Encoded>} writes a Base64 string for the value.
     * A slot declared as {@code Object} uses the runtime type of its contents. For compatibility,
     * this method also uses the runtime handler for a raw entry slot incompatible with the declaration.
     *
     * @param x the immutable map entry to serialize; may be {@code null}
     * @return the JSON string, or {@code null} if {@code x} is {@code null}
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final AbstractMap.SimpleImmutableEntry<K, V> x) throws RuntimeException {
        return MapEntryType.stringOfEntry(x, keyType, valueType);
    }

    /**
     * Deserializes a JSON string into an immutable map entry instance.
     * The string must be a single-entry JSON object (e.g., {@code {"age":25}}).
     * Returns {@code null} for empty strings or the empty JSON object ({@code "{}"}).
     *
     * @param str the JSON string to parse; may be {@code null}, empty, blank, or {@code "{}"}
     * @return a new immutable map entry, or {@code null} if the input is {@code null}, empty, blank, or {@code "{}"}
     * @throws IllegalArgumentException if the JSON object contains more than one entry.
     * @throws ParsingException if {@code str} is not a JSON object: a JSON array, a
     *         bare scalar and trailing content after the object are all reported this way
     * @throws RuntimeException if a key or value cannot be converted to the declared key/value type (for example
     *         {@code NumberFormatException} for a non-numeric value in a {@code Map.ImmutableEntry<String, Integer>}).
     *         A duplicate key is not detected: the last value wins.
     * @see #valueOf(Object)
     * @see #stringOf(AbstractMap.SimpleImmutableEntry)
     */
    @MayReturnNull
    @Override
    public AbstractMap.SimpleImmutableEntry<K, V> valueOf(final String str) throws IllegalArgumentException, ParsingException, RuntimeException {
        final Map.Entry<K, V> entry = MapEntryType.readEntry(str, jdc, MAP_IMMUTABLE_ENTRY);
        return entry == null ? null : ImmutableEntry.copyOf(entry);
    }

    /**
     * Appends a human-readable entry such as {@code {age:25}}, or the literal {@code null} for a null entry.
     * Each part uses its declared type handler. A non-null key or value declared as {@code Object} uses
     * its runtime type's handler, so nested maps and collections keep their usual plain-text form.
     *
     * <p>The entry delimiters add no JSON or XML quoting. For configured serialization use
     * {@link #serializeTo(CharacterWriter, AbstractMap.SimpleImmutableEntry, JsonXmlSerConfig)}. For the serialized string form,
     * see {@link #stringOf(AbstractMap.SimpleImmutableEntry)} and {@link #valueOf(String)}.</p>
     *
     * <p>When appending a non-null entry to an unbuffered {@link java.io.Writer}, this method flushes
     * its temporary buffer before returning. The caller retains ownership of the destination.</p>
     *
     * @param appendable the destination
     * @param x the entry to append, possibly {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if a key or value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final AbstractMap.SimpleImmutableEntry<K, V> x)
            throws NullPointerException, IOException, RuntimeException {
        MapEntryType.appendEntry(appendable, x, keyType, valueType);
    }

    /**
     * Writes a single-entry object such as {@code {"age":25}}, or the literal {@code null}
     * for a null entry. A non-null key or value declared as {@code Object} uses its runtime handler.
     *
     * <p>The same {@link MapEntryType#serializeTo(CharacterWriter, Map.Entry, JsonXmlSerConfig)
     * map entry rules} apply to key quoting and escaping, date and numeric formats, nested
     * structures and circular references. The writer omits the space after the colon used by
     * {@link #stringOf(AbstractMap.SimpleImmutableEntry)}.</p>
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x the immutable map entry to write; may be {@code null}
     * @param config the serialization configuration to use; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the entry delimiters, key, value or null literal to {@code writer} fails
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final AbstractMap.SimpleImmutableEntry<K, V> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        MapEntryType.serializeEntry(writer, x, keyType, valueType, config, false);
    }

    /**
     * Generates a type name string for an immutable map entry type with the specified key and value types.
     * The format depends on whether a declaring name (simplified) or full name is requested.
     *
     * @param keyTypeName the name of the key type
     * @param valueTypeName the name of the value type
     * @param isDeclaringName {@code true} to generate a declaring name with simple type names, {@code false} for fully qualified names
     * @return the formatted type name (e.g., "Map.ImmutableEntry&lt;String, Integer&gt;")
     * @throws IllegalArgumentException if {@code keyTypeName} or {@code valueTypeName} is {@code null}, blank, or
     *         structurally invalid.
     */
    protected static String getTypeName(final String keyTypeName, final String valueTypeName, final boolean isDeclaringName) throws IllegalArgumentException {
        return MapType.resolvedName(MAP_IMMUTABLE_ENTRY, TypeFactory.getType(keyTypeName), TypeFactory.getType(valueTypeName), isDeclaringName);
    }
}
