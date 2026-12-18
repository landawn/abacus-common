/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.util.Map;

/**
 * The abstract base class for {@code Optional} and {@code Nullable} types in the type system.
 * <p>
 * This class provides common functionality for handling {@code Optional}-like container types
 * that represent values that may or may not be present. Built-in handlers serialize unwrapped
 * values (or {@code null}) directly; {@link #IS_PRESENT}, {@link #VALUE}, and {@link #getMapType()}
 * are retained as protected helpers for custom subclasses that use map-based representations.
 * </p>
 *
 * @param <T> the {@code Optional} type (e.g., {@code Optional}, {@code OptionalInt}, {@code OptionalLong})
 */
public abstract class AbstractOptionalType<T> extends AbstractType<T> {

    /** Standard field name for the presence indicator in map-based optional representations. */
    protected static final String IS_PRESENT = "isPresent";

    /** Standard field name for the actual value in map-based optional representations. */
    protected static final String VALUE = "value";

    // Built-in optional handlers only serialize the unwrapped value. Defer map lookup
    // until a custom subclass asks for it, including when TypeFactory is starting up.
    private static final class MapTypeHolder {
        static final Type<Map<Object, Object>> TYPE = TypeFactory.getType("Map<Object, Object>");
    }

    /**
     * Constructs an {@code AbstractOptionalType} with the specified type name.
     *
     * @param typeName the name of the Optional type (e.g., "Optional", "OptionalInt", "OptionalLong")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractOptionalType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns the cached {@code Map<Object, Object>} type instance available to subclasses.
     * The first call resolves the map type for subclasses with a structured representation.
     *
     * @return the shared {@code Type} instance for {@code Map<Object, Object>}
     */
    protected static Type<Map<Object, Object>> getMapType() {
        return MapTypeHolder.TYPE;
    }

    /**
     * Returns {@code true} because this type represents an {@code Optional} or
     * {@code Nullable} container type — values may or may not be present.
     *
     * @return {@code true}
     */
    @Override
    public boolean isOptionalOrNullable() {
        return true;
    }
}
