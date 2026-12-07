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

/**
 * A compression output stream that uses the Snappy compression algorithm.
 * This class wraps the Xerial Snappy library's SnappyOutputStream to provide
 * fast compression of data written to an underlying output stream.
 *
 * <p>Snappy is a compression/decompression library that aims for very high speeds
 * and reasonable compression ratios. This wrapper emits Xerial's Snappy stream format,
 * which can be read by {@link SnappyInputStream}; it is not the raw or framed Snappy format.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * try (FileOutputStream fos = new FileOutputStream("data.snappy");
 *      SnappyOutputStream sos = new SnappyOutputStream(fos)) {
 *     sos.write("Hello, World!".getBytes(StandardCharsets.UTF_8));
 * }
 * }</pre>
 *
 * <p>Note: This class requires the Xerial Snappy library to be on the classpath.</p>
 *
 * @see SnappyInputStream
 * @see java.io.OutputStream
 */
public final class SnappyOutputStream extends OutputStream {

    private final org.xerial.snappy.SnappyOutputStream out;
    private final OutputStream underlying;
    private boolean closed;

    /**
     * Creates a new SnappyOutputStream that compresses data written to the specified output stream.
     * Uses the default buffer size for compression.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (OutputStream target = new FileOutputStream("data.snappy");
     *      SnappyOutputStream compressed = new SnappyOutputStream(target)) {
     *     compressed.write(new byte[] { 1, 2, 3 });
     * }
     * }</pre>
     *
     * @param os the underlying output stream to write compressed data to; must not be {@code null}
     * @throws IllegalArgumentException if {@code os} is {@code null}.
     */
    public SnappyOutputStream(final OutputStream os) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);
        underlying = os;
        out = new org.xerial.snappy.SnappyOutputStream(leaveOpen(os));
    }

    /**
     * Creates a new SnappyOutputStream with the specified buffer size.
     * A larger buffer size may improve compression performance for large data sets
     * at the cost of increased memory usage.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use a 64KB buffer for better performance with large files
     * try (OutputStream target = new FileOutputStream("large.snappy");
     *      SnappyOutputStream compressed = new SnappyOutputStream(target, 65536)) {
     *     compressed.write(new byte[] { 1, 2, 3 });
     * }
     * }</pre>
     *
     * @param os the underlying output stream to write compressed data to; must not be {@code null}
     * @param bufferSize the size of the compression buffer in bytes, from 1 KiB through 512 MiB inclusive
     * @throws IllegalArgumentException if {@code os} is {@code null}, or if {@code bufferSize} is outside the
     *         supported range.
     */
    public SnappyOutputStream(final OutputStream os, final int bufferSize) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);

        if (bufferSize < org.xerial.snappy.SnappyOutputStream.MIN_BLOCK_SIZE || bufferSize > org.xerial.snappy.SnappyOutputStream.MAX_BLOCK_SIZE) {
            throw new IllegalArgumentException("bufferSize must be between " + org.xerial.snappy.SnappyOutputStream.MIN_BLOCK_SIZE + " and "
                    + org.xerial.snappy.SnappyOutputStream.MAX_BLOCK_SIZE + " bytes: " + bufferSize);
        }

        underlying = os;
        out = new org.xerial.snappy.SnappyOutputStream(leaveOpen(os), bufferSize);
    }

    private static OutputStream leaveOpen(final OutputStream os) {
        // Xerial closes its target in a finally block, which can replace a failed final write with a close failure.
        // Let it finish and release its buffers, but own the target's close here so the first failure is preserved.
        return new java.io.FilterOutputStream(os) {
            @Override
            public void write(final byte[] b, final int off, final int len) throws IOException {
                out.write(b, off, len); // Keep bulk writes; FilterOutputStream's default writes one byte at a time.
            }

            @Override
            public void close() {
                // The enclosing SnappyOutputStream closes the target exactly once.
            }
        };
    }

    private void assertNotClosed() throws IOException {
        if (closed) {
            throw new IOException("Stream is closed");
        }
    }

    /**
     * Accepts a single uncompressed byte for compression and output.
     * Only the low-order byte of the integer value is used.
     *
     * <p>Note: Writing single bytes is generally less efficient than writing
     * arrays of bytes due to compression overhead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * snappyOut.write(65);   // Write the byte 'A'
     * }</pre>
     *
     * @param b the byte to write (as an integer, where only the low-order byte is used)
     * @throws IOException if this stream is closed, or if compressing the bytes or writing compressed data to the underlying stream fails
     */
    @Override
    public void write(final int b) throws IOException {
        assertNotClosed();
        out.write(b);
    }

    /**
     * Writes an array of bytes to the output stream after compression.
     * This is equivalent to calling {@code write(b, 0, b.length)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = "Hello, World!".getBytes(StandardCharsets.UTF_8);
     * snappyOut.write(data);
     * }</pre>
     *
     * @param b the byte array to write
     * @throws NullPointerException if {@code b} is {@code null}
     * @throws IOException if this stream is closed, or if compressing the bytes or writing compressed data to the underlying stream fails
     * @see #write(byte[], int, int)
     */
    @Override
    public void write(final byte[] b) throws NullPointerException, IOException {
        // Null check first (documented NullPointerException even on a closed stream), and skip empty arrays.
        // Previously this was assertNotClosed() followed by out.write(b): null was only detected by the delegate
        // after the closed check, and a zero-length array was still handed to the compressor.
        N.requireNonNull(b, cs.b);
        assertNotClosed();

        if (b.length > 0) {
            out.write(b, 0, b.length);
        }
    }

    /**
     * Writes a portion of a byte array to the output stream after compression.
     * Writes {@code length} bytes from the array {@code b}, starting at offset {@code off}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = new byte[1024];
     * int bytesRead = inputStream.read(buffer);
     * if (bytesRead >= 0) {
     *     snappyOut.write(buffer, 0, bytesRead);
     * }
     * }</pre>
     *
     * @param b the byte array containing data to write
     * @param off the start offset in the array
     * @param length the number of bytes to write
     * @throws NullPointerException if {@code b} is {@code null}
     * @throws IndexOutOfBoundsException if {@code off} is negative, {@code length} is negative,
     *         or {@code length} is greater than {@code b.length - off}
     * @throws IOException if this stream is closed, or if compressing the bytes or writing compressed data to the underlying stream fails
     */
    @Override
    public void write(final byte[] b, final int off, final int length) throws NullPointerException, IndexOutOfBoundsException, IOException {
        N.requireNonNull(b, cs.b);

        // Enforce OutputStream.write(byte[], int, int) contract: org.xerial.snappy.SnappyOutputStream
        // does not validate bounds and silently no-ops for negative len, so we validate here.
        if (off < 0 || length < 0 || length > b.length - off) {
            throw new IndexOutOfBoundsException("off=" + off + ", len=" + length + ", b.length=" + b.length);
        }

        assertNotClosed();

        if (length == 0) {
            return;
        }

        out.write(b, off, length);
    }

    /**
     * Flushes this output stream and forces any buffered output bytes to be written out.
     * This ensures that all data written so far is compressed and sent to the underlying stream.
     *
     * <p>Note: Calling flush() frequently may reduce compression efficiency as it forces
     * the compressor to output data that might otherwise be further compressed with
     * subsequent writes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * snappyOut.write("Hello".getBytes(StandardCharsets.UTF_8));
     * snappyOut.flush();   // Force compression and output
     * }</pre>
     *
     * @throws IOException if this stream is closed, or if compressing buffered bytes or flushing the underlying stream fails
     */
    @Override
    public void flush() throws IOException {
        assertNotClosed();
        out.flush();
    }

    /**
     * Closes this output stream and releases any system resources associated with it.
     * This method will flush any remaining buffered data and write the final compressed
     * blocks before closing the underlying output stream.
     *
     * <p>Once closed, this stream cannot be used for further write operations.
     * Calling write methods after close() results in an IOException.</p>
     *
     * <p>This method is idempotent: multiple calls to {@code close()} have no additional effect, even if the first
     * close fails. The underlying stream is closed once, and further writes and flushes are rejected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SnappyOutputStream snappyOut = new SnappyOutputStream(new FileOutputStream("data.snappy"));
     * try {
     *     snappyOut.write("Hello, World!".getBytes(StandardCharsets.UTF_8));
     * } finally {
     *     snappyOut.close();   // Flush and release resources
     * }
     * }</pre>
     *
     * <p>If writing the final compressed block fails, this method still attempts to close the
     * underlying stream. A cleanup failure is attached to the primary failure as a suppressed
     * exception.</p>
     *
     * @throws IOException if compressing or writing the final block, or flushing or closing the underlying stream fails
     */
    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }

        closed = true;

        try {
            out.close();
        } catch (final IOException e) {
            closeUnderlyingAfterFailure(e);
            throw e;
        } catch (final RuntimeException | Error e) {
            closeUnderlyingAfterFailure(e);
            throw e;
        }

        underlying.close();
    }

    private void closeUnderlyingAfterFailure(final Throwable primary) {
        try {
            underlying.close();
        } catch (final IOException | RuntimeException | Error cleanupFailure) {
            if (cleanupFailure != primary) {
                primary.addSuppressed(cleanupFailure);
            }
        }
    }
}
