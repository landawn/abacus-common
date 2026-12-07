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
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@code byte[]} values that are serialized as Base64-encoded strings.
 * Converts between raw byte arrays and their standard Base64 string representations,
 * enabling storage and transmission of binary data in text-based formats.
 *
 * <p>The underlying Java type is {@code byte[]}. Unlike {@link BytesType}, which also uses Base64
 * encoding, this type is registered under the name {@code "Base64Encoded"} and treats a
 * {@code null} input to {@link #stringOf(byte[])} as an empty string rather than {@code null}.</p>
 *
 * <p>The JDBC, {@code appendTo}, and {@code serializeTo} methods are inherited from {@link AbstractType}.
 * In JDBC, {@code stringOf(x)} is bound as a {@code VARCHAR} and read back through {@link #valueOf(String)}:
 * consequently a {@code null} array is bound as an empty string (<em>not</em> SQL {@code NULL}), and a SQL
 * {@code NULL} column is read back as an empty array (not {@code null}). By contrast,
 * {@code appendTo(appendable, null)} and {@code serializeTo(writer, null, config)} check {@code x == null}
 * directly and emit {@code "null"}.</p>
 *
 * @see BytesType
 */
public class Base64EncodedType extends AbstractType<byte[]> {

    /**
     * The type name constant used to identify this type within the type system
     * (value: {@code "Base64Encoded"}).
     */
    public static final String BASE64_ENCODED = "Base64Encoded";

    /**
     * Package-private constructor for {@code Base64EncodedType}.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    Base64EncodedType() {
        super(BASE64_ENCODED);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code byte[].class}
     */
    @Override
    public Class<byte[]> javaType() {
        return byte[].class;
    }

    /**
     * Encodes a byte array as a standard Base64 string.
     * Uses {@link com.landawn.abacus.util.Strings#base64Encode(byte[])} internally.
     *
     * <p>Unlike most {@code stringOf} implementations in this package, a {@code null} or empty input
     * yields an empty string (never {@code null}), because {@code Strings.base64Encode} short-circuits
     * to {@link com.landawn.abacus.util.Strings#EMPTY} for both cases.</p>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-empty arrays round-trip exactly; {@code null} and empty arrays both encode
     * to an empty string and decode to an empty array. This is the key distinction from {@link Object#toString()},
     * whose result is not guaranteed to be convertible back into the original value.</p>
     *
     * @param x the byte array to encode; may be {@code null}
     * @return the Base64-encoded string representation of the byte array;
     *         an empty string if {@code x} is {@code null} or empty
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final byte[] x) {
        return Strings.base64Encode(x);
    }

    /**
     * Decodes a Base64-encoded string back to a byte array.
     * Uses {@link com.landawn.abacus.util.Strings#base64Decode(String)} internally.
     *
     * <p>This method parses strings produced by {@code stringOf} back into values of this type. Non-empty arrays
     * round-trip exactly; {@code null} and empty inputs decode to an empty array. Strings produced by
     * {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param base64String the Base64-encoded string to decode; may be {@code null} or empty
     * @return the decoded byte array; an empty byte array if the input is {@code null} or empty
     * @throws IllegalArgumentException if {@code base64String} is not valid Base64 (a character outside the
     *         Base64 alphabet, or malformed padding such as {@code "AQID="})
     * @see #valueOf(Object)
     * @see #stringOf(byte[])
     */
    @Override
    public byte[] valueOf(final String base64String) throws IllegalArgumentException {
        return Strings.base64Decode(base64String);
    }

    /**
     * Converts an arbitrary object to a {@code byte[]}.
     * A {@code byte[]} is returned as is (not copied); every other object is converted through its own type's
     * string form and then {@link #valueOf(String)}, exactly as the inherited default does.
     *
     * @param obj the object to convert; may be {@code null}
     * @return {@code obj} itself if it is a {@code byte[]}, the bytes decoded from the string form of any other
     *         object, or an empty byte array if {@code obj} is {@code null}
     * @throws IllegalArgumentException if the string form of a non-{@code byte[]} {@code obj} is not valid Base64
     * @see #valueOf(String)
     */
    @Override
    public byte[] valueOf(final Object obj) throws IllegalArgumentException {
        // The inherited default would render a byte[] as its list text ("[1, 2, 3]") and then try to
        // Base64-decode that text.
        if (obj instanceof byte[] bytes) {
            return bytes;
        }

        return super.valueOf(obj);
    }

    /**
     * Computes a content-based hash code for the given {@code byte[]} value.
     *
     * @param x the byte array to hash; may be {@code null}
     * @return the content-based hash code of {@code x}
     */
    @Override
    public int hashCode(final byte[] x) {
        return N.hashCode(x);
    }

    /**
     * Compares two {@code byte[]} values for content equality.
     *
     * @param x the first byte array; may be {@code null}
     * @param y the second byte array; may be {@code null}
     * @return {@code true} if both arrays are {@code null} or have equal length and elements
     */
    @Override
    public boolean equals(final byte[] x, final byte[] y) {
        return N.equals(x, y);
    }
}
