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
 * An output stream that compresses data using the custom block-stream format implemented by
 * {@code net.jpountz.lz4.LZ4BlockOutputStream}.
 * This class wraps the net.jpountz.lz4.LZ4BlockOutputStream to provide
 * LZ4 compression capabilities with a consistent API.
 *
 * <p>LZ4 is a fast compression algorithm that provides a good balance between
 * compression ratio and speed. Data written to this stream is automatically
 * compressed and can be decompressed using {@link LZ4BlockInputStream}. This container is not the
 * standardized LZ4 Frame format, so generic {@code .lz4} tools are not necessarily interoperable
 * with it.</p>
 *
 * <p>The stream buffers data internally and compresses it in fixed-size blocks.
 * Calling {@link #close()} (for example, via try-with-resources) automatically
 * flushes and finishes the compressed stream; call {@link #finish()} explicitly
 * only when you want to finish the LZ4 stream without closing the underlying
 * output stream.</p>
 *
 * <p>This class is not thread-safe. The underlying stream must not call back into
 * a write, flush or finish in progress. Such calls, including attempts to close
 * the stream during those operations, throw {@link IllegalStateException}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * try (FileOutputStream fileOut = new FileOutputStream("data.lz4");
 *      LZ4BlockOutputStream lz4Out = new LZ4BlockOutputStream(fileOut)) {
 *     lz4Out.write(new byte[] { 1, 2, 3 });
 * }
 * }</pre>
 *
 * @see LZ4BlockInputStream
 */
public final class LZ4BlockOutputStream extends OutputStream {

    // A successful finish releases the encoder buffers. The sink stays available for flush and close.
    private net.jpountz.lz4.LZ4BlockOutputStream out;
    private OutputStream underlying;
    private boolean active;

    /**
     * Creates a new LZ4BlockOutputStream that will compress data and write it to
     * the specified output stream using the default block size.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileOutputStream fileOut = new FileOutputStream("compressed.lz4");
     *      LZ4BlockOutputStream lz4Out = new LZ4BlockOutputStream(fileOut)) {
     *     lz4Out.write(new byte[] { 1, 2, 3 });
     * }
     * }</pre>
     *
     * @param os the output stream to write compressed data to; must not be {@code null}
     * @throws IllegalArgumentException if {@code os} is {@code null}.
     */
    public LZ4BlockOutputStream(final OutputStream os) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);
        underlying = os;
        out = new net.jpountz.lz4.LZ4BlockOutputStream(new IOUtil.NonClosingOutputStream(os));
    }

    /**
     * Creates a new LZ4BlockOutputStream with a custom block size.
     *
     * <p>The block size is the maximum number of bytes buffered and compressed at
     * once. Larger blocks may achieve better compression ratios but use more
     * memory. It must be in the range 64 bytes to 32 MB (inclusive); values
     * outside this range cause an {@link IllegalArgumentException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (FileOutputStream fileOut = new FileOutputStream("compressed.lz4");
     *      // Use 1 MB blocks for a better compression ratio.
     *      LZ4BlockOutputStream lz4Out = new LZ4BlockOutputStream(fileOut, 1024 * 1024)) {
     *     lz4Out.write(new byte[] { 1, 2, 3 });
     * }
     * }</pre>
     *
     * @param os the output stream to write compressed data to; must not be {@code null}
     * @param blockSize the maximum number of bytes to compress at once, must be
     *        between 64 and 32 MB (inclusive)
     * @throws IllegalArgumentException if {@code os} is {@code null}, or if {@code blockSize} is less than 64 or
     *         greater than 32 MB.
     */
    public LZ4BlockOutputStream(final OutputStream os, final int blockSize) throws IllegalArgumentException {
        N.checkArgNotNull(os, cs.os);
        underlying = os;
        out = new net.jpountz.lz4.LZ4BlockOutputStream(new IOUtil.NonClosingOutputStream(os), blockSize);
    }

    /**
     * Writes the specified byte to this output stream.
     * The byte is buffered internally and will be compressed once a full block
     * has accumulated or when the stream is finished or closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * lz4Out.write(65);   // Write the byte 'A'
     * }</pre>
     *
     * @param b the byte to write (the 8 low-order bits are written)
     * @throws IllegalStateException if finished, closed or called from a write, flush or finish in progress
     * @throws IOException if writing a compressed block to the underlying output stream fails
     */
    @Override
    public void write(final int b) throws IllegalStateException, IOException {
        final var encoder = encoder();
        begin();
        try {
            encoder.write(b);
        } finally {
            active = false;
        }
    }

    /**
     * Writes all bytes from the specified byte array to this output stream.
     * The bytes are buffered internally and will be compressed as needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = "Hello, World!".getBytes();
     * lz4Out.write(data);
     * }</pre>
     *
     * @param b the byte array to write
     * @throws IllegalStateException if finished, closed or called from a write, flush or finish in progress
     * @throws NullPointerException if {@code b} is {@code null}
     * @throws IOException if writing a compressed block to the underlying output stream fails
     */
    @Override
    public void write(final byte[] b) throws IllegalStateException, NullPointerException, IOException {
        writeRange(encoder(), b, 0, b.length);
    }

    /**
     * Writes {@code length} bytes from the specified byte array starting at offset {@code off}
     * to this output stream. The bytes are buffered internally and will be
     * compressed as needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] buffer = new byte[1024];
     * int bytesRead = inputStream.read(buffer);
     * if (bytesRead > 0) {
     *     lz4Out.write(buffer, 0, bytesRead);
     * }
     * }</pre>
     *
     * @param b the byte array containing the data to write
     * @param off the start offset in the data
     * @param length the number of bytes to write
     *
     * @throws NullPointerException if {@code b} is {@code null}
     * @throws IndexOutOfBoundsException if {@code off} is negative, {@code length} is negative,
     *         or {@code length} is greater than {@code b.length - off}
     * @throws IllegalStateException if finished, closed or called from a write, flush or finish in progress
     * @throws IOException if writing a compressed block to the underlying output stream fails
     */
    @Override
    public void write(final byte[] b, final int off, final int length)
            throws NullPointerException, IndexOutOfBoundsException, IllegalStateException, IOException {
        if (b == null) {
            throw new NullPointerException("b");
        }

        // Enforce OutputStream.write(byte[], int, int) contract: net.jpountz.lz4.LZ4BlockOutputStream reports a
        // negative length as IllegalArgumentException and skips the range check entirely when len == 0, so we
        // validate here. Subtraction, not off + len, so a length near Integer.MAX_VALUE cannot overflow into a
        // passing check.
        if (off < 0 || length < 0 || length > b.length - off) {
            throw new IndexOutOfBoundsException("off: " + off + ", len: " + length + ", length: " + b.length);
        }

        writeRange(encoder(), b, off, length);
    }

    private void writeRange(final OutputStream encoder, final byte[] b, final int off, final int length) throws IOException {
        begin();
        try {
            // The encoder adds length to its buffered byte count as an int. Reserve room for
            // the largest possible block (32 MiB) so even a nearly full byte[] can be written.
            if (length > Integer.MAX_VALUE - (1 << 25)) {
                final int half = length >>> 1;
                encoder.write(b, off, half);
                encoder.write(b, off + half, length - half);
            } else {
                encoder.write(b, off, length);
            }
        } finally {
            active = false;
        }
    }

    private void begin() {
        // The encoder resets its cursor only after the sink returns. Reentering it here
        // could write the same block twice or silently lose the recursive write.
        if (active) {
            throw new IllegalStateException("Recursive LZ4 output operation");
        }
        active = true;
    }

    private net.jpountz.lz4.LZ4BlockOutputStream encoder() {
        if (out == null) {
            throw new IllegalStateException("This stream is already closed");
        }

        return out;
    }

    /**
     * Flushes the underlying output stream.
     *
     * <p>This implementation does not compress or write out a partially filled
     * block. Data that has been written but does not yet fill a complete block
     * remains buffered and is not compressed or made available to a reader until
     * {@link #finish()} or {@link #close()} is called. Calling this method only
     * forwards the flush to the underlying output stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * lz4Out.write(data);
     * lz4Out.flush();   // Flush underlying stream (data still buffered until finish())
     * }</pre>
     *
     * @throws IllegalStateException if called from a write, flush or finish in progress
     * @throws IOException if flushing the underlying output stream fails
     */
    @Override
    public void flush() throws IOException {
        if (underlying != null) {
            begin();
            try {
                underlying.flush();
            } finally {
                active = false;
            }
        }
    }

    /**
     * Finishes writing compressed data to the output stream without closing the underlying stream.
     * Any buffered data is compressed and written, and the LZ4 end marker is emitted.
     *
     * <p>Use this method when the underlying stream must stay open after compression is complete.
     * It is not required before {@link #close()}, which finishes the stream automatically if it
     * has not already been finished.</p>
     *
     * <p>After a successful finish, this stream releases its compression buffers. Further writes
     * fail, but the underlying stream remains open until {@link #close()} is called.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * lz4Out.write(data);
     * lz4Out.finish();   // Ensure all data is compressed
     * // The underlying stream is still open for other uses
     * }</pre>
     *
     * @throws IllegalStateException if finished, closed or called from a write, flush or finish in progress
     * @throws IOException if writing the final compressed block or end marker, or flushing the underlying stream fails
     */
    public void finish() throws IllegalStateException, IOException {
        final var encoder = encoder();
        begin();
        try {
            encoder.finish();
            out = null;
        } finally {
            active = false;
        }
    }

    /**
     * Closes this output stream and releases any system resources associated with it.
     * This method automatically calls {@link #finish()} if it hasn't been called already,
     * then closes the underlying output stream.
     *
     * <p>Once the stream has been closed, further {@link #write(int) write}
     * invocations throw an {@link IllegalStateException}. Calling
     * {@link #flush()} after the stream is closed has no effect.</p>
     *
     * <p>Closing a stream that was already closed <i>successfully</i> has no effect. If closing fails before
     * the end marker is written, the delegate remains unfinished: {@link #write(int) write} is still
     * accepted and a subsequent close retries finishing. If flushing or closing the underlying stream
     * fails after the end marker is written, the delegate is already finished and further writes are
     * rejected. Each close attempt calls the underlying stream's {@code close()} once, even if finishing
     * fails. In that case a distinct cleanup failure is suppressed on the original failure. If only closing
     * the underlying stream fails, the compression buffers are released and a later close retries only
     * the underlying stream. Recovery depends on that stream's state.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LZ4BlockOutputStream lz4Out = new LZ4BlockOutputStream(new FileOutputStream("data.lz4"));
     * try {
     *     lz4Out.write(data);
     * } finally {
     *     lz4Out.close();   // Finishes and releases resources
     * }
     * }</pre>
     *
     * @throws IllegalStateException if called from a write, flush or finish in progress
     * @throws IOException if finishing compressed output or closing the underlying output stream fails
     */
    @Override
    public void close() throws IOException {
        final OutputStream sink = underlying;
        if (sink == null) {
            return;
        }

        begin();
        // Detach before the sink can call us back. The encoder closes a non-closing
        // wrapper, so a sink.close() failure cannot be mistaken for a finish failure.
        var encoder = out;
        out = null;
        underlying = null;
        try {
            if (encoder != null) {
                encoder.close();
                encoder = null;
            }
            sink.close();
        } catch (final Throwable failure) {
            if (encoder != null) {
                IOUtil.closeSuppressing(sink, failure);
            }
            underlying = sink;
            out = encoder;
            throw failure;
        } finally {
            active = false;
        }
    }
}
