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

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Uses the JSON parser to convert values of a declared type to and from text.
 * A scalar root uses the handler's plain string form, so {@code JSON<Base64Encoded>}
 * produces unquoted Base64 text. Inside a container the parser applies JSON quoting.
 *
 * <p>Any type expression accepted by {@link TypeFactory#getType(String)} may be wrapped, including
 * short aliases (e.g., {@code "Map"}, {@code "List"}, {@code "UUID"}), fully qualified class names,
 * and parameterized type declarations (e.g., {@code "List<Long>"}, {@code "Map<String, Object>"}).</p>
 *
 * @param <T> the type of object this JSON handler wraps and serializes
 */
@SuppressWarnings("java:S2160")
public class JSONType<T> extends AbstractType<T> {

    /** The type name constant used as the {@code JSON<...>} prefix for JSON-wrapped type identification. */
    public static final String JSON = "JSON";

    private final String declaringName;

    private final Type<T> targetType;
    private final boolean hasNamedHandler;
    private final Class<T> typeClass;
    private final List<Type<?>> parameterTypes;

    /**
     * Resolves the target declaration for this JSON handler.
     *
     * @param className any type expression accepted by {@link TypeFactory#getType(String)}
     * @throws IllegalArgumentException if {@code className} is {@code null}, blank, or structurally invalid.
     */
    @SuppressWarnings("unchecked")
    JSONType(final String className) throws IllegalArgumentException {
        this((Type<T>) TypeFactory.getType(className));
    }

    JSONType(final Type<T> targetType) {
        super(JSON + SK.LESS_THAN + targetType.name() + SK.GREATER_THAN);

        this.targetType = targetType;
        hasNamedHandler = TypeFactory.containsNamedValueHandler(targetType);
        declaringName = JSON + SK.LESS_THAN + targetType.declaringName() + SK.GREATER_THAN;
        typeClass = targetType.javaType();
        parameterTypes = List.of(targetType);
    }

    /**
     * Returns the declaring name of this JSONType.
     * The declaring name wraps the underlying type's declaring name with the {@code JSON<>} notation,
     * for example {@code "JSON<Map<Object, Object>>"} (a raw {@code Map} argument is expanded to its
     * declaring name) or {@code "JSON<MyBean>"}.
     *
     * @return the declaring name in the format {@code "JSON<TypeDeclaringName>"}
     */
    @Override
    public String declaringName() {
        return declaringName;
    }

    /**
     * Returns the Class object for the underlying type handled by this JSONType.
     *
     * @return the Class object representing type {@code T}
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Returns the single target type wrapped by this {@code JSON<...>} type.
     *
     * @return an immutable one-element list containing the target type
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Converts an object to its JSON string representation.
     * Uses the default JSON parser and serialization configuration. Named handlers in
     * the declaration, such as {@code Base64Encoded} in {@code JSON<Map<String, Base64Encoded>>},
     * are used for both writing and reading.
     *
     * @param x the object to serialize; may be {@code null}
     * @return the JSON string representation of the object, or {@code null} if the input is {@code null}
     * @throws RuntimeException if a value or bean property cannot be serialized by its selected type handler.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) throws RuntimeException {
        if (x == null) {
            return null;
        }
        if (!hasNamedHandler) {
            return Utils.Json.PARSER.serialize(x, Utils.Json.CONFIG);
        }
        // Unwrap UpperBoundedWildcardType so wildcard targets preserve their declared bound handlers.
        final Type<?> effectiveTarget = TypeFactory.effectiveHandler(targetType);
        if ((effectiveTarget.isMap() || effectiveTarget.isCollection() || effectiveTarget.isObjectArray()) && typeClass.isInstance(x)) {
            return Utils.serializeNamedContainer(effectiveTarget, x, false);
        }
        return ParserUtil.serializeContainer(Utils.Json.PARSER, x, effectiveTarget, Utils.Json.CONFIG);
    }

    /**
     * Deserializes a JSON string into an object of type {@code T}.
     *
     * @param str the JSON string to parse; may be {@code null}, empty or blank
     * @return the deserialized object of type {@code T}, or {@code null} if {@code str} is {@code null}, empty
     *         or blank (whitespace only), consistent with {@link XMLType#valueOf(String)}
     * @throws ParsingException if the nonempty input has invalid JSON syntax or does not match the target type.
     * @throws RuntimeException if a selected type handler cannot convert a parsed value, or constructing the target value fails.
     * @see #valueOf(Object)
     * @see #stringOf(Object)
     */
    @Override
    public T valueOf(final String str) throws ParsingException, RuntimeException {
        return Strings.isBlank(str) ? null : Utils.Json.PARSER.deserialize(str, targetType);
    }

    /**
     * Converts a compatible value through the declared named handler, preserving element formats
     * such as {@code Base64Encoded}. Other inputs use their runtime string form as JSON source text.
     *
     * @param obj the value or text source to convert, possibly {@code null}
     * @return the converted value, or {@code null} for a null input or blank source text
     * @throws RuntimeException if conversion or parsing fails
     */
    @Override
    public T valueOf(final Object obj) throws RuntimeException {
        if (hasNamedHandler && typeClass.isInstance(obj)) {
            // A wrapper can already hold encoded text. Its own conversion accepts both forms,
            // and binary handlers also preserve empty arrays that would otherwise become blank text.
            final Type<?> handler = TypeFactory.effectiveHandler(targetType);
            if (handler instanceof Base64EncodedType || handler instanceof BytesType || TypeFactory.isContainerWrapper(handler)) {
                return targetType.valueOf(obj);
            }

            return valueOf(Utils.conversionText(handler, obj));
        }

        return valueOf(N.stringOf(obj));
    }
}
