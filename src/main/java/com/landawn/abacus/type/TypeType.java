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
 * Converts {@link Type} instances to their {@linkplain Type#name() handler names}
 * and resolves those names through {@link TypeFactory}. A name is meaningful in the
 * receiving registry, so an application-defined handler must be registered there too.
 *
 * <pre>{@code
 * Type<Type> handler = Type.of(Type.class);
 * String name = handler.stringOf(Type.of(String.class));   // "String"
 * Type<?> restored = handler.valueOf(name);
 * assert restored.javaType() == String.class;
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
     * Constructs the handler for an unparameterized {@code Type}.
     */
    TypeType() {
        super(TYPE);
        parameterTypes = EMPTY_TYPE_LIST;
    }

    /**
     * Builds a handler from a declaration using the resolved argument's name.
     *
     * @param typeName the type declaration to parse for an optional generic parameter (normalized to {@code "Type"} or {@code "Type<...>"})
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, or a generic parameter name is blank or structurally invalid.
     */
    TypeType(final String typeName) throws IllegalArgumentException {
        this(resolveParameterType(typeName));
    }

    TypeType(final Type<?> paramType) {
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
     * Treats type descriptors as immutable metadata.
     *
     * @return {@code true}, always
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Returns the handler name of the supplied descriptor.
     *
     * @param x the {@code Type} instance to convert to string, may be {@code null}
     * @return the type name, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Type x) {
        return x == null ? null : x.name();
    }

    /**
     * Resolves a name such as {@code "String"} or {@code "List<String>"} through
     * {@link TypeFactory#getType(String)}. An unrecognized class name can resolve
     * to an {@code ObjectType} fallback.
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
        return Strings.isEmpty(str) ? null : TypeFactory.getType(str);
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
