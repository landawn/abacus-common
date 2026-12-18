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

import java.lang.reflect.Array;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Predicate;

import com.landawn.abacus.annotation.Internal;

/**
 * Reflection types shared by named type handlers, captured type references and bean properties.
 * A substituted type must compare equal in both directions with the equivalent JDK reflection
 * object and use its hash code, including the enclosing type of a parameterized member.
 */
@Internal
public final class ReflectiveTypes {
    private static final Type[] EMPTY = new Type[0];
    private static final Type[] OBJECT_BOUND = { Object.class };
    private static final WildcardType ANY = new Wildcard(OBJECT_BOUND, EMPTY);

    private ReflectiveTypes() {
    }

    /**
     * Identifies an anchor class for metadata that can outlive a request. A class
     * from an unrelated loader, even as a nested argument, must not be retained
     * by a global cache. A value in its {@link ClassValue} can be reclaimed with it.
     *
     * @param type the complete declaration
     * @return {@code null} for shared classes, an anchor for one isolated loader, or
     *         {@code void.class} to skip caching when independent loaders are mixed
     * @throws NullPointerException if {@code type} is {@code null}
     */
    public static Class<?> cacheOwner(final Type type) {
        Objects.requireNonNull(type, "type");
        if (type instanceof Class<?> cls) {
            return isIsolated(cls) ? cls : null;
        }

        Class<?> owner = isIsolated(type.getClass()) ? type.getClass() : null;

        if (type instanceof ParameterizedType parameterized) {
            owner = combine(owner, cacheOwner(parameterized.getRawType()));
            if (parameterized.getOwnerType() != null) {
                owner = combine(owner, cacheOwner(parameterized.getOwnerType()));
            }
            for (final Type arg : parameterized.getActualTypeArguments()) {
                owner = combine(owner, cacheOwner(arg));
            }
        } else if (type instanceof GenericArrayType array) {
            owner = combine(owner, cacheOwner(array.getGenericComponentType()));
        } else if (type instanceof WildcardType wildcard) {
            for (final Type bound : wildcard.getUpperBounds()) {
                owner = combine(owner, cacheOwner(bound));
            }
            for (final Type bound : wildcard.getLowerBounds()) {
                owner = combine(owner, cacheOwner(bound));
            }
        } else if (type instanceof TypeVariable<?> variable) {
            // Bounds may be recursive. Their declaring class already owns them.
            final var declaration = variable.getGenericDeclaration();
            if (declaration instanceof Class<?> cls) {
                owner = combine(owner, cacheOwner(cls));
            } else if (declaration instanceof java.lang.reflect.Member member) {
                owner = combine(owner, cacheOwner(member.getDeclaringClass()));
            }
        }

        return owner;
    }

    private static Class<?> combine(final Class<?> owner, final Class<?> next) {
        if (owner == null) {
            return next;
        }
        return next == null || next.getClassLoader() == owner.getClassLoader() ? owner : void.class;
    }

    /**
     * Checks whether the declaration contains an unresolved type variable, including in
     * an enclosing owner, array component, type argument or wildcard bound.
     * A raw class by itself has no supplied type arguments.
     *
     * @param type the declaration to examine
     * @return whether a type variable occurs in the declaration
     * @throws NullPointerException if {@code type} is {@code null}
     */
    public static boolean hasTypeVariables(final Type type) {
        return requiresDeclaration(Objects.requireNonNull(type, "type"), null);
    }

    // The registry also checks for class-loader collisions. Check both in one pass so
    // reflection only has to copy each argument and bound array once per lookup.
    static boolean requiresDeclaration(final Type type, final Predicate<Class<?>> needsIdentity) {
        if (type instanceof Class<?> cls) {
            return needsIdentity != null && needsIdentity.test(cls);
        }
        if (type instanceof TypeVariable<?> || needsIdentity != null && isIsolated(type.getClass())) {
            return true;
        }
        if (type instanceof ParameterizedType parameterized) {
            final Type owner = parameterized.getOwnerType();
            if (requiresDeclaration(parameterized.getRawType(), needsIdentity) || owner != null && requiresDeclaration(owner, needsIdentity)) {
                return true;
            }
            for (final Type argument : parameterized.getActualTypeArguments()) {
                if (requiresDeclaration(argument, needsIdentity)) {
                    return true;
                }
            }
        } else if (type instanceof GenericArrayType array) {
            return requiresDeclaration(array.getGenericComponentType(), needsIdentity);
        } else if (type instanceof WildcardType wildcard) {
            for (final Type bound : wildcard.getUpperBounds()) {
                if (requiresDeclaration(bound, needsIdentity)) {
                    return true;
                }
            }
            for (final Type bound : wildcard.getLowerBounds()) {
                if (requiresDeclaration(bound, needsIdentity)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Returns the erasure of a declaration. Type variables use their leftmost bound,
     * so a recursive bound such as {@code T extends Comparable<T>} erases to {@code Comparable}.
     *
     * @param type the declaration to erase
     * @return the raw class or {@code Object.class} for a declaration with no known erasure
     * @throws NullPointerException if {@code type} is {@code null}
     */
    public static Class<?> rawClassOf(final Type type) {
        Objects.requireNonNull(type, "type");
        if (type instanceof Class<?> cls) {
            return cls;
        }
        if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> cls) {
            return cls;
        }
        if (type instanceof GenericArrayType array) {
            return rawClassOf(array.getGenericComponentType()).arrayType();
        }
        if (type instanceof TypeVariable<?> variable) {
            final Type[] bounds = variable.getBounds();
            return bounds.length == 0 ? Object.class : rawClassOf(bounds[0]);
        }
        if (type instanceof WildcardType wildcard) {
            final Type[] bounds = wildcard.getUpperBounds();
            return bounds.length == 0 ? Object.class : rawClassOf(bounds[0]);
        }
        return Object.class;
    }

    static boolean isIsolated(final Class<?> type) {
        final ClassLoader loader = type.getClassLoader();
        if (loader == null) {
            return false;
        }
        for (ClassLoader parent = ReflectiveTypes.class.getClassLoader(); parent != null; parent = parent.getParent()) {
            if (loader == parent) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns an array class for a concrete component, preserving generic component metadata otherwise.
     *
     * @param component the resolved component type
     * @return the corresponding array class or {@link GenericArrayType}
     * @throws NullPointerException if {@code component} is null
     * @throws IllegalArgumentException if the component class is {@code void} or already has 255 array dimensions
     */
    public static Type array(final Type component) {
        // Array.newInstance preserves IllegalArgumentException for invalid components.
        // Class.arrayType wraps that failure in UnsupportedOperationException on recent JDKs.
        return component instanceof Class<?> cls ? Array.newInstance(cls, 0).getClass() : new GenericArray(Objects.requireNonNull(component, "component"));
    }

    /**
     * Creates a parameterized type without erasing any arguments declared by its owner.
     *
     * @param owner the enclosing type, or {@code null} for a top-level class
     * @param raw the raw declaration
     * @param arguments the type arguments of this declaration, in order
     * @return a parameterized type with a snapshot of the arguments
     * @throws NullPointerException if {@code raw}, {@code arguments} or an argument is null
     */
    public static ParameterizedType parameterized(final Type owner, final Type raw, final Type[] arguments) {
        return new Parameterized(owner, Objects.requireNonNull(raw, "raw"), checkedCopy(arguments));
    }

    static ParameterizedType parameterized(final Class<?> raw, final Type[] arguments) {
        return parameterized(raw.getDeclaringClass(), raw, arguments);
    }

    /**
     * Creates a wildcard with the supplied bounds, in declaration order.
     *
     * @param upper the upper bounds, normally a single bound defaulting to {@code Object}
     * @param lower the lower bounds, normally empty
     * @return a wildcard with a snapshot of both bounds
     * @throws NullPointerException if a bounds array or an individual bound is null
     */
    public static WildcardType wildcard(final Type[] upper, final Type[] lower) {
        if (upper.length == 1 && upper[0] == Object.class) {
            return lower.length == 0 ? ANY : new Wildcard(OBJECT_BOUND, checkedCopy(lower));
        }

        return new Wildcard(checkedCopy(upper), checkedCopy(lower));
    }

    static WildcardType wildcard(final Type upper, final Type lower) {
        Objects.requireNonNull(upper, "upper");
        if (upper == Object.class && lower == null) {
            return ANY;
        }

        return new Wildcard(upper == Object.class ? OBJECT_BOUND : new Type[] { upper }, lower == null ? EMPTY : new Type[] { lower });
    }

    private static Type[] checkedCopy(final Type[] types) {
        // Arguments can originate in Class.getTypeParameters(). A clone would still be a TypeVariable[]
        // and assigning a concrete Class to an element of the returned Type[] would fail.
        if (types.length == 0) {
            return EMPTY;
        }

        final Type[] snapshot = Arrays.copyOf(types, types.length, Type[].class);
        for (final Type type : snapshot) {
            Objects.requireNonNull(type, "type");
        }
        return snapshot;
    }

    private static final class Parameterized implements ParameterizedType {
        private final Type owner;
        private final Type raw;
        private final Type[] arguments;

        Parameterized(final Type owner, final Type raw, final Type[] arguments) {
            this.owner = owner;
            this.raw = raw;
            this.arguments = arguments;
        }

        @Override
        public Type[] getActualTypeArguments() {
            return arguments.length == 0 ? EMPTY : arguments.clone();
        }

        @Override
        public Type getRawType() {
            return raw;
        }

        @Override
        public Type getOwnerType() {
            return owner;
        }

        @Override
        public boolean equals(final Object obj) {
            return this == obj || (obj instanceof ParameterizedType other && Objects.equals(owner, other.getOwnerType()) && raw.equals(other.getRawType())
                    && Arrays.equals(arguments, other.getActualTypeArguments()));
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(arguments) ^ Objects.hashCode(owner) ^ raw.hashCode();
        }

        @Override
        public String toString() {
            final StringBuilder result = new StringBuilder();

            if (owner != null && raw instanceof Class<?> rawClass) {
                result.append(owner.getTypeName()).append('$').append(rawClass.getSimpleName());
            } else {
                result.append(raw.getTypeName());
            }

            if (arguments.length != 0) {
                result.append('<');

                for (int i = 0; i < arguments.length; i++) {
                    if (i != 0) {
                        result.append(", ");
                    }

                    result.append(arguments[i].getTypeName());
                }

                result.append('>');
            }

            return result.toString();
        }
    }

    private static final class GenericArray implements GenericArrayType {
        private final Type component;

        GenericArray(final Type component) {
            this.component = component;
        }

        @Override
        public Type getGenericComponentType() {
            return component;
        }

        @Override
        public boolean equals(final Object obj) {
            return this == obj || (obj instanceof GenericArrayType other && component.equals(other.getGenericComponentType()));
        }

        @Override
        public int hashCode() {
            return component.hashCode();
        }

        @Override
        public String toString() {
            return component.getTypeName() + "[]";
        }
    }

    private static final class Wildcard implements WildcardType {
        private final Type[] upper;
        private final Type[] lower;

        Wildcard(final Type[] upper, final Type[] lower) {
            this.upper = upper;
            this.lower = lower;
        }

        @Override
        public Type[] getUpperBounds() {
            return upper.length == 0 ? EMPTY : upper.clone();
        }

        @Override
        public Type[] getLowerBounds() {
            return lower.length == 0 ? EMPTY : lower.clone();
        }

        @Override
        public boolean equals(final Object obj) {
            return this == obj
                    || (obj instanceof WildcardType other && Arrays.equals(upper, other.getUpperBounds()) && Arrays.equals(lower, other.getLowerBounds()));
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(upper) ^ Arrays.hashCode(lower);
        }

        @Override
        public String toString() {
            final Type[] bounds;
            final StringBuilder result;

            if (lower.length > 0) {
                bounds = lower;
                result = new StringBuilder("? super ");
            } else if (upper.length == 0 || (upper.length == 1 && upper[0] == Object.class)) {
                return "?";
            } else {
                bounds = upper;
                result = new StringBuilder("? extends ");
            }

            for (int i = 0; i < bounds.length; i++) {
                if (i != 0) {
                    result.append(" & ");
                }
                result.append(bounds[i].getTypeName());
            }

            return result.toString();
        }
    }
}
