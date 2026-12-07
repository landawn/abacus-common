/*
 * Copyright (C) 2024 HaiYang Li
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

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.URLEncodedUtil;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Stream;

/**
 * Utility class for working with HTTP Archive (HAR) files.
 *
 * <p>HAR (HTTP Archive) is a JSON-formatted archive format for logging a web browser's
 * interaction with a site. This utility provides methods to parse HAR content and replay the
 * captured HTTP requests, optionally filtering them by URL.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Parse HAR files (or HAR JSON strings) and extract HTTP request information</li>
 *   <li>Filter requests by URL with a {@link Predicate}</li>
 *   <li>Replay captured requests with their original method, headers, and body</li>
 *   <li>Optional curl command generation/logging for replayed requests</li>
 *   <li>Configurable per-thread HTTP header filtering</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b> This class is a stateless utility ({@code final} with a private
 * constructor). Configuration applied via {@link #setThreadLocalHeaderFilter(BiPredicate)} and the
 * {@code configureCurlLoggingForCurrentThread(...)} methods is stored in {@link ThreadLocal}
 * variables and only affects calls made on the same thread.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Send a single request from HAR file
 * String response = HARUtil.sendRequest(new File("capture.har"), "http://localhost:18080/data");
 *
 * // Send multiple requests matching a pattern
 * List<String> responses = HARUtil.sendRequests(
 *     new File("capture.har"),
 *     url -> url.contains("/api/")
 * );
 * }</pre>
 *
 * <p>Archive traversal validates all entries before applying URL filters or issuing requests. Missing optional
 * nodes and explicit null optional nodes are empty; other malformed nodes fail with an IllegalArgumentException naming their HAR path.</p>
 *
 * <p>Captured headers are replayed as recorded, including the {@code Accept-Encoding} a browser sends (for example
 * {@code gzip, deflate, br, zstd}). If the server answers in a coding this library does not decode ({@code deflate},
 * {@code zstd}, ...), the response body is not decoded: a {@code String} result holds the encoded bytes and a typed
 * result fails to parse (see {@link HttpUtil#wrapInputStream(java.io.InputStream, ContentFormat)}); exclude {@code Accept-Encoding} with
 * {@link #setThreadLocalHeaderFilter(BiPredicate)} when the server may choose such a coding.</p>
 *
 * @see HttpRequest
 * @see HttpResponse
 * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
 * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
 */
public final class HARUtil {

    private static final Logger logger = LoggerFactory.getLogger(HARUtil.class);

    private static final BiPredicate<? super String, String> defaultHttpHeaderFilterForHARRequest = HttpUtil::isValidHttpHeader;

    private static final ThreadLocal<BiPredicate<? super String, String>> httpHeaderFilterForHARRequest_TL = new ThreadLocal<>(); //NOSONAR

    private static final Consumer<String> defaultCurlLogHandler = curl -> {
        if (logger.isInfoEnabled()) {
            logger.info(curl);
        }
    };

    private static final ThreadLocal<Tuple3<Boolean, Character, Consumer<? super String>>> logCurl_TL = new ThreadLocal<>(); //NOSONAR

    /**
     * Sets a custom HTTP header filter for HAR request processing.
     *
     * <p>The filter is used to determine which headers from the HAR file should be included
     * when replaying requests. By default, all valid HTTP headers are included.</p>
     *
     * <p>The filter receives the header name and value as parameters and should return
     * {@code true} to include the header or {@code false} to exclude it.</p>
     *
     * <p>The filter <i>replaces</i> the default {@link HttpUtil#isValidHttpHeader(String, String)} check
     * rather than being applied in addition to it. A filter that accepts names it does not validate lets
     * through headers that {@code java.net.HttpURLConnection} refuses, such as the HTTP/2 pseudo-headers
     * ({@code :authority}, {@code :method}, ...) that browsers record for HTTP/2 requests, and the replay then
     * fails with an {@link IllegalArgumentException}. Combine a custom filter with the default check, as below.</p>
     *
     * <p><b>Note:</b> This setting is stored in thread-local state and only affects HAR request
     * replay on the current thread.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Exclude authorization headers when replaying requests
     * HARUtil.setThreadLocalHeaderFilter((name, value) ->
     *     HttpUtil.isValidHttpHeader(name, value) && !name.equalsIgnoreCase("Authorization"));
     * }</pre>
     *
     * @param httpHeaderFilterForHARRequest the filter to apply to headers; must not be {@code null}.
     *        Use {@link #resetThreadLocalHeaderFilter()} to restore the default filter.
     * @throws IllegalArgumentException if {@code httpHeaderFilterForHARRequest} is {@code null}.
     */
    public static void setThreadLocalHeaderFilter(final BiPredicate<? super String, String> httpHeaderFilterForHARRequest) throws IllegalArgumentException {
        N.checkArgNotNull(httpHeaderFilterForHARRequest, cs.httpHeaderFilterForHARRequest);

        httpHeaderFilterForHARRequest_TL.set(httpHeaderFilterForHARRequest);
    }

    /**
     * Resets the HTTP header filter to the default implementation.
     *
     * <p>The default filter accepts all valid HTTP headers as determined by
     * {@link HttpUtil#isValidHttpHeader(String, String)}.</p>
     *
     * <p><b>Note:</b> This method resets the filter for the current thread only,
     * as the header filter is stored in thread-local storage.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HARUtil.resetThreadLocalHeaderFilter();
     * }</pre>
     *
     * @see #setThreadLocalHeaderFilter(BiPredicate)
     */
    public static void resetThreadLocalHeaderFilter() {
        httpHeaderFilterForHARRequest_TL.remove();
    }

    /**
     * Enables or disables logging of curl commands for HAR requests.
     *
     * <p>When enabled, a curl command equivalent to each HAR request will be logged
     * using the default logger at {@code INFO} level. The curl commands use single quotes ({@code '})
     * for string quoting.</p>
     *
     * <p><b>Note:</b> This method sets the logging configuration for the current thread only,
     * as the curl logging settings are stored in thread-local storage.</p>
     *
     * <p><b>&#9888;&#65039;</b> The logged curl command includes every request header (e.g. {@code Authorization},
     * {@code Cookie}, {@code X-Api-Key}) and the request body verbatim, with no masking. HAR files
     * captured from browsers routinely contain credentials and session tokens; avoid enabling this in
     * production or when the log destination is untrusted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HARUtil.configureCurlLoggingForCurrentThread(true);
     * }</pre>
     *
     * @param logRequest {@code true} to enable curl logging, {@code false} to disable.
     * @see #configureCurlLoggingForCurrentThread(boolean, char)
     * @see #configureCurlLoggingForCurrentThread(boolean, char, Consumer)
     */
    public static void configureCurlLoggingForCurrentThread(final boolean logRequest) {
        configureCurlLoggingForCurrentThread(logRequest, '\'');
    }

    /**
     * Enables or disables logging of curl commands for HAR requests with a custom quote character.
     *
     * <p>When enabled, a curl command equivalent to each HAR request will be logged
     * using the default logger at {@code INFO} level.</p>
     *
     * <p><b>Note:</b> This method sets the logging configuration for the current thread only,
     * as the curl logging settings are stored in thread-local storage.</p>
     *
     * <p><b>&#9888;&#65039;</b> The logged curl command includes every request header (e.g. {@code Authorization},
     * {@code Cookie}, {@code X-Api-Key}) and the request body verbatim, with no masking. HAR files
     * captured from browsers routinely contain credentials and session tokens; avoid enabling this in
     * production or when the log destination is untrusted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HARUtil.configureCurlLoggingForCurrentThread(true, '"');
     * }</pre>
     *
     * @param logRequest {@code true} to enable curl logging, {@code false} to disable.
     * @param quoteChar the character to use for quoting in curl commands; must be {@code '} or {@code "}. It is not validated here:
     *        while logging is enabled and a curl command is actually built (which for the default log handler requires
     *        {@code INFO} logging to be enabled on {@code HARUtil}'s logger), any other character makes each HAR replay on
     *        this thread fail with an {@link IllegalArgumentException}.
     * @see #configureCurlLoggingForCurrentThread(boolean)
     * @see #configureCurlLoggingForCurrentThread(boolean, char, Consumer)
     */
    public static void configureCurlLoggingForCurrentThread(final boolean logRequest, final char quoteChar) {
        if (logRequest) {
            logCurl_TL.set(Tuple.of(true, quoteChar, defaultCurlLogHandler));
        } else {
            logCurl_TL.remove();
        }
    }

    /**
     * Enables or disables logging of curl commands for HAR requests with custom settings.
     *
     * <p>This method provides full control over curl command logging, including the
     * ability to specify a custom log handler for processing the generated curl commands.</p>
     *
     * <p><b>Note:</b> This method sets the logging configuration for the current thread only,
     * as the curl logging settings are stored in thread-local storage.</p>
     *
     * <p><b>&#9888;&#65039;</b> The generated curl command includes every request header (e.g. {@code Authorization},
     * {@code Cookie}, {@code X-Api-Key}) and the request body verbatim, with no masking. If your
     * {@code logHandler} persists or forwards these strings, ensure the destination is trusted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Log curl commands to a file instead of standard logger
     * HARUtil.configureCurlLoggingForCurrentThread(true, '"', curl -> {
     *     try {
     *         Files.write(Paths.get("curl-commands.txt"),
     *                 (curl + System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
     *                 StandardOpenOption.CREATE, StandardOpenOption.APPEND);
     *     } catch (IOException e) {
     *         throw new java.io.UncheckedIOException(e);
     *     }
     * });
     * }</pre>
     *
     * @param logRequest {@code true} to enable curl logging, {@code false} to disable.
     * @param quoteChar the character to use for quoting in curl commands; must be {@code '} or {@code "}. It is not validated here:
     *        while logging is enabled and a curl command is actually built (which for the default log handler requires
     *        {@code INFO} logging to be enabled on {@code HARUtil}'s logger), any other character makes each HAR replay on
     *        this thread fail with an {@link IllegalArgumentException}.
     * @param logHandler the consumer that will handle the generated curl command strings; must not be {@code null}
     * @throws IllegalArgumentException if {@code logHandler} is {@code null}.
     * @see #configureCurlLoggingForCurrentThread(boolean)
     * @see #configureCurlLoggingForCurrentThread(boolean, char)
     */
    public static void configureCurlLoggingForCurrentThread(final boolean logRequest, final char quoteChar, final Consumer<? super String> logHandler)
            throws IllegalArgumentException {
        N.checkArgNotNull(logHandler, cs.logHandler);

        // Remove the ThreadLocal entry when disabling so a caller-supplied logHandler closure is not pinned on the thread.
        if (logRequest) {
            logCurl_TL.set(Tuple.of(true, quoteChar, logHandler));
        } else {
            logCurl_TL.remove();
        }
    }

    /**
     * Resets curl logging for the current thread back to the default (logging disabled, single-quote
     * style, default log handler).
     *
     * <p>Companion to the {@code configureCurlLoggingForCurrentThread(...)} overloads, mirroring how
     * {@link #resetThreadLocalHeaderFilter()} reverses {@link #setThreadLocalHeaderFilter(BiPredicate)}.
     * After this call the current thread no longer logs HAR-replay requests as cURL commands until it
     * is reconfigured.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HARUtil.configureCurlLoggingForCurrentThread(true);
     * try {
     *     String response = HARUtil.sendRequest(
     *         new File("capture.har"),
     *         "http://localhost:18080/data"
     *     );
     * } finally {
     *     HARUtil.resetCurlLoggingForCurrentThread();
     * }
     * }</pre>
     *
     * @see #configureCurlLoggingForCurrentThread(boolean)
     * @see #configureCurlLoggingForCurrentThread(boolean, char)
     * @see #configureCurlLoggingForCurrentThread(boolean, char, Consumer)
     */
    public static void resetCurlLoggingForCurrentThread() {
        logCurl_TL.remove();
    }

    /**
     * Sends an HTTP request extracted from a HAR file for the specified target URL.
     *
     * <p>This method reads the HAR file, finds the first request entry matching the exact
     * target URL, and replays that request with all its original headers and body.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String response = HARUtil.sendRequest(
     *     new File("capture.har"),
     *     "http://localhost:18080/users/123"
     * );
     * }</pre>
     *
     * @param har the HAR file containing captured HTTP requests.
     * @param targetUrl the exact URL to match in the HAR file (a {@code null} value matches no valid HAR entry and throws {@link NoSuchElementException}).
     * @return the response body as a string.
     * @throws IllegalArgumentException if {@code har} is {@code null}, the HAR content is not a JSON object or its {@code log.entries} structure is
     *         malformed or contains no entries, or the matching entry cannot be replayed (see {@link #sendRequestByRequestEntry(Map, Class)})
     * @throws UncheckedIOException if the HAR file cannot be read or an I/O error occurs while replaying a matching request, including
     *         (as an {@link com.landawn.abacus.exception.HttpResponseException}) a non-2xx response status
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @throws UnsupportedOperationException if a matching entry's method is {@code PATCH} or {@code CONNECT} (see {@link HttpMethod#PATCH} and {@link HttpMethod#CONNECT}),
     *         or if a replayed request body specifies Brotli ({@code Content-Encoding: br}), which has no bundled encoder
     *         (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)})
     * @throws NoSuchElementException if no request entry matches {@code targetUrl}
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static String sendRequest(final File har, final String targetUrl)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NoSuchElementException {
        return sendRequest(har, Fn.equal(targetUrl));
    }

    /**
     * Sends an HTTP request extracted from a HAR file for URLs matching the given filter.
     *
     * <p>This method reads the HAR file, finds the first request entry whose URL matches
     * the provided filter predicate, and replays that request.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Send request for first URL containing "/api/users"
     * String response = HARUtil.sendRequest(
     *     new File("capture.har"),
     *     url -> url.contains("/api/users")
     * );
     * }</pre>
     *
     * @param har the HAR file containing captured HTTP requests.
     * @param filterForTargetUrl predicate to test URLs; the first matching URL's request will be sent.
     * @return the response body as a string.
     * @throws IllegalArgumentException if {@code har} is {@code null}, {@code filterForTargetUrl} is {@code null}, the HAR content is not a JSON
     *         object or its {@code log.entries} structure is malformed or contains no entries, or the matching entry cannot be replayed
     *         (see {@link #sendRequestByRequestEntry(Map, Class)})
     * @throws UncheckedIOException if the HAR file cannot be read or an I/O error occurs while replaying a matching request, including
     *         (as an {@link com.landawn.abacus.exception.HttpResponseException}) a non-2xx response status
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @throws UnsupportedOperationException if a matching entry's method is {@code PATCH} or {@code CONNECT} (see {@link HttpMethod#PATCH} and {@link HttpMethod#CONNECT}),
     *         or if a replayed request body specifies Brotli ({@code Content-Encoding: br}), which has no bundled encoder
     *         (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)})
     * @throws NoSuchElementException if no request entry matches {@code filterForTargetUrl}
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static String sendRequest(final File har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NoSuchElementException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        return sendRequest(IOUtil.readAllToString(har), filterForTargetUrl);
    }

    /**
     * Sends an HTTP request extracted from a HAR string for the specified target URL.
     *
     * <p>This method parses the HAR JSON string, finds the first request entry matching
     * the exact target URL, and replays that request.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String response = HARUtil.sendRequest(harContent, "http://localhost:18080/users/123");
     * }</pre>
     *
     * @param har the HAR content as a JSON string.
     * @param targetUrl the exact URL to match in the HAR content (a {@code null} value matches no valid HAR entry and throws {@link NoSuchElementException}).
     * @return the response body as a string.
     * @throws IllegalArgumentException if {@code har} is {@code null}, the HAR content is not a JSON object or its {@code log.entries} structure is
     *         malformed or contains no entries, or the matching entry cannot be replayed (see {@link #sendRequestByRequestEntry(Map, Class)})
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @throws UnsupportedOperationException if a matching entry's method is {@code PATCH} or {@code CONNECT} (see {@link HttpMethod#PATCH} and {@link HttpMethod#CONNECT}),
     *         or if a replayed request body specifies Brotli ({@code Content-Encoding: br}), which has no bundled encoder
     *         (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)})
     * @throws UncheckedIOException if connecting to the selected HAR request URL, transmitting its body or reading its response fails,
     *         including (as an {@link com.landawn.abacus.exception.HttpResponseException}) a non-2xx response status
     * @throws NoSuchElementException if no request entry matches {@code targetUrl}
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static String sendRequest(final String har, final String targetUrl)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException, UncheckedIOException, NoSuchElementException {
        return sendRequest(har, Fn.equal(targetUrl));
    }

    /**
     * Sends an HTTP request extracted from a HAR string for URLs matching the given filter.
     *
     * <p>This method parses the HAR JSON string, finds the first request entry whose URL
     * matches the provided filter predicate, and replays that request with all its
     * original headers and body.</p>
     *
     * <p>The method will:</p>
     * <ul>
     *   <li>Parse the HAR JSON structure</li>
     *   <li>Extract request entries from {@code log.entries}</li>
     *   <li>Find the first request matching the URL filter</li>
     *   <li>Replay the request with original HTTP method, headers, and body</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String response = HARUtil.sendRequest(harContent, url -> url.contains("/api/users"));
     * }</pre>
     *
     * @param har the HAR content as a JSON string.
     * @param filterForTargetUrl predicate to test URLs; the first matching URL's request will be sent.
     * @return the response body as a string.
     * @throws IllegalArgumentException if {@code har} is {@code null}, {@code filterForTargetUrl} is {@code null}, the HAR content is not a JSON
     *         object or its {@code log.entries} structure is malformed or contains no entries, or the matching entry cannot be replayed
     *         (see {@link #sendRequestByRequestEntry(Map, Class)})
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @throws UnsupportedOperationException if a matching entry's method is {@code PATCH} or {@code CONNECT} (see {@link HttpMethod#PATCH} and {@link HttpMethod#CONNECT}),
     *         or if a replayed request body specifies Brotli ({@code Content-Encoding: br}), which has no bundled encoder
     *         (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)})
     * @throws UncheckedIOException if connecting to the selected HAR request URL, transmitting its body or reading its response fails,
     *         including (as an {@link com.landawn.abacus.exception.HttpResponseException}) a non-2xx response status
     * @throws NoSuchElementException if no request entry matches {@code filterForTargetUrl}
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static String sendRequest(final String har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException, UncheckedIOException, NoSuchElementException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        final List<Map<String, Object>> entries = readRequestEntries(har);

        if (entries.isEmpty()) {
            throw new IllegalArgumentException("HAR content must contain at least one entry under log.entries");
        }

        return Stream.of(entries) //
                .filter(m -> filterForTargetUrl.test((String) m.get("url")))
                .map(requestEntry -> sendRequestByRequestEntry(requestEntry, String.class))
                .first()
                .orElseThrow();

    }

    /**
     * Sends multiple HTTP requests extracted from a HAR file for URLs matching the given filter.
     *
     * <p>This method reads the HAR file and replays all requests whose URLs match the
     * provided filter predicate. Each matching request is sent with its original
     * HTTP method, headers, and body.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Send all API requests from the HAR file
     * List<String> responses = HARUtil.sendRequests(
     *     new File("capture.har"),
     *     url -> url.startsWith("http://localhost:18080/")
     * );
     * }</pre>
     *
     * <p>Replay stops at the first failing entry: its exception propagates and the responses already
     * received for earlier entries are not returned.</p>
     *
     * @param har the HAR file containing captured HTTP requests.
     * @param filterForTargetUrl predicate to test URLs; all matching URLs' requests will be sent.
     * @return a list of response bodies as strings, in the order they appear in the HAR file;
     *         an empty list if the HAR has no entries or none of them match
     * @throws IllegalArgumentException if {@code har} is {@code null}, {@code filterForTargetUrl} is {@code null}, the HAR content is not a JSON
     *         object or its {@code log.entries} structure is malformed, or a matching entry cannot be replayed
     *         (see {@link #sendRequestByRequestEntry(Map, Class)})
     * @throws UncheckedIOException if the HAR file cannot be read or an I/O error occurs while replaying a matching request, including
     *         (as an {@link com.landawn.abacus.exception.HttpResponseException}) a non-2xx response status
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @throws UnsupportedOperationException if a matching entry's method is {@code PATCH} or {@code CONNECT} (see {@link HttpMethod#PATCH} and {@link HttpMethod#CONNECT}),
     *         or if a replayed request body specifies Brotli ({@code Content-Encoding: br}), which has no bundled encoder
     *         (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)})
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static List<String> sendRequests(final File har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        return sendRequests(IOUtil.readAllToString(har), filterForTargetUrl);
    }

    /**
     * Sends multiple HTTP requests extracted from a HAR string for URLs matching the given filter.
     *
     * <p>This method parses the HAR JSON string and replays all requests whose URLs match
     * the provided filter predicate. Requests are sent in the order they appear in the HAR file.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> responses = HARUtil.sendRequests(harContent, url -> url.startsWith("http://localhost:18080/"));
     * }</pre>
     *
     * <p>Replay stops at the first failing entry: its exception propagates and the responses already
     * received for earlier entries are not returned.</p>
     *
     * @param har the HAR content as a JSON string.
     * @param filterForTargetUrl predicate to test URLs; all matching URLs' requests will be sent.
     * @return a list of response bodies as strings, in the order they appear in the HAR content;
     *         an empty list if the HAR has no entries under {@code log.entries} or none of them match
     * @throws IllegalArgumentException if {@code har} is {@code null}, {@code filterForTargetUrl} is {@code null}, the HAR content is not a JSON
     *         object or its {@code log.entries} structure is malformed, or a matching entry cannot be replayed
     *         (see {@link #sendRequestByRequestEntry(Map, Class)})
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @throws UnsupportedOperationException if a matching entry's method is {@code PATCH} or {@code CONNECT} (see {@link HttpMethod#PATCH} and {@link HttpMethod#CONNECT}),
     *         or if a replayed request body specifies Brotli ({@code Content-Encoding: br}), which has no bundled encoder
     *         (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)})
     * @throws UncheckedIOException if connecting to the selected HAR request URL, transmitting its body or reading its response fails,
     *         including (as an {@link com.landawn.abacus.exception.HttpResponseException}) a non-2xx response status
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static List<String> sendRequests(final String har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException, UncheckedIOException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        final List<Map<String, Object>> entries = readRequestEntries(har);

        if (entries.isEmpty()) {
            return N.emptyList();
        }

        return Stream.of(entries) //
                .filter(m -> filterForTargetUrl.test((String) m.get("url")))
                .map(requestEntry -> sendRequestByRequestEntry(requestEntry, String.class))
                .toList();

    }

    /**
     * Creates a stream of HTTP requests and their responses from a HAR file.
     *
     * <p>This method provides a streaming interface for processing HAR entries. Each element
     * in the stream is a tuple containing the request entry map and the corresponding
     * HTTP response after the request is sent.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HARUtil.streamRequests(harFile, url -> url.contains("/api/"))
     *     .forEach(tuple -> {
     *         Map<String, Object> request = tuple._1;
     *         com.landawn.abacus.http.HttpResponse response = tuple._2;
     *         System.out.println("URL: " + request.get("url"));
     *         System.out.println("Status: " + response.statusCode());
     *     });
     * }</pre>
     *
     * <p>Replay stops at the first failing entry: its exception propagates out of the stream operation
     * that pulled it, and no later entry is sent.</p>
     *
     * <p>During stream consumption, replay may throw {@link IllegalArgumentException} for an invalid request entry,
     * {@link UnsupportedOperationException} for a {@code PATCH} or {@code CONNECT} request or a Brotli-encoded request body
     * (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)}), or {@link UncheckedIOException} for an I/O error.
     * These failures propagate from the consuming operation; see {@link #sendRequestByRequestEntry(Map, Class)}.</p>
     *
     * @param har the HAR file containing captured HTTP requests.
     * @param filterForTargetUrl predicate to test URLs; only matching URLs will be included in the stream.
     * @return a stream of tuples where the first element is the request entry map and the second is the
     *         {@code HttpResponse}; an empty stream if the HAR has no entries or none of them match
     * @throws IllegalArgumentException if {@code har} or {@code filterForTargetUrl} is {@code null}, or the HAR content is not a JSON object or its
     *         {@code log.entries} structure is malformed
     * @throws UncheckedIOException if the HAR file cannot be read
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static Stream<Tuple2<Map<String, Object>, HttpResponse>> streamRequests(final File har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        return streamRequests(IOUtil.readAllToString(har), filterForTargetUrl);
    }

    /**
     * Creates a stream of HTTP requests and their responses from a HAR string.
     *
     * <p>This method parses the HAR content eagerly to locate {@code log.entries}. Request replay
     * remains lazy: matching requests are only sent when the returned stream is consumed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HARUtil.streamRequests(harContent, url -> url.contains("/api/"))
     *     .map(tp -> tp._2.statusCode())
     *     .forEach(System.out::println);
     * }</pre>
     *
     * <p>Replay stops at the first failing entry: its exception propagates out of the stream operation
     * that pulled it, and no later entry is sent.</p>
     *
     * <p>During stream consumption, replay may throw {@link IllegalArgumentException} for an invalid request entry,
     * {@link UnsupportedOperationException} for a {@code PATCH} or {@code CONNECT} request or a Brotli-encoded request body
     * (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)}), or {@link UncheckedIOException} for an I/O error.
     * These failures propagate from the consuming operation; see {@link #sendRequestByRequestEntry(Map, Class)}.</p>
     *
     * @param har the HAR content as a JSON string.
     * @param filterForTargetUrl predicate to test URLs; only matching URLs will be included in the stream.
     * @return a stream of tuples where the first element is the request entry map and the second is the
     *         {@code HttpResponse}; an empty stream if the HAR has no entries under {@code log.entries}
     *         or none of them match
     * @throws IllegalArgumentException if {@code har} or {@code filterForTargetUrl} is {@code null}, or the HAR content is not a JSON object or its
     *         {@code log.entries} structure is malformed
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     * @see <a href="http://www.softwareishard.com/har/viewer/">HAR Viewer</a>
     * @see <a href="https://confluence.atlassian.com/kb/generating-har-files-and-analyzing-web-requests-720420612.html">Generating HAR files</a>
     */
    public static Stream<Tuple2<Map<String, Object>, HttpResponse>> streamRequests(final String har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        final List<Map<String, Object>> entries = readRequestEntries(har);

        if (entries.isEmpty()) {
            return Stream.empty();
        }

        return Stream.of(entries) //
                .filter(m -> filterForTargetUrl.test((String) m.get("url")))
                .map(requestEntry -> Tuple.of(requestEntry, sendRequestByRequestEntry(requestEntry, HttpResponse.class)));

    }

    /**
     * Sends an HTTP request based on a HAR request entry.
     *
     * <p>This method extracts all necessary information from a HAR request entry map
     * (URL, HTTP method, headers, body) and sends the corresponding HTTP request.
     * The response is deserialized into the specified response class.</p>
     *
     * <p>The method will:</p>
     * <ul>
     *   <li>Extract URL, HTTP method, headers from the request entry</li>
     *   <li>Apply the configured header filter to include/exclude headers</li>
     *   <li>Extract request body and MIME type if present</li>
     *   <li>Log curl command if logging is enabled</li>
     *   <li>Send the HTTP request and return the response</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> requestEntry = new HashMap<>();
     * requestEntry.put("url", "http://localhost:18080/users");
     * requestEntry.put("method", "GET");
     * HttpResponse response = HARUtil.sendRequestByRequestEntry(requestEntry, HttpResponse.class);
     * // returns the HttpResponse from replaying the HAR entry (when executed against a live server)
     * }</pre>
     *
     * <p>Among supported methods, the body is attached for {@code POST}, {@code PUT}, {@code DELETE}, and
     * {@code OPTIONS}. For {@code GET}, {@code HEAD}, and {@code TRACE}, an <i>empty</i>
     * {@code postData.text} is dropped silently (no body is sent and no {@code Content-Type} is derived from
     * {@code postData.mimeType}), whereas a non-empty body is rejected, because dropping it would
     * change the replayed request. {@code PATCH} and {@code CONNECT} cannot be replayed by the underlying
     * client. Body validation runs first: {@code PATCH} accepts a body before the unsupported-method failure,
     * while {@code CONNECT} with a non-empty body fails body validation.</p>
     *
     * @param <T> the type of the response.
     * @param requestEntry the HAR request entry map containing request details.
     * @param responseClass the class to deserialize the response into; may be {@code Void.class} or {@code null} to discard the response body.
     * @return the response deserialized into the specified type, or {@code null} if {@code responseClass} is {@code Void.class} or {@code null},
     *         or if deserializing an empty response body yields {@code null}.
     * @throws IllegalArgumentException if {@code requestEntry} is {@code null}, has no {@code method} field, or its value is not a
     *         recognized {@link HttpMethod}; if its {@code headers} or {@code postData} are malformed, or included repeated headers
     *         cannot be combined without changing their semantics; if the entry carries a non-empty body ({@code postData.text} or
     *         {@code postData.params}) but its method is none of {@code POST}, {@code PUT}, {@code DELETE},
     *         {@code OPTIONS}, {@code PATCH}; if curl logging is enabled for the current thread and builds a curl command
     *         (which requires {@code INFO} logging for the default handler) with a quote character that is
     *         neither a single nor a double quote; if its {@code url} is missing, empty, relative or malformed
     *         (see {@link HttpRequest#url(String)}); or if a body is replayed and the captured {@code Content-Encoding} header differs
     *         from the compression the body's content format applies (for example {@code deflate}, a stacked list such as
     *         {@code gzip, identity}, or {@code gzip} on a form body; see {@link HttpRequest#execute(HttpMethod, Class)}).
     * @throws ClassCastException if the entry's {@code url} field is present but is not a {@code String}
     * @throws UnsupportedOperationException if the entry's method is {@code PATCH} or {@code CONNECT}, which the underlying
     *         {@code java.net.HttpURLConnection} cannot issue (see {@link HttpMethod#PATCH} and {@link HttpMethod#CONNECT}),
     *         or if a replayed request body specifies Brotli ({@code Content-Encoding: br}), which has no bundled encoder
     *         (see {@link HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)}).
     * @throws ParsingException if deserializing the response body into {@code responseClass} fails.
     * @throws UncheckedIOException if converting the URL fails or the HTTP request execution fails with an I/O error, including
     *         (as an {@link com.landawn.abacus.exception.HttpResponseException}) a non-2xx response status when {@code responseClass}
     *         is not {@link HttpResponse}.
     */
    public static <T> T sendRequestByRequestEntry(final Map<String, Object> requestEntry, final Class<T> responseClass)
            throws IllegalArgumentException, ClassCastException, UnsupportedOperationException, ParsingException, UncheckedIOException {
        N.checkArgNotNull(requestEntry, cs.requestEntry);

        final String url = getRequestUrl(requestEntry);
        final HttpMethod httpMethod = getHttpMethodByRequestEntry(requestEntry);

        final HttpHeaders httpHeaders = getHeadersByRequestEntry(requestEntry);

        final Tuple2<String, String> bodyAndMimeType = getBodyAndMimeTypeByRequestEntry(requestEntry);
        final String requestBody = bodyAndMimeType._1;
        final String bodyContentType = bodyAndMimeType._2;

        // The body-method set is HttpRequest.body(..)'s (DELETE included), not HttpClient's routing table.
        // PATCH is kept in it so that a PATCH entry reaches HttpRequest and fails with its documented
        // UnsupportedOperationException (which names the workarounds) rather than with a body complaint.
        final boolean bodyMethod = httpMethod == HttpMethod.POST || httpMethod == HttpMethod.PUT || httpMethod == HttpMethod.DELETE
                || httpMethod == HttpMethod.OPTIONS || httpMethod == HttpMethod.PATCH;

        if (requestBody != null && !bodyMethod && !requestBody.isEmpty()) {
            throw new IllegalArgumentException("HAR entry carries a request body but its method " + httpMethod + " cannot send one: " + url);
        }

        // An empty postData.text on a body-less method contributes nothing; body("") would only make
        // HttpRequest reject the replay, so neither the body nor its Content-Type is applied.
        final boolean attachBody = requestBody != null && bodyMethod;

        if (attachBody) {
            final Object postDataObj = requestEntry.get("postData");
            final String originalBody = postDataObj instanceof Map<?, ?> postDataMap ? N.stringOf(postDataMap.get("text")) : null;

            if (Strings.isEmpty(originalBody) && Strings.isNotEmpty(requestBody)) {
                // Synthesized params are UTF-8 URL-encoded, regardless of the captured body's headers.
                httpHeaders.setContentType(HttpHeaders.Values.APPLICATION_URL_ENCODED + "; charset=UTF-8");
            } else if (Strings.isNotEmpty(bodyContentType)) {
                WebUtil.setContentTypeByRequestBodyType(bodyContentType, httpHeaders);
            }
        }

        // Validate URL and method support before invoking the cURL logHandler so rejected entries never emit spurious cURL logs.
        final HttpRequest request = HttpRequest.url(url).setHeaders(httpHeaders);
        HttpRequest.checkSupportedMethod(httpMethod);

        if (attachBody) {
            request.body(requestBody);
        }

        final Tuple3<Boolean, Character, Consumer<? super String>> tp = logCurl_TL.get();

        if (tp != null && tp._1 && (tp._3 != defaultCurlLogHandler || logger.isInfoEnabled())) {
            tp._3.accept(WebUtil.buildCurl(httpMethod, url, httpHeaders.map, attachBody ? requestBody : null, attachBody ? bodyContentType : null, tp._2));
        }

        return request.execute(httpMethod, responseClass);
    }

    /**
     * Retrieves a request entry from a HAR file based on URL filtering.
     *
     * <p>This method searches through all entries in the HAR file and returns the first
     * request entry whose URL matches the provided filter predicate.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.u.Optional<Map<String, Object>> requestOpt = HARUtil.findRequestEntry(
     *     new File("capture.har"),
     *     url -> url.contains("/api/users")
     * );
     *
     * requestOpt.ifPresent(request -> {
     *     String url = HARUtil.getRequestUrl(request);
     *     HttpMethod method = HARUtil.getHttpMethodByRequestEntry(request);
     *     com.landawn.abacus.http.HttpHeaders headers = HARUtil.getHeadersByRequestEntry(request);
     *     System.out.println("Found request: " + method + " " + url);
     * });
     * }</pre>
     *
     * @param har the HAR file containing captured HTTP requests.
     * @param filterForTargetUrl predicate to test URLs.
     * @return an {@code Optional} containing the first matching request entry map, or empty if no match is found.
     * @throws IllegalArgumentException if {@code har} or {@code filterForTargetUrl} is {@code null}, or the HAR content is not a JSON object or its
     *         {@code log.entries} structure is malformed.
     * @throws UncheckedIOException if the HAR file cannot be read.
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     */
    public static Optional<Map<String, Object>> findRequestEntry(final File har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, UncheckedIOException, ParsingException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        return findRequestEntry(IOUtil.readAllToString(har), filterForTargetUrl);
    }

    /**
     * Retrieves a request entry from a HAR string based on URL filtering.
     *
     * <p>This method searches through all entries in the HAR content and returns the first
     * request entry whose URL matches the provided filter predicate. This is useful for
     * inspecting request details without sending the actual HTTP request.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * com.landawn.abacus.util.u.Optional<Map<String, Object>> requestOpt = HARUtil.findRequestEntry(
     *     harContent,
     *     url -> url.endsWith("/login")
     * );
     *
     * requestOpt.ifPresent(request -> {
     *     String method = HARUtil.getHttpMethodByRequestEntry(request).name();
     *     com.landawn.abacus.http.HttpHeaders headers = HARUtil.getHeadersByRequestEntry(request);
     *     System.out.println("Method: " + method);
     *     headers.forEach((name, value) -> System.out.println(name + ": " + value));
     * });
     * }</pre>
     *
     * @param har the HAR content as a JSON string.
     * @param filterForTargetUrl predicate to test URLs.
     * @return an {@code Optional} containing the first matching request entry map, or empty if no match is found.
     * @throws IllegalArgumentException if {@code har} or {@code filterForTargetUrl} is {@code null}, or the HAR content is not a JSON object or its
     *         {@code log.entries} structure is malformed.
     * @throws ParsingException if the HAR content cannot be parsed as JSON
     */
    public static Optional<Map<String, Object>> findRequestEntry(final String har, final Predicate<? super String> filterForTargetUrl)
            throws IllegalArgumentException, ParsingException {
        N.checkArgNotNull(har, cs.har);
        N.checkArgNotNull(filterForTargetUrl, cs.filterForTargetUrl);

        final List<Map<String, Object>> entries = readRequestEntries(har);

        if (entries.isEmpty()) {
            return Optional.empty();
        }

        return Stream.of(entries) //
                .filter(m -> filterForTargetUrl.test((String) m.get("url")))
                .first();
    }

    /**
     * Extracts the URL from a HAR request entry.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String url = HARUtil.getRequestUrl(requestEntry);
     * }</pre>
     *
     * @param requestEntry the HAR request entry map.
     * @return the URL string from the request entry, or {@code null} if the entry has no {@code url} field
     * @throws IllegalArgumentException if {@code requestEntry} is {@code null}
     * @throws ClassCastException if the {@code url} field is present but is not a {@code String}
     */
    public static String getRequestUrl(final Map<String, Object> requestEntry) throws IllegalArgumentException, ClassCastException {
        N.checkArgNotNull(requestEntry, cs.requestEntry);

        return (String) requestEntry.get("url");
    }

    /**
     * Extracts the HTTP method from a HAR request entry.
     *
     * <p>The method name in the HAR entry is converted to uppercase and mapped
     * to the corresponding {@link HttpMethod} enum value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpMethod method = HARUtil.getHttpMethodByRequestEntry(requestEntry);
     * }</pre>
     *
     * @param requestEntry the HAR request entry map.
     * @return the HTTP method enum value ({@code GET}, {@code POST}, {@code PUT}, {@code DELETE}, etc.).
     * @throws IllegalArgumentException if {@code requestEntry} is {@code null}, has no {@code method} field, or its value is not a
     *         recognized {@link HttpMethod}.
     */
    public static HttpMethod getHttpMethodByRequestEntry(final Map<String, Object> requestEntry) throws IllegalArgumentException {
        N.checkArgNotNull(requestEntry, cs.requestEntry);

        final Object method = requestEntry.get("method");

        if (method == null) {
            throw new IllegalArgumentException("HAR request entry has no \"method\" field");
        }

        return HttpMethod.valueOf(method.toString().toUpperCase(java.util.Locale.ROOT));
    }

    /**
     * Extracts and filters HTTP headers from a HAR request entry.
     *
     * <p>This method retrieves all headers from the request entry and applies the
     * configured header filter to determine which headers should be included.
     * Headers that don't pass the filter are excluded from the returned {@code HttpHeaders} object.
     * A missing or null headers field produces no headers. Malformed non-null containers, non-object entries,
     * and missing names are rejected with their HAR path. Numbers and booleans in scalar text slots
     * retain the existing {@code N.stringOf(..)} conversion; structured values are rejected.</p>
     *
     * <p>Repeated names follow the combination/rejection policy documented by
     * {@link WebUtil#curlToHttpRequestCode(String)}: supported list fields preserve encounter order,
     * Cookie uses semicolons, and unsupported duplicate fields are rejected. Filtering is applied
     * before combination; a single null value is preserved whenever the filter accepts it - the default
     * filter {@link HttpUtil#isValidHttpHeader(String, String)} does accept a header with no value.</p>
     *
     * <p>The header filter can be configured using {@link #setThreadLocalHeaderFilter(BiPredicate)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HARUtil.getHeadersByRequestEntry(requestEntry);
     * String contentType = (String) headers.get(HttpHeaders.Names.CONTENT_TYPE);
     * }</pre>
     *
     * @param requestEntry the HAR request entry map containing a "headers" array.
     * @return a new {@code HttpHeaders} object containing the filtered headers; empty (never
     *         {@code null}) if the {@code headers} field is absent or null, or nothing passes the filter
     * @throws IllegalArgumentException if {@code requestEntry} is {@code null}, the headers container or entries are malformed,
     *         or included repeated headers cannot be combined without changing their semantics
     * @see #setThreadLocalHeaderFilter(BiPredicate)
     */
    public static HttpHeaders getHeadersByRequestEntry(final Map<String, Object> requestEntry) throws IllegalArgumentException {
        N.checkArgNotNull(requestEntry, cs.requestEntry);

        final BiPredicate<? super String, String> configuredFilter = httpHeaderFilterForHARRequest_TL.get();
        final BiPredicate<? super String, String> httpHeaderValidatorForHARRequest = configuredFilter != null ? configuredFilter
                : defaultHttpHeaderFilterForHARRequest;
        final HttpHeaders httpHeaders = HttpHeaders.wrap(new java.util.LinkedHashMap<>());
        // Validate every header before invoking the filter; a rejected header must not hide malformed input.
        final List<?> headers = validatedHeaders(requestEntry, -1);

        for (final Object e : headers) {
            final Map<?, ?> header = (Map<?, ?>) e;
            final String headerName = N.stringOf(header.get("name"));
            final String headerValue = N.stringOf(header.get("value"));

            if (httpHeaderValidatorForHARRequest.test(headerName, headerValue)) {
                WebUtil.addCapturedHeader(httpHeaders, headerName, headerValue);
            }
        }

        return httpHeaders;
    }

    /**
     * Extracts the request body and MIME type from a HAR request entry.
     *
     * <p>This method retrieves the POST data from the request entry, including both
     * the text content and the MIME type. If {@code postData.text} is absent or empty and HAR
     * {@code postData.params} are present, the params are encoded as
     * {@code application/x-www-form-urlencoded} form data. Because the synthesized bytes are URL-encoded,
     * the returned MIME type is also {@code application/x-www-form-urlencoded}, even if a different
     * (for example multipart) MIME type was recorded without its original body text. Replaying such
     * synthesized data replaces any captured Content-Type with this form type and UTF-8 charset;
     * replaying original text preserves an explicitly supplied Content-Type header. Malformed present nodes
     * are rejected with their HAR path. Scalar numbers and booleans retain the existing text conversion.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Tuple2<String, String> bodyAndType = HARUtil.getBodyAndMimeTypeByRequestEntry(requestEntry);
     * String requestBody = bodyAndType._1;  // {"user":"john","pass":"secret"}, for example
     * String mimeType = bodyAndType._2;     // "application/json", for example
     * }</pre>
     *
     * @param requestEntry the HAR request entry map. A {@code null} entry is treated as having no
     *         {@code postData} and yields a tuple of {@code null} body and {@code null} MIME type.
     * @return a tuple where the first element is the request body text (may be {@code null} if the
     *         request has no body) and the second element is the MIME type (may be {@code null} if
     *         no MIME type is present).
     * @throws IllegalArgumentException if the entry's {@code postData}, {@code postData.text}, {@code postData.mimeType} or
     *         {@code postData.params} is present but malformed (the message names the offending HAR path).
     */
    public static Tuple2<String, String> getBodyAndMimeTypeByRequestEntry(final Map<String, Object> requestEntry) throws IllegalArgumentException {
        return bodyAndMimeType(requestEntry, -1);
    }

    /**
     * Extracts the body text and MIME type of {@code requestEntry}, synthesizing a form body from {@code postData.params} when needed.
     *
     * @throws IllegalArgumentException if {@code postData} or any of its text, MIME type or params nodes is present but malformed
     */
    private static Tuple2<String, String> bodyAndMimeType(final Map<String, Object> requestEntry, final int entryIndex) throws IllegalArgumentException {
        if (requestEntry == null) {
            return Tuple.of(null, null);
        }
        final Map<?, ?> postData = optionalHarMap(requestEntry, "postData", entryIndex, ".postData");
        final String requestBody = harText(postData, "text", entryIndex, ".postData.text", false);
        final String mimeType = harText(postData, "mimeType", entryIndex, ".postData.mimeType", false);
        final List<?> params = validatedPostDataParams(postData, entryIndex);

        // Validate params even when original text wins, but synthesize a body only when it will be used.
        if (Strings.isEmpty(requestBody) && !params.isEmpty()) {
            final String paramsBody = getRequestBodyFromPostDataParams(params);
            if (Strings.isNotEmpty(paramsBody)) {
                return Tuple.of(paramsBody, HttpHeaders.Values.APPLICATION_URL_ENCODED);
            }
        }
        return Tuple.of(requestBody, mimeType);
    }

    /**
     * Returns the {@code params} list of {@code postData} after validating every entry.
     *
     * @throws IllegalArgumentException if {@code params} is not an array, or an entry is not an object, lacks a scalar {@code name}
     *         or has a non-scalar {@code value}
     */
    private static List<?> validatedPostDataParams(final Map<?, ?> postData, final int entryIndex) throws IllegalArgumentException {
        final List<?> params = optionalHarList(postData, "params", entryIndex, ".postData.params");
        int i = 0;
        for (final Object item : params) {
            final Map<?, ?> param = harIndexedMap(item, entryIndex, ".postData.params", i);
            harIndexedScalar(param, "name", entryIndex, ".postData.params", i, ".name", true);
            harIndexedScalar(param, "value", entryIndex, ".postData.params", i, ".value", false);
            i++;
        }
        return params;
    }

    private static String getRequestBodyFromPostDataParams(final List<?> params) {
        final Object[] pairs = new Object[params.size() * 2];
        int idx = 0;
        for (final Object value : params) {
            final Map<?, ?> param = (Map<?, ?>) value;
            pairs[idx++] = N.stringOf(param.get("name"));
            pairs[idx++] = N.defaultIfNull(N.stringOf(param.get("value")), Strings.EMPTY);
        }
        return URLEncodedUtil.encode(pairs, Charsets.UTF_8, NamingPolicy.NO_CHANGE);
    }

    // Validate the whole archive before returning any replayable entry, including entries after the first match.
    // Missing/null optional data is empty; malformed non-null data must not produce a partial replay.
    /**
     * Parses {@code har} and returns the validated {@code request} object of every entry under {@code log.entries}.
     *
     * @throws ParsingException if {@code har} cannot be parsed as JSON
     * @throws IllegalArgumentException if the HAR content is not a JSON object or any part of its {@code log.entries} structure is malformed
     */
    private static List<Map<String, Object>> readRequestEntries(final String har) throws ParsingException, IllegalArgumentException {
        final Map<?, ?> root = harMap(N.fromJson(har, Object.class), "$");
        final Map<?, ?> log = optionalHarMap(root, "log", "log");
        final List<?> entries = optionalHarList(log, "entries", "log.entries");
        final List<Map<String, Object>> requests = new ArrayList<>(entries.size());

        int i = 0;
        for (final Object entryObj : entries) {
            final Map<?, ?> entry = harEntryMap(entryObj, i);
            final Map<String, Object> request = (Map<String, Object>) harRequestMap(entry.get("request"), i);
            harString(request, "url", i, ".url", true);
            harString(request, "method", i, ".method", false);
            validatedHeaders(request, i);
            // Archive validation must not encode bodies for metadata lookups or entries that will be filtered out.
            final Map<?, ?> postData = optionalHarMap(request, "postData", i, ".postData");
            harScalar(postData, "text", i, ".postData.text", false);
            harScalar(postData, "mimeType", i, ".postData.mimeType", false);
            validatedPostDataParams(postData, i);
            requests.add(request);
            i++;
        }

        return requests;
    }

    /**
     * Returns the {@code headers} list of {@code request} after validating every entry.
     *
     * @throws IllegalArgumentException if {@code headers} is not an array, or an entry is not an object, lacks a scalar {@code name}
     *         or has a non-scalar {@code value}
     */
    private static List<?> validatedHeaders(final Map<?, ?> request, final int entryIndex) throws IllegalArgumentException {
        final List<?> headers = optionalHarList(request, "headers", entryIndex, ".headers");
        int i = 0;
        for (final Object item : headers) {
            final Map<?, ?> header = harIndexedMap(item, entryIndex, ".headers", i);
            harIndexedScalar(header, "name", entryIndex, ".headers", i, ".name", true);
            harIndexedScalar(header, "value", entryIndex, ".headers", i, ".value", false);
            i++;
        }
        return headers;
    }

    private static String requestPath(final int entryIndex, final String suffix) {
        return entryIndex >= 0 ? "log.entries[" + entryIndex + "].request" + suffix : "request" + suffix;
    }

    private static String indexedRequestPath(final int entryIndex, final String listSuffix, final int itemIndex, final String fieldSuffix) {
        return requestPath(entryIndex, listSuffix) + "[" + itemIndex + "]" + fieldSuffix;
    }

    private static Map<?, ?> harEntryMap(final Object value, final int entryIndex) throws IllegalArgumentException {
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Malformed HAR at log.entries[" + entryIndex + "]: expected an object");
        }
        return (Map<?, ?>) value;
    }

    private static Map<?, ?> harRequestMap(final Object value, final int entryIndex) throws IllegalArgumentException {
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Malformed HAR at " + requestPath(entryIndex, Strings.EMPTY) + ": expected an object");
        }
        return (Map<?, ?>) value;
    }

    private static Map<?, ?> harIndexedMap(final Object value, final int entryIndex, final String listSuffix, final int itemIndex)
            throws IllegalArgumentException {
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException(
                    "Malformed HAR at " + indexedRequestPath(entryIndex, listSuffix, itemIndex, Strings.EMPTY) + ": expected an object");
        }
        return (Map<?, ?>) value;
    }

    /**
     * Returns the object at {@code key}, or an empty map if it is absent or {@code null}.
     *
     * @throws IllegalArgumentException if the value at {@code key} is present but is not an object
     */
    private static Map<?, ?> optionalHarMap(final Map<?, ?> parent, final String key, final String path) throws IllegalArgumentException {
        final Object value = parent.get(key);
        return value == null ? Map.of() : harMap(value, path);
    }

    private static Map<?, ?> optionalHarMap(final Map<?, ?> parent, final String key, final int entryIndex, final String suffix)
            throws IllegalArgumentException {
        final Object value = parent.get(key);
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Malformed HAR at " + requestPath(entryIndex, suffix) + ": expected an object");
        }
        return (Map<?, ?>) value;
    }

    /**
     * Returns {@code value} as an object node.
     *
     * @throws IllegalArgumentException if {@code value} is not a {@code Map}
     */
    private static Map<?, ?> harMap(final Object value, final String path) throws IllegalArgumentException {
        if (!(value instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Malformed HAR at " + path + ": expected an object");
        }
        return (Map<?, ?>) value;
    }

    /**
     * Returns the array at {@code key}, or an empty list if it is absent or {@code null}.
     *
     * @throws IllegalArgumentException if the value at {@code key} is present but is not an array
     */
    private static List<?> optionalHarList(final Map<?, ?> parent, final String key, final String path) throws IllegalArgumentException {
        final Object value = parent.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?>)) {
            throw new IllegalArgumentException("Malformed HAR at " + path + ": expected an array");
        }
        return (List<?>) value;
    }

    private static List<?> optionalHarList(final Map<?, ?> parent, final String key, final int entryIndex, final String suffix)
            throws IllegalArgumentException {
        final Object value = parent.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?>)) {
            throw new IllegalArgumentException("Malformed HAR at " + requestPath(entryIndex, suffix) + ": expected an array");
        }
        return (List<?>) value;
    }

    /**
     * Returns the scalar at {@code key} converted to text, or {@code null} if it is absent and not {@code required}.
     *
     * @throws IllegalArgumentException if the value at {@code key} is not a string, number or boolean (a missing value counts only
     *         when {@code required})
     */
    private static String harText(final Map<?, ?> parent, final String key, final int entryIndex, final String suffix, final boolean required)
            throws IllegalArgumentException {
        return N.stringOf(harScalar(parent, key, entryIndex, suffix, required));
    }

    /**
     * Returns the scalar at {@code key}, or {@code null} if it is absent and not {@code required}.
     *
     * @throws IllegalArgumentException if the value at {@code key} is not a string, number or boolean (a missing value counts only
     *         when {@code required})
     */
    private static Object harScalar(final Map<?, ?> parent, final String key, final int entryIndex, final String suffix, final boolean required)
            throws IllegalArgumentException {
        final Object value = parent.get(key);
        if (value == null && !required) {
            return null;
        }
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
            throw new IllegalArgumentException("Malformed HAR at " + requestPath(entryIndex, suffix) + ": expected a scalar text value");
        }
        return value;
    }

    private static Object harIndexedScalar(final Map<?, ?> parent, final String key, final int entryIndex, final String listSuffix, final int itemIndex,
            final String fieldSuffix, final boolean required) throws IllegalArgumentException {
        final Object value = parent.get(key);
        if (value == null && !required) {
            return null;
        }
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
            throw new IllegalArgumentException(
                    "Malformed HAR at " + indexedRequestPath(entryIndex, listSuffix, itemIndex, fieldSuffix) + ": expected a scalar text value");
        }
        return value;
    }

    /**
     * Returns the string at {@code key}, or {@code null} if it is absent and not {@code required}.
     *
     * @throws IllegalArgumentException if the value at {@code key} is not a string (a missing value counts only when {@code required})
     */
    private static String harString(final Map<?, ?> parent, final String key, final int entryIndex, final String suffix, final boolean required)
            throws IllegalArgumentException {
        final Object value = parent.get(key);
        if (value == null && !required) {
            return null;
        }
        if (!(value instanceof String)) {
            throw new IllegalArgumentException("Malformed HAR at " + requestPath(entryIndex, suffix) + ": expected a string");
        }
        return (String) value;
    }

    private HARUtil() {
        // Utility class.
    }
}
