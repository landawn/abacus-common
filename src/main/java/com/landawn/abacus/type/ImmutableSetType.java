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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NavigableSet;
import java.util.Set;
import java.util.SortedSet;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ImmutableNavigableSet;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.ImmutableSortedSet;

/**
 * Type handler for {@link ImmutableSet} objects.
 * This class provides serialization and deserialization for {@code ImmutableSet} instances,
 * delegating most operations to the underlying {@link Set} type handler while ensuring immutability.
 *
 * @param <E> the element type of the immutable set
 * @see ImmutableSet
 */
@SuppressWarnings("java:S2160")
public class ImmutableSetType<E> extends AbstractType<ImmutableSet<E>> {

    private final String declaringName;

    private final Class<ImmutableSet<E>> typeClass;

    private final List<Type<?>> parameterTypes;

    private final Type<E> elementType;

    private final Type<Set<E>> setType;

    /**
     * Package-private constructor for ImmutableSetType.
     * This constructor is called by the TypeFactory to create ImmutableSet&lt;E&gt; type instances.
     *
     * @param parameterTypeName the name of the element type parameter
     * @throws IllegalArgumentException if {@code parameterTypeName} is {@code null}, blank, or structurally invalid.
     */
    ImmutableSetType(final String parameterTypeName) throws IllegalArgumentException {
        this(ImmutableSet.class, parameterTypeName);
    }

    /**
     * Package-private constructor for ImmutableSetType with an explicit target class.
     * Sorted/navigable subclasses are routed here by the TypeFactory and must produce the declared
     * subtype from {@link #valueOf(String)}.
     *
     * @param typeClass the concrete ImmutableSet (sub)class this handler produces
     * @param parameterTypeName the name of the element type parameter
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    ImmutableSetType(final Class<?> typeClass, final String parameterTypeName) throws IllegalArgumentException {
        this(typeClass, TypeFactory.getType(parameterTypeName), parameterTypeName);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    ImmutableSetType(final Class<?> typeClass, final Type<E> element, final String requestedName) {
        super(CollectionType.resolvedName(typeClass, element, false));

        this.typeClass = (Class) typeClass;
        declaringName = CollectionType.resolvedName(typeClass, element, true);
        elementType = element;
        parameterTypes = List.of(elementType);

        // Preserve JSON array encounter order for plain ImmutableSet, matching ImmutableSet.of/copyOf/builder.
        final Class<?> target = ImmutableNavigableSet.class.isAssignableFrom(typeClass) ? NavigableSet.class
                : ImmutableSortedSet.class.isAssignableFrom(typeClass) ? SortedSet.class : LinkedHashSet.class;
        setType = (Type) CollectionType.readType(target, element, requestedName);
    }

    /**
     * Returns the declaring name of this immutable set type.
     * The declaring name represents the type in a simplified format suitable for type declarations,
     * using simple class names rather than fully qualified names.
     *
     * @return the declaring name of this type (e.g., "ImmutableSet&lt;String&gt;")
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the ImmutableSet type handled by this type handler.
     *
     * @return the Class object for ImmutableSet
     */
    @Override
    public Class<ImmutableSet<E>> javaType() {
        return typeClass;
    }

    /**
     * Returns the type handler for the elements contained in this immutable set.
     *
     * @return the Type instance representing the element type of this immutable set
     */
    @Override
    public Type<E> elementType() {
        return elementType;
    }

    /**
     * Returns an immutable list containing the parameter types of this generic immutable set type.
     * For immutable set types, this list contains a single element representing the element type.
     *
     * @return an immutable list containing the element type as the only parameter type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type represents a Set or its subtype.
     * ImmutableSet is considered a set type.
     *
     * @return {@code true}, as ImmutableSet is a set type
     */
    @Override
    public boolean isSet() {
        return true;
    }

    /**
     * Indicates whether this type represents a Collection or its subtype.
     * ImmutableSet is a collection type.
     *
     * @return {@code true}, as ImmutableSet is a collection type
     */
    @Override
    public boolean isCollection() {
        return true;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     * ImmutableSet types are always parameterized with an element type.
     *
     * @return {@code true}, as ImmutableSet is a generic type
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Checks whether this immutable set type is directly serializable by the type system.
     * The immutable set is considered serializable if the underlying {@code Set} type is serializable.
     *
     * @return {@code true} if the underlying set type is serializable, {@code false} otherwise
     */
    @Override
    public boolean isSerializable() {
        return setType.isSerializable();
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
     * Returns the serialization type category for this immutable set.
     * Delegates to the underlying set type for serialization categorization.
     *
     * @return {@link SerializationType#SERIALIZABLE} if the underlying set type is serializable,
     *         or {@link SerializationType#COLLECTION} otherwise
     */
    @Override
    public SerializationType serializationType() {
        return isSerializable() ? SerializationType.SERIALIZABLE : SerializationType.COLLECTION;
    }

    /**
     * Serializes an {@link ImmutableSet} to its string representation by delegating to the
     * underlying set type handler.
     *
     * @param x the immutable set to serialize; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @throws RuntimeException if a contained value is incompatible with its declared type or its type handler fails to produce a string.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final ImmutableSet<E> x) throws RuntimeException {
        return setType.stringOf(x);
    }

    /**
     * Deserializes a string into an {@link ImmutableSet} instance.
     * First deserializes to a mutable set via the underlying set type handler,
     * then wraps it in an {@link ImmutableSet}. When this handler was created for a
     * sorted or navigable subtype, the declared subtype is produced instead: an
     * {@link ImmutableNavigableSet} or {@link ImmutableSortedSet} wrapping the parsed elements.
     *
     * @param str the string to parse; may be {@code null} or blank
     * @return an {@link ImmutableSet} (or the declared sorted/navigable subtype) containing the parsed elements (the shared
     *         empty instance for {@code "[]"}),
     *         or {@code null} if {@code str} is {@code null} or blank
     * @throws RuntimeException if the declared element type rejects the non-null input during conversion.
     * @throws ClassCastException if a sorted-set target receives elements that are not mutually comparable.
     * @throws NullPointerException if a sorted-set target receives a null element that its comparator does not support.
     * @see #valueOf(Object)
     * @see #stringOf(ImmutableSet)
     */
    @MayReturnNull
    @Override
    public ImmutableSet<E> valueOf(final String str) throws RuntimeException, ClassCastException, NullPointerException {
        if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            if (ImmutableNavigableSet.class.isAssignableFrom(typeClass)) {
                return ImmutableNavigableSet.empty();
            } else if (ImmutableSortedSet.class.isAssignableFrom(typeClass)) {
                return ImmutableSortedSet.empty();
            }

            return ImmutableSet.empty();
        }

        final Set<E> set = setType.valueOf(str);

        if (set == null) {
            return null;
        }

        // Sorted/navigable subclasses route here too (TypeFactory dispatches on assignability):
        // produce the declared subtype instead of a plain ImmutableSet (ClassCastException).
        if (ImmutableNavigableSet.class.isAssignableFrom(typeClass)) {
            return set.isEmpty() ? ImmutableNavigableSet.empty() : ImmutableNavigableSet.wrap((java.util.NavigableSet<E>) set);
        } else if (ImmutableSortedSet.class.isAssignableFrom(typeClass)) {
            return set.isEmpty() ? ImmutableSortedSet.empty() : ImmutableSortedSet.wrap((java.util.SortedSet<E>) set);
        }

        return set.isEmpty() ? ImmutableSet.empty() : ImmutableSet.wrap(set);
    }

    /**
     * Appends the elements in iteration order as display text, such as {@code [a, b]}.
     * A null set or element appears as the literal {@code null}. For a serialized
     * representation, see {@link #stringOf(ImmutableSet)}.
     *
     * <p>For a non-null set, the underlying set handler flushes any temporary buffer it creates.
     * The caller retains ownership of the destination.</p>
     *
     * @param writer the destination
     * @param x the immutable set to append, possibly {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing or flushing the temporary buffer fails
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws RuntimeException if an element is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable writer, final ImmutableSet<E> x) throws NullPointerException, IOException, RuntimeException {
        setType.appendTo(writer, x);
    }

    /**
     * Writes the immutable set in iteration order using its underlying set handler.
     * A sorted or navigable set uses its declared element order.
     * See {@link CollectionType#serializeTo(CharacterWriter, java.util.Collection, JsonXmlSerConfig)}
     * for the treatment of structured elements and nulls.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x the immutable set to write; may be {@code null}
     * @param config the serialization configuration to use; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws RuntimeException if a contained value is incompatible with its declared type or its selected type handler fails while writing it.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final ImmutableSet<E> x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        setType.serializeTo(writer, x, config);
    }

    // Delegate raw-JSON writes to setType so CollectionType's cycle tracking and XML present-null checks apply.
    @Override
    void writeRawJson(final BufferedJsonWriter writer, final ImmutableSet<E> x, final JsonSerConfig config) throws IOException {
        if (setType instanceof AbstractType<Set<E>> builtin) {
            builtin.writeRawJson(writer, x, config);
        } else {
            writer.write(setType.stringOf(x));
        }
    }

    /**
     * Generates a type name string for an ImmutableSet type with the specified element type.
     * The format depends on whether a declaring name (simplified) or full name is requested.
     *
     * @param typeClass the ImmutableSet class
     * @param parameterTypeName the name of the element type
     * @param isDeclaringName {@code true} to generate a declaring name with simple class names, {@code false} for fully qualified names
     * @return the formatted type name (e.g., "ImmutableSet&lt;String&gt;" or "com.landawn.abacus.util.ImmutableSet&lt;String&gt;")
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String parameterTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        return CollectionType.resolvedName(typeClass, TypeFactory.getType(parameterTypeName), isDeclaringName);
    }
}
