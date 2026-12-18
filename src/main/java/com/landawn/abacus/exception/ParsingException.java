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

package com.landawn.abacus.exception;

import java.io.Serial;

/**
 * Unchecked exception thrown when a parsing operation fails.
 * Unlike {@link java.text.ParseException}, this is a runtime exception that does not need
 * to be declared in method signatures, making it suitable for use in lambdas and streams.
 *
 * <p>This exception can optionally store a token value indicating the position or token type
 * where the parsing error occurred. The default value is {@code -2} when not specified.</p>
 *
 * <p>Common use cases include:</p>
 * <ul>
 *   <li>JSON/XML parsing failures.</li>
 *   <li>Custom data format parsing errors.</li>
 *   <li>Configuration file parsing problems.</li>
 *   <li>Query language or expression parsing failures.</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * if (!isValidFormat(input)) {
 *     throw new ParsingException("Invalid date format: " + input);
 * }
 *
 * // With token position information
 * throw new ParsingException("Unexpected token at position " + position, position);
 * }</pre>
 *
 * @see UncheckedParseException
 * @see java.text.ParseException
 */
public class ParsingException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 7678894353902496315L;

    private static final int NO_TOKEN = -2;

    /**
     * The token, position, or error code where the parse failure occurred.
     * Defaults to {@code -2} when not specified by the caller.
     *
     * @serial
     */
    private final int errorToken;

    /**
     * Constructs a new {@code ParsingException} with no detail message.
     * The cause is not initialized, and the token value is set to the default of {@code -2}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * throw new ParsingException();
     * }</pre>
     *
     */
    public ParsingException() {
        this(null, NO_TOKEN);
    }

    /**
     * Constructs a new {@code ParsingException} with the specified detail message.
     * The cause is not initialized, and the token value is set to the default of {@code -2}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * throw new ParsingException("Malformed JSON at line " + lineNumber);
     * }</pre>
     *
     * @param message the detail message. The detail message is saved for later retrieval
     *                by the {@link #getMessage()} method.
     */
    public ParsingException(final String message) {
        this(message, NO_TOKEN);
    }

    /**
     * Constructs a new {@code ParsingException} with the specified detail message and token.
     * The cause is not initialized. This constructor is useful when you want to indicate the
     * specific token or position where the parsing error occurred.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Token could represent a position, token type, or error code
     * throw new ParsingException("Unexpected character ']' at position 42", 42);
     * }</pre>
     *
     * @param message the detail message. The detail message is saved for later retrieval
     *                by the {@link #getMessage()} method.
     * @param errorToken an integer value representing the token, position, or error code where the parsing failed.
     *                   This value can be retrieved later using {@link #getErrorToken()}.
     */
    public ParsingException(final String message, final int errorToken) {
        super(message);
        this.errorToken = errorToken;
    }

    /**
     * Constructs a new {@code ParsingException} with the specified detail message, token, and cause.
     * This constructor is useful when a parse failure both has a position/token and wraps an
     * underlying exception.
     *
     * <p>Note that the detail message associated with {@code cause} is <i>not</i> automatically
     * incorporated in this exception's detail message.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     return tokenizer.next();
     * } catch (IOException e) {
     *     throw new ParsingException("Unexpected end of input at position " + position, position, e);
     * }
     * }</pre>
     *
     * @param message the detail message. The detail message is saved for later retrieval
     *                by the {@link #getMessage()} method.
     * @param errorToken an integer value representing the token, position, or error code where the parsing failed.
     *                   This value can be retrieved later using {@link #getErrorToken()}.
     * @param cause the cause (which is saved for later retrieval by the {@link #getCause()} method).
     *              (A {@code null} value is permitted, and indicates that the cause is nonexistent or unknown.)
     */
    public ParsingException(final String message, final int errorToken, final Throwable cause) {
        super(message, cause);
        this.errorToken = errorToken;
    }

    /**
     * Constructs a new {@code ParsingException} with the specified detail message and cause.
     * The token value is set to the default of {@code -2}.
     *
     * <p>Note that the detail message associated with {@code cause} is <i>not</i> automatically
     * incorporated in this exception's detail message.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     return xmlParser.parse(document);
     * } catch (SAXException e) {
     *     throw new ParsingException("Failed to parse XML document", e);
     * }
     * }</pre>
     *
     * @param message the detail message. The detail message is saved for later retrieval
     *                by the {@link #getMessage()} method.
     * @param cause the cause (which is saved for later retrieval by the {@link #getCause()} method).
     *              (A {@code null} value is permitted, and indicates that the cause is nonexistent or unknown.)
     */
    public ParsingException(final String message, final Throwable cause) {
        this(message, NO_TOKEN, cause);
    }

    /**
     * Constructs a new {@code ParsingException} with the specified cause and a detail
     * message of {@code (cause == null ? null : cause.toString())} (which typically contains the
     * class and detail message of {@code cause}). The token value is set to the default of {@code -2}.
     *
     * <p>This constructor is useful for exceptions that are little more than wrappers for other
     * throwables.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * var cause = new java.io.EOFException("Missing closing brace");
     * throw new ParsingException(cause);
     * }</pre>
     *
     * @param cause the cause (which is saved for later retrieval by the {@link #getCause()} method).
     *              (A {@code null} value is permitted, and indicates that the cause is nonexistent or unknown.)
     */
    public ParsingException(final Throwable cause) {
        super(cause);
        errorToken = NO_TOKEN;
    }

    /**
     * Returns the token value associated with this parsing exception.
     * The token can represent various things depending on the context:
     * <ul>
     *   <li>The position in the input where parsing failed.</li>
     *   <li>The type of token that caused the error.</li>
     *   <li>An error code specific to the parser.</li>
     *   <li>{@code -2} if no token was specified (default value).</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     parseExpression(input);
     * } catch (ParsingException e) {
     *     System.err.println("Parse error at token: " + e.getErrorToken());
     * }
     * }</pre>
     *
     * @return the token value where the parsing error occurred, or {@code -2} if not specified
     */
    public int getErrorToken() {
        return errorToken;
    }
}
