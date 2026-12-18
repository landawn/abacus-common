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
 * Decompresses the Xerial Snappy stream format emitted by {@link SnappyOutputStream}.
 * This stream does not support mark/reset and is not thread-safe.
 *
 * <p>If the source returns zero bytes for a nonempty request, the decoder retries once.
 * A second zero results in an {@link IOException}. Calling back into a read, skip or close
 * operation on this decoder from its source throws {@link IllegalStateException}.</p>
 * <p>{@link #available()} can also read from the source, so it has the same restriction.</p>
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

    private final DecoderInput encoded;
    private volatile org.xerial.snappy.SnappyInputStream in;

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
        encoded = new DecoderInput(is);
        try {
            in = new org.xerial.snappy.SnappyInputStream(encoded);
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
        try {
            return decoder().read();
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
        // The range overload checks the stream state before validating the buffer.
        return read(b, 0, b == null ? 0 : b.length);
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
        final var source = decoder();

        if (b == null) {
            throw new NullPointerException("b");
        }

        // Validate before the zero-length shortcut and avoid overflowing off + length.
        if (off < 0 || length < 0 || length > b.length - off) {
            throw new IndexOutOfBoundsException("off=" + off + ", len=" + length + ", b.length=" + b.length);
        }

        if (length == 0) {
            return 0;
        }

        try {
            return source.read(b, off, length);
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
        final var source = decoder();
        N.checkArgNotNegative(n, cs.n);

        if (n == 0L) {
            return 0L;
        }

        try {
            if (n == 1) {
                return source.read() < 0 ? 0 : 1;
            }

            long skipped = 0;
            while (skipped < n) {
                final int count = encoded.discard(source, n - skipped);
                if (count <= 0) {
                    break;
                }
                skipped += count;
            }

            return skipped;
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
        try {
            return decoder().available();
        } catch (final org.xerial.snappy.SnappyError e) {
            throw toIOException(e);
        }
    }

    /**
     * Closes this input stream and releases any system resources associated with the stream.
     * Subsequent reads and calls to {@link #available()} throw {@link IOException}.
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
        final var source = in;
        if (source != null) {
            encoded.checkNotReading();
            // The Xerial decoder keeps its source even after closing. Detach before
            // invoking a close callback that may fail or call us again.
            in = null;
            source.close();
        }
    }

    private org.xerial.snappy.SnappyInputStream decoder() throws IOException {
        final var source = in;
        if (source == null) {
            throw new IOException("Stream is closed");
        }
        encoded.checkNotReading();
        return source;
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
