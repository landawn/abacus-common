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
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ImmutableList;

/**
 * Type handler for {@link ImmutableList} objects.
 * This class provides serialization and deserialization for {@code ImmutableList} instances,
 * delegating most operations to the underlying {@link List} type handler while ensuring immutability.
 *
 * @param <E> the element type of the immutable list
 * @see ImmutableList
 */
@SuppressWarnings("java:S2160")
public class ImmutableListType<E> extends AbstractType<ImmutableList<E>> {

    private final String declaringName;

    private final Class<ImmutableList<E>> typeClass;

    private final List<Type<?>> parameterTypes;

    private final Type<E> elementType;

    private final Type<List<E>> listType;

    /**
     * Package-private constructor for ImmutableListType.
     * This constructor is called by the TypeFactory to create ImmutableList&lt;E&gt; type instances.
     *
     * @param parameterTypeName the name of the element type parameter
     * @throws IllegalArgumentException if a supplied type name is {@code null}, blank, or structurally invalid.
     */
    ImmutableListType(final String parameterTypeName) throws IllegalArgumentException {
        this(TypeFactory.getType(parameterTypeName), parameterTypeName);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    ImmutableListType(final Type<E> element, final String requestedName) {
        super(CollectionType.resolvedName(ImmutableList.class, element, false));

        typeClass = (Class) ImmutableList.class;
        declaringName = CollectionType.resolvedName(ImmutableList.class, element, true);
        elementType = element;
        parameterTypes = List.of(elementType);
        listType = (Type) CollectionType.readType(List.class, element, requestedName);
    }

    /**
     * Returns the declaring name of this immutable list type.
     * The declaring name represents the type in a simplified format suitable for type declarations,
     * using simple class names rather than fully qualified names.
     *
     * @return the declaring name of this type (e.g., "ImmutableList&lt;String&gt;")
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the ImmutableList type handled by this type handler.
     *
     * @return the Class object for ImmutableList
     */
    @Override
    public Class<ImmutableList<E>> javaType() {
        return typeClass;
    }

    /**
     * Returns the type handler for the elements contained in this immutable list.
     *
     * @return the Type instance representing the element type of this immutable list
     */
    @Override
    public Type<E> elementType() {
        return elementType;
    }

    /**
     * Returns an immutable list containing the parameter types of this generic immutable list type.
     * For immutable list types, this list contains a single element representing the element type.
     *
     * @return an immutable list containing the element type as the only parameter type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type represents a List or its subtype.
     * ImmutableList is considered a list type.
     *
     * @return {@code true}, as ImmutableList is a list type
     */
    @Override
    public boolean isList() {
        return true;
    }

    /**
     * Indicates whether this type represents a Collection or its subtype.
     * ImmutableList is a collection type.
     *
     * @return {@code true}, as ImmutableList is a collection type
     */
    @Override
    public boolean isCollection() {
        return true;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     * ImmutableList types are always parameterized with an element type.
     *
     * @return {@code true}, as ImmutableList is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Checks whether this immutable list type is directly serializable by the type system.
     * The immutable list is considered serializable if the underlying {@code List} type is serializable.
     *
     * @return {@code true} if the underlying list type is serializable, {@code false} otherwise
     */
    @Override
    public boolean isSerializable() {
        return listType.isSerializable();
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
     * Returns the serialization type category for this immutable list.
     * Delegates to the underlying list type for serialization categorization.
     *
     * @return {@link SerializationType#SERIALIZABLE} if the underlying list type is serializable,
     *         or {@link SerializationType#COLLECTION} otherwise
     */
    @Override
    public SerializationType serializationType() {
        return isSerializable() ? SerializationType.SERIALIZABLE : SerializationType.COLLECTION;
    }

    /**
     * Serializes an {@link ImmutableList} to its string representation by delegating to the
     * underlying list type handler.
     *
     * @param x the immutable list to serialize; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @throws RuntimeException if a contained value is incompatible with its declared type or its type handler fails to produce a string.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final ImmutableList<E> x) throws RuntimeException {
        return listType.stringOf(x);
    }

    /**
     * Deserializes a string into an {@link ImmutableList} instance.
     * First deserializes to a mutable list via the underlying list type handler,
     * then wraps it in an {@link ImmutableList}.
     *
     * @param str the string to parse; may be {@code null} or blank
     * @return an {@link ImmutableList} containing the parsed elements (the shared empty instance for {@code "[]"}),
     *         or {@code null} if {@code str} is {@code null} or blank
     * @throws RuntimeException if parsing the array or converting a contained value using the declared element type fails.
     * @see #valueOf(Object)
     * @see #stringOf(ImmutableList)
     */
    @MayReturnNull
    @Override
    public ImmutableList<E> valueOf(final String str) throws RuntimeException {
        if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return ImmutableList.empty();
        }

        final List<E> list = listType.valueOf(str);

        return list == null ? null : ImmutableList.wrap(list);
    }

    /**
     * Appends the elements in iteration order as display text, such as {@code [a, b]}.
     * A null list or element appears as the literal {@code null}. For a serialized
     * representation, see {@link #stringOf(ImmutableList)}.
     *
     * <p>For a non-null list, the underlying list handler flushes any temporary buffer it creates.
     * The caller retains ownership of the destination.</p>
     *
     * @param writer the destination
     * @param x the immutable list to append, possibly {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if an element is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable writer, final ImmutableList<E> x) throws NullPointerException, IOException, RuntimeException {
        listType.appendTo(writer, x);
    }

    /**
     * Writes the immutable list in iteration order using its underlying list handler.
     * The handler preserves duplicate elements.
     * See {@link CollectionType#serializeTo(CharacterWriter, java.util.Collection, JsonXmlSerConfig)}
     * for the treatment of structured elements and nulls.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x the immutable list to write; may be {@code null}
     * @param config the serialization configuration to use; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a contained value is incompatible with its declared type or its selected type handler fails while writing it.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final ImmutableList<E> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        listType.serializeTo(writer, x, config);
    }

    // Delegate raw-JSON writes to listType so CollectionType's cycle tracking and XML present-null checks apply.
    @Override
    void writeRawJson(final BufferedJsonWriter writer, final ImmutableList<E> x, final JsonSerConfig config) throws IOException {
        if (listType instanceof AbstractType<List<E>> builtin) {
            builtin.writeRawJson(writer, x, config);
        } else {
            writer.write(listType.stringOf(x));
        }
    }

    /**
     * Generates a type name string for an ImmutableList type with the specified element type.
     * The format depends on whether a declaring name (simplified) or full name is requested.
     *
     * @param typeClass the ImmutableList class
     * @param parameterTypeName the name of the element type
     * @param isDeclaringName {@code true} to generate a declaring name with simple class names, {@code false} for fully qualified names
     * @return the formatted type name (e.g., "ImmutableList&lt;String&gt;" or "com.landawn.abacus.util.ImmutableList&lt;String&gt;")
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String parameterTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        return CollectionType.resolvedName(typeClass, TypeFactory.getType(parameterTypeName), isDeclaringName);
    }
}
