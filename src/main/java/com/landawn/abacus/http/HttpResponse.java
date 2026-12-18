/*
 * Copyright (C) 2019 HaiYang Li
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

package com.landawn.abacus.http;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.nio.charset.Charset;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Beans;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.URLEncodedUtil;
import com.landawn.abacus.util.cs;

/**
 * Represents an immutable HTTP response containing status code, headers, and body.
 * This class encapsulates all the information returned from an HTTP request,
 * including timing information, response status, headers, and the response body.
 *
 * <p>The response body is stored as a byte array and can be deserialized to various types
 * using the {@link #body(Class)} or {@link #body(Type)} methods. {@link #body()} and
 * {@link #headers()} return defensive copies (or unmodifiable views) so the internal state
 * cannot be altered through them.</p>
 *
 * <p><b>Thread Safety:</b> Instances are effectively immutable and safe to share between threads.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * HttpResponse response = httpClient.get(HttpResponse.class);
 *
 * // Check if request was successful
 * if (response.isSuccessful()) {
 *     // Get response as string
 *     String body = response.body(String.class);
 *
 *     // Get status code
 *     int status = response.statusCode();
 *
 *     // Get headers
 *     Map<String, List<String>> headers = response.headers();
 * }
 * }</pre>
 *
 * @see HttpClient
 * @see HttpRequest
 * @see HttpHeaders
 */
public class HttpResponse {
    private final String requestUrl;

    private final long requestSentAtMillis;

    private final long responseReceivedAtMillis;

    private final int statusCode;

    private final String message;

    private final Map<String, List<String>> headers;

    private final byte[] body;

    private final ContentFormat bodyFormat;

    private final Charset respCharset;

    /**
     * Constructs an {@code HttpResponse} from the raw pieces of a completed HTTP exchange.
     * This constructor is package-private; instances are created by the HTTP clients in this package.
     *
     * <p>The supplied {@code headers} map and {@code body} array are defensively copied, so later
     * changes to the caller's structures are not visible through this response.</p>
     *
     * @param requestUrl the URL of the request that produced this response
     * @param requestSentAtMillis the time the request was sent, in milliseconds since the epoch
     * @param responseReceivedAtMillis the time the response was received, in milliseconds since the epoch
     * @param statusCode the HTTP status code of the response
     * @param message the HTTP status message of the response; may be {@code null}
     * @param headers the response headers; may be {@code null}, in which case {@link #headers()} returns an empty map
     * @param body the raw response body bytes; may be {@code null}, in which case {@link #body()} returns an empty array
     * @param bodyFormat the content format of the body; {@code null} is normalized to {@link ContentFormat#NONE}
     * @param respCharset the charset used to decode the body; {@code null} is normalized to {@link HttpUtil#DEFAULT_CHARSET}
     */
    HttpResponse(final String requestUrl, final long requestSentAtMillis, final long responseReceivedAtMillis, final int statusCode, final String message,
            final Map<String, List<String>> headers, final byte[] body, final ContentFormat bodyFormat, final Charset respCharset) {
        this(requestUrl, requestSentAtMillis, responseReceivedAtMillis, statusCode, message, headers, body, bodyFormat, respCharset, false);
    }

    /**
     * Transfers the client's freshly read body without copying it. The caller must exclusively own the
     * array and must not read or mutate it after this call. Headers are still copied and public body
     * accessors remain defensive. A null body retains the ordinary constructor's null-body semantics.
     */
    static HttpResponse withOwnedBody(final String requestUrl, final long requestSentAtMillis, final long responseReceivedAtMillis, final int statusCode,
            final String message, final Map<String, List<String>> headers, final byte[] body, final ContentFormat bodyFormat, final Charset respCharset) {
        return new HttpResponse(requestUrl, requestSentAtMillis, responseReceivedAtMillis, statusCode, message, headers, body, bodyFormat, respCharset, true);
    }

    private HttpResponse(final String requestUrl, final long requestSentAtMillis, final long responseReceivedAtMillis, final int statusCode,
            final String message, final Map<String, List<String>> headers, final byte[] body, final ContentFormat bodyFormat, final Charset respCharset,
            final boolean ownedBody) {
        this.requestUrl = requestUrl;
        this.requestSentAtMillis = requestSentAtMillis;
        this.responseReceivedAtMillis = responseReceivedAtMillis;
        this.statusCode = statusCode;
        this.message = message;
        this.headers = copyHeaders(headers);
        this.body = ownedBody ? body : copyBody(body);
        this.bodyFormat = bodyFormat == null ? ContentFormat.NONE : bodyFormat;
        this.respCharset = respCharset == null ? HttpUtil.DEFAULT_CHARSET : respCharset;
    }

    /**
     * Checks if the response status code indicates success.
     * Returns {@code true} if the status code is in the range {@code [200, 300)}, which means the request
     * was successfully received, understood, and accepted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = client.get(HttpResponse.class);
     * if (response.isSuccessful()) {
     *     // Process successful response
     * } else {
     *     // Handle error
     * }
     * }</pre>
     *
     * @return {@code true} if the response indicates success, {@code false} otherwise
     */
    public boolean isSuccessful() {
        return HttpUtil.isSuccessfulResponseCode(statusCode);
    }

    /**
     * Gets the URL of the original request that generated this response.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = client.get(HttpResponse.class);
     * String url = response.requestUrl();  // e.g. "http://localhost:18080/users"
     * }</pre>
     *
     * @return The request URL as a string, or {@code null} if none was supplied
     */
    @MayReturnNull
    public String requestUrl() {
        return requestUrl;
    }

    /**
     * Gets the timestamp when the request was sent, in milliseconds since epoch.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = client.get(HttpResponse.class);
     * long sentAt = response.requestSentAtMillis();
     * long elapsed = response.responseReceivedAtMillis() - sentAt;  // round-trip time in ms
     * }</pre>
     *
     * @return The request sent timestamp in milliseconds
     */
    public long requestSentAtMillis() {
        return requestSentAtMillis;
    }

    /**
     * Gets the timestamp when the response was received, in milliseconds since epoch.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = client.get(HttpResponse.class);
     * long receivedAt = response.responseReceivedAtMillis();
     * long elapsed = receivedAt - response.requestSentAtMillis();  // round-trip time in ms
     * }</pre>
     *
     * @return The response received timestamp in milliseconds
     */
    public long responseReceivedAtMillis() {
        return responseReceivedAtMillis;
    }

    /**
     * Gets the HTTP status code of the response.
     * Common status codes include:
     * <ul>
     *   <li>200 - OK</li>
     *   <li>201 - Created</li>
     *   <li>400 - Bad Request</li>
     *   <li>404 - Not Found</li>
     *   <li>500 - Internal Server Error</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int status = response.statusCode();
     * if (status == 404) {
     *     // Handle not found
     * }
     * }</pre>
     *
     * @return The HTTP status code
     */
    public int statusCode() {
        return statusCode;
    }

    /**
     * Gets the status message associated with the status code.
     * For example, "OK" for status code 200, "Not Found" for 404.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = client.get(HttpResponse.class);
     * String message = response.message();  // e.g. "OK" for status 200, "Not Found" for 404
     * }</pre>
     *
     * @return The status message, or {@code null} if none was supplied (for example on HTTP/2 responses)
     */
    @MayReturnNull
    public String message() {
        return message;
    }

    /**
     * Gets all response headers as a map.
     * Each header name maps to a list of values, as headers can have multiple values.
     * The returned map and its value lists are unmodifiable.
     *
     * <p>The map is keyed exactly as the server spelled the header names, so {@link Map#get(Object)} is
     * case-sensitive: a server that sends {@code content-type} is not found by {@code get("Content-Type")}.
     * A response produced by {@link HttpClient} also carries the HTTP status line under a {@code null} key
     * (as {@link java.net.HttpURLConnection#getHeaderFields()} reports it), so the key set contains {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<String>> headers = response.headers();
     * List<String> contentType = headers.get("Content-Type");   // null if the server sent "content-type"
     * }</pre>
     *
     * @return an unmodifiable map of header names to their values; an empty unmodifiable map if no headers were received (never {@code null})
     */
    public Map<String, List<String>> headers() {
        return headers;
    }

    /**
     * Returns a copy of the raw response body as a byte array.
     * Each call copies the supplied body to prevent external modification of the response state.
     * If the body was absent, this method returns a shared empty array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] rawData = response.body();
     * // Process raw bytes
     * }</pre>
     *
     * @return a copy of the response body as a byte array; an empty array if no body was received (never {@code null})
     */
    public byte[] body() {
        return body == null ? N.EMPTY_BYTE_ARRAY : copyBody(body);
    }

    /**
     * Deserializes the response body to the specified type.
     * The deserialization method is determined by the content format of the response
     * (derived from the {@code Content-Type} header). Supported types include:
     * <ul>
     *   <li>{@code String.class} - returns the body decoded with the response charset
     *       (selected by the client from the response headers, with the request charset as a fallback)</li>
     *   <li>{@code byte[].class} - returns a copy of the raw response bytes</li>
     *   <li>Any other class - deserializes based on content format (JSON, XML, Kryo,
     *       form URL-encoded). For unknown/{@code NONE} content formats a best-effort
     *       {@link N#convert(Object, Class) N.convert(Object, Class)} is attempted before falling through to the JSON parser. Arrays,
     *       {@link Collection} and {@link Map} targets go directly to the JSON parser, as in {@link HttpClient}.
     *       A JSON array served as {@code text/plain} still yields its elements. An empty or whitespace-only
     *       body yields an empty map for {@code Map.class}.</li>
     *   <li>{@code Object.class} with an unknown/{@code NONE} content format - a body whose text (ignoring surrounding
     *       whitespace) starts with <code>{</code> or {@code [} and is well-formed JSON is parsed into a
     *       {@link java.util.Map} or {@link java.util.List}; any other body (plain text, a JSON scalar such as
     *       {@code 123}, malformed JSON, or an empty body) is returned unchanged as the decoded {@code String}.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get as string
     * String text = response.body(String.class);
     *
     * // Get as custom object (assumes JSON response)
     * User user = response.body(User.class);
     *
     * // Get as raw bytes
     * byte[] data = response.body(byte[].class);
     * }</pre>
     *
     * @param <T> The type to deserialize to
     * @param resultClass The class of the expected response object. Must not be {@code null}.
     * @return The deserialized response body, or {@code null} if {@code resultClass} is {@code Void.class} or {@code void.class},
     *         or if this {@code HttpResponse} was constructed with a {@code null} body. When returned by {@link HttpClient}, {@code body}
     *         is never {@code null} (an empty response carries a zero-length byte array), which yields {@code ""} for {@code String.class},
     *         an empty array for {@code byte[].class}, and for other types whatever
     *         decoding empty text gives (for example an empty list for {@code List.class}, {@code null} for a bean)
     * @throws IllegalArgumentException if {@code resultClass} is {@code null}, or a non-null body has to be decoded with a parser that is not
     *         available (an XML body when no XML parser is on the classpath, or a Kryo body when Kryo is not available).
     * @throws RuntimeException if the non-null body cannot be decoded as the requested type by the selected content-format parser or converter.
     */
    @MayReturnNull
    public <T> T body(final Class<T> resultClass) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(resultClass, cs.resultClass);

        if (Void.class.equals(resultClass) || void.class.equals(resultClass) || body == null) {
            return null;
        }

        if (resultClass.equals(String.class)) {
            return (T) new String(body, respCharset);
        } else if (byte[].class.equals(resultClass)) {
            return (T) copyBody(body);
        } else {
            if (bodyFormat == ContentFormat.KRYO && HttpUtil.kryoParser != null) {
                return body.length == 0 ? N.defaultValueOf(resultClass) : HttpUtil.kryoParser.deserialize(new ByteArrayInputStream(body), resultClass);
            } else if (bodyFormat == ContentFormat.FORM_URL_ENCODED) {
                return URLEncodedUtil.decode(new String(body, respCharset), respCharset, resultClass);
            } else if (body.length > 0 && !isUntypedFormat(bodyFormat)) {
                // Every known format, XML included, is parsed from a Reader over the body. Note for XML: unlike
                // deserialize(String), the Reader parse stops at the end of the root element and does not reject content
                // after it (a second root element or trailing text), so such a malformed body is read as its first root.
                return HttpUtil.getParser(bodyFormat).deserialize(new InputStreamReader(new ByteArrayInputStream(body), respCharset), resultClass);
            } else {
                return decodeUntypedBody(new String(body, respCharset), bodyFormat, resultClass);
            }
        }
    }

    /**
     * Deserializes the response body to the specified parameterized type.
     * This method is useful for deserializing to generic types like {@code List<User>} or {@code Map<String, Object>}.
     * The body bytes are decoded using the charset selected by the client before parsing. The client
     * derives it from the response {@code Content-Type}, falling back to the request charset and then UTF-8.
     *
     * <p>For an unknown/{@code NONE} content format the rules of {@link #body(Class)} apply: a best-effort
     * {@link N#convert(Object, Type) N.convert(Object, Type)} is attempted before falling through to the JSON parser, except for arrays,
     * {@link Collection} and {@link Map} targets, which always go to the JSON parser. For example,
     * {@code Map<String, Integer>} receives an empty map for an empty or whitespace-only body. Request a
     * {@link LinkedHashMap} when entry order matters. An {@code Object} target is the
     * special case: a body whose text (ignoring surrounding whitespace) starts with <code>{</code> or {@code [} and
     * is well-formed JSON is parsed into a {@link java.util.Map} or {@link java.util.List}; any other body (plain
     * text, a JSON scalar such as {@code 123}, malformed JSON, or an empty body) is returned unchanged as the
     * decoded {@code String}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Deserialize to a list of users
     * Type<List<User>> listType = Type.of(new TypeReference<List<User>>() {});
     * List<User> users = response.body(listType);
     *
     * // Deserialize to a map
     * Type<Map<String, Object>> mapType = Type.of(new TypeReference<Map<String, Object>>() {});
     * Map<String, Object> data = response.body(mapType);
     *
     * // Alternative: pass the Type inline instead of via a local variable
     * List<User> users2 = response.body(Type.of(new TypeReference<List<User>>() {}));
     * }</pre>
     *
     * @param <T> The type to deserialize to
     * @param resultType The type information including generic parameters. Must not be {@code null}.
     * @return The deserialized response body, or {@code null} if {@code resultType} represents {@code Void.class} or {@code void.class},
     *         or if this {@code HttpResponse} was constructed with a {@code null} body.
     *         As with {@link #body(Class)}, a response returned by {@link HttpClient} holds an empty byte array when the server sent no body,
     *         which yields {@code ""} for a {@code String} type, an empty array for {@code byte[]}, and for other types whatever decoding
     *         empty text gives (for example an empty list for {@code List<String>})
     * @throws IllegalArgumentException if {@code resultType} is {@code null}, or a non-null body has to be decoded with a parser that is not
     *         available (an XML body when no XML parser is on the classpath, or a Kryo body when Kryo is not available).
     * @throws RuntimeException if the non-null body cannot be decoded as the requested type by the selected content-format parser or converter.
     */
    @MayReturnNull
    public <T> T body(final Type<T> resultType) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(resultType, cs.resultType);

        final Class<?> rawTarget = resultType.javaType();

        if (Void.class.equals(rawTarget) || void.class.equals(rawTarget) || body == null) {
            return null;
        }

        if (rawTarget.equals(String.class)) {
            return (T) new String(body, respCharset);
        } else if (rawTarget.equals(byte[].class)) {
            return (T) copyBody(body);
        } else {
            if (bodyFormat == ContentFormat.KRYO && HttpUtil.kryoParser != null) {
                return body.length == 0 ? resultType.defaultValue() : HttpUtil.kryoParser.deserialize(new ByteArrayInputStream(body), null, resultType);
            } else if (bodyFormat == ContentFormat.FORM_URL_ENCODED) {
                final String text = new String(body, respCharset);

                if (resultType.isMap()) {
                    if (resultType.isImmutable() || EnumMap.class.isAssignableFrom(rawTarget) || Map.class.equals(rawTarget)
                            || AbstractMap.class.equals(rawTarget)) {
                        return N.convert(URLEncodedUtil.decode(text, respCharset), resultType);
                    }

                    return N.convert(URLEncodedUtil.decode(text, respCharset, rawTarget), resultType);
                }

                return (T) InternalUtil.decodeUrlQueryToBean(text, respCharset, resultType.reflectType());
            } else if (ContentFormat.JSON.contentType().equals(bodyFormat.contentType())) {
                return body.length == 0 ? N.fromJson("", resultType)
                        : N.fromJson(new InputStreamReader(new ByteArrayInputStream(body), respCharset), resultType);
            } else if (ContentFormat.XML.contentType().equals(bodyFormat.contentType())) {
                // Ensure XML parser availability is validated via getParser (throws IllegalArgumentException instead of NPE).
                final var xmlParser = HttpUtil.getParser(bodyFormat);
                return body.length == 0 ? xmlParser.deserialize("", resultType)
                        : xmlParser.deserialize(new InputStreamReader(new ByteArrayInputStream(body), respCharset), resultType);
            } else if (body.length > 0 && !isUntypedFormat(bodyFormat)) {
                return HttpUtil.getParser(bodyFormat).deserialize(new InputStreamReader(new ByteArrayInputStream(body), respCharset), resultType);
            } else {
                // Same defensive path as body(Class): for NONE / compression-only / unknown formats, try a String
                // conversion before falling through to the JSON parser default.
                final String text = new String(body, respCharset);

                if (isUntypedFormat(bodyFormat) && Object.class.equals(rawTarget)) {
                    return (T) parseUntypedBodyOrText(text, bodyFormat);
                }

                if (isUntypedFormat(bodyFormat) && !isContainer(rawTarget)) {
                    try {
                        return N.convert(text, resultType);
                    } catch (final RuntimeException ignored) {
                        // Fall through to parser path for compound types.
                    }
                }
                return HttpUtil.getParser(bodyFormat).deserialize(text, resultType);
            }
        }
    }

    /** Reads an already decompressed response body for both URLConnection and OkHttp. The caller owns the stream. */
    static <T> T readBody(final InputStream input, final ContentFormat format, final Charset charset, final Class<T> resultClass) throws IOException {
        if (resultClass == String.class) {
            return resultClass.cast(IOUtil.readAllToString(input, charset));
        } else if (resultClass == byte[].class) {
            return resultClass.cast(IOUtil.readAllBytes(input));
        } else if (format == ContentFormat.FORM_URL_ENCODED) {
            return URLEncodedUtil.decode(IOUtil.readAllToString(input, charset), charset, resultClass);
        } else if (isUntypedFormat(format) && !isContainer(resultClass) && !Beans.isBeanClass(resultClass)) {
            return decodeUntypedBody(IOUtil.readAllToString(input, charset), format, resultClass);
        }

        final var parser = HttpUtil.getParser(format);
        // Stream parsers can reject empty input. Match body(Class) by using their empty-string defaults
        // for JSON and XML, and the result type's default for binary Kryo.
        final PushbackInputStream body = new PushbackInputStream(input, 1);
        final int firstByte = body.read();
        if (firstByte < 0) {
            return format == ContentFormat.KRYO ? N.defaultValueOf(resultClass) : parser.deserialize("", resultClass);
        }

        body.unread(firstByte);
        if (format == ContentFormat.KRYO) {
            return parser.deserialize(body, resultClass);
        }

        final BufferedReader reader = Objectory.createBufferedReader(IOUtil.newInputStreamReader(body, charset));
        try {
            return parser.deserialize(reader, resultClass);
        } finally {
            Objectory.recycle(reader);
        }
    }

    static <T> T decodeUntypedBody(final String text, final ContentFormat bodyFormat, final Class<T> resultClass) {
        if (isUntypedFormat(bodyFormat) && Object.class.equals(resultClass)) {
            return (T) parseUntypedBodyOrText(text, bodyFormat);
        }

        if (isUntypedFormat(bodyFormat) && !isContainer(resultClass)) {
            try {
                return N.convert(text, resultClass);
            } catch (final RuntimeException ignored) {
                // Fall through to parser path for compound types.
            }
        }

        return HttpUtil.getParser(bodyFormat).deserialize(text, resultClass);
    }

    /**
     * Decodes a body with no known content format for an {@code Object} target.
     *
     * <p>Bug fix: a JSON object or array is parsed into a {@code Map}/{@code List}, but any other body - plain text,
     * a JSON scalar such as {@code 123}, or an empty body - is returned as the raw text, as it always was. Routing
     * those to the JSON parser made {@code body(Object.class)} throw for plain-text responses and return
     * {@code null} for an empty one.</p>
     *
     * @param text the decoded body text
     * @param bodyFormat the untyped response format used to select the fallback parser
     * @return the parsed JSON object/array, or {@code text} itself
     */
    private static Object parseUntypedBodyOrText(final String text, final ContentFormat bodyFormat) {
        // The parser consumes the original text, so inspect its first token without copying the entire body.
        int start = 0;
        while (start < text.length() && Character.isWhitespace(text.charAt(start))) {
            start++;
        }

        if (start < text.length() && (text.charAt(start) == '{' || text.charAt(start) == '[')) {
            try {
                return HttpUtil.getParser(bodyFormat).deserialize(text, Object.class);
            } catch (final RuntimeException ignored) {
                // Not well-formed JSON: keep the raw text, as before.
            }
        }

        return text;
    }

    // Compression-only formats (GZIP, BR, SNAPPY, LZ4) carry no media type after decompression,
    // so they follow the same untyped/plain-text fallback as null and NONE.
    static boolean isUntypedFormat(final ContentFormat format) {
        return format == null || (format != ContentFormat.KRYO && format.contentType().isEmpty());
    }

    // N.convert can wrap a whole JSON array as a single element or turn blank text into a null map.
    // Use the same parser for containers in buffered responses and direct client reads.
    private static boolean isContainer(final Class<?> cls) {
        return cls.isArray() || Collection.class.isAssignableFrom(cls) || Map.class.isAssignableFrom(cls);
    }

    private static Map<String, List<String>> copyHeaders(final Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) {
            return Collections.emptyMap();
        }

        final Map<String, List<String>> copiedHeaders = LinkedHashMap.newLinkedHashMap(headers.size());

        for (final Map.Entry<String, List<String>> entry : headers.entrySet()) {
            final List<String> values = entry.getValue();
            final List<String> copiedValues;
            if (values == null) {
                copiedValues = null;
            } else if (values.isEmpty()) {
                copiedValues = Collections.emptyList();
            } else if (values.size() == 1) {
                copiedValues = Collections.singletonList(values.get(0));
            } else {
                copiedValues = Collections.unmodifiableList(new ArrayList<>(values));
            }
            copiedHeaders.put(entry.getKey(), copiedValues);
        }

        return Collections.unmodifiableMap(copiedHeaders);
    }

    private static byte[] copyBody(final byte[] body) {
        return body == null ? null : body.clone();
    }

    /**
     * Computes the hash code for this HttpResponse.
     * The hash code is based on the request URL, status code, message, headers, body format,
     * response charset, and body content.
     * Absent headers and bodies hash the same as empty ones, consistent with {@link #equals(Object)}.
     *
     * @return the hash code value for this object
     */
    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((requestUrl == null) ? 0 : requestUrl.hashCode());
        result = prime * result + statusCode;
        result = prime * result + ((message == null) ? 0 : message.hashCode());
        result = prime * result + headers().hashCode();
        result = prime * result + bodyFormat.hashCode();
        result = prime * result + respCharset.hashCode();
        return prime * result + Arrays.hashCode(body == null ? N.EMPTY_BYTE_ARRAY : body);
    }

    /**
     * Determines whether this HttpResponse is equal to another object.
     * Two HttpResponse objects are considered equal if they have the same request URL,
     * status code, message, headers, body format, response charset, and body content.
     * Absent headers and bodies compare equal to empty ones. Request and response timestamps
     * do not participate in the comparison.
     *
     * @param obj The object to compare with
     * @return {@code true} if the objects are equal, {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof HttpResponse other) {
            return N.equals(requestUrl, other.requestUrl) && statusCode == other.statusCode && N.equals(message, other.message)
                    && N.equals(headers(), other.headers()) && N.equals(bodyFormat, other.bodyFormat) && N.equals(respCharset, other.respCharset)
                    && Arrays.equals(body == null ? N.EMPTY_BYTE_ARRAY : body, other.body == null ? N.EMPTY_BYTE_ARRAY : other.body);
        }

        return false;
    }

    /**
     * Returns a string representation of this HttpResponse.
     * The string includes the status code, message, request URL, and elapsed time.
     *
     * <p><b>Example output:</b></p>
     * <pre>{@code
     * "HttpResponse{statusCode=200, message=OK, url=http://localhost:18080/users, elapsedTime=123}"
     * }</pre>
     *
     * @return a string representation of this object
     */
    @Override
    public String toString() {
        return "HttpResponse{statusCode=" + statusCode + ", message=" + message + ", url=" + requestUrl + ", elapsedTime="
                + (responseReceivedAtMillis - requestSentAtMillis) + '}';
    }
}
