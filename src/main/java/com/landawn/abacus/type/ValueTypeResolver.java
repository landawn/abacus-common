/*
 * Copyright (C) 2026 HaiYang Li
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
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/** Resolves the value and creator metadata of a single-value wrapper before numeric inference. */
final class ValueTypeResolver {
    private static final String WILDCARD_EXTENDS = "? extends ";

    // parsingName modes (review 2026-11-26): format/special handlers wherever the result stays parseable (an array of a
    // "(...)" handler, which has no type-name syntax, reads as its underlying Java type), every handler, or no handler.
    private static final int HANDLERS_PARSEABLE = 0;
    private static final int HANDLERS_ALL = 1;
    private static final int HANDLERS_NONE = 2;

    private final Class<?> wrapper;
    private final Map<TypeVariable<?>, java.lang.reflect.Type> bindings = new LinkedHashMap<>();
    // Arguments that select a format/special handler (JSON<T>, XML<T>, Clazz<T>, BooleanInt, BooleanChar,
    // Password(...), Enum(ORDINAL/CODE), also nested): their reflection binding is the underlying Java type
    // (for creator/bound checks), while the value type is rebuilt from the original handler name.
    private final Map<TypeVariable<?>, String> handlerNames = new HashMap<>();

    /**
     * @throws IllegalArgumentException if {@code wrapper} or {@code arguments} is {@code null}, or a wildcard type
     *         argument contradicts its declared type-variable bound
     */
    ValueTypeResolver(final Class<?> wrapper, final List<Type<?>> arguments) throws IllegalArgumentException {
        N.checkArgNotNull(wrapper, cs.wrapper);
        N.checkArgNotNull(arguments, cs.arguments);

        this.wrapper = wrapper;
        final TypeVariable<?>[] variables = wrapper.getTypeParameters();
        // "? extends X" arguments that select a format/special handler somewhere in X: the handler X itself
        final Map<TypeVariable<?>, Type<?>> wildcardHandlers = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(variables.length, arguments.size()); i++) {
            final Type<?> argument = arguments.get(i);
            final java.lang.reflect.Type reflected = reflectionType(argument);
            bindings.put(variables[i], reflected);

            if (selectsFormatHandler(argument)) {
                // "? extends XML<T>" is resolved through its upper bound (see parsingName), so that bound's handler is kept
                final String name = argument.name();

                if (name.startsWith(WILDCARD_EXTENDS)) {
                    final Type<?> upper = TypeFactory.getType(name.substring(WILDCARD_EXTENDS.length()));
                    handlerNames.put(variables[i], containsPasswordType(upper) ? overlayHandlers(upper, reflectionType(upper)) : upper.name());
                    wildcardHandlers.put(variables[i], upper);
                } else {
                    handlerNames.put(variables[i], containsPasswordType(argument) ? overlayHandlers(argument, reflected) : name);
                }
            }
        }

        // Narrow wildcard bindings to a fixed point so chained bounds (S extends List<Long>, T extends S)
        // converge regardless of declaration order, without clobbering narrower wildcards.
        final Set<TypeVariable<?>> narrowedVariables = new HashSet<>();
        final int maxPasses = Math.max(1, bindings.size());

        for (int pass = 0; pass < maxPasses; pass++) {
            boolean changed = false;

            for (final Map.Entry<TypeVariable<?>, java.lang.reflect.Type> entry : bindings.entrySet()) {
                if (entry.getValue() instanceof WildcardType wildcard) {
                    final java.lang.reflect.Type wildcardUpper = wildcard.getUpperBounds()[0];
                    final java.lang.reflect.Type declBound = entry.getKey().getBounds()[0];

                    final Class<?> rawUpper = raw(wildcardUpper);
                    final Class<?> rawBound = raw(declBound);

                    if (rawUpper.isAssignableFrom(rawBound)) {
                        if (accepts(declBound, wildcardUpper, new HashSet<>(), true)) {
                            continue;
                        }

                        // A wildcard's effective upper bound also includes the declaration bound, even for
                        // Box<? extends Number> when Box declares T extends BigDecimal.
                        if (!accepts(wildcardUpper, declBound, new HashSet<>(), false)) {
                            throw new IllegalArgumentException("Wildcard argument contradicts bound of " + entry.getKey() + ": " + wildcard.getTypeName());
                        }

                        final java.lang.reflect.Type[] lower = wildcard.getLowerBounds();
                        final java.lang.reflect.Type narrowed = new Wildcard(declBound, lower.length == 0 ? null : lower[0]);

                        if (!narrowed.equals(wildcard)) {
                            entry.setValue(narrowed);
                            narrowedVariables.add(entry.getKey());
                            changed = true;
                        }
                    } else if (rawBound.isAssignableFrom(rawUpper)) {
                        if (!accepts(declBound, wildcardUpper, new HashSet<>(), false)) {
                            throw new IllegalArgumentException("Wildcard argument contradicts bound of " + entry.getKey() + ": " + wildcard.getTypeName());
                        }

                        if (!accepts(declBound, wildcardUpper, new HashSet<>(), true) && wildcardUpper instanceof ParameterizedType wildcardPt) {
                            final java.lang.reflect.Type refinedUpper = refineSubtypeWildcardUpper(wildcardPt, declBound, entry.getKey());
                            final java.lang.reflect.Type[] lower = wildcard.getLowerBounds();
                            final java.lang.reflect.Type narrowed = new Wildcard(refinedUpper, lower.length == 0 ? null : lower[0]);

                            if (!narrowed.equals(wildcard)) {
                                entry.setValue(narrowed);
                                narrowedVariables.add(entry.getKey());
                                changed = true;
                            }
                        }
                    } else if (rawUpper.isPrimitive() || rawBound.isPrimitive() || rawUpper.isArray() || rawBound.isArray()
                            || Modifier.isFinal(rawUpper.getModifiers()) || Modifier.isFinal(rawBound.getModifiers())
                            || (!rawUpper.isInterface() && !rawBound.isInterface())) {
                        // Two unrelated raw types cannot share a Java subtype unless neither is final/primitive/array
                        // and at least one is an interface.
                        throw new IllegalArgumentException("Wildcard argument contradicts bound of " + entry.getKey() + ": " + wildcard.getTypeName());
                    }
                }
            }

            if (!changed) {
                break;
            }
        }

        for (final TypeVariable<?> variable : narrowedVariables) {
            if (wildcardHandlers.containsKey(variable)) {
                // Re-apply wildcard format/special handlers after chained bounds have converged.
                handlerNames.put(variable, overlayHandlers(wildcardHandlers.get(variable), bindings.get(variable)));
            }
        }
    }

    private static java.lang.reflect.Type reflectionType(final Type<?> type) {
        // Most handlers' reflectType() returns only their raw class; reconstruct nested metadata.
        final String name = type.name();
        if (name.startsWith("? extends ")) {
            return new Wildcard(reflectionType(TypeFactory.getType(name.substring(10))), null);
        } else if (name.startsWith("? super ")) {
            return new Wildcard(Object.class, reflectionType(TypeFactory.getType(name.substring(8))));
        } else if (name.equals("?")) {
            return new Wildcard(Object.class, null);
        }
        if (type instanceof JSONType || type instanceof XMLType) {
            // JSON<T> / XML<T>: javaType() is already T's class and T is the only parameter type, so it is not a type
            // argument of javaType() (JSON<List<Long>> is a List<Long>, not a List<List<Long>>). The handler itself (its
            // JSON/XML format) is kept apart, in handlerNames, for valueType().
            return reflectionType(type.parameterTypes().get(0));
        }
        if (type.isArray()) {
            final java.lang.reflect.Type component = reflectionType(type.elementType());
            return component instanceof Class<?> cls ? Array.newInstance(cls, 0).getClass() : new GenericArray(component);
        }
        final Class<?> javaType = type.javaType();
        java.lang.reflect.Type owner = javaType.getDeclaringClass();
        if (owner != null) {
            // Preserve parameterized enclosing owner arguments (e.g., Owner<String>.Member<Long>) when the
            // member type arrives through a wrapper's type parameter rather than directly on a field.
            final String ownerName = enclosingOwnerName(name);
            if (ownerName != null && ownerName.indexOf('<') >= 0) {
                owner = reflectionType(TypeFactory.getType(ownerName));
            } else if (type.reflectType() instanceof ParameterizedType pt && pt.getOwnerType() != null) {
                owner = pt.getOwnerType();
            }
        }
        final List<Type<?>> parameters = expandedParameterTypes(type);
        // A primitive list handler reports its primitive element type as a parameter, but IntList etc. are not generic:
        // "IntList<int>" names no handler, so the wrapper's value was read by an ObjectType as raw text.
        if (type.isPrimitiveList() || (parameters.isEmpty() && !(owner instanceof ParameterizedType))) {
            return javaType;
        }
        return new Parameterized(owner, javaType, parameters.stream().map(ValueTypeResolver::reflectionType).toArray(java.lang.reflect.Type[]::new));
    }

    private static String enclosingOwnerName(final String typeName) {
        int depth = 0;
        int ownerDelimiter = -1;

        for (int i = 0, len = typeName.length(); i < len; i++) {
            final char ch = typeName.charAt(i);
            if (ch == '<') {
                depth++;
            } else if (ch == '>') {
                depth--;
            } else if (depth == 0 && ch == '(') {
                break;
            } else if (depth == 0 && (ch == '.' || ch == '$')) {
                ownerDelimiter = i;
            }
        }

        return ownerDelimiter > 0 ? typeName.substring(0, ownerDelimiter) : null;
    }

    /**
     * Expands shorthand type-handler parameter lists to match the declared Java type parameters of {@code type.javaType()}.
     * In particular, {@code Multimap<K, E, V>} declares 3 Java type variables while {@link MultimapType}'s 2-argument
     * shorthand stores {@code [K, V]} — expanding to {@code [K, V.elementType(), V]} keeps both reflection reconstruction
     * and wildcard format-handler overlays aligned with {@code Multimap}'s 3 type parameters. Likewise a Spring
     * {@code MultiValueMap<K, V>} handler ({@link MapType#isSpringMultiValueMap()}) stores {@code [K, List<V>]}, the map's
     * value type, and is mapped back to its declared arguments {@code [K, V]}.
     */
    private static List<Type<?>> expandedParameterTypes(final Type<?> type) {
        final List<Type<?>> parameters = type.parameterTypes();
        if (type instanceof MultimapType && parameters.size() == 2 && type.javaType().getTypeParameters().length == 3) {
            return List.of(parameters.get(0), parameters.get(1).elementType(), parameters.get(1));
        }
        if (type instanceof MapType<?, ?, ?> mapType && mapType.isSpringMultiValueMap() && parameters.size() == 2
                && type.javaType().getTypeParameters().length == 2 && parameters.get(1).elementType() != null) {
            // Bug fix: MapType stores a Spring MultiValueMap<K, V>'s value type as List<V>, so using it directly as the
            // second type argument bound the wrapper's variable to MultiValueMap<K, List<V>> and valueType() rebuilt a
            // handler whose map value type was List<List<V>>. The declared type argument is V (same rule as
            // ObjectArrayType.resolveReflectType).
            return List.of(parameters.get(0), parameters.get(1).elementType());
        }
        return parameters;
    }

    private static boolean isSpecialLeafHandler(final Type<?> type) {
        return type instanceof BooleanIntType || type instanceof BooleanCharType || type instanceof PasswordType
                || (type instanceof EnumType && !type.name().endsWith("(NAME)"));
    }

    private static boolean containsPasswordType(final Type<?> type) {
        if (type instanceof PasswordType) {
            return true;
        } else if (type.name().startsWith(WILDCARD_EXTENDS)) {
            return containsPasswordType(TypeFactory.getType(type.name().substring(WILDCARD_EXTENDS.length())));
        } else if (type.name().startsWith("?")) {
            return false;
        } else if (type.isArray()) {
            return type.elementType() != null && containsPasswordType(type.elementType());
        }

        for (final Type<?> parameter : type.parameterTypes()) {
            if (containsPasswordType(parameter)) {
                return true;
            }
        }

        return false;
    }

    private static boolean selectsFormatHandler(final Type<?> type) {
        if (type instanceof JSONType || type instanceof XMLType || type instanceof ClazzType || isSpecialLeafHandler(type)) {
            return true;
        } else if (type.name().startsWith(WILDCARD_EXTENDS)) {
            // an upper-bounded wildcard is read and written through its bound: "? extends XML<T>" keeps the XML format
            return selectsFormatHandler(TypeFactory.getType(type.name().substring(WILDCARD_EXTENDS.length())));
        } else if (type.name().startsWith("?")) {
            return false; // "?" and "? super X" do not constrain the value: resolved as their (Object) upper bound
        } else if (type.isArray()) {
            return type.elementType() != null && selectsFormatHandler(type.elementType());
        }

        for (final Type<?> parameter : type.parameterTypes()) {
            if (selectsFormatHandler(parameter)) {
                return true;
            }
        }

        return false;
    }

    /**
     * The type name of {@code bound} with the format/special handlers selected by {@code handler} placed at the positions
     * they occupy in {@code handler}: {@code overlayHandlers(List<XML<List<?>>>, List<List<Long>>)} is
     * {@code "java.util.List<XML<java.util.List<java.lang.Long>>>"}. Type arguments are matched through the bound's
     * supertype view of the handler's class, so a narrower bound class (ArrayList for List) keeps the handlers too; a
     * handler position the bound fixes or does not parameterize takes the bound's own type there.
     */
    private String overlayHandlers(final Type<?> handler, java.lang.reflect.Type bound) {
        if (handler instanceof JSONType || handler instanceof XMLType) {
            return (handler instanceof XMLType ? "XML<" : "JSON<") + overlayHandlers(handler.parameterTypes().get(0), bound) + ">";
        } else if (handler instanceof PasswordType passwordType) {
            return PasswordType.PASSWORD + "(" + passwordType.algorithm() + ")";
        } else if (isSpecialLeafHandler(handler)) {
            return handler.name();
        } else if (!selectsFormatHandler(handler)) {
            return parsingName(bound, new HashSet<>());
        } else if (handler.name().startsWith(WILDCARD_EXTENDS)) {
            return overlayHandlers(TypeFactory.getType(handler.name().substring(WILDCARD_EXTENDS.length())), bound);
        }

        bound = unwrapBounds(bound);

        if (handler instanceof ClazzType) {
            final java.lang.reflect.Type projected = asSupertype(bound, Class.class);
            if (projected instanceof ParameterizedType pt && pt.getActualTypeArguments().length == 1) {
                return ClazzType.CLAZZ + "<" + overlayHandlers(handler.parameterTypes().get(0), pt.getActualTypeArguments()[0]) + ">";
            }
            return handler.name();
        }

        if (handler.isArray()) {
            final java.lang.reflect.Type component = bound instanceof GenericArrayType array ? array.getGenericComponentType()
                    : bound instanceof Class<?> cls && cls.isArray() ? cls.getComponentType() : null;

            return component == null ? parsingName(bound, new HashSet<>()) : overlayHandlers(handler.elementType(), component) + "[]";
        }

        final Class<?> boundClass = raw(bound);
        final TypeVariable<?>[] boundVariables = boundClass.getTypeParameters();

        if (!(bound instanceof ParameterizedType parameterized) || boundVariables.length == 0 || !handler.javaType().isAssignableFrom(boundClass)) {
            return parsingName(bound, new HashSet<>());
        }

        final java.lang.reflect.Type[] boundArguments = parameterized.getActualTypeArguments();
        final String[] names = new String[boundArguments.length];

        for (int k = 0; k < boundArguments.length; k++) {
            names[k] = parsingName(boundArguments[k], new HashSet<>());
        }

        // Which handler argument does each of the bound class's own type variables feed (ArrayList<E> -> List<E>)?
        final java.lang.reflect.Type view = asSupertype(new Parameterized(boundClass, boundVariables), handler.javaType());
        // Expand 2-argument MultimapType shorthand [K, V] to [K, E, V] so positions align with Multimap's 3 type parameters.
        final List<Type<?>> handlerArguments = expandedParameterTypes(handler);

        if (view instanceof ParameterizedType projected) {
            final java.lang.reflect.Type[] viewArguments = projected.getActualTypeArguments();

            for (int j = 0; j < Math.min(viewArguments.length, handlerArguments.size()); j++) {
                for (int k = 0; k < boundVariables.length; k++) {
                    if (viewArguments[j] == boundVariables[k] && selectsFormatHandler(handlerArguments.get(j))) {
                        names[k] = overlayHandlers(handlerArguments.get(j), boundArguments[k]);
                    }
                }
            }
        }

        // Preserve any parameterized owner type (e.g. Outer<String>.Inner<XML<Long>>) using canonical '.' syntax.
        final java.lang.reflect.Type ownerType = parameterized.getOwnerType();
        final String prefix = ownerType != null ? parsingName(ownerType, new HashSet<>()) + "." + boundClass.getSimpleName()
                : parsingName(boundClass, new HashSet<>());

        return prefix + "<" + String.join(", ", names) + ">";
    }

    @SuppressWarnings("unchecked")
    Type<Object> valueType(final java.lang.reflect.Type member) {
        if (member instanceof GenericArrayType array) {
            // Build generic arrays via the resolved component handler so parameterized/enum/password component
            // handlers (whose name() contains "(...)") do not fail TypeAttrParser on "name[]".
            return (Type<Object>) TypeFactory.buildArrayType(valueType(array.getGenericComponentType()));
        }

        final String name = parsingName(member, new HashSet<>());

        if (member instanceof ParameterizedType parameterized && !name.equals(parsingName(member, new HashSet<>(), HANDLERS_ALL))) {
            // Fix (review 2026-11-26): an array of a "(...)" handler (Password(MD5)[], DayOfWeek(ORDINAL)[]) nested in a
            // parameterized type has no type-name syntax (TypeAttrParser rejects "name(...)[]"), so List<T[]> bound to
            // Password(MD5) failed with IllegalArgumentException. A plain collection is built from its element handler
            // instead, keeping the handler; elsewhere name already reads that array as its underlying Java type.
            final Type<Object> collectionType = collectionValueType(parameterized);

            if (collectionType != null) {
                return collectionType;
            }
        }

        return TypeFactory.getType(name);
    }

    /**
     * The {@code CollectionType} for {@code parameterized} built from its resolved element handler, or {@code null} if
     * {@code parameterized} is not a one-argument collection class that {@link TypeFactory} itself handles with a plain
     * {@code CollectionType}.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Type<Object> collectionValueType(final ParameterizedType parameterized) {
        final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();

        if (!(parameterized.getRawType() instanceof Class<?> rawClass) || !Collection.class.isAssignableFrom(rawClass) || arguments.length != 1
                || rawClass.getTypeParameters().length != 1 || parameterized.getOwnerType() instanceof ParameterizedType
                || TypeFactory.getType(rawClass).getClass() != CollectionType.class) {
            return null;
        }

        java.lang.reflect.Type element = arguments[0];

        while (element instanceof WildcardType wildcard) {
            // as in parsingName: only the upper bound constrains the element
            element = wildcard.getUpperBounds()[0];
        }

        return new CollectionType(rawClass, valueType(element));
    }

    private String parsingName(final java.lang.reflect.Type type, final Set<TypeVariable<?>> visiting) {
        return parsingName(type, visiting, HANDLERS_PARSEABLE);
    }

    private String parsingName(final java.lang.reflect.Type type, final Set<TypeVariable<?>> visiting, final int handlers) {
        if (type instanceof TypeVariable<?> variable) {
            final String handlerName = handlers == HANDLERS_NONE ? null : handlerNames.get(variable);

            if (handlerName != null) {
                return handlerName;
            }

            if (!visiting.add(variable)) {
                return Object.class.getName();
            }
            try {
                return parsingName(bindings.getOrDefault(variable, variable.getBounds()[0]), visiting, handlers);
            } finally {
                visiting.remove(variable);
            }
        } else if (type instanceof WildcardType wildcard) {
            // A lower bound does not constrain the runtime value; only the upper bound is safe to parse.
            return parsingName(wildcard.getUpperBounds()[0], visiting, handlers);
        } else if (type instanceof GenericArrayType array) {
            final String component = parsingName(array.getGenericComponentType(), visiting, handlers);

            // Fix (review 2026-11-26): "Password(MD5)[]" cannot be parsed (array dimensions after constructor arguments);
            // read the array as its underlying Java type, as before the handler was propagated, instead of failing.
            if (handlers == HANDLERS_PARSEABLE && component.endsWith(")")) {
                return parsingName(array.getGenericComponentType(), visiting, HANDLERS_NONE) + "[]";
            }

            return component + "[]";
        } else if (type instanceof ParameterizedType parameterized) {
            final java.lang.reflect.Type ownerType = parameterized.getOwnerType();
            final java.lang.reflect.Type rawType = parameterized.getRawType();
            final String prefix = ownerType != null && rawType instanceof Class<?> rawClass
                    ? parsingName(ownerType, visiting, handlers) + "." + rawClass.getSimpleName()
                    : parsingName(rawType, visiting, handlers);
            final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
            if (arguments.length == 0) {
                return prefix;
            }
            final StringBuilder result = new StringBuilder(prefix).append('<');
            for (int i = 0; i < arguments.length; i++) {
                if (i > 0) {
                    result.append(", ");
                }
                result.append(parsingName(arguments[i], visiting, handlers));
            }
            return result.append('>').toString();
        } else if (type instanceof Class<?> cls && cls.getCanonicalName() != null) {
            // TypeFactory pools a member class under its canonical name ("...u.OptionalInt"); the binary name getTypeName()
            // gives ("...u$OptionalInt") can miss that entry and resolve to an ObjectType that reads the value as raw text.
            return cls.getCanonicalName();
        }
        return type.getTypeName();
    }

    /**
     * @throws IllegalArgumentException if an inferred type argument violates a declared bound, the creator parameter cannot accept the value type, or its return type contradicts the wrapper arguments
     */
    void checkCreator(final java.lang.reflect.Type value, final java.lang.reflect.Type parameter, final Method factory) throws IllegalArgumentException {
        if (factory != null) {
            // Static factory variables are distinct from class variables, even if they share a name.
            // Infer them from Box<U> (or a subtype SubBox<U>) projected onto this handler's wrapper class.
            final java.lang.reflect.Type returned = asSupertype(factory.getGenericReturnType(), this.wrapper);
            if (returned instanceof ParameterizedType pt) {
                final TypeVariable<?>[] variables = this.wrapper.getTypeParameters();
                final java.lang.reflect.Type[] actual = pt.getActualTypeArguments();
                for (int i = 0, len = Math.min(variables.length, actual.length); i < len; i++) {
                    if (bindings.containsKey(variables[i])) {
                        infer(actual[i], bindings.get(variables[i]), factory);
                    }
                }
            }
            infer(parameter, value, factory);
        }
        // Inference must not erase a factory's declared bounds (for example U extends Number).
        for (Map.Entry<TypeVariable<?>, java.lang.reflect.Type> entry : bindings.entrySet()) {
            for (java.lang.reflect.Type bound : entry.getKey().getBounds()) {
                final java.lang.reflect.Type argument = dereference(entry.getValue());
                boolean valid = accepts(bound, argument instanceof WildcardType wildcard ? wildcard.getUpperBounds()[0] : argument, new HashSet<>());
                if (argument instanceof WildcardType wildcard) {
                    for (java.lang.reflect.Type lower : wildcard.getLowerBounds()) {
                        valid &= accepts(bound, lower, new HashSet<>());
                    }
                }
                if (!valid) {
                    throw new IllegalArgumentException("Type argument violates bound of " + entry.getKey() + ": " + entry.getValue().getTypeName());
                }
            }
        }
        if (!accepts(parameter, value, new HashSet<>())) {
            throw new IllegalArgumentException("Creator parameter " + parameter.getTypeName() + " is incompatible with value type " + value.getTypeName());
        }
        if (factory != null && asSupertype(factory.getGenericReturnType(), this.wrapper) instanceof ParameterizedType returned) {
            final TypeVariable<?>[] variables = this.wrapper.getTypeParameters();
            final java.lang.reflect.Type[] actual = returned.getActualTypeArguments();
            for (int i = 0, len = Math.min(variables.length, actual.length); i < len; i++) {
                if (bindings.containsKey(variables[i]) && !acceptsArgument(bindings.get(variables[i]), actual[i], new HashSet<>())) {
                    throw new IllegalArgumentException(
                            "Creator return type " + factory.getGenericReturnType().getTypeName() + " is incompatible with wrapper argument " + variables[i]);
                }
            }
        }
    }

    private void infer(final java.lang.reflect.Type pattern, final java.lang.reflect.Type value, final Method factory) {
        final java.lang.reflect.Type resolved = dereference(value);
        if (pattern instanceof TypeVariable<?> variable && variable.getGenericDeclaration().equals(factory)) {
            if (resolved != variable) {
                bindings.putIfAbsent(variable, resolved);
            }
        } else if (pattern instanceof ParameterizedType a) {
            final java.lang.reflect.Type projected = asSupertype(resolved, (Class<?>) a.getRawType());
            if (projected instanceof ParameterizedType b) {
                final java.lang.reflect.Type[] left = a.getActualTypeArguments();
                final java.lang.reflect.Type[] right = b.getActualTypeArguments();
                for (int i = 0, len = Math.min(left.length, right.length); i < len; i++) {
                    infer(left[i], right[i], factory);
                }
                if (a.getOwnerType() instanceof ParameterizedType && b.getOwnerType() != null) {
                    infer(a.getOwnerType(), b.getOwnerType(), factory);
                }
            }
        } else if (pattern instanceof GenericArrayType array) {
            final java.lang.reflect.Type unwrapped = unwrapBounds(resolved);
            if (unwrapped instanceof GenericArrayType other) {
                infer(array.getGenericComponentType(), other.getGenericComponentType(), factory);
            } else if (unwrapped instanceof Class<?> cls && cls.isArray()) {
                infer(array.getGenericComponentType(), cls.getComponentType(), factory);
            }
        }
    }

    private java.lang.reflect.Type dereference(java.lang.reflect.Type type) {
        final Set<TypeVariable<?>> seen = new HashSet<>();
        while (type instanceof TypeVariable<?> variable && seen.add(variable) && bindings.containsKey(variable)) {
            type = bindings.get(variable);
        }
        return type;
    }

    private java.lang.reflect.Type unwrapBounds(java.lang.reflect.Type type) {
        final Set<java.lang.reflect.Type> seen = new HashSet<>();
        while (seen.add(type)) {
            type = dereference(type);
            if (type instanceof WildcardType wildcard) {
                type = wildcard.getUpperBounds()[0];
            } else if (type instanceof TypeVariable<?> variable) {
                type = variable.getBounds()[0];
            } else {
                break;
            }
        }
        return type;
    }

    private boolean accepts(final java.lang.reflect.Type target, final java.lang.reflect.Type source, final Set<TypeVariable<?>> visiting) {
        return accepts(target, source, visiting, false);
    }

    private boolean accepts(java.lang.reflect.Type target, java.lang.reflect.Type source, final Set<TypeVariable<?>> visiting,
            final boolean strictWildcardSource) {
        if (target instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
            // Track bound TypeVariables before dereferencing to prevent StackOverflowError on recursive bounds
            // such as Box<T extends Comparable<T>> instantiated with Box<? super String>.
            if (!visiting.add(variable)) {
                return true;
            }
            try {
                return accepts(bindings.get(variable), source, visiting, strictWildcardSource);
            } finally {
                visiting.remove(variable);
            }
        }
        source = dereference(source);
        if (target.equals(source)) {
            return true;
        }
        if (target instanceof WildcardType wildcard) {
            for (java.lang.reflect.Type upper : wildcard.getUpperBounds()) {
                if (!accepts(upper, source, visiting, strictWildcardSource)) {
                    return false;
                }
            }
            for (java.lang.reflect.Type lower : wildcard.getLowerBounds()) {
                if (source instanceof WildcardType sourceWildcard) {
                    final java.lang.reflect.Type[] sourceLowers = sourceWildcard.getLowerBounds();
                    if (sourceLowers.length == 0) {
                        return false;
                    }
                    for (java.lang.reflect.Type sourceLower : sourceLowers) {
                        if (!accepts(sourceLower, lower, visiting, strictWildcardSource)) {
                            return false;
                        }
                    }
                } else if (!accepts(source, lower, visiting, strictWildcardSource)) {
                    return false;
                }
            }
            return true;
        }
        if (target instanceof TypeVariable<?> variable) {
            if (!visiting.add(variable)) {
                return true;
            }
            try {
                for (java.lang.reflect.Type bound : variable.getBounds()) {
                    if (!accepts(bound, source, visiting, strictWildcardSource)) {
                        return false;
                    }
                }
                return true;
            } finally {
                // Sibling occurrences must check their own source type; only the current recursive path may skip a bound.
                visiting.remove(variable);
            }
        }
        // Fix (review 2026-11-26): box only a primitive class itself. ClassUtil.wrap also maps int[] to Integer[], so an
        // int[] value was accepted for an Integer[] (or Object[]) creator parameter / bound and then failed at invocation
        // with a raw "argument type mismatch"; a primitive array is assignable only to the same primitive array.
        if (!wrapPrimitive(raw(target)).isAssignableFrom(wrapPrimitive(raw(source)))) {
            return false;
        }
        if (raw(target).isArray() && raw(source).isArray()) {
            final java.lang.reflect.Type unwrappedTarget = unwrapBounds(target);
            final java.lang.reflect.Type unwrappedSource = unwrapBounds(source);
            final java.lang.reflect.Type targetComponent = unwrappedTarget instanceof GenericArrayType array ? array.getGenericComponentType()
                    : raw(unwrappedTarget).getComponentType();
            final java.lang.reflect.Type sourceComponent = unwrappedSource instanceof GenericArrayType array ? array.getGenericComponentType()
                    : raw(unwrappedSource).getComponentType();
            return accepts(targetComponent, sourceComponent, visiting, strictWildcardSource);
        }
        // Project inherited arguments onto the creator's generic class before comparing them invariantly.
        // Raw creator types remain legal when no concrete argument mismatch can be established.
        if (target instanceof ParameterizedType a) {
            final java.lang.reflect.Type projected = asSupertype(source, (Class<?>) a.getRawType());
            if (projected instanceof ParameterizedType b) {
                final java.lang.reflect.Type[] left = a.getActualTypeArguments();
                final java.lang.reflect.Type[] right = b.getActualTypeArguments();
                for (int i = 0, len = Math.min(left.length, right.length); i < len; i++) {
                    if (!acceptsArgument(left[i], right[i], visiting, strictWildcardSource)) {
                        return false;
                    }
                }
                if (a.getOwnerType() instanceof ParameterizedType && b.getOwnerType() instanceof ParameterizedType
                        && !accepts(a.getOwnerType(), b.getOwnerType(), visiting, strictWildcardSource)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Views a value type through a creator's superclass or interface while retaining inherited type arguments.
     * For example, {@code List<BigDecimal>} is a {@code Collection<BigDecimal>}, not a raw {@code Collection}.
     */
    private java.lang.reflect.Type asSupertype(java.lang.reflect.Type source, final Class<?> target) {
        source = dereference(source);
        if (source instanceof TypeVariable<?> variable) {
            return asSupertype(variable.getBounds()[0], target);
        } else if (source instanceof WildcardType wildcard) {
            return asSupertype(wildcard.getUpperBounds()[0], target);
        }
        final Class<?> sourceClass = raw(source);
        if (!target.isAssignableFrom(sourceClass)) {
            return null;
        }
        if (sourceClass == target) {
            return source;
        }

        final Map<TypeVariable<?>, java.lang.reflect.Type> inherited = new HashMap<>();
        for (java.lang.reflect.Type current = source; current instanceof ParameterizedType parameterized; current = parameterized.getOwnerType()) {
            final Class<?> currentClass = (Class<?>) parameterized.getRawType();
            final TypeVariable<?>[] variables = currentClass.getTypeParameters();
            final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
            for (int i = 0, len = Math.min(variables.length, arguments.length); i < len; i++) {
                inherited.putIfAbsent(variables[i], arguments[i]);
            }
        }

        for (final java.lang.reflect.Type superInterface : sourceClass.getGenericInterfaces()) {
            final java.lang.reflect.Type result = asSupertype(substituteInherited(superInterface, inherited), target);
            if (result != null) {
                return result;
            }
        }
        final java.lang.reflect.Type superclass = sourceClass.getGenericSuperclass();
        return superclass == null ? null : asSupertype(substituteInherited(superclass, inherited), target);
    }

    private java.lang.reflect.Type substituteInherited(final java.lang.reflect.Type type, final Map<TypeVariable<?>, java.lang.reflect.Type> inherited) {
        if (type instanceof TypeVariable<?> variable) {
            return inherited.getOrDefault(variable, dereference(variable));
        } else if (type instanceof ParameterizedType parameterized) {
            final java.lang.reflect.Type owner = parameterized.getOwnerType() == null ? null : substituteInherited(parameterized.getOwnerType(), inherited);
            final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
            for (int i = 0; i < arguments.length; i++) {
                arguments[i] = substituteInherited(arguments[i], inherited);
            }
            return new Parameterized(owner, (Class<?>) parameterized.getRawType(), arguments);
        } else if (type instanceof GenericArrayType array) {
            return new GenericArray(substituteInherited(array.getGenericComponentType(), inherited));
        } else if (type instanceof WildcardType wildcard) {
            final java.lang.reflect.Type[] lower = wildcard.getLowerBounds();
            return new Wildcard(substituteInherited(wildcard.getUpperBounds()[0], inherited),
                    lower.length == 0 ? null : substituteInherited(lower[0], inherited));
        }
        return type;
    }

    private boolean acceptsArgument(final java.lang.reflect.Type target, final java.lang.reflect.Type source, final Set<TypeVariable<?>> visiting) {
        return acceptsArgument(target, source, visiting, false);
    }

    private boolean acceptsArgument(java.lang.reflect.Type target, java.lang.reflect.Type source, final Set<TypeVariable<?>> visiting,
            final boolean strictWildcardSource) {
        if (target instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
            if (!visiting.add(variable)) {
                return true;
            }
            try {
                return acceptsArgument(bindings.get(variable), source, visiting, strictWildcardSource);
            } finally {
                visiting.remove(variable);
            }
        }
        source = dereference(source);
        if (target instanceof WildcardType || target instanceof TypeVariable<?>) {
            return accepts(target, source, visiting, strictWildcardSource);
        }
        if (source instanceof WildcardType sourceWildcard) {
            if (strictWildcardSource) {
                return false;
            }
            for (java.lang.reflect.Type upper : sourceWildcard.getUpperBounds()) {
                if (!accepts(upper, target, visiting, false)) {
                    return false;
                }
            }
            for (java.lang.reflect.Type lower : sourceWildcard.getLowerBounds()) {
                if (!accepts(target, lower, visiting, false)) {
                    return false;
                }
            }
            return true;
        }
        if (source instanceof TypeVariable<?> sourceVar) {
            if (strictWildcardSource) {
                return sourceVar.equals(target);
            }
            if (!visiting.add(sourceVar)) {
                return true;
            }
            try {
                for (java.lang.reflect.Type bound : sourceVar.getBounds()) {
                    if (!accepts(bound, target, visiting, false)) {
                        return false;
                    }
                }
                return true;
            } finally {
                visiting.remove(sourceVar);
            }
        }
        return raw(target).equals(raw(source)) && accepts(target, source, visiting, strictWildcardSource);
    }

    private java.lang.reflect.Type refineSubtypeWildcardUpper(final ParameterizedType wildcardPt, final java.lang.reflect.Type declBound,
            final TypeVariable<?> ownerVariable) {
        final java.lang.reflect.Type unwrappedBound = unwrapBounds(dereference(declBound));
        if (!(unwrappedBound instanceof ParameterizedType boundPt)) {
            return wildcardPt;
        }
        final Class<?> subClass = (Class<?>) wildcardPt.getRawType();
        final TypeVariable<?>[] subVars = subClass.getTypeParameters();
        final java.lang.reflect.Type[] subArgs = wildcardPt.getActualTypeArguments();
        if (subVars.length == 0 || subVars.length != subArgs.length) {
            return wildcardPt;
        }
        final java.lang.reflect.Type symbolicProjected = asSupertype(new Parameterized(wildcardPt.getOwnerType(), subClass, subVars),
                (Class<?>) boundPt.getRawType());
        if (!(symbolicProjected instanceof ParameterizedType projPt)) {
            return wildcardPt;
        }
        final java.lang.reflect.Type[] projArgs = projPt.getActualTypeArguments();
        final java.lang.reflect.Type[] boundArgs = boundPt.getActualTypeArguments();
        boolean updated = false;
        for (int j = 0, len = Math.min(projArgs.length, boundArgs.length); j < len; j++) {
            if (!(projArgs[j] instanceof TypeVariable<?> tv)) {
                continue;
            }
            int subIdx = -1;
            for (int k = 0; k < subVars.length; k++) {
                if (subVars[k].equals(tv)) {
                    subIdx = k;
                    break;
                }
            }
            if (subIdx < 0 || !(subArgs[subIdx] instanceof WildcardType subWild)) {
                continue;
            }
            final java.lang.reflect.Type targetArg = dereference(boundArgs[j]);
            if (acceptsArgument(targetArg, subWild, new HashSet<>(), true)) {
                continue;
            }
            if (targetArg instanceof WildcardType targetWild) {
                final java.lang.reflect.Type targetUpper = targetWild.getUpperBounds()[0];
                final java.lang.reflect.Type subUpper = subWild.getUpperBounds()[0];
                if (raw(subUpper).isAssignableFrom(raw(targetUpper)) && accepts(subUpper, targetUpper, new HashSet<>(), false)) {
                    final java.lang.reflect.Type[] subLowers = subWild.getLowerBounds();
                    final java.lang.reflect.Type[] targetLowers = targetWild.getLowerBounds();
                    final java.lang.reflect.Type effectiveLower = subLowers.length > 0 ? subLowers[0] : (targetLowers.length > 0 ? targetLowers[0] : null);
                    if (effectiveLower != null && !accepts(targetUpper, effectiveLower, new HashSet<>(), false)) {
                        throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable);
                    }
                    subArgs[subIdx] = new Wildcard(targetUpper, effectiveLower);
                    updated = true;
                }
            } else {
                final java.lang.reflect.Type subUpper = subWild.getUpperBounds()[0];
                if (!accepts(subUpper, targetArg, new HashSet<>(), false)) {
                    throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable);
                }
                for (final java.lang.reflect.Type lower : subWild.getLowerBounds()) {
                    if (!accepts(targetArg, lower, new HashSet<>(), false)) {
                        throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable);
                    }
                }
                subArgs[subIdx] = targetArg;
                updated = true;
            }
        }
        return updated ? new Parameterized(wildcardPt.getOwnerType(), subClass, subArgs) : wildcardPt;
    }

    static boolean isGetterReturnCompatible(final Class<?> wrapperClass, final Field valueField, final Method getter) {
        // An inherited getter of a generic supertype (Base<T>.getValue() in a Wrapper extends Base<String>) erases to the
        // bound of T, and so does any generic return type (<T extends Number & Comparable<T>> T erases to Number only,
        // though it is a Comparable too, and T[] to Number[]). The erased check below is therefore only a shortcut for a
        // plain class return type: the others are checked by isStrictGenericAssignable, which compares erasures itself.
        final boolean inherited = getter.getDeclaringClass() != wrapperClass && getter.getDeclaringClass().isAssignableFrom(wrapperClass);
        if (!inherited && getter.getGenericReturnType() instanceof Class
                && !wrapPrimitive(valueField.getType()).isAssignableFrom(wrapPrimitive(getter.getReturnType()))) {
            return false;
        }
        final ValueTypeResolver declarationResolver = new ValueTypeResolver(wrapperClass, List.of());
        java.lang.reflect.Type getterReturn = getter.getGenericReturnType();
        if (inherited) {
            final java.lang.reflect.Type projectedDeclaring = declarationResolver.asSupertype(
                    wrapperClass.getTypeParameters().length == 0 ? wrapperClass : new Parameterized(wrapperClass, wrapperClass.getTypeParameters()),
                    getter.getDeclaringClass());
            if (projectedDeclaring instanceof ParameterizedType pt) {
                final Map<TypeVariable<?>, java.lang.reflect.Type> map = new HashMap<>();
                final TypeVariable<?>[] vars = getter.getDeclaringClass().getTypeParameters();
                final java.lang.reflect.Type[] args = pt.getActualTypeArguments();
                for (int i = 0, len = Math.min(vars.length, args.length); i < len; i++) {
                    map.put(vars[i], args[i]);
                }
                getterReturn = declarationResolver.substituteInherited(getterReturn, map);
            }
        }
        return declarationResolver.isStrictGenericAssignable(valueField.getGenericType(), getterReturn, new HashSet<>());
    }

    private boolean isStrictGenericAssignable(final java.lang.reflect.Type target, final java.lang.reflect.Type source, final Set<TypeVariable<?>> visiting) {
        if (target.equals(source)) {
            return true;
        }
        if (target instanceof TypeVariable<?> targetVar) {
            if (!(source instanceof TypeVariable<?> sourceVar) || !visiting.add(sourceVar)) {
                return false;
            }
            try {
                for (final java.lang.reflect.Type bound : sourceVar.getBounds()) {
                    if (isStrictGenericAssignable(targetVar, bound, visiting)) {
                        return true;
                    }
                }
                return false;
            } finally {
                visiting.remove(sourceVar);
            }
        }
        if (target instanceof WildcardType wildcard) {
            for (final java.lang.reflect.Type upper : wildcard.getUpperBounds()) {
                if (!isStrictGenericAssignable(upper, source, visiting)) {
                    return false;
                }
            }
            for (final java.lang.reflect.Type lower : wildcard.getLowerBounds()) {
                if (!isStrictGenericAssignable(source, lower, visiting)) {
                    return false;
                }
            }
            return true;
        }
        if (source instanceof TypeVariable<?> sourceVar) {
            // A value of sourceVar is an instance of EVERY bound (T extends Number & Comparable<T>), so one bound that is
            // assignable to target is enough; requiring all of them rejected a Number field with such a getter. Back on a
            // variable already being visited (T extends Comparable<T> read through Comparable<?>), fall back to the
            // erasure, which is what the check compared before it looked at type arguments.
            if (!visiting.add(sourceVar)) {
                return wrapPrimitive(raw(target)).isAssignableFrom(wrapPrimitive(raw(sourceVar)));
            }
            try {
                for (final java.lang.reflect.Type bound : sourceVar.getBounds()) {
                    if (isStrictGenericAssignable(target, bound, visiting)) {
                        return true;
                    }
                }
                return false;
            } finally {
                visiting.remove(sourceVar);
            }
        }
        final Class<?> rawTarget = raw(target);
        final Class<?> rawSource = raw(source);
        if (rawTarget.isArray() && rawSource.isArray()) {
            // Components first: the erasure of T[] (Number[] for T extends Number & Comparable<T>) is not a Comparable<?>[],
            // though every T[] is. A primitive array is assignable only to its own class (int[] is not an Integer[]).
            if (rawTarget.getComponentType().isPrimitive() || rawSource.getComponentType().isPrimitive()) {
                return rawTarget == rawSource;
            }
            final java.lang.reflect.Type tc = target instanceof GenericArrayType ga ? ga.getGenericComponentType() : rawTarget.getComponentType();
            final java.lang.reflect.Type sc = source instanceof GenericArrayType ga ? ga.getGenericComponentType() : rawSource.getComponentType();
            return isStrictGenericAssignable(tc, sc, visiting);
        }
        if (!wrapPrimitive(rawTarget).isAssignableFrom(wrapPrimitive(rawSource))) {
            return false;
        }
        if (target instanceof ParameterizedType ptTarget) {
            final java.lang.reflect.Type projected = asSupertype(source, (Class<?>) ptTarget.getRawType());
            if (projected instanceof ParameterizedType ptSource) {
                final java.lang.reflect.Type[] left = ptTarget.getActualTypeArguments();
                final java.lang.reflect.Type[] right = ptSource.getActualTypeArguments();
                for (int i = 0, len = Math.min(left.length, right.length); i < len; i++) {
                    if (left[i] instanceof WildcardType) {
                        if (!isStrictGenericAssignable(left[i], right[i], visiting)) {
                            return false;
                        }
                    } else if (!left[i].equals(right[i])) {
                        return false;
                    }
                }
                // The owner carries type arguments too: Outer<Integer>.Inner is not an Outer<String>.Inner. A raw owner
                // on either side is not compared, as a raw type is not (List for List<String>).
                if (ptTarget.getOwnerType() instanceof ParameterizedType targetOwner && ptSource.getOwnerType() instanceof ParameterizedType sourceOwner
                        && !isStrictGenericAssignable(targetOwner, sourceOwner, visiting)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Class<?> wrapPrimitive(final Class<?> cls) {
        return cls.isPrimitive() ? ClassUtil.wrap(cls) : cls;
    }

    private Class<?> raw(final java.lang.reflect.Type type) {
        final java.lang.reflect.Type resolved = dereference(type);
        if (resolved instanceof Class<?> cls) {
            return cls;
        } else if (resolved instanceof ParameterizedType pt) {
            return (Class<?>) pt.getRawType();
        } else if (resolved instanceof GenericArrayType array) {
            return Array.newInstance(raw(array.getGenericComponentType()), 0).getClass();
        } else if (resolved instanceof WildcardType wildcard) {
            return raw(wildcard.getUpperBounds()[0]);
        } else if (resolved instanceof TypeVariable<?> variable) {
            return raw(variable.getBounds()[0]);
        }
        return Object.class;
    }

    private record Parameterized(java.lang.reflect.Type owner, Class<?> raw, java.lang.reflect.Type[] arguments) implements ParameterizedType {
        Parameterized(final Class<?> raw, final java.lang.reflect.Type[] arguments) {
            this(raw.getDeclaringClass(), raw, arguments);
        }

        @Override
        public java.lang.reflect.Type[] getActualTypeArguments() {
            return arguments.clone();
        }

        @Override
        public java.lang.reflect.Type getRawType() {
            return raw;
        }

        @Override
        public java.lang.reflect.Type getOwnerType() {
            return owner;
        }

        @Override
        public boolean equals(final Object obj) {
            return this == obj || (obj instanceof ParameterizedType other && Objects.equals(owner, other.getOwnerType())
                    && Objects.equals(raw, other.getRawType()) && Arrays.equals(arguments, other.getActualTypeArguments()));
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(arguments) ^ Objects.hashCode(owner) ^ Objects.hashCode(raw);
        }

        // Type.getTypeName() defaults to toString(), which the exception messages above print. The generated
        // record form ("Parameterized[raw=..., arguments=[Ljava.lang.reflect.Type;@1b6d3586]") hid the arguments.
        @Override
        public String toString() {
            final StringBuilder result = new StringBuilder(
                    owner instanceof ParameterizedType ? owner.getTypeName() + "$" + raw.getSimpleName() : raw.getTypeName());
            if (arguments.length == 0) {
                return result.toString();
            }
            result.append('<');
            for (int i = 0; i < arguments.length; i++) {
                if (i > 0) {
                    result.append(", ");
                }
                result.append(arguments[i].getTypeName());
            }
            return result.append('>').toString();
        }
    }

    private record GenericArray(java.lang.reflect.Type component) implements GenericArrayType {
        @Override
        public java.lang.reflect.Type getGenericComponentType() {
            return component;
        }

        @Override
        public boolean equals(final Object obj) {
            return this == obj || (obj instanceof GenericArrayType other && Objects.equals(component, other.getGenericComponentType()));
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(component);
        }

        @Override
        public String toString() {
            return component.getTypeName() + "[]";
        }
    }

    private record Wildcard(java.lang.reflect.Type upper, java.lang.reflect.Type lower) implements WildcardType {
        @Override
        public java.lang.reflect.Type[] getUpperBounds() {
            return new java.lang.reflect.Type[] { upper };
        }

        @Override
        public java.lang.reflect.Type[] getLowerBounds() {
            return lower == null ? new java.lang.reflect.Type[0] : new java.lang.reflect.Type[] { lower };
        }

        @Override
        public boolean equals(final Object obj) {
            return this == obj || (obj instanceof WildcardType other && Arrays.equals(getLowerBounds(), other.getLowerBounds())
                    && Arrays.equals(getUpperBounds(), other.getUpperBounds()));
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(getLowerBounds()) ^ Arrays.hashCode(getUpperBounds());
        }

        @Override
        public String toString() {
            if (lower != null) {
                return "? super " + lower.getTypeName();
            }
            return upper == Object.class ? "?" : "? extends " + upper.getTypeName();
        }
    }
}
