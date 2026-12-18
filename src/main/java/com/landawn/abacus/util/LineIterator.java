/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.landawn.abacus.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.Charset;
import java.util.NoSuchElementException;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.stream.Stream;

/**
 * An iterator over the lines of a {@link Reader}. Each call to {@link #next()} returns
 * one line without its line terminator. Traversal is stateful and is not thread-safe.
 * Calling {@link #remove()} throws {@link UnsupportedOperationException}.
 *
 * <p>Use try-with-resources to close the iterator or its {@link #stream()}.
 * Reading to the end, including via {@link #count()} or {@link #toList()}, leaves
 * the reader open. A failed read closes the reader and ends traversal.</p>
 *
 * <p>Inherited views such as {@link #filter}, {@link #map}, {@link #skip}, and {@link #limit}
 * share the cursor but do not own the reader. Keep the original iterator in scope
 * while using those views, or call {@code stream()} on the original iterator first.</p>
 *
 * <p>This class was copied from Apache Commons IO and may be modified.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * File file = new File("data.txt");
 * try (LineIterator lines = LineIterator.of(file)) {
 *     List<String> matches = lines.filter(line -> line.contains("keyword")).toList();
 * }
 *
 * try (Stream<String> lines = LineIterator.of(file).stream()) {
 *     lines.limit(5).forEach(System.out::println);
 * }
 * }</pre>
 *
 * @see ObjIterator
 * @see BufferedReader
 * @see #close()
 */
public final class LineIterator extends ObjIterator<String> implements AutoCloseable {
    // N.B. This class deliberately does not implement Iterable, see https://issues.apache.org/jira/browse/IO-181

    private Reader owned;
    private BufferedReader br;
    private String cachedLine;
    // EOF ends traversal while leaving the reader open. Only close or a failed read detaches it.
    private boolean finished;
    private Thread reading;

    /**
     * Constructs an iterator over the lines of the supplied {@link Reader}.
     * The iterator buffers the reader unless it is already a {@link BufferedReader}.
     * Use try-with-resources to close the iterator and the underlying reader.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Reader reader = new StringReader("first\nsecond");
     * try (LineIterator lines = new LineIterator(reader)) {
     *     lines.forEachRemaining(System.out::println);
     * }
     * }</pre>
     *
     * @param reader the reader to read
     * @throws IllegalArgumentException if {@code reader} is {@code null}
     * @see #of(Reader)
     */
    public LineIterator(final Reader reader) throws IllegalArgumentException {
        this(reader, true);
    }

    // IOUtil.forEachLine borrows the reader. Reuse a caller's buffer directly and release
    // the reference on failure without closing the reader or allocating a forwarding wrapper.
    LineIterator(final Reader reader, final boolean closeReader) throws IllegalArgumentException {
        N.checkArgNotNull(reader, cs.reader);
        owned = closeReader ? reader : null;
        br = reader instanceof BufferedReader buffered ? buffered : new BufferedReader(reader);
    }

    /**
     * Returns an iterator over the lines of the supplied {@link File} using UTF-8.
     * The file is opened immediately. If initialization fails, the opened reader is closed.
     * Use try-with-resources to close the iterator and the underlying file.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("data.txt");
     * try (LineIterator lines = LineIterator.of(file)) {
     *     lines.forEachRemaining(System.out::println);
     * }
     * }</pre>
     *
     * @param file the file to read
     * @return an iterator over the lines of the file
     * @throws IllegalArgumentException if {@code file} is {@code null} or {@code file} denotes a directory
     * @throws UncheckedIOException if the file cannot be opened
     * @see #of(File, Charset)
     */
    public static LineIterator of(final File file) throws IllegalArgumentException, UncheckedIOException {
        return of(file, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Returns an iterator over the lines of the supplied {@link File} using the specified charset.
     * The file is opened immediately. If initialization fails, the opened reader is closed.
     * Use try-with-resources to close the iterator and the underlying file.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("data.txt");
     * try (LineIterator lines = LineIterator.of(file, StandardCharsets.UTF_8)) {
     *     lines.forEachRemaining(System.out::println);
     * }
     * }</pre>
     *
     * @param file the file to read
     * @param encoding the charset used to decode the input
     * @return an iterator over the lines of the file
     * @throws IllegalArgumentException if {@code file} or {@code encoding} is {@code null} or {@code file} denotes a directory
     * @throws UncheckedIOException if the file cannot be opened
     * @see #of(File)
     */
    public static LineIterator of(final File file, final Charset encoding) throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(file, cs.file);
        N.checkArgNotNull(encoding, cs.encoding);

        final Reader reader = IOUtil.newFileReader(file, encoding);
        try {
            return of(reader);
        } catch (final Throwable failure) {
            IOUtil.closeSuppressing(reader, failure);
            throw failure;
        }
    }

    /**
     * Returns an iterator over the lines of the supplied {@link InputStream} using UTF-8.
     * The iterator reads from the current position of the input stream.
     * Use try-with-resources to close the iterator and the underlying input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * InputStream input = new ByteArrayInputStream("first\nsecond".getBytes(StandardCharsets.UTF_8));
     * try (LineIterator lines = LineIterator.of(input)) {
     *     lines.forEachRemaining(System.out::println);
     * }
     * }</pre>
     *
     * @param input the input stream to read
     * @return an iterator over the lines of the input stream
     * @throws IllegalArgumentException if {@code input} is {@code null}
     * @see #of(InputStream, Charset)
     */
    public static LineIterator of(final InputStream input) throws IllegalArgumentException {
        return of(input, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Returns an iterator over the lines of the supplied {@link InputStream} using the specified charset.
     * The iterator reads from the current position of the input stream.
     * Use try-with-resources to close the iterator and the underlying input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * InputStream input = new ByteArrayInputStream("first\nsecond".getBytes(StandardCharsets.UTF_8));
     * try (LineIterator lines = LineIterator.of(input, StandardCharsets.UTF_8)) {
     *     lines.forEachRemaining(System.out::println);
     * }
     * }</pre>
     *
     * @param input the input stream to read
     * @param encoding the charset used to decode the input
     * @return an iterator over the lines of the input stream
     * @throws IllegalArgumentException if {@code input} or {@code encoding} is {@code null}
     * @see #of(InputStream)
     */
    public static LineIterator of(final InputStream input, final Charset encoding) throws IllegalArgumentException {
        N.checkArgNotNull(input, cs.input);
        N.checkArgNotNull(encoding, cs.encoding);

        return new LineIterator(IOUtil.createReader(input, encoding));
    }

    /**
     * Returns an iterator over the lines of the supplied {@link Reader}.
     * The iterator buffers the reader unless it is already a {@link BufferedReader}.
     * Use try-with-resources to close the iterator and the underlying reader.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Reader reader = new StringReader("first\nsecond");
     * try (LineIterator lines = LineIterator.of(reader)) {
     *     lines.forEachRemaining(System.out::println);
     * }
     * }</pre>
     *
     * @param reader the reader to read
     * @return an iterator over the lines of the reader
     * @throws IllegalArgumentException if {@code reader} is {@code null}
     * @see #LineIterator(Reader)
     */
    public static LineIterator of(final Reader reader) throws IllegalArgumentException {
        return new LineIterator(reader);
    }

    //-----------------------------------------------------------------------

    /**
     * Returns whether another line is available. The first successful check buffers
     * one line. Repeated checks leave that line available for {@link #next()}.
     * Once this method returns {@code false}, the iterator stays exhausted.
     *
     * <p>A failed read closes the reader and ends traversal. An {@link IOException}
     * is wrapped in an {@link UncheckedIOException}. Unchecked failures propagate
     * unchanged. A failure during cleanup is suppressed on the reported exception.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (LineIterator lines = LineIterator.of(new StringReader("one\ntwo"))) {
     *     lines.hasNext();   // true
     *     lines.hasNext();   // true
     *     lines.next();      // "one"
     * }
     * }</pre>
     *
     * @return {@code true} if a line is available, or {@code false} at end of input or after closing
     * @throws UncheckedIOException if an I/O error occurs while reading the next line
     * @throws IllegalStateException if the reader recursively tries to advance this iterator
     */
    @Override
    public boolean hasNext() throws UncheckedIOException {
        if (cachedLine != null) {
            return true;
        }

        if (finished) {
            return false;
        }

        // A reader can call back before the line is cached. A nested prefetch would
        // consume a second line and its cache entry would be overwritten on return.
        if (reading != null) {
            throw new IllegalStateException("Recursive traversal while reading a line");
        }

        reading = Thread.currentThread();
        try {
            final String line = br.readLine();

            // A custom readLine() can close this iterator before returning a line.
            if (finished) {
                IOUtil.closeQuietly(detach());
                return false;
            }
            if (line == null) {
                finished = true;
                return false;
            }

            cachedLine = line;
            return true;
        } catch (final IOException ioe) {
            // Detach before constructing the wrapper. A custom IOException.toString() can
            // re-enter this iterator, and a failed read must never resume traversal.
            final Reader reader = detach();
            final UncheckedIOException failure = new UncheckedIOException(ioe);
            IOUtil.closeSuppressing(reader, failure);
            throw failure;
        } catch (final Throwable failure) {
            IOUtil.closeSuppressing(detach(), failure);
            throw failure;
        } finally {
            reading = null;
        }
    }

    /**
     * Returns the next line without its line terminator and advances the cursor.
     * This method uses the line cached by {@link #hasNext()} or reads the next line
     * if none is cached. An empty line is returned as an empty string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (LineIterator lines = LineIterator.of(new StringReader("one\n\ntwo"))) {
     *     lines.next();   // "one"
     *     lines.next();   // ""
     *     lines.next();   // "two"
     * }
     * }</pre>
     *
     * @return the next line, never {@code null}
     * @throws NoSuchElementException if no lines remain or the iterator is closed
     * @throws UncheckedIOException if an I/O error occurs while reading the next line
     * @throws IllegalStateException if the reader recursively tries to advance this iterator
     */
    @Override
    public String next() throws UncheckedIOException, NoSuchElementException {
        if (!hasNext()) {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }
        final String res = cachedLine;
        cachedLine = null;
        return res;
    }

    /**
     * Returns a {@link Stream} over the remaining lines. The stream shares this
     * iterator's cursor and closes the iterator and its reader when the stream closes.
     *
     * <p>A terminal stream operation closes the stream, including when it stops early.
     * To read a few lines and continue using this iterator, call {@link #next()} directly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("data.txt");
     * try (Stream<String> lines = LineIterator.of(file).stream()) {
     *     lines.filter(line -> line.contains("keyword")).forEach(System.out::println);
     * }
     * }</pre>
     *
     * @return a stream that closes this iterator on close
     * @see #close()
     */
    @Override
    public Stream<String> stream() {
        // ObjIterator.stream() returns a stream with no close handler, which would silently leak the
        // reader for the common `try (var s = LineIterator.of(f).stream())` idiom. This iterator owns a
        // Reader, so the stream built from it must own the iterator in turn.
        return super.stream().onClose(this::close);
    }

    /**
     * Closes the reader and discards any cached line. Subsequent calls have no effect.
     * After closing, {@link #hasNext()} returns {@code false} and {@link #next()} throws
     * {@link NoSuchElementException}.
     *
     * <p>Close the iterator on the thread reading it. If a reader callback closes the iterator
     * during a read, the reader is closed when that read finishes and the line is discarded.
     * Explicit close logs and ignores any {@link Exception} thrown by the reader's close method.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LineIterator lines = LineIterator.of(new StringReader("one\ntwo"));
     * try {
     *     System.out.println(lines.next());
     * } finally {
     *     lines.close();
     * }
     * }</pre>
     */
    @Override
    public void close() {
        if (InternalUtil.deferBufferedClose(owned, reading)) {
            finished = true;
            return;
        }
        IOUtil.closeQuietly(detach());
    }

    // Always release buffered state. Only the owner receives the reader to close outside the monitor.
    private synchronized Reader detach() {
        final Reader reader = owned;
        owned = null;
        br = null;
        finished = true;
        cachedLine = null;
        return reader;
    }
}
