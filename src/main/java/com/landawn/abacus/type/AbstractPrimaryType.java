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

import com.landawn.abacus.util.N;

/**
 * Common conversion and comparison defaults for scalar types such as strings,
 * booleans and primitive wrappers. Subclasses can override these defaults for
 * mutable values and classes without a natural order.
 *
 * @param <T> the primary type (e.g., {@code Integer}, {@code String}, {@code Boolean}, {@code Character})
 */
public abstract class AbstractPrimaryType<T> extends AbstractType<T> {

    /**
     * Constructs an {@code AbstractPrimaryType} with the specified type name.
     *
     * @param typeName the name of the primary type (e.g., "Integer", "String", "Boolean")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractPrimaryType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns {@code true} for this base implementation. Specialized primary types may override this
     * when their represented values are mutable.
     *
     * @return {@code true} by default
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Returns {@code true} for this base implementation. Specialized primary types may override this
     * when their represented values are not naturally comparable.
     *
     * @return {@code true} by default
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Converts an object to this primary type.
     * String inputs go directly to {@link #valueOf(String)}. For other non-null
     * inputs the runtime handler first renders the value as text.
     *
     * @param obj the object to convert, may be {@code null}
     * @return the converted primary type value, or the default value if {@code obj} is {@code null}
     * @throws RuntimeException if the source type cannot produce its string representation or this type rejects that representation.
     */
    @Override
    public T valueOf(final Object obj) throws RuntimeException {
        if (obj == null) {
            return defaultValue();
        }

        return valueOf(obj instanceof String text ? text : N.stringOf(obj));
    }
}
