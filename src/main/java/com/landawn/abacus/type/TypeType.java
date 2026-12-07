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
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.TypeAttrParser;
import com.landawn.abacus.util.cs;

/**
 * Type handler for {@link Type} objects themselves, allowing Type instances to be serialized,
 * deserialized, and converted within the abacus-common type system.
 *
 * <p>This class provides the ability to treat Type objects as first-class values that can be:</p>
 * <ul>
 *   <li>Serialized to and from strings (using the type name)</li>
 *   <li>Used as column values in Dataset operations</li>
 *   <li>Stored in databases as type metadata</li>
 *   <li>Passed as parameters in dynamic type scenarios</li>
 * </ul>
 *
 * <p>This is particularly useful in scenarios where type information needs to be:</p>
 * <ul>
 *   <li>Stored as configuration data</li>
 *   <li>Transmitted over network protocols</li>
 *   <li>Used in reflection-based frameworks</li>
 *   <li>Dynamically determined at runtime</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Convert Type to string
 * Type<String> stringType = TypeFactory.getType(String.class);
 * Type<Type> typeHandler = TypeFactory.getType(Type.class);
 * String typeName = typeHandler.stringOf(stringType);   // "String"
 *
 * // Convert string back to Type
 * Type<?> reconstructed = typeHandler.valueOf("String");
 * assert reconstructed.equals(stringType);
 *
 * // Store type information in a map
 * Map<String, Type<?>> typeRegistry = new HashMap<>();
 * typeRegistry.put("userType", TypeFactory.getType(User.class));
 * }</pre>
 *
 * @see Type
 * @see TypeFactory
 * @see AbstractType
 */
@SuppressWarnings({ "rawtypes", "java:S2160" })
public class TypeType extends AbstractType<Type> {

    /**
     * The type name identifier for {@code Type} (the meta-type that handles {@link Type} instances).
     */
    public static final String TYPE = "Type";

    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a TypeType instance with the default type name.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    TypeType() {
        super(TYPE);
        parameterTypes = EMPTY_TYPE_LIST;
    }

    /**
     * Constructs a TypeType instance from the specified type declaration.
     * Any optional generic type parameter is resolved via {@link TypeFactory#getType(String)}, and the resulting
     * handler name is normalized to {@code "Type"} (when unparameterized) or {@code "Type<" + paramType.name() + ">"}
     * (discarding any other base name and normalizing the parameter type name).
     * This constructor is package-private and should only be called by TypeFactory or subclasses.
     *
     * @param typeName the type declaration to parse for an optional generic parameter (normalized to {@code "Type"} or {@code "Type<...>"})
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, or a generic parameter name is blank or structurally invalid.
     */
    TypeType(final String typeName) throws IllegalArgumentException {
        this(resolveParameterType(typeName));
    }

    private TypeType(final Type<?> paramType) {
        super(paramType == null ? TYPE : TYPE + "<" + paramType.name() + ">");
        parameterTypes = paramType == null ? EMPTY_TYPE_LIST : List.of(paramType);
    }

    private static Type<?> resolveParameterType(final String typeName) throws IllegalArgumentException {
        N.checkArgNotNull(typeName, cs.typeName);
        final String[] typeParameterNames = TypeAttrParser.parse(typeName).getTypeParameters();
        return typeParameterNames.length == 0 ? null : TypeFactory.getType(typeParameterNames[0]);
    }

    /**
     * Returns the declaring name of this {@code Type} handler, normalizing any generic parameter
     * using its own {@link Type#declaringName()}.
     *
     * @return {@code "Type"} for raw {@code Type}, or {@code "Type<...>"} with the parameter's declaring name
     */
    @Override
    public String declaringName() {
        return parameterTypes.isEmpty() ? TYPE : TYPE + "<" + parameterTypes.get(0).declaringName() + ">";
    }

    /**
     * Returns the {@link Class} object representing the {@link Type} interface.
     *
     * @return {@code Type.class}
     */
    @Override
    public Class<Type> javaType() {
        return Type.class;
    }

    /**
     * Returns the value type declared by {@code Type<T>}, if present.
     *
     * @return an empty list for raw {@code Type}, or a one-element list for {@code Type<T>}
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Returns {@code true} because {@code Type} instances are immutable — they represent
     * type metadata that does not change after creation.
     *
     * @return {@code true}, always
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Returns the registered name of the given {@code Type} instance ({@link Type#name()}),
     * or {@code null} if the input is {@code null}.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Type} instance to convert to string, may be {@code null}
     * @return the type name, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Type x) {
        return (x == null) ? null : x.name();
    }

    /**
     * Converts a string to a {@code Type} instance.
     * <p>
     * This method retrieves a {@code Type} instance from the {@link TypeFactory} using the provided
     * string as the type name. If the string is {@code null} or empty, this method returns {@code null}.
     * For unrecognized type names, {@link TypeFactory} falls back to an {@code ObjectType} wrapper.
     * </p>
     * <p>
     * The string should be a valid type name registered with the {@link TypeFactory},
     * such as {@code "String"}, {@code "Integer"}, {@code "List<String>"}, etc.
     * </p>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the type name string to convert to a {@code Type} instance
     * @return the {@code Type} instance corresponding to the type name, or {@code null} if the string is {@code null} or empty
     * @throws IllegalArgumentException if {@code str} is blank (whitespace-only), if the type name format is structurally invalid,
     *         or if the selected handler rejects its metadata.
     * @see #valueOf(Object)
     * @see #stringOf(Type)
     */
    @Override
    public Type valueOf(final String str) throws IllegalArgumentException {
        return (Strings.isEmpty(str)) ? null : TypeFactory.getType(str);
    }

    /**
     * Converts an object to a {@code Type} instance, returning an existing {@link Type} directly without
     * re-parsing its name so parameterized or custom handlers retain their configuration.
     *
     * @param obj the object to convert, may be {@code null}
     * @return {@code obj} if it is already a {@link Type}, {@code null} if {@code obj} is {@code null} or converts
     *         to an empty string, or the resolved {@link Type} otherwise
     * @throws IllegalArgumentException if {@code obj} is not a {@link Type} and its string form is blank,
     *         structurally invalid, or rejected by the selected handler
     */
    @Override
    public Type valueOf(final Object obj) throws IllegalArgumentException {
        return obj instanceof Type<?> type ? type : super.valueOf(obj);
    }
}
