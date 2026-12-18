/*
 * Copyright (C) 2026 HaiYang Li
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

/** Adapts a caller's compressed input to the blocking reads required by the decoders. */
final class DecoderInput extends InputStream {

    private static final int MAX_SKIP_BUFFER = 2048;

    private volatile InputStream source;
    // Volatile so discard()'s publish-then-recheck against source forms a Dekker barrier with close().
    private volatile byte[] skipBuffer;
    private Thread reader;

    DecoderInput(final InputStream source) {
        this.source = source;
    }

    // Track the callback here, once per compressed read, instead of setting a flag on every
    // decompressed byte. A different thread must still be able to close a blocked input.
    void checkNotReading() {
        if (reader != null && reader == Thread.currentThread()) {
            throw new IllegalStateException("Recursive operation while reading compressed data");
        }
    }

    @Override
    public int read() throws IOException {
        final InputStream input = source();
        reader = Thread.currentThread();
        try {
            return checkRead(input.read());
        } finally {
            reader = null;
        }
    }

    @Override
    public int read(final byte[] b, final int off, final int len) throws IOException {
        final InputStream input = source();
        reader = Thread.currentThread();
        try {
            int count = input.read(b, off, len);
            if (count == 0 && len > 0) {
                // Some sources return a transient zero. A second zero must not reach a
                // decoder's read-fully loop, which may otherwise spin or lose its place.
                count = source().read(b, off, len);
                if (count == 0) {
                    throw new IOException("Compressed input made no progress on two consecutive reads");
                }
            }

            return checkRead(count);
        } finally {
            reader = null;
        }
    }

    // Closing can unblock a compressed read with bytes or EOF. The decoder has already
    // cleared its state in that case, so it must not continue with the returned data.
    private int checkRead(final int count) throws IOException {
        if (source == null) {
            throw new IOException("Stream closed during read");
        }

        return count;
    }

    // Snappy and Brotli inherit InputStream.skip, which allocates on every call.
    // Reuse a bounded buffer and report each completed read so the caller can
    // account for any progress before a later decoding failure.
    int discard(final InputStream decoder, final long n) throws IOException {
        final int length = (int) Math.min(n, MAX_SKIP_BUFFER);
        byte[] buffer = skipBuffer;
        if (buffer == null || buffer.length < length) {
            buffer = new byte[buffer == null ? length : Math.min(MAX_SKIP_BUFFER, Math.max(length, buffer.length * 2))];
            skipBuffer = buffer;
            // A concurrent close must not leave the new buffer attached to a closed decoder.
            if (source == null) {
                skipBuffer = null;
                throw new IOException("Stream is closed");
            }
        }

        return decoder.read(buffer, 0, length);
    }

    private InputStream source() throws IOException {
        final InputStream input = source;
        if (input == null) {
            throw new IOException("Stream is closed");
        }
        return input;
    }

    @Override
    public synchronized void close() throws IOException {
        final InputStream input = source;
        if (input != null) {
            source = null;
            skipBuffer = null;
            input.close();
        }
    }
}
