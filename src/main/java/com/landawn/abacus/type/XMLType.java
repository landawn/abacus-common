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

import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type implementation for XML serialization and deserialization of objects.
 * <p>
 * This type allows objects to be converted to and from XML format. It supports
 * various target classes including Map, List, and custom classes.
 * </p>
 *
 * @param <T> the type of objects handled by this XMLType
 */
@SuppressWarnings("java:S2160")
public class XMLType<T> extends AbstractType<T> {

    /**
     * The type name prefix for XML-encoded types (e.g., {@code "XML<Map>"}, {@code "XML<User>"}).
     */
    public static final String XML = "XML";

    private final String declaringName;

    private final Type<T> targetType;
    private final boolean namedContainer;
    private final Class<T> typeClass;
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs an XMLType instance for the specified class.
     * This constructor is package-private and should only be called by TypeFactory.
     *
     * @param className the name of the class to be handled by this XML type
     * @throws IllegalArgumentException if {@code className} is {@code null}, empty or blank, or is not a type name that
     *         {@link TypeFactory#getType(String)} accepts.
     */
    @SuppressWarnings("unchecked")
    XMLType(final String className) throws IllegalArgumentException {
        this((Type<T>) TypeFactory.getType(className));
    }

    XMLType(final Type<T> targetType) {
        super(XML + SK.LESS_THAN + targetType.name() + SK.GREATER_THAN);

        this.targetType = targetType;
        namedContainer = (targetType.isMap() || targetType.isCollection() || targetType.isObjectArray()) && TypeFactory.containsNamedValueHandler(targetType);
        declaringName = XML + SK.LESS_THAN + targetType.declaringName() + SK.GREATER_THAN;
        typeClass = targetType.javaType();
        parameterTypes = List.of(targetType);
    }

    /**
     * Returns the declaring name of this XML type.
     * <p>
     * The declaring name includes the "XML" prefix and the target type's declaring name in angle brackets,
     * for example {@code "XML<Map<Object, Object>>"} (a raw {@code Map} argument is expanded) or {@code "XML<User>"}.
     * </p>
     *
     * @return the declaring name of this XML type
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object representing the target class for XML conversion.
     * <p>
     * This is the class of objects that this XMLType can serialize to and deserialize from XML.
     * </p>
     *
     * @return the Class object for the target type
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the single target type wrapped by this {@code XML<...>} type.
     *
     * @return an immutable one-element list containing the target type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Converts an object to its XML string representation.
     * <p>
     * This method uses the XML parser to serialize the provided object to an XML string.
     * If the input object is {@code null}, this method returns {@code null}.
     * </p>
     *
     * <p>A map, collection or object array with named element formats uses compact JSON
     * inside its XML root element. For example, {@code XML<Map<String, Base64Encoded>>}
     * writes each byte array as Base64 text. Ordinary containers retain the default XML
     * representation. A scalar root produces escaped text without an enclosing element.
     * Wrap it in a map or bean for a document that {@link #valueOf(String)} can read.</p>
     *
     * @param x the object to convert to XML
     * @return the XML string representation of the object, or {@code null} if the input is null
     * @throws UnsupportedOperationException if no XML parser is available on the classpath and {@code x} is not
     *         {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) throws UnsupportedOperationException {
        if (x == null) {
            return null;
        }

        checkXmlParserAvailable();

        return namedContainer && typeClass.isInstance(x) ? Utils.serializeNamedContainer(targetType, x, true) : Utils.Xml.PARSER.serialize(x);
    }

    /**
     * Converts an XML string to an object of the target type.
     * <p>
     * This method uses the XML parser to deserialize the provided XML string into an
     * object of the target class. If the string is {@code null}, empty or blank (whitespace only), this method
     * returns {@code null}, consistent with {@link JSONType#valueOf(String)}.
     * </p>
     *
     * @param str the XML string to deserialize; may be {@code null}, empty or blank
     * @return an object of type {@code T} deserialized from the XML string, or {@code null} if the string is
     *         {@code null}, empty or blank
     * @throws UnsupportedOperationException if no XML parser is available on the classpath and {@code str} is not
     *         blank
     * @throws RuntimeException if the XML parsing fails or the XML doesn't match the target type
     * @see #valueOf(Object)
     * @see #stringOf(Object)
     */
    @Override
    public T valueOf(final String str) throws UnsupportedOperationException, RuntimeException {
        if (Strings.isBlank(str)) {
            return null;
        }

        checkXmlParserAvailable();

        return Utils.Xml.PARSER.deserialize(str, targetType);
    }

    /**
     * Converts an object to a value of this type.
     * <p>
     * For a bean, map, collection, array or {@code MapEntity} target, an instance of the target class
     * is converted through this type's own XML form as {@code valueOf(stringOf(obj))}. This applies
     * the declared element conversions, for example from {@code Long} to {@code Integer} values in
     * {@code XML<Map<String, Integer>>}. Other objects, including XML text supplied as a {@code String}
     * or {@code Reader}, provide their runtime string form as the XML input.
     * </p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return the converted value, or {@code null} if {@code obj} is {@code null} or its string representation is empty or blank
     * @throws UnsupportedOperationException if no XML parser is available on the classpath when {@code obj} is non-null
     *         and its XML representation is non-blank
     * @throws RuntimeException if the XML parsing fails or the XML doesn't match the target type
     * @see #valueOf(String)
     * @see #stringOf(Object)
     */
    @Override
    public T valueOf(final Object obj) throws UnsupportedOperationException, RuntimeException {
        // A runtime container's string form is usually JSON. Convert matching containers through XML,
        // but leave text sources and Object targets on the ordinary input path. Reading a collection
        // document as Object produces a MapEntity that would silently drop its elements.
        if ((targetType.isBean() || targetType.isMap() || targetType.isCollection() || targetType.isArray() || targetType.isMapEntity())
                && typeClass.isInstance(obj)) {
            return valueOf(stringOf(typeClass.cast(obj)));
        }

        return valueOf(N.stringOf(obj));
    }

    /**
     * Checks XML availability on first use so resolving an {@code XML<...>} type name does not
     * require an XML parser on the classpath.
     *
     * @throws UnsupportedOperationException if no XML parser implementation is available on the classpath
     */
    private static void checkXmlParserAvailable() throws UnsupportedOperationException {
        if (Utils.Xml.PARSER == null) {
            throw new UnsupportedOperationException("XML parser is not available: no XML parsing library found on the classpath");
        }
    }
}
