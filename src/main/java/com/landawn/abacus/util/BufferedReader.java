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
import java.io.Reader;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;

/**
 * A high-performance buffered reader implementation that can read from strings,
 * input streams, or other readers.
 *
 * <p>This class provides optimized reading capabilities and can be reused by
 * reinitializing with different sources. Unlike the standard BufferedReader,
 * this implementation allows switching between string-based and stream-based
 * reading modes.</p>
 *
 * <p><b>Important:</b> This class is not thread-safe. If multiple threads access
 * an instance concurrently, external synchronization is required.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Reading from a string
 * BufferedReader reader = new BufferedReader("Hello\nWorld");
 * String line1 = reader.readLine();  // "Hello"
 * String line2 = reader.readLine();  // "World"
 *
 * // Reading from an InputStream
 * try (BufferedReader reader2 = new BufferedReader(new FileInputStream("file.txt"))) {
 *     String firstLine = reader2.readLine();
 * }
 * }</pre>
 *
 * @see java.io.BufferedReader
 */
@SuppressFBWarnings
final class BufferedReader extends java.io.BufferedReader { // NOSONAR

    /**
     * Shared placeholder passed to the {@link java.io.BufferedReader} superclass constructor in
     * every mode, so the superclass never retains a real source across reuse. All of its operations throw
     * {@link UnsupportedOperationException}, so it must never actually be read from.
     */
    static final Reader DUMMY_READER = new DummyReader();

    /**
     * The character buffer holding data read from {@link #in}, or {@code null} in string mode
     * and before the first fill. Allocated lazily from and recycled to {@link Objectory}.
     */
    char[] _cbuf; //NOSONAR

    /**
     * The number of valid characters currently in {@link #_cbuf}. Unused in string mode.
     */
    int nChars = 0;

    /**
     * The index of the next character to consume — from {@link #_cbuf} in reader mode,
     * or from {@link #str} in string mode.
     */
    int nextChar = 0;

    /**
     * {@code true} when the previous read ended on a {@code '\r'}, so an immediately
     * following {@code '\n'} must be swallowed as part of the same line terminator.
     */
    boolean skipLF = false;

    /**
     * The string being read in string mode, or {@code null} when reading from {@link #in}.
     * This field is what distinguishes the two modes.
     */
    String str;

    /**
     * The length of {@link #str}, or {@code 0} in reader mode.
     */
    int strLength;

    /**
     * The underlying reader in reader mode, or {@code null} in string mode.
     */
    Reader in;

    /**
     * Indicates whether this reader has been closed.
     */
    boolean isClosed;

    /**
     * Creates a BufferedReader that reads from the specified string.
     *
     * <p>This constructor initializes the reader to read characters directly
     * from the provided string without any underlying stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("Line 1\nLine 2\nLine 3");
     * while (true) {
     *     String line = reader.readLine();
     *     if (line == null) break;
     *     System.out.println(line);
     * }
     * }</pre>
     *
     * @param st the string to read from; must not be {@code null}
     * @throws NullPointerException if {@code st} is {@code null}
     */
    BufferedReader(final String st) throws NullPointerException {
        super(DUMMY_READER, 1);
        reinit(st);
    }

    /**
     * Creates a BufferedReader that reads from the specified InputStream.
     *
     * <p>The stream is wrapped with an InputStreamReader using UTF-8.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader(System.in);
     * System.out.print("Enter text: ");
     * String input = reader.readLine();
     * }</pre>
     *
     * @param is the input stream to read from
     * @throws IllegalArgumentException if {@code is} is {@code null}
     */
    BufferedReader(final InputStream is) throws IllegalArgumentException {
        this(IOUtil.newInputStreamReader(is, IOUtil.DEFAULT_CHARSET));
    }

    /**
     * Creates a BufferedReader that reads from the specified Reader.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (BufferedReader reader = new BufferedReader(new FileReader("data.txt"))) {
     *     String content = reader.readLine();
     * }
     * }</pre>
     *
     * @param reader the reader to read from
     * @throws NullPointerException if {@code reader} is {@code null}
     */
    BufferedReader(final Reader reader) throws NullPointerException {
        super(DUMMY_READER, 1);
        reinit(java.util.Objects.requireNonNull(reader, cs.reader));
    }

    /**
     * Reads a single character from the input.
     *
     * <p>This method returns the character as an integer value, or -1 if
     * the end of the stream has been reached. When reading from an underlying
     * {@link Reader}, a {@code '\n'} immediately following a {@code '\r'} that was
     * consumed by a previous {@link #readLine()} call is skipped; otherwise line
     * terminators are returned verbatim.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("ABC");
     * int ch1 = reader.read();  // 65 ('A')
     * int ch2 = reader.read();  // 66 ('B')
     * int ch3 = reader.read();  // 67 ('C')
     * int ch4 = reader.read();  // -1 (end of stream)
     * }</pre>
     *
     * @return the character read, as an integer in the range 0 to 65535,
     *         or -1 if the end of the stream has been reached
     * @throws IOException if this reader is closed, or reading characters from the underlying reader fails
     */
    @Override
    public int read() throws IOException {
        ensureOpen();

        if (str == null) {
            do {
                if (nextChar >= nChars) {
                    fill();

                    if (nextChar >= nChars) {
                        return -1;
                    }
                }

                if (skipLF) {
                    skipLF = false;

                    if (_cbuf[nextChar] == '\n') {
                        nextChar++;

                        continue;
                    }
                }

                return _cbuf[nextChar++];
            } while (true);
        } else {
            return (nextChar < strLength) ? str.charAt(nextChar++) : (-1);
        }
    }

    /**
     * Reads characters into a portion of an array.
     *
     * <p>This method implements efficient bulk reading of characters. As permitted by
     * {@link Reader#read(char[], int, int)}, it may return after reading fewer than the
     * requested number of characters.</p>
     *
     * @param cbuf destination buffer
     * @param off offset at which to start storing characters
     * @param length maximum number of characters to read
     * @return the number of characters read, or -1 if the end of the stream
     *         has been reached
     * @throws IOException if this reader is closed, or reading characters from the underlying reader fails
     */
    private int read1(final char[] cbuf, final int off, final int length) throws IOException { // NOSONAR
        if (nextChar >= nChars) {
            /*
             * If the requested length is at least as large as the buffer, and if there is no mark/reset activity, and
             * if line feeds are not being skipped, do not bother to copy the characters into the local buffer. In this
             *  way, buffered streams will cascade harmlessly.
            */
            if ((length >= Objectory.BUFFER_SIZE) && !skipLF) {
                int n = in.read(cbuf, off, length);

                if (n == 0) {
                    // Match fill(): retry a single zero-length read once and treat a second consecutive zero as EOF.
                    n = in.read(cbuf, off, length);
                }

                return n == 0 ? -1 : n;
            }

            fill();
        }

        if (nextChar >= nChars) {
            return -1;
        }

        if (skipLF) {
            skipLF = false;

            if (_cbuf[nextChar] == '\n') {
                nextChar++;

                if (nextChar >= nChars) {
                    fill();
                }

                if (nextChar >= nChars) {
                    return -1;
                }
            }
        }

        final int n = Math.min(length, nChars - nextChar);
        N.copy(_cbuf, nextChar, cbuf, off, n);
        nextChar += n;

        return n;
    }

    /**
     * Reads characters into a portion of an array.
     *
     * <p>This method attempts to read up to {@code length} characters from the input,
     * storing them into the array {@code cbuf} starting at offset {@code off}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("Hello World");
     * char[] buffer = new char[5];
     * int count = reader.read(buffer, 0, 5);             // "Hello"
     * System.out.println(new String(buffer, 0, count));  // "Hello"
     * }</pre>
     *
     * @param cbuf destination buffer
     * @param off offset at which to start storing characters
     * @param length maximum number of characters to read
     * @return the number of characters read, or -1 if the end of the stream
     *         has been reached. Returns 0 if {@code length} is 0
     * @throws IOException if this reader is closed, or reading characters from the underlying reader fails
     * @throws NullPointerException if {@code cbuf} is {@code null}
     * @throws IndexOutOfBoundsException if {@code off} is negative, {@code length} is
     *         negative, or {@code length} is greater than {@code cbuf.length - off}
     */
    @Override
    public int read(final char[] cbuf, final int off, final int length) throws IOException, NullPointerException, IndexOutOfBoundsException {
        ensureOpen();
        N.requireNonNull(cbuf, cs.cbuf);

        if ((off < 0) || (length < 0) || (off > cbuf.length) || (length > cbuf.length - off)) {
            throw new IndexOutOfBoundsException();
        } else if (length == 0) {
            return 0;
        }

        if (str == null) {
            int n = read1(cbuf, off, length);

            if (n <= 0) {
                return n;
            }

            while ((n < length) && in.ready()) {
                final int n1 = read1(cbuf, off + n, length - n);

                if (n1 <= 0) {
                    break;
                }

                n += n1;
            }

            return n;
        } else {
            if (nextChar >= strLength) {
                return -1;
            }

            final int n = Math.min(strLength - nextChar, length);
            str.getChars(nextChar, nextChar + n, cbuf, off);
            nextChar += n;

            return n;
        }
    }

    /**
     * Reads a line of text with control over whether a leading line-feed character
     * should be skipped (used internally for handling {@code \r\n} sequences).
     *
     * @param ignoreLF if {@code true}, a leading {@code '\n'} character at the current
     *        position is skipped before reading the line (used after reading a {@code '\r'})
     * @return a String containing the contents of the line, not including
     *         any line-termination characters, or {@code null} if the end of the
     *         stream has been reached without reading any characters
     * @throws IOException if this reader is closed, or reading characters from the underlying reader fails
     */
    String readLine(final boolean ignoreLF) throws IOException {
        ensureOpen();

        if (str != null) {
            if (nextChar >= strLength) {
                return null;
            }

            if ((ignoreLF || skipLF) && str.charAt(nextChar) == '\n') {
                nextChar++;
            }

            skipLF = false;

            if (nextChar >= strLength) {
                return null;
            }

            final int start = nextChar;
            int i = nextChar;
            char c = 0;

            while (i < strLength) {
                c = str.charAt(i);

                if (c == '\n' || c == '\r') {
                    break;
                }

                i++;
            }

            final String line = str.substring(start, i);
            nextChar = i;

            if (nextChar < strLength) {
                nextChar++;

                if (c == '\r' && nextChar < strLength && str.charAt(nextChar) == '\n') {
                    nextChar++;
                }
            }

            return line;
        }

        StringBuilder sb = null;
        int startChar;

        boolean omitLF = ignoreLF || skipLF;

        try {
            do {
                if (nextChar >= nChars) {
                    fill();
                }

                if (nextChar >= nChars) { /* EOF */
                    String str = null; //NOSONAR

                    if ((sb != null) && (!sb.isEmpty())) {
                        str = sb.toString();
                    }

                    return str;
                }

                boolean eol = false;
                char c = 0;
                int i;

                /* Skip a leftover '\n', if necessary */
                if (omitLF && (_cbuf[nextChar] == '\n')) {
                    nextChar++;
                }

                skipLF = false;
                omitLF = false;

                if (nextChar >= nChars) {
                    continue;
                }

                for (i = nextChar; i < nChars; i++) {
                    c = _cbuf[i];

                    if ((c == '\n') || (c == '\r')) {
                        eol = true;

                        break;
                    }
                }

                startChar = nextChar;
                nextChar = i;

                if (eol) {
                    String str = null; //NOSONAR

                    if (sb == null) {
                        str = new String(_cbuf, startChar, i - startChar);
                    } else {
                        sb.append(_cbuf, startChar, i - startChar);
                        str = sb.toString();
                    }

                    nextChar++;

                    if (c == '\r') {
                        skipLF = true;
                    }

                    return str;
                }

                if (sb == null) {
                    sb = Objectory.createStringBuilder();
                }

                sb.append(_cbuf, startChar, i - startChar);
            } while (true);
        } finally {
            // Keep Objectory.recycle(sb) in finally so the pooled builder is always returned even if fill() throws IOException.
            Objectory.recycle(sb);
        }
    }

    /**
     * Reads a line of text.
     *
     * <p>A line is considered to be terminated by any one of a line feed ('\n'),
     * a carriage return ('\r'), or a carriage return followed immediately by a
     * line feed. The line terminator is not included in the returned string.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("Line 1\nLine 2\nLine 3");
     * System.out.println(reader.readLine());  // "Line 1"
     * System.out.println(reader.readLine());  // "Line 2"
     * System.out.println(reader.readLine());  // "Line 3"
     * System.out.println(reader.readLine());  // null
     * }</pre>
     *
     * @return a String containing the contents of the line, not including
     *         any line-termination characters, or {@code null} if the end of the
     *         stream has been reached
     * @throws IOException if this reader is closed, or reading characters from the underlying reader fails
     */
    @MayReturnNull
    @Override
    public String readLine() throws IOException {
        return readLine(false);
    }

    /**
     * Skips characters.
     *
     * <p>This method will skip as many characters as possible up to the
     * specified number, and returns the actual number of characters skipped.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("1234567890");
     * long skipped = reader.skip(5);
     * System.out.println(skipped);  // 5
     * int ch = reader.read();       // '6' (the 6th character)
     * }</pre>
     *
     * @param n the number of characters to skip
     * @return the number of characters actually skipped
     * @throws IOException if this reader is closed, or reading the underlying reader while skipping characters fails
     * @throws IllegalArgumentException if {@code n} is negative
     */
    @Override
    public long skip(final long n) throws IOException, IllegalArgumentException {
        ensureOpen();

        N.checkArgNotNegative(n, cs.n);

        if (str == null) {
            long r = n;

            while (r > 0) {
                if (nextChar >= nChars) {
                    fill();
                }

                if (nextChar >= nChars) { /* EOF */

                    break;
                }

                if (skipLF) {
                    skipLF = false;

                    if (_cbuf[nextChar] == '\n') {
                        nextChar++;
                    }
                }

                final long d = nChars - nextChar; //NOSONAR

                if (r <= d) {
                    nextChar += (int) r;
                    r = 0;

                    break;
                } else {
                    r -= d;
                    nextChar = nChars;
                }
            }

            return n - r;
        } else {
            if (nextChar >= strLength) {
                return 0;
            }

            // Bound skip by beginning and end of the source
            final long ns = Math.min(strLength - nextChar, n); //NOSONAR
            nextChar += (int) ns;

            return ns;
        }
    }

    /**
     * Tells whether this stream is ready to be read.
     *
     * <p>When reading from a {@link String}, this method always returns {@code true}.
     * When reading from an underlying {@link Reader}, a stream is ready if the buffer
     * contains data or if the underlying reader is ready.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("Hello");
     * if (reader.ready()) {
     *     String data = reader.readLine();
     * }
     * }</pre>
     *
     * @return {@code true} if the next {@link #read()} is guaranteed not to block for input,
     *         {@code false} otherwise; always {@code true} when reading from a string
     * @throws IOException if this reader is closed, or checking or reading the underlying reader while skipping a line feed fails
     */
    @Override
    public boolean ready() throws IOException {
        ensureOpen();

        if (str == null) {
            /*
             * If newline needs to be skipped and the next char to be read is a newline character, then skip it
             * right away.
             */
            if (skipLF) {
                /*
                 * Note that in.ready() will return {@code true} if and only if the next read on the stream will not block.
                 */
                if ((nextChar >= nChars) && in.ready()) {
                    fill();
                }

                if (nextChar < nChars) {
                    if (_cbuf[nextChar] == '\n') {
                        nextChar++;
                    }

                    skipLF = false;
                }
            }

            return (nextChar < nChars) || in.ready();
        } else {
            return true;
        }
    }

    /**
     * This pooled reader does not support mark/reset. It maintains its own read
     * positions outside the superclass buffer, so the inherited implementation
     * cannot restore this reader's state correctly.
     *
     * @return {@code false}
     */
    @Override
    public boolean markSupported() {
        return false;
    }

    /**
     * Always throws because mark/reset is not supported by this reader.
     *
     * @param readAheadLimit ignored
     * @throws IOException always
     */
    @Override
    public void mark(final int readAheadLimit) throws IOException {
        ensureOpen();
        throw new IOException("mark/reset is not supported");
    }

    /**
     * Always throws because mark/reset is not supported by this reader.
     *
     * @throws IOException always
     */
    @Override
    public void reset() throws IOException {
        ensureOpen();
        throw new IOException("mark/reset is not supported");
    }

    /**
     * Closes the stream and releases any system resources associated with it.
     *
     * <p>Once the stream has been closed, further read(), readLine(), ready(), or
     * skip() invocations will throw an IOException. Closing a previously closed
     * stream has no effect.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader(new FileInputStream("file.txt"));
     * try {
     *     String line = reader.readLine();
     *     // Process line
     * } finally {
     *     reader.close();   // closes in a finally block
     * }
     * }</pre>
     *
     * @throws IOException if closing the underlying reader fails
     */
    @Override
    public void close() throws IOException {
        if (isClosed) {
            return;
        }

        try {
            if (in != null) {
                in.close();
            }
        } finally {
            _reset();
            isClosed = true;
        }
    }

    /**
     * Reinitializes this reader to read from the specified string.
     *
     * <p>This method allows reusing the same BufferedReader instance for
     * reading different strings, which can be more efficient than creating
     * new instances. If this instance previously read from a {@link Reader},
     * that reader is detached but is not closed; its owner remains responsible
     * for closing it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("First");
     * System.out.println(reader.readLine());   // "First"
     *
     * reader.reinit("Second");
     * System.out.println(reader.readLine());   // "Second"
     * }</pre>
     *
     * @param st the new string to read from; must not be {@code null}
     * @throws NullPointerException if {@code st} is {@code null}
     */
    void reinit(final String st) throws NullPointerException {
        N.requireNonNull(st, "st");

        isClosed = false;
        Objectory.recycle(_cbuf);
        _cbuf = null;
        in = null;
        str = st;
        strLength = st.length();
        nextChar = 0;
        nChars = 0;
        skipLF = false;
        lock = str;
    }

    /**
     * Reinitializes this reader to read from the specified InputStream.
     *
     * <p>The stream is wrapped with an InputStreamReader using UTF-8.
     * Any previous source is detached but is not closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (BufferedReader reader = new BufferedReader("Initial")) {
     *     System.out.println(reader.readLine());   // "Initial"
     *
     *     reader.reinit(new FileInputStream("another.txt"));
     *     System.out.println(reader.readLine());  // first line of another.txt
     * }                                           // closes the current source (another.txt)
     * }</pre>
     *
     * @param is the new input stream to read from; must not be {@code null}
     * @throws IllegalArgumentException if {@code is} is {@code null}
     */
    void reinit(final InputStream is) throws IllegalArgumentException {
        reinit(IOUtil.newInputStreamReader(is));
    }

    /**
     * Reinitializes this reader to read from the specified Reader.
     *
     * <p>This method allows reusing the same BufferedReader instance for
     * reading from different sources. Any previous source is detached but is
     * not closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedReader reader = new BufferedReader("First source");
     * System.out.println(reader.readLine());   // "First source"
     *
     * reader.reinit(new StringReader("Second source"));
     * System.out.println(reader.readLine());   // "Second source"
     * }</pre>
     *
     * @param reader the new reader to read from; must not be {@code null}
     * @throws NullPointerException if {@code reader} is {@code null}
     */
    void reinit(final Reader reader) throws NullPointerException {
        N.requireNonNull(reader, cs.reader);

        isClosed = false;
        str = null;
        strLength = 0;
        in = reader;
        nextChar = 0;
        nChars = 0;
        skipLF = false;
        lock = reader;
    }

    /**
     * Resets all internal state to release resources: recycles the character buffer,
     * clears string, reader and source-lock references, zeroes position counters, and marks
     * this reader closed until reinitialized via one of the {@code reinit} methods.
     * This method is called during {@link #close()} and pooling to release held resources.
     */
    void _reset() { //NOSONAR
        //noinspection SynchronizeOnNonFinalField
        synchronized (lock) {
            Objectory.recycle(_cbuf);
            _cbuf = null;
            nextChar = 0;
            nChars = 0;
            skipLF = false;

            str = null;
            strLength = 0;
            in = null;
            isClosed = true;
        }
        // Release the source monitor only after leaving it; a pooled reader must not retain its old source.
        lock = DUMMY_READER;
    }

    /**
     * Fills the internal buffer with one read from the underlying reader. A single fill
     * deliberately does not try to fill the entire buffer: doing so could block after some
     * characters are already available, contrary to the {@link Reader} read contract.
     * A read that returns 0 is retried once; a second consecutive 0 leaves the buffer empty (end of input).
     *
     * @throws IOException if this reader is closed, or reading characters from the underlying reader fails
     */
    void fill() throws IOException { // NOSONAR
        ensureOpen();

        if (_cbuf == null) {
            _cbuf = Objectory.createCharArrayBuffer();
        }

        final int len = nChars - nextChar;

        if (len > 0) {
            N.copy(_cbuf, nextChar, _cbuf, 0, len);
        }

        nextChar = 0;
        nChars = len;

        int n = in.read(_cbuf, len, _cbuf.length - len);

        if (n == 0) {
            // A non-blocking style reader may return 0 once before its data. Taken as end of input it dropped
            // everything after it (readAllLines answered [] where readAllToString had the text), so it is retried
            // once; a second consecutive zero is end of input, so an always-zero source cannot make this spin.
            n = in.read(_cbuf, len, _cbuf.length - len);
        }

        if (n > 0) {
            nChars += n;
        }
    }

    /**
     * Ensures the reader is open before an I/O operation.
     *
     * @throws IOException if the reader has been closed
     */
    void ensureOpen() throws IOException {
        if (isClosed) {
            throw new IOException("Stream closed");
        }
    }

    /**
     * A dummy {@link Reader} implementation passed to the superclass constructor as a placeholder by every
     * {@link BufferedReader} constructor (string, {@link Reader} and {@link InputStream} sources);
     * see {@link BufferedReader#DUMMY_READER}.
     * All operations throw {@link UnsupportedOperationException}.
     */
    static final class DummyReader extends Reader {

        /**
         * Always throws {@link UnsupportedOperationException}.
         *
         * @param cbuf ignored
         * @param off ignored
         * @param length ignored
         * @return never returns normally
         * @throws UnsupportedOperationException always
         */
        @Override
        public int read(final char[] cbuf, final int off, final int length) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * Always throws {@link UnsupportedOperationException}.
         *
         * @throws UnsupportedOperationException always
         */
        @Override
        public void close() throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }
    }
}
