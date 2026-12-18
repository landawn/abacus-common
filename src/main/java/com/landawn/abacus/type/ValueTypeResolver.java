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

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.InternalUtil;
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

    // Refining an open slot needs only an overlap. A creator receives the value parsed through
    // its upper bound. A factory return has no such conversion and must satisfy the declaration.
    private enum Comparison {
        OVERLAP, PARSED, DECLARED
    }

    private static final ThreadLocal<PendingValue> RESOLVING_VALUES = new ThreadLocal<>();

    private static final String[] EMPTY_STRING_ARRAY = new String[0];
    private static final int MAX_RESOLVING_DEPTH = 64;

    private record PendingValue(Class<?> wrapper, String name, String[] argNames, boolean raw, PendingValue previous) {
        // Repeated visits to the same parameterized wrapper are non-terminating when every argument
        // is unchanged or strictly embeds the earlier argument (e.g. Branch<T> -> Branch<List<T>>,
        // Head<T> -> Tail<T[]> -> Head<T[]>). Unrelated finite subclass chains (Box -> Base ->
        // Box<Sub<String>> -> Sub<String>) do not embed the earlier argument and terminate cleanly.
        private boolean expandsFrom(final Class<?> targetWrapper, final String[] currentArgs, final boolean currentRaw) {
            if (wrapper != targetWrapper || raw || currentRaw || argNames.length == 0 || argNames.length != currentArgs.length) {
                return false;
            }
            boolean grew = false;
            for (int i = 0; i < argNames.length; i++) {
                if (currentArgs[i].equals(argNames[i])) {
                    continue;
                }
                if (!embedsType(currentArgs[i], argNames[i])) {
                    return false;
                }
                grew = true;
            }
            return grew;
        }

        private static boolean embedsType(final String outer, final String inner) {
            final int innerLen = inner.length();
            final int outerLen = outer.length();
            if (innerLen == 0 || outerLen <= innerLen) {
                return false;
            }
            for (int idx = outer.indexOf(inner); idx >= 0; idx = outer.indexOf(inner, idx + 1)) {
                final boolean leftOk = idx == 0 || isTypeBoundary(outer.charAt(idx - 1));
                final int end = idx + innerLen;
                final boolean rightOk = end == outerLen || isTypeBoundary(outer.charAt(end));
                if (leftOk && rightOk) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isTypeBoundary(final char ch) {
            return ch == '<' || ch == '>' || ch == ',' || ch == '[' || ch == ']' || ch == ' ';
        }
    }

    private final Class<?> wrapper;
    private final Map<TypeVariable<?>, java.lang.reflect.Type> bindings;
    // Keep the handler name as well as the Java type. For example, a Bytes argument must
    // bind a byte[] creator parameter while retaining its Base64 text representation.
    private final Map<TypeVariable<?>, String> handlerNames;
    private final Map<TypeVariable<?>, Type<?>> formatHandlers;
    private final Set<TypeVariable<?>> narrowedVariables;
    boolean valueUsesArguments;

    /**
     * @throws IllegalArgumentException if {@code wrapper} or {@code arguments} is {@code null}, or a wildcard type
     *         argument contradicts its declared type-variable bound
     */
    ValueTypeResolver(final Class<?> wrapper, final List<Type<?>> arguments) throws IllegalArgumentException {
        this(wrapper, arguments, null);
    }

    ValueTypeResolver(final Class<?> wrapper, final List<Type<?>> arguments, final java.lang.reflect.Type[] declarations) {
        N.checkArgNotNull(wrapper, cs.wrapper);
        N.checkArgNotNull(arguments, cs.arguments);

        this.wrapper = wrapper;
        bindings = new LinkedHashMap<>();
        if (arguments.isEmpty()) {
            handlerNames = Map.of();
            formatHandlers = Map.of();
            narrowedVariables = Set.of();
            return;
        }

        handlerNames = new HashMap<>();
        final TypeVariable<?>[] variables = wrapper.getTypeParameters();
        formatHandlers = new HashMap<>();
        for (int i = 0; i < Math.min(variables.length, arguments.size()); i++) {
            final Type<?> argument = arguments.get(i);
            final java.lang.reflect.Type reflected = declarations == null ? reflectionType(argument, variables[i]) : declarations[i];
            bindings.put(variables[i], reflected);

            if (selectsFormatHandler(argument)) {
                // "? extends XML<T>" is resolved through its upper bound (see parsingName), so that bound's handler is kept
                final String name = argument.name();

                if (name.startsWith(WILDCARD_EXTENDS)) {
                    final Type<?> upper = TypeFactory.upperBound(argument);
                    handlerNames.put(variables[i], containsPasswordType(upper) ? overlayHandlers(upper, reflectionType(upper)) : upper.name());
                    formatHandlers.put(variables[i], upper);
                } else {
                    handlerNames.put(variables[i], containsPasswordType(argument) ? overlayHandlers(argument, reflected) : name);
                    formatHandlers.put(variables[i], argument);
                }
            }
        }

        // Narrow wildcard bindings to a fixed point so chained bounds (S extends List<Long>, T extends S)
        // converge regardless of declaration order, without clobbering narrower wildcards.
        narrowedVariables = new HashSet<>();
        final int maxPasses = Math.max(1, bindings.size());

        for (int pass = 0; pass < maxPasses; pass++) {
            boolean changed = false;

            for (final Map.Entry<TypeVariable<?>, java.lang.reflect.Type> entry : bindings.entrySet()) {
                if (entry.getValue() instanceof WildcardType wildcard) {
                    final java.lang.reflect.Type wildcardUpper = wildcard.getUpperBounds()[0];
                    final java.lang.reflect.Type declBound = entry.getKey().getBounds()[0];

                    final Class<?> rawUpper = raw(wildcardUpper);
                    final Class<?> rawBound = raw(declBound);

                    if (rawUpper.isAssignableFrom(rawBound) || rawBound.isAssignableFrom(rawUpper)) {
                        final java.lang.reflect.Type refinedUpper = narrowerUpper(wildcardUpper, declBound, entry.getKey());
                        if (!refinedUpper.equals(wildcardUpper)) {
                            final java.lang.reflect.Type[] lower = wildcard.getLowerBounds();
                            entry.setValue(ReflectiveTypes.wildcard(new java.lang.reflect.Type[] { refinedUpper }, lower));
                            narrowedVariables.add(entry.getKey());
                            changed = true;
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
            // Keep the supplied format handler alongside narrowedVariables so isolated/colliding
            // bounds can overlay the format directly onto the narrowed reflection type in valueType().
            final Type<?> supplied = formatHandlers.get(variable);
            if (supplied != null) {
                handlerNames.put(variable, overlayHandlers(supplied, bindings.get(variable)));
            }
        }
    }

    private static java.lang.reflect.Type reflectionType(final Type<?> type) {
        return reflectionType(type, null);
    }

    private static java.lang.reflect.Type reflectionType(final Type<?> type, final TypeVariable<?> variable) {
        // Most handlers' reflectType() returns only their raw class; reconstruct nested metadata.
        final String name = type.name();
        if (name.startsWith("? extends ")) {
            return ReflectiveTypes.wildcard(reflectionType(TypeFactory.upperBound(type), variable), null);
        } else if (name.startsWith("? super ")) {
            return ReflectiveTypes.wildcard(Object.class, reflectionType(TypeFactory.lowerBound(type)));
        } else if (name.equals("?")) {
            return ReflectiveTypes.wildcard(Object.class, null);
        }
        if (type instanceof JSONType || type instanceof XMLType) {
            // JSON<T> / XML<T>: javaType() is already T's class and T is the only parameter type, so it is not a type
            // argument of javaType() (JSON<List<Long>> is a List<Long>, not a List<List<Long>>). The handler itself (its
            // JSON/XML format) is kept apart, in handlerNames, for valueType().
            return reflectionType(type.parameterTypes().get(0), variable);
        }
        if (type.isArray()) {
            return ReflectiveTypes.array(reflectionType(type.elementType()));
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
        final java.lang.reflect.Type[] arguments = new java.lang.reflect.Type[parameters.size()];
        for (int i = 0; i < arguments.length; i++) {
            arguments[i] = reflectionType(parameters.get(i));
        }
        final java.lang.reflect.Type[] declared = ContainerLayout.declaredArguments(javaType, arguments, variable);
        return declared.length == 0 && !(owner instanceof ParameterizedType) ? javaType : ReflectiveTypes.parameterized(owner, javaType, declared);
    }

    // The arguments in a collection or map handler describe its element or key/value
    // slots. Java subclasses may fix, wrap or reorder those slots. Cache only their
    // symbolic declaration, never caller-supplied classes or named handlers.
    static final class ContainerLayout {
        private static final ContainerLayout DIRECT = new ContainerLayout(null, null, null);
        private static final ClassValue<ContainerLayout> LAYOUTS = new ClassValue<>() {
            @Override
            protected ContainerLayout computeValue(final Class<?> type) {
                final boolean map = Map.class.isAssignableFrom(type);
                // Spring's generic arguments describe K and V, although its Map view is Map<K, List<V>>.
                final Class<?> parameters = map ? InternalUtil.mapParameterSource(type) : Collection.class;
                final ValueTypeResolver resolver = new ValueTypeResolver(type, List.of());
                if (resolver.asSupertype(type, parameters) instanceof ParameterizedType view) {
                    final TypeVariable<?>[] variables = type.getTypeParameters();
                    final java.lang.reflect.Type[] slots = view.getActualTypeArguments();
                    if (!Arrays.equals(slots, variables)) {
                        return new ContainerLayout(type, variables, slots);
                    }
                }
                return DIRECT;
            }
        };

        private final Class<?> type;
        private final TypeVariable<?>[] variables;
        private final java.lang.reflect.Type[] slots;

        private ContainerLayout(final Class<?> type, final TypeVariable<?>[] variables, final java.lang.reflect.Type[] slots) {
            this.type = type;
            this.variables = variables;
            this.slots = slots;
        }

        static ContainerLayout of(final Class<?> type) {
            // Include java.base containers too: ConcurrentHashMap.KeySetView<K, V> is a Set<K>
            // with 2 type parameters and only 1 Collection element slot (standard containers cache as DIRECT).
            if (!(Collection.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type))) {
                return null;
            }

            final ContainerLayout layout = LAYOUTS.get(type);
            return layout == DIRECT ? null : layout;
        }

        boolean accepts(final int argumentCount) {
            return variables.length == argumentCount;
        }

        // Pages<Integer> can hide a fixed Item in its actual element Map<Item, Integer>.
        // Follow inherited slots too, including a further subclass such as List<Pages<T>>.
        static boolean hasNameCollision(final Class<?> type) {
            if (TypeFactory.hasClassNameCollision(type)) {
                return true;
            }

            final ContainerLayout layout = of(type);
            return layout != null && layout.references(TypeFactory::hasClassNameCollision, new HashSet<>());
        }

        static java.lang.reflect.Type[] arguments(final ParameterizedType declaration) {
            final Class<?> raw = (Class<?>) declaration.getRawType();
            final ContainerLayout layout = of(raw);
            if (layout != null) {
                final Class<?> parameters = layout.slots.length == 1 ? Collection.class : InternalUtil.mapParameterSource(raw);
                final ValueTypeResolver resolver = new ValueTypeResolver(raw, List.of());
                if (resolver.asSupertype(declaration, parameters) instanceof ParameterizedType projected) {
                    return projected.getActualTypeArguments();
                }
            }
            return declaration.getActualTypeArguments();
        }

        String name(final String prefix, final ParameterizedType declaration, final Set<java.lang.reflect.Type> visiting, final boolean keepArrayFormats,
                final Function<java.lang.reflect.Type, String> argumentName) {
            final Map<TypeVariable<?>, String> names;
            if (variables.length == 1 && !(declaration.getOwnerType() instanceof ParameterizedType)) {
                names = Map.of(variables[0], argumentName.apply(declaration.getActualTypeArguments()[0]));
            } else {
                // A member class may take a slot from its enclosing declaration,
                // e.g. Ledger<K>.Entries<V> extends LinkedHashMap<K, V>.
                names = new HashMap<>();
                for (java.lang.reflect.Type current = declaration; current instanceof ParameterizedType pt; current = pt.getOwnerType()) {
                    final TypeVariable<?>[] vars = current == declaration ? variables : ((Class<?>) pt.getRawType()).getTypeParameters();
                    final java.lang.reflect.Type[] arguments = pt.getActualTypeArguments();
                    for (int i = 0, len = Math.min(vars.length, arguments.length); i < len; i++) {
                        names.put(vars[i], argumentName.apply(arguments[i]));
                    }
                }
            }

            // Caller-supplied arguments are complete before entering this declaration.
            // A second visit here can only come from a cycle in the declared layout.
            if (!visiting.add(type)) {
                throw new IllegalArgumentException("Recursive container declaration in " + type.getName());
            }

            try {
                final ValueTypeResolver resolver = new ValueTypeResolver(type, names);
                final int mode = keepArrayFormats ? HANDLERS_ALL : HANDLERS_PARSEABLE;
                final String first = resolver.parsingName(slots[0], visiting, mode);
                return slots.length == 1 ? prefix + "<" + first + ">" : prefix + "<" + first + ", " + resolver.parsingName(slots[1], visiting, mode) + ">";
            } finally {
                visiting.remove(type);
            }
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        static Type<?> fixed(final Class<?> type) {
            // EnumMap has a dedicated constructor and validates a configured key
            // against the subclass declaration. Keep that configuration visible.
            if (EnumMap.class.isAssignableFrom(type)) {
                return null;
            }
            final ContainerLayout layout = of(type);
            if (layout == null || layout.variables.length != 0) {
                return null;
            }

            // Fixed tree-like classes used to work with raw Object slots. Keep
            // those slots when constructing a fully typed handler would require
            // the handler itself, directly or through another declaration.
            if (layout.references(cls -> cls == type, new HashSet<>())) {
                return null;
            }

            final ValueTypeResolver resolver = new ValueTypeResolver(type, List.of());
            final Type<?> first = resolver.valueType(layout.slots[0]);
            return layout.slots.length == 1 ? new CollectionType(type, first, true) : new MapType(type, first, resolver.valueType(layout.slots[1]), null, true);
        }

        private boolean references(final Predicate<Class<?>> target, final Set<java.lang.reflect.Type> seen) {
            for (final java.lang.reflect.Type slot : slots) {
                if (references(slot, target, seen)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean references(final java.lang.reflect.Type slot, final Predicate<Class<?>> target, final Set<java.lang.reflect.Type> seen) {
            if (slot instanceof Class<?> cls && target.test(cls)) {
                return true;
            }
            if (!seen.add(slot)) {
                return false;
            }
            if (slot instanceof ParameterizedType pt) {
                for (final java.lang.reflect.Type argument : pt.getActualTypeArguments()) {
                    if (references(argument, target, seen)) {
                        return true;
                    }
                }
                return references(pt.getRawType(), target, seen) || pt.getOwnerType() instanceof ParameterizedType owner && references(owner, target, seen);
            } else if (slot instanceof GenericArrayType array) {
                return references(array.getGenericComponentType(), target, seen);
            } else if (slot instanceof WildcardType wildcard) {
                return references(wildcard.getUpperBounds()[0], target, seen);
            } else if (slot instanceof TypeVariable<?> variable) {
                // A raw wrapper supplies the first upper bound, including for a nested List<T>.
                return references(variable.getBounds()[0], target, seen);
            } else if (slot instanceof Class<?> cls) {
                if (cls.isArray()) {
                    return references(cls.getComponentType(), target, seen);
                }
                final ContainerLayout layout = of(cls);
                return layout != null && layout.references(target, seen);
            }
            return false;
        }

        static java.lang.reflect.Type[] declaredArguments(final Class<?> type, final java.lang.reflect.Type[] slots) {
            return declaredArguments(type, slots, null);
        }

        static java.lang.reflect.Type[] declaredArguments(final Class<?> type, final java.lang.reflect.Type[] slots, final TypeVariable<?> variable) {
            final ContainerLayout layout = of(type);
            if (layout == null || slots.length != layout.slots.length) {
                return slots;
            }
            if (layout.variables.length == 0) {
                return layout.variables;
            }

            final ValueTypeResolver resolver = new ValueTypeResolver(type, List.of());
            for (int i = 0; i < slots.length; i++) {
                resolver.infer(layout.slots[i], slots[i], type);
            }

            final java.lang.reflect.Type[] result = new java.lang.reflect.Type[layout.variables.length];
            for (int i = 0; i < result.length; i++) {
                final java.lang.reflect.Type binding = resolver.bindings.get(layout.variables[i]);

                // An unused argument such as T in Codes<T> extends ArrayList<String>
                // cannot be inferred from a slot. Recover it from a wrapper bound if present.
                if (binding == null && variable != null && variable.getBounds()[0] instanceof ParameterizedType bound && bound.getRawType() == type) {
                    result[i] = bound.getActualTypeArguments()[i];
                } else {
                    result[i] = binding == null ? Object.class : binding;
                }
            }
            return result;
        }
    }

    private ValueTypeResolver(final Class<?> wrapper, final Map<TypeVariable<?>, String> handlerNames) {
        this.wrapper = wrapper;
        this.handlerNames = handlerNames;
        formatHandlers = Map.of();
        bindings = Map.of();
        narrowedVariables = Set.of();
    }

    static String enclosingOwnerName(final String typeName) {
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
    static List<Type<?>> expandedParameterTypes(final Type<?> type) {
        final List<Type<?>> parameters = type.parameterTypes();
        if (type instanceof MultimapType && parameters.size() == 2 && type.javaType().getTypeParameters().length == 3
                && parameters.get(1).elementType() != null) {
            return List.of(parameters.get(0), parameters.get(1).elementType(), parameters.get(1));
        }
        if (type instanceof MapType<?, ?, ?> mapType && mapType.isSpringMultiValueMap() && parameters.size() == 2 && parameters.get(1).elementType() != null) {
            // Bug fix: MapType stores a Spring MultiValueMap<K, V>'s value type as List<V>, so using it directly as the
            // second type argument bound the wrapper's variable to MultiValueMap<K, List<V>> and valueType() rebuilt a
            // handler whose map value type was List<List<V>>. The declared type argument is V (same rule as
            // ObjectArrayType.resolveReflectType).
            return List.of(parameters.get(0), parameters.get(1).elementType());
        }
        return parameters;
    }

    private static boolean containsPasswordType(final Type<?> type) {
        if (type instanceof PasswordType) {
            return true;
        } else if (type.name().startsWith(WILDCARD_EXTENDS)) {
            return containsPasswordType(TypeFactory.upperBound(type));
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
        if (type instanceof JSONType || type instanceof XMLType || type instanceof ClazzType || TypeFactory.isNamedScalarEncoding(type)) {
            return true;
        } else if (type.name().startsWith(WILDCARD_EXTENDS)) {
            // an upper-bounded wildcard is read and written through its bound: "? extends XML<T>" keeps the XML format
            return selectsFormatHandler(TypeFactory.upperBound(type));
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
        } else if (TypeFactory.isNamedScalarEncoding(handler)) {
            return handler.name();
        } else if (!selectsFormatHandler(handler)) {
            return parsingName(bound, new HashSet<>());
        } else if (handler.name().startsWith(WILDCARD_EXTENDS)) {
            return overlayHandlers(TypeFactory.upperBound(handler), bound);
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

        if (!(bound instanceof ParameterizedType parameterized) || !handler.javaType().isAssignableFrom(boundClass)) {
            return parsingName(bound, new HashSet<>());
        }

        // Preserve any parameterized owner type (e.g. Outer<String>.Inner<XML<Long>>) using canonical '.' syntax.
        final java.lang.reflect.Type ownerType = parameterized.getOwnerType();
        final String prefix = ownerType != null ? parsingName(ownerType, new HashSet<>()) + "." + boundClass.getSimpleName()
                : parsingName(boundClass, new HashSet<>());

        // A map or collection handler always lists the physical slots. A subclass
        // may fix a key (Labels<V>), reverse K and V, inherit slots from its enclosing
        // parameterized owner (Ledger<K>.Amounts extends ArrayList<K>), or wrap one in a List.
        final ContainerLayout layout = ContainerLayout.of(boundClass);
        final Class<?> parameterSource = handler.isMap() ? InternalUtil.mapParameterSource(boundClass) : Collection.class;
        final boolean listValues = handler.isMap() && parameterSource != Map.class;
        if ((handler.isMap() || handler.isCollection()) && (listValues || layout != null || ContainerLayout.of(handler.javaType()) != null)
                && asSupertype(bound, parameterSource) instanceof ParameterizedType view) {
            final java.lang.reflect.Type[] slots = view.getActualTypeArguments();
            if (slots.length == handler.parameterTypes().size()) {
                final String[] names = new String[slots.length];
                for (int i = 0; i < slots.length; i++) {
                    // A Map<K, List<V>> handler can also refine a Spring declaration.
                    final Type<?> slot = handler.parameterTypes().get(i);
                    final Type<?> argument = i == 1 && listValues && slot.elementType() != null ? slot.elementType() : slot;
                    names[i] = layout != null && layout.slots[i].equals(slots[i]) ? parsingName(slots[i], new HashSet<>())
                            : overlayHandlers(argument, slots[i]);
                }
                return prefix + "<" + String.join(", ", names) + ">";
            }
        }

        if (boundVariables.length == 0) {
            return parsingName(bound, new HashSet<>());
        }

        final java.lang.reflect.Type[] boundArguments = parameterized.getActualTypeArguments();
        final String[] names = new String[boundArguments.length];

        for (int k = 0; k < boundArguments.length; k++) {
            names[k] = parsingName(boundArguments[k], new HashSet<>());
        }

        // Which handler argument does each of the bound class's own type variables feed (ArrayList<E> -> List<E>)?
        final java.lang.reflect.Type view = asSupertype(ReflectiveTypes.parameterized(boundClass, boundVariables), handler.javaType());
        // Expand 2-argument MultimapType shorthand [K, V] to [K, E, V] so positions align with Multimap's 3 type parameters.
        final List<Type<?>> handlerArguments = expandedParameterTypes(handler);

        if (view instanceof ParameterizedType projected) {
            final java.lang.reflect.Type[] viewArguments = projected.getActualTypeArguments();

            for (int j = 0; j < Math.min(viewArguments.length, handlerArguments.size()); j++) {
                for (int k = 0; k < boundVariables.length; k++) {
                    if (boundVariables[k].equals(viewArguments[j]) && selectsFormatHandler(handlerArguments.get(j))) {
                        names[k] = overlayHandlers(handlerArguments.get(j), boundArguments[k]);
                    }
                }
            }
        }

        return prefix + "<" + String.join(", ", names) + ">";
    }

    // Builds the resolved Type<?> counterpart of overlayHandlers when the narrowed bound carries
    // classes requiring class-loader identity (isolated or colliding), so format handlers such as
    // BooleanChar, JSON<...>, XML<...>, Base64Encoded, Password(...) are never dropped.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Type<?> overlayType(final Type<?> handler, java.lang.reflect.Type bound) {
        if (handler instanceof JSONType) {
            return new JSONType<>(overlayType(handler.parameterTypes().get(0), bound));
        } else if (handler instanceof XMLType) {
            return new XMLType<>(overlayType(handler.parameterTypes().get(0), bound));
        } else if (handler instanceof PasswordType) {
            return handler;
        } else if (TypeFactory.isNamedScalarEncoding(handler)) {
            if (handler instanceof EnumType<?> enumType) {
                final Class<?> boundClass = raw(bound);
                if (boundClass != enumType.javaType() && boundClass.isEnum()) {
                    return new EnumType(boundClass, enumType.enumerated());
                }
            }
            return handler;
        } else if (!selectsFormatHandler(handler)) {
            return resolveOverlaySlot(bound);
        } else if (handler.name().startsWith(WILDCARD_EXTENDS)) {
            return overlayType(TypeFactory.upperBound(handler), bound);
        }

        bound = unwrapBounds(bound);

        if (handler instanceof ClazzType) {
            final java.lang.reflect.Type projected = asSupertype(bound, Class.class);
            if (projected instanceof ParameterizedType pt && pt.getActualTypeArguments().length == 1) {
                final Type<?> target = overlayType(handler.parameterTypes().get(0), pt.getActualTypeArguments()[0]);
                // Avoid string re-parsing when the target (or any nested arg/component/owner) needs
                // class-loader identity, which would pollute typePool or bind a colliding class.
                if (!TypeFactory.needsClassIdentity(target)) {
                    return TypeFactory.getType(ClazzType.CLAZZ + "<" + target.name() + ">");
                }
            }
            return handler;
        }

        if (handler.isArray()) {
            final java.lang.reflect.Type component = bound instanceof GenericArrayType array ? array.getGenericComponentType()
                    : bound instanceof Class<?> cls && cls.isArray() ? cls.getComponentType() : null;

            return component == null ? TypeFactory.getType(substituteBindings(bound))
                    : TypeFactory.buildArrayType(overlayType(handler.elementType(), component));
        }

        final Class<?> boundClass = raw(bound);
        final TypeVariable<?>[] boundVariables = boundClass.getTypeParameters();

        if (!(bound instanceof ParameterizedType parameterized) || !handler.javaType().isAssignableFrom(boundClass)) {
            return TypeFactory.getType(substituteBindings(bound));
        }

        final ContainerLayout layout = ContainerLayout.of(boundClass);
        final Class<?> parameterSource = handler.isMap() ? InternalUtil.mapParameterSource(boundClass) : Collection.class;
        final boolean listValues = handler.isMap() && parameterSource != Map.class;
        if ((handler.isMap() || handler.isCollection()) && (listValues || layout != null || ContainerLayout.of(handler.javaType()) != null)
                && asSupertype(bound, parameterSource) instanceof ParameterizedType view) {
            final java.lang.reflect.Type[] viewSlots = view.getActualTypeArguments();
            if (viewSlots.length == handler.parameterTypes().size()) {
                final Type<?>[] resolvedSlots = new Type<?>[viewSlots.length];
                for (int i = 0; i < viewSlots.length; i++) {
                    final Type<?> slot = handler.parameterTypes().get(i);
                    final Type<?> argument = i == 1 && listValues && slot.elementType() != null ? slot.elementType() : slot;
                    resolvedSlots[i] = layout != null && layout.slots[i].equals(viewSlots[i]) ? resolveOverlaySlot(viewSlots[i])
                            : overlayType(argument, viewSlots[i]);
                }
                return TypeFactory.resolvedType(overlayHandlers(handler, bound), (ParameterizedType) substituteBindings(parameterized), resolvedSlots);
            }
        }

        if (boundVariables.length == 0) {
            return TypeFactory.getType(substituteBindings(bound));
        }

        final java.lang.reflect.Type[] boundArguments = parameterized.getActualTypeArguments();
        final Type<?>[] resolvedSlots = new Type<?>[boundArguments.length];

        final java.lang.reflect.Type view = asSupertype(ReflectiveTypes.parameterized(boundClass, boundVariables), handler.javaType());
        final List<Type<?>> handlerArguments = expandedParameterTypes(handler);

        if (view instanceof ParameterizedType projected) {
            final java.lang.reflect.Type[] viewArguments = projected.getActualTypeArguments();

            for (int j = 0; j < Math.min(viewArguments.length, handlerArguments.size()); j++) {
                for (int k = 0; k < boundVariables.length; k++) {
                    if (boundVariables[k].equals(viewArguments[j]) && selectsFormatHandler(handlerArguments.get(j))) {
                        resolvedSlots[k] = overlayType(handlerArguments.get(j), boundArguments[k]);
                    }
                }
            }
        }

        for (int k = 0; k < boundArguments.length; k++) {
            if (resolvedSlots[k] == null) {
                resolvedSlots[k] = resolveOverlaySlot(boundArguments[k]);
            }
        }

        return TypeFactory.resolvedType(overlayHandlers(handler, bound), (ParameterizedType) substituteBindings(parameterized), resolvedSlots);
    }

    // Resolve non-overlaid generic slots through valueType so bound TypeVariables keep
    // both their substituted class identity and any supplied format handlers (e.g. JSON<Item>).
    private Type<?> resolveOverlaySlot(final java.lang.reflect.Type slot) {
        if (slot instanceof Class<?>) {
            return TypeFactory.getType(slot);
        }
        final boolean used = valueUsesArguments;
        try {
            return valueType(slot);
        } finally {
            valueUsesArguments = used;
        }
    }

    @SuppressWarnings("unchecked")
    Type<Object> valueType(final java.lang.reflect.Type member) {
        if (member instanceof WildcardType wildcard) {
            // The upper bound can be a structured handler with its own named arguments.
            return valueType(wildcard.getUpperBounds()[0]);
        }
        if (member instanceof GenericArrayType array) {
            // Build generic arrays via the resolved component handler so parameterized/enum/password component
            // handlers (whose name() contains "(...)") do not fail TypeAttrParser on "name[]".
            return (Type<Object>) TypeFactory.buildArrayType(valueType(array.getGenericComponentType()));
        }

        final Set<java.lang.reflect.Type> visiting = new HashSet<>();
        final String name = parsingName(member, visiting);

        if (!bindings.isEmpty() && !(member instanceof Class<?>)) {
            // A parameter may be unrelated to the value, or may bind it to its
            // existing bound. Keep the original XML shape in both cases. Compare
            // names, not just Java classes, so a named text format still wins.
            if (member instanceof TypeVariable<?> variable && !handlerNames.containsKey(variable) && variable.getBounds()[0] instanceof Class<?> bound
                    && bindings.get(variable) instanceof Class<?> actual) {
                valueUsesArguments = actual != bound;
            } else {
                valueUsesArguments = !name.equals(new ValueTypeResolver(wrapper, Map.of()).parsingName(member, new HashSet<>()));
            }
        }

        if (member instanceof ParameterizedType parameterized && !name.equals(parsingName(member, new HashSet<>(), HANDLERS_ALL))) {
            valueUsesArguments = true;
            // Fix (review 2026-11-26): an array of a "(...)" handler (Password(MD5)[], DayOfWeek(ORDINAL)[]) nested in a
            // parameterized type has no type-name syntax (TypeAttrParser rejects "name(...)[]"), so List<T[]> bound to
            // Password(MD5) failed with IllegalArgumentException. A plain collection is built from its element handler
            // instead, keeping the handler; elsewhere name already reads that array as its underlying Java type.
            final Type<Object> collectionType = collectionValueType(parameterized);

            if (collectionType != null) {
                return collectionType;
            }
        }

        final Type<?> cached = TypeFactory.getTypeIfPresent(name);
        final java.lang.reflect.Type payload = unwrapBounds(member);
        final java.lang.reflect.Type bound = substituteBindings(payload);
        if (cached != null && !ContainerLayout.references(bound, TypeFactory::requiresIdentity, visiting)) {
            return (Type<Object>) cached;
        }

        final PendingValue previous = RESOLVING_VALUES.get();
        final TypeVariable<?>[] wrapperVars = wrapper.getTypeParameters();
        final String[] argNames = wrapperVars.length == 0 ? EMPTY_STRING_ARRAY : new String[wrapperVars.length];
        for (int i = 0; i < wrapperVars.length; i++) {
            argNames[i] = parsingName(wrapperVars[i], new HashSet<>());
        }
        final boolean rawWrapper = bindings.isEmpty();
        int depth = 0;
        for (PendingValue p = previous; p != null; p = p.previous) {
            if (++depth >= MAX_RESOLVING_DEPTH || p.name.equals(name) || p.expandsFrom(wrapper, argNames, rawWrapper)) {
                throw new IllegalArgumentException("Recursive value declaration in " + wrapper.getName());
            }
        }

        RESOLVING_VALUES.set(new PendingValue(wrapper, name, argNames, rawWrapper, previous));
        try {
            final Type<Object> shared = TypeFactory.trySharedType(name, null, null, () -> {
                visiting.clear();
                return ContainerLayout.references(bound, TypeFactory::requiresIdentity, visiting);
            });
            if (shared != null) {
                return shared;
            }

            // A wrapper may forward a resolved argument to another wrapper, e.g.
            // Box<Map<BooleanChar, Item>>, or narrow a wildcard carrying format handlers
            // onto a bound that requires class identity.
            if (member instanceof TypeVariable<?> variable) {
                final Type<?> supplied = formatHandlers.get(variable);
                if (supplied != null) {
                    return (Type<Object>) (narrowedVariables.contains(variable) ? overlayType(supplied, bindings.get(variable)) : supplied);
                }
            }

            if (member instanceof ParameterizedType parameterized && bound instanceof ParameterizedType declaration) {
                // Map<T, Item> may need both a named format for T and a fixed Item from the declaring loader.
                // Neither the erased classes nor the spelling alone captures both. Resolve the physical slots
                // separately, without letting a nested lookup overwrite the enclosing member's XML metadata.
                final boolean used = valueUsesArguments;
                try {
                    final java.lang.reflect.Type[] projected = ContainerLayout.arguments(parameterized);
                    final Type<?>[] slots = new Type<?>[projected.length];
                    for (int i = 0; i < slots.length; i++) {
                        slots[i] = valueType(projected[i]);
                    }
                    return TypeFactory.resolvedType(name, declaration, slots);
                } finally {
                    valueUsesArguments = used;
                }
            }

            return TypeFactory.getType(bound);
        } finally {
            if (previous == null) {
                RESOLVING_VALUES.remove();
            } else {
                RESOLVING_VALUES.set(previous);
            }
        }
    }

    /**
     * The {@code CollectionType} for {@code parameterized} built from its resolved element handler, or {@code null} if
     * {@code parameterized} is not a collection class that {@link TypeFactory} itself handles with a plain
     * {@code CollectionType}.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Type<Object> collectionValueType(final ParameterizedType parameterized) {
        if (!(parameterized.getRawType() instanceof Class<?> rawClass) || !Collection.class.isAssignableFrom(rawClass)
                || rawClass.getTypeParameters().length != parameterized.getActualTypeArguments().length
                || parameterized.getOwnerType() instanceof ParameterizedType || TypeFactory.getType(rawClass).getClass() != CollectionType.class
                || !(asSupertype(parameterized, Collection.class) instanceof ParameterizedType collection)) {
            return null;
        }

        // Days<T> extends ArrayList<T[]> needs the array handler for each
        // element. Its first Java type argument describes only the component.
        java.lang.reflect.Type element = collection.getActualTypeArguments()[0];

        while (element instanceof WildcardType wildcard) {
            // as in parsingName: only the upper bound constrains the element
            element = wildcard.getUpperBounds()[0];
        }

        return new CollectionType(rawClass, valueType(element));
    }

    private String parsingName(final java.lang.reflect.Type type, final Set<java.lang.reflect.Type> visiting) {
        return parsingName(type, visiting, HANDLERS_PARSEABLE);
    }

    private String parsingName(final java.lang.reflect.Type type, final Set<java.lang.reflect.Type> visiting, final int handlers) {
        if (type instanceof TypeVariable<?> variable) {
            final String handlerName = handlers == HANDLERS_NONE ? null : handlerNames.get(variable);

            if (handlerName != null) {
                return handlerName;
            }

            if (!visiting.add(variable)) {
                return Object.class.getName();
            }
            try {
                final java.lang.reflect.Type binding = bindings.get(variable);
                return parsingName(binding == null ? variable.getBounds()[0] : binding, visiting, handlers);
            } finally {
                visiting.remove(variable);
            }
        } else if (type instanceof WildcardType wildcard) {
            // A lower bound does not constrain the runtime value; only the upper bound is safe to parse.
            return parsingName(wildcard.getUpperBounds()[0], visiting, handlers);
        } else if (type instanceof GenericArrayType array) {
            final String component = parsingName(array.getGenericComponentType(), visiting, handlers);

            // An unbounded or lower-bounded wildcard has Object as its upper bound, so a generic
            // array slot (e.g. T[] in Days<?> or Days<? super BigDecimal>) decodes as Object[].
            if ("?".equals(component) || component.startsWith("? super ")) {
                return Object.class.getName() + "[]";
            }

            // Fix (review 2026-11-26): "Password(MD5)[]" cannot be parsed (array dimensions after constructor arguments);
            // read the array as its underlying Java type, as before the handler was propagated, instead of failing.
            if (handlers == HANDLERS_PARSEABLE && component.endsWith(")")) {
                // A projected slot such as V[] in Days<V> has only the handler
                // name for V. Its unbound Java declaration would yield Object[].
                final java.lang.reflect.Type plain = bindings.isEmpty() ? TypeFactory.getType(component).javaType() : array.getGenericComponentType();
                return parsingName(plain, visiting, HANDLERS_NONE) + "[]";
            }

            return component + "[]";
        } else if (type instanceof ParameterizedType parameterized) {
            final java.lang.reflect.Type ownerType = parameterized.getOwnerType();
            final java.lang.reflect.Type rawType = parameterized.getRawType();
            final String prefix = ownerType != null && rawType instanceof Class<?> rawClass
                    ? parsingName(ownerType, visiting, handlers) + "." + rawClass.getSimpleName()
                    : parsingName(rawType, visiting, handlers);
            final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
            final ContainerLayout layout = rawType instanceof Class<?> cls ? ContainerLayout.of(cls) : null;
            if (layout != null && layout.accepts(arguments.length)) {
                return layout.name(prefix, parameterized, visiting, handlers == HANDLERS_ALL, arg -> parsingName(arg, visiting, handlers));
            }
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
        if (bindings.isEmpty() && parameter instanceof Class<?> target && value instanceof Class<?> source
                && ClassUtil.wrapPrimitive(target).isAssignableFrom(ClassUtil.wrapPrimitive(source))) {
            return;
        }

        // Project just once. Static factory variables are distinct from class variables, even when
        // they share a name. Only a generic factory needs inference before the final compatibility check.
        final TypeVariable<?>[] variables = wrapper.getTypeParameters();
        final java.lang.reflect.Type[] returnedArguments;
        if (factory != null && !bindings.isEmpty() && asSupertype(factory.getGenericReturnType(), wrapper) instanceof ParameterizedType returned) {
            returnedArguments = returned.getActualTypeArguments();
        } else {
            returnedArguments = null;
        }
        if (factory != null && factory.getTypeParameters().length != 0) {
            if (returnedArguments != null) {
                for (int i = 0, len = Math.min(variables.length, returnedArguments.length); i < len; i++) {
                    if (bindings.containsKey(variables[i])) {
                        infer(returnedArguments[i], bindings.get(variables[i]), factory);
                    }
                }
            }
            infer(parameter, value, factory);
        }

        final Set<TypeVariable<?>> visiting = new HashSet<>();
        // Inference must not erase a factory's declared bounds (for example U extends Number).
        for (final Map.Entry<TypeVariable<?>, java.lang.reflect.Type> entry : bindings.entrySet()) {
            final java.lang.reflect.Type argument = dereference(entry.getValue());
            for (final java.lang.reflect.Type bound : entry.getKey().getBounds()) {
                boolean valid = accepts(bound, argument instanceof WildcardType wildcard ? wildcard.getUpperBounds()[0] : argument, visiting,
                        Comparison.PARSED);
                if (argument instanceof WildcardType wildcard) {
                    for (final java.lang.reflect.Type lower : wildcard.getLowerBounds()) {
                        valid &= accepts(bound, lower, visiting, Comparison.PARSED);
                    }
                }
                if (!valid) {
                    throw new IllegalArgumentException("Type argument violates bound of " + entry.getKey() + ": " + entry.getValue().getTypeName());
                }
            }
        }
        if (!accepts(parameter, value, visiting, Comparison.PARSED)) {
            throw new IllegalArgumentException("Creator parameter " + parameter.getTypeName() + " is incompatible with value type " + value.getTypeName());
        }
        if (returnedArguments != null) {
            for (int i = 0, len = Math.min(variables.length, returnedArguments.length); i < len; i++) {
                if (bindings.containsKey(variables[i]) && !acceptsArgument(bindings.get(variables[i]), returnedArguments[i], visiting, Comparison.DECLARED)) {
                    throw new IllegalArgumentException(
                            "Creator return type " + factory.getGenericReturnType().getTypeName() + " is incompatible with wrapper argument " + variables[i]);
                }
            }
        }
    }

    private void infer(final java.lang.reflect.Type pattern, final java.lang.reflect.Type value, final GenericDeclaration owner) {
        final java.lang.reflect.Type resolved = dereference(value);
        if (pattern instanceof TypeVariable<?> variable && variable.getGenericDeclaration().equals(owner)) {
            if (!variable.equals(resolved)) {
                bindings.putIfAbsent(variable, resolved);
            }
        } else if (pattern instanceof ParameterizedType a) {
            final java.lang.reflect.Type projected = asSupertype(resolved, (Class<?>) a.getRawType());
            if (projected instanceof ParameterizedType b) {
                final java.lang.reflect.Type[] left = a.getActualTypeArguments();
                final java.lang.reflect.Type[] right = b.getActualTypeArguments();
                for (int i = 0, len = Math.min(left.length, right.length); i < len; i++) {
                    infer(left[i], right[i], owner);
                }
                if (a.getOwnerType() instanceof ParameterizedType && b.getOwnerType() != null) {
                    infer(a.getOwnerType(), b.getOwnerType(), owner);
                }
            }
        } else if (pattern instanceof WildcardType wildcard && owner instanceof Class<?>) {
            // List<? super T> still reads arbitrary values. A matching lower
            // bound in the supplied slot identifies T for reflection only.
            final java.lang.reflect.Type[] lower = wildcard.getLowerBounds();
            if (lower.length == 0) {
                infer(wildcard.getUpperBounds()[0], unwrapBounds(resolved), owner);
            } else if (resolved instanceof WildcardType actual) {
                final java.lang.reflect.Type[] supplied = actual.getLowerBounds();
                if (supplied.length != 0) {
                    infer(lower[0], supplied[0], owner);
                }
            }
        } else if (pattern instanceof GenericArrayType array) {
            final java.lang.reflect.Type unwrapped = unwrapBounds(resolved);
            if (unwrapped instanceof GenericArrayType other) {
                infer(array.getGenericComponentType(), other.getGenericComponentType(), owner);
            } else if (unwrapped instanceof Class<?> cls && cls.isArray()) {
                infer(array.getGenericComponentType(), cls.getComponentType(), owner);
            }
        }
    }

    private java.lang.reflect.Type dereference(java.lang.reflect.Type type) {
        if (!(type instanceof TypeVariable<?> first) || bindings.isEmpty()) {
            return type;
        }

        // Most class and factory variables are bound directly to a concrete argument.
        final java.lang.reflect.Type binding = bindings.get(first);
        if (!(binding instanceof TypeVariable<?>)) {
            return binding == null ? type : binding;
        }

        final Set<TypeVariable<?>> seen = new HashSet<>();
        while (type instanceof TypeVariable<?> variable && seen.add(variable) && bindings.containsKey(variable)) {
            type = bindings.get(variable);
        }
        return type;
    }

    private java.lang.reflect.Type unwrapBounds(java.lang.reflect.Type type) {
        if (!(type instanceof WildcardType || type instanceof TypeVariable<?>)) {
            return type;
        }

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

    private boolean accepts(java.lang.reflect.Type target, java.lang.reflect.Type source, final Set<TypeVariable<?>> visiting, final Comparison comparison) {
        if (target instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
            // Track bound TypeVariables before dereferencing to prevent StackOverflowError on recursive bounds
            // such as Box<T extends Comparable<T>> instantiated with Box<? super String>.
            if (!visiting.add(variable)) {
                return true;
            }
            try {
                return accepts(bindings.get(variable), source, visiting, comparison);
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
                if (!accepts(upper, source, visiting, comparison)) {
                    return false;
                }
            }
            for (java.lang.reflect.Type lower : wildcard.getLowerBounds()) {
                if (source instanceof WildcardType sourceWildcard) {
                    final java.lang.reflect.Type[] sourceLowers = sourceWildcard.getLowerBounds();
                    boolean matched = false;
                    for (java.lang.reflect.Type sourceLower : sourceLowers) {
                        if (accepts(sourceLower, lower, visiting, comparison)) {
                            matched = true;
                            break;
                        }
                    }
                    if (!matched) {
                        return false;
                    }
                } else if (!accepts(source, lower, visiting, comparison)) {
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
                    if (!accepts(bound, source, visiting, comparison)) {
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
        final Class<?> rawTarget = raw(target);
        final Class<?> rawSource = raw(source);
        if (!ClassUtil.wrapPrimitive(rawTarget).isAssignableFrom(ClassUtil.wrapPrimitive(rawSource))) {
            return false;
        }
        if (rawTarget.isArray() && rawSource.isArray()) {
            final java.lang.reflect.Type unwrappedTarget = unwrapBounds(target);
            final java.lang.reflect.Type unwrappedSource = unwrapBounds(source);
            final java.lang.reflect.Type targetComponent = unwrappedTarget instanceof GenericArrayType array ? array.getGenericComponentType()
                    : raw(unwrappedTarget).getComponentType();
            final java.lang.reflect.Type sourceComponent = unwrappedSource instanceof GenericArrayType array ? array.getGenericComponentType()
                    : raw(unwrappedSource).getComponentType();
            return accepts(targetComponent, sourceComponent, visiting, comparison);
        }
        // Project inherited arguments onto the creator's generic class before comparing them invariantly.
        // Raw creator types remain legal when no concrete argument mismatch can be established.
        if (target instanceof ParameterizedType a) {
            final java.lang.reflect.Type projected = asSupertype(source, (Class<?>) a.getRawType());
            if (projected instanceof ParameterizedType || comparison == Comparison.PARSED && projected instanceof Class<?>) {
                final java.lang.reflect.Type[] left = a.getActualTypeArguments();
                // A raw generic Collection or Map (even a bounded subclass like NumberList<E extends Number>)
                // decodes every slot through ObjectType.OBJECT, not the variable's declared bound.
                final boolean rawObjectSlots = comparison == Comparison.PARSED && decodesRawSlotsAsObject(unwrapBounds(source));
                final java.lang.reflect.Type[] right = rawObjectSlots ? null
                        : projected instanceof ParameterizedType b ? b.getActualTypeArguments() : rawTarget.getTypeParameters();
                final int len = rawObjectSlots ? left.length : Math.min(left.length, right.length);
                for (int i = 0; i < len; i++) {
                    if (!acceptsArgument(left[i], rawObjectSlots ? Object.class : right[i], visiting, comparison)) {
                        return false;
                    }
                }
                if (!rawObjectSlots && a.getOwnerType() instanceof ParameterizedType && projected instanceof ParameterizedType b
                        && b.getOwnerType() instanceof ParameterizedType && !accepts(a.getOwnerType(), b.getOwnerType(), visiting, comparison)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean decodesRawSlotsAsObject(final java.lang.reflect.Type source) {
        if (!(source instanceof Class<?> cls) || cls.getTypeParameters().length == 0) {
            return false;
        }
        return Collection.class.isAssignableFrom(cls) || Map.class.isAssignableFrom(cls);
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

        final Map<TypeVariable<?>, java.lang.reflect.Type> inherited = source instanceof ParameterizedType ? new HashMap<>() : Map.of();
        for (java.lang.reflect.Type current = source; current instanceof ParameterizedType parameterized; current = parameterized.getOwnerType()) {
            final Class<?> currentClass = (Class<?>) parameterized.getRawType();
            final TypeVariable<?>[] variables = currentClass.getTypeParameters();
            final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
            for (int i = 0, len = Math.min(variables.length, arguments.length); i < len; i++) {
                inherited.putIfAbsent(variables[i], arguments[i]);
            }
        }

        if (target.isInterface()) {
            for (final java.lang.reflect.Type superInterface : sourceClass.getGenericInterfaces()) {
                final java.lang.reflect.Type result = asSupertype(substituteInherited(superInterface, inherited), target);
                if (result != null) {
                    return result;
                }
            }
        }
        final java.lang.reflect.Type superclass = sourceClass.getGenericSuperclass();
        return superclass == null ? null : asSupertype(substituteInherited(superclass, inherited), target);
    }

    private java.lang.reflect.Type substituteBindings(final java.lang.reflect.Type type) {
        return bindings.isEmpty() || type instanceof Class<?> ? type : substituteBindings(type, new HashSet<>());
    }

    // Transitively substitutes wrapper bindings (with cycle protection) so chained bounds
    // like B extends LinkedHashMap<Boolean, List<A>> resolve all nested TypeVariables.
    private java.lang.reflect.Type substituteBindings(final java.lang.reflect.Type type, final Set<TypeVariable<?>> visiting) {
        if (type instanceof TypeVariable<?> variable) {
            final java.lang.reflect.Type binding = bindings.get(variable);
            if (binding == null || !visiting.add(variable)) {
                return type;
            }
            try {
                return substituteBindings(binding, visiting);
            } finally {
                visiting.remove(variable);
            }
        } else if (type instanceof ParameterizedType parameterized) {
            final java.lang.reflect.Type originalOwner = parameterized.getOwnerType();
            final java.lang.reflect.Type owner = originalOwner == null ? null : substituteBindings(originalOwner, visiting);
            final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
            boolean changed = owner != originalOwner;
            for (int i = 0; i < arguments.length; i++) {
                final java.lang.reflect.Type resolved = substituteBindings(arguments[i], visiting);
                if (resolved != arguments[i]) {
                    arguments[i] = resolved;
                    changed = true;
                }
            }
            return changed ? ReflectiveTypes.parameterized(owner, parameterized.getRawType(), arguments) : parameterized;
        } else if (type instanceof GenericArrayType array) {
            final java.lang.reflect.Type component = array.getGenericComponentType();
            final java.lang.reflect.Type resolved = substituteBindings(component, visiting);
            return resolved == component ? array : ReflectiveTypes.array(resolved);
        } else if (type instanceof WildcardType wildcard) {
            final java.lang.reflect.Type upper = wildcard.getUpperBounds()[0];
            java.lang.reflect.Type nextUpper = substituteBindings(upper, visiting);
            while (nextUpper instanceof WildcardType nested) {
                nextUpper = nested.getUpperBounds()[0];
            }
            final java.lang.reflect.Type[] lower = wildcard.getLowerBounds();
            boolean changed = nextUpper != upper;
            final java.lang.reflect.Type[] nextLower = lower.length == 0 ? lower : new java.lang.reflect.Type[lower.length];
            for (int i = 0; i < lower.length; i++) {
                nextLower[i] = substituteBindings(lower[i], visiting);
                changed |= nextLower[i] != lower[i];
            }
            return changed ? ReflectiveTypes.wildcard(new java.lang.reflect.Type[] { nextUpper }, nextLower) : wildcard;
        }
        return type;
    }

    private java.lang.reflect.Type substituteInherited(final java.lang.reflect.Type type, final Map<TypeVariable<?>, java.lang.reflect.Type> inherited) {
        if (type instanceof TypeVariable<?> variable) {
            final java.lang.reflect.Type binding = inherited.get(variable);
            return binding == null ? dereference(variable) : binding;
        } else if (type instanceof ParameterizedType parameterized) {
            final java.lang.reflect.Type originalOwner = parameterized.getOwnerType();
            final java.lang.reflect.Type owner = originalOwner == null ? null : substituteInherited(originalOwner, inherited);
            final java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
            boolean changed = owner != originalOwner;
            for (int i = 0; i < arguments.length; i++) {
                final java.lang.reflect.Type resolved = substituteInherited(arguments[i], inherited);
                if (resolved != arguments[i]) {
                    arguments[i] = resolved;
                    changed = true;
                }
            }
            return changed ? ReflectiveTypes.parameterized(owner, parameterized.getRawType(), arguments) : parameterized;
        } else if (type instanceof GenericArrayType array) {
            return ReflectiveTypes.array(substituteInherited(array.getGenericComponentType(), inherited));
        } else if (type instanceof WildcardType wildcard) {
            final java.lang.reflect.Type[] lower = wildcard.getLowerBounds();
            final java.lang.reflect.Type[] nextLower = new java.lang.reflect.Type[lower.length];
            for (int i = 0; i < lower.length; i++) {
                nextLower[i] = substituteInherited(lower[i], inherited);
            }
            return ReflectiveTypes.wildcard(new java.lang.reflect.Type[] { substituteInherited(wildcard.getUpperBounds()[0], inherited) }, nextLower);
        }
        return type;
    }

    private boolean acceptsArgument(java.lang.reflect.Type target, java.lang.reflect.Type source, final Set<TypeVariable<?>> visiting,
            final Comparison comparison) {
        if (target instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
            if (!visiting.add(variable)) {
                return true;
            }
            try {
                return acceptsArgument(bindings.get(variable), source, visiting, comparison);
            } finally {
                visiting.remove(variable);
            }
        }
        source = dereference(source);
        if (target instanceof WildcardType || target instanceof TypeVariable<?>) {
            return accepts(target, source, visiting, comparison);
        }
        if (source instanceof WildcardType sourceWildcard) {
            if (comparison == Comparison.DECLARED) {
                return false;
            }
            if (comparison == Comparison.PARSED) {
                // A List<? extends Number> is read as List<Number>, even if the creator asks
                // for List<Integer>. Descend through the bound before comparing nested arguments.
                return acceptsArgument(target, sourceWildcard.getUpperBounds()[0], visiting, comparison);
            }
            for (java.lang.reflect.Type upper : sourceWildcard.getUpperBounds()) {
                if (!accepts(upper, target, visiting, comparison)) {
                    return false;
                }
            }
            for (java.lang.reflect.Type lower : sourceWildcard.getLowerBounds()) {
                if (!accepts(target, lower, visiting, comparison)) {
                    return false;
                }
            }
            return true;
        }
        if (source instanceof TypeVariable<?> sourceVar) {
            if (comparison == Comparison.DECLARED) {
                return sourceVar.equals(target);
            }
            if (!visiting.add(sourceVar)) {
                return true;
            }
            try {
                if (comparison == Comparison.PARSED) {
                    return acceptsArgument(target, sourceVar.getBounds()[0], visiting, comparison);
                }
                for (java.lang.reflect.Type bound : sourceVar.getBounds()) {
                    if (!accepts(bound, target, visiting, comparison)) {
                        return false;
                    }
                }
                return true;
            } finally {
                visiting.remove(sourceVar);
            }
        }
        return raw(target).equals(raw(source)) && accepts(target, source, visiting, comparison);
    }

    // A wildcard inherits its declaration bound. Neither side alone is always sufficient:
    // Map<Integer, ?> and LinkedHashMap<?, Long> together require LinkedHashMap<Integer, Long>.
    // Refine only open slots, descending into nested wildcard arguments one level at a time.
    private java.lang.reflect.Type narrowerUpper(final java.lang.reflect.Type argument, final java.lang.reflect.Type declaration,
            final TypeVariable<?> ownerVariable) {
        if (accepts(declaration, argument, new HashSet<>(), Comparison.DECLARED)) {
            return argument;
        }
        if (accepts(argument, declaration, new HashSet<>(), Comparison.DECLARED)) {
            return declaration;
        }

        final boolean argumentIsSubtype = raw(declaration).isAssignableFrom(raw(argument));
        final java.lang.reflect.Type subtype = argumentIsSubtype ? argument : declaration;
        final java.lang.reflect.Type constraint = argumentIsSubtype ? declaration : argument;
        final java.lang.reflect.Type upper = subtype instanceof ParameterizedType pt ? refineSubtypeWildcardUpper(pt, constraint, ownerVariable) : subtype;
        if (!accepts(constraint, upper, new HashSet<>(), Comparison.OVERLAP)) {
            throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable + ": " + argument.getTypeName());
        }
        return upper;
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
        final java.lang.reflect.Type symbolicProjected = asSupertype(ReflectiveTypes.parameterized(wildcardPt.getOwnerType(), subClass, subVars),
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
            if (acceptsArgument(targetArg, subWild, new HashSet<>(), Comparison.DECLARED)) {
                continue;
            }
            if (targetArg instanceof WildcardType targetWild) {
                final java.lang.reflect.Type targetUpper = targetWild.getUpperBounds()[0];
                final java.lang.reflect.Type subUpper = subWild.getUpperBounds()[0];
                final java.lang.reflect.Type upper = narrowerUpper(subUpper, targetUpper, ownerVariable);
                final java.lang.reflect.Type[] subLowers = subWild.getLowerBounds();
                final java.lang.reflect.Type[] targetLowers = targetWild.getLowerBounds();
                for (final java.lang.reflect.Type lower : subLowers) {
                    if (!accepts(upper, lower, new HashSet<>(), Comparison.OVERLAP)) {
                        throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable);
                    }
                }
                for (final java.lang.reflect.Type lower : targetLowers) {
                    if (!accepts(upper, lower, new HashSet<>(), Comparison.OVERLAP)) {
                        throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable);
                    }
                }
                // Preserve wildcard variance when combining lower bounds: drop redundant narrower
                // bounds (e.g. ? super Integer & ? super Number -> ? super Number) and keep
                // incomparable lower bounds together so legal concrete return types remain accepted.
                final java.lang.reflect.Type[] combinedLowers = combineLowerBounds(subLowers, targetLowers);
                subArgs[subIdx] = ReflectiveTypes.wildcard(new java.lang.reflect.Type[] { upper }, combinedLowers);
                updated = true;
            } else {
                final java.lang.reflect.Type subUpper = subWild.getUpperBounds()[0];
                if (!accepts(subUpper, targetArg, new HashSet<>(), Comparison.OVERLAP)) {
                    throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable);
                }
                for (final java.lang.reflect.Type lower : subWild.getLowerBounds()) {
                    if (!accepts(targetArg, lower, new HashSet<>(), Comparison.OVERLAP)) {
                        throw new IllegalArgumentException("Wildcard argument contradicts bound of " + ownerVariable);
                    }
                }
                subArgs[subIdx] = targetArg;
                updated = true;
            }
        }
        return updated ? ReflectiveTypes.parameterized(wildcardPt.getOwnerType(), subClass, subArgs) : wildcardPt;
    }

    private java.lang.reflect.Type[] combineLowerBounds(final java.lang.reflect.Type[] first, final java.lang.reflect.Type[] second) {
        if (first.length == 0) {
            return second;
        }
        if (second.length == 0) {
            return first;
        }

        final List<java.lang.reflect.Type> merged = new ArrayList<>(first.length + second.length);
        for (final java.lang.reflect.Type candidate : first) {
            addLowerBound(merged, candidate);
        }
        for (final java.lang.reflect.Type candidate : second) {
            addLowerBound(merged, candidate);
        }
        return merged.toArray(java.lang.reflect.Type[]::new);
    }

    private void addLowerBound(final List<java.lang.reflect.Type> merged, final java.lang.reflect.Type candidate) {
        for (int i = merged.size() - 1; i >= 0; i--) {
            final java.lang.reflect.Type existing = merged.get(i);
            // If existing >= candidate, any supertype of existing already satisfies >= candidate.
            if (accepts(existing, candidate, new HashSet<>(), Comparison.DECLARED)) {
                return;
            }
            // If candidate >= existing, candidate subsumes existing.
            if (accepts(candidate, existing, new HashSet<>(), Comparison.DECLARED)) {
                merged.remove(i);
            }
        }
        merged.add(candidate);
    }

    static boolean isGetterReturnCompatible(final Class<?> wrapperClass, final Field valueField, final Method getter) {
        // An inherited getter of a generic supertype (Base<T>.getValue() in a Wrapper extends Base<String>) erases to the
        // bound of T, and so does any generic return type (<T extends Number & Comparable<T>> T erases to Number only,
        // though it is a Comparable too, and T[] to Number[]). The erased check below is therefore only a shortcut for a
        // plain class return type: the others are checked by isStrictGenericAssignable, which compares erasures itself.
        final boolean inherited = getter.getDeclaringClass() != wrapperClass && getter.getDeclaringClass().isAssignableFrom(wrapperClass);
        if (!inherited && getter.getGenericReturnType() instanceof Class
                && !ClassUtil.wrapPrimitive(valueField.getType()).isAssignableFrom(ClassUtil.wrapPrimitive(getter.getReturnType()))) {
            return false;
        }
        final ValueTypeResolver declarationResolver = new ValueTypeResolver(wrapperClass, List.of());
        java.lang.reflect.Type getterReturn = getter.getGenericReturnType();
        if (inherited) {
            final java.lang.reflect.Type projectedDeclaring = declarationResolver.asSupertype(
                    wrapperClass.getTypeParameters().length == 0 ? wrapperClass : ReflectiveTypes.parameterized(wrapperClass, wrapperClass.getTypeParameters()),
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
                // A List<? super Number> getter is safe for a List<? super Integer> field because
                // every consumer of Number accepts Integer. An unbounded getter offers no such guarantee.
                if (source instanceof WildcardType sourceWildcard) {
                    final java.lang.reflect.Type[] sourceLowers = sourceWildcard.getLowerBounds();
                    boolean matched = false;
                    for (final java.lang.reflect.Type sourceLower : sourceLowers) {
                        if (isStrictGenericAssignable(sourceLower, lower, visiting)) {
                            matched = true;
                            break;
                        }
                    }
                    if (!matched) {
                        return false;
                    }
                } else if (!isStrictGenericAssignable(source, lower, visiting)) {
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
                return ClassUtil.wrapPrimitive(raw(target)).isAssignableFrom(ClassUtil.wrapPrimitive(raw(sourceVar)));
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
        if (!ClassUtil.wrapPrimitive(rawTarget).isAssignableFrom(ClassUtil.wrapPrimitive(rawSource))) {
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

    private Class<?> raw(final java.lang.reflect.Type type) {
        final java.lang.reflect.Type resolved = dereference(type);
        if (resolved instanceof Class<?> cls) {
            return cls;
        } else if (resolved instanceof ParameterizedType pt) {
            return (Class<?>) pt.getRawType();
        } else if (resolved instanceof GenericArrayType array) {
            return (Class<?>) ReflectiveTypes.array(raw(array.getGenericComponentType()));
        } else if (resolved instanceof WildcardType wildcard) {
            return raw(wildcard.getUpperBounds()[0]);
        } else if (resolved instanceof TypeVariable<?> variable) {
            return raw(variable.getBounds()[0]);
        }
        return Object.class;
    }
}
