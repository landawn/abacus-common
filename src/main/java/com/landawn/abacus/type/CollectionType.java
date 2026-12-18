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
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Immutable;
import com.landawn.abacus.util.ImmutableCollection;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * Type handler for {@link Collection} implementations, including {@link List}, {@link Set},
 * {@link Queue}, and their concrete subtypes.
 *
 * <p>Instances are created by the {@code TypeFactory} for parameterized collection type names such as
 * {@code "List<String>"} or {@code "Set<Integer>"}. The handler converts between collection objects and
 * their JSON array string representations, preserving generic element-type information for proper
 * serialization and deserialization.</p>
 *
 * <p>Example:</p>
 * <pre>{@code
 * // Obtain a typed handler
 * Type<List<String>> listType = TypeFactory.getType("List<String>");
 *
 * // Serialize
 * List<String> names = N.asList("Alice", "Bob", "Charlie");
 * String json = listType.stringOf(names);  // ["Alice", "Bob", "Charlie"]
 *
 * // Deserialize
 * List<String> parsed = listType.valueOf("[\"Alice\", \"Bob\", \"Charlie\"]");
 * }</pre>
 *
 * @param <E> the element type of the collection
 * @param <T> the concrete collection type (must extend {@link Collection}{@code <E>})
 */
@SuppressWarnings("java:S2160")
public class CollectionType<E, T extends Collection<E>> extends AbstractType<T> {

    private static final Class<?> GUAVA_IMMUTABLE_COLLECTION_CLASS;

    static {
        Class<?> guavaImmutableCollectionClass = null;

        try {
            guavaImmutableCollectionClass = Class.forName("com.google.common.collect.ImmutableCollection");
        } catch (final ClassNotFoundException | LinkageError e) {
            // Guava is optional on the classpath.
        }

        GUAVA_IMMUTABLE_COLLECTION_CLASS = guavaImmutableCollectionClass;
    }

    private final String declaringName;

    private final Class<T> typeClass;

    private final List<Type<?>> parameterTypes;

    private final Type<E> elementType;

    private final boolean isList;

    private final boolean isSet;

    private final boolean isImmutable;

    final boolean inheritedElement;

    // True when a serializable element handler (e.g. Optional<Object>, Pair<Object, String>,
    // TupleN, Holder, or a single-value wrapper) can hold a nested reference back to this collection.
    private final boolean mayHoldNestedReference;

    /**
     * Package-private constructor for {@code CollectionType}.
     * Instances are created by the {@code TypeFactory} using a collection class and its element type name.
     * Interface declarations retain their own names. Concrete lists, sets and queues use
     * {@link List}, {@link Set} and {@link Queue}, respectively. Other classes use the first
     * directly implemented subinterface of {@link Collection}, falling back to {@code Collection}.
     *
     * @param typeClass         the concrete or interface collection class to handle
     * @param parameterTypeName the name of the element type (e.g., {@code "String"} or {@code "java.lang.Integer"})
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    CollectionType(final Class<T> typeClass, final String parameterTypeName) throws IllegalArgumentException {
        this(typeClass, TypeFactory.<E> getType(parameterTypeName));
    }

    /**
     * Package-private constructor for {@code CollectionType} using an already-resolved element {@link Type}.
     * Derives {@link #name()} and {@link #declaringName()} directly from {@code elementType} without re-resolving
     * {@code elementType.name()} through {@link TypeFactory}, preserving unpooled or custom element handlers.
     *
     * @param typeClass   the concrete or interface collection class to handle
     * @param elementType the element type handler; must not be {@code null}
     * @throws IllegalArgumentException if {@code typeClass} or {@code elementType} is {@code null}
     */
    CollectionType(final Class<T> typeClass, final Type<E> elementType) throws IllegalArgumentException {
        this(typeClass, elementType, false);
    }

    CollectionType(final Class<T> typeClass, final Type<E> elementType, final boolean inheritedElement) {
        super(resolvedName(typeClass, elementType, false));
        this.inheritedElement = inheritedElement;

        this.typeClass = typeClass;
        this.elementType = elementType;
        parameterTypes = List.of(elementType);
        isList = List.class.isAssignableFrom(typeClass);
        isSet = Set.class.isAssignableFrom(typeClass);

        Class<?> declaringClass = typeClass;
        if (!typeClass.isInterface()) {
            if (isList) {
                declaringClass = List.class;
            } else if (isSet) {
                declaringClass = Set.class;
            } else if (Queue.class.isAssignableFrom(typeClass)) {
                declaringClass = Queue.class;
            } else {
                declaringClass = Collection.class;
                for (final Class<?> interfaceClass : typeClass.getInterfaces()) {
                    if (interfaceClass != Collection.class && Collection.class.isAssignableFrom(interfaceClass)) {
                        declaringClass = interfaceClass;
                        break;
                    }
                }
            }
        }

        declaringName = resolvedName(declaringClass, elementType, true);
        isImmutable = Immutable.class.isAssignableFrom(this.typeClass)
                || (GUAVA_IMMUTABLE_COLLECTION_CLASS != null && GUAVA_IMMUTABLE_COLLECTION_CLASS.isAssignableFrom(this.typeClass));
        mayHoldNestedReference = mayHoldNestedReference(elementType);
    }

    /**
     * Returns the declaring name of this collection type.
     * The declaring name represents the type in a simplified format suitable for type declarations,
     * using simple class names rather than fully qualified names.
     *
     * @return the declaring name of this type (e.g., {@code "List<String>"} instead of {@code "java.util.List<String>"})
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the collection type handled by this type handler.
     *
     * @return the Class object for the collection type
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the type handler for the elements contained in this collection.
     *
     * @return the Type instance representing the element type of this collection
     */
    @Override
    public Type<E> elementType() {
        return elementType;
    }

    /**
     * Returns an immutable list containing the parameter types of this generic collection type.
     * For collection types, this list contains a single element representing the element type.
     *
     * @return an immutable list containing the element type as the only parameter type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Checks whether this collection type represents a List or its subtype.
     *
     * @return {@code true} if this type represents a List, {@code false} otherwise
     */
    @Override
    public boolean isList() {
        return isList;
    }

    /**
     * Checks whether this collection type represents a Set or its subtype.
     *
     * @return {@code true} if this type represents a Set, {@code false} otherwise
     */
    @Override
    public boolean isSet() {
        return isSet;
    }

    /**
     * Always returns {@code true} as this type handler specifically handles Collection types.
     *
     * @return {@code true} always
     */
    @Override
    public boolean isCollection() {
        return true;
    }

    /**
     * Indicates whether collections handled by this type are immutable (e.g., {@link ImmutableCollection}
     * or Guava {@code ImmutableCollection} subtypes).
     *
     * @return {@code true} if {@link #javaType()} is a known immutable collection type, {@code false} otherwise
     */
    @Override
    public boolean isImmutable() {
        return isImmutable;
    }

    /**
     * Always returns {@code true} as collection types are parameterized with an element type.
     *
     * @return {@code true} always
     */
    @Override
    public boolean isParameterizedType() {
        return true;
    }

    /**
     * Checks whether this collection uses direct element serialization.
     * A collection class with a fixed inherited element type keeps its structural
     * representation. Native XML readers can then construct that class using its
     * registered collection factory, as they could before the element was inferred.
     *
     * @return {@code true} for an explicitly serializable element type
     */
    @Override
    public boolean isSerializable() {
        return !inheritedElement && elementType.isSerializable();
    }

    /**
     * Returns the serialization type category for this collection.
     *
     * @return {@link SerializationType#SERIALIZABLE} for direct element serialization,
     *         or {@link SerializationType#COLLECTION} otherwise
     */
    @Override
    public SerializationType serializationType() {
        return isSerializable() ? SerializationType.SERIALIZABLE : SerializationType.COLLECTION;
    }

    /**
     * Converts a collection to its JSON array string representation.
     * <ul>
     *   <li>{@code null} input returns {@code null}.</li>
     *   <li>An empty collection returns {@code "[]"}.</li>
     *   <li>Otherwise the elements are written as a JSON array. A null element is written as literal
     *       JSON {@code null} even when its handler substitutes another value during ordinary serialization.</li>
     * </ul>
     *
     * @param x the collection to serialize; may be {@code null}
     * @return the JSON array string, or {@code null} if {@code x} is {@code null}
     * @throws ClassCastException if an element is not compatible with the declared element type (each element is written by the
     *         declared element type's writer, e.g. a {@code String} or a {@code Map} element inside a {@code List<Integer>};
     *         a {@code Long} or {@code Double} inside a {@code List<Integer>} is narrowed instead)
     * @throws UncheckedIOException if the declared element serializer throws an I/O exception while producing the string.
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final T x) throws ClassCastException, UncheckedIOException, RuntimeException {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.isEmpty()) {
            return STR_FOR_EMPTY_ARRAY;
        }

        if (isSerializable()) {
            final BufferedJsonWriter bw = Objectory.createBufferedJsonWriter();
            Throwable failure = null;

            try {
                writeStringForm(bw, x, Utils.Json.CONFIG);

                return bw.toString();
            } catch (final IOException e) {
                final UncheckedIOException uncheckedException = new UncheckedIOException(e);
                failure = uncheckedException;
                throw uncheckedException;
            } catch (final RuntimeException | Error e) {
                failure = e;
                throw e;
            } finally {
                Utils.recycle(bw, failure);
            }
        } else {
            return ParserUtil.serializeContainer(Utils.Json.PARSER, x, this, Utils.Json.CONFIG);
        }
    }

    /**
     * Parses a JSON array string back into a collection instance.
     * <ul>
     *   <li>{@code null}, blank, or empty string returns {@code null}.</li>
     *   <li>{@code "[]"} returns an empty collection of the appropriate type.</li>
     *   <li>Otherwise the string is deserialized by the JSON parser with the configured element type.</li>
     * </ul>
     *
     * @param str the JSON array string to parse; may be {@code null}
     * @return a new collection containing the parsed elements, or {@code null} if {@code str} is {@code null} or blank
     * @throws ParsingException if {@code str} is not a well-formed JSON array text
     * @throws IllegalArgumentException if the collection class cannot be instantiated (an interface without a known implementation, an abstract
     *         class, or a class without an accessible no-arg constructor)
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Collection)
     */
    @MayReturnNull
    @Override
    public T valueOf(final String str) throws ParsingException, IllegalArgumentException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str) && !ImmutableCollection.class.isAssignableFrom(typeClass) && !typeClass.isAnonymousClass()) {
            final Collection<?> result = N.newCollection(typeClass);
            if (typeClass.isInstance(result)) {
                return (T) result;
            }
        }

        // Preserve the selected element handler even when the raw class declares another default.
        return Utils.Json.PARSER.deserialize(str, this);
    }

    /**
     * Appends the collection as display text, for example {@code [{k:1}]}.
     * A null collection or element appears as the literal {@code null}.
     *
     * <p>Each element uses its declared handler. A non-null element declared as
     * {@code Object} uses the handler for its runtime class. This keeps nested maps,
     * collections and arrays in their plain text form.
     * For a serialized representation, see {@link #stringOf(Collection)}.</p>
     *
     * <p>When appending a non-null collection to an unbuffered {@link java.io.Writer},
     * this method flushes its temporary buffer before returning. The caller retains
     * ownership of the destination.</p>
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the collection to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws IllegalArgumentException if the append path contains a cycle or more than 256 tracked containers
     * @throws ClassCastException if an element is incompatible with its declared type
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException, ClassCastException, RuntimeException {
        if (x == null) {
            appendable.append(NULL_STRING);
            return;
        }

        AbstractTupleType.enterAppendContainer(x);
        try {
            if (appendable instanceof Writer writer) {
                final BufferedWriter bw = Utils.appendWriter(writer);
                Throwable failure = null;

                try {
                    bw.write(SK._BRACKET_L);

                    boolean hasPrevious = false;
                    for (final E element : x) {
                        if (hasPrevious) {
                            bw.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
                        }
                        hasPrevious = true;

                        if (element == null) {
                            bw.write(NULL_CHAR_ARRAY);
                        } else {
                            AbstractTupleType.appendElement(bw, elementType, element);
                        }
                    }

                    bw.write(SK._BRACKET_R);
                } catch (final IOException | RuntimeException | Error e) {
                    failure = e;
                    throw e;
                } finally {
                    if (bw != writer) {
                        Utils.recycle(bw, failure);
                    }
                }
            } else {
                appendable.append(SK._BRACKET_L);

                boolean hasPrevious = false;
                for (final E element : x) {
                    if (hasPrevious) {
                        appendable.append(ELEMENT_SEPARATOR);
                    }
                    hasPrevious = true;

                    if (element == null) {
                        appendable.append(NULL_STRING);
                    } else {
                        AbstractTupleType.appendElement(appendable, elementType, element);
                    }
                }

                appendable.append(SK._BRACKET_R);
            }
        } finally {
            AbstractTupleType.exitAppendContainer(x);
        }
    }

    /**
     * Writes the elements in iteration order inside brackets, or the literal {@code null} for a null collection.
     *
     * <p>For {@linkplain #isSerializable() direct serialization}, the handler writes each element,
     * including nulls, using the supplied configuration. For example, enabling
     * {@link JsonXmlSerConfig#setWriteNullNumberAsZero(boolean)} changes a
     * {@code List<Integer>} containing {@code 1} and null to {@code [1, 0]}.</p>
     *
     * <p>For structured or mixed elements, such as {@code List<Object>}, a JSON configuration
     * produces compact embedded JSON. The result keeps its brackets even when the parser
     * would omit them at the root. A non-JSON writer escapes this text as character data.
     * An XML configuration uses the XML embedding defaults and rejects present-null
     * {@code Nullable} values even inside nested structures. See the
     * {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig) embedded JSON rules}.</p>
     *
     * <p>With a null configuration this method writes each element using its declared
     * handler, which can omit surrounding string quotation marks.</p>
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the collection to write; may be {@code null}
     * @param config serialization configuration forwarded to each element's writer; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @throws ClassCastException if an element is incompatible with its declared type
     * @throws RuntimeException if a value is incompatible with its declared type or its handler fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, ClassCastException, RuntimeException {
        Objects.requireNonNull(writer);

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else if (!x.isEmpty() && config != null && (!isSerializable() || (getClass() == CollectionType.class && mayHoldNestedReference))) {
            // A structured element's own writer could quote its JSON as a string, and a serializable
            // wrapper/tuple element can hold a back-reference to this collection. Route both through
            // the container path for compact JSON, active cycle tracking, XML presence checks and escaping.
            AbstractTupleType.serializeContainer(writer, this, x, config);
        } else {
            writeElements(writer, x, config, false);
        }
    }

    @Override
    void writeRawJson(final BufferedJsonWriter writer, final T x, final JsonSerConfig config) throws IOException {
        if (isSerializable()) {
            writeStringForm(writer, x, config);
        } else if (x.isEmpty()) {
            writer.write(STR_FOR_EMPTY_ARRAY);
        } else {
            AbstractTupleType.serializeContainer(writer, this, x, config);
        }
    }

    private void writeStringForm(final BufferedJsonWriter writer, final T x, final JsonSerConfig config) throws IOException {
        if (getClass() == CollectionType.class && mayHoldNestedReference) {
            ParserUtil.serializeRawContainer(Utils.Json.PARSER, x, this, config, writer);
        } else {
            writeElements(writer, x, config, true);
        }
    }

    static boolean mayHoldNestedReference(final Type<?> type) {
        return mayHoldNestedReference(type, null);
    }

    private static boolean mayHoldNestedReference(final Type<?> type, IdentityHashMap<Type<?>, Boolean> seen) {
        final Type<?> handler = TypeFactory.effectiveHandler(type);
        if (handler == null) {
            return false;
        }
        if (!handler.isSerializable() || !TypeFactory.isBuiltInHandler(handler)) {
            return true;
        }
        if (handler instanceof SingleValueType<?> single) {
            return single.trackReferences;
        }
        if (handler instanceof CollectionType<?, ?> collection) {
            return collection.mayHoldNestedReference;
        }
        if (handler instanceof ObjectArrayType<?> array) {
            return array.mayHoldNestedReference;
        }
        if (handler.isPrimitive() || handler.isPrimitiveWrapper() || handler.isPrimitiveArray() || handler.isPrimitiveList()
                || String.class.equals(handler.javaType()) || handler instanceof ClazzType || handler instanceof TypeType) {
            return false;
        }
        final List<Type<?>> params = handler.parameterTypes();
        if (!params.isEmpty()) {
            final int len = params.size();
            for (int i = 0; i < len; i++) {
                final Type<?> param = params.get(i);
                if (seen == null) {
                    if (len == 1) {
                        return mayHoldNestedReference(param, null);
                    }
                    seen = new IdentityHashMap<>(4);
                    seen.put(handler, Boolean.TRUE);
                }
                if (seen.put(param, Boolean.TRUE) == null && mayHoldNestedReference(param, seen)) {
                    return true;
                }
            }
        }
        return false;
    }

    // stringOf (including raw properties) writes null directly. serializeTo delegates
    // even null slots to the element handler, which may have a configured replacement.
    private void writeElements(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config, final boolean stringForm) throws IOException {
        writer.write(SK._BRACKET_L);

        boolean hasPrevious = false;
        for (final E element : x) {
            if (hasPrevious) {
                writer.write(ELEMENT_SEPARATOR_CHAR_ARRAY);
            }
            hasPrevious = true;

            if (stringForm && element == null) {
                writer.write(NULL_CHAR_ARRAY);
            } else {
                elementType.serializeTo(writer, element, config);
            }
        }

        writer.write(SK._BRACKET_R);
    }

    // String declarations can name a registered collection handler. A captured
    // element from a separate loader must instead stay attached to its handler.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static Type<?> readType(final Class<?> raw, final Type<?> element, final String requestedName) {
        return requestedName == null ? new CollectionType(raw, element) : TypeFactory.getType(raw.getSimpleName() + "<" + requestedName + ">");
    }

    static String resolvedName(final Class<?> typeClass, final Type<?> elementType, final boolean declaring) {
        N.checkArgNotNull(typeClass, cs.typeClass);
        N.checkArgNotNull(elementType, cs.elementType);
        return resolvedName(declaring ? ClassUtil.getSimpleClassName(typeClass) : ClassUtil.getCanonicalClassName(typeClass), elementType, declaring);
    }

    static String resolvedName(final String prefix, final Type<?> element, final boolean declaring) {
        return prefix + SK.LESS_THAN + (declaring ? element.declaringName() : element.name()) + SK.GREATER_THAN;
    }

    /**
     * Generates the type name string for a collection type parameterized with the given element type.
     *
     * @param typeClass         the collection class (e.g., {@code List.class})
     * @param parameterTypeName the element type name (e.g., {@code "String"})
     * @param isDeclaringName   {@code true} to produce a simple (declaring) name using
     *                          {@link com.landawn.abacus.util.ClassUtil#getSimpleClassName(Class)}
     *                          (e.g., {@code "List<String>"}); {@code false} for the fully qualified
     *                          form (e.g., {@code "java.util.List<String>"})
     * @return the formatted type name
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or a supplied type name is {@code null}, blank, or structurally invalid.
     */
    protected static String getTypeName(final Class<?> typeClass, final String parameterTypeName, final boolean isDeclaringName)
            throws IllegalArgumentException {
        N.checkArgNotNull(typeClass, cs.typeClass);
        return resolvedName(typeClass, TypeFactory.getType(parameterTypeName), isDeclaringName);
    }
}
