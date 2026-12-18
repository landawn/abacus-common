/*
 * Copyright (C) 2022 HaiYang Li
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
 * Decompresses Brotli streams. This stream is not thread-safe.
 *
 * <p>If the source returns zero bytes for a nonempty request, the decoder retries once.
 * A second zero results in an {@link IOException}. If the source calls back into this decoder,
 * a nonempty read, positive skip or close throws {@link IllegalStateException}. A zero-length
 * read or skip still returns zero.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * try (InputStream compressed = new FileInputStream("data.br");
 *      BrotliInputStream decompressed = new BrotliInputStream(compressed)) {
 *     byte[] buffer = new byte[1024];
 *     int bytesRead;
 *     while ((bytesRead = decompressed.read(buffer)) != -1) {
 *         // Process decompressed data
 *     }
 * }
 * }</pre>
 *
 * @see java.io.InputStream
 */
public final class BrotliInputStream extends InputStream {

    private final DecoderInput encoded;

    // The decoder retains its input, decoding state and the last destination array. Drop it on close
    // even if the user keeps this stream around to drain bytes already decoded into buf.
    private volatile org.brotli.dec.BrotliInputStream in;

    // Byte-at-a-time reads are buffered HERE rather than by the decoder, because only one of the two entry
    // points may buffer: the decoder's own read() fills a private buffer, and its read(byte[], int, int)
    // copies the leftover of that buffer into the caller's array and then still returns -1 whenever the
    // same call has to decode more and the stream is already finished - silently losing the bytes it just
    // copied. Owning the buffer here keeps read() cheap while guaranteeing that a partially drained buffer
    // is never reported as end-of-stream.
    // It is allocated by the first read(): the array read and skip paths never allocate it, so a consumer that only
    // reads arrays (an InputStreamReader, readAllBytes) does not pay for a buffer it never uses.
    // Publish the buffer and its filled length to close(). Only the reader moves the offset.
    private volatile byte[] buf;

    private final int readBufferSize;

    private int bufOff;

    private volatile int bufLen;

    // Deferred IOException caught after already-buffered bytes were copied or skipped, so those bytes are reported
    // before the failure is surfaced on the subsequent read/skip once buf is drained.
    private volatile IOException pendingIOException;

    private void advanceBuffer(final int count) {
        bufOff += count;

        // Publish exhaustion once per buffer, not once per byte. Either close() sees zero
        // or this reader sees a detached decoder and releases the last drained buffer.
        if (bufOff == bufLen) {
            bufLen = 0;
            if (in == null) {
                buf = null;
            }
        }
    }

    // Publish before checking the decoder. If close races with a failing read, either
    // close clears the failure or this recheck observes that close detached the decoder.
    private void deferFailure(final IOException failure) {
        pendingIOException = failure;
        if (in == null) {
            pendingIOException = null;
        }
    }

    // Capture a single local snapshot of `in` so a concurrent close() cannot null out the field
    // between the open check and the decoder call.
    private org.brotli.dec.BrotliInputStream decoder() throws IOException {
        final org.brotli.dec.BrotliInputStream decoder = in;
        if (decoder == null) {
            throw new IllegalStateException("Stream is closed");
        }

        encoded.checkNotReading();
        final IOException e = pendingIOException;
        if (e != null) {
            pendingIOException = null;
            throw e;
        }

        return decoder;
    }

    /**
     * Creates a new BrotliInputStream that decompresses data from the specified source stream.
     * Uses the default internal buffer size for reading.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (InputStream source = new FileInputStream("compressed.br");
     *      BrotliInputStream brotli = new BrotliInputStream(source)) {
     *     // Read decompressed data.
     * }
     * }</pre>
     *
     * @param source the input stream containing Brotli-compressed data
     * @throws IllegalArgumentException if {@code source} is {@code null}.
     * @throws IOException if an I/O error occurs while initializing the Brotli decoder
     */
    public BrotliInputStream(final InputStream source) throws IllegalArgumentException, IOException {
        this(source, org.brotli.dec.BrotliInputStream.DEFAULT_INTERNAL_BUFFER_SIZE);
    }

    /**
     * Creates a new BrotliInputStream with a specified internal buffer size.
     * A larger buffer size may improve performance when reading large amounts of data.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use 64KB buffer for better performance
     * try (InputStream source = new FileInputStream("large-file.br");
     *      BrotliInputStream brotli = new BrotliInputStream(source, 65536)) {
     *     // Read decompressed data.
     * }
     * }</pre>
     *
     * @param source the input stream containing Brotli-compressed data
     * @param byteReadBufferSize the size of the internal buffer for reading, in bytes
     * @throws IllegalArgumentException if {@code source} is {@code null}, or if {@code byteReadBufferSize} is not
     *         positive.
     * @throws IOException if an I/O error occurs while initializing the Brotli decoder
     */
    public BrotliInputStream(final InputStream source, final int byteReadBufferSize) throws IllegalArgumentException, IOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgPositive(byteReadBufferSize, cs.byteReadBufferSize);

        // The decoder's own buffer is only ever read by its own read(), which this class never calls, so it
        // is kept at the minimum and the buffering happens in buf instead (see the field comment above).
        encoded = new DecoderInput(source);
        in = new org.brotli.dec.BrotliInputStream(encoded, 1);
        readBufferSize = byteReadBufferSize;
    }

    /**
     * Reads the next byte of decompressed data from the input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int b = brotliStream.read();
     * if (b != -1) {
     *     byte data = (byte) b;
     *     // Process the byte
     * }
     * }</pre>
     *
     * @return the next byte of decompressed data (in the range {@code 0} to {@code 255}),
     *         or {@code -1} if the end of the stream is reached
     * @throws IllegalStateException if more data must be decoded after close, or the source recursively reads this stream
     * @throws IOException if compressed input cannot be read or contains invalid Brotli data
     */
    @Override
    public int read() throws IllegalStateException, IOException {
        byte[] buffer = buf;
        if (bufOff >= bufLen || buffer == null) {
            final org.brotli.dec.BrotliInputStream decoder = decoder();

            if (buffer == null) {
                if (in == null) {
                    throw new IllegalStateException("Stream is closed");
                }
                buffer = new byte[readBufferSize];
                buf = buffer;
                // Dekker recheck with close(): a concurrent close must not leave a newly allocated
                // buffer attached to a closed stream.
                if (in == null) {
                    buf = null;
                    throw new IllegalStateException("Stream is closed");
                }
            }

            bufOff = 0;
            final int n;
            try {
                n = decoder.read(buffer, 0, buffer.length);
            } catch (final Throwable t) {
                if (in == null) {
                    buf = null;
                    if (t instanceof IllegalStateException || t instanceof NullPointerException) {
                        // Concurrent close() can null out org.brotli.dec's internal state.input mid-read.
                        throw new IllegalStateException("Stream is closed");
                    }
                }
                throw t;
            }

            if (n <= 0) {
                if (in == null) {
                    buf = null;
                }
                return -1;
            }

            // Publish bufLen before checking `in` (Dekker with close()): either we observe in == null
            // and discard the buffer, or close() observes a nonzero length and keeps buf intact for draining.
            bufLen = n;
            if (in == null) {
                bufLen = 0;
                buf = null;
                throw new IllegalStateException("Stream is closed");
            }

            final int result = buffer[0] & 0xFF;
            advanceBuffer(1);
            return result;
        }

        final int result = buffer[bufOff] & 0xFF;
        advanceBuffer(1);
        return result;
    }

    /**
     * Reads decompressed data into an array of bytes.
     * This method will block until some input is available, an I/O error occurs,
     * or the end of the stream is reached.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = new byte[1024];
     * int bytesRead = brotliStream.read(buffer);
     * }</pre>
     *
     * @param b the buffer into which the data is read
     * @return the number of bytes read, zero for an empty buffer, or {@code -1} at the end of the stream
     * @throws NullPointerException if {@code b} is {@code null}
     * @throws IllegalStateException for a nonempty read from a source callback or from a closed stream with no buffered bytes.
     *         Buffered bytes can still be read after close.
     * @throws IOException if compressed input cannot be read or contains invalid Brotli data
     */
    @Override
    public int read(final byte[] b) throws NullPointerException, IllegalStateException, IOException {
        return read(b, 0, b.length);
    }

    /**
     * Reads up to {@code length} bytes of decompressed data into an array of bytes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = new byte[1024];
     * int bytesRead = brotliStream.read(buffer, 0, 512);   // Read up to 512 bytes
     * }</pre>
     *
     * @param b the buffer into which the data is read
     * @param off the start offset in array b at which the data is written
     * @param length the maximum number of bytes to read
     * @return the number of bytes read, zero for a zero-length request, or {@code -1} at the end of the stream
     * @throws NullPointerException if {@code b} is {@code null}
     * @throws IndexOutOfBoundsException if off is negative, length is negative, or length is greater than b.length - off
     * @throws IllegalStateException for a nonempty read from a source callback or from a closed stream with no buffered bytes.
     *         Buffered bytes can still be read after close.
     * @throws IOException if compressed input cannot be read or contains invalid Brotli data
     */
    @Override
    public int read(final byte[] b, final int off, final int length)
            throws NullPointerException, IndexOutOfBoundsException, IllegalStateException, IOException {
        // Checked before the range: InputStream.read(byte[], int, int) (and this method's own Javadoc)
        // require NullPointerException to win over IndexOutOfBoundsException, but the range check below
        // dereferences b.length last, so a null buffer combined with a negative off/length reported the
        // wrong exception type.
        if (b == null) {
            throw new NullPointerException("b");
        }

        // Enforce InputStream.read(byte[], int, int) contract: bad offset/length must throw
        // IndexOutOfBoundsException. The underlying org.brotli.dec.BrotliInputStream throws
        // IllegalArgumentException, so we validate first to surface the correct exception type.
        if (off < 0 || length < 0 || length > b.length - off) {
            throw new IndexOutOfBoundsException("off=" + off + ", len=" + length + ", b.length=" + b.length);
        }

        if (length == 0) {
            return 0;
        }

        int copied = 0;
        final byte[] buffer = buf;

        if (buffer != null && bufOff < bufLen) {
            copied = Math.min(bufLen - bufOff, length);
            System.arraycopy(buffer, bufOff, b, off, copied);
            advanceBuffer(copied);

            if (copied == length) {
                return copied;
            }
        }

        final int n;

        if (copied > 0) {
            final org.brotli.dec.BrotliInputStream decoder = in;
            if (decoder == null) {
                return copied;
            }

            try {
                n = decoder.read(b, off + copied, length - copied);
            } catch (final IOException e) {
                // org.brotli.dec.BrotliInputStream wraps source/decoder failures in IOException. Defer it so the
                // already-copied bytes are returned first, then rethrow it on the next read/skip call.
                deferFailure(e);
                return copied;
            } catch (final IllegalStateException | NullPointerException e) {
                // A concurrent close() can close the underlying decoder (or null its internal state.input)
                // after our snapshot of `in`; report the bytes already copied into `b` rather than discarding them.
                if (in == null) {
                    return copied;
                }
                throw e;
            }
        } else {
            final org.brotli.dec.BrotliInputStream decoder = decoder();

            try {
                n = decoder.read(b, off, length);
            } catch (final IllegalStateException | NullPointerException e) {
                if (in == null) {
                    throw new IllegalStateException("Stream is closed");
                }
                throw e;
            }
        }

        // -1 only when no byte at all was transferred; bytes already copied out of buf must be reported.
        return n <= 0 ? (copied > 0 ? copied : -1) : copied + n;
    }

    /**
     * Skips up to {@code n} decompressed bytes. If decoding fails after a partial skip,
     * this call counts all successfully completed reads and the next nonempty read or
     * skip that needs the decoder throws the deferred {@link IOException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long skipped = brotliStream.skip(1024);   // Try to skip 1KB
     * System.out.println("Actually skipped: " + skipped + " bytes");
     * }</pre>
     *
     * @param n the number of bytes to be skipped
     * @return the actual number of bytes skipped
     * @throws IllegalArgumentException if n is negative.
     * @throws IllegalStateException for a positive skip from a source callback or from a closed stream with no buffered bytes.
     *         Buffered bytes can still be skipped after close.
     * @throws IOException if a pending failure is reported or decoding fails before any bytes are skipped
     */
    @Override
    public long skip(final long n) throws IllegalArgumentException, IllegalStateException, IOException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return 0;
        }

        // Bytes still sitting in buf have already been consumed from the source, so they must be counted as
        // skipped here; delegating the whole request would discard them without reporting them.
        final long fromBuffer = buf != null ? Math.min(Math.max(bufLen - bufOff, 0), n) : 0;
        if (fromBuffer > 0) {
            advanceBuffer((int) fromBuffer);
            if (fromBuffer == n) {
                return fromBuffer;
            }
        }

        // Capture a single local snapshot of `in` so a concurrent close() cannot cause a NullPointerException
        // or drop already-skipped buffered bytes between checking `in` and calling the decoder.
        final org.brotli.dec.BrotliInputStream decoder;
        if (fromBuffer > 0) {
            decoder = in;
            if (decoder == null) {
                return fromBuffer;
            }
        } else {
            decoder = decoder();
        }

        long skipped = fromBuffer;
        try {
            while (skipped < n) {
                if (skipped > 0 && in == null) {
                    break;
                }
                final int count = encoded.discard(decoder, n - skipped);
                if (count <= 0) {
                    break;
                }
                skipped += count;
            }
        } catch (final IOException e) {
            if (skipped == 0) {
                throw e;
            }
            // A later failure must not hide the progress of earlier decoder reads.
            deferFailure(e);
        } catch (final IllegalStateException | NullPointerException e) {
            if (in != null) {
                throw e;
            }
            if (skipped == 0) {
                throw new IllegalStateException("Stream is closed");
            }
            // Concurrent close() closed the underlying decoder after our snapshot; preserve skipped progress.
        }

        return skipped;
    }

    /**
     * Returns the number of decoded bytes buffered by this stream, without consulting the
     * compressed source. A zero estimate does not indicate end of stream.
     *
     * @return the number of buffered bytes, or zero after close
     * @throws IOException retained for {@link InputStream} compatibility. This implementation performs no I/O.
     */
    @Override
    public int available() throws IOException {
        return in == null ? 0 : Math.max(0, bufLen - bufOff);
    }

    /**
     * Closes the decoder and its source. Subsequent calls to {@code close()} have no effect.
     * Bytes already buffered remain readable. Array reads and {@link #skip(long)} can return a
     * short count when they reach the end of that buffer. Once it is empty, a request for more
     * bytes throws {@link IllegalStateException} without allocating a new buffer.
     * Zero-length reads and skips still return zero. Mark and reset remain unsupported.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BrotliInputStream brotliStream = new BrotliInputStream(inputStream);
     * try {
     *     // Use the stream
     * } finally {
     *     brotliStream.close();
     * }
     * }</pre>
     *
     * @throws IllegalStateException if the compressed source attempts to close this decoder while supplying input
     * @throws IOException if closing the decoder or its underlying input stream fails
     */
    @Override
    public synchronized void close() throws IOException {
        final org.brotli.dec.BrotliInputStream decoder = in;
        if (decoder == null) {
            return;
        }

        encoded.checkNotReading();
        in = null;
        pendingIOException = null;
        if (bufLen == 0) {
            buf = null;
        }
        decoder.close();
    }
}
