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

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * Type handler for {@link java.nio.ByteBuffer} values.
 * Converts between {@code ByteBuffer} instances and their Base64-encoded string representations,
 * enabling storage and transmission of binary buffer data in text-based formats.
 *
 * <p>The buffer's content is defined as the bytes from index {@code 0} up to (but not including)
 * the current {@link java.nio.ByteBuffer#position() position}. The position, limit, and mark are
 * preserved across calls to {@link #stringOf(ByteBuffer)} and {@link #byteArrayOf(ByteBuffer)}.
 * This handler also compares and hashes the written bytes. The JDK buffer's own equality and
 * ordering operations instead use the remaining bytes.</p>
 *
 * <p>JDBC {@code get}/{@code set} operations are inherited from {@link AbstractType} and therefore
 * transfer the Base64 string via {@link java.sql.ResultSet#getString} /
 * {@link java.sql.PreparedStatement#setString} ({@code VARCHAR}), rather than native binary columns.
 * For database {@code BINARY}/{@code VARBINARY}/{@code BLOB} data, prefer {@link BytesType} or {@link BlobType}.</p>
 *
 * @see java.nio.ByteBuffer
 */
@SuppressWarnings("java:S2160")
public class ByteBufferType extends AbstractType<ByteBuffer> {

    /**
     * The type name constant used to identify this type within the type system
     * (value: {@code "ByteBuffer"}).
     */
    public static final String BYTE_BUFFER = "ByteBuffer";

    private final Class<ByteBuffer> typeClass;

    private static final Class<? extends ByteBuffer> HEAP_BUFFER_CLASS = ByteBuffer.wrap(N.EMPTY_BYTE_ARRAY).getClass();

    /** Initialized only when a heap buffer does not satisfy the requested class. */
    private static final class DirectBufferClass {
        private static final Class<? extends ByteBuffer> TYPE = ByteBuffer.allocateDirect(0).getClass();
    }

    /**
     * Package-private constructor for {@code ByteBufferType} using the standard {@link java.nio.ByteBuffer} class.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    ByteBufferType() {
        super(BYTE_BUFFER);

        typeClass = ByteBuffer.class;
    }

    /**
     * Package-private constructor for {@code ByteBufferType} with a specific {@link java.nio.ByteBuffer} subclass.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     *
     * @param targetClass the specific {@code ByteBuffer} subclass represented by this type handler; also used as the type name source
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    ByteBufferType(final Class<? extends ByteBuffer> targetClass) throws IllegalArgumentException {
        super(ClassUtil.getSimpleClassName(targetClass));

        typeClass = (Class<ByteBuffer>) targetClass;
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return the {@code ByteBuffer} class (or the specific subclass) this handler was created for
     */
    @Override
    public Class<ByteBuffer> javaType() {
        return typeClass;
    }

    /**
     * Indicates that this type handler manages {@link java.nio.ByteBuffer} values.
     *
     * @return {@code true} always
     */
    @Override
    public boolean isByteBuffer() {
        return true;
    }

    /**
     * Compares the written prefixes in signed byte order, using the same lexicographic ordering as
     * {@link ByteBuffer#compareTo(ByteBuffer)} on those prefixes. A shorter matching prefix sorts first.
     *
     * @param x the first buffer, possibly {@code null}
     * @param y the second buffer, possibly {@code null}
     * @return a negative integer, zero, or a positive integer according to the ordering, with nulls first
     */
    @Override
    public int compare(final ByteBuffer x, final ByteBuffer y) {
        if (x == y) {
            return 0;
        }
        if (x == null || y == null) {
            return x == null ? -1 : 1;
        }

        // A decoded buffer is positioned at its limit. Comparing remaining bytes would make
        // every pair of decoded values equal, even when their serializations differ.
        if (x.hasArray() && y.hasArray()) {
            // Arrays.compare uses the same signed byte ordering. A slice can start anywhere in its array.
            final int xStart = x.arrayOffset();
            final int yStart = y.arrayOffset();
            return Arrays.compare(x.array(), xStart, xStart + x.position(), y.array(), yStart, yStart + y.position());
        }

        return x.slice(0, x.position()).compareTo(y.slice(0, y.position()));
    }

    /**
     * Tests whether the buffers have identical bytes from index zero to their respective positions.
     *
     * @param x the first buffer, possibly {@code null}
     * @param y the second buffer, possibly {@code null}
     * @return {@code true} if both buffers are null or have equal written prefixes of the same length
     */
    @Override
    public boolean equals(final ByteBuffer x, final ByteBuffer y) {
        return x == y || (x != null && y != null && x.position() == y.position() && compare(x, y) == 0);
    }

    /**
     * Compares the written bytes using {@link #equals(ByteBuffer, ByteBuffer)}.
     *
     * @param x the first buffer, possibly {@code null}
     * @param y the second buffer, possibly {@code null}
     * @return whether the written prefixes are equal or both arguments are null
     */
    @Override
    public boolean deepEquals(final ByteBuffer x, final ByteBuffer y) {
        return equals(x, y);
    }

    /**
     * Hashes the written prefix used by {@link #equals(ByteBuffer, ByteBuffer)}.
     *
     * @param x the buffer, possibly {@code null}
     * @return the hash of the bytes before the position, or zero for null
     */
    @Override
    public int hashCode(final ByteBuffer x) {
        if (x == null) {
            return 0;
        }

        // Preserve ByteBuffer's reverse-order, signed-byte hash without creating a slice.
        int hash = 1;
        if (x.hasArray()) {
            final byte[] bytes = x.array();
            final int start = x.arrayOffset();
            for (int i = start + x.position() - 1; i >= start; i--) {
                hash = 31 * hash + bytes[i];
            }
        } else {
            for (int i = x.position() - 1; i >= 0; i--) {
                hash = 31 * hash + x.get(i);
            }
        }

        return hash;
    }

    /**
     * Hashes the written bytes using {@link #hashCode(ByteBuffer)}.
     *
     * @param x the buffer, possibly {@code null}
     * @return the hash of the written prefix, or zero for null
     */
    @Override
    public int deepHashCode(final ByteBuffer x) {
        return hashCode(x);
    }

    /**
     * Converts a {@link java.nio.ByteBuffer} to its Base64-encoded string representation.
     * The encoded bytes are taken from position {@code 0} to the buffer's current
     * {@link java.nio.ByteBuffer#position() position}; the buffer's position, limit, and mark are
     * not modified.
     *
     * @param x the {@code ByteBuffer} to encode; may be {@code null}
     * @return the Base64-encoded string of the buffer's written content,
     *         or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final ByteBuffer x) {
        if (x == null) {
            return null;
        }

        final int len = x.position();

        if (len == 0) {
            return Strings.EMPTY;
        } else if (!x.hasArray()) {
            // The JDK encoder also copies inaccessible backing arrays. A bulk read avoids
            // creating both the input slice and an output ByteBuffer around that copy.
            return Base64.getEncoder().encodeToString(byteArrayOf(x));
        } else if (x.arrayOffset() == 0 && len == x.array().length) {
            return Base64.getEncoder().encodeToString(x.array());
        } else {
            final ByteBuffer encoded = Base64.getEncoder().encode(x.slice(0, len));
            return new String(encoded.array(), encoded.arrayOffset(), encoded.remaining(), StandardCharsets.ISO_8859_1);
        }
    }

    /**
     * Decodes a Base64-encoded string and returns a {@link java.nio.ByteBuffer} wrapping the decoded bytes.
     * The resulting buffer has its position set to the length of the decoded array
     * (i.e. positioned at the end of the written data, consistent with the convention used by
     * {@link #byteArrayOf(ByteBuffer)} and {@link #valueOf(byte[])}).
     *
     * <p>The returned buffer is an instance of the class this handler was created for: a heap buffer for
     * {@link java.nio.ByteBuffer} itself, a direct buffer for a handler whose class only direct buffers
     * satisfy (a direct buffer is also a {@link java.nio.MappedByteBuffer} on this JDK). A handler created for
     * a buffer class that neither can satisfy cannot be constructed from text at all.</p>
     *
     * @param str the Base64-encoded string to decode; may be {@code null} or empty
     * @return a buffer wrapping the decoded bytes with its position at the end of the data,
     *         an empty buffer if {@code str} is empty, or {@code null} if {@code str} is {@code null}
     * @throws IllegalArgumentException if {@code str} is not valid Base64 (a character outside the
     *         Base64 alphabet, or malformed padding)
     * @throws UnsupportedOperationException if non-null text is supplied for a buffer class that neither a
     *         heap nor a direct buffer is an instance of
     * @see #valueOf(Object)
     * @see #stringOf(ByteBuffer)
     */
    @MayReturnNull
    @Override
    public ByteBuffer valueOf(final String str) throws IllegalArgumentException, UnsupportedOperationException {
        if (str == null) {
            return null; // NOSONAR
        } else if (str.isEmpty()) {
            return wrap(N.EMPTY_BYTE_ARRAY);
        } else {
            return wrap(Strings.base64Decode(str));
        }
    }

    /**
     * Wraps raw bytes in a buffer of the handled class, with the position at the end of the data
     * (the convention shared by {@link #valueOf(byte[])} and {@link #byteArrayOf(ByteBuffer)}).
     *
     * <p>{@link #valueOf(byte[])} is {@code static} and can only ever build a heap buffer, so this instance
     * helper is what keeps a handler created for a {@code ByteBuffer} subclass from advertising a
     * {@link #javaType()} it never returns. Assignability is checked against the platform's actual direct
     * buffer class before allocating the payload, so an unsupported class (a read-only buffer class, for
     * example) is rejected without a payload-sized native allocation. On this JDK, {@code DirectByteBuffer}
     * extends {@code MappedByteBuffer}, so the direct allocation satisfies both.</p>
     *
     * @param bytes the content to wrap; must not be {@code null}
     * @return a buffer of the handled class holding {@code bytes}, positioned at {@code bytes.length}
     * @throws UnsupportedOperationException if the handled buffer class is neither a heap nor a direct buffer class
     */
    private ByteBuffer wrap(final byte[] bytes) throws UnsupportedOperationException {
        if (typeClass.isAssignableFrom(HEAP_BUFFER_CLASS)) {
            return ByteBufferType.valueOf(bytes);
        }

        if (!typeClass.isAssignableFrom(DirectBufferClass.TYPE)) {
            throw new UnsupportedOperationException("Content construction is not supported for byte buffer class: " + typeClass.getName());
        }

        final ByteBuffer directBuffer = ByteBuffer.allocateDirect(bytes.length);
        directBuffer.put(bytes);

        // Defensive only: allocateDirect returns DirectBufferClass.TYPE for every capacity, which passed the check above.
        if (typeClass.isInstance(directBuffer)) {
            return directBuffer;
        }

        throw new UnsupportedOperationException("Content construction is not supported for byte buffer class: " + typeClass.getName());
    }

    /**
     * Converts an arbitrary object to a {@link java.nio.ByteBuffer}.
     * <ul>
     *   <li>{@code null} returns {@code null}.</li>
     *   <li>A {@code byte[]} is wrapped directly in a buffer of the handled class (sharing the array when that
     *       class is satisfied by a heap buffer, with the position at {@code bytes.length}).</li>
     *   <li>A {@link ByteBuffer} has its written content (bytes {@code 0..position-1}) copied directly into a
     *       new heap or direct buffer of the handled class, positioned at {@code buf.position()}, without
     *       modifying the source buffer's position, limit, or mark.</li>
     *   <li>Every other object is converted through its own type's string form and then {@link #valueOf(String)},
     *       exactly as the inherited default does.</li>
     * </ul>
     * All routes therefore produce an instance of {@link #javaType()}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a buffer holding the byte array or copied {@code ByteBuffer} content, the result of
     *         {@link #valueOf(String)} for any other object, or {@code null} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if the string form of {@code obj} is not valid Base64
     * @throws UnsupportedOperationException if content is supplied for a buffer class that neither a heap
     *         nor a direct buffer is an instance of
     * @see #valueOf(byte[])
     * @see #valueOf(String)
     */
    @MayReturnNull
    @Override
    public ByteBuffer valueOf(final Object obj) throws IllegalArgumentException, UnsupportedOperationException {
        // The inherited default would render a byte[] as its list text ("[1, 2, 3]") and then try to
        // Base64-decode that text.
        if (obj instanceof byte[] bytes) {
            return wrap(bytes);
        } else if (obj instanceof ByteBuffer buf) {
            final int len = buf.position();

            if (typeClass.isAssignableFrom(HEAP_BUFFER_CLASS)) {
                return ByteBufferType.valueOf(byteArrayOf(buf));
            } else if (typeClass.isAssignableFrom(DirectBufferClass.TYPE)) {
                final ByteBuffer directBuffer = ByteBuffer.allocateDirect(len);
                return directBuffer.put(0, buf, 0, len).position(len);
            }

            throw new UnsupportedOperationException("Content construction is not supported for byte buffer class: " + typeClass.getName());
        }

        return super.valueOf(obj);
    }

    /**
     * Extracts the written content of a {@link java.nio.ByteBuffer} as a byte array.
     * Copies bytes from index {@code 0} up to (but not including) the buffer's current
     * {@link java.nio.ByteBuffer#position() position}. The buffer's position, limit, and mark are not modified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteBuffer buf = ByteBuffer.allocate(10);
     * buf.put((byte) 10).put((byte) 20);               // position is now 2
     * byte[] bytes = ByteBufferType.byteArrayOf(buf);  // returns [10, 20]; buf.position() still 2
     * }</pre>
     *
     * @param x the {@code ByteBuffer} to extract bytes from; must not be {@code null}
     * @return a byte array containing the buffer's written bytes (indices {@code 0..position-1})
     * @throws IllegalArgumentException if {@code x} is {@code null}
     */
    public static byte[] byteArrayOf(final ByteBuffer x) throws IllegalArgumentException {
        N.checkArgNotNull(x, cs.x);
        final int len = x.position();

        if (len == 0) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final byte[] bytes = new byte[len];

        // Absolute bulk reads preserve position, limit and mark without allocating a duplicate buffer.
        x.get(0, bytes);

        return bytes;
    }

    /**
     * Wraps a byte array in a {@link java.nio.ByteBuffer} with position set to the end
     * of the data (i.e. {@code bytes.length}).
     * The resulting buffer has capacity equal to {@code bytes.length} and limit equal to
     * {@code bytes.length}, with position at {@code bytes.length} - ready for reading
     * via {@link #byteArrayOf(ByteBuffer)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteBuffer buf = ByteBufferType.valueOf(new byte[] { 1, 2, 3 });
     * buf.position();  // returns 3
     * buf.limit();     // returns 3
     * buf.capacity();  // returns 3
     * }</pre>
     *
     * <p>This is a {@code static} utility and therefore always produces a plain heap buffer. A handler bound
     * to a {@code ByteBuffer} subclass builds an instance of that subclass instead; use its
     * {@link #valueOf(Object)} for that.</p>
     *
     * @param bytes the byte array to wrap; must not be {@code null}
     * @return a {@code ByteBuffer} wrapping {@code bytes} with position at {@code bytes.length}
     * @throws IllegalArgumentException if {@code bytes} is {@code null}
     */
    public static ByteBuffer valueOf(final byte[] bytes) throws IllegalArgumentException {
        N.checkArgNotNull(bytes, cs.bytes);
        return ByteBuffer.wrap(bytes, bytes.length, 0);
    }
}
