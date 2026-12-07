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

    /** Lazily-initialized cached instance of the {@code Map<Object, Object>} type for subclass helpers. */
    private static volatile Type<Map<Object, Object>> mapType = null;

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
     * <p>
     * This method uses double-checked locking so the common (already-initialized) path is
     * lock-free. Built-in optional handlers serialize unwrapped values directly rather than
     * converting through {@code Map<Object, Object>}, while subclasses may use this helper for
     * structured map representations.
     * </p>
     *
     * @return the shared {@code Type} instance for {@code Map<Object, Object>}
     */
    protected static Type<Map<Object, Object>> getMapType() {
        Type<Map<Object, Object>> local = mapType;

        if (local == null) {
            synchronized (AbstractOptionalType.class) {
                local = mapType;

                if (local == null) {
                    mapType = local = TypeFactory.getType("Map<Object, Object>");
                }
            }
        }

        return local;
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
