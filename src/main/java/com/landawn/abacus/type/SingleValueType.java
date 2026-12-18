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
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.TypeAttrParser;
import com.landawn.abacus.util.cs;

/**
 * Abstract base class for type handlers that wrap a single value. This class provides
 * serialization and deserialization support for types that contain a single wrapped value,
 * with support for JSON/XML annotations and automatic value extraction/creation.
 *
 * <p>The wrapped value is discovered, in order of precedence:
 * <ol>
 *   <li>Via the framework's {@link com.landawn.abacus.annotation.JsonXmlValue}/
 *       {@link com.landawn.abacus.annotation.JsonXmlCreator} annotations (or the equivalent
 *       Jackson {@code @JsonValue}/{@code @JsonCreator} annotations). The framework annotations must
 *       always be declared as a pair. A Jackson {@code @JsonValue} member without a {@code @JsonCreator}
 *       is accepted on an <b>enum</b> only (Jackson's canonical enum form): the value is written through the
 *       annotated member and read back through the reverse mapping of the constants' values built by
 *       {@link EnumType}. On any other class a lone value member or a lone creator is rejected.</li>
 *   <li>By scanning the class for a single non-static, non-final, non-transient, non-synthetic field whose
 *       type is accepted by a public single-arg constructor or static factory method, plus a public getter
 *       whose name is derived from the field ({@code getXxx}, {@code isXxx}, {@code xxx}, {@code xxxValue})
 *       or one of the conventional accessors ({@code value()}, {@code getValue()}, {@code get()}), or a
 *       publicly accessible field for value extraction.</li>
 * </ol>
 * If neither pattern is detected and the type is not an enum, the handler falls back to a generic
 * object handling mode in which {@link #stringOf(Object)} delegates to the value's runtime type.
 * That fallback has no way to reconstruct the declared type: {@link #valueOf(String)} returns the
 * input string through an unchecked cast, so callers must not assume round-trip conversion.
 * JDK classes whose only mutable fields are transient caches, such as {@link java.util.Locale} and
 * {@link java.net.InetAddress}, are therefore <b>not</b> single-value types: they are handled in object mode
 * (their {@code toString()} form is written and cannot be read back into the declared type).
 *
 * <p>Detected value members retain their declared generic arguments. Class variables are resolved against
 * this handler's parameters. Explicit handler names such as {@code Bytes}, {@code MillisTime},
 * {@code NString} and application-defined scalar formats retain their text and JDBC conversions,
 * including inside containers.
 * Factory variables are inferred from the generic return type and value argument.
 * Unbound variables and wildcards are parsed using their upper bound. For example, a
 * {@code List<? extends Number>} member can supply a {@code Collection<Number>} parameter.
 * Requesting {@code Collection<Integer>} would incorrectly assume that every element is an integer.
 * The same checks apply to inherited arguments. The creator's declared return type must also satisfy
 * the requested wrapper arguments.</p>
 * <p>Nested JSON values are passed through {@link #valueOf(String)} with their numeric tokens intact;
 * that conversion uses the value handler's parsing defaults, not the enclosing parser's property configuration.</p>
 *
 * @param <T> the type being handled
 */
abstract class SingleValueType<T> extends AbstractType<T> { //NOSONAR

    final Type<Object> wrappedType;

    final boolean trackReferences;

    /** Whether an applied argument changes the handler for the wrapped value. */
    final boolean valueUsesArguments;

    /** The class handled by this type. */
    final Class<T> typeClass;

    /** {@code true} if the type name carries generic parameters (i.e. contains {@code '<'} and {@code '>'}). */
    final boolean isGenericType;

    /** Immutable list of the type parameters parsed from the type name; empty when the type is not generic. */
    final List<Type<?>> parameterTypes;

    /** The {@code @JsonXmlValue}/{@code @JsonValue} annotated field, or {@code null} if none was found. */
    final Field jsonValueField;

    /** The {@code @JsonXmlValue}/{@code @JsonValue} annotated accessor method, or {@code null} if none was found. */
    final Method jsonValueMethod;

    /**
     * The static {@code @JsonXmlCreator}/{@code @JsonCreator} factory method, or {@code null} if none was found.
     * May be {@code null} while {@link #jsonValueType} is not, only for an enum carrying a lone Jackson
     * {@code @JsonValue}; {@link EnumType} then reads values back through its reverse map.
     */
    final Method jsonCreatorMethod;

    /**
     * The type handler for the annotated JSON value (the field or method return type),
     * or {@code null} when no value member was found.
     */
    final Type<Object> jsonValueType;

    /** Cached result of {@link #isSerializable()}: {@code true} if the wrapped value can be serialized directly or through a parser. */
    final boolean isSerializable;

    /** The type handler for the auto-detected single value field, or {@code null} if none was detected. */
    final Type<Object> valueType;

    /**
     * Auto-detected factory that builds an instance from its string form, or {@code null} when no
     * factory method or single-argument constructor was found.
     */
    final Function<String, T> creator;

    /** Auto-detected factory accepting the resolved value directly, preserving native JDBC values and their precision. */
    final Function<Object, T> typedCreator;

    /** Auto-detected accessor that extracts the wrapped value, or {@code null} when none was found. */
    final Function<T, Object> valueExtractor;

    /** Cached result of {@link #isObject()}: {@code true} when neither annotations nor a value pattern were detected. */
    final boolean isObjectType;

    /**
     * Constructs a {@code SingleValueType} using the canonical class name as the type name.
     *
     * @param typeClass the class of the type to handle
     * @throws IllegalArgumentException if {@code typeClass} is {@code null}, or if its value/creator members are invalid
     *         (see {@link #SingleValueType(String, Class)}).
     */
    protected SingleValueType(final Class<T> typeClass) throws IllegalArgumentException {
        this(ClassUtil.getCanonicalClassName(typeClass), typeClass);
    }

    /**
     * Constructs a {@code SingleValueType} with an explicit type name.
     * Inspects the class for {@code @JsonXmlValue}/{@code @JsonXmlCreator} (or Jackson equivalent)
     * annotations and, if absent, attempts to auto-detect a single-field value pattern
     * by scanning constructors, factory methods, and getter methods.
     * Creator compatibility includes inherited generic arguments: a {@code List<BigDecimal>} value can be
     * passed to a {@code Collection<BigDecimal>} creator, but not to a {@code Collection<String>} creator.
     *
     * @param typeName the type name string (may include generic parameters)
     * @param typeClass the class of the type to handle
     * @throws IllegalArgumentException if {@code typeName} or {@code typeClass} is {@code null}, or if only one side of the
     *         {@code @JsonXmlValue} /{@code @JsonXmlCreator} pair is
     *         present (a lone Jackson {@code @JsonValue} is tolerated on an enum only), if multiple annotated members
     *         are present for either role, if an annotated member violates its signature constraints, if
     *         {@code typeName} is not a well-formed type declaration, or if the annotated or auto-detected creator's
     *         parameter cannot accept the value type, its return type contradicts the wrapper arguments, or
     *         the declared value types form a cycle.
     */
    @SuppressWarnings("null")
    protected SingleValueType(final String typeName, final Class<T> typeClass) throws IllegalArgumentException {
        this(typeName, typeClass, null);
    }

    SingleValueType(final String typeName, final Class<T> typeClass, final TypeFactory.TypeArguments arguments) {
        super(typeName);
        N.checkArgNotNull(typeClass, cs.typeClass);

        this.typeClass = typeClass;

        final String[] paramTypeNames = TypeAttrParser.parse(typeName).getTypeParameters();
        isGenericType = paramTypeNames.length > 0;
        if (isGenericType) {
            final Type<?>[] paramTypeArr = new Type<?>[paramTypeNames.length];
            for (int i = 0, len = paramTypeArr.length; i < len; i++) {
                paramTypeArr[i] = arguments != null ? arguments.get(i) : TypeFactory.getType(paramTypeNames[i]);
            }
            parameterTypes = List.of(paramTypeArr);
        } else {
            parameterTypes = EMPTY_TYPE_LIST;
        }
        final ValueTypeResolver resolver = new ValueTypeResolver(typeClass, parameterTypes, arguments == null ? null : arguments.declarations());

        Field localJsonValueField = null;
        Method localJsonValueMethod = null;
        Method localJsonCreatorMethod = null;
        Class<?> localJsonValueType = null;
        java.lang.reflect.Type localJsonValueMetadata = null;

        final Method[] methods = typeClass.getDeclaredMethods();
        final Field[] fields = typeClass.getDeclaredFields();

        for (final Method m : methods) {
            // javac copies method annotations onto the synthetic bridge of an overriding member with a narrowed
            // return type (e.g. "@JsonValue String get()" implementing Supplier<String>): count the real method only.
            // A bridge without such a declared twin (the visibility bridge of a public method inherited from a
            // package-private superclass) is the only declared copy of that member, so it still counts.
            if (m.isBridge() && hasDeclaredNonBridgeTwin(methods, m)) {
                continue;
            }

            boolean isCreator = m.isAnnotationPresent(JsonXmlCreator.class);
            boolean isValue = m.isAnnotationPresent(JsonXmlValue.class);

            try {
                final com.fasterxml.jackson.annotation.JsonCreator annotation = m.getAnnotation(com.fasterxml.jackson.annotation.JsonCreator.class);
                isCreator |= annotation != null && annotation.mode() != com.fasterxml.jackson.annotation.JsonCreator.Mode.DISABLED;
            } catch (final Throwable e) {
                // Jackson is optional.
            }

            try {
                isValue |= m.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonValue.class)
                        && m.getAnnotation(com.fasterxml.jackson.annotation.JsonValue.class).value();
            } catch (final Throwable e) {
                // Jackson is optional.
            }

            if (isCreator) {
                if (localJsonCreatorMethod != null) {
                    throw new IllegalArgumentException("Multiple JsonCreator methods are defined in class: " + typeClass);
                }

                localJsonCreatorMethod = m;
            }

            if (isValue) {
                if (localJsonValueMethod != null) {
                    throw new IllegalArgumentException("Multiple JsonValue members are defined in class: " + typeClass);
                }

                localJsonValueMethod = m;
            }
        }

        for (final Field field : fields) {
            boolean isValue = field.isAnnotationPresent(JsonXmlValue.class);

            try {
                isValue |= field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonValue.class)
                        && field.getAnnotation(com.fasterxml.jackson.annotation.JsonValue.class).value();
            } catch (final Throwable e) {
                // Jackson is optional.
            }

            if (isValue) {
                if (localJsonValueField != null || localJsonValueMethod != null) {
                    throw new IllegalArgumentException("Multiple JsonValue members are defined in class: " + typeClass);
                }

                localJsonValueField = field;
            }
        }

        final boolean hasValueMember = localJsonValueField != null || localJsonValueMethod != null;

        if (localJsonCreatorMethod != null && !hasValueMember) {
            throw new IllegalArgumentException("Json annotations 'JsonValue' and 'JsonCreator' must be declared as a pair in class: " + typeClass);
        }

        // A creator-less value member is Jackson's canonical enum form (@JsonValue alone; the constants' values are
        // the reverse mapping), so it is tolerated for an enum annotated with the JACKSON annotation only. The
        // framework's @JsonXmlValue documents the pair as mandatory, and a non-enum has no reverse mapping at all.
        if (hasValueMember && localJsonCreatorMethod == null) {
            final boolean isFrameworkValue = localJsonValueField != null ? localJsonValueField.isAnnotationPresent(JsonXmlValue.class)
                    : localJsonValueMethod.isAnnotationPresent(JsonXmlValue.class);

            if (!typeClass.isEnum() || isFrameworkValue) {
                throw new IllegalArgumentException("Json annotations 'JsonValue' and 'JsonCreator' must be declared as a pair in class: " + typeClass);
            }
        }

        if (localJsonValueField != null && Modifier.isStatic(localJsonValueField.getModifiers())) {
            throw new IllegalArgumentException("The 'JsonValue' field must not be static in class: " + typeClass);
        }

        if (localJsonValueMethod != null && (Modifier.isStatic(localJsonValueMethod.getModifiers()) || localJsonValueMethod.getParameterCount() != 0
                || localJsonValueMethod.getReturnType() == void.class)) {
            throw new IllegalArgumentException(
                    "The 'JsonValue' method must be a non-static, no-argument method with a value return type in class: " + typeClass);
        }

        if (hasValueMember) {
            localJsonValueType = localJsonValueMethod == null ? localJsonValueField.getType() : localJsonValueMethod.getReturnType();
            localJsonValueMetadata = localJsonValueMethod == null ? localJsonValueField.getGenericType() : localJsonValueMethod.getGenericReturnType();

            if (localJsonValueType == typeClass) {
                throw new IllegalArgumentException("The 'JsonValue' member must not return its enclosing class: " + typeClass);
            }
        }

        if (localJsonCreatorMethod != null) {
            if (!typeClass.isAssignableFrom(localJsonCreatorMethod.getReturnType())) {
                throw new IllegalArgumentException(
                        "The return type of 'JsonCreator' method " + localJsonCreatorMethod + " is not assignable to target class: " + typeClass.getName());
            }

            if (!Modifier.isStatic(localJsonCreatorMethod.getModifiers())) {
                throw new IllegalArgumentException("The 'JsonCreator' method must be static: " + localJsonCreatorMethod);
            }

            if (localJsonCreatorMethod.getParameterCount() != 1) {
                throw new IllegalArgumentException("The 'JsonCreator' method must take exactly one parameter compatible with the 'JsonValue' type "
                        + localJsonValueType.getName() + ": " + localJsonCreatorMethod);
            }
            resolver.checkCreator(localJsonValueMetadata, localJsonCreatorMethod.getGenericParameterTypes()[0], localJsonCreatorMethod);
        }

        jsonValueField = localJsonValueField;
        jsonValueMethod = localJsonValueMethod;
        jsonCreatorMethod = localJsonCreatorMethod;

        if (jsonValueField != null) {
            ClassUtil.setAccessibleQuietly(jsonValueField, true);
        }

        if (jsonValueMethod != null) {
            ClassUtil.setAccessibleQuietly(jsonValueMethod, true);
        }

        if (jsonCreatorMethod != null) {
            ClassUtil.setAccessibleQuietly(jsonCreatorMethod, true);
        }

        jsonValueType = localJsonValueMetadata != null ? resolver.valueType(localJsonValueMetadata) : null;

        Tuple4<Type<Object>, Function<String, T>, Function<T, Object>, Function<Object, T>> creatorAndValueExtractor = null;

        if (jsonValueType == null && !typeClass.isEnum()) {
            creatorAndValueExtractor = getCreatorAndValueExtractor(typeClass, resolver, fields, methods);
        }

        valueType = creatorAndValueExtractor == null ? null : creatorAndValueExtractor._1;
        creator = creatorAndValueExtractor == null ? null : creatorAndValueExtractor._2;
        valueExtractor = creatorAndValueExtractor == null ? null : creatorAndValueExtractor._3;
        typedCreator = creatorAndValueExtractor == null ? null : creatorAndValueExtractor._4;

        // A wrapped map/bean is writable through the parser even though its handler does not implement
        // direct scalar serialization. Keep the wrapper on the value path instead of rejecting it as unknown.
        wrappedType = jsonValueType != null ? jsonValueType : valueExtractor == null ? null : valueType;
        // A broad accessor (e.g. Object) can point back to the wrapper at runtime even when its declared
        // return type passed validation. Primitive values, boxed primitives and strings are always leaves.
        trackReferences = wrappedType != null && !wrappedType.isPrimitive() && !wrappedType.isPrimitiveWrapper()
                && !String.class.equals(wrappedType.javaType());
        isSerializable = wrappedType != null && (wrappedType.isSerializable() || wrappedType.serializationType() != SerializationType.UNKNOWN);
        valueUsesArguments = isSerializable && isGenericType && resolver.valueUsesArguments;

        isObjectType = jsonValueType == null && valueType == null && valueExtractor == null && !typeClass.isEnum();
    }

    /**
     * Returns the Class object representing the type handled by this type handler.
     *
     * @return the Class object for type T
     */
    @Override
    public Class<T> javaType() {
        return typeClass;
    }

    /**
     * Indicates whether this type is a generic type with type parameters.
     *
     * @return {@code true} if this is a generic type, {@code false} otherwise
     */
    @Override
    public boolean isParameterizedType() {
        return isGenericType;
    }

    /**
     * Returns the immutable list of parameter types for generic types.
     *
     * @return an immutable list of Type objects representing the type parameters, or an empty list if not generic
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type is treated as a general object type without specific value extraction.
     *
     * @return {@code true} if this is an object type, {@code false} otherwise
     */
    @Override
    public boolean isObject() {
        return isObjectType;
    }

    /**
     * {@inheritDoc}
     * <p>A single-value type is serializable if its underlying JSON value type or value type
     * (with a value extractor) is directly serializable or has a supported parser serialization category,
     * such as a map or bean.
     *
     * @return {@code true} if this type is serializable, {@code false} otherwise
     */
    @Override
    public boolean isSerializable() {
        return isSerializable;
    }

    /**
     * Converts an instance of type T to its string representation.
     * Uses JSON value annotations or value extractors if available; otherwise delegates to the
     * value's runtime {@link Type} (falling back to {@link Object#toString()} when that runtime
     * type resolves to an unannotated {@link ObjectType}, including one with an auto-detected creator/extractor).
     *
     * <p>When an annotated or auto-detected creator/extractor pair is available, this representation is designed
     * to round-trip through {@link #valueOf(String)}. Generic object-mode values have no creator and therefore do
     * not have that guarantee. When reference tracking is active (for non-primitive, non-wrapper, non-{@code String}
     * wrapped values), circular references and container nesting beyond 256 active containers are rejected with
     * {@link com.landawn.abacus.exception.ParsingException}.</p>
     *
     * @param x the object to convert
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @throws com.landawn.abacus.exception.ParsingException if a tracked wrapper encounters a circular reference or container nesting exceeds 256 active containers
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final T x) throws RuntimeException {
        if (x == null) {
            return null; // NOSONAR
        }

        if (wrappedType != null) {
            if (!trackReferences) {
                return wrappedType.stringOf(unwrap(x));
            }

            AbstractTupleType.enterMutableContainer(x, null);
            try {
                return wrappedType.stringOf(unwrap(x));
            } finally {
                AbstractTupleType.exitMutableContainer(x);
            }
        } else {
            final Type<Object> realType = runtimeHandler(x);
            return realType == null ? x.toString() : realType.stringOf(x);
        }
    }

    String conversionText(final Object value) {
        if (!TypeFactory.containsNamedValueHandler(wrappedType)) {
            return N.stringOf(value);
        }
        // An erased wrapper can hold the payload or its encoded text. Read the accessor once
        // and match its value against the target declaration before choosing the writer.
        AbstractTupleType.enterMutableContainer(value, null);
        try {
            return Utils.conversionText(wrappedType, unwrap(typeClass.cast(value)));
        } finally {
            AbstractTupleType.exitMutableContainer(value);
        }
    }

    private Type<Object> runtimeHandler(final T x) {
        final Type<Object> realType = TypeFactory.getType(x.getClass());
        return realType == this || realType instanceof ObjectType<?> ot && ot.jsonValueType == null ? null : realType;
    }

    @Override
    void writeRawJson(final BufferedJsonWriter writer, final T x, final JsonSerConfig config) throws IOException {
        if (isObjectType) {
            final Type<Object> realType = runtimeHandler(x);
            if (realType == null) {
                writer.write(x.toString());
            } else {
                writeRawJsonValue(writer, realType, x, config);
            }
        } else if (!trackReferences) {
            writer.write(stringOf(x));
        } else if (!AbstractTupleType.enterMutableContainer(x, config)) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            try {
                writeRawJsonValue(writer, wrappedType, unwrap(x), config);
            } finally {
                AbstractTupleType.exitMutableContainer(x);
            }
        }
    }

    private Object unwrap(final T x) {
        if (jsonValueType == null) {
            return valueExtractor.apply(x);
        }

        try {
            return jsonValueField == null ? jsonValueMethod.invoke(x) : jsonValueField.get(x);
        } catch (final IllegalAccessException | InvocationTargetException e) {
            // Preserve the accessor's own exception across all serialization and JDBC paths.
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Creates an instance of type T from its string representation.
     * Uses the JSON creator method (paired with the JSON value type) if available, otherwise the
     * auto-detected factory-method/constructor creator.
     *
     * <p>This method is the inverse of {@code stringOf} when an annotated or auto-detected creator/extractor pair
     * is available. In generic object mode no creator exists, so the input string is returned through an unchecked
     * cast and is not a reconstructed instance of the declared type.</p>
     *
     * @param str the string to parse; may be {@code null}
     * @return an instance of type T, {@code null} when {@code str} is {@code null}, or the string itself
     *         (cast to {@code T}) if no creator is available
     * @throws UnsupportedOperationException if a value member is annotated but no creator exists (only an
     *         enum can be in that state, and {@link EnumType} overrides this method)
     * @throws RuntimeException whatever the annotated or auto-detected creator, or the parsing of {@code str} into the
     *         creator's value type, throws, propagated unwrapped (an {@code IllegalArgumentException} thrown by the
     *         creator surfaces as that exception)
     * @see #valueOf(Object)
     * @see #stringOf(Object)
     */
    @MayReturnNull
    @Override
    public T valueOf(final String str) throws UnsupportedOperationException, RuntimeException {
        if (str == null) {
            return null;
        }

        if (jsonValueType != null) {
            checkCreatorAvailable();
            return invokeCreator(jsonValueType.valueOf(str));
        } else if (creator != null) {
            return creator.apply(str);
        } else {
            return (T) str;
        }
    }

    private T invokeCreator(final Object value) {
        try {
            return (T) jsonCreatorMethod.invoke(null, value);
        } catch (final IllegalAccessException | InvocationTargetException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Converts an object to an instance of type {@code T}.
     * Non-parameterized instances already assignable to {@code typeClass} are returned directly;
     * all other non-null inputs delegate to {@link AbstractType#valueOf(Object)}.
     *
     * @param obj the object to convert, may be {@code null}
     * @return the converted instance of type {@code T}, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public T valueOf(final Object obj) {
        if (obj == null) {
            return null;
        }

        if (!isGenericType && typeClass.isInstance(obj)) {
            return typeClass.cast(obj);
        }

        return super.valueOf(obj);
    }

    /**
     * Retrieves a value of type T from the specified column in the ResultSet.
     * Annotated and auto-detected creators receive the value read through the wrapped value type's JDBC codec,
     * preserving binary data and timestamp precision. Object mode uses direct assignment or general conversion.
     * The built-in JDBC handlers release an acquired locator or stream if the null check fails, the driver reports
     * SQL NULL, or the creator throws or returns null. A successful creator takes ownership of its argument.
     *
     * @param rs the ResultSet containing the query results
     * @param columnIndex the index of the column to retrieve (1-based)
     * @return an instance of type T, or {@code null} if the database value is SQL {@code NULL}
     * @throws UnsupportedOperationException if a value member is annotated but no creator exists (only an
     *         enum can be in that state, and {@link EnumType} overrides this method)
     * @throws NullPointerException if {@code rs} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs
     * @throws RuntimeException if the annotated or auto-detected creator throws (propagated unwrapped), or the column value
     *         cannot be converted to the target type
     */
    @Override
    public T get(final ResultSet rs, final int columnIndex) throws UnsupportedOperationException, NullPointerException, SQLException, RuntimeException {
        if (wrappedType == null) {
            final Object obj = rs.getObject(columnIndex);

            return obj == null || typeClass.isAssignableFrom(obj.getClass()) ? (T) obj : N.convert(obj, typeClass);
        }

        if (jsonValueType != null) {
            checkCreatorAvailable();
        }

        return wrapJdbcValue(rs, wrappedType.get(rs, columnIndex));
    }

    /**
     * Retrieves a value of type T from the specified column in the ResultSet.
     * Annotated and auto-detected creators receive the value read through the wrapped value type's JDBC codec,
     * preserving binary data and timestamp precision. Object mode uses direct assignment or general conversion.
     * The built-in JDBC handlers release an acquired locator or stream if the null check fails, the driver reports
     * SQL NULL, or the creator throws or returns null. A successful creator takes ownership of its argument.
     *
     * @param rs the ResultSet containing the query results
     * @param columnName the label of the column to retrieve
     * @return an instance of type T, or {@code null} if the database value is SQL {@code NULL}
     * @throws UnsupportedOperationException if a value member is annotated but no creator exists (only an
     *         enum can be in that state, and {@link EnumType} overrides this method)
     * @throws NullPointerException if {@code rs} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs
     * @throws RuntimeException if the annotated or auto-detected creator throws (propagated unwrapped), or the column value
     *         cannot be converted to the target type
     */
    @Override
    public T get(final ResultSet rs, final String columnName) throws UnsupportedOperationException, NullPointerException, SQLException, RuntimeException {
        if (wrappedType == null) {
            final Object obj = rs.getObject(columnName);

            return obj == null || typeClass.isAssignableFrom(obj.getClass()) ? (T) obj : N.convert(obj, typeClass);
        }

        if (jsonValueType != null) {
            checkCreatorAvailable();
        }

        return wrapJdbcValue(rs, wrappedType.get(rs, columnName));
    }

    private T wrapJdbcValue(final ResultSet rs, final Object value) throws SQLException {
        if (Utils.isJdbcNull(rs, wrappedType, value)) {
            return null;
        }

        // Keep ownership until the creator accepts the value. Custom handlers can return
        // shared objects and are deliberately excluded by the JDBC cleanup helpers.
        final T result;
        try {
            result = jsonValueType == null ? typedCreator.apply(value) : invokeCreator(value);
        } catch (final RuntimeException | Error failure) {
            Utils.discardJdbcValueAfterFailure(wrappedType, value, failure);
            throw failure;
        }

        if (result == null) {
            Utils.discardJdbcValue(wrappedType, value);
        }
        return result;
    }

    /**
     * Sets a value of type T at the specified parameter index in the PreparedStatement.
     * Extracts the wrapped value if JSON annotations or value extractors are available.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the index of the parameter to set (1-based)
     * @param x the value to set, may be null
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final T x) throws NullPointerException, SQLException, RuntimeException {
        if (x == null) {
            statement.setObject(columnIndex, null);
        } else if (wrappedType != null) {
            wrappedType.set(statement, columnIndex, unwrap(x));
        } else {
            statement.setObject(columnIndex, x);
        }
    }

    /**
     * Sets a value of type T for the specified parameter name in the CallableStatement.
     * Extracts the wrapped value if JSON annotations or value extractors are available.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the value to set, may be null
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final T x) throws NullPointerException, SQLException, RuntimeException {
        if (x == null) {
            statement.setObject(parameterName, null);
        } else if (wrappedType != null) {
            wrappedType.set(statement, parameterName, unwrap(x));
        } else {
            statement.setObject(parameterName, x);
        }
    }

    /**
     * Sets a value of type T at the specified parameter index in the PreparedStatement with SQL type information.
     * Extracts the wrapped value if JSON annotations or value extractors are available.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the index of the parameter to set (1-based)
     * @param x the value to set, may be null
     * @param sqlTypeOrLength the SQL type code or length information
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final T x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        if (x == null) {
            statement.setObject(columnIndex, null, sqlTypeOrLength);
        } else if (wrappedType != null) {
            wrappedType.set(statement, columnIndex, unwrap(x), sqlTypeOrLength);
        } else {
            statement.setObject(columnIndex, x, sqlTypeOrLength);
        }
    }

    /**
     * Sets a value of type T for the specified parameter name in the CallableStatement with SQL type information.
     * Extracts the wrapped value if JSON annotations or value extractors are available.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the value to set, may be null
     * @param sqlTypeOrLength the SQL type code or length information
     * @throws NullPointerException if {@code statement} is null when this method or the selected value type accesses the JDBC resource
     * @throws SQLException if a database access error occurs
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final T x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException, RuntimeException {
        if (x == null) {
            statement.setObject(parameterName, null, sqlTypeOrLength);
        } else if (wrappedType != null) {
            wrappedType.set(statement, parameterName, unwrap(x), sqlTypeOrLength);
        } else {
            statement.setObject(parameterName, x, sqlTypeOrLength);
        }
    }

    /**
     * Extracts and writes the wrapped value using its handler. A null reference writes
     * the literal {@code null}. In generic object mode the runtime handler determines
     * the representation.
     *
     * <ul>
     *   <li>Direct handlers apply their configured formats. For example, the integer
     *       {@code 5} normally writes as a JSON number.</li>
     *   <li>Structured values such as maps and beans use compact embedded JSON with a
     *       {@link com.landawn.abacus.parser.JsonSerConfig}. An XML configuration writes
     *       escaped JSON text and rejects a present-null {@code Nullable} at any depth.
     *       See the {@link Type#serializeTo(CharacterWriter, Object, JsonXmlSerConfig) embedded JSON rules}.</li>
     *   <li>Other configurations use escaped {@code stringOf} text for structured values.
     *       An unannotated {@link ObjectType} uses its escaped {@code toString()} text.</li>
     *   <li>JDBC handlers without a serialization category, including Blob, Ref, RowId,
     *       SQLXML, SQL Array and Struct, use their own {@code serializeTo} methods.</li>
     * </ul>
     *
     * <p>For a tracked wrapper (whose wrapped type is not a primitive, primitive wrapper or {@code String}),
     * a reference back to an active wrapper writes unquoted {@code null} when
     * {@link JsonXmlSerConfig#isCircularReferenceSupported()} is enabled and throws
     * {@link com.landawn.abacus.exception.ParsingException} otherwise or when container nesting exceeds
     * 256 active containers.</p>
     *
     * @param writer the CharacterWriter to write to
     * @param x the value to write, may be null
     * @param config the serialization configuration for formatting options
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the null literal or the selected wrapped/runtime value representation to {@code writer} fails
     * @throws com.landawn.abacus.exception.ParsingException if a tracked wrapper encounters a circular reference while
     *         circular-reference support is disabled, or if container nesting exceeds 256 active containers
     * @throws RuntimeException if the annotated or auto-detected value accessor throws, propagated unwrapped,
     *         or the selected runtime serializer rejects a value (including a present-null Nullable under XML)
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, RuntimeException {
        Objects.requireNonNull(writer);
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else if (wrappedType != null) {
            if (!trackReferences) {
                AbstractTupleType.serializeSlot(writer, wrappedType, unwrap(x), config);
            } else if (!AbstractTupleType.enterMutableContainer(x, config)) {
                writer.write(NULL_CHAR_ARRAY);
            } else {
                try {
                    AbstractTupleType.serializeSlot(writer, wrappedType, unwrap(x), config);
                } finally {
                    AbstractTupleType.exitMutableContainer(x);
                }
            }
        } else {
            final Type<Object> realType = runtimeHandler(x);

            if (realType == null) {
                // A plain ObjectType would dispatch back here. Keep the historical toString form.
                writeText(writer, x.toString(), config);
            } else {
                AbstractTupleType.serializeSlot(writer, realType, x, config);
            }
        }
    }

    /**
     * Guards the creator-dependent read paths: a value member without a creator is only legal on an enum,
     * and {@link EnumType} serves those reads from its reverse map without reaching this class.
     * @throws UnsupportedOperationException if the wrapped class has no supported JsonCreator method or constructor for reading values
     */
    private void checkCreatorAvailable() throws UnsupportedOperationException {
        if (jsonCreatorMethod == null) {
            throw new UnsupportedOperationException(
                    "No 'JsonCreator' method is declared in class " + typeClass.getName() + "; values can be written but not read back");
        }
    }

    /**
     * Whether the compiled constructors of {@code cls} may take parameters the compiler added to the source ones: the
     * enclosing instance of a non-static member, local or anonymous class, or the local variables a local or anonymous
     * class captures. Such a constructor's parameter list (a 0-arg source constructor compiled to {@code (String val$x)})
     * says nothing about the wrapped value, so it must not be taken as a value creator.
     * <p>
     * Captured variables are recognized by their synthetic fields or, when the class file records them, by synthetic or
     * implicit parameters; a variable used only by a constructor of a class whose compiler records neither cannot be told
     * apart from a declared parameter.
     * </p>
     */
    static boolean hasCompilerAddedConstructorParameters(final Class<?> cls) {
        // Fix (review 2026-11-26): only non-static member classes were excluded, so a capturing local class's
        // (String val$x) constructor was used as a String creator and valueOf("abc") silently built an instance with a
        // null value (the text went to the captured variable).
        if (cls.isMemberClass()) {
            return !Modifier.isStatic(cls.getModifiers());
        } else if ((!cls.isLocalClass() && !cls.isAnonymousClass()) || cls.isRecord() || cls.isEnum()) {
            return false; // top-level classes; local records and enums are implicitly static and capture nothing
        }

        final Method enclosingMethod = cls.getEnclosingMethod();

        if (cls.getEnclosingConstructor() != null || (enclosingMethod != null && !Modifier.isStatic(enclosingMethod.getModifiers()))) {
            return true; // declared in an instance context: every constructor takes the enclosing instance
        }

        for (final Field field : cls.getDeclaredFields()) {
            if (field.isSynthetic() && !Modifier.isStatic(field.getModifiers())) {
                return true; // val$x (captured variable) or this$0 (enclosing instance of an initializer-declared class)
            }
        }

        for (final Constructor<?> constructor : cls.getDeclaredConstructors()) {
            if (enclosingMethod == null && constructor.getParameterCount() > 0 && constructor.getParameterTypes()[0] == cls.getEnclosingClass()) {
                return true; // declared in an initializer, which may be an instance one: a leading enclosing-class parameter
            }

            for (final java.lang.reflect.Parameter parameter : constructor.getParameters()) {
                if (parameter.isSynthetic() || parameter.isImplicit()) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean hasDeclaredNonBridgeTwin(final Method[] declaredMethods, final Method bridge) {
        for (final Method m : declaredMethods) {
            if (!m.isBridge() && m.getName().equals(bridge.getName()) && m.getParameterCount() == bridge.getParameterCount()) {
                return true;
            }
        }

        return false;
    }

    /**
     * Analyzes a class to extract creator and value extractor functions for single-value types.
     * Searches for factory methods, constructors, and getter methods following common naming patterns.
     * Only non-static, non-final, non-transient, non-synthetic fields are candidates (a transient field is a
     * cache, not the wrapped value; a synthetic field is the compiler's, e.g. an inner class's {@code this$0}).
     * The conventional value getters ({@code value()}, {@code getValue()}, {@code get()}) take precedence; otherwise
     * only a public no-arg method whose name is derived from the field ({@code getXxx}, {@code isXxx}, {@code xxx},
     * {@code xxxValue}) is accepted as the extractor, and primitive field types accept their boxed getter return types.
     *
     * @param <T> the type to analyze
     * @param typeClass the class to analyze for value extraction patterns
     * @return a tuple containing the value type, creator function, and value extractor function,
     *         or a tuple of {@code (null, null, null)} if no suitable pattern is found
     * @throws IllegalArgumentException if the detected creator's parameter cannot accept the value field's type, or its
     *         return type contradicts the wrapper's type arguments
     */
    @SuppressFBWarnings("REC_CATCH_EXCEPTION")
    static <T> Tuple3<Type<Object>, Function<String, T>, Function<T, Object>> getCreatorAndValueExtractor(final Class<T> typeClass)
            throws IllegalArgumentException {
        final Tuple4<Type<Object>, Function<String, T>, Function<T, Object>, Function<Object, T>> detected = getCreatorAndValueExtractor(typeClass,
                new ValueTypeResolver(typeClass, List.of()), typeClass.getDeclaredFields(), typeClass.getDeclaredMethods());
        return Tuple.of(detected._1, detected._2, detected._3);
    }

    /**
     * Discovers the value codec, text creator, extractor and typed creator while retaining resolved generic metadata.
     *
     * @param <T> the wrapper type
     * @param typeClass the class to inspect
     * @param resolver the declared generic context and creator compatibility checker
     * @param fields declared fields of the wrapper
     * @param methods declared methods of the wrapper
     * @return the four detected components, or four nulls if no complete single-value pattern exists
     * @throws IllegalArgumentException if the creator's declared types are incompatible with the wrapped value
     */
    @SuppressFBWarnings("REC_CATCH_EXCEPTION")
    private static <T> Tuple4<Type<Object>, Function<String, T>, Function<T, Object>, Function<Object, T>> getCreatorAndValueExtractor(final Class<T> typeClass,
            final ValueTypeResolver resolver, final Field[] fields, final Method[] methods) {
        final Constructor<?>[] constructors = typeClass.getDeclaredConstructors();
        final boolean isAbstractClass = Modifier.isAbstract(typeClass.getModifiers());
        // Non-static member inner classes compile a 0-arg constructor with an implicit synthetic enclosing-instance parameter;
        // local and anonymous classes may also take captured variables (review 2026-11-26).
        final boolean canUseConstructor = !isAbstractClass && !hasCompilerAddedConstructorParameters(typeClass);

        List<Field> matchedFields = null;

        try {
            // transient = a cache (java.util.Locale's languageTag), synthetic = compiler-owned (this$0): neither is the value.
            // Self-typed fields and copy constructors/factories taking typeClass are excluded to avoid infinite recursion.
            matchedFields = N.filter(fields, f -> !Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers())//
                    && !Modifier.isTransient(f.getModifiers()) && !f.isSynthetic() && f.getType() != typeClass //
                    && ((canUseConstructor && N.anyMatch(constructors, c -> Modifier.isPublic(c.getModifiers()) //
                            && c.getParameterCount() == 1 && c.getParameterTypes()[0] != typeClass //
                            && ClassUtil.wrapPrimitive(c.getParameterTypes()[0]).isAssignableFrom(ClassUtil.wrapPrimitive(f.getType()))))
                            || N.anyMatch(methods, m -> Modifier.isPublic(m.getModifiers()) && Modifier.isStatic(m.getModifiers())//
                                    && typeClass.isAssignableFrom(m.getReturnType()) //
                                    && m.getParameterCount() == 1 && m.getParameterTypes()[0] != typeClass //
                                    && ClassUtil.wrapPrimitive(m.getParameterTypes()[0]).isAssignableFrom(ClassUtil.wrapPrimitive(f.getType())))));
        } catch (final Exception e) {
            // ignore
        }

        // if no fields matched or more than one matched, return null.
        if (N.size(matchedFields) != 1) {
            return Tuple.of(null, null, null, null);
        }

        final Field valueField = matchedFields.get(0);
        final Class<?> valueType = valueField.getType();

        Method factoryMethod = null;

        for (final String methodName : factoryMethodNames) {
            try {
                factoryMethod = typeClass.getMethod(methodName, valueType);

                if (Modifier.isPublic(factoryMethod.getModifiers()) && Modifier.isStatic(factoryMethod.getModifiers())
                        && typeClass.isAssignableFrom(factoryMethod.getReturnType())) {
                    break;
                } else {
                    factoryMethod = null;
                }
            } catch (final Exception e) {
                // ignore
            }
        }

        if (factoryMethod == null) {
            try {
                factoryMethod = N.findFirst(methods, it -> Modifier.isPublic(it.getModifiers()) //
                        && Modifier.isStatic(it.getModifiers()) //
                        && typeClass.isAssignableFrom(it.getReturnType()) //
                        && it.getParameterCount() == 1 && it.getParameterTypes()[0] != typeClass //
                        && ClassUtil.wrapPrimitive(it.getParameterTypes()[0]).isAssignableFrom(ClassUtil.wrapPrimitive(valueType))).orElseNull();
            } catch (final Exception e) {
                // ignore
            }
        }

        Constructor<?> constructor = null;

        if (factoryMethod == null && canUseConstructor) {
            try {
                constructor = typeClass.getConstructor(valueType);
                if (!Modifier.isPublic(constructor.getModifiers())) {
                    constructor = null;
                }
            } catch (final Exception e) {
                // ignore
            }

            if (constructor == null) {
                try {
                    constructor = N.findFirst(constructors, it -> Modifier.isPublic(it.getModifiers()) //
                            && it.getParameterCount() == 1 && it.getParameterTypes()[0] != typeClass //
                            && it.getParameterTypes()[0].isAssignableFrom(valueType))
                            .or(() -> N.findFirst(constructors, it -> Modifier.isPublic(it.getModifiers()) //
                                    && it.getParameterCount() == 1 && it.getParameterTypes()[0] != typeClass //
                                    && ClassUtil.wrapPrimitive(it.getParameterTypes()[0]).isAssignableFrom(ClassUtil.wrapPrimitive(valueType))))
                            .orElseNull();
                } catch (final Exception e) {
                    // ignore
                }
            }
        }

        // The matchedFields pre-filter applies the same tests as the lookups above (a public one-arg constructor,
        // or a public static one-arg method returning typeClass, that takes the field's type), so this is a
        // defensive check. If neither a factory method nor a one-arg constructor was found, the object cannot be
        // reconstructed - advertising only a value
        // extractor would break the documented stringOf/valueOf round-trip (the value would serialize as
        // the single field but deserialize as a raw String). Treat such classes as plain object types.
        if (factoryMethod == null && constructor == null) {
            return Tuple.of(null, null, null, null);
        }

        Method getMethod = null;

        for (final String methodName : getValueMethodNames) {
            try {
                getMethod = typeClass.getMethod(methodName);

                if (Modifier.isPublic(getMethod.getModifiers()) && !Modifier.isStatic(getMethod.getModifiers())
                        && ValueTypeResolver.isGetterReturnCompatible(typeClass, valueField, getMethod)) {
                    break;
                } else {
                    getMethod = null;
                }
            } catch (final Exception e) {
                // ignore
            }
        }

        if (getMethod == null) {
            try {
                // Only a getter named after the field is the value accessor. "Any public no-arg method with an
                // assignable return type" picked java.util.Locale.getLanguage() (dropping the country) and depends
                // on getDeclaredMethods() order. The Object contract methods can never match a derived name.
                final String fieldName = valueField.getName();
                final String capitalized = Strings.capitalize(fieldName);
                final List<String> derivedNames = List.of("get" + capitalized, "is" + capitalized, fieldName, fieldName + "Value");

                getMethod = N.findFirst(methods, it -> Modifier.isPublic(it.getModifiers()) //
                        && !Modifier.isStatic(it.getModifiers()) //
                        && derivedNames.contains(it.getName()) //
                        && it.getParameterCount() == 0 //
                        && ValueTypeResolver.isGetterReturnCompatible(typeClass, valueField, it)).orElseNull();
            } catch (final Exception e) {
                // ignore
            }
        }

        if (getMethod == null && !Modifier.isPublic(valueField.getModifiers())) {
            return Tuple.of(null, null, null, null);
        }

        final Method fm = factoryMethod;
        final Constructor<?> cons = constructor;
        final java.lang.reflect.Type creatorParamType;
        if (fm != null) {
            creatorParamType = fm.getGenericParameterTypes()[0];
        } else {
            final java.lang.reflect.Type[] genericParams = cons.getGenericParameterTypes();
            creatorParamType = genericParams.length == 1 ? genericParams[0] : cons.getParameterTypes()[0];
        }
        resolver.checkCreator(valueField.getGenericType(), creatorParamType, fm);
        // Parse the declared value before calling a potentially broader Object/Collection creator.
        final Type<Object> parameterType = resolver.valueType(valueField.getGenericType());

        // The detected members are public, but a non-public declaring class (e.g. a private nested class) still
        // denies reflective access from this library, so open them as the annotated JsonValue/JsonCreator path does.
        ClassUtil.setAccessibleQuietly(fm, true);
        ClassUtil.setAccessibleQuietly(cons, true);
        ClassUtil.setAccessibleQuietly(getMethod != null ? getMethod : valueField, true);

        // JDBC already supplies the declared value. Keep that path separate from text parsing: a driver string
        // need not be the codec's representation, and stringOf can discard timestamp nanoseconds or stream identity.
        final Function<Object, T> typedCreator = fm != null ? value -> (T) ClassUtil.invokeMethod(fm, value)
                : value -> (T) ClassUtil.invokeConstructor(cons, value);
        final Function<String, T> creator = str -> typedCreator.apply(parameterType == null ? str : parameterType.valueOf(str));

        final Method getter = getMethod;

        final Function<T, Object> valueExtractor = getter != null ? x -> ClassUtil.invokeMethod(x, getter) : x -> {
            try {
                return valueField.get(x);
            } catch (final IllegalAccessException e) {
                throw ExceptionUtil.toRuntimeException(e, true);
            }
        };

        return Tuple.of(parameterType, creator, valueExtractor, typedCreator);
    }
}
