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
import java.math.BigInteger;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.BigDecimalType;
import com.landawn.abacus.type.BigIntegerType;
import com.landawn.abacus.type.DoubleType;
import com.landawn.abacus.type.FloatType;
import com.landawn.abacus.type.IntegerType;
import com.landawn.abacus.type.JdkOptionalDoubleType;
import com.landawn.abacus.type.JdkOptionalIntType;
import com.landawn.abacus.type.JdkOptionalLongType;
import com.landawn.abacus.type.LongType;
import com.landawn.abacus.type.OptionalByteType;
import com.landawn.abacus.type.OptionalDoubleType;
import com.landawn.abacus.type.OptionalFloatType;
import com.landawn.abacus.type.OptionalIntType;
import com.landawn.abacus.type.OptionalLongType;
import com.landawn.abacus.type.OptionalShortType;
import com.landawn.abacus.type.PrimitiveDoubleType;
import com.landawn.abacus.type.PrimitiveFloatType;
import com.landawn.abacus.type.PrimitiveIntType;
import com.landawn.abacus.type.PrimitiveLongType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * Internal implementation of {@link JsonReader} for parsing JSON from string sources.
 * This class provides efficient JSON parsing by working directly with character arrays
 * and minimizing object allocation during parsing.
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Efficient character buffer management</li>
 *   <li>Direct number parsing without intermediate string creation</li>
 *   <li>Support for escape character handling</li>
 *   <li>Optimized parsing of common JSON values ({@code true}, {@code false}, {@code null})</li>
 * </ul>
 *
 * <p>This is an internal class and should not be used directly by application code.
 * Instances are not thread-safe and must not be shared across threads.</p>
 */
class JsonStringReader extends AbstractJsonReader {
    /** The underlying reader, if any. */
    final Reader reader;

    /** The source character array. */
    final char[] strValue;

    /** The end index of the string content. */
    int strEndIndex = 0;

    /** The current beginning index for parsing. */
    int strBeginIndex = 0;

    /** The starting index for the current text token. */
    int startIndexForText = 0;

    /** The ending index for the current text token. */
    int endIndexForText = 0;

    /** The internal character buffer for escape handling and token building. */
    char[] cbuf;

    /** The length of the internal character buffer. */
    int cbufLen = 0;

    /** The last parsed token. */
    int lastEvent = -1;

    /** The next token to be processed. */
    int nextEvent = -1;

    /** The next character position in {@code cbuf}. */
    int nextChar = 0;

    /** Whether whitespace has terminated the current unquoted value. */
    boolean whitespaceAfterText = false;

    /** The string representation of the current token. */
    String text = null;

    /** The numeric representation of the current token. */
    Number numValue = null;

    /**
     * Constructs a new {@code JsonStringReader} with the specified string and buffer.
     *
     * @param str the JSON string to parse
     * @param cbuf the character buffer to use for parsing
     * @throws IllegalArgumentException if {@code str} or {@code cbuf} is {@code null}.
     */
    JsonStringReader(final String str, final char[] cbuf) throws IllegalArgumentException {
        this(N.checkArgNotNull(str, cs.str), 0, str.length(), cbuf);
    }

    /**
     * Constructs a new {@code JsonStringReader} with the specified string range and buffer.
     *
     * @param str the JSON string to parse; {@code null} is treated as an empty string
     * @param beginIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @param cbuf the character buffer to use for parsing
     * @throws IllegalArgumentException if the requested string range is invalid, or {@code cbuf} is {@code null}.
     */
    JsonStringReader(final String str, final int beginIndex, final int toIndex, final char[] cbuf) throws IllegalArgumentException {
        this(copyRange(str, beginIndex, toIndex), 0, toIndex - beginIndex, cbuf, null);
    }

    private static char[] copyRange(final String str, final int beginIndex, final int toIndex) {
        final int length = str == null ? 0 : str.length();
        if (beginIndex < 0 || toIndex < beginIndex || toIndex > length) {
            throw new IllegalArgumentException("Invalid beginIndex or toIndex: " + beginIndex + ", " + toIndex);
        }

        if (toIndex == beginIndex) {
            return N.EMPTY_CHAR_ARRAY;
        }

        final char[] result = new char[toIndex - beginIndex];
        str.getChars(beginIndex, toIndex, result, 0);
        return result;
    }

    /**
     * Constructs a new {@code JsonStringReader} with the specified character array range, buffer, and reader.
     *
     * @param strValue the character array to parse
     * @param beginIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @param cbuf the character buffer to use for parsing
     * @param reader the underlying reader (may be {@code null})
     * @throws IllegalArgumentException if {@code strValue} is {@code null}, {@code beginIndex} or {@code toIndex} is negative,
     *         {@code toIndex} is less than {@code beginIndex}, either index exceeds {@code strValue.length},
     *         or {@code cbuf} is {@code null}.
     */
    JsonStringReader(final char[] strValue, final int beginIndex, final int toIndex, final char[] cbuf, final Reader reader) throws IllegalArgumentException {
        N.checkArgNotNull(strValue, cs.strValue);

        if (beginIndex < 0 || toIndex < 0 || toIndex < beginIndex || beginIndex > strValue.length || toIndex > strValue.length) {
            throw new IllegalArgumentException("Invalid beginIndex or toIndex: " + beginIndex + ", " + toIndex);
        }

        N.checkArgNotNull(cbuf, cs.cbuf);

        this.reader = reader;

        this.strValue = strValue;
        strBeginIndex = beginIndex;
        strEndIndex = toIndex;
        startIndexForText = beginIndex;
        endIndexForText = beginIndex;
        // A refill overwrites the input buffer. Keep a split token in independent storage.
        this.cbuf = cbuf == strValue ? N.EMPTY_CHAR_ARRAY : cbuf;
        cbufLen = this.cbuf.length;
    }

    /**
     * Creates a {@code JsonReader} for parsing the given JSON string.
     * This factory method creates an optimized reader for string sources.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"name\":\"John\"}";
     * JsonReader reader = JsonStringReader.parse(json, new char[256]);
     * }</pre>
     *
     * @param str the JSON string to parse
     * @param cbuf the character buffer to use for parsing
     * @return a new {@code JsonReader} instance
     * @throws IllegalArgumentException if {@code str} or {@code cbuf} is {@code null}.
     */
    public static JsonReader parse(final String str, final char[] cbuf) throws IllegalArgumentException {
        return new JsonStringReader(str, cbuf);
    }

    /**
     * Creates a {@code JsonReader} for parsing a substring of the given JSON string.
     * This allows parsing a portion of a larger string without creating a substring.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "prefix{\"name\":\"John\"}suffix";
     * JsonReader reader = JsonStringReader.parse(json, 6, json.length() - 6, new char[256]);
     * }</pre>
     *
     * @param str the JSON string; {@code null} is treated as an empty string
     * @param beginIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @param cbuf the character buffer to use for parsing
     * @return a new {@code JsonReader} instance
     * @throws IllegalArgumentException if the requested string range is invalid, or {@code cbuf} is {@code null}.
     */
    public static JsonReader parse(final String str, final int beginIndex, final int toIndex, final char[] cbuf) throws IllegalArgumentException {
        return new JsonStringReader(str, beginIndex, toIndex, cbuf);
    }

    /**
     * Returns the token identifier from one step before the most recent {@code nextToken} call
     * (i.e. one token earlier in the stream than the current one).
     *
     * @return the prior token identifier, or {@code -1} if no prior token has been read
     */
    @Override
    public int lastToken() {
        return lastEvent;
    }

    /**
     * Reads and returns the next token from the JSON input.
     * This method advances the reader position and identifies the next
     * structural token or value in the JSON stream.
     *
     * <p>The method handles:</p>
     * <ul>
     *   <li>Quoted strings (double and single quotes)</li>
     *   <li>Numbers (integers and decimals)</li>
     *   <li>Boolean values ({@code true}/{@code false})</li>
     *   <li>{@code null} values</li>
     *   <li>Structural tokens (braces, brackets, colons, commas)</li>
     * </ul>
     *
     * @param nextTokenValueType the expected type of the next token value
     * @return the token identifier, or {@code -1} if no next token is found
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

        if (nextEvent == START_DOUBLE_QUOTE || nextEvent == START_SINGLE_QUOTE) {
            final char quoteChar = nextEvent == START_DOUBLE_QUOTE ? SK._DOUBLE_QUOTE : SK._SINGLE_QUOTE;

            while (hasInput()) {
                final char ch = strValue[strBeginIndex++];

                if (ch == quoteChar) {
                    endIndexForText = strBeginIndex - 1;
                    nextEvent = quoteChar == SK._DOUBLE_QUOTE ? END_DOUBLE_QUOTE : END_SINGLE_QUOTE;

                    return nextEvent;
                }

                if (nextChar > 0) {
                    if (nextChar >= cbufLen) {
                        enlargeCharBuffer();
                    }

                    cbuf[nextChar++] = ch == SK._BACKSLASH ? readEscapeCharacter() : ch;
                } else if (ch == SK._BACKSLASH) {
                    saveToBuffer();
                    cbuf[nextChar++] = readEscapeCharacter();
                }
            }

            // Reached end of input while still inside a quoted string.
            throw new ParsingException("Unterminated string");
        }

        while (hasInput()) {
            final char ch = strValue[strBeginIndex++];
            final int event = ch < charEvents.length ? charEvents[ch] : UNDEFINED;
            if (event > 0 && event < 32) {
                endIndexForText = strBeginIndex - 1;
                nextEvent = event;
                return nextEvent;
            }

            final int decoded = saveChar(ch);
            if (event > 0 && nextChar == 0 && strBeginIndex - startIndexForText == 1) {
                if ((event >= '0' && event <= '9') || event == '-' || event == '+') {
                    // A number at EOF has no delimiter to replace the previous structural event.
                    nextEvent = event;
                    readNumber(ch, nextTokenValueType);
                    return nextEvent;
                }

                if (event == 'f' && matchLiteralChar('a') && matchLiteralChar('l') && matchLiteralChar('s') && matchLiteralChar('e')) {
                    text = FALSE;
                } else if (event == 't' && matchLiteralChar('r') && matchLiteralChar('u') && matchLiteralChar('e')) {
                    text = TRUE;
                } else if (event == 'n' && matchLiteralChar('u') && matchLiteralChar('l') && matchLiteralChar('l')) {
                    text = NULL;
                }
            } else if (decoded > 32) {
                text = null; // A longer token such as "trueValue" is not the literal prefix.
            }
        }

        endIndexForText = strBeginIndex;
        nextEvent = EOF;
        return nextEvent;
    }

    private boolean hasInput() {
        return strBeginIndex < strEndIndex || refill();
    }

    /**
     * Called at a buffer boundary. A string has no further chunks. A stream reader
     * preserves pending text before replacing the current input buffer.
     *
     * @return whether any more characters are available
     * @throws ParsingException if an input chunk or the pending token cannot be read completely
     * @throws UncheckedIOException if reading the source fails
     */
    protected boolean refill() throws ParsingException, UncheckedIOException {
        return false;
    }

    /**
     * Checks if the reader has text content available.
     * This is {@code true} when the current token carries non-empty text: an unquoted value
     * (number, boolean, {@code null} or any other unquoted token) or a quoted string with at least
     * one character. It is {@code false} for an empty quoted string ({@code ""} or {@code ''}), for a
     * structural token that no unquoted text precedes (a quoted string's text belongs to its closing-quote
     * token) and at EOF when only whitespace followed the last value.
     *
     * @return {@code true} if non-empty text content is available, {@code false} otherwise
     */
    @Override
    public boolean hasText() {
        return text != null || numValue != null || (nextChar > 0) || (endIndexForText > startIndexForText);
    }

    /**
     * Reads and parses a number from the JSON input.
     * This method efficiently parses numbers without creating intermediate strings
     * when possible, improving performance for numeric data.
     *
     * <p>Supported number formats:</p>
     * <ul>
     *   <li>Integers: 123, -456</li>
     *   <li>Decimals: 123.456, -78.9</li>
     *   <li>Scientific notation: 1.23e10, -4.56E-7</li>
     *   <li>Type suffixes: 123L, 45.6f, 78.9d</li>
     * </ul>
     * <p>Decimal {@code float} values are rounded directly from their decimal value, without an
     * intermediate rounding to {@code double}.</p>
     *
     * @param firstChar the first character of the number
     * @param nextTokenValueType the expected type of the next token value
     * @throws UncheckedIOException if a stream-backed subclass cannot read more input while scanning the number
     * @throws ParsingException if token text has an invalid escape or unexpected whitespace, or its character buffer cannot grow
     */
    protected void readNumber(final int firstChar, final Type<?> nextTokenValueType) throws UncheckedIOException, ParsingException {
        final boolean negative = firstChar == '-';
        long ret = firstChar == '-' || firstChar == '+' ? 0 : (firstChar - '0');
        boolean hasDigit = firstChar >= '0' && firstChar <= '9';

        int pointPosition = -1;
        int digitCount = ret == 0 ? 0 : 1;
        int ch = 0;
        int typeFlag = 0;

        while (hasInput()) {
            ch = strValue[strBeginIndex++];

            if (ch >= '0' && ch <= '9') {
                hasDigit = true;
                if (digitCount < MAX_PARSABLE_NUM_LEN || (digitCount == MAX_PARSABLE_NUM_LEN && ret <= (Long.MAX_VALUE - (ch - '0')) / 10)) {
                    ret = ret * 10 + (ch - '0');

                    if (ret > 0 || pointPosition > 0) {
                        digitCount++;
                    }
                } else {
                    // Saturate once the token requires text parsing. Repeated increments can wrap on very long inputs.
                    digitCount = MAX_PARSABLE_NUM_LEN + 2;
                }
            } else if (ch == '.' && pointPosition < 0) {
                if (digitCount == 0) {
                    digitCount = 1;
                }

                pointPosition = digitCount;
            } else {
                // Continue with the first non-digit, including a possible suffix or delimiter.
                while (true) {
                    if (ch < 128) {
                        nextEvent = charEvents[ch];

                        if (nextEvent > 0 && nextEvent < 32) {
                            break;
                        }
                    } else {
                        nextEvent = 0;
                    }

                    ch = saveChar(ch);

                    // L and D have no entry in charEvents. Check the suffix itself after handling delimiters.
                    if (typeFlag == 0 && (ch == 'l' || ch == 'L' || ch == 'f' || ch == 'F' || ch == 'd' || ch == 'D')) {
                        typeFlag = ch;
                    } else if (ch > 32) {
                        digitCount = -1; // Parse exponents and other complex tokens from the full text.
                    }

                    if (!hasInput()) {
                        break;
                    }

                    ch = strValue[strBeginIndex++];
                }

                break;
            }

            // After a refill the source no longer contains the prefix. Keep the rest for exact or textual conversions.
            if (nextChar > 0) {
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

        cacheNumber(nextTokenValueType, ret, negative, hasDigit, digitCount, pointPosition, typeFlag);
    }

    // Keep numeric promotion and rounding identical for contiguous and buffered input.
    final void cacheNumber(final Type<?> nextTokenValueType, final long magnitude, final boolean negative, final boolean hasDigit, final int digitCount,
            final int pointPosition, final int typeFlag) {
        // Decimal division is correctly rounded only when the integer mantissa is exactly representable.
        // Preserve negative zero by sending it to the text parser along with malformed or oversized tokens.
        if (!hasDigit || digitCount < 0 || digitCount > MAX_PARSABLE_NUM_LEN + 1 || pointPosition == digitCount || (negative && magnitude == 0)
                || (pointPosition > 0 && magnitude > (1L << 53))) {
            return;
        }

        final long value = negative ? -magnitude : magnitude;
        final boolean numericHint = (nextTokenValueType != null && nextTokenValueType.isNumber()) || typeFlag > 0;
        final boolean asFloat = numericHint && ((nextTokenValueType != null && nextTokenValueType.isFloat()) || typeFlag == 'f' || typeFlag == 'F');

        if (pointPosition > 0) {
            if (asFloat) {
                // Rounding through double can land on a float midpoint and round a second time in the wrong direction.
                numValue = BigDecimal.valueOf(value, digitCount - pointPosition).floatValue();
            } else {
                numValue = ((double) value) / POWERS_OF_TEN[digitCount - pointPosition];
            }
        } else if (asFloat) {
            numValue = (float) value;
        } else if (numericHint && ((nextTokenValueType != null && nextTokenValueType.isDouble()) || typeFlag == 'd' || typeFlag == 'D')) {
            numValue = (double) value;
        } else if (!numericHint && value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
            numValue = (int) value;
        } else {
            numValue = value;
        }
    }

    /**
     * Peeks at the next character of a {@code true}/{@code false}/{@code null} literal and consumes it only
     * when it can belong to the literal.
     *
     * <p>A structural character (a token event below 32: brace, bracket, quote, colon, comma) terminates the
     * unquoted token, so it is left in the buffer for the scan that follows; consuming it fused the next value
     * into this token ({@code "[tru,1]"} produced the single element {@code "tru,1"}, {@code "[t]"} ate the
     * {@code ']'}). Whitespace is deliberately not a stop: {@link #saveChar(int)} records it, so {@code "fal se"}
     * is still rejected as text after whitespace. A non-structural mismatch is consumed (and saved) exactly as
     * the surrounding scan would have consumed it.</p>
     *
     * @param expected the character the literal requires at this position
     * @return {@code true} if the next character was consumed and matched {@code expected}
     * @throws UncheckedIOException if a stream-backed subclass cannot read more input while resolving an escape
     * @throws ParsingException if the consumed character starts an invalid escape, follows whitespace within an unquoted value, or requires a token
     *         buffer that cannot grow
     */
    protected boolean matchLiteralChar(final char expected) throws UncheckedIOException, ParsingException {
        if (!hasInput()) {
            return false;
        }

        final int ch = strValue[strBeginIndex];

        if (ch < 128 && charEvents[ch] > 0 && charEvents[ch] < 32) {
            return false;
        }

        strBeginIndex++;

        return saveChar(ch) == expected;
    }

    /**
     * Processes a token character: skips leading or trailing whitespace, resolves escape sequences, and appends to the
     * internal token buffer only when buffered mode is (or becomes) active (in zero-copy mode,
     * ordinary characters remain tracked in the source array). Whitespace after an unquoted value
     * terminates that value; a later non-whitespace character before a structural delimiter is rejected
     * instead of being silently concatenated to the preceding text. A backslash triggers escape-sequence
     * resolution via {@link #readEscapeCharacter()}.
     * This method manages the character buffer efficiently to minimize allocations.
     *
     * @param ch the input character to consider
     * @return the unescaped character if {@code ch} was a backslash, otherwise the original {@code ch}
     * @throws UncheckedIOException if a stream-backed subclass cannot read more input while resolving an escape
     * @throws ParsingException if an escape is malformed, non-whitespace follows whitespace within an unquoted value, or the token buffer cannot grow
     */
    protected int saveChar(int ch) throws UncheckedIOException, ParsingException {
        if (nextChar > 0) {
            if (ch == SK._BACKSLASH) {
                ch = readEscapeCharacter();
            }

            if (ch < 33) {
                whitespaceAfterText = true;
            } else {
                checkNoTextAfterWhitespace();

                if (nextChar >= cbufLen) {
                    enlargeCharBuffer();
                }

                cbuf[nextChar++] = (char) ch;
            }
        } else {
            if (ch < 33) {
                if (startIndexForText == (strBeginIndex - 1)) {
                    startIndexForText++;
                } else {
                    saveToBuffer();
                    whitespaceAfterText = true;
                }
            } else if (ch == SK._BACKSLASH) {
                saveToBuffer();
                ch = readEscapeCharacter();

                if (ch < 33) {
                    if (nextChar == 0) {
                        // A leading escape that decodes to whitespace leaves nextChar == 0; advance startIndexForText
                        // past the consumed escape so the raw escape sequence is not exposed as zero-copy token text.
                        startIndexForText = strBeginIndex;
                    } else {
                        whitespaceAfterText = true;
                    }
                } else {
                    checkNoTextAfterWhitespace();
                    cbuf[nextChar++] = (char) ch;
                }
            } else {
                checkNoTextAfterWhitespace();
            }
        }

        return ch;
    }

    /**
     * @throws ParsingException if a non-whitespace character follows whitespace within an unquoted JSON value
     */
    private void checkNoTextAfterWhitespace() throws ParsingException {
        if (whitespaceAfterText) {
            throw new ParsingException("Unexpected non-whitespace character after an unquoted JSON value");
        }
    }

    /**
     * Saves the current string range to the internal character buffer.
     * @throws ParsingException if the token buffer cannot grow enough to hold the pending text
     */
    protected void saveToBuffer() throws ParsingException {
        endIndexForText = strBeginIndex - 1;

        // The entire prefix is still in strValue. Reserve it and the decoded escape in one allocation.
        ensureCharBufferCapacity((long) endIndexForText - startIndexForText + 1);

        N.copy(strValue, startIndexForText, cbuf, 0, endIndexForText - startIndexForText);

        nextChar = endIndexForText - startIndexForText;
    }

    /**
     * Throws a {@code ParsingException} when an unexpected non-string token is encountered.
     *
     * @throws ParsingException always thrown
     */
    protected void throwExceptionDueToUnexpectedNonStringToken() throws ParsingException {
        final int from = Math.max(startIndexForText, strBeginIndex - 1);
        throw new ParsingException("\"false\", \"true\", \"null\" or a number is expected in or before \""
                + (nextChar > 0 ? String.valueOf(cbuf, 0, N.min(32, nextChar)) : String.valueOf(strValue, from, N.min(32, Math.max(0, strEndIndex - from))))
                + "\"");
    }

    /**
     * Returns the text content of the current token.
     *
     * @return the text of the current token
     */
    @Override
    public String getText() {
        if (text != null) {
            return text;
        }

        return (nextChar > 0) ? String.valueOf(cbuf, 0, nextChar) : String.valueOf(strValue, startIndexForText, endIndexForText - startIndexForText);
    }

    /**
     * Reads and converts the current token value to the specified type.
     *
     * <p>Exact decimal/integer targets consume the original token, preserving decimal precision
     * and scale. Conversions from a floating-point cache to another numeric type also consume
     * the token, avoiding double rounding and spelling-dependent fractional truncation. The
     * token's Java type suffix ({@code 123L}, {@code 1.5f}) is omitted. For an integral target,
     * a cached decimal token is truncated toward zero using the digits before the decimal point.
     * Only tokens the number fast path cached take that route. A fractional
     * token it does not cache (a mantissa above 2<sup>53</sup> such as {@code 0.30000000000000004},
     * a negative zero, exponent notation) reaches the target's parser as text and therefore throws
     * {@code NumberFormatException} for an integral target. Built-in numeric primitive optionals
     * apply the same conversion as their contained type before wrapping the result.</p>
     *
     * <p>An unquoted number read into a {@code String} target keeps the token's
     * spelling ({@code 007} stays {@code "007"}, {@code 1.50} stays {@code "1.50"}); an
     * {@code Object} target receives the parsed {@code Number}.</p>
     *
     * @param <T> the target type
     * @param type the type descriptor for conversion
     * @return the converted value
     */
    @SuppressWarnings({ "unchecked", "cast" })
    @Override
    public <T> T readValue(final Type<? extends T> type) {
        if (nextEvent != END_DOUBLE_QUOTE && nextEvent != END_SINGLE_QUOTE) {
            if (numValue != null) {
                if (type.getClass() == BigDecimalType.class && text == null) {
                    final char[] numberChars = nextChar > 0 ? cbuf : strValue;
                    final int offset = nextChar > 0 ? 0 : startIndexForText;
                    int length = nextChar > 0 ? nextChar : endIndexForText - startIndexForText;

                    if (length > 0) {
                        final char suffix = numberChars[offset + length - 1];
                        if (suffix == 'l' || suffix == 'L' || suffix == 'f' || suffix == 'F' || suffix == 'd' || suffix == 'D') {
                            length--;
                        }
                    }

                    try {
                        return type.valueOf(numberChars, offset, length);
                    } catch (final NumberFormatException e) {
                        return (T) Numbers.convert(numValue, (Type<Number>) type);
                    }
                }

                // A built-in int/long/float/double slot usually receives the value the number fast path already
                // cached for it (an integral token with an int hint is cached as a Long). Handing that value back
                // directly skips the generic conversion table below, which looks the same wrapper up twice per
                // element. Only the exact built-in handlers and the values they would return unchanged (or narrow
                // without a range failure) take this route; everything else still goes through the full cascade.
                final Class<?> typeClass = type.getClass();

                if (numValue instanceof Long) {
                    if (typeClass == PrimitiveIntType.class || typeClass == IntegerType.class) {
                        final long longValue = (Long) numValue;

                        if (longValue >= Integer.MIN_VALUE && longValue <= Integer.MAX_VALUE) {
                            return (T) Integer.valueOf((int) longValue);
                        }
                    } else if (typeClass == PrimitiveLongType.class || typeClass == LongType.class) {
                        return (T) numValue;
                    }
                } else if (numValue instanceof Double) {
                    if (typeClass == PrimitiveDoubleType.class || typeClass == DoubleType.class) {
                        return (T) numValue;
                    }
                } else if (numValue instanceof Integer) {
                    if (typeClass == PrimitiveIntType.class || typeClass == IntegerType.class) {
                        return (T) numValue;
                    }
                } else if (numValue instanceof Float) {
                    if (typeClass == PrimitiveFloatType.class || typeClass == FloatType.class) {
                        return (T) numValue;
                    }
                }

                // Only the built-in BigIntegerType takes this fast path so custom Type<BigInteger>
                // subclasses keep their own valueOf(String) parsing semantics below.
                if (typeClass == BigIntegerType.class && (numValue instanceof Integer || numValue instanceof Long)) {
                    return (T) BigInteger.valueOf(numValue.longValue());
                }

                // A suffix or an earlier hint may have rounded the cache to a float. For
                // example, 16777217f must still be 16777217 in an OptionalDouble slot.
                if (type.isOptionalOrNullable() && (numValue instanceof Float || numValue instanceof Double)) {
                    final Type<? extends Number> elementType = optionalNumberType(typeClass);
                    if (elementType != null) {
                        return type.valueOf(readValue(elementType));
                    }
                }

                // The final target may only become known after nextToken() cached a floating value.
                // Reusing that approximation would lose BigDecimal digits/scale or round a float twice.
                if (type.javaType() == BigDecimal.class || type.javaType() == BigInteger.class
                        || (type.isNumber() && ((numValue instanceof Float && !type.isFloat()) || (numValue instanceof Double && !type.isDouble())))) {
                    if (isIntegralNumberClass(type.javaType())) {
                        final Long integralPart = integralPartOfDecimal();
                        if (integralPart != null) {
                            return (T) Numbers.convert(integralPart, (Type<Number>) type);
                        }
                    }

                    // The tokenizer accepts Java type suffixes (123L, 1.5f), but exact
                    // BigInteger/BigDecimal parsers require the bare token.
                    final String token = stripNumberTypeSuffix(getText());

                    try {
                        return type.valueOf(token);
                    } catch (final NumberFormatException e) {
                        // The target cannot read this spelling at all. The cached value is a valid parse of the
                        // very same token, so convert that instead of failing on a token the tokenizer already
                        // accepted. A range violation still escapes as ArithmeticException.
                        return (T) Numbers.convert(numValue, (Type<Number>) type);
                    }
                }

                if (type.isObject() || type.javaType().equals(numValue.getClass())) {
                    return (T) numValue;
                } else if (type.isNumber()) {
                    return (T) Numbers.convert(numValue, (Type<Number>) type);
                } else if (type.isDate() || type.isCalendar() || type.isJodaDateTime()) {
                    return type.valueOf(numValue);
                } else {
                    if (text != null) {
                        return type.valueOf(text);
                    } else if (type.isString()) {
                        // An unquoted number read into a String target keeps its spelling ("007",
                        // "1.50", "+5", "123L"): the fast-path Number is a parsing cache, and going
                        // through Number.toString() re-spelled only the tokens the fast path accepted.
                        return (T) getText();
                    } else {
                        return N.convert(numValue, type);
                    }
                }
            } else if (text != null) {
                if (text.equals(NULL)) {
                    // JSON null for Optional/Nullable -> empty; for primitives -> type default
                    // (e.g. 0/false) so primitive arrays unbox without NPE; for others -> null.
                    if (type.isOptionalOrNullable() || type.isPrimitive()) {
                        return (T) type.defaultValue();
                    } else {
                        return null;
                    }
                } else if ((text.equals(FALSE) || text.equals(TRUE)) && (type.isBoolean() || type.isObject())) {
                    return (T) (text.equals(FALSE) ? Boolean.FALSE : Boolean.TRUE);
                } else {
                    return type.valueOf(text);
                }
            }

            if (type.isObject()) {
                final String numberText = getText();

                if (Strings.isEmpty(numberText)) {
                    return (T) numberText;
                }

                try {
                    return (T) Numbers.createNumber(numberText);
                } catch (final NumberFormatException | ArithmeticException e) {
                    // Arbitrary unquoted text is legal here. Do not copy it into a diagnostic log.
                    return (T) numberText;
                }
            }
        }

        final char[] chars = nextChar > 0 ? cbuf : strValue;
        final int offset = nextChar > 0 ? 0 : startIndexForText;
        int len = nextChar > 0 ? nextChar : endIndexForText - startIndexForText;

        if (nextEvent != END_DOUBLE_QUOTE && nextEvent != END_SINGLE_QUOTE && len > 1
                && (type.javaType() == BigDecimal.class || type.javaType() == BigInteger.class)) {
            final char suffix = chars[offset + len - 1];
            final char prev = chars[offset + len - 2];

            // Unquoted numeric tokens that miss the readNumber fast path (-9223372036854775808L, -0.0f,
            // 1e2f, >19-digit L, >53-bit d) may still carry a single Java numeric type suffix.
            if ((suffix == 'l' || suffix == 'L' || suffix == 'f' || suffix == 'F' || suffix == 'd' || suffix == 'D') && prev > ' ' && prev != 'l' && prev != 'L'
                    && prev != 'f' && prev != 'F' && prev != 'd' && prev != 'D') {
                len--;
            }
        }

        return type.valueOf(chars, offset, len);
    }

    /**
     * Removes the trailing Java numeric type suffix ({@code l}, {@code L}, {@code f}, {@code F},
     * {@code d}, {@code D}) that the number tokenizer accepts on an unquoted value.
     *
     * <p>The scalar primitive/boxed handlers accept a suffix, while {@code BigInteger} and
     * {@code BigDecimal} parsers require a bare numeric token. Removing it here lets a cached
     * unquoted number be reparsed by those exact numeric handlers.</p>
     *
     * @param token the raw number token
     * @return {@code token} without its type suffix, or {@code token} itself when it carries none
     */
    private static String stripNumberTypeSuffix(final String token) {
        final int len = token.length();

        if (len > 1) {
            final char lastChar = token.charAt(len - 1);

            if (lastChar == 'l' || lastChar == 'L' || lastChar == 'f' || lastChar == 'F' || lastChar == 'd' || lastChar == 'D') {
                return token.substring(0, len - 1);
            }
        }

        return token;
    }

    /**
     * Returns whether {@code targetClass} is one of the integral numeric targets whose {@code Type.valueOf(String)}
     * rejects a fractional spelling outright: the integral primitives, their wrappers and {@code BigInteger}.
     * A {@code BigDecimal} or floating-point target reads {@code "1.5"} fine and is deliberately not listed.
     *
     * @param targetClass the target class
     * @return {@code true} when a token holding a decimal point cannot be handed to that target's parser
     */
    private static boolean isIntegralNumberClass(final Class<?> targetClass) {
        return targetClass == int.class || targetClass == Integer.class || targetClass == long.class || targetClass == Long.class || targetClass == short.class
                || targetClass == Short.class || targetClass == byte.class || targetClass == Byte.class || targetClass == BigInteger.class;
    }

    private static Type<? extends Number> optionalNumberType(final Class<?> handler) {
        if (handler == JdkOptionalDoubleType.class || handler == OptionalDoubleType.class) {
            return Type.of(Double.class);
        } else if (handler == OptionalFloatType.class) {
            return Type.of(Float.class);
        } else if (handler == JdkOptionalLongType.class || handler == OptionalLongType.class) {
            return Type.of(Long.class);
        } else if (handler == JdkOptionalIntType.class || handler == OptionalIntType.class) {
            return Type.of(Integer.class);
        } else if (handler == OptionalShortType.class) {
            return Type.of(Short.class);
        } else if (handler == OptionalByteType.class) {
            return Type.of(Byte.class);
        }
        return null;
    }

    private Long integralPartOfDecimal() {
        // A float hint or suffix can round 1.99999999 up to 2 before we know the target
        // is integral. Cached magnitudes fit a positive long, so the prefix fits too.
        final char[] chars = nextChar > 0 ? cbuf : strValue;
        final int from = nextChar > 0 ? 0 : startIndexForText;
        final int to = nextChar > 0 ? nextChar : endIndexForText;
        final boolean negative = chars[from] == '-';
        long value = 0;

        for (int i = negative || chars[from] == '+' ? from + 1 : from; i < to; i++) {
            final char ch = chars[i];

            if (ch == '.') {
                return negative ? -value : value;
            }
            if (ch < '0' || ch > '9') {
                break;
            }
            value = value * 10 + (ch - '0');
        }
        return null;
    }

    /**
     * Reads property information from the current token using the provided {@code symbolReader}.
     *
     * @param symbolReader the symbol reader to use for lookup
     * @return the property information
     */
    @Override
    public PropInfo readPropInfo(final SymbolReader symbolReader) {
        return (nextChar > 0) ? symbolReader.readPropInfo(cbuf, 0, nextChar) : symbolReader.readPropInfo(strValue, startIndexForText, endIndexForText);
    }

    /**
     * Closes the reader and releases associated resources.
     *
     * @throws UncheckedIOException if closing the optional underlying reader fails
     */
    @Override
    public void close() throws UncheckedIOException {
        cbuf = N.EMPTY_CHAR_ARRAY;
        cbufLen = 0;
        nextChar = 0;
        text = null;
        numValue = null;

        if (reader != null) {
            try {
                reader.close();
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /*
     * Copyright (C) 2010 Google Inc.
     *
     * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except compliance
     * with the License. You may obtain a copy of the License at
     *
     * https://www.apache.org/licenses/LICENSE-2.0
     *
     * Unless required by applicable law or agreed to in writing, software distributed under the License
     * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
     * or implied. See the License for the specific language governing permissions and limitations under
     * the License.
     */

    /**
     * Increases the capacity of the internal character buffer (grows by ~1.75x, with a
     * minimum increment of one character). The minimum increment matters for valid tiny
     * caller-supplied buffers: truncating {@code 1 * 1.75} to an {@code int} otherwise leaves
     * the capacity at one and makes the first required growth fail spuriously.
     *
     * @throws ParsingException if the buffer cannot grow any further (i.e. the new capacity
     *         would not exceed the current capacity, typically because {@link Integer#MAX_VALUE}
     *         has been reached)
     */
    void enlargeCharBuffer() throws ParsingException {
        ensureCharBufferCapacity((long) cbufLen + 1);
    }

    private static final int MAX_ARRAY_SIZE = Integer.MAX_VALUE - 8;

    /**
     * Ensures room for known token text without copying through intermediate geometric capacities.
     *
     * @param requiredCapacity minimum number of characters needed; a long allows overflow to be detected before narrowing
     * @throws ParsingException if the required capacity exceeds the maximum Java array length
     */
    protected void ensureCharBufferCapacity(final long requiredCapacity) throws ParsingException {
        if (requiredCapacity <= cbufLen) {
            return;
        }

        if (requiredCapacity > MAX_ARRAY_SIZE) {
            throw new ParsingException("Character buffer size exceeded maximum capacity");
        }

        final long newCapacityLong = Math.max(requiredCapacity, (long) (cbufLen * 1.75));
        final int newCapacity = (int) Math.min(newCapacityLong, MAX_ARRAY_SIZE);

        if (newCapacity <= cbufLen) {
            throw new ParsingException("Character buffer size exceeded maximum capacity");
        }

        cbuf = N.copyOf(cbuf, newCapacity);
        cbufLen = cbuf.length;
    }

    /**
     * Unescapes the character identified by the character or characters that immediately follow a backslash. The
     * backslash {@code '\'} should have already been read. This supports both unicode escapes (<code>&#92;u000A</code>) and
     * two-character escapes (<code>&#92;n</code>).
     *
     * @return the unescaped character
     * @throws ParsingException if the escape sequence is incomplete or malformed, including
     *         when a unicode escape sequence contains invalid hex digits
     * @throws UncheckedIOException if a stream-backed subclass cannot read more input while scanning the escape sequence
     */
    protected char readEscapeCharacter() throws ParsingException, UncheckedIOException {
        final char escaped = readEscapeUnit("Incomplete escape sequence at end of input");

        switch (escaped) {
            case 'u':
                char result = 0;

                for (int i = 0; i < 4; i++) {
                    final char c = readEscapeUnit("Incomplete unicode escape sequence: expected 4 hex digits");

                    result <<= 4;

                    if ((c >= '0') && (c <= '9')) {
                        result += (char) (c - '0');
                    } else if ((c >= 'a') && (c <= 'f')) {
                        result += (char) (c - 'a' + 10);
                    } else if ((c >= 'A') && (c <= 'F')) {
                        result += (char) (c - 'A' + 10);
                    } else {
                        throw new ParsingException("Number format exception: invalid hex digit '" + c + "' in unicode escape sequence");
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

            default:
                return escaped;
        }
    }

    private char readEscapeUnit(final String incompleteMessage) {
        if (strBeginIndex >= strEndIndex) {
            // A leading unquoted escape has no saved prefix yet. Omit its raw spelling from
            // the pending text copied by refill(), even across multiple one-character reads.
            if (nextChar == 0) {
                startIndexForText = strBeginIndex;
            }
            if (!refill()) {
                throw new ParsingException(incompleteMessage);
            }
        }
        return strValue[strBeginIndex++];
    }
}
