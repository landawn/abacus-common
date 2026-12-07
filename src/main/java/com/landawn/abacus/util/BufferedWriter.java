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
import java.io.Writer;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;

import javax.xml.datatype.XMLGregorianCalendar;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedIOException;

/**
 * A high-performance buffered writer implementation that provides efficient writing
 * capabilities with support for primitive types and common objects.
 *
 * <p>This class extends {@link java.io.BufferedWriter} and adds methods for writing
 * primitive values, dates, and other common types directly without manual conversion
 * to strings. It can operate in two modes:</p>
 * <ul>
 *   <li>Internal buffer mode: Content is stored in memory and can be retrieved via {@link #toString()}</li>
 *   <li>External writer mode: Content is written to an underlying Writer or OutputStream</li>
 * </ul>
 *
 * <p>The writer provides automatic buffer management with dynamic capacity expansion
 * and efficient memory usage through object pooling.</p>
 *
 * <p><b>Important:</b> This class is not thread-safe. If multiple threads access
 * an instance concurrently, external synchronization is required.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Writing to internal buffer
 * BufferedWriter writer = new BufferedWriter();
 * writer.write("Name: ");
 * writer.write(true);
 * writer.write(", Age: ");
 * writer.writeInt(25);
 * String result = writer.toString();   // "Name: true, Age: 25"
 *
 * // Writing to a file
 * try (BufferedWriter writer = new BufferedWriter(new FileWriter("output.txt"))) {
 *     writer.write("Temperature: ");
 *     writer.write(23.5);
 *     writer.write("°C");
 *     writer.newLine();
 * }
 * }</pre>
 *
 * @see java.io.BufferedWriter
 * @see CharacterWriter
 */
@SuppressFBWarnings
sealed class BufferedWriter extends java.io.BufferedWriter permits CharacterWriter { // NOSONAR

    /**
     * Shared placeholder passed to the {@link java.io.BufferedWriter} superclass constructor in
     * every mode, so the superclass never retains a real destination across reuse. All of its I/O methods throw
     * {@link UnsupportedOperationException}, so it must never actually be written to.
     */
    static final Writer DUMMY_WRITER = new DummyWriter();

    private static final String DECIMAL_PAIRS = "0001020304050607080910111213141516171819202122232425262728293031323334353637383940414243444546474849"
            + "5051525354555657585960616263646566676869707172737475767778798081828384858687888990919293949596979899";

    /**
     * The underlying writer to which buffered content is flushed, or {@code null}
     * when this writer operates in internal buffer mode.
     */
    protected Writer out;

    /**
     * The internal character buffer used in internal buffer mode, or {@code null}
     * when writing to an underlying {@code out} writer.
     */
    protected char[] value;

    /**
     * The number of valid characters currently stored in {@link #value}.
     */
    protected int count = 0;

    /**
     * The temporary flush buffer used when writing to an underlying {@code out} writer.
     */
    protected char[] _cbuf; //NOSONAR

    /**
     * The next position to write into {@link #_cbuf}.
     */
    protected int nextChar = 0;

    /**
     * Whether this writer has accepted data for its external destination since that
     * destination was last flushed through this writer.
     */
    private boolean destinationDirty = false;

    // Shared by decimal and Unicode-escape output; bounded even when this writer is pooled.
    private char[] scalarBuffer;

    /**
     * Indicates whether this writer has been closed.
     */
    protected boolean isClosed = false;

    /**
     * Creates a BufferedWriter with an internal buffer.
     * Content is stored in memory and can be retrieved using {@link #toString()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedWriter writer = new BufferedWriter();
     * writer.write("Hello World");
     * String content = writer.toString();   // "Hello World"
     * }</pre>
     *
     */
    BufferedWriter() {
        super(DUMMY_WRITER, 1);
        value = Objectory.createCharArrayBuffer();
        lock = this;
    }

    /**
     * Creates a BufferedWriter that writes to the specified OutputStream.
     * Characters are encoded as UTF-8 ({@link IOUtil#DEFAULT_CHARSET}), independent of the
     * JVM's platform-default charset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (BufferedWriter writer = new BufferedWriter(new FileOutputStream("file.txt"))) {
     *     writer.write("Hello World");
     * }
     * }</pre>
     *
     * @param os the output stream to write to
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    BufferedWriter(final OutputStream os) throws IllegalArgumentException {
        this(IOUtil.newOutputStreamWriter(os, IOUtil.DEFAULT_CHARSET));
    }

    /**
     * Creates a BufferedWriter that writes to the specified Writer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (BufferedWriter writer = new BufferedWriter(new FileWriter("file.txt"))) {
     *     writer.write("Hello World");
     * }
     * }</pre>
     *
     * @param writer the underlying writer to write to
     * @throws NullPointerException if {@code writer} is {@code null}
     */
    BufferedWriter(final Writer writer) throws NullPointerException {
        // The superclass keeps its own private destination even after our pooled state is reset.
        super(DUMMY_WRITER, 1);
        out = N.requireNonNull(writer, cs.writer);
        lock = writer;
    }

    /**
     * Writes a boolean value as "true" or "false".
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write(true);   // "true" is written
     * writer.write(false);  // "false" is written
     * }</pre>
     *
     * @param b the boolean value to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final boolean b) throws IOException {
        write(b ? Strings.TRUE_CHAR_ARRAY : Strings.FALSE_CHAR_ARRAY);
    }

    /**
     * Writes a byte value as a decimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write((byte) 127);  // "127" is written
     * writer.write((byte) -1);   // "-1" is written
     * }</pre>
     *
     * @param b the byte value to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final byte b) throws IOException {
        write(N.stringOf(b));
    }

    /**
     * Writes a short value as a decimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write((short) 32767);   // "32767" is written
     * }</pre>
     *
     * @param s the short value to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final short s) throws IOException {
        writeInt(s);
    }

    /**
     * Writes a single character. The integer is cast to a {@code char}, so only the
     * low-order 16 bits are written and any higher-order bits are discarded.
     *
     * @param ch the character to write; the value is cast to {@code char} (0-65535)
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     * @deprecated replaced by {@link #write(char)}
     */
    @Deprecated
    @Override
    public void write(final int ch) throws IOException {
        write((char) ch);
    }

    /**
     * Writes an integer value as a decimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.writeInt(12345);  // "12345" is written
     * writer.writeInt(-999);   // "-999" is written
     * }</pre>
     *
     * @param i the integer value to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void writeInt(final int i) throws IOException {
        if (i > N.intStringCacheLow && i < N.intStringCacheHigh) {
            write(N.intStringCache[i - N.intStringCacheLow]);
        } else {
            writeUncachedInt(i);
        }
    }

    private void writeUncachedInt(final int i) throws IOException {
        ensureOpen();
        final char[] chars = scalarBuffer();
        int offset = chars.length;
        // Accumulate negatively so MIN_VALUE does not need a special case or overflow.
        int remaining = i > 0 ? -i : i;

        while (remaining <= -100) {
            final int quotient = remaining / 100;
            final int pair = (quotient * 100 - remaining) * 2;
            chars[--offset] = DECIMAL_PAIRS.charAt(pair + 1);
            chars[--offset] = DECIMAL_PAIRS.charAt(pair);
            remaining = quotient;
        }

        chars[--offset] = (char) ('0' - remaining % 10);

        if (remaining <= -10) {
            chars[--offset] = (char) ('0' - remaining / 10);
        }

        if (i < 0) {
            chars[--offset] = '-';
        }

        writeScalar(chars, offset, chars.length - offset);
    }

    /**
     * Writes a long value as a decimal string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write(1234567890L);   // "1234567890" is written
     * }</pre>
     *
     * @param lng the long value to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final long lng) throws IOException {
        if (lng > N.intStringCacheLow && lng < N.intStringCacheHigh) {
            write(N.intStringCache[(int) (lng - N.intStringCacheLow)]);
        } else {
            writeUncachedLong(lng);
        }
    }

    private void writeUncachedLong(final long lng) throws IOException {
        ensureOpen();
        final char[] chars = scalarBuffer();
        int offset = chars.length;
        long remaining = lng > 0 ? -lng : lng;

        while (remaining < Integer.MIN_VALUE) {
            final long quotient = remaining / 100;
            final int pair = (int) (quotient * 100 - remaining) * 2;
            chars[--offset] = DECIMAL_PAIRS.charAt(pair + 1);
            chars[--offset] = DECIMAL_PAIRS.charAt(pair);
            remaining = quotient;
        }

        int intRemaining = (int) remaining;
        while (intRemaining <= -100) {
            final int quotient = intRemaining / 100;
            final int pair = (quotient * 100 - intRemaining) * 2;
            chars[--offset] = DECIMAL_PAIRS.charAt(pair + 1);
            chars[--offset] = DECIMAL_PAIRS.charAt(pair);
            intRemaining = quotient;
        }

        chars[--offset] = (char) ('0' - intRemaining % 10);

        if (intRemaining <= -10) {
            chars[--offset] = (char) ('0' - intRemaining / 10);
        }

        if (lng < 0) {
            chars[--offset] = '-';
        }

        writeScalar(chars, offset, chars.length - offset);
    }

    final char[] scalarBuffer() {
        if (scalarBuffer == null) {
            scalarBuffer = new char[20]; // Long.MIN_VALUE, including its sign.
        }

        return scalarBuffer;
    }

    final void writeScalar(final char[] chars, final int offset, final int length) throws IOException {
        if (value == null && length > Objectory.BUFFER_SIZE - nextChar) {
            // Keep the existing flush timing and String callback for a scalar that bypasses the buffer.
            // In particular, never expose reusable scratch storage to an application-defined Writer.
            write(new String(chars, offset, length));
        } else {
            write(chars, offset, length);
        }
    }

    /**
     * Writes a float value as a decimal string.
     *
     * <p>The output format follows the same rules as {@link Float#toString(float)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write(3.14f);      // "3.14" is written
     * writer.write(1.0f/3.0f);  // "0.33333334" is written
     * }</pre>
     *
     * @param f the float value to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final float f) throws IOException {
        write(N.stringOf(f));
    }

    /**
     * Writes a double value as a decimal string.
     *
     * <p>The output format follows the same rules as {@link Double#toString(double)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write(3.14159);  // "3.14159" is written
     * writer.write(1.0/3.0);  // "0.3333333333333333" is written
     * }</pre>
     *
     * @param d the double value to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final double d) throws IOException {
        write(N.stringOf(d));
    }

    /**
     * Writes a {@link Date} using the default ISO-8601 UTC date format
     * ({@code yyyy-MM-dd'T'HH:mm:ss.SSS'Z'} when the argument is a {@code java.sql.Date},
     * {@code java.sql.Time}, or {@code java.sql.Timestamp}; {@code yyyy-MM-dd'T'HH:mm:ss'Z'}
     * otherwise). If {@code date} is {@code null}, the string {@code "null"} is written.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write(new Date());   // "2024-06-15T10:30:00Z" is written (example value)
     * writer.write((Date) null);  // "null" is written
     * }</pre>
     *
     * @param date the date to write; if {@code null}, {@code "null"} is written
     * @throws IllegalArgumentException if {@code date} is outside the Common Era year range {@code 0001} through
     *         {@code 9999} required by the default format
     * @throws UncheckedIOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final Date date) throws IllegalArgumentException, UncheckedIOException {
        Dates.formatTo(date, null, null, this);
    }

    /**
     * Writes a {@link Calendar} using the ISO zoned date-time default of {@link Dates#format(Calendar)}:
     * the calendar's own time zone, a fractional part when milliseconds are non-zero, the offset and the
     * zone ID (not the UTC {@code yyyy-MM-dd'T'HH:mm:ss'Z'} form used for a {@link Date}). If {@code c} is
     * {@code null}, the string {@code "null"} is written.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Calendar cal = Dates.createCalendar(1736917245123L, TimeZone.getTimeZone("Asia/Kolkata"));
     * writer.write(cal);              // "2025-01-15T10:30:45.123+05:30[Asia/Kolkata]" is written
     * writer.write((Calendar) null);  // "null" is written
     * }</pre>
     *
     * @param c the calendar to write; if {@code null}, {@code "null"} is written
     * @throws IllegalArgumentException if {@code c} is outside the Common Era year range {@code 0001} through
     *         {@code 9999} required by the default format, or its time zone carries rules no {@link java.time.ZoneId} can express
     * @throws UncheckedIOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final Calendar c) throws IllegalArgumentException, UncheckedIOException {
        Dates.formatTo(c, null, null, this);
    }

    /**
     * Writes an {@link XMLGregorianCalendar} using its XML Schema lexical representation, as
     * {@link Dates#format(XMLGregorianCalendar)} does: the civil fields, fractional-second scale and numeric
     * timezone are written exactly as held, and an undefined timezone stays absent (the value is not
     * converted to UTC). If {@code c} is {@code null}, the string {@code "null"} is written.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XMLGregorianCalendar xmlCal = DatatypeFactory.newInstance()
     *         .newXMLGregorianCalendar("2024-06-15T10:30:00Z");
     * writer.write(xmlCal);                        // "2024-06-15T10:30:00Z" is written
     * writer.write(DatatypeFactory.newInstance()
     *         .newXMLGregorianCalendar("2024-06-15T10:30:00.123+09:00"));  // "2024-06-15T10:30:00.123+09:00" is written
     * writer.write((XMLGregorianCalendar) null);                           // "null" is written
     * }</pre>
     *
     * @param c the XMLGregorianCalendar to write; if {@code null}, {@code "null"} is written
     * @throws IllegalStateException if the fields of {@code c} do not form a valid XML Schema built-in date/time type
     * @throws UncheckedIOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final XMLGregorianCalendar c) throws IllegalStateException, UncheckedIOException {
        Dates.formatTo(c, null, null, this);
    }

    /**
     * Writes a single character.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write('A');   // "A" is written
     * writer.write('\n');  // newline is written
     * }</pre>
     *
     * @param c the character to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    public void write(final char c) throws IOException {
        ensureOpen();

        if (value == null) {
            if (nextChar >= Objectory.BUFFER_SIZE) {
                flushBufferToWriter();
            }

            if (_cbuf == null) {
                _cbuf = Objectory.createCharArrayBuffer();
            }

            _cbuf[nextChar++] = c;
            destinationDirty = true;
        } else {
            if (count == value.length) {
                expandCapacity(count <= Integer.MAX_VALUE - 64 ? count + 64 : count + 1);
            }

            value[count++] = c;
        }
    }

    /**
     * Writes a string. If the string is {@code null}, "null" is written.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write("Hello");        // "Hello" is written
     * writer.write((String) null);  // "null" is written
     * }</pre>
     *
     * @param str the string to write
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    @Override
    public void write(final String str) throws IOException {
        if (str == null) {
            write(Strings.NULL_CHAR_ARRAY);
        } else {
            write(str, 0, str.length());
        }
    }

    /**
     * Writes a portion of a string. If {@code str} is {@code null}, the four characters
     * {@code "null"} are written and the range is applied to the resulting {@code "null"} string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write("Hello World", 6, 5);   // "World" is written
     * }</pre>
     *
     * @param str the string to write; if {@code null}, {@code "null"} is written
     * @param off the offset from which to start writing; bounds are checked against {@code str},
     *        or against the four-character string {@code "null"} when {@code str} is {@code null}
     * @param length the number of characters to write; bounds are checked against the same effective source string
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     * @throws IndexOutOfBoundsException if {@code off < 0}, {@code length < 0},
     *         or the requested range exceeds the effective source string
     */
    @Override
    public void write(final String str, final int off, final int length) throws IOException, IndexOutOfBoundsException {
        if (str == null) {
            write(Strings.NULL_CHAR_ARRAY, off, length);
        } else {
            writeNonNull(str, off, length);
        }
    }

    /**
     * Internal method to write a {@code non-null} string.
     *
     * @param str the string to write (must not be null)
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     * @throws NullPointerException if {@code str} is {@code null}
     */
    @Internal
    void writeNonNull(final String str) throws IOException, NullPointerException {
        ensureOpen();

        writeNonNull(str, 0, str.length());
    }

    /**
     * Internal method to write a portion of a {@code non-null} string.
     *
     * @param str the string to write; must not be {@code null}
     * @param off the offset from which to start writing; must be {@code >= 0} and {@code <= str.length()}
     * @param length the number of characters to write; must be {@code >= 0} and {@code <= str.length() - off}
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     * @throws NullPointerException if {@code str} is {@code null}
     * @throws IndexOutOfBoundsException if {@code off < 0}, {@code length < 0},
     *         {@code off > str.length()}, or {@code length > str.length() - off}
     */
    @Internal
    void writeNonNull(final String str, final int off, int length) throws IOException, NullPointerException, IndexOutOfBoundsException {
        ensureOpen();
        N.requireNonNull(str, cs.str);

        if ((off < 0) || (length < 0) || (off > str.length()) || (length > str.length() - off)) {
            throw new IndexOutOfBoundsException();
        } else if (length == 0) {
            return;
        }

        // write(InternalUtil.getCharsForReadOnly(str), off, len);

        if (value == null) {
            if (length > (Objectory.BUFFER_SIZE - nextChar)) {
                if (nextChar > 0) {
                    flushBufferToWriter();
                }

                out.write(str, off, length);
                destinationDirty = true;
            } else {
                if (_cbuf == null) {
                    _cbuf = Objectory.createCharArrayBuffer();
                }

                str.getChars(off, off + length, _cbuf, nextChar);
                nextChar += length;
                destinationDirty = true;
            }
        } else {
            if (length > (value.length - count)) {
                expandCapacity(count + length);
            }

            str.getChars(off, off + length, value, count);
            count += length;
        }
    }

    /**
     * Writes a character array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = {'H', 'e', 'l', 'l', 'o'};
     * writer.write(chars);   // "Hello" is written
     * }</pre>
     *
     * @param cbuf the character array to write; must not be {@code null}
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     * @throws NullPointerException if {@code cbuf} is {@code null}
     */
    @Override
    public void write(final char[] cbuf) throws IOException, NullPointerException {
        ensureOpen();

        final int len = cbuf.length;

        if (len == 0) {
            return;
        }

        if (value == null) {
            if (len > (Objectory.BUFFER_SIZE - nextChar)) {
                if (nextChar > 0) {
                    flushBufferToWriter();
                }

                out.write(cbuf, 0, len);
                destinationDirty = true;
            } else {
                if (_cbuf == null) {
                    _cbuf = Objectory.createCharArrayBuffer();
                }

                N.copy(cbuf, 0, _cbuf, nextChar, len);
                nextChar += len;
                destinationDirty = true;
            }
        } else {
            if (len > (value.length - count)) {
                expandCapacity(count + len);
            }

            N.copy(cbuf, 0, value, count, len);
            count += len;
        }
    }

    /**
     * Writes a portion of a character array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = {'H', 'e', 'l', 'l', 'o', ' ', 'W', 'o', 'r', 'l', 'd'};
     * writer.write(chars, 6, 5);   // "World" is written
     * }</pre>
     *
     * @param cbuf the character array; must not be {@code null}
     * @param off the offset from which to start writing; must be {@code >= 0} and {@code <= cbuf.length}
     * @param length the number of characters to write; must be {@code >= 0} and {@code <= cbuf.length - off}
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     * @throws NullPointerException if {@code cbuf} is {@code null}
     * @throws IndexOutOfBoundsException if {@code off < 0}, {@code length < 0},
     *         {@code off > cbuf.length}, or {@code length > cbuf.length - off}
     */
    @Override
    public void write(final char[] cbuf, final int off, int length) throws IOException, NullPointerException, IndexOutOfBoundsException {
        ensureOpen();
        N.requireNonNull(cbuf, cs.cbuf);

        if ((off < 0) || (length < 0) || (off > cbuf.length) || (length > cbuf.length - off)) {
            throw new IndexOutOfBoundsException();
        } else if (length == 0) {
            return;
        }

        if (value == null) {
            if (length > (Objectory.BUFFER_SIZE - nextChar)) {
                if (nextChar > 0) {
                    flushBufferToWriter();
                }

                out.write(cbuf, off, length);
                destinationDirty = true;
            } else {
                if (_cbuf == null) {
                    _cbuf = Objectory.createCharArrayBuffer();
                }

                N.copy(cbuf, off, _cbuf, nextChar, length);
                nextChar += length;
                destinationDirty = true;
            }
        } else {
            if (length > (value.length - count)) {
                expandCapacity(count + length);
            }

            N.copy(cbuf, off, value, count, length);
            count += length;
        }
    }

    /**
     * Writes a line separator.
     *
     * <p>This implementation always writes the Unix line separator ({@code "\n"}),
     * regardless of the underlying platform. This differs from
     * {@link java.io.BufferedWriter#newLine()}, which uses the platform's
     * {@code line.separator} system property.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write("Line 1");
     * writer.newLine();
     * writer.write("Line 2");
     * // Output on every platform: "Line 1\nLine 2"
     * }</pre>
     *
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    @Override
    public void newLine() throws IOException {
        write(IOUtil.LINE_SEPARATOR_UNIX);
    }

    /**
     * Appends the specified character sequence to this writer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.append("Hello").append(" ").append("World");
     * }</pre>
     *
     * @param csq the character sequence to append. If {@code null}, then
     *        the four characters "null" are appended
     * @return this writer
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    @Override
    public Writer append(final CharSequence csq) throws IOException { //NOSONAR
        ensureOpen();

        if (csq == null) {
            write(Strings.NULL_CHAR_ARRAY);
        } else if (csq instanceof String str) {
            writeNonNull(str);
        } else if (csq instanceof StringBuilder sb) {
            appendStringBuilder(sb, 0, sb.length());
        } else {
            writeNonNull(csq.toString());
        }

        return this;
    }

    /**
     * Appends a subsequence of the specified character sequence to this writer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.append("Hello World", 0, 5);   // "Hello" is appended
     * }</pre>
     *
     * @param csq the character sequence from which a subsequence will be appended.
     *        If {@code null}, then characters will be appended as if {@code csq}
     *        contained the four characters "null"
     * @param start the index of the first character in the subsequence
     * @param end the index of the character following the last character in the subsequence
     * @return this writer
     * @throws IOException if this writer is closed, checked before accessing {@code csq} or validating its range,
     *         or writing characters to the underlying writer fails
     * @throws IndexOutOfBoundsException if start or end are negative, start is greater
     *         than end, or end is greater than the effective sequence length (four when {@code csq} is null)
     */
    @Override
    public Writer append(final CharSequence csq, final int start, final int end) throws IOException, IndexOutOfBoundsException { //NOSONAR
        ensureOpen();

        if (csq == null) {
            if ((start < 0) || (end < 0) || (start > end) || (end > 4)) {
                throw new IndexOutOfBoundsException();
            }

            write(Strings.NULL_CHAR_ARRAY, start, end - start);
            return this;
        }

        if (csq instanceof String str) {
            if ((start < 0) || (end < 0) || (start > end) || (end > str.length())) {
                throw new IndexOutOfBoundsException();
            }

            writeNonNull(str, start, end - start);
            return this;
        }

        if (csq instanceof StringBuilder sb) {
            if ((start < 0) || (end < 0) || (start > end) || (end > sb.length())) {
                throw new IndexOutOfBoundsException();
            }

            appendStringBuilder(sb, start, end);
            return this;
        }

        return super.append(csq, start, end);
    }

    private void appendStringBuilder(final StringBuilder sb, final int start, final int end) throws IOException {
        final int len = end - start;

        if (len == 0) {
            return;
        }

        if (value != null) {
            if (len > (value.length - count)) {
                expandCapacity(count + len);
            }

            sb.getChars(start, end, value, count);
            count += len;
        } else if (len <= (Objectory.BUFFER_SIZE - nextChar)) {
            if (_cbuf == null) {
                _cbuf = Objectory.createCharArrayBuffer();
            }

            sb.getChars(start, end, _cbuf, nextChar);
            nextChar += len;
            destinationDirty = true;
        } else {
            writeNonNull(sb.substring(start, end));
        }
    }

    /**
     * Appends the specified character to this writer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.append('H').append('i').append('!');
     * }</pre>
     *
     * @param c the character to append
     * @return this writer
     * @throws IOException if this writer is closed, or writing characters to the underlying writer fails
     */
    @Override
    public Writer append(final char c) throws IOException { //NOSONAR
        write(c);

        return this;
    }

    /**
     * Writes the contents of the transient flush buffer ({@link #_cbuf}) to the
     * underlying {@code out} writer and resets the buffer position. This is a no-op
     * in internal buffer mode (when {@link #value} is non-{@code null}) and when the
     * flush buffer is empty. It is invoked automatically when the flush buffer becomes
     * full or cannot accommodate the next write.
     *
     * @throws IOException if writing the pending buffered characters to the underlying writer fails
     */
    void flushBufferToWriter() throws IOException {
        if (value == null) {
            if (nextChar == 0) {
                return;
            }

            out.write(_cbuf, 0, nextChar);

            nextChar = 0;
        }
    }

    /**
     * Flushes pending data to the underlying writer (for example an
     * {@code OutputStreamWriter} / StreamEncoder). Used by {@code Objectory.recycle}
     * so encoder-held bytes are not dropped when this instance is reset without
     * {@link #close()} or {@link #flush()}. If the destination has already been flushed
     * and no more data has been written, this method is a no-op.
     * @throws IOException if buffered content cannot be written or flushed to the destination.
     */
    void flushBufferToDestination() throws IOException {
        flushBufferToWriter();

        if (value == null && out != null && destinationDirty) {
            out.flush();
            destinationDirty = false;
        }
    }

    /**
     * Flushes the stream.
     *
     * <p>In external writer mode, any characters saved in the flush buffer are written
     * immediately to the underlying {@code out} writer, and that writer is then flushed.
     * In internal buffer mode (created via {@code BufferedWriter()}) there is no
     * underlying destination, so the accumulated content is retained and this method only
     * releases the transient flush buffer.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * writer.write("Important data");
     * writer.flush();   // data is flushed to the underlying stream
     * }</pre>
     *
     * @throws IOException if this writer is closed, or writing buffered characters or flushing the underlying writer fails
     */
    @Override
    public void flush() throws IOException {
        ensureOpen();

        flushBufferToWriter();

        if (value == null && out != null) {
            out.flush();
            destinationDirty = false;
        }

        Objectory.recycle(_cbuf);
        _cbuf = null;
        nextChar = 0;
        destinationDirty = false;
    }

    /**
     * Ensures the writer is open before an I/O operation.
     *
     * @throws IOException if the writer has been closed
     */
    void ensureOpen() throws IOException {
        if (isClosed) {
            throw new IOException("Stream closed");
        }
    }

    /**
     * Closes the stream, flushing it first.
     *
     * <p>Once the stream has been closed, further write() or flush() invocations
     * will cause an IOException to be thrown. Closing a previously closed stream
     * has no effect.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedWriter writer = new BufferedWriter(new FileWriter("file.txt"));
     * try {
     *     writer.write("Hello World");
     * } finally {
     *     writer.close();   // closes in finally block
     * }
     * }</pre>
     *
     * @throws IOException if writing buffered characters, flushing, or closing the underlying writer fails
     */
    @Override
    public void close() throws IOException {
        if (isClosed) {
            return;
        }

        try {
            // Always attempt to close the underlying writer even if flush() throws,
            // while preserving the original failure and suppressing close failures.
            Throwable exception = null;

            try {
                flush();
            } catch (final Throwable e) {
                exception = e;
            }

            try {
                if (out != null) {
                    out.close();
                }
            } catch (final Throwable e) {
                if (exception == null) {
                    exception = e;
                } else if (exception != e) {
                    // Avoid masking the original failure if the delegate rethrows the same
                    // Throwable instance from flush() and close().
                    exception.addSuppressed(e);
                }
            }

            if (exception instanceof IOException) {
                throw (IOException) exception;
            } else if (exception instanceof RuntimeException) {
                throw (RuntimeException) exception;
            } else if (exception instanceof Error) {
                throw (Error) exception;
            } else if (exception != null) {
                throw new IOException(exception);
            }
        } finally {
            _reset();
            isClosed = true;
        }
    }

    /**
     * Returns the contents of the internal buffer as a string.
     *
     * <p>For writers in internal buffer mode (created via {@code BufferedWriter()}),
     * this returns all content written so far without flushing.
     * For writers backed by an underlying output stream or writer, the flush buffer
     * is first flushed to the underlying writer and then {@code out.toString()} is
     * returned; the usefulness of that result depends on the underlying writer's own
     * {@code toString()} implementation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedWriter writer = new BufferedWriter();
     * writer.write("Hello ");
     * writer.write("World");
     * String result = writer.toString();   // "Hello World"
     * }</pre>
     *
     * @return the string representation of the written content
     * @throws UncheckedIOException if this writer has been closed (in either mode), or writing or flushing buffered characters to the underlying writer fails
     */
    @Override
    public String toString() throws UncheckedIOException {
        if (value == null) {
            try {
                flush();
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }

            return out.toString();
        } else {
            return String.valueOf(value, 0, count);
        }
    }

    /**
     * Reinitializes this writer for internal buffer mode, replacing any previous
     * state. Any previously held internal or flush buffers are recycled, and a
     * fresh internal character buffer is allocated. This allows reusing the same
     * writer instance without creating a new object.
     * If this writer currently has an external destination, close it before calling
     * this method; reinitialization does not flush or close the previous destination.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedWriter writer = new BufferedWriter();
     * writer.write("First use");
     * System.out.println(writer.toString());   // "First use"
     *
     * writer.reinit();
     * writer.write("Second use");
     * System.out.println(writer.toString());   // "Second use"
     * }</pre>
     *
     */
    void reinit() {
        isClosed = false;
        Objectory.recycle(_cbuf);
        _cbuf = null;
        nextChar = 0;
        destinationDirty = false;

        Objectory.recycle(value);
        value = Objectory.createCharArrayBuffer();
        count = 0;
        out = null;
        lock = this;
    }

    /**
     * Reinitializes this writer to write to the specified {@link OutputStream},
     * replacing any previous state. The stream is wrapped in a UTF-8
     * {@link java.io.OutputStreamWriter}. Any previously held buffers are recycled.
     * This allows reusing the same writer instance with a different output stream.
     * The previous destination, if any, is not flushed or closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedWriter writer = new BufferedWriter();
     * try {
     *     writer.write("Buffered text");
     *     String firstResult = writer.toString();
     *     writer.reinit(new FileOutputStream("second.txt"));
     *     writer.write("Second file");
     * } finally {
     *     writer.close();   // flushes and closes second.txt
     * }
     * }</pre>
     *
     * @param os the new OutputStream to write to; must not be {@code null}
     * @throws IllegalArgumentException if {@code os} is {@code null}
     */
    void reinit(final OutputStream os) throws IllegalArgumentException {
        reinit(IOUtil.newOutputStreamWriter(os)); // NOSONAR
    }

    /**
     * Reinitializes this writer to write to the specified {@link Writer},
     * replacing any previous state. Any previously held internal buffers are
     * recycled. This allows reusing the same writer instance with a different
     * underlying writer.
     * The previous destination, if any, is not flushed or closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedWriter writer = new BufferedWriter(new FileWriter("first.txt"));
     * try {
     *     writer.write("First content");
     * } finally {
     *     writer.close();
     * }
     *
     * writer.reinit(new FileWriter("second.txt"));
     * try {
     *     writer.write("Second content");
     * } finally {
     *     writer.close();
     * }
     * }</pre>
     *
     * @param writer the new Writer to write to; must not be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}
     */
    void reinit(final Writer writer) throws NullPointerException {
        N.requireNonNull(writer, cs.writer);

        isClosed = false;
        Objectory.recycle(_cbuf);
        _cbuf = null;
        nextChar = 0;
        destinationDirty = false;

        Objectory.recycle(value);
        value = null;
        count = 0;
        out = writer;
        lock = writer;
    }

    /**
     * Releases and recycles both the internal buffer and the transient flush buffer, clears
     * all writer state, and marks this writer closed until reinitialized via one of the
     * {@code reinit} methods. Nothing is flushed and no underlying writer is closed.
     */
    void _reset() { //NOSONAR
        Objectory.recycle(_cbuf);
        _cbuf = null;
        nextChar = 0;
        destinationDirty = false;

        Objectory.recycle(value);
        value = null;
        count = 0;

        out = null;
        lock = null;
        isClosed = true;
    }

    /**
     * Expands the capacity of the internal buffer to ensure it can hold
     * at least the specified minimum capacity.
     *
     * @param minimumCapacity the desired minimum capacity
     * @throws OutOfMemoryError if {@code minimumCapacity} is negative, i.e. the required capacity has overflowed
     *         {@code int}, or if the new buffer cannot be allocated
     */
    void expandCapacity(final int minimumCapacity) throws OutOfMemoryError {
        if (minimumCapacity < 0) { // overflow
            throw new OutOfMemoryError();
        }

        final int maxArraySize = Integer.MAX_VALUE - 8;
        // Use long arithmetic so doubling a buffer > Integer.MAX_VALUE / 2 cannot wrap signed int subtraction.
        long newCapacity = ((long) value.length << 1) + 2;

        if (newCapacity < minimumCapacity) {
            newCapacity = minimumCapacity;
        }

        if (newCapacity > maxArraySize) {
            newCapacity = minimumCapacity > maxArraySize ? minimumCapacity : maxArraySize;
        }

        final char[] tmp = Arrays.copyOf(value, (int) newCapacity);

        Objectory.recycle(value);

        value = tmp;
    }

    /**
     * A dummy Writer implementation passed to the superclass constructor as a placeholder in every mode
     * (internal buffer, {@code Writer} and {@code OutputStream}); see {@link BufferedWriter#DUMMY_WRITER}.
     */
    static final class DummyWriter extends Writer {
        /**
         * Creates the placeholder writer. Every I/O method of the created instance
         * throws {@link UnsupportedOperationException}.
         */
        DummyWriter() {
        }

        /**
         * @throws UnsupportedOperationException always; this sentinel writer does not support I/O operations.
         */
        @Override
        public void write(final char[] cbuf, final int off, final int length) throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * @throws UnsupportedOperationException always; this sentinel writer does not support I/O operations.
         */
        @Override
        public void flush() throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }

        /**
         * @throws UnsupportedOperationException always; this sentinel writer does not support I/O operations.
         */
        @Override
        public void close() throws UnsupportedOperationException {
            throw new UnsupportedOperationException();
        }
    }
}
