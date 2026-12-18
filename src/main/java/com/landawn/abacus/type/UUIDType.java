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
 * Converts {@link java.util.UUID} values to and from canonical UUID text.
 * The parser requires five groups of ASCII hexadecimal digits of lengths 8, 4, 4, 4 and 12.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Type<UUID> type = TypeFactory.getType(UUID.class);
 * UUID uuid = type.valueOf("550e8400-e29b-41d4-a716-446655440000");
 * String str = type.stringOf(uuid);   // Returns the UUID string representation
 * }</pre>
 *
 * <p>This handler inherits {@link #isImmutable()}, which reports {@code false}.</p>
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
     * Returns the Java class handled by this type.
     *
     * @return {@code UUID.class}
     */
    @Override
    public Class<UUID> javaType() {
        return UUID.class;
    }

    /**
     * Formats a UUID using lowercase hexadecimal digits and hyphens.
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
     * Parses a UUID after applying {@link String#trim()}. Uppercase and lowercase
     * hexadecimal digits are accepted. Shortened groups such as {@code "1-1-1-1-1"}
     * are rejected even on JDKs whose {@link UUID#fromString(String)} accepts them.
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

        // Preserve the historical treatment of leading controls and Unicode spaces.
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
