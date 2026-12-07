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
import java.math.BigDecimal;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;

/**
 * A stream-based JSON reader that reads from a {@link Reader} source.
 * Extends {@link JsonStringReader} to support reading JSON data from character streams by
 * incrementally refilling the read buffer as input is consumed.
 *
 * <p>This is an internal class and is not thread-safe; instances must not be shared across threads.</p>
 */
class JsonStreamReader extends JsonStringReader {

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
        super(checkReadBuffer(rbuf), 0, 0, checkTokenBuffer(cbuf), checkReader(reader));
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
     * try (Reader reader = new FileReader("data.json")) {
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
     * @param cbuf the character buffer for token processing (recommended size: 8192 or larger;
     *        an empty buffer is supported and grows on demand)
     * @return a {@code JsonReader} instance configured for streaming JSON parsing
     * @throws IllegalArgumentException if {@code reader} or either buffer is {@code null}, or if {@code rbuf} is
     *         empty.
     */
    public static JsonReader parse(final Reader reader, final char[] rbuf, final char[] cbuf) throws IllegalArgumentException {

        return new JsonStreamReader(reader, rbuf, cbuf);
    }

    /**
     * Reads and returns the next token identifier from the JSON input.
     * This method advances the reader position and identifies the next
     * structural token or value in the JSON stream.
     *
     * <p>The method handles:</p>
     * <ul>
     *   <li>Quoted strings (double and single quotes)</li>
     *   <li>Numbers (integers and decimals)</li>
     *   <li>Boolean values (true/false)</li>
     *   <li>Null values</li>
     *   <li>Structural tokens (braces, brackets, colons, commas)</li>
     * </ul>
     *
     * @param nextTokenValueType the expected type of the next token value
     * @return the token identifier, or -1 if no next token is found
     * @throws UncheckedIOException if reading from the underlying character stream fails
     * @throws ParsingException if a quoted string is unterminated, an escape sequence is malformed, or unquoted token text contains unexpected whitespace
     */
    @Override
    public int nextToken(final Type<?> nextTokenValueType) throws UncheckedIOException, ParsingException {
        lastEvent = nextEvent;

        text = null;
        numValue = null;
        nextChar = 0;
        whitespaceAfterText = false;
        startIndexForText = strBeginIndex;

        // The previous token is complete. Reset its range before refilling so a token ending exactly
        // at a buffer boundary does not cause a needless copy into, or enlargement of, the scratch buffer.
        if (strBeginIndex >= strEndIndex) {
            refill();
        }

        if (nextEvent == START_DOUBLE_QUOTE || nextEvent == START_SINGLE_QUOTE) {
            final char quoteChar = nextEvent == START_DOUBLE_QUOTE ? SK._DOUBLE_QUOTE : SK._SINGLE_QUOTE;

            for (int ch = 0; strBeginIndex < strEndIndex;) {
                ch = strValue[strBeginIndex++];

                if (ch == quoteChar) {
                    endIndexForText = strBeginIndex - 1;
                    nextEvent = quoteChar == SK._DOUBLE_QUOTE ? END_DOUBLE_QUOTE : END_SINGLE_QUOTE;

                    return nextEvent;
                }

                if (nextChar > 0) {
                    if (nextChar >= cbufLen) {
                        enlargeCharBuffer();
                    }

                    cbuf[nextChar++] = (ch == SK._BACKSLASH) ? readEscapeCharacter() : (char) ch;
                } else {
                    if (ch == SK._BACKSLASH) {
                        saveToBuffer();

                        // strStart++;
                        cbuf[nextChar++] = readEscapeCharacter();
                    }
                }

                if (strBeginIndex >= strEndIndex) {
                    refill();
                }
            }

            // Reached end of input (after refill) while still inside a quoted string.
            throw new ParsingException("Unterminated string");
        } else {
            for (int ch = 0; strBeginIndex < strEndIndex;) {
                ch = strValue[strBeginIndex++];

                if (ch < 128 && (nextEvent = charEvents[ch]) > 0) {
                    if (nextEvent < 32) { //
                        endIndexForText = strBeginIndex - 1;

                        return nextEvent;
                    }

                    saveChar(ch);

                    if (nextChar == 0 && strBeginIndex - startIndexForText == 1) {
                        boolean isNumber = false;

                        if (nextEvent == 'f') { // false
                            if (matchLiteralChar('a') && matchLiteralChar('l') && matchLiteralChar('s') && matchLiteralChar('e')) {
                                text = FALSE;
                            }
                        } else if (nextEvent == 't') { // true
                            if (matchLiteralChar('r') && matchLiteralChar('u') && matchLiteralChar('e')) {
                                text = TRUE;
                            }
                        } else if (nextEvent == 'n') { // null
                            if (matchLiteralChar('u') && matchLiteralChar('l') && matchLiteralChar('l')) { //NOSONAR
                                text = NULL;
                            }
                        } else if ((nextEvent >= '0' && nextEvent <= '9') || nextEvent == '-' || nextEvent == '+') { // number.
                            isNumber = true;
                            readNumber(ch, nextTokenValueType);
                            //    } else if (nextEvent == 'F') { // "False", "FALSE" // possible? TODO
                            //    } else if (nextEvent == 'T') { // "True", "TRUE" // possible? TODO
                            //    } else if (nextEvent == 'N') { // "Null", "NULL" // possible? TODO
                        }

                        if (isNumber) {
                            // done in readNumber...
                        } else {
                            if (strBeginIndex >= strEndIndex) {
                                refill();
                            }

                            while (strBeginIndex < strEndIndex) {
                                ch = strValue[strBeginIndex++];

                                if (ch < 128) {
                                    nextEvent = charEvents[ch];

                                    if (nextEvent > 0 && nextEvent < 32) {
                                        endIndexForText = strBeginIndex - 1;
                                        return nextEvent;
                                    }
                                }

                                if (saveChar(ch) > 32) {
                                    text = null;
                                }

                                if (strBeginIndex >= strEndIndex) {
                                    refill();
                                }
                            }

                            endIndexForText = strBeginIndex;
                            nextEvent = -1;
                        }

                        return nextEvent;
                    }
                } else {
                    saveChar(ch);
                }

                if (strBeginIndex >= strEndIndex) {
                    refill();
                }
            }
        }

        endIndexForText = strBeginIndex;
        nextEvent = -1;

        return nextEvent;
    }

    /**
     * @throws UncheckedIOException if reading more input while scanning the number fails
     * @throws ParsingException if token text has an invalid escape or unexpected whitespace, or its character buffer cannot grow
     */
    @Override
    protected void readNumber(final int firstChar, final Type<?> nextTokenValueType) throws UncheckedIOException, ParsingException {
        if (strBeginIndex >= strEndIndex) {
            refill();
        }

        final boolean negative = firstChar == '-';
        long ret = firstChar == '-' || firstChar == '+' ? 0 : (firstChar - '0');
        boolean hasDigit = firstChar >= '0' && firstChar <= '9';

        int pointPosition = -1;
        int digitCount = ret == 0 ? 0 : 1;
        int ch = 0;
        int typeFlag = 0;

        while ((ch = nextChar()) >= 0) {
            if (ch >= '0' && ch <= '9') {
                hasDigit = true;
                if (digitCount < MAX_PARSABLE_NUM_LEN || (digitCount == MAX_PARSABLE_NUM_LEN && ret <= (Long.MAX_VALUE - (ch - '0')) / 10)) {
                    ret = ret * 10 + (ch - '0');

                    if (ret > 0 || pointPosition > 0) {
                        digitCount++;
                    }
                } else {
                    digitCount += 2; // So digitCount will > MAX_PARSABLE_NUM_LEN + 1 to skip the result.
                }
            } else if (ch == '.' && pointPosition < 0) {
                if (digitCount == 0) {
                    digitCount = 1;
                }

                pointPosition = digitCount;
            } else {
                do {
                    if (ch < 128) {
                        nextEvent = charEvents[ch];

                        if (nextEvent > 0 && nextEvent < 32) {
                            break;
                        }
                    } else {
                        nextEvent = 0;
                    }

                    ch = saveChar(ch);

                    // See JsonStringReader.readNumber: charEvents has no entry for L/D, so the
                    // nextEvent>0 guard previously made the type-flag branch dead for `123L` etc.
                    if (typeFlag == 0 && (ch == 'l' || ch == 'L' || ch == 'f' || ch == 'F' || ch == 'd' || ch == 'D')) {
                        typeFlag = ch;
                    } else if (ch > 32) { // ignore <= 32 whitespace chars.
                        digitCount = -1; // TODO can't parse here. leave it Numbers.createNumber(...).
                    }
                } while ((ch = nextChar()) >= 0);

                break;
            }
            // why need this? For example, "1233993E323" or "8888..." (a very long big integer with 100_000 digits, longer than buffer size),
            // what will happen to prefix "1233993" before "E"? They won't be saved if nextChar > 0
            if (nextChar > 0) {
                // saveChar(ch);

                // for better performance
                if (nextChar >= cbufLen) {
                    enlargeCharBuffer();
                }

                cbuf[nextChar++] = (char) ch;
            }
        }

        if (nextEvent > 0 && nextEvent < 32) {
            endIndexForText = strBeginIndex - 1;
        } else {
            endIndexForText = strBeginIndex;
            nextEvent = -1;
        }

        // The decimal fast path divides (double) ret by a power of ten, which is only correctly
        // rounded when ret converts to double exactly (<= 2^53): 17+-digit mantissas (e.g.
        // Double.toString output) would mis-parse by 1 ulp, and "-0"/"-0.0" cannot survive the long
        // negation - both must fall back to the exact parser. hasDigit distinguishes real integral
        // zeros ("0", "0L", "0f", "0d", which keep digitCount == 0) from bare "-"/"+" tokens.
        final boolean exactDecimalFastPath = ret <= (1L << 53);

        if (hasDigit && digitCount >= 0 && digitCount <= MAX_PARSABLE_NUM_LEN + 1 && pointPosition != digitCount && !(negative && ret == 0)
                && (pointPosition <= 0 || exactDecimalFastPath)) {
            if (negative) {
                ret = -ret;
            }

            if ((nextTokenValueType != null && nextTokenValueType.isNumber()) || typeFlag > 0) {
                if (pointPosition > 0) {
                    if ((nextTokenValueType != null && nextTokenValueType.isFloat()) || typeFlag == 'f' || typeFlag == 'F') {
                        // Round the exact decimal once, avoiding a double-to-float midpoint rounding error.
                        numValue = BigDecimal.valueOf(ret, digitCount - pointPosition).floatValue();
                    } else { // ignore 'l' or 'L' if it's specified.
                        numValue = ((double) ret) / POWERS_OF_TEN[digitCount - pointPosition];
                    }
                } else if ((nextTokenValueType != null && nextTokenValueType.isFloat()) || typeFlag == 'f' || typeFlag == 'F') {
                    numValue = (float) ret;
                } else if ((nextTokenValueType != null && nextTokenValueType.isDouble()) || typeFlag == 'd' || typeFlag == 'D') {
                    numValue = (double) ret;
                } else {
                    // Match JsonStringReader: keep number-hinted integral tokens cached as Long so readValue(Type)
                    // behaves identically across both readers (built-in int/Integer slots narrow in readValue).
                    numValue = ret;
                }
            } else {
                if (pointPosition > 0) {
                    numValue = ((double) ret) / POWERS_OF_TEN[digitCount - pointPosition];
                } else if (ret >= Integer.MIN_VALUE && ret <= Integer.MAX_VALUE) {
                    numValue = (int) ret;
                } else {
                    numValue = ret;
                }
            }
        }
        //    else { // for debug
        //        logger.warn("#######: " + getText());
        //        System.out.println("#######: " + getText());
        //    }
    }

    /**
     * @throws UncheckedIOException if reading more input while resolving an escape fails
     * @throws ParsingException if an escape is malformed, non-whitespace follows whitespace within an unquoted value, or the token buffer cannot grow
     */
    @Override
    protected int saveChar(final int ch) throws UncheckedIOException, ParsingException {
        if (ch < 0) {
            return ch;
        }

        return super.saveChar(ch);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Tops the read buffer up first, so a literal split across two reads is still matched (the already
     * consumed prefix is copied into {@code cbuf} by {@link #refill()}). {@code nextChar()} cannot be used
     * here because it consumes the character before it can be classified.</p>
     * @throws UncheckedIOException if reading more input to match the literal or resolve an escape fails
     * @throws ParsingException if the consumed character starts an invalid escape, follows whitespace within an unquoted value, or requires a token
     *         buffer that cannot grow
     */
    @Override
    protected boolean matchLiteralChar(final char expected) throws UncheckedIOException, ParsingException {
        if (strBeginIndex >= strEndIndex) {
            refill();
        }

        return super.matchLiteralChar(expected);
    }

    /**
     * Reads the next character from the input source, refilling the buffer if necessary.
     *
     * @return the next character, or {@code -1} if the end of the input is reached
     * @throws ParsingException if the pending token text must be copied into the token buffer before refilling and that buffer cannot
     *         grow
     * @throws UncheckedIOException if refilling the input buffer from the underlying reader fails
     */
    protected int nextChar() throws ParsingException, UncheckedIOException {
        if (strBeginIndex >= strEndIndex) {
            refill();
        }

        if (strBeginIndex >= strEndIndex) {
            return -1;
        }

        return strValue[strBeginIndex++];
    }

    /**
     * @throws UncheckedIOException if refilling the input buffer from the underlying reader fails
     * @throws ParsingException if an escape sequence is incomplete or a Unicode escape does not contain four hexadecimal digits
     */
    @Override
    protected char readEscapeCharacter() throws UncheckedIOException, ParsingException {
        if (strBeginIndex >= strEndIndex) {
            refillWithinEscape();
            if (strBeginIndex >= strEndIndex) {
                throw new ParsingException("Incomplete escape sequence at end of input");
            }
        }

        final int escaped = strValue[strBeginIndex++];

        switch (escaped) {
            case 'u':

                // Equivalent to Integer.parseInt(stringPool.get(buffer, pos,
                // 4), 16);
                char result = 0;

                for (int i = 0, c = 0; i < 4; i++) {
                    if (strBeginIndex >= strEndIndex) {
                        refillWithinEscape();
                        if (strBeginIndex >= strEndIndex) {
                            throw new ParsingException("Incomplete unicode escape sequence: expected 4 hex digits");
                        }
                    }

                    c = strValue[strBeginIndex++];

                    result <<= 4;

                    if ((c >= '0') && (c <= '9')) {
                        result += (char) (c - '0');
                    } else if ((c >= 'a') && (c <= 'f')) {
                        result += (char) (c - 'a' + 10);
                    } else if ((c >= 'A') && (c <= 'F')) {
                        result += (char) (c - 'A' + 10);
                    } else {
                        throw new ParsingException("Number format exception: invalid hex digit '" + (char) c + "' in unicode escape sequence");
                    }
                }

                return result;

            case 't':
                return '\t';

            case 'b':
                return '\b';

            case 'n':
                return '\n';

            case 'r':
                return '\r';

            case 'f':
                return '\f';

            // // fall-through
            // case '\'':
            // case '"':
            // case '\\':
            default:
                return (char) escaped;
        }
    }

    /**
     * Refills the read buffer while an escape sequence is being decoded.
     *
     * <p>Every caller of {@link #readEscapeCharacter()} has already moved the text that precedes the backslash
     * into {@code cbuf} (via {@code saveToBuffer()}) or is in buffered mode. When an unquoted token starts with
     * the escape, that text is empty and {@code nextChar} is still {@code 0}, so a plain {@link #refill()} would
     * treat the partially consumed escape (for example the raw characters <code>&#92;u00</code>) as pending
     * zero-copy token text and copy it into {@code cbuf} in front of the decoded character: the unquoted token
     * <code>&#92;u0041</code> split by a buffer boundary read as <code>&#92;u00A</code> instead of {@code A}, or
     * overran {@code cbuf}. The consumed escape characters are therefore dropped from the pending range before
     * refilling. (A quoted string is not affected: its caller advances {@code nextChar} before decoding.)</p>
     *
     * @throws ParsingException if the pending token text must be copied into the token buffer and that buffer cannot grow
     * @throws UncheckedIOException if refilling the input buffer from the underlying reader fails
     */
    private void refillWithinEscape() throws ParsingException, UncheckedIOException {
        if (nextChar == 0) {
            startIndexForText = strBeginIndex;
        }

        refill();
    }

    /**
     * Refills the internal read buffer from the underlying reader.
     *
     * <p>Any pending zero-copy text (the range {@code [startIndexForText, strBeginIndex)}) is
     * copied into {@code cbuf} first, so a token split across two reads is still contiguous.
     * When there is no pending text and the read returns nothing (end of input), the text range
     * is left as it is: it stays empty, so {@link #hasText()} is {@code false} at EOF.</p>
     *
     * @throws ParsingException if the pending token text must be copied into the token buffer and that buffer cannot grow
     * @throws UncheckedIOException if refilling the input buffer from the underlying reader fails
     */
    protected void refill() throws ParsingException, UncheckedIOException {
        if (strBeginIndex >= strEndIndex) {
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
                // A positive short read is immediately usable. Filling the whole buffer here can
                // block a lazy stream even though a complete value has already arrived.
                int n = reader.read(strValue, 0, strValue.length);

                if (n == 0) {
                    // Match the previous helper's bounded retry for a non-progressing Reader.
                    n = reader.read(strValue, 0, strValue.length);
                }

                if (n > 0) {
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
    }
}
