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
import java.io.InputStream;

/**
 * A wrapper class for Snappy-compressed input streams that provides transparent decompression.
 * This class extends {@link InputStream} and delegates all operations to the underlying
 * Xerial Snappy implementation while providing a consistent API.
 *
 * <p>Snappy is a fast compression/decompression algorithm developed by Google, optimized for
 * speed rather than compression ratio. This wrapper reads the Xerial Snappy stream format emitted
 * by {@link SnappyOutputStream}; it is not a decoder for every raw or framed Snappy representation.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * try (FileInputStream fis = new FileInputStream("data.snappy");
 *      SnappyInputStream sis = new SnappyInputStream(fis)) {
 *     byte[] buffer = new byte[1024];
 *     int bytesRead;
 *     while ((bytesRead = sis.read(buffer)) != -1) {
 *         // Process decompressed data
 *     }
 * }
 * }</pre>
 *
 * @see SnappyOutputStream
 * @see org.xerial.snappy.SnappyInputStream
 */
public final class SnappyInputStream extends InputStream {

    private final org.xerial.snappy.SnappyInputStream in;

    private volatile boolean closed;

    /**
     * Creates a new SnappyInputStream that decompresses data from the specified input stream.
     * The input stream should contain data that was compressed using Snappy compression.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream source = new FileInputStream("compressed.snappy");
     *      SnappyInputStream snappyStream = new SnappyInputStream(source)) {
     *     int firstByte = snappyStream.read();   // -1 if the decompressed stream is empty
     * }
     * }</pre>
     *
     * @param is the input stream containing Snappy-compressed data; must not be {@code null}
     * @throws IllegalArgumentException if {@code is} is {@code null}.
     * @throws IOException if the compressed header is invalid or reading {@code is} fails during initialization
     */
    public SnappyInputStream(final InputStream is) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(is, cs.is);
        try {
            in = new org.xerial.snappy.SnappyInputStream(is);
        } catch (final org.xerial.snappy.SnappyError e) {
            throw toIOException(e);
        }
    }

    /**
     * Reads the next byte of decompressed data from this input stream.
     * The value byte is returned as an {@code int} in the range 0 to 255.
     * If no byte is available because the end of the stream has been reached,
     * the value -1 is returned.
     *
     * <p>This method blocks until input data is available, the end of the stream
     * is detected, or an exception is thrown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int b = snappyStream.read();
     * if (b != -1) {
     *     byte data = (byte) b;
     *     // Process the byte
     * }
     * }</pre>
     *
     * @return the next byte of data, or -1 if the end of the stream is reached
     * @throws IOException if this stream is closed, the compressed data is invalid, or reading the underlying stream fails
     */
    @Override
    public int read() throws IOException {
        ensureOpen();
        try {
            return in.read();
        } catch (final org.xerial.snappy.SnappyError e) {
            throw toIOException(e);
        }
    }

    /**
     * Reads up to {@code b.length} bytes of decompressed data from this input stream
     * into an array of bytes. This method blocks until some input is available,
     * unless {@code b.length} is zero, in which case {@code 0} is returned immediately.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = new byte[1024];
     * int bytesRead = snappyStream.read(buffer);
     * }</pre>
     *
     * @param b the buffer into which the data is read
     * @return the total number of bytes read into the buffer, or -1 if there is no more data
     *         because the end of the stream has been reached
     * @throws IOException if this stream is closed, the compressed data is invalid, or reading the underlying stream fails
     * @throws NullPointerException if {@code b} is {@code null}
     * @see #read(byte[], int, int)
     */
    @Override
    public int read(final byte[] b) throws IOException, NullPointerException {
        ensureOpen();

        if (b == null) {
            throw new NullPointerException("b");
        }

        return read(b, 0, b.length);
    }

    /**
     * Reads up to {@code length} bytes of decompressed data from this input stream
     * into an array of bytes, starting at the specified offset. If {@code length} is zero,
     * no bytes are read and {@code 0} is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = new byte[1024];
     * int bytesRead = snappyStream.read(buffer, 10, 100);   // Read up to 100 bytes starting at index 10
     * }</pre>
     *
     * @param b the buffer into which the data is read
     * @param off the start offset in the destination array {@code b}
     * @param length the maximum number of bytes to read
     * @return the total number of bytes read into the buffer, or -1 if there is no more data
     *         because the end of the stream has been reached
     * @throws IOException if this stream is closed, the compressed data is invalid, or reading the underlying stream fails
     * @throws NullPointerException if {@code b} is {@code null}
     * @throws IndexOutOfBoundsException if {@code off} is negative, {@code length} is negative,
     *         or {@code length} is greater than {@code b.length - off}
     */
    @Override
    public int read(final byte[] b, final int off, final int length) throws IOException, NullPointerException, IndexOutOfBoundsException {
        ensureOpen();

        // Checked before the range: InputStream.read(byte[], int, int) (and this method's own Javadoc)
        // require NullPointerException to win over IndexOutOfBoundsException, but the range check below
        // dereferences b.length last, so a null buffer combined with a negative off/len reported the
        // wrong exception type.
        if (b == null) {
            throw new NullPointerException("b");
        }

        // Enforce InputStream.read(byte[], int, int) contract: org.xerial.snappy.SnappyInputStream
        // does not validate bounds and silently returns 0 for negative len, so we validate here.
        if (off < 0 || length < 0 || length > b.length - off) {
            throw new IndexOutOfBoundsException("off=" + off + ", len=" + length + ", b.length=" + b.length);
        }

        if (length == 0) {
            return 0;
        }

        try {
            return in.read(b, off, length);
        } catch (final org.xerial.snappy.SnappyError e) {
            throw toIOException(e);
        }
    }

    /**
     * Skips over and discards {@code n} bytes of decompressed data from this input stream.
     * The {@code skip} method may, for a variety of reasons, end up skipping over some
     * smaller number of bytes, possibly 0. The actual number of bytes skipped is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long skipped = snappyStream.skip(1024);   // Try to skip 1024 bytes
     * }</pre>
     *
     * @param n the number of bytes to be skipped
     * @return the actual number of bytes skipped
     * @throws IOException if this stream is closed, the compressed data is invalid, or reading the underlying stream fails
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public long skip(final long n) throws IOException, IllegalArgumentException {
        ensureOpen();
        N.checkArgNotNegative(n, cs.n);

        if (n == 0L) {
            return 0L;
        }

        try {
            return in.skip(n);
        } catch (final org.xerial.snappy.SnappyError e) {
            throw toIOException(e);
        }
    }

    /**
     * Returns the number of decompressed bytes remaining in the current chunk, loading
     * the next compressed chunk when the current chunk is exhausted.
     *
     * <p>The underlying Xerial implementation may read and decompress another chunk during this call,
     * so this method can block. It is not a nonblocking readiness check or the total remaining length.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int n = snappyStream.available();
     * if (n > 0) {
     *     byte[] buffer = new byte[n];
     *     snappyStream.read(buffer);
     * }
     * }</pre>
     *
     * @return the decompressed bytes available in the current or newly loaded chunk, or zero at end of stream
     * @throws IOException if this stream is closed, the next compressed chunk is invalid, or reading that chunk fails
     */
    @Override
    public int available() throws IOException {
        ensureOpen();
        try {
            return in.available();
        } catch (final org.xerial.snappy.SnappyError e) {
            throw toIOException(e);
        }
    }

    /**
     * Marks the current position in this input stream.
     *
     * <p>This call is delegated to the underlying Xerial Snappy input stream; its effect (and whether
     * a subsequent {@link #reset()} succeeds) depends on whether that stream supports mark/reset.
     * See {@link #markSupported()}.</p>
     *
     * <p>Unlike the read-side operations on this stream, neither this method nor {@link #markSupported()}
     * checks whether the stream is already closed - neither signature can report an {@link IOException}. So
     * after {@link #close()} this method neither throws nor has any effect, and {@link #markSupported()}
     * still answers instead of throwing, while {@link #reset()} does throw.</p>
     *
     * @param readLimit the maximum limit of bytes that can be read before the mark position becomes invalid
     * @see #reset()
     * @see #markSupported()
     */
    @Override
    public synchronized void mark(final int readLimit) {
        in.mark(readLimit);
    }

    /**
     * Repositions this stream to the position at the time the {@code mark} method
     * was last called on this input stream.
     *
     * <p>This call is delegated to the underlying Xerial Snappy input stream. If that stream does not
     * support mark/reset, or no valid mark is set, it throws an {@link IOException}.</p>
     *
     * @throws IOException if this stream is closed, the underlying stream does not support mark/reset, or the mark is invalid
     * @see #mark(int)
     * @see #markSupported()
     */
    @Override
    public synchronized void reset() throws IOException {
        ensureOpen();
        in.reset();
    }

    /**
     * Tests if this input stream supports the {@code mark} and {@code reset} methods.
     * The result is delegated to the underlying Xerial Snappy input stream.
     *
     * @return {@code true} if the underlying Snappy input stream supports mark/reset; {@code false} otherwise
     * @see #mark(int)
     * @see #reset()
     */
    @Override
    public boolean markSupported() {
        return in.markSupported();
    }

    /**
     * Closes this input stream and releases any system resources associated with the stream.
     * Read operations attempted after the stream has been closed typically fail with an exception.
     *
     * <p>Closing a previously closed stream has no effect, including when the first close reported
     * an exception after cleanup began.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SnappyInputStream snappyStream = new SnappyInputStream(compressedStream);
     * try {
     *     // Read decompressed data
     * } finally {
     *     snappyStream.close();
     * }
     * }</pre>
     *
     * @throws IOException if closing the underlying stream fails
     */
    @Override
    public synchronized void close() throws IOException {
        if (!closed) {
            closed = true;
            in.close();
        }
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream is closed");
        }
    }

    private static IOException toIOException(final org.xerial.snappy.SnappyError e) {
        // Xerial's hasNextChunk() throws SnappyError (extends Error) instead of SnappyIOException
        // for negative or oversized chunk headers in corrupt input; convert data-format errors to IOException.
        if (e.errorCode != null) {
            switch (e.errorCode) {
                case INVALID_CHUNK_SIZE, FAILED_TO_UNCOMPRESS, PARSING_ERROR, EMPTY_INPUT, INCOMPATIBLE_VERSION, TOO_LARGE_INPUT:
                    return new IOException(e.getMessage(), e);
                default:
                    break;
            }
        }
        throw e;
    }
}
