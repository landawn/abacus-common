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

package com.landawn.abacus.util;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.util.Arrays;

/**
 * A high-performance, in-memory {@link OutputStream} that buffers written bytes and provides
 * direct access to the internal byte array buffer for efficiency.
 *
 * <p>This class is similar to {@link java.io.ByteArrayOutputStream} but provides
 * additional methods for performance optimization, such as direct access to the
 * internal array via {@link #array()} and capacity management.</p>
 *
 * <p>Unlike the standard implementation, this class is not thread-safe. If multiple
 * threads access an instance concurrently, external synchronization is required.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ByteArrayOutputStream baos = new ByteArrayOutputStream();
 * baos.write("Hello".getBytes(StandardCharsets.UTF_8));
 * baos.write((byte) ' ');
 * baos.write("World".getBytes(StandardCharsets.UTF_8));
 * String result = baos.toString();   // returns "Hello World"
 * }</pre>
 *
 * @see java.io.ByteArrayOutputStream
 */
public final class ByteArrayOutputStream extends OutputStream {

    /** The internal buffer where data is stored. */
    byte[] buf;

    /** The number of valid bytes currently stored in the buffer. */
    int count;

    /**
     * Creates a new ByteArrayOutputStream with a default initial capacity of 32 bytes.
     *
     * <p>The buffer will grow automatically as needed when data is written.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * }</pre>
     *
     */
    public ByteArrayOutputStream() {
        this(32);
    }

    /**
     * Creates a new ByteArrayOutputStream with the specified initial capacity.
     *
     * <p>The buffer will grow automatically as needed when data is written
     * beyond the initial capacity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream(1024);
     * // Creates a stream with 1KB initial buffer
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the buffer
     * @throws IllegalArgumentException if {@code initialCapacity} is negative.
     * @throws OutOfMemoryError if the requested buffer size exceeds the maximum array size or cannot be allocated
     */
    public ByteArrayOutputStream(final int initialCapacity) throws IllegalArgumentException, OutOfMemoryError {
        if (initialCapacity < 0) {
            throw new IllegalArgumentException("Negative initial size: " + initialCapacity);
        }

        buf = initialCapacity == 0 ? N.EMPTY_BYTE_ARRAY : new byte[initialCapacity];
    }

    /**
     * Writes the specified byte to this output stream.
     *
     * <p>The byte is written as the low-order byte of the argument b.
     * The 24 high-order bits of b are ignored.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write(65);    // Writes 'A'
     * baos.write(0x42);  // Writes 'B'
     * }</pre>
     *
     * @param b the byte to write (as an int)
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or an enlarged buffer cannot be allocated
     */
    @Override
    public void write(final int b) throws OutOfMemoryError {
        ensureCapacity(count + 1);
        buf[count] = (byte) b;
        count += 1;
    }

    /**
     * Writes a portion of the specified byte array to this output stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * byte[] data = "Hello World".getBytes(StandardCharsets.UTF_8);
     * baos.write(data, 6, 5);   // Writes "World"
     * }</pre>
     *
     * @param b the byte array containing data to write
     * @param off the start offset in the data
     * @param length the number of bytes to write
     * @throws IllegalArgumentException if {@code b} is {@code null}. Note that this deliberately departs from
     *         {@link java.io.OutputStream#write(byte[], int, int)}, which specifies
     *         {@code NullPointerException} for a null buffer: argument validation in this library is reported
     *         as {@code IllegalArgumentException}, the same way {@code N.checkArgNotNull} reports it everywhere
     *         else. The one-argument {@code write(byte[])} is inherited from {@link OutputStream} and not
     *         overridden, so {@code write((byte[]) null)} still throws {@code NullPointerException}.
     * @throws IndexOutOfBoundsException if {@code off} is negative, {@code length} is negative,
     *         or {@code off + length} is greater than the length of the array {@code b}
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or an enlarged buffer cannot be allocated
     */
    @Override
    public void write(final byte[] b, final int off, final int length) throws IllegalArgumentException, IndexOutOfBoundsException, OutOfMemoryError {
        // Checked before the range: the null argument must win over IndexOutOfBoundsException, but the range
        // check below short-circuits on (off < 0) before it ever dereferences b.length, so a null buffer
        // combined with a negative off would otherwise report the wrong exception type.
        N.checkArgNotNull(b, cs.b);

        if ((off < 0) || (off > b.length) || (length < 0) || (length > b.length - off)) {
            throw new IndexOutOfBoundsException();
        }

        if (length == 0) {
            return;
        }

        ensureCapacity(count + length);
        N.copy(b, off, buf, count, length);
        count += length;
    }

    /**
     * Writes a single byte to this output stream.
     *
     * <p>This method provides a more type-safe alternative to {@link #write(int)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write((byte) 0xFF);
     * }</pre>
     *
     * @param b the byte to write
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or an enlarged buffer cannot be allocated
     */
    public void write(final byte b) throws OutOfMemoryError {
        write((int) b);
    }

    /**
     * Writes the complete contents of this ByteArrayOutputStream to another output stream.
     *
     * <p>This method writes all bytes from the internal buffer up to the current
     * position to the specified output stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write("Hello".getBytes(StandardCharsets.UTF_8));
     *
     * try (FileOutputStream fos = new FileOutputStream("output.txt")) {
     *     baos.writeTo(fos);   // Writes "Hello" to the file
     * }
     * }</pre>
     *
     * @param out the output stream to write to
     * @throws NullPointerException if {@code out} is {@code null}
     * @throws IOException if writing the accumulated bytes to {@code out} fails
     */
    public void writeTo(final OutputStream out) throws NullPointerException, IOException {
        out.write(buf, 0, count);
    }

    /**
     * Returns the current capacity of the internal buffer.
     *
     * <p>The capacity is the size of the internal array and may be larger
     * than the current size of valid data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream(100);
     * System.out.println(baos.capacity());   // prints 100
     * baos.write(new byte[50]);
     * System.out.println(baos.capacity());   // prints 100 (capacity unchanged)
     * }</pre>
     *
     * @return the current capacity of the internal buffer in bytes
     */
    public int capacity() {
        return buf == null ? 0 : buf.length;
    }

    /**
     * Returns a reference to the internal byte array buffer.
     *
     * <p>This method provides direct access to the internal buffer for performance
     * reasons. The returned array should not be modified unless you understand
     * the implications. Only bytes from index 0 to {@link #size()} - 1 contain
     * valid data.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write("Hello".getBytes(StandardCharsets.UTF_8));
     * byte[] buffer = baos.array();
     * int validBytes = baos.size();   // Use only buffer[0] to buffer[validBytes-1]
     * }</pre>
     *
     * @return the internal byte array buffer
     */
    public byte[] array() {
        return buf;
    }

    /**
     * Returns the current size (number of valid bytes) in the buffer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * System.out.println(baos.size());   // prints 0
     * baos.write("Hello".getBytes(StandardCharsets.UTF_8));
     * System.out.println(baos.size());   // prints 5
     * }</pre>
     *
     * @return the number of valid bytes in the buffer
     */
    public int size() {
        return count;
    }

    /**
     * Resets this stream to the beginning.
     *
     * <p>After reset, the size becomes 0, but the internal buffer capacity
     * remains unchanged. This allows reuse of the buffer without reallocation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write("Hello".getBytes(StandardCharsets.UTF_8));
     * System.out.println(baos.size());   // prints 5
     * baos.reset();
     * System.out.println(baos.size());   // prints 0
     * }</pre>
     *
     */
    public void reset() {
        count = 0;
    }

    /**
     * Creates a new byte array containing a copy of the valid data.
     *
     * <p>This method creates a new array of the exact size needed and copies
     * the valid data into it. The internal buffer remains unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write("Hello".getBytes(StandardCharsets.UTF_8));
     * byte[] data = baos.toByteArray();   // returns new array with "Hello"
     * }</pre>
     *
     * @return a new byte array containing the valid data
     */
    public byte[] toByteArray() {
        return Arrays.copyOf(buf, count);
    }

    /**
     * Converts the buffer contents to a string using UTF-8 ({@code IOUtil.DEFAULT_CHARSET}).
     *
     * <p>Note: unlike {@link java.io.ByteArrayOutputStream#toString()}, which uses the platform's default
     * charset, this always decodes as UTF-8.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write("Hello World".getBytes(StandardCharsets.UTF_8));
     * String result = baos.toString();   // returns "Hello World"
     * }</pre>
     *
     * @return a String decoded from the buffer contents using UTF-8
     */
    @Override
    public String toString() {
        return new String(buf, 0, count, IOUtil.DEFAULT_CHARSET); // NOSONAR
    }

    /**
     * Converts the buffer contents to a string using the specified charset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write("Hello".getBytes("UTF-8"));
     * String result = baos.toString("UTF-8");   // returns "Hello"
     * }</pre>
     *
     * @param charsetName the name of the charset to use for decoding
     * @return a String decoded from the buffer contents
     * @throws NullPointerException if {@code charsetName} is {@code null}
     * @throws UnsupportedEncodingException if the named charset is not supported
     */
    public String toString(final String charsetName) throws NullPointerException, UnsupportedEncodingException {
        return new String(buf, 0, count, charsetName);
    }

    /**
     * Converts the buffer contents to a string using the specified charset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * baos.write("Hello".getBytes(StandardCharsets.UTF_8));
     * String result = baos.toString(StandardCharsets.UTF_8);   // returns "Hello"
     * }</pre>
     *
     * @param charset the charset to use for decoding
     * @return a String decoded from the buffer contents
     * @throws NullPointerException if {@code charset} is {@code null}
     */
    public String toString(final Charset charset) throws NullPointerException {
        return new String(buf, 0, count, charset);
    }

    /**
     * Closing a ByteArrayOutputStream has no effect.
     *
     * <p>The methods in this class can be called after the stream has been closed
     * without generating an IOException.</p>
     *
     * @throws IOException never thrown, but declared for OutputStream compatibility
     */
    @SuppressWarnings("RedundantThrows")
    @Override
    public void close() throws IOException {
        // Do nothing.
    }

    /**
     * @throws OutOfMemoryError if the required capacity exceeds the maximum supported array size or an enlarged buffer cannot be allocated
     */
    private void ensureCapacity(final int minCapacity) throws OutOfMemoryError {
        if (minCapacity < 0 || minCapacity > N.MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError();
        }

        if (N.isEmpty(buf)) {
            buf = new byte[Math.max(32, minCapacity)];
        } else if ((minCapacity - buf.length) > 0) {
            int newCapacity = (int) (buf.length * 1.75);

            if (newCapacity < 0 || newCapacity > N.MAX_ARRAY_SIZE) {
                newCapacity = N.MAX_ARRAY_SIZE;
            }

            if (newCapacity < minCapacity) {
                newCapacity = minCapacity;
            }

            buf = Arrays.copyOf(buf, newCapacity);
        }
    }
}
