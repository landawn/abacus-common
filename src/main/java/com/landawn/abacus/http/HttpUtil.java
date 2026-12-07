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

package com.landawn.abacus.http;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.Charset;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.cert.X509Certificate;
import java.text.DateFormat;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.HttpResponseException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.DeserializationConfig;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.parser.Parser;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.SerializationConfig;
import com.landawn.abacus.parser.XmlParser;
import com.landawn.abacus.util.AndroidUtil;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.LZ4BlockOutputStream;
import com.landawn.abacus.util.MoreExecutors;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * Internal utility class for HTTP operations. This class is not intended for direct use by application code.
 * It provides static utility methods for working with HTTP connections,
 * including content type/encoding handling, stream wrapping, and response validation.
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Content type and encoding detection</li>
 *   <li>Stream compression/decompression support</li>
 *   <li>Charset handling</li>
 *   <li>HTTP header utilities</li>
 *   <li>Response code validation</li>
 *   <li>SSL/TLS utilities</li>
 * </ul>
 *
 * <p>This class cannot be instantiated.</p>
 *
 * @see HttpClient
 * @see HttpRequest
 * @see HttpResponse
 * @see HttpSettings
 * @see ContentFormat
 */
@Internal
public final class HttpUtil {
    static final Executor DEFAULT_EXECUTOR;

    static {
        if (IOUtil.IS_PLATFORM_ANDROID) {
            DEFAULT_EXECUTOR = AndroidUtil.getThreadPoolExecutor();
        } else {
            // Daemon workers are essential here, not cosmetic: a shutdown hook (below) only runs once the JVM
            // has BEGUN shutting down, and on the natural-exit path that requires every non-daemon thread to
            // have ended. Non-daemon core workers parked in the queue never end, so a single async HTTP call
            // would keep the process alive forever and the hook meant to drain the pool would be unreachable
            // exactly when it is needed. Core-thread timeout lets an idle pool release its threads as well.
            final ThreadFactory defaultThreadFactory = Executors.defaultThreadFactory();
            final AtomicInteger threadIndex = new AtomicInteger();
            final ThreadFactory daemonThreadFactory = runnable -> {
                final Thread thread = defaultThreadFactory.newThread(runnable);
                thread.setName("abacus-http-async-" + threadIndex.incrementAndGet());
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY);
                return thread;
            };

            final ThreadPoolExecutor threadPoolExecutor = new ThreadPoolExecutor(//
                    N.max(64, IOUtil.CPU_CORES * 8), // coreThreadPoolSize
                    N.max(128, IOUtil.CPU_CORES * 16), // maxThreadPoolSize
                    180L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), daemonThreadFactory);

            threadPoolExecutor.allowCoreThreadTimeOut(true);

            DEFAULT_EXECUTOR = threadPoolExecutor;

            // Still useful on the System.exit path, where the hook does run and drains in-flight work
            // before the daemon workers are abandoned.
            MoreExecutors.addDelayedShutdownHook(threadPoolExecutor, 120, TimeUnit.SECONDS);
        }
    }

    static final AsyncExecutor DEFAULT_ASYNC_EXECUTOR = new AsyncExecutor(DEFAULT_EXECUTOR);

    /**
     * Default charset for HTTP operations (UTF-8).
     * This charset is used when no specific charset is specified in the Content-Type header.
     */
    public static final Charset DEFAULT_CHARSET = Charsets.UTF_8; // It should be utf-8 for web service or http call by default. // IOUtil.DEFAULT_CHARSET

    /**
     * Default content format for HTTP operations (JSON).
     * This format is used when no specific content format is specified.
     */
    public static final ContentFormat DEFAULT_CONTENT_FORMAT = ContentFormat.JSON;

    static final String JSON = "json";

    static final String XML = "xml";

    static final String GZIP = "gzip";

    static final String BR = "br";

    static final String SNAPPY = "snappy";

    static final String LZ4 = "lz4";

    static final String KRYO = "kryo";

    static final String URL_ENCODED = "www-form-urlencoded";

    static final JsonParser jsonParser = ParserFactory.createJsonParser();

    static final XmlParser xmlParser = ParserFactory.isXmlParserAvailable() ? ParserFactory.createXmlParser() : null;

    static final KryoParser kryoParser = ParserFactory.isKryoParserAvailable() ? ParserFactory.createKryoParser() : null;

    private static final Map<ContentFormat, Parser<?, ?>> contentFormat2Parser = new EnumMap<>(ContentFormat.class);

    static {
        contentFormat2Parser.put(ContentFormat.JSON, jsonParser);
        contentFormat2Parser.put(ContentFormat.JSON_LZ4, jsonParser);
        contentFormat2Parser.put(ContentFormat.JSON_SNAPPY, jsonParser);
        contentFormat2Parser.put(ContentFormat.JSON_GZIP, jsonParser);
        contentFormat2Parser.put(ContentFormat.JSON_BR, jsonParser);
        contentFormat2Parser.put(ContentFormat.XML, xmlParser);
        contentFormat2Parser.put(ContentFormat.XML_LZ4, xmlParser);
        contentFormat2Parser.put(ContentFormat.XML_SNAPPY, xmlParser);
        contentFormat2Parser.put(ContentFormat.XML_GZIP, xmlParser);
        contentFormat2Parser.put(ContentFormat.XML_BR, xmlParser);
        contentFormat2Parser.put(ContentFormat.FORM_URL_ENCODED, jsonParser);
        contentFormat2Parser.put(ContentFormat.KRYO, kryoParser);

        // by default
        contentFormat2Parser.put(ContentFormat.NONE, jsonParser);
        contentFormat2Parser.put(ContentFormat.LZ4, jsonParser);
        contentFormat2Parser.put(ContentFormat.SNAPPY, jsonParser);
        contentFormat2Parser.put(ContentFormat.GZIP, jsonParser);
        contentFormat2Parser.put(ContentFormat.BR, jsonParser);
    }

    private static final Map<String, Map<String, ContentFormat>> contentTypeEncoding2Format;

    private static final boolean[] HTTP_TOKEN_CHARS = new boolean[128];

    static {
        final Map<ContentFormat, String> contentFormat2Type = new EnumMap<>(ContentFormat.class);
        contentFormat2Type.put(ContentFormat.JSON, HttpHeaders.Values.APPLICATION_JSON);
        contentFormat2Type.put(ContentFormat.JSON_LZ4, HttpHeaders.Values.APPLICATION_JSON);
        contentFormat2Type.put(ContentFormat.JSON_SNAPPY, HttpHeaders.Values.APPLICATION_JSON);
        contentFormat2Type.put(ContentFormat.JSON_GZIP, HttpHeaders.Values.APPLICATION_JSON);
        contentFormat2Type.put(ContentFormat.JSON_BR, HttpHeaders.Values.APPLICATION_JSON);
        contentFormat2Type.put(ContentFormat.XML, HttpHeaders.Values.APPLICATION_XML);
        contentFormat2Type.put(ContentFormat.XML_LZ4, HttpHeaders.Values.APPLICATION_XML);
        contentFormat2Type.put(ContentFormat.XML_SNAPPY, HttpHeaders.Values.APPLICATION_XML);
        contentFormat2Type.put(ContentFormat.XML_GZIP, HttpHeaders.Values.APPLICATION_XML);
        contentFormat2Type.put(ContentFormat.XML_BR, HttpHeaders.Values.APPLICATION_XML);
        contentFormat2Type.put(ContentFormat.FORM_URL_ENCODED, HttpHeaders.Values.APPLICATION_URL_ENCODED);
        contentFormat2Type.put(ContentFormat.KRYO, HttpHeaders.Values.APPLICATION_KRYO);

        final Map<String, Map<String, ContentFormat>> outer = new HashMap<>(8);

        for (final Map.Entry<ContentFormat, String> entry : contentFormat2Type.entrySet()) {
            final Map<String, ContentFormat> contentEncoding2Format = outer.computeIfAbsent(entry.getValue(), k -> new HashMap<>(8));

            if (Strings.containsIgnoreCase(entry.getKey().name(), GZIP)) {
                contentEncoding2Format.put(GZIP, entry.getKey());
            } else if (Strings.containsIgnoreCase(entry.getKey().name(), BR)) {
                contentEncoding2Format.put(BR, entry.getKey());
            } else if (Strings.containsIgnoreCase(entry.getKey().name(), SNAPPY)) {
                contentEncoding2Format.put(SNAPPY, entry.getKey());
            } else if (Strings.containsIgnoreCase(entry.getKey().name(), LZ4)) {
                contentEncoding2Format.put(LZ4, entry.getKey());
            } else {
                if (Strings.containsIgnoreCase(entry.getKey().name(), KRYO)) {
                    contentEncoding2Format.put(KRYO, entry.getKey());
                }
                contentEncoding2Format.put(Strings.EMPTY, entry.getKey());
            }
        }

        final Map<String, ContentFormat> emptyTypeFormats = outer.computeIfAbsent(Strings.EMPTY, k -> new HashMap<>(8));
        emptyTypeFormats.put(GZIP, ContentFormat.GZIP);
        emptyTypeFormats.put(BR, ContentFormat.BR);
        emptyTypeFormats.put(SNAPPY, ContentFormat.SNAPPY);
        emptyTypeFormats.put(LZ4, ContentFormat.LZ4);
        emptyTypeFormats.put(KRYO, ContentFormat.KRYO);
        emptyTypeFormats.put(Strings.EMPTY, ContentFormat.NONE);

        outer.replaceAll((k, v) -> Collections.unmodifiableMap(v));
        contentTypeEncoding2Format = Collections.unmodifiableMap(outer);

        for (char c = '0'; c <= '9'; c++) {
            HTTP_TOKEN_CHARS[c] = true;
        }
        for (char c = 'A'; c <= 'Z'; c++) {
            HTTP_TOKEN_CHARS[c] = true;
        }
        for (char c = 'a'; c <= 'z'; c++) {
            HTTP_TOKEN_CHARS[c] = true;
        }
        final String symbols = "!#$%&'*+-.^_`|~";
        for (int i = 0; i < symbols.length(); i++) {
            HTTP_TOKEN_CHARS[symbols.charAt(i)] = true;
        }
    }

    /**
     * Maximum number of bytes read from an error response body when building an
     * {@link HttpResponseException}. Bounded so that a large error page cannot be materialized into
     * an exception; {@link HttpResponseException#responseBody()} exposes what was captured.
     */
    public static final int MAX_ERROR_BODY_SIZE = 4096;

    /** Maximum number of error-body characters rendered into an exception <i>message</i>. */
    public static final int MAX_ERROR_BODY_IN_MESSAGE = 1024;

    private HttpUtil() {
        // Utility class - prevent instantiation
    }

    /**
     * Checks if the HTTP response code indicates success.
     * A response code is considered successful if it's in the range [200, 300).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection connection = (HttpURLConnection) new URL("http://localhost:18080/users").openConnection();
     * if (HttpUtil.isSuccessfulResponseCode(connection.getResponseCode())) {
     *     // Process successful response
     * }
     * }</pre>
     *
     * @param code The HTTP response code to check
     * @return {@code true} if the code indicates success, {@code false} otherwise
     * @see HttpResponse#isSuccessful()
     */
    public static boolean isSuccessfulResponseCode(final int code) {
        return code >= 200 && code < 300;
    }

    /**
     * Returns whether a response can contain a message body, independently of its representation headers.
     *
     * @param requestMethod the request method, or {@code null} if unknown
     * @param statusCode the response status code
     * @return {@code false} for HEAD, informational, 204, 205, and 304 responses, and successful CONNECT responses
     */
    public static boolean hasResponseBody(final String requestMethod, final int statusCode) {
        return !"HEAD".equalsIgnoreCase(requestMethod) && statusCode >= 200 && statusCode != 204 && statusCode != 205 && statusCode != 304
                && !("CONNECT".equalsIgnoreCase(requestMethod) && statusCode < 300);
    }

    /**
     * Validates an HTTP header key-value pair.
     * Checks that the name consists only of HTTP {@code token} characters and that the value
     * contains no prohibited control characters. Obsolete line folding ({@code CRLF SP/HTAB}) is
     * rejected: RFC 7230 allows recipients to interpret legacy folded fields, but senders must not
     * generate them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Valid headers
     * boolean valid1 = HttpUtil.isValidHttpHeader("Content-Type", "application/json");  // true
     * boolean valid2 = HttpUtil.isValidHttpHeader("Authorization", "Bearer token123");  // true
     *
     * // Invalid headers
     * boolean invalid1 = HttpUtil.isValidHttpHeader("", "value");                           // false (empty key)
     * boolean invalid2 = HttpUtil.isValidHttpHeader("Key:Name", "value");                   // false (contains colon)
     * boolean invalid3 = HttpUtil.isValidHttpHeader("Key\nName", "value");                  // false (contains line separator)
     * boolean invalid4 = HttpUtil.isValidHttpHeader("Key", "value\nwithout continuation");  // false (unescaped newline)
     * }</pre>
     *
     * @param key The header key to validate
     * @param value The header value to validate
     * @return {@code true} if the header is valid, {@code false} otherwise
     */
    public static boolean isValidHttpHeader(final String key, final String value) {
        if (Strings.isEmpty(key)) {
            return false;
        }

        for (int i = 0, len = key.length(); i < len; i++) {
            if (!isHttpTokenChar(key.charAt(i))) {
                return false;
            }
        }

        if (value != null) {
            for (int i = 0, len = value.length(); i < len; i++) {
                final char ch = value.charAt(i);

                if ((ch < 0x20 && ch != '\t') || ch == 0x7f) {
                    return false;
                }
            }
        }

        return true;
    }

    private static boolean isHttpTokenChar(final char ch) {
        return ch < 128 && HTTP_TOKEN_CHARS[ch];
    }

    /**
     * Reads an HTTP header value from various object types.
     * This is the read-side counterpart of {@link HttpHeaders#valueOf(Object)} and delegates the
     * actual coercion to it so that the string form of a header value (separator, {@link Date}/
     * {@link java.time.Instant} HTTP-date formatting, {@code Collection} joining) is single-sourced. The only
     * difference is the {@code null} contract: a {@code null} value is returned as {@code null} here
     * (used as the "header absent" sentinel by the {@code getXxx(...)} reader family), whereas
     * {@link HttpHeaders#valueOf(Object)} maps {@code null} to an empty string.
     *
     * <p>{@link java.util.Collection} values are joined with {@code ", "} (a single-element collection yields
     * that element's string form; a {@code null} element renders as the literal {@code null});
     * {@link Date}/{@link java.time.Instant} values are HTTP-date formatted. Arrays are <i>not</i> joined:
     * they fall through to {@code N.stringOf} and render as a JSON array literal such as
     * {@code ["a", "b"]} - pass a {@code Collection} when a comma-joined header value is wanted.</p>
     *
     * <p>This method takes no header name and is therefore field-agnostic: the {@code ", "} separator is used
     * for every field. Of its callers here, {@code getContentEncoding}, {@code getAccept},
     * {@code getAcceptEncoding} and {@code getAcceptCharset} read comma-separated list fields (RFC 9110
     * &sect;5.6.1), for which that separator is correct; {@code getContentType} reads a singleton field, where a
     * {@code Collection} value is malformed under any separator. Use {@link HttpHeaders#valueOf(String, Object)}
     * instead when the header name is known and the field may have a list grammar of its own, such as
     * {@code Cookie}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Single value
     * String header1 = HttpUtil.readHttpHeaderValue("text/plain");
     *
     * // Multiple values
     * List<String> values = Arrays.asList("gzip", "deflate");
     * String header2 = HttpUtil.readHttpHeaderValue(values);   // "gzip, deflate"
     * }</pre>
     *
     * @param value The header value (can be {@code null}, String, Collection, or any object)
     * @return The header value as a string, or {@code null} if value is null
     * @throws ArithmeticException if {@code value} is an {@link java.time.Instant} whose epoch-millisecond value overflows a {@code long}
     * @see HttpHeaders#valueOf(Object)
     * @see HttpHeaders#valueOf(String, Object)
     */
    @MayReturnNull
    public static String readHttpHeaderValue(final Object value) throws ArithmeticException {
        if (value == null) {
            return null;
        }

        return HttpHeaders.valueOf(value);
    }

    /**
     * Gets the Content-Type header value from HTTP headers.
     * Performs a case-insensitive lookup so it works with maps populated from
     * {@link HttpURLConnection#getHeaderFields()}, which preserves the casing the server
     * sent on the wire (often non-canonical like {@code "CONTENT-TYPE"}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> headers = new HashMap<>();
     * headers.put("Content-Type", "application/json");
     * String contentType = HttpUtil.getContentType(headers);  // "application/json"
     *
     * // Works with any casing
     * Map<String, String> shouty = new HashMap<>();
     * shouty.put("CONTENT-TYPE", "text/html");
     * contentType = HttpUtil.getContentType(shouty);  // "text/html"
     * }</pre>
     *
     * <p>If a map somehow holds the same header under several spellings, the exact canonical name
     * ({@code "Content-Type"}) wins, then the all-lowercase spelling, and only then an arbitrary
     * case-insensitive match.</p>
     *
     * @param httpHeaders The HTTP headers map; may be {@code null}
     * @return The Content-Type value, or {@code null} if not found (or if {@code httpHeaders} is {@code null})
     */
    @MayReturnNull
    public static String getContentType(final Map<String, ?> httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders, HttpHeaders.Names.CONTENT_TYPE, HttpHeaders.Names.L_CONTENT_TYPE));
    }

    /**
     * Gets the Content-Type header value from HttpHeaders.
     * Performs a case-insensitive lookup of the "Content-Type" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create();
     * headers.set("Content-Type", "application/xml");
     * String contentType = HttpUtil.getContentType(headers);  // "application/xml"
     * }</pre>
     *
     * @param httpHeaders The HttpHeaders object
     * @return The Content-Type value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getContentType(final HttpHeaders httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders.map, HttpHeaders.Names.CONTENT_TYPE, HttpHeaders.Names.L_CONTENT_TYPE));
    }

    /**
     * Gets the Content-Type from HttpSettings.
     * Extracts the Content-Type from the headers within the settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .header("Content-Type", "application/json");
     * String contentType = HttpUtil.getContentType(settings);  // "application/json"
     * }</pre>
     *
     * @param httpSettings The HttpSettings object
     * @return The Content-Type value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getContentType(final HttpSettings httpSettings) {
        if (httpSettings == null || httpSettings.headersOrNull() == null) {
            return null;
        }

        return getContentType(httpSettings.headersOrNull());
    }

    /**
     * Gets the Content-Type from the response headers of an HttpURLConnection.
     * Extracts the Content-Type from the connection's response header fields.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.connect();
     * String contentType = HttpUtil.getContentType(conn);  // "application/json", for example
     * }</pre>
     *
     * @param connection The HTTP connection
     * @return The Content-Type value from the response headers, or {@code null} if not found
     * @throws IllegalArgumentException if {@code connection} is {@code null}.
     */
    @MayReturnNull
    public static String getContentType(final HttpURLConnection connection) throws IllegalArgumentException {
        N.checkArgNotNull(connection, cs.connection);

        return getContentType(connection.getHeaderFields());
    }

    /**
     * Gets the Content-Encoding header value from HTTP headers.
     * Performs a case-insensitive lookup of the "Content-Encoding" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> headers = new HashMap<>();
     * headers.put("Content-Encoding", "gzip");
     * String encoding = HttpUtil.getContentEncoding(headers);  // "gzip"
     *
     * // Works with either case
     * Map<String, String> lower = new HashMap<>();
     * lower.put("content-encoding", "deflate");
     * encoding = HttpUtil.getContentEncoding(lower);  // "deflate"
     * }</pre>
     *
     * <p>If a map somehow holds the same header under several spellings, the exact canonical name
     * ({@code "Content-Encoding"}) wins, then the all-lowercase spelling, and only then an arbitrary
     * case-insensitive match.</p>
     *
     * @param httpHeaders The HTTP headers map; may be {@code null}
     * @return The Content-Encoding value, or {@code null} if not found (or if {@code httpHeaders} is {@code null})
     */
    @MayReturnNull
    public static String getContentEncoding(final Map<String, ?> httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders, HttpHeaders.Names.CONTENT_ENCODING, HttpHeaders.Names.L_CONTENT_ENCODING));
    }

    /**
     * Gets the Content-Encoding header value from HttpHeaders.
     * Performs a case-insensitive lookup of the "Content-Encoding" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create();
     * headers.set("Content-Encoding", "gzip");
     * String encoding = HttpUtil.getContentEncoding(headers);  // "gzip"
     * }</pre>
     *
     * @param httpHeaders The HttpHeaders object
     * @return The Content-Encoding value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getContentEncoding(final HttpHeaders httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders.map, HttpHeaders.Names.CONTENT_ENCODING, HttpHeaders.Names.L_CONTENT_ENCODING));
    }

    /**
     * Gets the Content-Encoding from HttpSettings.
     * Extracts the Content-Encoding from the headers within the settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .header("Content-Encoding", "gzip");
     * String encoding = HttpUtil.getContentEncoding(settings);  // "gzip"
     * }</pre>
     *
     * @param httpSettings The HttpSettings object
     * @return The Content-Encoding value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getContentEncoding(final HttpSettings httpSettings) {
        if (httpSettings == null || httpSettings.headersOrNull() == null) {
            return null;
        }

        return getContentEncoding(httpSettings.headersOrNull());
    }

    /**
     * Gets the Content-Encoding from the response headers of an HttpURLConnection.
     * Extracts the Content-Encoding from the connection's response header fields.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.connect();
     * String encoding = HttpUtil.getContentEncoding(conn);  // "gzip", for example
     * }</pre>
     *
     * @param connection The HTTP connection
     * @return The Content-Encoding value from the response headers, or {@code null} if not found
     * @throws IllegalArgumentException if {@code connection} is {@code null}.
     */
    @MayReturnNull
    public static String getContentEncoding(final HttpURLConnection connection) throws IllegalArgumentException {
        N.checkArgNotNull(connection, cs.connection);

        return getContentEncoding(connection.getHeaderFields());
    }

    /**
     * Gets the Accept header value from HTTP headers.
     * Performs a case-insensitive lookup of the "Accept" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> headers = new HashMap<>();
     * headers.put("Accept", "application/json");
     * String accept = HttpUtil.getAccept(headers);  // "application/json"
     *
     * // Works with either case
     * Map<String, String> lower = new HashMap<>();
     * lower.put("accept", "text/html");
     * accept = HttpUtil.getAccept(lower);  // "text/html"
     * }</pre>
     *
     * <p>If a map somehow holds the same header under several spellings, the exact canonical name
     * ({@code "Accept"}) wins, then the all-lowercase spelling, and only then an arbitrary
     * case-insensitive match.</p>
     *
     * @param httpHeaders The HTTP headers map; may be {@code null}
     * @return The Accept value, or {@code null} if not found (or if {@code httpHeaders} is {@code null})
     */
    @MayReturnNull
    public static String getAccept(final Map<String, ?> httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders, HttpHeaders.Names.ACCEPT, HttpHeaders.Names.L_ACCEPT));
    }

    /**
     * Gets the Accept header value from HttpHeaders.
     * Performs a case-insensitive lookup of the "Accept" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create();
     * headers.set("Accept", "application/json");
     * String accept = HttpUtil.getAccept(headers);  // "application/json"
     * }</pre>
     *
     * @param httpHeaders The HttpHeaders object
     * @return The Accept value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getAccept(final HttpHeaders httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders.map, HttpHeaders.Names.ACCEPT, HttpHeaders.Names.L_ACCEPT));
    }

    /**
     * Gets the Accept header from HttpSettings.
     * Extracts the Accept header from the headers within the settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .header("Accept", "application/xml");
     * String accept = HttpUtil.getAccept(settings);  // "application/xml"
     * }</pre>
     *
     * @param httpSettings The HttpSettings object
     * @return The Accept value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getAccept(final HttpSettings httpSettings) {
        if (httpSettings == null || httpSettings.headersOrNull() == null) {
            return null;
        }

        return getAccept(httpSettings.headersOrNull());
    }

    /**
     * Gets the Accept header from the response headers of an HttpURLConnection.
     * Extracts the Accept header from the connection's response header fields.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.connect();
     * String accept = HttpUtil.getAccept(conn);
     * }</pre>
     *
     * @param connection The HTTP connection
     * @return The Accept value from the response headers, or {@code null} if not found
     * @throws IllegalArgumentException if {@code connection} is {@code null}.
     */
    @MayReturnNull
    public static String getAccept(final HttpURLConnection connection) throws IllegalArgumentException {
        N.checkArgNotNull(connection, cs.connection);

        return getAccept(connection.getHeaderFields());
    }

    /**
     * Gets the Accept-Encoding header value from HTTP headers.
     * Performs a case-insensitive lookup of the "Accept-Encoding" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> headers = new HashMap<>();
     * headers.put("Accept-Encoding", "gzip, deflate");
     * String acceptEncoding = HttpUtil.getAcceptEncoding(headers);  // "gzip, deflate"
     *
     * // Works with either case
     * Map<String, String> lower = new HashMap<>();
     * lower.put("accept-encoding", "br");
     * acceptEncoding = HttpUtil.getAcceptEncoding(lower);  // "br"
     * }</pre>
     *
     * <p>If a map somehow holds the same header under several spellings, the exact canonical name
     * ({@code "Accept-Encoding"}) wins, then the all-lowercase spelling, and only then an arbitrary
     * case-insensitive match.</p>
     *
     * @param httpHeaders The HTTP headers map; may be {@code null}
     * @return The Accept-Encoding value, or {@code null} if not found (or if {@code httpHeaders} is {@code null})
     */
    @MayReturnNull
    public static String getAcceptEncoding(final Map<String, ?> httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders, HttpHeaders.Names.ACCEPT_ENCODING, HttpHeaders.Names.L_ACCEPT_ENCODING));
    }

    /**
     * Gets the Accept-Encoding header value from HttpHeaders.
     * Performs a case-insensitive lookup of the "Accept-Encoding" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create();
     * headers.set("Accept-Encoding", "gzip, deflate");
     * String acceptEncoding = HttpUtil.getAcceptEncoding(headers);  // "gzip, deflate"
     * }</pre>
     *
     * @param httpHeaders The HttpHeaders object
     * @return The Accept-Encoding value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getAcceptEncoding(final HttpHeaders httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders.map, HttpHeaders.Names.ACCEPT_ENCODING, HttpHeaders.Names.L_ACCEPT_ENCODING));
    }

    /**
     * Gets the Accept-Encoding header from HttpSettings.
     * Extracts the Accept-Encoding header from the headers within the settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .header("Accept-Encoding", "gzip");
     * String acceptEncoding = HttpUtil.getAcceptEncoding(settings);  // "gzip"
     * }</pre>
     *
     * @param httpSettings The HttpSettings object
     * @return The Accept-Encoding value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getAcceptEncoding(final HttpSettings httpSettings) {
        if (httpSettings == null || httpSettings.headersOrNull() == null) {
            return null;
        }

        return getAcceptEncoding(httpSettings.headersOrNull());
    }

    /**
     * Gets the Accept-Encoding header from the response headers of an HttpURLConnection.
     * Extracts the Accept-Encoding header from the connection's response header fields.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.connect();
     * String acceptEncoding = HttpUtil.getAcceptEncoding(conn);
     * }</pre>
     *
     * @param connection The HTTP connection
     * @return The Accept-Encoding value from the response headers, or {@code null} if not found
     * @throws IllegalArgumentException if {@code connection} is {@code null}.
     */
    @MayReturnNull
    public static String getAcceptEncoding(final HttpURLConnection connection) throws IllegalArgumentException {
        N.checkArgNotNull(connection, cs.connection);

        return getAcceptEncoding(connection.getHeaderFields());
    }

    /**
     * Gets the Accept-Charset header value from HTTP headers.
     * Performs a case-insensitive lookup of the "Accept-Charset" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> headers = new HashMap<>();
     * headers.put("Accept-Charset", "utf-8");
     * String acceptCharset = HttpUtil.getAcceptCharset(headers);  // "utf-8"
     *
     * // Works with either case
     * Map<String, String> lower = new HashMap<>();
     * lower.put("accept-charset", "iso-8859-1");
     * acceptCharset = HttpUtil.getAcceptCharset(lower);  // "iso-8859-1"
     * }</pre>
     *
     * <p>If a map somehow holds the same header under several spellings, the exact canonical name
     * ({@code "Accept-Charset"}) wins, then the all-lowercase spelling, and only then an arbitrary
     * case-insensitive match.</p>
     *
     * @param httpHeaders The HTTP headers map; may be {@code null}
     * @return The Accept-Charset value, or {@code null} if not found (or if {@code httpHeaders} is {@code null})
     */
    @MayReturnNull
    public static String getAcceptCharset(final Map<String, ?> httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders, HttpHeaders.Names.ACCEPT_CHARSET, HttpHeaders.Names.L_ACCEPT_CHARSET));
    }

    /**
     * Gets the Accept-Charset header value from HttpHeaders.
     * Performs a case-insensitive lookup of the "Accept-Charset" header name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create();
     * headers.set("Accept-Charset", "utf-8");
     * String acceptCharset = HttpUtil.getAcceptCharset(headers);  // "utf-8"
     * }</pre>
     *
     * @param httpHeaders The HttpHeaders object
     * @return The Accept-Charset value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getAcceptCharset(final HttpHeaders httpHeaders) {
        if (httpHeaders == null) {
            return null;
        }

        return readHttpHeaderValue(findHeaderValueCaseInsensitive(httpHeaders.map, HttpHeaders.Names.ACCEPT_CHARSET, HttpHeaders.Names.L_ACCEPT_CHARSET));
    }

    /**
     * Gets the Accept-Charset header from HttpSettings.
     * Extracts the Accept-Charset header from the headers within the settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .header("Accept-Charset", "utf-8");
     * String acceptCharset = HttpUtil.getAcceptCharset(settings);  // "utf-8"
     * }</pre>
     *
     * @param httpSettings The HttpSettings object
     * @return The Accept-Charset value, or {@code null} if not found
     */
    @MayReturnNull
    public static String getAcceptCharset(final HttpSettings httpSettings) {
        if (httpSettings == null || httpSettings.headersOrNull() == null) {
            return null;
        }

        return getAcceptCharset(httpSettings.headersOrNull());
    }

    /**
     * Gets the Accept-Charset header from the response headers of an HttpURLConnection.
     * Extracts the Accept-Charset header from the connection's response header fields.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.connect();
     * String acceptCharset = HttpUtil.getAcceptCharset(conn);
     * }</pre>
     *
     * @param connection The HTTP connection
     * @return The Accept-Charset value from the response headers, or {@code null} if not found
     * @throws IllegalArgumentException if {@code connection} is {@code null}.
     */
    @MayReturnNull
    public static String getAcceptCharset(final HttpURLConnection connection) throws IllegalArgumentException {
        N.checkArgNotNull(connection, cs.connection);

        return getAcceptCharset(connection.getHeaderFields());
    }

    /**
     * Gets the content type string for a ContentFormat.
     * For example, {@link ContentFormat#JSON} returns {@code "application/json"}.
     *
     * <p><b>Absent sentinel:</b> this {@link ContentFormat} overload returns the empty string
     * {@code ""} for an absent/unmapped value, whereas the header-reading overloads
     * ({@link #getContentType(Map)}, {@link #getContentType(HttpHeaders)}, etc.) return {@code null}.
     * The split is intentional: this method maps a known enum to a fixed type string (never absent in
     * the {@code null}-meaningful sense), while the readers signal a missing header with {@code null}.
     * Both empty-string and {@code null} are treated as "no content type" by callers
     * (via {@link Strings#isEmpty(CharSequence)}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = HttpUtil.getContentType(ContentFormat.JSON);         // returns "application/json"
     * String xmlGzip = HttpUtil.getContentType(ContentFormat.XML_GZIP);  // returns "application/xml"
     * String none = HttpUtil.getContentType(ContentFormat.NONE);         // returns "" (empty string)
     * }</pre>
     *
     * @param contentFormat The content format
     * @return The content type string, or an empty string {@code ""} if {@code contentFormat} is {@code null},
     *         {@link ContentFormat#NONE}, or a format that has no associated content type
     */
    public static String getContentType(final ContentFormat contentFormat) {
        if (contentFormat == null || contentFormat == ContentFormat.NONE) {
            return Strings.EMPTY;
        }

        return contentFormat.contentType();
    }

    /**
     * Gets the content encoding string for a ContentFormat.
     * For example, {@link ContentFormat#JSON_GZIP} returns {@code "gzip"}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String gzip = HttpUtil.getContentEncoding(ContentFormat.JSON_GZIP);  // returns "gzip"
     * String lz4 = HttpUtil.getContentEncoding(ContentFormat.XML_LZ4);     // returns "lz4"
     * String none = HttpUtil.getContentEncoding(ContentFormat.JSON);       // returns "" (no compression)
     * }</pre>
     *
     * @param contentFormat The content format
     * @return The content encoding string, or an empty string {@code ""} if {@code contentFormat} is {@code null},
     *         {@link ContentFormat#NONE}, or a format that uses no compression
     */
    public static String getContentEncoding(final ContentFormat contentFormat) {
        if (contentFormat == null || contentFormat == ContentFormat.NONE) {
            return Strings.EMPTY;
        }

        return contentFormat.contentEncoding();
    }

    /**
     * Determines the ContentFormat from content type and encoding strings.
     * This method matches the content type and encoding to find the appropriate ContentFormat.
     * A comma-separated {@code Content-Encoding} value is parsed as coding tokens; known codings
     * are matched case-insensitively as complete tokens (with {@code x-gzip} accepted as a legacy
     * alias), so an unrelated coding that merely contains a known name is not misclassified. Since
     * {@link ContentFormat} represents only one coding, a value containing several recognized
     * codings selects one by this method's fixed priority: gzip, Brotli, Snappy, LZ4, then Kryo.
     * This method does not represent or decode a stack of content codings.
     * Content types are matched by media subtype (including structured suffixes such as
     * {@code application/problem+json}), rather than by an arbitrary substring; for example,
     * {@code application/jsonp} is not treated as JSON.
     *
     * <p>Only the codings {@code gzip} ({@code x-gzip}), {@code br}, {@code snappy}, {@code lz4} and
     * {@code kryo} are recognized. Note that {@code application/x-www-form-urlencoded} and
     * {@code application/kryo} have no compressed {@link ContentFormat} variants, so pairing them with
     * {@code gzip}/{@code br}/{@code snappy}/{@code lz4} returns {@link ContentFormat#NONE}. Any other
     * coding - for example {@code deflate}, {@code compress}, {@code zstd} or
     * {@code identity} - is treated as identity: the returned format carries no compression and
     * {@link #wrapInputStream(InputStream, ContentFormat)} hands the still-encoded bytes through
     * unchanged, which then fail in the parser. Do not advertise such codings in
     * {@code Accept-Encoding} when the response is to be deserialized by this library; see
     * {@link HttpSettings#setContentEncoding(String)} for the request-side counterpart.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ContentFormat format = HttpUtil.getContentFormat("application/json", "gzip");
     * // Returns ContentFormat.JSON_GZIP
     * }</pre>
     *
     * @param contentType The content type (e.g., "application/json")
     * @param contentEncoding The content encoding (e.g., "gzip")
     * @return The matching ContentFormat, or ContentFormat.NONE if no match is found
     */
    public static ContentFormat getContentFormat(String contentType, String contentEncoding) {
        if (contentType == null) {
            contentType = Strings.EMPTY;
        }

        if (contentEncoding == null) {
            contentEncoding = Strings.EMPTY;
        }

        final int parameterIndex = contentType.indexOf(';');
        final String mediaType = (parameterIndex < 0 ? contentType : contentType.substring(0, parameterIndex)).trim().toLowerCase(Locale.ROOT);
        Map<String, ContentFormat> contentEncoding2Format = contentTypeEncoding2Format.get(mediaType);

        if (contentEncoding2Format == null) {
            if (hasMediaSubtype(mediaType, JSON)) {
                contentEncoding2Format = contentTypeEncoding2Format.get(HttpHeaders.Values.APPLICATION_JSON);
            } else if (hasMediaSubtype(mediaType, XML)) {
                contentEncoding2Format = contentTypeEncoding2Format.get(HttpHeaders.Values.APPLICATION_XML);
            } else if (hasMediaSubtype(mediaType, URL_ENCODED)) {
                contentEncoding2Format = contentTypeEncoding2Format.get(HttpHeaders.Values.APPLICATION_URL_ENCODED);
            } else if (hasMediaSubtype(mediaType, KRYO)) {
                contentEncoding2Format = contentTypeEncoding2Format.get(HttpHeaders.Values.APPLICATION_KRYO);
            }
        }

        if (contentEncoding2Format == null) {
            contentEncoding2Format = contentTypeEncoding2Format.get(Strings.EMPTY);
        }

        ContentFormat contentFormat = contentEncoding2Format.get(contentEncoding);

        if (contentFormat == null) {
            if (containsContentEncoding(contentEncoding, GZIP)) {
                contentFormat = contentEncoding2Format.get(GZIP);
            } else if (containsContentEncoding(contentEncoding, BR)) {
                contentFormat = contentEncoding2Format.get(BR);
            } else if (containsContentEncoding(contentEncoding, SNAPPY)) {
                contentFormat = contentEncoding2Format.get(SNAPPY);
            } else if (containsContentEncoding(contentEncoding, LZ4)) {
                contentFormat = contentEncoding2Format.get(LZ4);
            } else if (containsContentEncoding(contentEncoding, KRYO)) {
                contentFormat = contentEncoding2Format.get(KRYO);
            } else {
                contentFormat = contentEncoding2Format.get(Strings.EMPTY);
            }
        }

        return contentFormat == null ? ContentFormat.NONE : contentFormat;
    }

    /** Returns whether the normalized media type has the requested subtype, its legacy {@code x-} alias, or a structured subtype suffix. */
    private static boolean hasMediaSubtype(final String mediaType, final String expectedSubtype) {
        final int slashIndex = mediaType.indexOf('/');

        if (slashIndex < 0 || slashIndex == mediaType.length() - 1) {
            return false;
        }

        final String subtype = mediaType.substring(slashIndex + 1).trim();

        return subtype.equals(expectedSubtype) || subtype.equals("x-" + expectedSubtype) || subtype.endsWith("+" + expectedSubtype);
    }

    /**
     * Tests a comma-separated {@code Content-Encoding} field for an exact coding token.
     * Substring matching is deliberately avoided: for example, the unknown coding
     * {@code zebra} must not be interpreted as Brotli merely because it contains
     * {@code br}. The historical {@code x-gzip} alias is accepted for gzip.
     */
    private static boolean containsContentEncoding(final String contentEncoding, final String expectedEncoding) {
        if (Strings.isEmpty(contentEncoding)) {
            return false;
        }

        final int len = contentEncoding.length();
        int fromIndex = 0;

        while (fromIndex <= len) {
            final int commaIndex = contentEncoding.indexOf(',', fromIndex);
            final int toIndex = commaIndex < 0 ? len : commaIndex;

            int start = fromIndex;
            int end = toIndex;

            while (start < end && contentEncoding.charAt(start) <= ' ') {
                start++;
            }

            while (end > start && contentEncoding.charAt(end - 1) <= ' ') {
                end--;
            }

            final int tokenLen = end - start;

            if ((tokenLen == expectedEncoding.length() && contentEncoding.regionMatches(true, start, expectedEncoding, 0, tokenLen))
                    || (GZIP.equals(expectedEncoding) && tokenLen == 6 && contentEncoding.regionMatches(true, start, "x-gzip", 0, 6))) {
                return true;
            }

            if (commaIndex < 0) {
                break;
            }

            fromIndex = commaIndex + 1;
        }

        return false;
    }

    /**
     * Gets the ContentFormat from an HttpURLConnection.
     * Determines the format based on the Content-Type and Content-Encoding headers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.connect();
     * ContentFormat format = HttpUtil.getContentFormat(conn);
     * // For a "Content-Type: application/json" + "Content-Encoding: gzip" response,
     * // returns ContentFormat.JSON_GZIP (when executed against a live server)
     * }</pre>
     *
     * @param connection The HTTP connection
     * @return The ContentFormat, or ContentFormat.NONE if not determined
     * @throws IllegalArgumentException if {@code connection} is {@code null}.
     */
    public static ContentFormat getContentFormat(final HttpURLConnection connection) throws IllegalArgumentException {
        N.checkArgNotNull(connection, cs.connection);

        return getContentFormat(getContentType(connection), getContentEncoding(connection));
    }

    /**
     * Gets the response ContentFormat based on response headers and request format.
     * If the response doesn't specify a Content-Type, falls back to the request format's content type
     * ({@code "application/kryo"} for {@link ContentFormat#KRYO}, whose {@link ContentFormat#contentType()} is empty).
     * The Content-Encoding is always taken from the response headers (no fallback) to avoid
     * incorrectly applying decompression to a response that wasn't compressed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> respHeaders = new HashMap<>();
     * respHeaders.put("Content-Type", "application/json");
     * respHeaders.put("Content-Encoding", "gzip");
     * ContentFormat format = HttpUtil.getResponseContentFormat(respHeaders, null);
     * // returns ContentFormat.JSON_GZIP
     *
     * // When the response omits Content-Type, the request format supplies it as a fallback:
     * ContentFormat fallback = HttpUtil.getResponseContentFormat(new HashMap<>(), ContentFormat.XML);
     * // returns ContentFormat.XML
     * ContentFormat kryo = HttpUtil.getResponseContentFormat(new HashMap<>(), ContentFormat.KRYO);
     * // returns ContentFormat.KRYO
     * }</pre>
     *
     * @param respHeaders The response headers
     * @param requestContentFormat The request content format (used only as a content-type fallback, may be {@code null})
     * @return The response ContentFormat, or {@link ContentFormat#NONE} if neither could be determined
     */
    public static ContentFormat getResponseContentFormat(final Map<String, ?> respHeaders, final ContentFormat requestContentFormat) {
        String contentType = getContentType(respHeaders);

        if (Strings.isEmpty(contentType) && requestContentFormat != null) {
            // Fix (review 2026-11-26): ContentFormat.KRYO declares an empty contentType(), so the fallback used to
            // resolve a Content-Type-less Kryo reply to NONE and HttpClient parsed the Kryo bytes as JSON. Fall back
            // to the "application/kryo" media type that the request was sent with, as OkHttpRequest does.
            contentType = requestContentFormat == ContentFormat.KRYO ? HttpHeaders.Values.APPLICATION_KRYO : requestContentFormat.contentType();
        }

        final String contentEncoding = getContentEncoding(respHeaders);

        // Content encoding should be specified explicitly
        //    if (N.isEmpty(contentEncoding) && requestContentFormat != null) {
        //        contentEncoding = requestContentFormat.contentEncoding();
        //    }

        return getContentFormat(contentType, contentEncoding);
    }

    /**
     * Gets the parser for a specific ContentFormat.
     * The parser is used for serialization and deserialization of request/response bodies.
     * If {@code contentFormat} is {@code null}, the default JSON parser is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Parser<?, ?> jsonParser = HttpUtil.getParser(ContentFormat.JSON);  // a JSON parser
     * Parser<?, ?> xmlParser = HttpUtil.getParser(ContentFormat.XML);    // an XML parser
     * Parser<?, ?> defaultParser = HttpUtil.getParser(null);             // the default JSON parser
     * }</pre>
     *
     * @param <SC> The serialization config type
     * @param <DC> The deserialization config type
     * @param contentFormat The content format
     * @return The parser for the content format, or the default JSON parser if {@code contentFormat} is {@code null}
     * @throws IllegalArgumentException if no parser is available for {@code contentFormat}: an XML format when no XML parser is on
     *         the classpath, or {@link ContentFormat#KRYO} when Kryo is not available.
     */
    public static <SC extends SerializationConfig<?>, DC extends DeserializationConfig<?>> Parser<SC, DC> getParser(final ContentFormat contentFormat)
            throws IllegalArgumentException {
        if (contentFormat == null) {
            return (Parser<SC, DC>) jsonParser;
        }

        final Parser<SC, DC> parser = (Parser<SC, DC>) contentFormat2Parser.get(contentFormat);

        if (parser == null) {
            throw new IllegalArgumentException("Unsupported content format: " + contentFormat);
        }

        return parser;
    }

    /**
     * Wraps an input stream with decompression based on the content format.
     * Supports GZIP, Brotli, Snappy, and LZ4 decompression.
     *
     * <p>These are the only codings this library decodes. A response encoded with any other coding
     * (for example {@code deflate}, {@code compress} or {@code zstd}) maps to an uncompressed
     * {@link ContentFormat} in {@link #getContentFormat(String, String)} and is returned here as-is,
     * still encoded; do not advertise such codings in {@code Accept-Encoding} (see
     * {@link HttpSettings#setContentEncoding(String)}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * InputStream wrapped = HttpUtil.wrapInputStream(inputStream, ContentFormat.JSON_GZIP);
     * // wrapped stream will automatically decompress GZIP data
     * }</pre>
     *
     * @param is The input stream to wrap
     * @param contentFormat The content format indicating compression
     * @return The wrapped input stream, or the original stream if no decompression is needed.
     *         Returns an empty stream if {@code is} is {@code null}.
     * @throws UncheckedIOException if the decoder cannot be constructed over {@code is}: the GZIP header is missing or invalid (for
     *         example an empty stream), or the Brotli or Snappy decoder fails to initialize from {@code is} (unlike
     *         {@link #getInputStream(HttpURLConnection, ContentFormat)}, this method does not close {@code is} on failure)
     */
    public static InputStream wrapInputStream(final InputStream is, final ContentFormat contentFormat) throws UncheckedIOException {
        if (is == null) {
            return N.emptyInputStream();
        }

        if (contentFormat == null || contentFormat == ContentFormat.NONE) {
            return is;
        }

        return switch (contentFormat) {
            case JSON_GZIP, XML_GZIP, GZIP -> IOUtil.newGZIPInputStream(is);
            case JSON_BR, XML_BR, BR -> IOUtil.newBrotliInputStream(is);
            case JSON_SNAPPY, XML_SNAPPY, SNAPPY -> IOUtil.newSnappyInputStream(is);
            case JSON_LZ4, XML_LZ4, LZ4 -> IOUtil.newLZ4BlockInputStream(is);
            default -> is;
        };
    }

    /**
     * Wraps an output stream with compression based on the content format.
     * Supports GZIP, Snappy, and LZ4 compression. Brotli compression is not supported for output.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OutputStream wrapped = HttpUtil.wrapOutputStream(outputStream, ContentFormat.JSON_GZIP);
     * // Data written to wrapped stream will be automatically compressed
     * }</pre>
     *
     * @param os The output stream to wrap; may be {@code null}
     * @param contentFormat The content format indicating compression
     * @return The wrapped output stream, or the original stream if no compression is needed.
     *         Returns {@code null} if {@code os} is {@code null} (unlike
     *         {@link #wrapInputStream(InputStream, ContentFormat)}, which substitutes an empty stream).
     * @throws UnsupportedOperationException if {@code os} is non-null and {@code contentFormat} requests Brotli compression, which has no bundled
     *         encoder
     * @throws UncheckedIOException if constructing the compression stream fails while writing its header
     * @see #wrapInputStream(InputStream, ContentFormat)
     */
    @MayReturnNull
    public static OutputStream wrapOutputStream(final OutputStream os, final ContentFormat contentFormat)
            throws UnsupportedOperationException, UncheckedIOException {
        if (contentFormat == null || contentFormat == ContentFormat.NONE || os == null) {
            return os;
        }

        return switch (contentFormat) {
            case JSON_GZIP, XML_GZIP, GZIP -> IOUtil.newGZIPOutputStream(os);
            case JSON_BR, XML_BR, BR -> throw new UnsupportedOperationException("Unsupported content encoding: Brotli for HTTP request");
            case JSON_SNAPPY, XML_SNAPPY, SNAPPY -> IOUtil.newSnappyOutputStream(os);
            case JSON_LZ4, XML_LZ4, LZ4 -> IOUtil.newLZ4BlockOutputStream(os);
            default -> os;
        };
    }

    /**
     * Gets an output stream from an HttpURLConnection with appropriate headers and wrapping.
     * Sets Content-Type and Content-Encoding headers based on the content format,
     * and wraps the stream with compression if needed.
     *
     * <p><b>If the compression stream cannot be constructed</b> - always for a Brotli {@code contentFormat}
     * ({@link UnsupportedOperationException}), and also when writing the GZIP header to the connection fails
     * ({@link UncheckedIOException}) or a compression library is missing (an {@link Error}) - the connection is
     * disconnected and the opened stream is closed before the exception is propagated, in buffered and streaming mode
     * alike. In chunked streaming mode the request headers have already been sent, and this aborts the request rather than
     * completing it with an empty body. (With {@code setFixedLengthStreamingMode(0)} the headers alone already form a
     * complete empty request, which the server receives.)</p>
     *
     * <p><b>Do not use the connection after such a failure; discard it</b>, as {@link HttpClient} does (also with
     * {@link HttpSettings#streamRequestBody(boolean)}). A later {@code getResponseCode()} or {@code getInputStream()} on
     * it never yields the response to the intended request: in chunked streaming mode, and in fixed-length streaming
     * mode of length 0, it blocks until the connection's read timeout expires and then throws
     * {@link java.net.SocketTimeoutException} (without a read timeout it can block indefinitely); in fixed-length
     * streaming mode with a positive length it fails at once with an {@link IOException}; and in the default buffered
     * mode it reconnects, sends the request with an empty body and returns the response to that.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.setRequestMethod("POST");
     * conn.setDoOutput(true);
     * OutputStream os = HttpUtil.getOutputStream(conn, ContentFormat.JSON_GZIP, null, null);
     * // sets "Content-Type: application/json" and "Content-Encoding: gzip" on the connection,
     * // then returns a GZIP-wrapping output stream (when executed against a live server)
     * }</pre>
     *
     * @param connection The HTTP connection
     * @param contentFormat The content format for the request body
     * @param contentType The Content-Type header value (can be null)
     * @param contentEncoding The Content-Encoding header value (can be null)
     * @return The output stream, possibly wrapped with compression
     * @throws IllegalArgumentException if {@code connection} is {@code null}
     * @throws IllegalStateException if a request header must be set after the connection has already been established
     * @throws IOException if opening the connection output stream fails
     * @throws UnsupportedOperationException if {@code contentFormat} requests Brotli compression, which has no bundled encoder (the
     *         connection has then been disconnected and must not be used again)
     * @throws UncheckedIOException if constructing the compression stream fails while writing its header (the connection has then
     *         been disconnected and must not be used again)
     */
    public static OutputStream getOutputStream(final HttpURLConnection connection, final ContentFormat contentFormat, String contentType, // NOSONAR
            String contentEncoding) throws IllegalArgumentException, IllegalStateException, IOException, UnsupportedOperationException, UncheckedIOException {
        N.checkArgNotNull(connection, cs.connection);

        if (Strings.isEmpty(contentType) && contentFormat != null) {
            contentType = getContentType(contentFormat);
        }

        if (Strings.isNotEmpty(contentType)) {
            connection.setRequestProperty(HttpHeaders.Names.CONTENT_TYPE, contentType);
        }

        if (Strings.isEmpty(contentEncoding) && contentFormat != null) {
            contentEncoding = getContentEncoding(contentFormat);
        }

        if (Strings.isNotEmpty(contentEncoding)) {
            connection.setRequestProperty(HttpHeaders.Names.CONTENT_ENCODING, contentEncoding);
        }

        @SuppressWarnings("resource")
        final OutputStream rawStream = connection.getOutputStream();

        try {
            return wrapOutputStream(rawStream, contentFormat);
        } catch (final RuntimeException | Error e) {
            // Review 2026-10-17: A failed encoder construction never transfers the opened stream to the caller.
            // Disconnect BEFORE closing: in streaming mode the request headers are already sent, and closing the raw
            // stream would complete the request (final empty chunk), so the server would process an empty request
            // although this call failed. Disconnecting aborts it; in buffered mode nothing has been sent yet.
            try {
                connection.disconnect();
                rawStream.close();
            } catch (final RuntimeException closeFailure) {
                // Expected after the disconnect: the JDK chunked stream fails (NPE) trying to finish a request it no longer owns.
            } catch (final IOException | Error closeFailure) {
                if (closeFailure != e) {
                    e.addSuppressed(closeFailure);
                }
            }

            throw e;
        }
    }

    /**
     * Gets an input stream from an HttpURLConnection with appropriate unwrapping.
     * Automatically handles both successful responses and error streams,
     * and wraps the stream with decompression based on the content format.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpURLConnection conn = (HttpURLConnection) new URL("http://example.com/api").openConnection();
     * conn.connect();
     * InputStream is = HttpUtil.getInputStream(conn, ContentFormat.JSON_GZIP);
     * // returns a GZIP-decompressing input stream over the response body
     * // (falls back to the error stream on a non-2xx response; when executed against a live server)
     * }</pre>
     *
     * <p>If the body (or the error body) opens but the decoder for {@code contentFormat} cannot be
     * constructed over it - typically an empty or malformed compressed body under a stale
     * {@code Content-Encoding} header - the stream that was opened is closed before the exception
     * propagates, so a failed call never leaves a response stream dangling. In that case there is no
     * fall-back from the success body to the error body: the decoder failure is a body problem, not a
     * status problem.</p>
     *
     * @param connection The HTTP connection
     * @param contentFormat The content format for decompression
     * @return The input stream, possibly wrapped with decompression; never {@code null}
     * @throws IllegalArgumentException if {@code connection} is {@code null}.
     * @throws UncheckedIOException if the response body cannot be opened and the connection exposes no error stream to fall back to, or if a
     *         compressed body is empty or malformed so that its decoder cannot be constructed (on the error-stream branch the original {@link IOException}
     *         is attached as a suppressed exception)
     */
    public static InputStream getInputStream(final HttpURLConnection connection, final ContentFormat contentFormat)
            throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(connection, cs.connection);

        InputStream rawStream = null;

        try {
            rawStream = connection.getInputStream();

            return wrapInputStream(rawStream, contentFormat);
        } catch (final IOException e) {
            final InputStream errorStream = connection.getErrorStream();
            if (errorStream == null) {
                // Preserve the original failure when there is no error body to fall back to.
                throw new UncheckedIOException(e);
            }
            try {
                return wrapInputStream(errorStream, contentFormat);
            } catch (final RuntimeException | Error wrapEx) {
                // No caller ever receives the error stream once its decoder failed to build
                // (including NoClassDefFoundError / UnsatisfiedLinkError when an optional codec jar is absent).
                IOUtil.closeQuietly(errorStream);
                if (wrapEx != e) {
                    wrapEx.addSuppressed(e);
                }
                throw wrapEx;
            }
        } catch (final RuntimeException | Error e) {
            // wrapInputStream rethrows decoder-construction failures unchecked (or throws LinkageError when an
            // optional codec jar is absent), bypassing the IOException branch above; close rawStream so it cannot leak.
            IOUtil.closeQuietly(rawStream);
            throw e;
        }
    }

    /**
     * Flushes an output stream, handling special cases for compression streams.
     * For LZ4 and GZIP streams, calls finish() before flush() to ensure all data is written.
     *
     * <p><b>This call is terminal for GZIP and LZ4 streams:</b> {@code finish()} writes the trailer, so no
     * further data can be written afterwards (GZIP rejects a later write with an {@link IOException},
     * LZ4 with an {@link IllegalStateException}). Call it once, after the last write. Repeating the call
     * is tolerated for GZIP (its {@code finish()} is idempotent) and for Snappy (which has no finish
     * step and stays writable), but a second call on an LZ4 stream throws {@link IllegalStateException}
     * because the underlying block stream refuses to finish twice. Closing the stream after
     * {@code flush} is still required and still yields a decodable payload for all three codecs.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OutputStream os = HttpUtil.wrapOutputStream(connection.getOutputStream(), ContentFormat.JSON_GZIP);
     * os.write(payloadBytes);
     * HttpUtil.flush(os);  // finishes the GZIP stream, then flushes all buffered data
     * }</pre>
     *
     * @param os The output stream to flush
     * @throws IllegalArgumentException if {@code os} is {@code null}.
     * @throws IllegalStateException if {@code os} is an LZ4 stream that has already been finished by an earlier {@code flush} (or {@code close})
     * @throws IOException if finishing the compression stream or flushing its underlying output fails
     */
    public static void flush(final OutputStream os) throws IllegalArgumentException, IllegalStateException, IOException {
        N.checkArgNotNull(os, cs.os);

        if (os instanceof LZ4BlockOutputStream) {
            ((LZ4BlockOutputStream) os).finish();
        } else if (os instanceof GZIPOutputStream) {
            ((GZIPOutputStream) os).finish();
        }

        os.flush();
    }

    /**
     * Gets the charset to use for HTTP requests based on headers.
     * Extracts the charset from the Content-Type header if present,
     * otherwise returns the default charset (UTF-8).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create().setContentType("application/json; charset=ISO-8859-1");
     * Charset charset = HttpUtil.getRequestCharset(headers);   // returns ISO-8859-1
     *
     * // No charset parameter -> the default (UTF-8) is used
     * Charset dft = HttpUtil.getRequestCharset(HttpHeaders.create().setContentType("application/json"));
     * // returns UTF-8
     * }</pre>
     *
     * @param headers The HTTP headers; may be {@code null}
     * @return The charset to use for the request (defaults to UTF-8 if {@code headers} is {@code null} or carries no {@code charset})
     */
    public static Charset getRequestCharset(final HttpHeaders headers) {
        return getCharset(getContentType(headers), HttpUtil.DEFAULT_CHARSET);
    }

    /**
     * Gets the charset to use for HTTP responses based on headers.
     * Extracts the charset from the Content-Type header if present,
     * otherwise returns the request charset as a fallback.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> respHeaders = new HashMap<>();
     * respHeaders.put("Content-Type", "text/html; charset=UTF-16");
     * Charset charset = HttpUtil.getResponseCharset(respHeaders, Charsets.UTF_8);  // returns UTF-16
     *
     * // No charset in the response -> the request charset is used as a fallback
     * Charset fallback = HttpUtil.getResponseCharset(new HashMap<>(), Charsets.UTF_8);  // returns UTF-8
     * }</pre>
     *
     * @param headers The response headers; may be {@code null}
     * @param requestCharset The charset used in the request (as fallback); may be {@code null}
     * @return The charset to use for the response, or {@code requestCharset} if none is declared in {@code headers}
     */
    @MayReturnNull
    public static Charset getResponseCharset(final Map<String, ?> headers, final Charset requestCharset) {
        return getCharset(getContentType(headers), requestCharset);
    }

    /**
     * Extracts the charset from a Content-Type header value.
     * Parses strings like "text/html; charset=UTF-8" to extract the charset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Charset charset = HttpUtil.getCharset("text/html; charset=ISO-8859-1");  // returns ISO-8859-1
     * Charset dft = HttpUtil.getCharset("application/json");                   // returns UTF-8 (no charset)
     * Charset blank = HttpUtil.getCharset(null);                               // returns UTF-8 (default)
     * }</pre>
     *
     * @param contentType The Content-Type header value; may be {@code null} or empty
     * @return The charset, or the default charset (UTF-8) if no {@code charset} parameter is present
     *         or the named charset is not supported by this JVM
     * @see #getCharset(String, Charset)
     */
    public static Charset getCharset(final String contentType) {
        return getCharset(contentType, DEFAULT_CHARSET);
    }

    /**
     * Extracts the charset from a Content-Type header value with a specified default.
     * Parses strings like "text/html; charset=UTF-8" to extract the charset. Parameter-name
     * matching is case-insensitive and requires a semicolon-delimited parameter position, and
     * text inside another parameter's quoted value is ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Charset charset = HttpUtil.getCharset("application/json; charset=ISO-8859-1", Charsets.UTF_8);
     * // Returns Charset for ISO-8859-1
     * }</pre>
     *
     * <p>An unrecognized or unsupported charset name does not raise an exception; it falls back to
     * {@code defaultIfNull}, as does a missing {@code charset} parameter. A quoted value
     * ({@code charset="utf-8"}) is unquoted before it is resolved, with backslash-escaped characters
     * in double quotes decoded according to HTTP quoted-pair rules. As a leniency the charset value
     * itself is also unquoted from single quotes ({@code charset='utf-8'}).</p>
     *
     * <p>While scanning the other parameters only a double quote opens a quoted string (RFC 9110
     * {@code quoted-string}); an apostrophe is an ordinary token character, so
     * {@code x='y; charset=ISO-8859-1} resolves ISO-8859-1. An unbalanced double quote swallows the
     * remainder of the value, so a {@code charset} parameter after it is not found and
     * {@code defaultIfNull} is returned.</p>
     *
     * @param contentType The Content-Type header value; may be {@code null} or empty
     * @param defaultIfNull The default charset to return if none is found; may be {@code null}, in
     *        which case {@code null} is returned
     * @return The charset from the content type, or {@code defaultIfNull} if no {@code charset}
     *         parameter is present or the named charset is not supported by this JVM
     */
    @MayReturnNull
    public static Charset getCharset(final String contentType, final Charset defaultIfNull) {
        if (Strings.isEmpty(contentType)) {
            return defaultIfNull;
        }

        int fromIndex = -1;

        // Find an occurrence of "charset" that is an actual parameter name (i.e. not a
        // substring of some other token like "x-charset-hint" or part of a media type such
        // as "text/charset"). A parameter name starts at the beginning of the value or after
        // a semicolon and optional whitespace, and is followed (optionally after whitespace)
        // by '='.
        int searchFrom = 0;
        char quotedValueDelimiter = 0;

        while (searchFrom < contentType.length()) {
            final char ch = contentType.charAt(searchFrom);

            if (quotedValueDelimiter != 0) {
                if (ch == '\\' && searchFrom + 1 < contentType.length()) {
                    searchFrom += 2;
                    continue;
                }

                if (ch == quotedValueDelimiter) {
                    quotedValueDelimiter = 0;
                }

                searchFrom++;
                continue;
            }

            if (ch == '=') {
                int valueStart = searchFrom + 1;

                while (valueStart < contentType.length() && (contentType.charAt(valueStart) == ' ' || contentType.charAt(valueStart) == '\t')) {
                    valueStart++;
                }

                // Only DQUOTE opens an HTTP quoted-string (RFC 9110). An apostrophe is an ordinary token
                // character, so a value such as x='y must not swallow the rest of the header.
                if (valueStart < contentType.length() && contentType.charAt(valueStart) == '"') {
                    quotedValueDelimiter = '"';
                    searchFrom = valueStart + 1;
                    continue;
                }
            }

            // Matched case-insensitively on the value itself rather than on a lower-cased copy:
            // String.toLowerCase is not length-preserving (U+0130 lower-cases to two characters), so an index
            // found in that copy did not address the same character in the value the parameter is read from.
            if (contentType.regionMatches(true, searchFrom, "charset", 0, "charset".length())) {
                final boolean parameterStart = isContentTypeParameterStart(contentType, searchFrom);
                int afterToken = searchFrom + "charset".length();

                while (afterToken < contentType.length() && (contentType.charAt(afterToken) == ' ' || contentType.charAt(afterToken) == '\t')) {
                    afterToken++;
                }

                if (parameterStart && afterToken < contentType.length() && contentType.charAt(afterToken) == '=') {
                    fromIndex = afterToken + 1;
                    break;
                }

                searchFrom = afterToken;
            } else {
                searchFrom++;
            }
        }

        if (fromIndex >= 0) {
            int toIndex = -1;
            for (int i = fromIndex, len = contentType.length(); i < len; i++) {
                final char ch = contentType.charAt(i);
                if (ch == ';' || ch == ',') {
                    toIndex = i;
                    break;
                }
            }

            String charsetName = (toIndex < 0 ? contentType.substring(fromIndex) : contentType.substring(fromIndex, toIndex)).trim();

            if (charsetName.length() > 1) {
                final char first = charsetName.charAt(0);
                final char last = charsetName.charAt(charsetName.length() - 1);

                if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                    charsetName = charsetName.substring(1, charsetName.length() - 1).trim();

                    if (first == '"' && charsetName.indexOf('\\') >= 0) {
                        // HTTP quoted-pair removes one backslash before the following character; it is
                        // not Java escaping. A valid quoted charset such as "ISO-8859\-1" must resolve
                        // just like its token spelling, or response text is decoded with the fallback.
                        final StringBuilder unescaped = new StringBuilder(charsetName.length());

                        for (int i = 0; i < charsetName.length(); i++) {
                            char ch = charsetName.charAt(i);

                            if (ch == '\\') {
                                if (++i == charsetName.length()) {
                                    return defaultIfNull; // The apparent closing quote was escaped, leaving an unterminated value.
                                }

                                ch = charsetName.charAt(i);
                            }

                            unescaped.append(ch);
                        }

                        charsetName = unescaped.toString();
                    }
                }
            }

            try {
                return "UTF-8".equalsIgnoreCase(charsetName) ? Charsets.UTF_8 : Charsets.get(charsetName);
            } catch (final RuntimeException e) {
                return defaultIfNull;
            }
        }

        return defaultIfNull;
    }

    /**
     * Returns whether {@code index} is a valid parameter-name position in a Content-Type
     * field value. A parameter starts at the beginning of the value or after a semicolon
     * and optional HTTP whitespace.
     *
     * @param contentType the Content-Type field value
     * @param index the candidate parameter-name index
     * @return {@code true} if a parameter name may start at {@code index}
     */
    private static boolean isContentTypeParameterStart(final String contentType, final int index) {
        int previousIndex = index - 1;

        while (previousIndex >= 0 && (contentType.charAt(previousIndex) == ' ' || contentType.charAt(previousIndex) == '\t')) {
            previousIndex--;
        }

        return previousIndex < 0 || contentType.charAt(previousIndex) == ';';
    }

    /**
     * Performs a case-insensitive lookup against a header map. First tries the two
     * conventional spellings (preserved-case, then all-lower) so the common case is O(1);
     * falls back to scanning the entry set with {@link String#equalsIgnoreCase} only when
     * neither direct lookup hits. This is necessary because {@code HttpURLConnection.getHeaderFields()}
     * preserves server-supplied casing (e.g. some servers emit {@code CONTENT-TYPE}).
     *
     * @param httpHeaders the headers map (must not be {@code null})
     * @param canonical the canonical (mixed-case) header name to try first
     * @param lower the lowercase header name to try next
     * @return the header value found, or {@code null} if no entry matches case-insensitively
     */
    private static Object findHeaderValueCaseInsensitive(final Map<String, ?> httpHeaders, final String canonical, final String lower) {
        if (httpHeaders.isEmpty()) {
            return null;
        }

        Object value = httpHeaders.get(canonical);

        if (value != null) {
            return value;
        }

        value = httpHeaders.get(lower);

        if (value != null) {
            return value;
        }

        // Fall back to a scan for arbitrary casing (e.g. server emits CONTENT-TYPE).
        for (final Map.Entry<String, ?> entry : httpHeaders.entrySet()) {
            final String name = entry.getKey();

            if (name != null && entry.getValue() != null && name.equalsIgnoreCase(canonical)) {
                return entry.getValue();
            }
        }

        return null;
    }

    /**
     * Turns off certificate validation for HTTPS connections.
     * This method disables all certificate and hostname verification by installing
     * a trust-all {@link TrustManager} and a permissive {@link HostnameVerifier}.
     *
     * <p><b>WARNING:</b> This is extremely insecure and should NEVER be used in production code.
     * It makes the application vulnerable to man-in-the-middle attacks.
     * This method is provided for testing purposes only and affects the default
     * {@link HttpsURLConnection} behavior globally in the current JVM.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Test-only setup for self-signed certificates
     * HttpUtil.disableCertificateValidation();
     * HttpsURLConnection conn = (HttpsURLConnection) new URL("https://localhost:8443").openConnection();
     * }</pre>
     *
     * <p>Copied from: <a href="https://nakov.com/blog/2009/07/16/disable-certificate-validation-in-java-ssl-connections/">disable-certificate-validation-in-java-ssl-connections</a></p>
     *
     * @throws RuntimeException if SSL context initialization fails
     * @deprecated For testing only. Do not use it in production.
     */
    @Deprecated
    public static void disableCertificateValidation() throws RuntimeException {
        // Create a trust manager that does not validate certificate chains
        final TrustManager[] trustAllCerts = { new X509TrustManager() {
            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }

            @Override
            public void checkClientTrusted(final X509Certificate[] certs, final String authType) { //NOSONAR
            }

            @Override
            public void checkServerTrusted(final X509Certificate[] certs, final String authType) { //NOSONAR
            }
        } };

        try {
            // Install the all-trusting trust manager
            final SSLContext sc = SSLContext.getInstance("SSL"); //NOSONAR
            sc.init(null, trustAllCerts, new java.security.SecureRandom());
            HttpsURLConnection.setDefaultSSLSocketFactory(sc.getSocketFactory());

            // Create all-trusting host name verifier
            final HostnameVerifier allHostsValid = (hostname, session) -> true; //NOSONAR

            // Install the all-trusting host verifier
            HttpsURLConnection.setDefaultHostnameVerifier(allHostsValid);
        } catch (KeyManagementException | NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }

    /*
     * Copyright (C) 2011 The Android Open Source Project
     *
     * Licensed under the Apache License, Version 2.0 (the "License");
     * you may not use this file except in compliance with the License.
     * You may obtain a copy of the License at
     *
     *      https://www.apache.org/licenses/LICENSE-2.0
     *
     * Unless required by applicable law or agreed to in writing, software
     * distributed under the License is distributed on an "AS IS" BASIS,
     * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
     * See the License for the specific language governing permissions and
     * limitations under the License.
     */

    /**
     * HTTP date parser and formatter.
     * This class provides methods for parsing and formatting HTTP dates according to RFC 7231.
     * It supports multiple date formats for compatibility with various HTTP implementations.
     *
     * <p>Copied from OkHttp under Apache License, Version 2.0.</p>
     */
    public static final class HttpDate {
        /**
         * The UTC timezone used for HTTP date formatting and parsing.
         * GMT and UTC are equivalent for HTTP date purposes.
         * All HTTP dates should be in GMT/UTC according to RFC 7231.
         */
        public static final TimeZone UTC = TimeZone.getTimeZone("GMT");

        /**
         * The maximum representable HTTP date in milliseconds since epoch.
         * Represents the last four-digit year: "Fri, 31 Dec 9999 23:59:59 GMT".
         * This is the value 253,402,300,799,999 milliseconds (December 31, 9999 23:59:59.999 GMT).
         */
        public static final long MAX_DATE = 253_402_300_799_999L;

        /**
         * Most websites serve cookies in the blessed format. Eagerly create the parser to ensure such
         * cookies are on the fast path.
         */
        private static final ThreadLocal<DateFormat> STANDARD_DATE_FORMAT = ThreadLocal.withInitial(() -> { //NOSONAR
            // Date format specified by RFC 7231 section 7.1.1.1.
            final DateFormat rfc1123 = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
            rfc1123.setLenient(false);
            rfc1123.setTimeZone(UTC);
            return rfc1123;
        });

        /** If we fail to parse a date in a non-standard format, try each of these formats in sequence. */
        private static final String[] BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS = {
                // HTTP formats required by RFC2616 but with any timezone.
                "EEE, dd MMM yyyy HH:mm:ss zzz", // RFC 822, updated by RFC 1123 with any TZ
                "EEEE, dd-MMM-yy HH:mm:ss zzz", // RFC 850, obsoleted by RFC 1036 with any TZ.
                "EEE MMM d HH:mm:ss yyyy", // ANSI C's asctime() format
                // Alternative formats.
                "EEE, dd-MMM-yyyy HH:mm:ss z", "EEE, dd-MMM-yyyy HH-mm-ss z", "EEE, dd MMM yy HH:mm:ss z", "EEE dd-MMM-yyyy HH:mm:ss z",
                "EEE dd MMM yyyy HH:mm:ss z", "EEE dd-MMM-yyyy HH-mm-ss z", "EEE dd-MMM-yy HH:mm:ss z", "EEE dd MMM yy HH:mm:ss z", "EEE,dd-MMM-yy HH:mm:ss z",
                "EEE,dd-MMM-yyyy HH:mm:ss z", "EEE, dd-MM-yyyy HH:mm:ss z",

                /* RI bug 6641315 claims a cookie of this format was once served by www.yahoo.com */
                "EEE MMM d yyyy HH:mm:ss z", };

        /**
         * Per-thread cache of browser-compatible {@link DateFormat}s.
         * Avoids a global lock (SimpleDateFormat is not thread-safe) while reusing parsers.
         */
        private static final ThreadLocal<DateFormat[]> BROWSER_COMPATIBLE_DATE_FORMATS = ThreadLocal.withInitial( //NOSONAR
                () -> new DateFormat[BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS.length]);

        /**
         * Per-thread cache of the browser-compatible formats with their leading day-of-week field removed. A non-lenient
         * {@link SimpleDateFormat} also rejects a day-of-week name that does not match the date, which servers commonly
         * get wrong, so such a value is re-parsed from after its day-of-week name with these.
         */
        private static final ThreadLocal<DateFormat[]> BROWSER_COMPATIBLE_DATE_FORMATS_WITHOUT_WEEKDAY = ThreadLocal.withInitial( //NOSONAR
                () -> new DateFormat[BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS.length]);

        private static final boolean[] BROWSER_COMPATIBLE_FOUR_DIGIT_YEAR = new boolean[BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS.length];

        static {
            for (int i = 0; i < BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS.length; i++) {
                BROWSER_COMPATIBLE_FOUR_DIGIT_YEAR[i] = BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS[i].contains("yyyy");
            }
        }

        private static final String[] US_WEEKDAY_NAMES = { "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun", "Monday", "Tuesday", "Wednesday", "Thursday",
                "Friday", "Saturday", "Sunday" };

        private static DateFormat newBrowserCompatibleDateFormat(final String pattern) {
            final DateFormat format = new SimpleDateFormat(pattern, Locale.US);
            // Set the timezone to use when interpreting formats that don't have a timezone. GMT is
            // specified by RFC 7231. Non-lenient mode prevents out-of-range fields rejected by
            // STANDARD_DATE_FORMAT from silently rolling over in the browser-compatible fallbacks.
            format.setTimeZone(UTC);
            format.setLenient(false);
            return format;
        }

        /**
         * The index just past a leading day-of-week name (an English short or full name, any case), one optional
         * {@code ','} with any spaces before and after it, or {@code -1} if {@code value} does not start with one
         * followed by {@code ','} or a space.
         */
        private static int indexAfterLeadingWeekday(final String value) {
            final int len = value.length();
            int i = 0;

            while (i < len && Character.isLetter(value.charAt(i))) {
                i++;
            }

            boolean isWeekday = false;

            for (final String name : US_WEEKDAY_NAMES) {
                if (name.length() == i && value.regionMatches(true, 0, name, 0, i)) {
                    isWeekday = true;
                    break;
                }
            }

            if (!isWeekday) {
                return -1;
            }

            if (i >= len || (value.charAt(i) != ',' && value.charAt(i) != ' ')) {
                return -1;
            }

            // Lenient like r148 about the spacing ("Sun,06 Nov 1994 ...", "Sun , 06 ...", "Sun ,06 ..." are accepted),
            // but a single comma only: a repeated comma ("Sun,,, 06 ...") is left in place and fails the date patterns.
            // Fix: spaces before the comma are skipped too; before, "Sun , 06 ..." stopped at the space and left the
            // comma in place, so the date patterns failed and parse returned null although r148 parsed it.
            while (i < len && value.charAt(i) == ' ') {
                i++;
            }

            if (i < len && value.charAt(i) == ',') {
                i++;
            }

            while (i < len && value.charAt(i) == ' ') {
                i++;
            }

            return i < len ? i : -1;
        }

        /** {@code pattern} without its leading {@code E} field and the optional {@code ','} and spaces after it. */
        private static String withoutLeadingWeekday(final String pattern) {
            final int len = pattern.length();
            int i = 0;

            while (i < len && pattern.charAt(i) == 'E') {
                i++;
            }

            if (i < len && pattern.charAt(i) == ',') {
                i++;
            }

            while (i < len && pattern.charAt(i) == ' ') {
                i++;
            }

            return pattern.substring(i);
        }

        /**
         * Parses an HTTP date string into a Date object.
         * Supports multiple date formats for compatibility.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Date date = HttpDate.parse("Wed, 21 Oct 2015 07:28:00 GMT");
         * }</pre>
         *
         * @param value The date string to parse; may be {@code null} or empty
         * @return The parsed Date, or {@code null} if {@code value} is {@code null}/empty or could not
         *         be parsed by any supported format
         */
        @MayReturnNull
        public static Date parse(final String value) {
            if (value == null || value.isEmpty()) {
                return null;
            }

            final ParsePosition position = new ParsePosition(0);
            final DateFormat standardFormat = STANDARD_DATE_FORMAT.get();
            Date result = standardFormat.parse(value, position);
            // Reject 2-digit years (0..99) matched by 4-digit 'yyyy' patterns so they fall through
            // to 'yy' patterns instead of being interpreted as 00xx AD.
            if (position.getIndex() == value.length() && standardFormat.getCalendar().get(java.util.Calendar.YEAR) >= 100) {
                // STANDARD_DATE_FORMAT must match exactly; all text must be consumed, e.g., no ignored
                // non-standard trailing "+01:00". Those cases are covered below.
                return result;
            }
            final DateFormat[] browserFormats = BROWSER_COMPATIBLE_DATE_FORMATS.get();
            final int count = BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS.length;

            // Try every full format (including 2-digit-year patterns) before falling back to weekday-stripped
            // formats, and prevent 'yyyy' patterns from consuming 2-digit years as 00xx AD.
            for (int i = 0; i < count; i++) {
                DateFormat format = browserFormats[i];
                if (format == null) {
                    format = newBrowserCompatibleDateFormat(BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS[i]);
                    browserFormats[i] = format;
                }
                position.setIndex(0);
                position.setErrorIndex(-1);
                result = format.parse(value, position);
                if (position.getIndex() != 0 && (!BROWSER_COMPATIBLE_FOUR_DIGIT_YEAR[i] || format.getCalendar().get(java.util.Calendar.YEAR) >= 100)) {
                    // Something was parsed. It's possible the entire string was not consumed, but we ignore
                    // that. If any of the BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS ended in "'GMT'" we'd have
                    // to also check that position.getIndex() == value.length() otherwise parsing might have
                    // terminated early, ignoring things like "+01:00". Leaving this as != 0 means that any
                    // trailing junk is ignored.
                    return result;
                }
            }

            // Bug fix: the non-lenient formats also reject a day-of-week name that does not match the date
            // ("Mon, 06 Nov 1994 ..." - a Sunday), which the lenient formats used before accepted. Re-parse such a
            // value from after its day-of-week name, still non-leniently, so out-of-range fields stay rejected.
            final int afterWeekday = indexAfterLeadingWeekday(value);
            if (afterWeekday > 0) {
                final DateFormat[] browserFormatsWithoutWeekday = BROWSER_COMPATIBLE_DATE_FORMATS_WITHOUT_WEEKDAY.get();

                for (int i = 0; i < count; i++) {
                    DateFormat format = browserFormatsWithoutWeekday[i];
                    if (format == null) {
                        format = newBrowserCompatibleDateFormat(withoutLeadingWeekday(BROWSER_COMPATIBLE_DATE_FORMAT_STRINGS[i]));
                        browserFormatsWithoutWeekday[i] = format;
                    }
                    position.setIndex(afterWeekday);
                    position.setErrorIndex(-1);
                    result = format.parse(value, position);
                    if (position.getIndex() != afterWeekday
                            && (!BROWSER_COMPATIBLE_FOUR_DIGIT_YEAR[i] || format.getCalendar().get(java.util.Calendar.YEAR) >= 100)) {
                        return result;
                    }
                }
            }
            return null;
        }

        /**
         * Formats a Date into an HTTP date string.
         * Uses the standard RFC 7231 format.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * String dateStr = HttpDate.format(new Date());
         * // Returns something like "Wed, 21 Oct 2015 07:28:00 GMT"
         * }</pre>
         *
         * @param value The date to format; must not be {@code null}
         * @return The formatted date string, always in GMT
         * @throws IllegalArgumentException if {@code value} is {@code null}
         */
        public static String format(final Date value) throws IllegalArgumentException {
            N.checkArgNotNull(value, cs.value);

            return STANDARD_DATE_FORMAT.get().format(value);
        }

        /**
         * Private constructor to prevent instantiation of this utility class.
         */
        private HttpDate() {
        }
    }
}
