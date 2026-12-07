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

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;

/**
 * Internal interface for reading JSON tokens and values.
 * This interface defines the low-level JSON parsing operations used by the JSON parser
 * implementation. It provides methods for tokenizing JSON input and reading values
 * according to their types.
 *
 * <p>Token Constants:</p>
 * <ul>
 *   <li>{@link #EOF} - End of file/stream marker</li>
 *   <li>{@link #START_BRACE} - Opening brace '{' for objects</li>
 *   <li>{@link #END_BRACE} - Closing brace '}' for objects</li>
 *   <li>{@link #START_BRACKET} - Opening bracket '[' for arrays</li>
 *   <li>{@link #END_BRACKET} - Closing bracket ']' for arrays</li>
 *   <li>{@link #START_DOUBLE_QUOTE} - Double quote '"' start</li>
 *   <li>{@link #END_DOUBLE_QUOTE} - Double quote '"' end</li>
 *   <li>{@link #START_SINGLE_QUOTE} - Single quote {@code '} start</li>
 *   <li>{@link #END_SINGLE_QUOTE} - Single quote {@code '} end</li>
 *   <li>{@link #COLON} - Colon ':' separator</li>
 *   <li>{@link #COMMA} - Comma ',' separator</li>
 * </ul>
 *
 * <p>This is an internal interface and should not be used directly by application code.</p>
 *
 */
interface JsonReader {
    // < 32 = ' ' (Space) White space
    /**
     * End of file marker. Returned when no more input is available.
     */
    int EOF = -1;

    /**
     * Undefined token. Initial state or when no specific token is identified.
     */
    int UNDEFINED = 0;

    /**
     * Start brace token '{'. Indicates the beginning of a JSON object.
     */
    int START_BRACE = 1;

    /**
     * End brace token '}'. Indicates the end of a JSON object.
     */
    int END_BRACE = 2;

    /**
     * Start bracket token '['. Indicates the beginning of a JSON array.
     */
    int START_BRACKET = 3;

    /**
     * End bracket token ']'. Indicates the end of a JSON array.
     */
    int END_BRACKET = 4;

    /**
     * Start double quotation token '"'. Indicates the beginning of a double-quoted string.
     */
    int START_DOUBLE_QUOTE = 5;

    /**
     * End double quotation token '"'. Indicates the end of a double-quoted string.
     */
    int END_DOUBLE_QUOTE = 6;

    /**
     * Start single quotation token {@code '}. Indicates the beginning of a single-quoted string.
     * Note: Single quotes are not standard JSON but may be supported for flexibility.
     */
    int START_SINGLE_QUOTE = 7;

    /**
     * End single quotation token {@code '}. Indicates the end of a single-quoted string.
     * Note: Single quotes are not standard JSON but may be supported for flexibility.
     */
    int END_SINGLE_QUOTE = 8;

    /**
     * Colon token ':'. Used as the key-value separator in JSON objects.
     */
    int COLON = 9;

    /**
     * Comma token ','. Used as the element separator in JSON objects and arrays.
     */
    int COMMA = 10;

    // > 32 = ' ' (Space)

    /**
     * Returns the identifier of the token that was current immediately before the most recent
     * {@link #nextToken()} / {@link #nextToken(Type)} call (i.e. one token before the current one).
     * This method does <i>not</i> advance the reader; it returns the cached identifier from the
     * previous step in the token stream, which is useful for inspecting context after a state
     * transition.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int t1 = reader.nextToken();
     * int t2 = reader.nextToken();
     * int prev = reader.lastToken(); // returns t1, not t2
     * }</pre>
     *
     * @return the identifier of the prior token (one before the current one), or {@code -1}
     *         ({@link #EOF}) if no prior token has been read
     */
    int lastToken();

    /**
     * Reads and returns the next token identifier from the JSON input.
     * This method advances the reader position and identifies the next
     * structural token in the JSON stream.
     *
     * <p>The returned value will be one of the defined token constants,
     * or {@link #EOF} ({@code -1}) if no next symbol is found.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int token = reader.nextToken();
     * if (token == START_BRACE) {
     *     // Beginning of JSON object
     * }
     * }</pre>
     *
     * @return the token identifier, or {@link #EOF} ({@code -1}) if no next symbol is found
     * @throws UncheckedIOException if reading from the underlying character stream fails
     * @throws ParsingException if a quoted string is unterminated, an escape sequence is malformed, or unquoted token text contains unexpected whitespace
     */
    int nextToken() throws UncheckedIOException, ParsingException;

    /**
     * Reads and returns the next token identifier from the JSON input, providing the
     * expected value type as a hint for primitive/numeric parsing.
     *
     * <p>The hint is used by the underlying numeric parser to choose between
     * {@code Integer}/{@code Long}/{@code Float}/{@code Double} when no explicit type
     * suffix is present. Pass the {@code String} type when no specific value type is
     * known.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Integer> intType = Type.of(Integer.class);
     * int token = reader.nextToken(intType);
     * }</pre>
     *
     * @param nextTokenValueType the expected type of the next token's value (used as a parsing hint; may be {@code null})
     * @return the token identifier, or {@link #EOF} ({@code -1}) if no next symbol is found
     * @throws UncheckedIOException if reading from the underlying character stream fails
     * @throws ParsingException if a quoted string is unterminated, an escape sequence is malformed, or unquoted token text contains unexpected whitespace
     */
    int nextToken(Type<?> nextTokenValueType) throws UncheckedIOException, ParsingException;
    // int nextNameToken() throws UncheckedIOException;

    /**
     * Checks if the reader has text content available.
     * This is {@code true} when the current token carries non-empty text: an unquoted value
     * (number, boolean, {@code null} or any other unquoted token) or a quoted string with at least
     * one character. It is {@code false} for an empty quoted string ({@code ""} or {@code ''}), for a
     * structural token that no unquoted text precedes (a quoted string's text belongs to its closing-quote
     * token, so the {@link #END_BRACKET} of {@code ["a"]} has no text), and at {@link #EOF} when only
     * whitespace followed the last value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (reader.hasText()) {
     *     String value = reader.getText();
     * }
     * }</pre>
     *
     * @return {@code true} if non-empty text content is available, {@code false} otherwise
     */
    boolean hasText();

    /**
     * Gets the text content from the last read token.
     * An empty quoted string has empty text even though {@link #hasText()} returns {@code false}.
     * The returned text represents the value of the last parsed token, such as
     * a string value, number, boolean, or {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int token = reader.nextToken();
     * if (reader.hasText()) {
     *     String value = reader.getText();
     *     // Process the value
     * }
     * }</pre>
     *
     * @return the text content of the last token
     */
    String getText();

    /**
     * Reads and converts the current value according to the specified type.
     * This method reads the current token value and converts it to the
     * requested type using the type's conversion logic.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Integer> intType = Type.of(Integer.class);
     * Integer value = reader.readValue(intType);
     *
     * // Reading the same scalar token as text preserves its spelling.
     * String text = reader.readValue(Type.of(String.class));
     * }</pre>
     *
     * @param <T> the target type
     * @param type the type to convert the value to (must not be {@code null})
     * @return the converted value, or {@code null} when the token is JSON {@code null} for a non-primitive, non-{@code Optional}/{@code Nullable} type
     * @throws ParsingException if conversion of the token value fails with a parsing error
     */
    <T> T readValue(Type<? extends T> type);

    /**
     * Reads property information using the provided symbol reader.
     * This method is used internally for efficient property name resolution
     * during object deserialization.
     *
     * <p>The symbol reader provides optimized property lookup based on
     * character buffers or strings.</p>
     *
     * @param symbolReader the symbol reader for property resolution
     * @return the property information, or {@code null} if not found
     */
    PropInfo readPropInfo(SymbolReader symbolReader);

    /**
     * Closes the reader and releases any associated resources.
     * This method should be called when the reader is no longer needed
     * to ensure proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonReader reader = null;
     * try {
     *     reader = createReader(input);
     *     // Use the reader
     * } finally {
     *     if (reader != null) {
     *         reader.close();
     *     }
     * }
     * }</pre>
     *
     * @throws UncheckedIOException if closing the underlying character reader or its input resource fails
     */
    void close() throws UncheckedIOException;

    /**
     * Interface for efficient property name resolution during JSON parsing.
     * This interface provides methods for looking up property information
     * based on property names, with optimizations for character buffer access.
     *
     * <p>This is an internal interface used for performance optimization
     * and should not be implemented by application code.</p>
     */
    interface SymbolReader {
        /**
         * Gets property information for the specified property name.
         * This method performs a lookup to find the property metadata
         * associated with the given name.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * PropInfo propInfo = symbolReader.getPropInfo("firstName");
         * if (propInfo != null) {
         *     // Use property information for deserialization
         * }
         * }</pre>
         *
         * @param propName the property name to look up
         * @return the property information, or {@code null} if not found
         */
        PropInfo getPropInfo(String propName);

        /**
         * Reads property information from a character buffer.
         * This method provides optimized property lookup by reading directly
         * from a character buffer without creating intermediate strings.
         *
         * <p>This is a performance optimization for high-throughput parsing
         * scenarios where string allocation overhead should be minimized.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * char[] buffer = {'f', 'i', 'r', 's', 't', 'N', 'a', 'm', 'e'};
         * PropInfo propInfo = symbolReader.readPropInfo(buffer, 0, 9);
         * }</pre>
         *
         * @param cbuf the character buffer containing the property name
         * @param fromIndex the starting index (inclusive)
         * @param toIndex the ending index (exclusive)
         * @return the property information, or {@code null} if not found
         */
        PropInfo readPropInfo(char[] cbuf, int fromIndex, int toIndex);

        // PropInfo readPropInfo(String str, int fromIndex, int toIndex);
    }
}
