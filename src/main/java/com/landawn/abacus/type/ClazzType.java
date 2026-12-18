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

import java.util.IdentityHashMap;
import java.util.List;

import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.TypeAttrParser;

/**
 * Type handler for parameterized {@link Class} references (e.g., {@code Clazz<Integer>}).
 * This class provides serialization and deserialization for Java {@link Class} instances.
 *
 * <p>Class objects are serialized using their canonical class name (as returned by
 * {@link com.landawn.abacus.util.ClassUtil#getCanonicalClassName(Class)}) and deserialized
 * using {@link com.landawn.abacus.util.ClassUtil#forName(String)}. Primitive type names (except
 * {@code void}) and array notations are supported; names of hidden classes (lambdas) are emitted by
 * {@code stringOf} but cannot be resolved by {@code valueOf}. A {@link Class} instance handed to
 * {@link #valueOf(Object)} is returned as is.</p>
 *
 * <p>This class uses raw {@link Class} types due to the inherent erasure of generic type
 * parameters at runtime.</p>
 *
 * @see AbstractType
 */
@SuppressWarnings({ "rawtypes", "java:S2160" })
public class ClazzType extends AbstractType<Class> {

    /**
     * The base type name for this type handler, equal to {@code "Clazz"}.
     * The full type name (e.g., {@code "Clazz<java.lang.Integer>"}) is constructed in the constructor.
     */
    public static final String CLAZZ = "Clazz"; //NOSONAR

    /** The parameter class wrapped by this {@code Clazz<T>} type (the resolved type argument). */
    private final Class clazz; //NOSONAR
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a {@code ClazzType} for the class identified by {@code typeName}.
     * The resulting full type name is {@code "Clazz<" + typeName + ">"}.
     *
     * @param typeName the fully qualified (or canonical) name of the type parameter class,
     *                 e.g., {@code "java.lang.Integer"} or {@code "int"}
     * @throws IllegalArgumentException if {@code typeName} is {@code null}, empty or blank, is a structurally invalid type name,
     *         or names no loadable class (the unbounded wildcards {@code "?"} and {@code "? super X"}, which denote
     *         {@link Object}, are accepted).
     */
    protected ClazzType(final String typeName) throws IllegalArgumentException {
        super("Clazz<" + typeName + ">");

        final Type<?> parameterType = TypeFactory.getType(typeName);

        // TypeFactory answers a class token it cannot resolve with a fresh ObjectType over Object.class,
        // named after the token itself. Accepting it (or a wildcard/array/generic type containing it) would
        // silently resolve missing classes to Object.class, so reject unresolved tokens recursively here.
        if (hasUnresolvedType(parameterType, typeName, null)) {
            throw new IllegalArgumentException("No class found by name: " + typeName + " for type: " + name());
        }

        clazz = parameterType.javaType();
        parameterTypes = List.of(parameterType);
    }

    private static boolean hasUnresolvedType(Type<?> type, final String spelling, IdentityHashMap<Type<?>, Boolean> seen) {
        // TypeAttrParser understands the original array suffix. Walk the dimensions without
        // allocating a shorter name and another stack frame for each one.
        while (type.getClass() == ObjectArrayType.class) {
            type = type.elementType();
        }

        final boolean builtIn = TypeFactory.isBuiltInHandler(type);
        if (!builtIn) {
            // Application handlers can refer back to themselves through their parameters.
            // Skip just the repeated node so a missing class in a sibling slot is still rejected.
            if (seen == null) {
                seen = new IdentityHashMap<>(4);
            }
            if (seen.put(type, Boolean.TRUE) != null) {
                return false;
            }
        }

        final String name = type.name();
        if (name.startsWith("? extends ")) {
            return hasUnresolvedType(TypeFactory.upperBound(type), name.substring("? extends ".length()), seen);
        } else if (name.startsWith("? super ")) {
            return hasUnresolvedType(TypeFactory.lowerBound(type), name.substring("? super ".length()), seen);
        } else if (type instanceof ObjectType<?> && type.javaType() == Object.class) {
            return !ObjectType.OBJECT.equals(name) && !"java.lang.Object".equals(name) && !"?".equals(name);
        }

        if (type.isObjectArray()) {
            final Type<?> element = type.elementType();
            if (element != null) {
                return hasUnresolvedType(element, spelling, seen);
            }
        }

        final boolean parameterized = type.isParameterizedType();
        if (builtIn && (parameterized || type instanceof BeanType<?>) && spelling.indexOf('<') >= 0 && !spelling.equals(name)) {
            // A raw bean fallback can erase arguments from every enclosing handler's name.
            // Validate the original List<Bean<Missing>> before the list exposes only Bean.
            return hasUnresolvedDeclaration(spelling, seen);
        }

        if (parameterized) {
            for (final Type<?> parameter : type.parameterTypes()) {
                if (hasUnresolvedType(parameter, parameter.name(), seen)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean hasUnresolvedDeclaration(final String spell, final IdentityHashMap<Type<?>, Boolean> seen) {
        final String trimmed = spell.trim();
        final String ownerText = ValueTypeResolver.enclosingOwnerName(trimmed);
        if (ownerText != null && ownerText.indexOf('<') >= 0 && hasUnresolvedType(TypeFactory.getType(ownerText), ownerText, seen)) {
            return true;
        }

        final String[] typeArgs = TypeAttrParser.parse(trimmed).getTypeParameters();
        for (final String arg : typeArgs) {
            if (hasUnresolvedType(TypeFactory.getType(arg), arg, seen)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Returns the Class object representing the Java type handled by this Type, which is
     * always {@link Class}. Use {@link #parameterClass()} to inspect the resolved
     * type-parameter class of this {@code Clazz<T>}.
     *
     * @return {@link Class}{@code .class}
     */
    @Override
    public Class<Class> javaType() {
        return Class.class;
    }

    /**
     * Returns the parameter class wrapped by this {@code Clazz<T>} type
     * (e.g. {@code Integer.class} for {@code Clazz<Integer>}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<?> registered = TypeFactory.getType("Clazz<java.lang.Integer>");
     * ClazzType type = (ClazzType) registered;
     * type.parameterClass();   // returns Integer.class
     * }</pre>
     *
     * <p>This is always the class the type argument actually resolved to: a name that resolves to no class
     * is rejected when the handler is constructed, so {@code Object.class} is returned only for a type
     * argument that genuinely denotes {@link Object} (including the unbounded wildcards {@code "?"} and
     * {@code "? super X"}).</p>
     *
     * @return the parameter class of this {@code Clazz<T>} type; never {@code null}
     */
    public Class parameterClass() {
        return clazz;
    }

    /**
     * Returns the type argument represented by this {@code Clazz<T>} handler.
     *
     * @return an immutable one-element list containing the class's declared type argument
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether instances of this type are immutable.
     * {@link Class} objects are effectively immutable in Java.
     *
     * @return {@code true}, always, because {@link Class} objects are immutable
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Converts a {@link Class} object to its canonical string name.
     * Uses {@link com.landawn.abacus.util.ClassUtil#getCanonicalClassName(Class)} for serialization.
     *
     * @param x the {@link Class} to convert; may be {@code null}
     * @return the canonical class name, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Class x) {
        return x == null ? null : ClassUtil.getCanonicalClassName(x);
    }

    /**
     * Converts a fully qualified (or canonical) class name to the corresponding {@link Class} object.
     * Delegates to {@link com.landawn.abacus.util.ClassUtil#forName(String)}, which supports
     * primitive type names (e.g., {@code "int"}, but not {@code "void"}) and array notations.
     * The name of a hidden class (a lambda) cannot be resolved.
     *
     * @param str the class name to resolve; may be {@code null} or empty
     * @return the resolved {@link Class} object, or {@code null} if {@code str} is {@code null} or empty
     * @throws IllegalArgumentException if the class cannot be found or loaded (including {@code "void"} and
     *         hidden-class names).
     * @see #valueOf(Object)
     * @see #stringOf(Class)
     */
    @Override
    public Class valueOf(final String str) throws IllegalArgumentException {
        return Strings.isEmpty(str) ? null : ClassUtil.forName(str);
    }

    /**
     * Converts an arbitrary object to a {@link Class}. A {@link Class} instance is returned as is; any other
     * object is converted through its runtime type's string form and {@link #valueOf(String)}.
     *
     * <p>Without this short-circuit a {@code Class} argument would be stringified by the generic handler
     * registered for {@code Class.class} (as {@code "class java.lang.Integer"}), which no class name resolves.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return {@code obj} itself if it is a {@link Class}, the class named by its string form otherwise,
     *         or {@code null} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if the string form names no loadable class.
     */
    @Override
    public Class valueOf(final Object obj) throws IllegalArgumentException {
        return obj instanceof Class<?> cls ? cls : super.valueOf(obj);
    }
}
