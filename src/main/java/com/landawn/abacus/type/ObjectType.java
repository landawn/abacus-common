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

/**
 * Fallback handler for {@link Object} and classes without a more specific handler.
 * Use {@link Type#of(Class)} to obtain the handler for a particular class.
 *
 * <p>For a recognized single-value wrapper, the handler converts the wrapped value and
 * uses the corresponding factory or constructor to reconstruct the object. A class can
 * specify the pair explicitly with {@link com.landawn.abacus.annotation.JsonXmlValue}
 * and {@link com.landawn.abacus.annotation.JsonXmlCreator}.</p>
 *
 * <p>In plain object mode, formatting can delegate to the runtime type's handler or the
 * value's own {@code toString()}. Parsing a string in this mode returns the string itself.
 * Assigning that result to a more specific type can cause a {@link ClassCastException}.</p>
 *
 * @param <T> the Java class handled by this instance
 */
public final class ObjectType<T> extends SingleValueType<T> {

    /** The type name constant for Object type identification, equal to {@code "Object"}. */
    public static final String OBJECT = Object.class.getSimpleName();

    /**
     * Constructs an {@code ObjectType} for {@link Object}, the general fallback handler used when
     * no more specific type is registered for a value's runtime class.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    ObjectType() {
        this((Class<T>) Object.class);
    }

    /**
     * Constructs an {@code ObjectType} for a specific class, taking the canonical class name of
     * {@code targetClass} as the type name.
     *
     * @param targetClass the class to create a type handler for
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}, or the class has incomplete,
     *         duplicate, or invalid JSON value/creator annotations.
     */
    protected ObjectType(final Class<T> targetClass) throws IllegalArgumentException {
        super(targetClass);
    }

    /**
     * Constructs an ObjectType with a custom type name and specific class.
     *
     * @param typeName the custom name for this type
     * @param targetClass the class to create a type handler for
     * @throws IllegalArgumentException if {@code typeName} or {@code targetClass} is {@code null}, or the class has
     *         incomplete, duplicate, or invalid JSON value/creator annotations.
     */
    protected ObjectType(final String typeName, final Class<T> targetClass) throws IllegalArgumentException {
        super(typeName, targetClass);
    }

    ObjectType(final String typeName, final Class<T> targetClass, final TypeFactory.TypeArguments arguments) {
        super(typeName, targetClass, arguments);
    }
}
