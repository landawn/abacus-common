/*
 * Copyright (C) 2022 HaiYang Li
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
import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

import okhttp3.Headers;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.Buffer;
import okio.BufferedSink;
import okio.ForwardingSink;
import okio.Okio;

/**
 * An OkHttp interceptor that logs HTTP requests as cURL commands.
 * This interceptor captures the details of outgoing HTTP requests and formats them as
 * executable cURL commands, which can be useful for debugging and reproducing requests.
 *
 * <p>The interceptor includes the request headers, method, URL and eligible body content.
 * A command with an omitted body cannot reproduce the complete request.</p>
 *
 * <p><b>&#9888;&#65039;</b> The generated cURL command includes every request header (e.g. {@code Authorization},
 * {@code Cookie}, {@code X-Api-Key}) and any captured body verbatim, with no masking. Ensure the
 * {@code logHandler} destination is trusted before logging requests that carry credentials.</p>
 *
 * <p>One-shot and duplex request bodies are not rendered (reading them would consume the request),
 * and recognized binary media types ({@code image/*}, {@code audio/*}, {@code video/*},
 * {@code multipart/*}, and {@code application/octet-stream}, {@code pdf}, {@code zip}, {@code gzip},
 * {@code kryo}, {@code protobuf}) as well as bodies with a non-{@code identity} {@code Content-Encoding}
 * header are omitted. Bodies of unknown size or over 1 MiB are omitted with a comment in the log.
 * If a body exceeds the limit during capture, the interceptor discards the preview and proceeds
 * with the request even if the body wraps the limit exception. Other write failures propagate.
 * This bounds the captured bytes. A body that understates its length can still cause Okio to
 * buffer a larger individual write temporarily. Eligible bodies are decoded as text in the
 * declared charset (UTF-8 by default), so unrecognized binary payloads are not
 * reproduced faithfully by the generated command.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * OkHttpRequest request = WebUtil.createCurlLoggingOkHttpRequest(
 *     "http://localhost:18080",
 *     curl -> System.out.println(curl)
 * );
 *
 * String body = request.get(String.class);
 * }</pre>
 *
 * @see WebUtil#createCurlLoggingOkHttpRequest(String, Consumer)
 * @see WebUtil#buildCurl(HttpMethod, String, Map, String, String, char)
 */
class CurlInterceptor implements Interceptor {
    static final char DEFAULT_QUOTE_CHAR = '\'';
    static final int MAX_LOGGED_BODY_BYTES = 1024 * 1024;
    private final Consumer<? super String> logHandler;
    private final char quoteChar;

    /**
     * Creates a new {@code CurlInterceptor} with the default single quote character for shell escaping.
     * This constructor uses {@link #DEFAULT_QUOTE_CHAR} as the quote character.
     *
     * @param logHandler A consumer function that handles the generated cURL command string.
     *                   This is typically used to log or store the command. Must not be {@code null}.
     * @throws IllegalArgumentException if {@code logHandler} is {@code null}.
     * @see #CurlInterceptor(char, Consumer)
     */
    public CurlInterceptor(final Consumer<? super String> logHandler) throws IllegalArgumentException {
        this(DEFAULT_QUOTE_CHAR, logHandler);
    }

    /**
     * Creates a new {@code CurlInterceptor} with a specified quote character for shell escaping.
     *
     * @param quoteChar The character to use for quoting values in the cURL command.
     *                  Must be either a single quote ({@code '}) or a double quote ({@code "}),
     *                  depending on shell requirements.
     * @param logHandler A consumer function that handles the generated cURL command string.
     *                   This is typically used to log or store the command. Must not be {@code null}.
     * @throws IllegalArgumentException if {@code quoteChar} is neither a single nor a double quote,
     *         or {@code logHandler} is {@code null}.
     */
    public CurlInterceptor(final char quoteChar, final Consumer<? super String> logHandler) throws IllegalArgumentException {
        // Validated here rather than while building the command: intercept() runs on the request
        // path, where throwing would fail the HTTP call instead of just the logging.
        N.checkArgument(quoteChar == '\'' || quoteChar == '"', "quoteChar must be a single (') or double (\") quote, but was: {}", quoteChar);
        N.checkArgNotNull(logHandler, cs.logHandler);

        this.logHandler = logHandler;
        this.quoteChar = quoteChar;
    }

    /**
     * Intercepts the HTTP request and generates a cURL command representation.
     * This method is called automatically by OkHttp for each request when this interceptor is registered.
     *
     * @param chain The interceptor chain containing the request to be processed.
     * @return The response from the next interceptor in the chain.
     * @throws IOException if writing the replayable request body to the logging buffer or proceeding with the HTTP request fails.
     * @throws RuntimeException if the configured log handler throws an unchecked exception while receiving the generated curl command.
     */
    @Override
    public Response intercept(final Chain chain) throws IOException, RuntimeException {
        final Request request = chain.request();
        buildCurl(request);

        return chain.proceed(request);
    }

    /**
     * Builds a cURL command string from the given HTTP request.
     * This method extracts all relevant information from the request including:
     * <ul>
     *   <li>HTTP method (GET, POST, PUT, etc.)</li>
     *   <li>URL</li>
     *   <li>Headers</li>
     *   <li>Request body when eligible for capture</li>
     * </ul>
     *
     * @param request The HTTP request to convert to a cURL command.
     * @throws IOException if writing the replayable request body to the logging buffer fails.
     * @throws RuntimeException if the configured log handler throws an unchecked exception while receiving the generated curl command.
     */
    private void buildCurl(final Request request) throws IOException, RuntimeException {
        final Headers headers = request.headers();
        final String httpMethod = request.method();
        final String url = request.url().toString();

        final Map<String, List<String>> httpHeaders = headers.toMultimap();

        String bodyString = null;
        String bodyContentType = null;
        boolean omittedForSize = false;

        final RequestBody requestBody = request.body();

        if (requestBody != null) {
            final String contentType = headers.get(HttpHeaders.Names.CONTENT_TYPE);
            final MediaType requestBodyContentType = requestBody.contentType();
            bodyContentType = requestBodyContentType == null ? null : requestBodyContentType.toString();

            // A one-shot or duplex body can be written only once, and that single write must be the
            // actual network transmission. Reading it here to render the cURL body would consume it and
            // corrupt (or fail) the request, so omit the body content in that case. This mirrors OkHttp's
            // own HttpLoggingInterceptor, which skips logging one-shot/duplex bodies. Recognized binary
            // media types and non-identity Content-Encoding bodies are also omitted so raw binary or
            // compressed bytes are not decoded as garbled text.
            if (!requestBody.isDuplex() && !requestBody.isOneShot() && !hasNonIdentityContentEncoding(headers)
                    && !isBinaryMediaType(requestBodyContentType, contentType)) {
                final Buffer captured = captureBody(requestBody);
                if (captured == null) {
                    omittedForSize = true;
                } else {
                    final Charset bodyCharset = HttpUtil.getCharset(bodyContentType, null);
                    final Charset charset = bodyCharset == null ? HttpUtil.getCharset(contentType, Charsets.UTF_8) : bodyCharset;
                    bodyString = captured.readString(charset);
                }
            }
        }

        final String curl = WebUtil.buildCurlByMethodName(httpMethod, url, httpHeaders, bodyString, bodyContentType, quoteChar);

        logHandler.accept(omittedForSize ? "\n# Request body omitted (unknown size or over 1 MiB)" + curl : curl);
    }

    private static Buffer captureBody(final RequestBody body) throws IOException {
        final long length;
        try {
            length = body.contentLength();
        } catch (final IOException unavailable) {
            // A size probe made solely for logging must not prevent transmission.
            return null;
        }
        if (length < 0 || length > MAX_LOGGED_BODY_BYTES) {
            return null;
        }

        // A file can grow after the size check. Enforce the bound on actual writes and
        // discard the whole preview on overflow so a partial body is never replayed.
        final Buffer captured = new Buffer();
        final CaptureSink capture = new CaptureSink(captured);
        try (BufferedSink sink = Okio.buffer(capture)) {
            body.writeTo(sink);
        } catch (final IOException | RuntimeException failure) {
            // A body may wrap the preview limit in an unchecked exception. Only suppress
            // failures caused by our limit, even when closing the sink also exceeds it.
            if (!capture.exceeded || !ExceptionUtil.hasCause(failure, CaptureLimitException.class)) {
                throw failure;
            }
        }
        return capture.exceeded ? null : captured;
    }

    private static final class CaptureLimitException extends IOException {
        private static final long serialVersionUID = 1L;

        CaptureLimitException() {
            super("Request body exceeds the cURL capture limit");
        }
    }

    private static final class CaptureSink extends ForwardingSink {
        private long remaining = MAX_LOGGED_BODY_BYTES;
        private boolean exceeded;

        CaptureSink(final Buffer captured) {
            super(captured);
        }

        @Override
        public void write(final Buffer source, final long byteCount) throws IOException {
            if (exceeded || byteCount > remaining) {
                exceeded = true;
                throw new CaptureLimitException();
            }
            super.write(source, byteCount);
            remaining -= byteCount;
        }
    }

    private static boolean hasNonIdentityContentEncoding(final Headers headers) {
        final List<String> encodings = headers.values(HttpHeaders.Names.CONTENT_ENCODING);

        for (final String headerValue : encodings) {
            if (Strings.isEmpty(headerValue)) {
                continue;
            }

            int start = 0;
            final int len = headerValue.length();

            while (start < len) {
                int end = headerValue.indexOf(',', start);
                if (end < 0) {
                    end = len;
                }

                int tokenStart = start;
                int tokenEnd = end;
                while (tokenStart < tokenEnd && headerValue.charAt(tokenStart) <= ' ') {
                    tokenStart++;
                }
                while (tokenEnd > tokenStart && headerValue.charAt(tokenEnd - 1) <= ' ') {
                    tokenEnd--;
                }

                if (tokenEnd > tokenStart && !(tokenEnd - tokenStart == 8 && headerValue.regionMatches(true, tokenStart, "identity", 0, 8))) {
                    return true;
                }

                start = end + 1;
            }
        }

        return false;
    }

    private static boolean isBinaryMediaType(final MediaType bodyMediaType, final String headerContentType) {
        final MediaType mt = bodyMediaType != null ? bodyMediaType : (Strings.isEmpty(headerContentType) ? null : MediaType.parse(headerContentType));
        if (mt == null) {
            return false;
        }
        final String type = mt.type();
        final String subtype = mt.subtype();
        if ("image".equalsIgnoreCase(type) || "audio".equalsIgnoreCase(type) || "video".equalsIgnoreCase(type) || "multipart".equalsIgnoreCase(type)) {
            return true;
        }
        return "application".equalsIgnoreCase(type)
                && ("octet-stream".equalsIgnoreCase(subtype) || "pdf".equalsIgnoreCase(subtype) || "zip".equalsIgnoreCase(subtype)
                        || "gzip".equalsIgnoreCase(subtype) || "kryo".equalsIgnoreCase(subtype) || "protobuf".equalsIgnoreCase(subtype));
    }

}
