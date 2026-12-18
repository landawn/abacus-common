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

package com.landawn.abacus.parser;

import java.io.IOException;
import java.io.Reader;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.N;

/**
 * A stream-based JSON reader that reads from a {@link Reader} source.
 * Extends {@link JsonStringReader} to support reading JSON data from character streams by
 * incrementally refilling the read buffer as input is consumed.
 *
 * <p>This is an internal class and is not thread-safe; instances must not be shared across threads.</p>
 */
class JsonStreamReader extends JsonStringReader {

    private final boolean allowInitialStall;
    private boolean endOfInput;

    /**
     * Constructs a new {@code JsonStreamReader} with the specified reader and buffers.
     *
     * @param reader the character stream source
     * @param rbuf the read buffer for streaming input
     * @param cbuf the character buffer for token processing
     * @throws IllegalArgumentException if {@code reader} or either buffer is {@code null}, or if {@code rbuf} is
     *         empty.
     */
    JsonStreamReader(final Reader reader, final char[] rbuf, final char[] cbuf) throws IllegalArgumentException {
        this(reader, rbuf, cbuf, true);
    }

    // The low-level tokenizer permits an initially stalled reader to appear empty. A public parser
    // must reject a second zero-length read so that a stalled document cannot be lost silently.
    JsonStreamReader(final Reader reader, final char[] rbuf, final char[] cbuf, final boolean allowInitialStall) {
        super(checkReadBuffer(rbuf), 0, 0, checkTokenBuffer(cbuf), checkReader(reader));
        this.allowInitialStall = allowInitialStall;
    }

    /**
     * Constructs a new {@code JsonStreamReader} with the specified reader, buffers, and range.
     *
     * @param reader the character stream source
     * @param rbuf the read buffer for streaming input
     * @param beginIndex the starting index in the read buffer
     * @param toIndex the ending index in the read buffer
     * @param cbuf the character buffer for token processing
     * @throws IllegalArgumentException if {@code reader} or either buffer is {@code null}, if {@code rbuf} is empty,
     *         or if the specified range is invalid.
     */
    JsonStreamReader(final Reader reader, final char[] rbuf, final int beginIndex, final int toIndex, final char[] cbuf) throws IllegalArgumentException {
        super(checkReadBuffer(rbuf), beginIndex, toIndex, checkTokenBuffer(cbuf), checkReader(reader));
        allowInitialStall = true;
    }

    /**
     * @throws IllegalArgumentException if the reader is null
     */
    private static Reader checkReader(final Reader reader) throws IllegalArgumentException {
        if (reader == null) {
            throw new IllegalArgumentException("reader cannot be null");
        }

        return reader;
    }

    /**
     * @throws IllegalArgumentException if the read buffer is null or empty
     */
    private static char[] checkReadBuffer(final char[] rbuf) throws IllegalArgumentException {
        if (rbuf == null || rbuf.length == 0) {
            throw new IllegalArgumentException("rbuf cannot be null or empty");
        }

        return rbuf;
    }

    /**
     * @throws IllegalArgumentException if the token buffer is null
     */
    private static char[] checkTokenBuffer(final char[] cbuf) throws IllegalArgumentException {
        if (cbuf == null) {
            throw new IllegalArgumentException("cbuf cannot be null");
        }

        return cbuf;
    }

    /**
     * Creates a {@code JsonReader} that parses JSON content from a character stream.
     * This method provides streaming JSON parsing capabilities for efficient processing of large JSON documents.
     * The returned reader does not perform any I/O until tokens are requested.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("data.json", StandardCharsets.UTF_8)) {
     *     JsonReader jsonReader = JsonStreamReader.parse(reader, new char[8192], new char[8192]);
     *     while (jsonReader.nextToken() != JsonReader.EOF) {
     *         if (jsonReader.hasText()) {
     *             System.out.println(jsonReader.getText());
     *         }
     *     }
     * }
     * }</pre>
     *
     * @param reader the character stream containing JSON content to parse
     * @param rbuf the read buffer for streaming input (recommended size: 8192 or larger)
     * @param cbuf scratch space for token processing. If it is empty or aliases {@code rbuf},
     *        the reader allocates separate token storage on demand
     * @return a {@code JsonReader} instance configured for streaming JSON parsing
     * @throws IllegalArgumentException if {@code reader} or either buffer is {@code null}, or if {@code rbuf} is
     *         empty.
     */
    public static JsonReader parse(final Reader reader, final char[] rbuf, final char[] cbuf) throws IllegalArgumentException {

        return new JsonStreamReader(reader, rbuf, cbuf);
    }

    /**
     * Reads one chunk without waiting for a short read to fill the buffer. A zero-length read
     * gets one retry so that an unexpected stall cannot silently truncate a partial document.
     *
     * @param source the reader to consume
     * @param buffer the destination with at least one writable character
     * @param offset the first writable index
     * @param allowInitialStall whether the tokenizer may treat two initial zero counts as empty input
     * @return the number of characters read, zero for an accepted initial stall, or -1 at end of input
     * @throws IOException if reading fails or the reader reports more characters than requested
     * @throws ParsingException if two consecutive reads stall and {@code allowInitialStall} is false
     */
    static int readChunk(final Reader source, final char[] buffer, final int offset, final boolean allowInitialStall) throws IOException {
        final int length = buffer.length - offset;
        int count = source.read(buffer, offset, length);

        if (count == 0) {
            count = source.read(buffer, offset, length);

            if (count == 0 && !allowInitialStall) {
                throw new ParsingException("The Reader returned 0 characters twice without reaching the end of input");
            }
        }

        if (count > length) {
            throw new IOException("Reader reported " + count + " characters for a request of " + length);
        }
        return count;
    }

    /**
     * Preserves any pending token text before refilling the input buffer.
     *
     * @return whether a character is available in the buffer
     * @throws ParsingException if the token buffer cannot grow or the source stalls after delivering data
     * @throws UncheckedIOException if reading the source fails
     */
    @Override
    protected boolean refill() throws ParsingException, UncheckedIOException {
        if (!endOfInput && strBeginIndex >= strEndIndex) {
            if (nextChar == 0) {
                endIndexForText = strBeginIndex;

                if (endIndexForText > startIndexForText) {
                    final int copyLen = endIndexForText - startIndexForText;

                    ensureCharBufferCapacity(copyLen);

                    N.copy(strValue, startIndexForText, cbuf, 0, copyLen);
                    nextChar = copyLen;
                }
            }

            try {
                final int n = readChunk(reader, strValue, 0, strEndIndex == 0 && allowInitialStall);

                if (n <= 0) {
                    endOfInput = true;
                } else {
                    strBeginIndex = 0;
                    strEndIndex = n;

                    // Rebase the (empty) zero-copy text range onto the new buffer only when the
                    // buffer really was replaced. Doing it before the read left, at EOF,
                    // startIndexForText == 0 < strBeginIndex == old end, and hasText() then
                    // reported the stale buffer tail ("[1]\n") as text after trailing whitespace.
                    if (nextChar == 0) {
                        startIndexForText = 0;
                    }
                }
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        return strBeginIndex < strEndIndex;
    }
}
