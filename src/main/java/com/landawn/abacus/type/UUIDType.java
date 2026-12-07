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

import java.util.UUID;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.UUID} objects.
 * This class provides serialization, deserialization, and type conversion capabilities
 * for UUID instances. It handles conversion between UUID objects and their standard
 * string representation in the format "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx".
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Type<UUID> type = TypeFactory.getType(UUID.class);
 * UUID uuid = type.valueOf("550e8400-e29b-41d4-a716-446655440000");
 * String str = type.stringOf(uuid);   // Returns the UUID string representation
 * }</pre>
 *
 * <p>Like the other JDK value handlers outside the primary/number/string/enum families (the {@code java.time}
 * handlers, {@code URI}, {@code URL}, ...), this handler does not override {@link #isImmutable()}, which therefore
 * reports {@code false}.</p>
 */
public class UUIDType extends AbstractType<UUID> {

    /**
     * The type name identifier for {@link java.util.UUID} type (the simple class name {@code "UUID"}).
     */
    public static final String UUID = "UUID";

    /**
     * Constructs a UUIDType instance.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    UUIDType() {
        super(UUID);
    }

    /**
     * Returns the Class object representing the UUID class.
     * <p>
     * This method returns {@code UUID.class}, which is the Class object for the
     * {@link java.util.UUID} class that this UUIDType handles.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<UUID> uuidType = TypeFactory.getType(UUID.class);
     * Class<UUID> clazz = uuidType.javaType();   // Returns UUID.class
     * }</pre>
     *
     * @return the Class object for UUID.class
     */
    @Override
    public Class<UUID> javaType() {
        return UUID.class;
    }

    /**
     * Converts a UUID instance to its string representation.
     * <p>
     * This method returns the standard string representation of the UUID in the format
     * "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" where 'x' is a hexadecimal digit.
     * If the input UUID is {@code null}, this method returns {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<UUID> type = TypeFactory.getType(UUID.class);
     * UUID uuid = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
     * String str = type.stringOf(uuid);   // Returns "550e8400-e29b-41d4-a716-446655440000"
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the UUID instance to convert to string
     * @return the string representation of the UUID, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final UUID x) {
        return x == null ? null : x.toString();
    }

    /**
     * Parses a string representation to create a UUID instance.
     * <p>
     * This method creates a UUID instance from the provided string using {@link UUID#fromString(String)}.
     * The string must be in the standard UUID format "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
     * where 'x' is a hexadecimal digit. If the string is {@code null}, empty, or blank, this method returns {@code null}.
     * Leading and trailing whitespace is trimmed before parsing.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<UUID> type = TypeFactory.getType(UUID.class);
     * UUID uuid = type.valueOf("550e8400-e29b-41d4-a716-446655440000");
     * // uuid represents the parsed UUID object
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert to a UUID
     * @return a UUID instance created from the string, or {@code null} if the string is {@code null}, empty, or blank
     * @throws IllegalArgumentException if the string is not in the correct UUID format.
     * @see #valueOf(Object)
     * @see #stringOf(UUID)
     */
    @MayReturnNull
    @Override
    public UUID valueOf(final String str) throws IllegalArgumentException {
        if (Strings.isBlank(str)) {
            return null;
        }

        // trim() as in r148 (not strip()): leading control characters are tolerated and Unicode spaces are not removed.
        final String value = str.trim();

        // UUID.fromString accepts shortened hexadecimal groups on some supported JDKs
        // (for example, "1-1-1-1-1"). Validate canonical 8-4-4-4-12 hex syntax directly
        // to reject non-canonical aliases without allocating result.toString().
        if (!isCanonicalUuid(value)) {
            throw new IllegalArgumentException("Invalid UUID string: " + str);
        }

        return java.util.UUID.fromString(value);
    }

    /**
     * Converts an object to a {@link UUID}, returning an existing {@code UUID} instance unchanged.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same {@code UUID} if {@code obj} is already a {@code UUID}, a parsed {@code UUID} otherwise,
     *         or {@code null} if {@code obj} is {@code null} or converts to a blank string
     * @throws IllegalArgumentException if the string representation is not in canonical UUID format
     */
    @MayReturnNull
    @Override
    public UUID valueOf(final Object obj) throws IllegalArgumentException {
        return obj instanceof UUID uuid ? uuid : super.valueOf(obj);
    }

    private static boolean isCanonicalUuid(final String value) {
        if (value.length() != 36 || value.charAt(8) != '-' || value.charAt(13) != '-' || value.charAt(18) != '-' || value.charAt(23) != '-') {
            return false;
        }

        for (int i = 0; i < 36; i++) {
            if (i == 8 || i == 13 || i == 18 || i == 23) {
                continue;
            }

            final char ch = value.charAt(i);

            if (!((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F'))) {
                return false;
            }
        }

        return true;
    }

    /**
     * Indicates whether {@link UUID} values are comparable.
     * {@link UUID} implements {@link Comparable}, so this returns {@code true}.
     *
     * @return {@code true}, always, because {@link UUID} is {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }
}
