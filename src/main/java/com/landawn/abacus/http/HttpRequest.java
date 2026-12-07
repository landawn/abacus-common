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

import java.io.File;
import java.io.OutputStream;
import java.io.Writer;
import java.net.Proxy;
import java.net.URL;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import javax.net.ssl.SSLSocketFactory;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.exception.HttpResponseException;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.URLEncodedUtil;
import com.landawn.abacus.util.cs;

/**
 * A fluent, builder-style API for building and executing a single HTTP request using {@link HttpClient}.
 * This class provides a builder-style interface for configuring HTTP requests with various options
 * such as headers, authentication, timeouts, and request bodies.
 *
 * <p>The static {@code url(...)} factories create a new dedicated {@link HttpClient} per request;
 * {@link #create(HttpClient)} instead reuses a caller-supplied client. An {@code HttpClient} holds no
 * pooled resources of its own (socket reuse is handled by the JDK's keep-alive cache), so a
 * discarded one needs no cleanup. Reusing a long-lived client via {@link #create(HttpClient)} still
 * avoids re-validating the URL on every request.</p>
 *
 * <p>A configured {@code HttpRequest} may be executed more than once; each execution re-sends the
 * currently configured payload, headers and settings. A request built by a {@code url(...)} factory
 * admits <b>one</b> in-flight execution at a time: a second {@code async*} execution started before
 * the first has completed fails with a {@link java.util.concurrent.RejectedExecutionException}
 * (delivered through its future). Use {@link #create(HttpClient)} with a client whose
 * {@code maxConnection} allows it for concurrent executions.</p>
 *
 * <p><b>Payload routing:</b> {@link #query(Map)}/{@link #query(String)} append to the URL and are
 * valid for methods that take no body; {@link #body(Object)} and the {@code *Body} helpers send a
 * request body and are valid for POST, PUT, DELETE and OPTIONS. A payload configured for a method it does not
 * suit is rejected with an {@link IllegalStateException} at execution time rather than silently dropping it.
 * The query and the body share one slot, so whichever of them is configured last replaces the other: for
 * example {@code query(params).jsonBody(obj).post()} sends the body without the query.</p>
 *
 * <p><b>Asynchronous execution:</b> the {@code async*} methods validate their own arguments
 * synchronously ({@code null} method or executor) but validate output targets and perform other checks when the
 * task runs, so an unsupported {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT} ({@link UnsupportedOperationException}), a
 * payload/method mismatch ({@link IllegalStateException}) and the in-flight limit
 * ({@link java.util.concurrent.RejectedExecutionException}) are reported through the returned
 * future rather than thrown to the caller.</p>
 *
 * <p><b>Thread Safety:</b> Instances of this class are <i>not</i> thread-safe. Build and execute
 * each request on a single thread.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Simple GET request
 * String response = HttpRequest.url("http://localhost:18080/users")
 *     .get(String.class);
 *
 * // POST request with JSON body and headers
 * User createdUser = HttpRequest.url("http://localhost:18080/users")
 *     .header("Authorization", "Bearer token123")
 *     .jsonBody(new User("John", "Doe"))
 *     .post(User.class);
 *
 * // Async request with custom timeout
 * ContinuableFuture<String> future = HttpRequest.url("http://localhost:18080/data")
 *     .connectTimeout(5000)
 *     .readTimeout(10000)
 *     .asyncGet(String.class);
 * }</pre>
 *
 * <p>Unlike {@link HttpClient#get()}, which returns the response body as a {@code String}, the
 * no-argument accessors here ({@link #get()}, {@link #post()}, ...) return the full
 * {@link HttpResponse}. Pass an explicit result class when you want a deserialized body.</p>
 *
 * @see HttpClient
 * @see HttpResponse
 * @see HttpResponseException
 * @see HttpHeaders
 * @see HttpSettings
 * @see URLEncodedUtil
 * @see com.landawn.abacus.http.v2.HttpRequest
 */
public final class HttpRequest {

    private enum RequestTarget {
        NONE, QUERY, BODY
    }

    private final HttpClient httpClient;

    private HttpSettings settings;

    private Object request;

    private RequestTarget requestTarget = RequestTarget.NONE;

    /**
     * Constructs an {@code HttpRequest} bound to the given client. This constructor is
     * package-private, so use {@link #create(HttpClient)} or one of the {@code url(...)} factories.
     *
     * @param httpClient the client used to execute this request; must not be {@code null}
     * @throws IllegalArgumentException if {@code httpClient} is {@code null}.
     */
    HttpRequest(final HttpClient httpClient) throws IllegalArgumentException {
        this.httpClient = N.checkArgNotNull(httpClient, cs.httpClient);
    }

    /**
     * Creates an HttpRequest instance with the specified HttpClient.
     * This method is useful when you want to use an existing HttpClient with specific configuration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpClient client = HttpClient.create("http://localhost:18080/data");
     * HttpRequest request = HttpRequest.create(client);
     * // String response = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param httpClient The HttpClient to use for the request. Must not be {@code null}.
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code httpClient} is {@code null}.
     */
    public static HttpRequest create(final HttpClient httpClient) throws IllegalArgumentException {
        return new HttpRequest(httpClient);
    }

    /**
     * Creates an HttpRequest for the specified URL with default connection and read timeouts.
     * A new HttpClient is created internally for this request; it owns no pooled resources, so
     * nothing has to be released afterwards. That client admits <b>one</b> in-flight execution at a
     * time: a second concurrent {@code async*} execution of the same request fails with a
     * {@link java.util.concurrent.RejectedExecutionException} delivered through its future. For
     * concurrent executions use {@link #create(HttpClient)} with a client sized accordingly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String response = HttpRequest.url("http://localhost:18080/data").get(String.class);
     * }</pre>
     *
     * @param url The target URL for the request
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null}, empty, relative, or has malformed URI syntax, or its
     *         recognized protocol is neither HTTP nor HTTPS.
     * @throws UncheckedIOException if converting the URL text to a URL fails, including when its protocol has no installed handler
     */
    public static HttpRequest url(final String url) throws IllegalArgumentException, UncheckedIOException {
        return url(url, HttpClient.DEFAULT_CONNECTION_TIMEOUT, HttpClient.DEFAULT_READ_TIMEOUT);
    }

    /**
     * Creates an HttpRequest for the specified URL with custom timeouts.
     * A new HttpClient is created internally for this request; it owns no pooled resources, so
     * nothing has to be released afterwards. That client admits <b>one</b> in-flight execution at a
     * time: a second concurrent {@code async*} execution of the same request fails with a
     * {@link java.util.concurrent.RejectedExecutionException} delivered through its future. For
     * concurrent executions use {@link #create(HttpClient)} with a client sized accordingly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String response = HttpRequest.url("http://localhost:18080/data", 5000, 10000).get(String.class);
     * }</pre>
     *
     * @param url The target URL for the request
     * @param connectTimeoutInMillis Connection timeout in milliseconds; {@code 0} selects {@link HttpClient#DEFAULT_CONNECTION_TIMEOUT} rather than no timeout
     * @param readTimeoutInMillis Read timeout in milliseconds; {@code 0} selects {@link HttpClient#DEFAULT_READ_TIMEOUT} rather than no timeout
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null}, empty, relative, or has malformed URI syntax, or its
     *         recognized protocol is neither HTTP nor HTTPS, or either timeout is negative.
     * @throws UncheckedIOException if converting the URL text to a URL fails, including when its protocol has no installed handler
     */
    public static HttpRequest url(final String url, final long connectTimeoutInMillis, final long readTimeoutInMillis)
            throws IllegalArgumentException, UncheckedIOException {
        return new HttpRequest(HttpClient.create(url, 1, connectTimeoutInMillis, readTimeoutInMillis));
    }

    /**
     * Creates an HttpRequest for the specified URL with default connection and read timeouts.
     * A new HttpClient is created internally for this request; it owns no pooled resources, so
     * nothing has to be released afterwards. That client admits <b>one</b> in-flight execution at a
     * time: a second concurrent {@code async*} execution of the same request fails with a
     * {@link java.util.concurrent.RejectedExecutionException} delivered through its future. For
     * concurrent executions use {@link #create(HttpClient)} with a client sized accordingly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * URL url = new URL("http://localhost:18080/data");
     * HttpRequest request = HttpRequest.url(url);
     * // String response = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param url The target URL for the request
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null}, is not valid URI syntax, or its scheme is not {@code http} or
     *         {@code https}.
     */
    public static HttpRequest url(final URL url) throws IllegalArgumentException {
        return url(url, HttpClient.DEFAULT_CONNECTION_TIMEOUT, HttpClient.DEFAULT_READ_TIMEOUT);
    }

    /**
     * Creates an HttpRequest for the specified URL with custom timeouts.
     * A new HttpClient is created internally for this request; it owns no pooled resources, so
     * nothing has to be released afterwards. That client admits <b>one</b> in-flight execution at a
     * time: a second concurrent {@code async*} execution of the same request fails with a
     * {@link java.util.concurrent.RejectedExecutionException} delivered through its future. For
     * concurrent executions use {@link #create(HttpClient)} with a client sized accordingly.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * URL url = new URL("http://localhost:18080/data");
     * HttpRequest request = HttpRequest.url(url, 5000, 10000);  // 5s connect, 10s read timeout
     * // String response = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param url The target URL for the request
     * @param connectTimeoutInMillis Connection timeout in milliseconds; {@code 0} selects {@link HttpClient#DEFAULT_CONNECTION_TIMEOUT} rather than no timeout
     * @param readTimeoutInMillis Read timeout in milliseconds; {@code 0} selects {@link HttpClient#DEFAULT_READ_TIMEOUT} rather than no timeout
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null}, is not valid URI syntax, its scheme is not {@code http} or
     *         {@code https}, or either timeout is negative.
     */
    public static HttpRequest url(final URL url, final long connectTimeoutInMillis, final long readTimeoutInMillis) throws IllegalArgumentException {
        return new HttpRequest(HttpClient.create(url, 1, connectTimeoutInMillis, readTimeoutInMillis));
    }

    /**
     * Replaces this request's scalar settings with those of {@code httpSettings} and merges its
     * headers in.
     *
     * <p>Timeouts, SSL factory, proxy, content format and the connection flags are <b>overwritten</b>
     * with the provided settings' current state, so anything configured earlier on this request —
     * a {@link #connectTimeout(long)} set before this call, for example — is discarded. Headers are
     * merged, with same-named provided headers replacing existing ones. Connection flags the
     * provided settings never set stay unset, so they keep falling back to the client-level
     * defaults. The content format is copied exactly as it was configured on the provided settings:
     * a format that is merely <i>derived</i> from their {@code Content-Type} header is not frozen
     * into this request, so a later {@link #formBody(Object)} or {@code Content-Type} header change
     * still selects the serializer. The provided settings are not modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = new HttpSettings()
     *     .header("User-Agent", "MyApp/1.0")
     *     .setConnectTimeout(5000);
     * HttpRequest.url("http://localhost:18080")
     *     .settings(settings)
     *     .get();
     * }</pre>
     *
     * @param httpSettings The HTTP settings to apply. If {@code null}, this method has no effect.
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code httpSettings} contains a {@code null} header name.
     * @see HttpSettings
     */
    @Beta
    public HttpRequest settings(final HttpSettings httpSettings) throws IllegalArgumentException {
        if (httpSettings != null) {
            final HttpHeaders sourceHeaders = httpSettings.headersOrNull();

            if (sourceHeaders != null && !sourceHeaders.isEmpty()) {
                for (final String key : sourceHeaders.map.keySet()) {
                    N.checkArgNotNull(key, cs.name);
                }
            }

            checkSettings();
            // Explicit merge, NOT Beans.mergeInto: the bean copy aliased the caller's live
            // HttpHeaders instance into this request (later per-request headers such as basicAuth
            // credentials leaked back into the shared settings object) and injected null-valued
            // Content-Type/Content-Encoding header entries via the synthetic bean properties.
            // The RAW format is copied (as copy() does), not getContentFormat(): that accessor derives
            // JSON from a template's Content-Type header, and freezing the derived value into this
            // request's field made a later formBody(..)/header("Content-Type", ..) change the label
            // on the wire but not the serializer. The merged headers carry the derivation instead.
            settings.setConnectTimeout(httpSettings.getConnectTimeout())
                    .setReadTimeout(httpSettings.getReadTimeout())
                    .setSSLSocketFactory(httpSettings.getSSLSocketFactory())
                    .setProxy(httpSettings.getProxy())
                    .setContentFormat(httpSettings.contentFormatOrNull());

            // Copied as tri-state rather than through the boolean setters: materializing the
            // defaults here would mark every flag "explicitly set" and stop it falling back to the
            // client-level HttpSettings.
            settings.copyConnectionFlagsFrom(httpSettings);

            // The source is read-only input: headers() would create an empty HttpHeaders on the
            // caller's template and flip its getContentFormat() from null to NONE.
            if (sourceHeaders != null && !sourceHeaders.isEmpty()) {
                settings.headers().setAll(sourceHeaders.map);
            }
        }

        return this;
    }

    /**
     * Sets HTTP Basic Authentication header using the specified username and password.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/secure")
     *     .basicAuth("username", "password")
     *     .get();
     * }</pre>
     *
     * @param username The username for authentication
     * @param password The password for authentication
     * @return This HttpRequest instance for method chaining
     * @see HttpHeaders#setBasicAuthentication(String, String)
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest basicAuth(final String username, final String password) {
        checkSettings();

        settings.basicAuth(username, password);

        return this;
    }

    /**
     * Sets an HTTP header with the specified name and value.
     * If this request already has any headers with that name, they are all replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080")
     *     .header("Authorization", "Bearer token123")
     *     .header("Accept", "application/json")
     *     .get();
     * }</pre>
     *
     * @param name The header name; must not be {@code null}
     * @param value The header value; may be {@code null}
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code name} is {@code null}.
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest header(final String name, final Object value) throws IllegalArgumentException {
        checkSettings();

        settings.header(name, value);

        return this;
    }

    /**
     * Sets two HTTP headers with the specified names and values.
     * If this request already has any headers with those names, they are all replaced.
     * This is a convenience method for setting multiple headers at once.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080")
     *     .headers("Authorization", "Bearer token123",
     *              "Accept", "application/json")
     *     .get();
     * }</pre>
     *
     * @param name1 The first header name
     * @param value1 The first header value
     * @param name2 The second header name
     * @param value2 The second header value
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code name1} or {@code name2} is {@code null}.
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest headers(final String name1, final Object value1, final String name2, final Object value2) throws IllegalArgumentException {
        checkSettings();

        settings.headers(name1, value1, name2, value2);

        return this;
    }

    /**
     * Sets three HTTP headers with the specified names and values.
     * If this request already has any headers with those names, they are all replaced.
     * This is a convenience method for setting multiple headers at once.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080")
     *     .headers("Authorization", "Bearer token123",
     *              "Accept", "application/json",
     *              "User-Agent", "MyApp/1.0")
     *     .get();
     * }</pre>
     *
     * @param name1 The first header name
     * @param value1 The first header value
     * @param name2 The second header name
     * @param value2 The second header value
     * @param name3 The third header name
     * @param value3 The third header value
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code name1}, {@code name2} or {@code name3} is {@code null}.
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest headers(final String name1, final Object value1, final String name2, final Object value2, final String name3, final Object value3)
            throws IllegalArgumentException {
        checkSettings();

        settings.headers(name1, value1, name2, value2, name3, value3);

        return this;
    }

    /**
     * Merges the given header entries into the headers already on this request.
     * For each entry in the map, a header with the same name is overwritten with the new value,
     * while any existing headers whose names are <i>not</i> present in the map are kept unchanged.
     * This is a merge, not a replace-all: use {@link #setHeaders(HttpHeaders)} if you want to
     * discard all prior headers and install a fresh set.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> headers = Map.of(
     *     "Authorization", "Bearer token123",
     *     "Content-Type", "application/json"
     * );
     * HttpRequest.url("http://localhost:18080")
     *     .headers(headers)
     *     .get();
     * }</pre>
     *
     * @param headers A map containing header names and values; {@code null} is ignored (no-op),
     *        like the sibling header setters
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if any key in {@code headers} is {@code null}.
     * @see #setHeaders(HttpHeaders)
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest headers(final Map<String, ?> headers) throws IllegalArgumentException {
        // Null-tolerant like the sibling setters (setHeaders, query, settings): adding
        // "no headers" is a no-op rather than an NPE from the underlying map iteration.
        if (N.notEmpty(headers)) {
            checkSettings().headers(headers);
        }

        return this;
    }

    /**
     * Resets all headers on this request with the specified headers.
     * This method discards every header previously set on this request and installs the entries of
     * the provided instance instead. It is the replace-all counterpart of {@link #headers(Map)},
     * which merges. The entries are copied, so later changes to {@code headers} are not picked up.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create()
     *     .setAuthorization("Bearer token123")
     *     .setAccept("application/json");
     * HttpRequest.url("http://localhost:18080")
     *     .setHeaders(headers)
     *     .get();
     * }</pre>
     *
     * @param headers The HttpHeaders instance to set; {@code null} clears all headers
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code headers} contains a {@code null} header name (possible for an instance created by
     *         {@link HttpHeaders#wrap(Map)}).
     * @see #headers(Map)
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest setHeaders(final HttpHeaders headers) throws IllegalArgumentException {
        checkSettings();

        settings.setHeaders(headers);

        return this;
    }

    /**
     * Sets the connection timeout in milliseconds for this HTTP request.
     * The connection timeout defines how long to wait when establishing a connection
     * to the remote server before timing out.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080")
     *     .connectTimeout(5000) // 5 seconds
     *     .get();
     * }</pre>
     *
     * @param connectTimeout The connection timeout in milliseconds. Must be non-negative;
     *        {@code 0} means "not set", so the client-level default applies.
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code connectTimeout} is negative.
     */
    public HttpRequest connectTimeout(final long connectTimeout) throws IllegalArgumentException {
        checkSettings();

        settings.setConnectTimeout(connectTimeout);

        return this;
    }

    /**
     * Sets the connection timeout using a Duration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080")
     *     .connectTimeout(Duration.ofSeconds(5))
     *     .get();
     * }</pre>
     *
     * @param connectTimeout The connection timeout as a Duration; must not be {@code null} and must
     *        not be negative. Sub-millisecond precision is truncated; {@link Duration#ZERO} (or any
     *        sub-millisecond duration that truncates to {@code 0}) means "not set", so the client-level default applies.
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code connectTimeout} is {@code null} or negative.
     * @throws ArithmeticException if {@code connectTimeout} is too large to be expressed as a {@code long} number of milliseconds
     */
    public HttpRequest connectTimeout(final Duration connectTimeout) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(connectTimeout, cs.connectTimeout);

        if (connectTimeout.isNegative()) {
            throw new IllegalArgumentException("'connectTimeout' must not be negative: " + connectTimeout);
        }

        checkSettings();

        settings.setConnectTimeout(connectTimeout.toMillis());

        return this;
    }

    /**
     * Sets the read timeout in milliseconds for this HTTP request.
     * The read timeout defines how long to wait for data to be received from
     * the server after the connection has been established.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080")
     *     .readTimeout(10000) // 10 seconds
     *     .get();
     * }</pre>
     *
     * @param readTimeout The read timeout in milliseconds. Must be non-negative;
     *        {@code 0} means "not set", so the client-level default applies.
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code readTimeout} is negative.
     */
    public HttpRequest readTimeout(final long readTimeout) throws IllegalArgumentException {
        checkSettings();

        settings.setReadTimeout(readTimeout);

        return this;
    }

    /**
     * Sets the read timeout using a Duration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080")
     *     .readTimeout(Duration.ofSeconds(10))
     *     .get();
     * }</pre>
     *
     * @param readTimeout The read timeout as a Duration; must not be {@code null} and must not be
     *        negative. Sub-millisecond precision is truncated; {@link Duration#ZERO} (or any
     *        sub-millisecond duration that truncates to {@code 0}) means "not set", so the client-level default applies.
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code readTimeout} is {@code null} or negative.
     * @throws ArithmeticException if {@code readTimeout} is too large to be expressed as a {@code long} number of milliseconds
     */
    public HttpRequest readTimeout(final Duration readTimeout) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(readTimeout, cs.readTimeout);

        if (readTimeout.isNegative()) {
            throw new IllegalArgumentException("'readTimeout' must not be negative: " + readTimeout);
        }

        checkSettings();

        settings.setReadTimeout(readTimeout.toMillis());

        return this;
    }

    /**
     * Sets whether to use caches for this HTTP request.
     * When enabled, the request may use cached responses according to HTTP caching rules.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/static-data")
     *     .useCaches(true)
     *     .get();
     * }</pre>
     *
     * @param useCaches {@code true} to enable caching, {@code false} to disable
     * @return This HttpRequest instance for method chaining
     */
    public HttpRequest useCaches(final boolean useCaches) {
        checkSettings();

        settings.useCaches(useCaches);

        return this;
    }

    /**
     * Sets the SSL socket factory for HTTPS connections.
     * This allows customization of SSL/TLS behavior, such as trusting specific certificates
     * or using custom trust managers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SSLSocketFactory factory = createCustomSSLFactory();
     * HttpRequest.url("https://localhost:18443")
     *     .sslSocketFactory(factory)
     *     .get();
     * }</pre>
     *
     * @param sslSocketFactory The SSL socket factory to use; {@code null} clears any previously set
     *        factory so the client-level factory applies, or the platform default if the client has none.
     * @return This HttpRequest instance for method chaining
     * @see HttpSettings#setSSLSocketFactory(SSLSocketFactory)
     */
    public HttpRequest sslSocketFactory(final SSLSocketFactory sslSocketFactory) {
        checkSettings();

        settings.setSSLSocketFactory(sslSocketFactory);

        return this;
    }

    /**
     * Sets the proxy for this HTTP request.
     * This allows the request to be routed through a proxy server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("proxy.example.com", 8080));
     * HttpRequest.url("http://localhost:18080")
     *     .proxy(proxy)
     *     .get();
     * }</pre>
     *
     * @param proxy The proxy to use; {@code null} clears the request-level override so the client-level
     *        proxy or platform proxy selection applies. Use {@link Proxy#NO_PROXY} to request a direct connection.
     * @return This HttpRequest instance for method chaining
     * @see HttpSettings#setProxy(Proxy)
     */
    public HttpRequest proxy(final Proxy proxy) {
        checkSettings();

        settings.setProxy(proxy);

        return this;
    }

    /**
     * Sets query parameters for body-less requests (GET, DELETE, HEAD, ...) as a raw query string.
     * Passing {@code null} or an empty string clears any previously configured query/body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/search")
     *     .query("q=test&page=1")
     *     .get();
     * }</pre>
     *
     * @param query The query string (already URL-encoded). {@code null} or empty clears any previously set value.
     * @return This HttpRequest instance for method chaining
     */
    public HttpRequest query(final String query) {
        if (Strings.isEmpty(query)) {
            request = null;
            requestTarget = RequestTarget.NONE;
        } else {
            request = query;
            requestTarget = RequestTarget.QUERY;
        }

        return this;
    }

    /**
     * Sets query parameters for body-less requests (GET, DELETE, HEAD, ...) from a map.
     * The entries are URL-encoded and appended to the URL when the request is executed.
     * A {@code null} or empty map clears any previously configured query/body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> params = Map.of("q", "test", "page", 1);
     * HttpRequest.url("http://localhost:18080/search")
     *     .query(params)
     *     .get();
     * }</pre>
     *
     * @param queryParams A map containing query parameter names and values. {@code null} or empty clears any previously set value.
     * @return This HttpRequest instance for method chaining
     */
    public HttpRequest query(final Map<String, ?> queryParams) {
        if (queryParams == null || queryParams.isEmpty()) {
            request = null;
            requestTarget = RequestTarget.NONE;
        } else {
            request = queryParams;
            requestTarget = RequestTarget.QUERY;
        }

        return this;
    }

    /**
     * Sets the request body as JSON string and sets the Content-Type header to application/json.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody("{\"name\":\"John\",\"age\":30}")
     *     .post();
     * }</pre>
     *
     * @param json The JSON string; must not be {@code null}
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code json} is {@code null}
     */
    public HttpRequest jsonBody(final String json) throws IllegalArgumentException {
        N.checkArgNotNull(json, cs.json);

        setContentType(HttpHeaders.Values.APPLICATION_JSON);

        request = json;
        requestTarget = RequestTarget.BODY;

        return this;
    }

    /**
     * Sets the request body as JSON by serializing the specified object and sets the Content-Type header to application/json.
     * If serialization fails, neither the body nor the Content-Type header of this request is changed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", "Doe");
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(user)
     *     .post();
     * }</pre>
     *
     * @param obj The object to serialize as JSON
     * @return This HttpRequest instance for method chaining
     * @throws ParsingException if serializing {@code obj} to JSON fails because of unsupported or cyclic content
     * @throws UncheckedIOException if a value serializer cannot read an underlying stream or reader while serializing {@code obj}
     */
    public HttpRequest jsonBody(final Object obj) throws ParsingException, UncheckedIOException {
        // Serialized before the Content-Type is touched, so a failure leaves the request unchanged
        // instead of relabelling a previously configured body.
        final String json = N.toJson(obj);

        setContentType(HttpHeaders.Values.APPLICATION_JSON);

        request = json;
        requestTarget = RequestTarget.BODY;

        return this;
    }

    /**
     * Sets the request body as an XML string and sets the Content-Type header to application/xml.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String xml = "<user><name>John</name><age>30</age></user>";
     * HttpRequest.url("http://localhost:18080/users")
     *     .xmlBody(xml)
     *     .post();
     * }</pre>
     *
     * @param xml The XML string to send as the request body; must not be {@code null}
     * @return This HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code xml} is {@code null}
     */
    public HttpRequest xmlBody(final String xml) throws IllegalArgumentException {
        N.checkArgNotNull(xml, cs.xml);

        setContentType(HttpHeaders.Values.APPLICATION_XML);

        request = xml;
        requestTarget = RequestTarget.BODY;

        return this;
    }

    /**
     * Sets the request body as XML by serializing the specified object and sets the Content-Type header to application/xml.
     * The object is serialized using the internal XML serialization mechanism. If serialization fails, neither the body nor
     * the Content-Type header of this request is changed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * HttpRequest.url("http://localhost:18080/users")
     *     .xmlBody(user)
     *     .post();
     * }</pre>
     *
     * @param obj The object to serialize as XML through {@link N#toXml(Object)}; may be {@code null}.
     * @return This HttpRequest instance for method chaining
     * @throws ParsingException if serializing {@code obj} to XML fails because of unsupported or cyclic content
     * @throws UncheckedIOException if a value serializer cannot read an underlying stream or reader while serializing {@code obj}
     */
    public HttpRequest xmlBody(final Object obj) throws ParsingException, UncheckedIOException {
        // Serialized before the Content-Type is touched, so a failure leaves the request unchanged.
        final String xml = N.toXml(obj);

        setContentType(HttpHeaders.Values.APPLICATION_XML);

        request = xml;
        requestTarget = RequestTarget.BODY;

        return this;
    }

    /**
     * Sets the request body as form URL-encoded data from a map and sets the Content-Type header to application/x-www-form-urlencoded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> formData = Map.of("username", "john", "password", "secret");
     * HttpRequest.url("http://localhost:18080/login")
     *     .formBody(formData)
     *     .post();
     * }</pre>
     *
     * @param formBodyByMap A map containing form field names and values; keys must be non-{@code null} {@code String}
     *        instances (and non-empty when the associated value is {@code null}). Validation and URL-encoding happen at
     *        execution time, where a non-{@code String} key throws {@link ClassCastException} and a {@code null} or
     *        invalid key throws {@link IllegalArgumentException}.
     * @return This HttpRequest instance for method chaining
     */
    public HttpRequest formBody(final Map<?, ?> formBodyByMap) {
        setContentType(HttpHeaders.Values.APPLICATION_URL_ENCODED);

        request = formBodyByMap;
        requestTarget = RequestTarget.BODY;

        return this;
    }

    /**
     * Sets the request body as form URL-encoded data from a bean object and sets the Content-Type header to application/x-www-form-urlencoded.
     * The bean's properties are extracted and encoded as form fields.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LoginForm form = new LoginForm("john", "secret");
     * HttpRequest.url("http://localhost:18080/login")
     *     .formBody(form)
     *     .post();
     * }</pre>
     *
     * @param formBodyByBean A bean object whose properties will be used as form fields, or {@code null} for no body.
     * @return This HttpRequest instance for method chaining
     */
    public HttpRequest formBody(final Object formBodyByBean) {
        setContentType(HttpHeaders.Values.APPLICATION_URL_ENCODED);

        request = formBodyByBean;
        requestTarget = RequestTarget.BODY;

        return this;
    }

    private void setContentType(final String contentType) {
        checkSettings();

        // Inspect the explicit Content-Type header (not settings.getContentType(), which may be derived from
        // settings.contentFormat) so parameters like charset are preserved when the header media type already matches.
        final String configuredContentType = HttpUtil.getContentType(settings.headersOrNull());
        final int parameterSeparatorIndex = configuredContentType == null ? -1 : configuredContentType.indexOf(';');
        final String configuredMediaType = parameterSeparatorIndex < 0 ? configuredContentType : configuredContentType.substring(0, parameterSeparatorIndex);

        if (Strings.isEmpty(configuredMediaType) || !contentType.equalsIgnoreCase(configuredMediaType.trim())) {
            settings.header(HttpHeaders.Names.CONTENT_TYPE, contentType);
        }

        // Reconcile any explicit contentFormat copied from settings(...) so HttpClient does not serialize
        // with a stale format (e.g. JSON/XML/Kryo) under the new Content-Type header.
        final ContentFormat existingFormat = settings.contentFormatOrNull();

        if (existingFormat != null && existingFormat != ContentFormat.NONE) {
            final String existingEncoding = existingFormat == ContentFormat.KRYO ? Strings.EMPTY : HttpUtil.getContentEncoding(existingFormat);

            if (Strings.isEmpty(existingEncoding)) {
                settings.setContentFormat(null);
            } else {
                final ContentFormat reconciled = HttpUtil.getContentFormat(contentType, existingEncoding);

                if (reconciled != ContentFormat.NONE) {
                    settings.setContentFormat(reconciled);
                } else if (Strings.isNotEmpty(HttpUtil.getContentType(existingFormat))) {
                    // No compressed constant exists for the new media type (e.g. form or Kryo after JSON_GZIP/XML_LZ4):
                    // keep the compression as a compression-only format (GZIP, LZ4, ...), which HttpClient combines with
                    // the request's Content-Type, instead of silently dropping it. A bare Content-Encoding header would
                    // not do: it is not used to compress the body, so the request would claim a compression it lacks.
                    final ContentFormat compressionOnly = HttpUtil.getContentFormat(null, existingEncoding);
                    settings.setContentFormat(compressionOnly == ContentFormat.NONE ? null : compressionOnly);
                }
            }
        }
    }

    /**
     * Sets the request body to the specified object.
     * The body can be a String, byte[], File, InputStream, Reader, or any object that will be serialized.
     * The Content-Type header should be set separately when using this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = {1, 2, 3, 4};
     * HttpRequest.url("http://localhost:18080/upload")
     *     .header("Content-Type", "application/octet-stream")
     *     .body(data)
     *     .post();
     * }</pre>
     *
     * @param requestBody The request body. Accepted types include String, byte[], File, InputStream, Reader, or any serializable object.
     * @return This HttpRequest instance for method chaining
     */
    public HttpRequest body(final Object requestBody) {
        request = requestBody;
        requestTarget = RequestTarget.BODY;

        return this;
    }

    /**
     * Executes a GET request and returns the response as an HttpResponse.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = HttpRequest.url("http://localhost:18080/data").get();
     * System.out.println("Status: " + response.statusCode());
     * System.out.println("Body: " + response.body(String.class));
     * }</pre>
     *
     * @return The HttpResponse object containing status, headers, and body, or {@code null} when one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalStateException if a request body was configured for a method that does not permit one
     * @throws IllegalArgumentException if the configured query cannot be encoded into the URL (a pre-encoded {@code String} that is not valid
     *         URI syntax, or a {@code Map} with a {@code null} key)
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the request or reading the response fails with an I/O exception
     */
    public HttpResponse get() throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException {
        return get(HttpResponse.class);
    }

    /**
     * Executes a GET request and deserializes the response to the specified type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = HttpRequest.url("http://localhost:18080/users/123")
     *     .get(User.class);
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object
     * @return The deserialized response object, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class},
     *         or if one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalStateException if a request body was configured for a method that does not permit one
     * @throws IllegalArgumentException if the configured query cannot be encoded into the URL (a pre-encoded {@code String} that is not valid
     *         URI syntax, or a {@code Map} with a {@code null} key)
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the request or reading the response fails with an I/O exception
     * @throws HttpResponseException if the response status code is not 2xx and {@code resultClass} is not {@link HttpResponse}
     */
    public <T> T get(final Class<T> resultClass)
            throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException, HttpResponseException {
        return execute(HttpMethod.GET, resultClass);
    }

    /**
     * Executes a POST request and returns the response as an HttpResponse.
     * POST requests typically send data to the server to create or update a resource.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(new User("John", "Doe"))
     *     .post();
     * }</pre>
     *
     * @return The HttpResponse object containing status code, headers, and response body, or {@code null} when one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalStateException if query parameters were configured for this body-based request
     * @throws IllegalArgumentException if a {@code Content-Encoding} configured for this request conflicts with the compression the active
     *         content format applies to the body
     * @throws UnsupportedOperationException if a request body is configured with Brotli compression, or a character-encoded request body is
     *         configured with a decode-only charset
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if opening the connection, transmitting the HTTP request or reading its response fails
     */
    public HttpResponse post() throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException {
        return post(HttpResponse.class);
    }

    /**
     * Executes a POST request and deserializes the response to the specified type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User newUser = new User("John", "Doe");
     * User createdUser = HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(newUser)
     *     .post(User.class);
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object
     * @return The deserialized response object, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class},
     *         or if one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalStateException if query parameters were configured for this body-based request
     * @throws IllegalArgumentException if a {@code Content-Encoding} configured for this request conflicts with the compression the active
     *         content format applies to the body
     * @throws UnsupportedOperationException if a request body is configured with Brotli compression, or a character-encoded request body is
     *         configured with a decode-only charset
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the request or reading the response fails with an I/O exception
     * @throws HttpResponseException if the response status code is not 2xx and {@code resultClass} is not {@link HttpResponse}
     */
    public <T> T post(final Class<T> resultClass)
            throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException, HttpResponseException {
        return execute(HttpMethod.POST, resultClass);
    }

    /**
     * Executes a PUT request and returns the response as an HttpResponse.
     * PUT requests typically replace an entire resource on the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .put();
     * }</pre>
     *
     * @return The HttpResponse object containing status code, headers, and response body, or {@code null} when one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalStateException if query parameters were configured for this body-based request
     * @throws IllegalArgumentException if a {@code Content-Encoding} configured for this request conflicts with the compression the active
     *         content format applies to the body
     * @throws UnsupportedOperationException if a request body is configured with Brotli compression, or a character-encoded request body is
     *         configured with a decode-only charset
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if opening the connection, transmitting the HTTP request or reading its response fails
     */
    public HttpResponse put() throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException {
        return put(HttpResponse.class);
    }

    /**
     * Executes a PUT request and deserializes the response to the specified type.
     * PUT requests typically replace an entire resource on the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User updatedUser = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(user)
     *     .put(User.class);
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @return The deserialized response object, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class},
     *         or if one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalStateException if query parameters were configured for this body-based request
     * @throws IllegalArgumentException if a {@code Content-Encoding} configured for this request conflicts with the compression the active
     *         content format applies to the body
     * @throws UnsupportedOperationException if a request body is configured with Brotli compression, or a character-encoded request body is
     *         configured with a decode-only charset
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if opening the connection, transmitting the HTTP request or reading its response fails
     * @throws HttpResponseException if the response status code is not 2xx and {@code resultClass} is not {@link HttpResponse}
     */
    public <T> T put(final Class<T> resultClass)
            throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException, HttpResponseException {
        return execute(HttpMethod.PUT, resultClass);
    }

    /**
     * Executes a DELETE request and returns the response as an HttpResponse.
     * DELETE requests remove a specified resource from the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = HttpRequest.url("http://localhost:18080/users/123")
     *     .delete();
     * }</pre>
     *
     * @return The HttpResponse object containing status code, headers, and response body, or {@code null} when one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalArgumentException if the configured query cannot be encoded into the URL (a pre-encoded {@code String} that is not valid
     *         URI syntax, or a {@code Map} with a {@code null} key), or a {@code Content-Encoding} configured for this request conflicts with the
     *         compression the active content format applies to the body
     * @throws UnsupportedOperationException if a request body is configured with Brotli compression, or a character-encoded request body is
     *         configured with a decode-only charset
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if opening the connection, transmitting the HTTP request or reading its response fails
     */
    public HttpResponse delete() throws IllegalArgumentException, RejectedExecutionException, UncheckedIOException {
        return delete(HttpResponse.class);
    }

    /**
     * Executes a DELETE request and deserializes the response to the specified type.
     * DELETE requests remove a specified resource from the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DeleteResponse response = HttpRequest.url("http://localhost:18080/users/123")
     *     .delete(DeleteResponse.class);
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @return The deserialized response object, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class},
     *         or if one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalArgumentException if the configured query cannot be encoded into the URL (a pre-encoded {@code String} that is not valid
     *         URI syntax, or a {@code Map} with a {@code null} key), or a {@code Content-Encoding} configured for this request conflicts with the
     *         compression the active content format applies to the body
     * @throws UnsupportedOperationException if a request body is configured with Brotli compression, or a character-encoded request body is
     *         configured with a decode-only charset
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if opening the connection, transmitting the HTTP request or reading its response fails
     * @throws HttpResponseException if the response status code is not 2xx and {@code resultClass} is not {@link HttpResponse}
     */
    public <T> T delete(final Class<T> resultClass) throws IllegalArgumentException, RejectedExecutionException, UncheckedIOException, HttpResponseException {
        return execute(HttpMethod.DELETE, resultClass);
    }

    /**
     * Executes a HEAD request and returns the response as an HttpResponse.
     * HEAD requests retrieve only the headers (metadata) without the response body,
     * useful for checking resource existence or getting metadata without downloading the full content.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = HttpRequest.url("http://localhost:18080/users/123")
     *     .head();
     * System.out.println("Exists: " + (response.statusCode() == 200));
     * }</pre>
     *
     * @return The HttpResponse object containing status code and headers (body will be empty), or {@code null} when one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalStateException if a request body was configured for a method that does not permit one
     * @throws IllegalArgumentException if the configured query cannot be encoded into the URL (a pre-encoded {@code String} that is not valid
     *         URI syntax, or a {@code Map} with a {@code null} key)
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if opening the connection, transmitting the HTTP request or reading its response fails
     */
    public HttpResponse head() throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException {
        return head(HttpResponse.class);
    }

    /**
     * Executes a HEAD request with the specified result class.
     * HEAD responses carry no body, so with any {@code resultClass} other than {@link HttpResponse} this
     * deserializes an empty body (for example, an empty string for {@code String.class}); {@link HttpResponse}
     * is the meaningful result type for HEAD.
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object
     * @return The response object — {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or
     *         {@code void.class}, or if the effective settings mark the request as one-way
     *         ({@link HttpSettings#setOneWayRequest(boolean)}); a populated {@link HttpResponse} when {@code resultClass}
     *         is {@link HttpResponse}; otherwise the result of deserializing the empty body (e.g. an empty string for
     *         {@code String.class})
     * @throws IllegalStateException if a request body was configured for a method that does not permit one
     * @throws IllegalArgumentException if the configured query cannot be encoded into the URL (a pre-encoded {@code String} that is not valid
     *         URI syntax, or a {@code Map} with a {@code null} key)
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the request or reading the response fails with an I/O exception
     * @throws HttpResponseException if the response status code is not 2xx and {@code resultClass} is not {@link HttpResponse}
     */
    public <T> T head(final Class<T> resultClass)
            throws IllegalStateException, IllegalArgumentException, RejectedExecutionException, UncheckedIOException, HttpResponseException {
        return execute(HttpMethod.HEAD, resultClass);
    }

    /**
     * Executes an HTTP request with the specified method and returns the response as an HttpResponse.
     * This is a generic method that allows executing any HTTP method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse response = HttpRequest.url("http://localhost:18080/data")
     *     .execute(HttpMethod.GET);
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @return The HttpResponse object containing status code, headers, and response body, or {@code null} when one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, the configured query cannot be encoded into the URL (a
     *         pre-encoded {@code String} that is not valid URI syntax, or a {@code Map} with a {@code null} key), or a {@code Content-Encoding}
     *         configured for this request conflicts with the compression the active content format applies to the body
     * @throws UnsupportedOperationException if {@code httpMethod} is {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, a request body is
     *         configured with Brotli compression, or a character-encoded request body is configured with a decode-only charset
     * @throws IllegalStateException if the configured query or body is incompatible with {@code httpMethod}; see {@link #execute(HttpMethod, Class)}
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if opening the connection, transmitting the HTTP request or reading its response fails
     */
    @Beta
    public HttpResponse execute(final HttpMethod httpMethod)
            throws IllegalArgumentException, UnsupportedOperationException, IllegalStateException, RejectedExecutionException, UncheckedIOException {
        return execute(httpMethod, HttpResponse.class);
    }

    /**
     * Executes an HTTP request with the specified method and deserializes the response to the specified type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Account account = HttpRequest.url("http://localhost:18080/account/123")
     *         .execute(HttpMethod.GET, Account.class);
     * // returns the response body deserialized into an Account (when executed against a live server)
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param httpMethod The HTTP method to use
     * @param resultClass The class of the expected response object
     * @return The deserialized response object, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class},
     *         or if one-way request mode is enabled in the effective {@link HttpSettings}
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, the configured query cannot be encoded into the URL (a
     *         pre-encoded {@code String} that is not valid URI syntax, or a {@code Map} with a {@code null} key), or a {@code Content-Encoding}
     *         configured for this request conflicts with the compression the active content format applies to the body
     * @throws UnsupportedOperationException if {@code httpMethod} is {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, a request body is
     *         configured with Brotli compression, or a character-encoded request body is configured with a decode-only charset
     * @throws IllegalStateException if {@link #query(String)}/{@link #query(Map)} was set but the method is {@code POST}/{@code PUT}/{@code OPTIONS}
     *         (a body method), or {@link #body(Object)}/{@code jsonBody}/{@code xmlBody}/{@code formBody} was set but the method is not {@code POST}/{@code PUT}/{@code DELETE}/{@code OPTIONS}
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the request or reading the response fails with an I/O exception
     * @throws HttpResponseException if the response status code is not 2xx and {@code resultClass} is not {@link HttpResponse}
     */
    @Beta
    public <T> T execute(final HttpMethod httpMethod, final Class<T> resultClass) throws IllegalArgumentException, UnsupportedOperationException,
            IllegalStateException, RejectedExecutionException, UncheckedIOException, HttpResponseException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        checkSupportedMethod(httpMethod);

        final Object requestData = requestFor(httpMethod);

        return requestTarget == RequestTarget.BODY ? httpClient.executeRequestBody(httpMethod, requestData, settings, resultClass)
                : httpClient.execute(httpMethod, requestData, settings, resultClass);
    }

    /**
     * Executes an HTTP request with the specified method and writes the response body to a file.
     * This is useful for downloading files or saving large responses directly to disk.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("response.json");
     * HttpRequest.url("http://localhost:18080/large-data")
     *     .execute(HttpMethod.GET, file);
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The file to write the response body to. Must not be {@code null}.
     * @throws IllegalArgumentException if {@code httpMethod} or {@code output} is {@code null}, the configured query cannot be encoded into
     *         the URL (a pre-encoded {@code String} that is not valid URI syntax, or a {@code Map} with a {@code null} key), or a
     *         {@code Content-Encoding} configured for this request conflicts with the compression the active content format applies to the body
     * @throws UnsupportedOperationException if {@code httpMethod} is {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, a request body is
     *         configured with Brotli compression, or a character-encoded request body is configured with a decode-only charset
     * @throws IllegalStateException if {@link #query(String)}/{@link #query(Map)} was set but the method is {@code POST}/{@code PUT}/{@code OPTIONS}
     *         (a body method), or {@link #body(Object)}/{@code jsonBody}/{@code xmlBody}/{@code formBody} was set but the method is not {@code POST}/{@code PUT}/{@code DELETE}/{@code OPTIONS}
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the HTTP request, reading its response, or opening, writing or closing {@code output}
     *         fails
     * @throws HttpResponseException if the response status code is not 2xx
     */
    @Beta
    public void execute(final HttpMethod httpMethod, final File output) throws IllegalArgumentException, UnsupportedOperationException, IllegalStateException,
            RejectedExecutionException, UncheckedIOException, HttpResponseException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(output, cs.output);
        checkSupportedMethod(httpMethod);

        final Object requestData = requestFor(httpMethod);

        if (requestTarget == RequestTarget.BODY) {
            httpClient.executeRequestBody(httpMethod, requestData, settings, output);
        } else {
            httpClient.execute(httpMethod, requestData, settings, output);
        }
    }

    /**
     * Executes an HTTP request with the specified method and writes the response body to an output stream.
     * The output stream is not closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * HttpRequest.url("http://localhost:18080/data")
     *     .execute(HttpMethod.GET, baos);
     * byte[] data = baos.toByteArray();
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The output stream to write the response body to. Must not be {@code null}.
     * @throws IllegalArgumentException if {@code httpMethod} or {@code output} is {@code null}, the configured query cannot be encoded into
     *         the URL (a pre-encoded {@code String} that is not valid URI syntax, or a {@code Map} with a {@code null} key), or a
     *         {@code Content-Encoding} configured for this request conflicts with the compression the active content format applies to the body
     * @throws UnsupportedOperationException if {@code httpMethod} is {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, a request body is
     *         configured with Brotli compression, or a character-encoded request body is configured with a decode-only charset
     * @throws IllegalStateException if {@link #query(String)}/{@link #query(Map)} was set but the method is
     *         {@code POST}/{@code PUT}/{@code OPTIONS} (a body method), or
     *         {@link #body(Object)}/{@code jsonBody}/{@code xmlBody}/{@code formBody} was set but the method is not
     *         {@code POST}/{@code PUT}/{@code DELETE}/{@code OPTIONS}
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the HTTP request, reading its response or writing the response to {@code output} fails
     * @throws HttpResponseException if the response status code is not 2xx
     */
    @Beta
    public void execute(final HttpMethod httpMethod, final OutputStream output) throws IllegalArgumentException, UnsupportedOperationException,
            IllegalStateException, RejectedExecutionException, UncheckedIOException, HttpResponseException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(output, cs.output);
        checkSupportedMethod(httpMethod);

        final Object requestData = requestFor(httpMethod);

        if (requestTarget == RequestTarget.BODY) {
            httpClient.executeRequestBody(httpMethod, requestData, settings, output);
        } else {
            httpClient.execute(httpMethod, requestData, settings, output);
        }
    }

    /**
     * Executes an HTTP request with the specified method and writes the response body to a writer.
     * The writer is not closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringWriter writer = new StringWriter();
     * HttpRequest.url("http://localhost:18080/text")
     *     .execute(HttpMethod.GET, writer);
     * String text = writer.toString();
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The writer to write the response body to. Must not be {@code null}.
     * @throws IllegalArgumentException if {@code httpMethod} or {@code output} is {@code null}, the configured query cannot be encoded into
     *         the URL (a pre-encoded {@code String} that is not valid URI syntax, or a {@code Map} with a {@code null} key), or a
     *         {@code Content-Encoding} configured for this request conflicts with the compression the active content format applies to the body
     * @throws UnsupportedOperationException if {@code httpMethod} is {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, a request body is
     *         configured with Brotli compression, or a character-encoded request body is configured with a decode-only charset
     * @throws IllegalStateException if {@link #query(String)}/{@link #query(Map)} was set but the method is
     *         {@code POST}/{@code PUT}/{@code OPTIONS} (a body method), or
     *         {@link #body(Object)}/{@code jsonBody}/{@code xmlBody}/{@code formBody} was set but the method is not
     *         {@code POST}/{@code PUT}/{@code DELETE}/{@code OPTIONS}
     * @throws RejectedExecutionException if the underlying {@link HttpClient} already has its {@code maxConnection} requests in flight
     * @throws UncheckedIOException if sending the HTTP request, reading its response or writing the response to {@code output} fails
     * @throws HttpResponseException if the response status code is not 2xx
     */
    @Beta
    public void execute(final HttpMethod httpMethod, final Writer output) throws IllegalArgumentException, UnsupportedOperationException, IllegalStateException,
            RejectedExecutionException, UncheckedIOException, HttpResponseException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(output, cs.output);
        checkSupportedMethod(httpMethod);

        final Object requestData = requestFor(httpMethod);

        if (requestTarget == RequestTarget.BODY) {
            httpClient.executeRequestBody(httpMethod, requestData, settings, output);
        } else {
            httpClient.execute(httpMethod, requestData, settings, output);
        }
    }

    /**
     * @throws UnsupportedOperationException if the requested method is PATCH or CONNECT, which HttpURLConnection does not support
     */
    static void checkSupportedMethod(final HttpMethod httpMethod) throws UnsupportedOperationException {
        if (httpMethod == HttpMethod.PATCH || httpMethod == HttpMethod.CONNECT) {
            throw new UnsupportedOperationException(
                    "HttpMethod." + httpMethod.name() + " is not supported by the underlying java.net.HttpURLConnection; see HttpMethod#PATCH for workarounds");
        }
    }

    /**
     * @throws IllegalStateException if query parameters are configured for a body-only request or a body is configured for a method that does not support it
     */
    private Object requestFor(final HttpMethod httpMethod) throws IllegalStateException {
        if (request == null || requestTarget == RequestTarget.NONE) {
            return null;
        }

        if (requestTarget == RequestTarget.QUERY) {
            // Query parameters are a URL feature, so they are valid for every method that does not
            // carry a request body; only a body method would have to choose between the two. The
            // excluded set mirrors HttpClient's routing table, PATCH included, even though
            // checkSupportedMethod(..) rejects PATCH before this point.
            if (httpMethod != HttpMethod.POST && httpMethod != HttpMethod.PUT && httpMethod != HttpMethod.PATCH && httpMethod != HttpMethod.OPTIONS) {
                return request;
            }

            throw new IllegalStateException("query(...) is not supported for " + httpMethod + " requests; use body(...) instead");
        }

        if (httpMethod == HttpMethod.POST || httpMethod == HttpMethod.PUT || httpMethod == HttpMethod.DELETE || httpMethod == HttpMethod.OPTIONS) {
            return request;
        }

        // PATCH is deliberately absent: checkSupportedMethod(..) has already rejected it.
        throw new IllegalStateException("body(...) is only supported for POST, PUT, DELETE, and OPTIONS requests, but was: " + httpMethod);
    }

    /**
     * Executes an asynchronous GET request and returns a ContinuableFuture with the HttpResponse.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/data")
     *     .asyncGet()
     *     .getThenAccept(response -> System.out.println("Status: " + response.statusCode()));
     * }</pre>
     *
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncGet() throws RejectedExecutionException {
        return asyncGet(HttpResponse.class);
    }

    /**
     * Executes an asynchronous GET request with a custom executor and returns a ContinuableFuture with the HttpResponse.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/data")
     *     .asyncGet(executor)
     *     .getThenAccept(response -> System.out.println("Got: " + response.statusCode()));
     * }</pre>
     *
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncGet(final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncGet(HttpResponse.class, executor);
    }

    /**
     * Executes an asynchronous GET request and deserializes the response to the specified type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncGet(User.class)
     *     .getThenAccept(user -> System.out.println("User: " + user.getName()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncGet(final Class<T> resultClass) throws RejectedExecutionException {
        return asyncExecute(HttpMethod.GET, resultClass);
    }

    /**
     * Executes an asynchronous GET request with a custom executor and deserializes the response to the specified type.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncGet(User.class, executor)
     *     .getThenAccept(user -> System.out.println("User: " + user.getName()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncGet(final Class<T> resultClass, final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncExecute(HttpMethod.GET, resultClass, executor);
    }

    /**
     * Executes an asynchronous POST request and returns a ContinuableFuture with the HttpResponse.
     * POST requests typically send data to the server to create or update a resource.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(new User("John", "Doe"))
     *     .asyncPost()
     *     .getThenAccept(response -> System.out.println("Created: " + response.statusCode()));
     * }</pre>
     *
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncPost() throws RejectedExecutionException {
        return asyncPost(HttpResponse.class);
    }

    /**
     * Executes an asynchronous POST request with a custom executor and returns a ContinuableFuture with the HttpResponse.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(newUser)
     *     .asyncPost(executor)
     *     .getThenAccept(response -> System.out.println("Status: " + response.statusCode()));
     * }</pre>
     *
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncPost(final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncPost(HttpResponse.class, executor);
    }

    /**
     * Executes an asynchronous POST request and deserializes the response to the specified type.
     * POST requests typically send data to the server to create or update a resource.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(new User("John", "Doe"))
     *     .asyncPost(User.class)
     *     .getThenAccept(user -> System.out.println("Created user: " + user.getId()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncPost(final Class<T> resultClass) throws RejectedExecutionException {
        return asyncExecute(HttpMethod.POST, resultClass);
    }

    /**
     * Executes an asynchronous POST request with a custom executor and deserializes the response to the specified type.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(newUser)
     *     .asyncPost(User.class, executor)
     *     .getThenAccept(user -> System.out.println("Created: " + user.getId()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncPost(final Class<T> resultClass, final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncExecute(HttpMethod.POST, resultClass, executor);
    }

    /**
     * Executes an asynchronous PUT request and returns a ContinuableFuture with the HttpResponse.
     * PUT requests typically replace an entire resource on the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .asyncPut()
     *     .getThenAccept(response -> System.out.println("Updated: " + response.statusCode()));
     * }</pre>
     *
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncPut() throws RejectedExecutionException {
        return asyncPut(HttpResponse.class);
    }

    /**
     * Executes an asynchronous PUT request with a custom executor and returns a ContinuableFuture with the HttpResponse.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .asyncPut(executor)
     *     .getThenAccept(response -> System.out.println("Status: " + response.statusCode()));
     * }</pre>
     *
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncPut(final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncPut(HttpResponse.class, executor);
    }

    /**
     * Executes an asynchronous PUT request and deserializes the response to the specified type.
     * PUT requests typically replace an entire resource on the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .asyncPut(User.class)
     *     .getThenAccept(user -> System.out.println("Updated user: " + user.getId()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncPut(final Class<T> resultClass) throws RejectedExecutionException {
        return asyncExecute(HttpMethod.PUT, resultClass);
    }

    /**
     * Executes an asynchronous PUT request with a custom executor and deserializes the response to the specified type.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .asyncPut(User.class, executor)
     *     .getThenAccept(user -> System.out.println("Updated: " + user.getId()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncPut(final Class<T> resultClass, final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncExecute(HttpMethod.PUT, resultClass, executor);
    }

    /**
     * Executes an asynchronous DELETE request and returns a ContinuableFuture with the HttpResponse.
     * DELETE requests remove a specified resource from the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncDelete()
     *     .getThenAccept(response -> System.out.println("Deleted: " + response.statusCode()));
     * }</pre>
     *
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncDelete() throws RejectedExecutionException {
        return asyncDelete(HttpResponse.class);
    }

    /**
     * Executes an asynchronous DELETE request with a custom executor and returns a ContinuableFuture with the HttpResponse.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncDelete(executor)
     *     .getThenAccept(response -> System.out.println("Status: " + response.statusCode()));
     * }</pre>
     *
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncDelete(final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncDelete(HttpResponse.class, executor);
    }

    /**
     * Executes an asynchronous DELETE request and deserializes the response to the specified type.
     * DELETE requests remove a specified resource from the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncDelete(DeleteResponse.class)
     *     .getThenAccept(response -> System.out.println("Deleted: " + response.isSuccess()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncDelete(final Class<T> resultClass) throws RejectedExecutionException {
        return asyncExecute(HttpMethod.DELETE, resultClass);
    }

    /**
     * Executes an asynchronous DELETE request with a custom executor and deserializes the response to the specified type.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncDelete(DeleteResponse.class, executor)
     *     .getThenAccept(response -> System.out.println("Deleted: " + response.isSuccess()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncDelete(final Class<T> resultClass, final Executor executor)
            throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncExecute(HttpMethod.DELETE, resultClass, executor);
    }

    /**
     * Executes an asynchronous HEAD request and returns a ContinuableFuture with the HttpResponse.
     * HEAD requests retrieve only the headers (metadata) without the response body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncHead()
     *     .getThenAccept(response -> System.out.println("Exists: " + (response.statusCode() == 200)));
     * }</pre>
     *
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncHead() throws RejectedExecutionException {
        return asyncHead(HttpResponse.class);
    }

    /**
     * Executes an asynchronous HEAD request with a custom executor and returns a ContinuableFuture with the HttpResponse.
     * The provided executor controls the execution thread; a direct executor runs the request inline. HEAD requests retrieve only headers without the body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/file")
     *     .asyncHead(executor)
     *     .getThenAccept(response -> System.out.println("Content-Length: " + response.headers().get("Content-Length")));
     * }</pre>
     *
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public ContinuableFuture<HttpResponse> asyncHead(final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncHead(HttpResponse.class, executor);
    }

    /**
     * Executes an asynchronous HEAD request with the specified result class.
     * HEAD responses carry no body, so with any {@code resultClass} other than {@link HttpResponse} the
     * returned future completes with the result of deserializing an empty body (for example, an empty
     * string for {@code String.class}); {@link HttpResponse} is the meaningful result type for HEAD.
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object
     * @return A ContinuableFuture that will complete with the response
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncHead(final Class<T> resultClass) throws RejectedExecutionException {
        return asyncExecute(HttpMethod.HEAD, resultClass);
    }

    /**
     * Executes an asynchronous HEAD request with a custom executor and the specified result class.
     * HEAD responses carry no body, so with any {@code resultClass} other than {@link HttpResponse} the
     * returned future completes with the result of deserializing an empty body (for example, an empty
     * string for {@code String.class}); {@link HttpResponse} is the meaningful result type for HEAD.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Executor executor = Executors.newSingleThreadExecutor();
     * ContinuableFuture<HttpResponse> future = HttpRequest.url("http://localhost:18080/data")
     *         .asyncHead(HttpResponse.class, executor);
     * HttpResponse response = future.get();  // the HEAD response (when executed against a live server)
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the response
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    public <T> ContinuableFuture<T> asyncHead(final Class<T> resultClass, final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return asyncExecute(HttpMethod.HEAD, resultClass, executor);
    }

    /**
     * Executes an asynchronous HTTP request with the specified method and returns a ContinuableFuture with the HttpResponse.
     * This is a generic method that allows executing any HTTP method asynchronously.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/data")
     *     .asyncExecute(HttpMethod.GET)
     *     .getThenAccept(response -> System.out.println("Status: " + response.statusCode()));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the HttpResponse; an unsupported
     *         {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT} ({@link UnsupportedOperationException}) or a payload/method
     *         mismatch ({@link IllegalStateException}) fails the future instead of throwing here
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}.
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<HttpResponse> asyncExecute(final HttpMethod httpMethod) throws IllegalArgumentException, RejectedExecutionException {
        return asyncExecute(httpMethod, HttpResponse.class);
    }

    /**
     * Executes an asynchronous HTTP request with the specified method and a custom executor.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/data")
     *     .asyncExecute(HttpMethod.GET, executor)
     *     .getThenAccept(response -> System.out.println("Status: " + response.statusCode()));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the HttpResponse
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, or {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<HttpResponse> asyncExecute(final HttpMethod httpMethod, final Executor executor)
            throws IllegalArgumentException, RejectedExecutionException {
        return asyncExecute(httpMethod, HttpResponse.class, executor);
    }

    /**
     * Executes an asynchronous HTTP request with the specified method and deserializes the response to the specified type.
     * This is a generic method that allows executing any HTTP method asynchronously with automatic deserialization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncExecute(HttpMethod.GET, User.class)
     *     .getThenAccept(user -> System.out.println("User: " + user.getName()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @return A ContinuableFuture that will complete with the deserialized response; an unsupported
     *         {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT} ({@link UnsupportedOperationException}) or a payload/method
     *         mismatch ({@link IllegalStateException}) fails the future instead of throwing here
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}.
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public <T> ContinuableFuture<T> asyncExecute(final HttpMethod httpMethod, final Class<T> resultClass)
            throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);

        final Callable<T> cmd = () -> execute(httpMethod, resultClass);
        return httpClient._asyncExecutor.execute(cmd);

    }

    /**
     * Executes an asynchronous HTTP request with the specified method, custom executor, and deserializes the response to the specified type.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncExecute(HttpMethod.GET, User.class, executor)
     *     .getThenAccept(user -> System.out.println("User: " + user.getName()));
     * }</pre>
     *
     * @param <T> The type of the response object
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param resultClass The class of the expected response object (may be {@code null} or {@code Void.class} to discard the response body).
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return A ContinuableFuture that will complete with the deserialized response
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, or {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public <T> ContinuableFuture<T> asyncExecute(final HttpMethod httpMethod, final Class<T> resultClass, final Executor executor)
            throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(executor, cs.executor);

        final Callable<T> cmd = () -> execute(httpMethod, resultClass);
        return execute(cmd, executor);
    }

    /**
     * Executes an asynchronous HTTP request and writes the response body to a file.
     * This is useful for downloading files asynchronously without blocking.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * File file = new File("data.json");
     * HttpRequest.url("http://localhost:18080/large-data")
     *     .asyncExecute(HttpMethod.GET, file)
     *     .thenRunAsync(() -> System.out.println("Download complete"));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The file to write the response body to. Must not be {@code null}.
     * @return a ContinuableFuture that completes after the response has been written to the file;
     *         a {@code null} output, an unsupported {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, or a payload/method
     *         mismatch fails the future instead of throwing here
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}.
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<Void> asyncExecute(final HttpMethod httpMethod, final File output) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);

        final Callable<Void> cmd = () -> {
            execute(httpMethod, output);

            return null;
        };

        return httpClient._asyncExecutor.execute(cmd);
    }

    /**
     * Executes an asynchronous HTTP request with a custom executor and writes the response body to a file.
     * The provided executor controls the execution thread; a direct executor runs the request inline.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * File file = new File("data.json");
     * HttpRequest.url("http://localhost:18080/large-data")
     *     .asyncExecute(HttpMethod.GET, file, executor)
     *     .thenRunAsync(() -> System.out.println("Download complete"));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The file to write the response body to. Must not be {@code null}.
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return a ContinuableFuture that completes after the response has been written to the file
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, or {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<Void> asyncExecute(final HttpMethod httpMethod, final File output, final Executor executor)
            throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(executor, cs.executor);

        final Callable<Void> cmd = () -> {
            execute(httpMethod, output);

            return null;
        };

        return execute(cmd, executor);
    }

    /**
     * Executes an asynchronous HTTP request and writes the response body to an output stream.
     * The output stream is not closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * HttpRequest.url("http://localhost:18080/data")
     *     .asyncExecute(HttpMethod.GET, baos)
     *     .thenRunAsync(() -> System.out.println("Downloaded " + baos.size() + " bytes"));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The output stream to write the response body to. Must not be {@code null}.
     * @return a ContinuableFuture that completes after the response has been written to the stream;
     *         a {@code null} output, an unsupported {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, or a payload/method
     *         mismatch fails the future instead of throwing here
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}.
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<Void> asyncExecute(final HttpMethod httpMethod, final OutputStream output)
            throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);

        final Callable<Void> cmd = () -> {
            execute(httpMethod, output);

            return null;
        };

        return httpClient._asyncExecutor.execute(cmd);
    }

    /**
     * Executes an asynchronous HTTP request with a custom executor and writes the response body to an output stream.
     * The provided executor controls the execution thread; a direct executor runs the request inline. The output stream is not closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * ByteArrayOutputStream baos = new ByteArrayOutputStream();
     * HttpRequest.url("http://localhost:18080/data")
     *     .asyncExecute(HttpMethod.GET, baos, executor)
     *     .thenRunAsync(() -> System.out.println("Downloaded " + baos.size() + " bytes"));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The output stream to write the response body to. Must not be {@code null}.
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return a ContinuableFuture that completes after the response has been written to the stream
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, or {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<Void> asyncExecute(final HttpMethod httpMethod, final OutputStream output, final Executor executor)
            throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(executor, cs.executor);

        final Callable<Void> cmd = () -> {
            execute(httpMethod, output);

            return null;
        };

        return execute(cmd, executor);
    }

    /**
     * Executes an asynchronous HTTP request and writes the response body to a writer.
     * The writer is not closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringWriter writer = new StringWriter();
     * HttpRequest.url("http://localhost:18080/text")
     *     .asyncExecute(HttpMethod.GET, writer)
     *     .thenRunAsync(() -> System.out.println("Content: " + writer.toString()));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The writer to write the response body to. Must not be {@code null}.
     * @return a ContinuableFuture that completes after the response has been written to the writer;
     *         a {@code null} output, an unsupported {@link HttpMethod#PATCH} or {@link HttpMethod#CONNECT}, or a payload/method
     *         mismatch fails the future instead of throwing here
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}.
     * @throws RejectedExecutionException if the executor of the underlying {@link HttpClient} refuses the task, for example a bounded executor whose
     *         queue is full; exceeding the client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<Void> asyncExecute(final HttpMethod httpMethod, final Writer output) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);

        final Callable<Void> cmd = () -> {
            execute(httpMethod, output);

            return null;
        };

        return httpClient._asyncExecutor.execute(cmd);
    }

    /**
     * Executes an asynchronous HTTP request with a custom executor and writes the response body to a writer.
     * The provided executor controls the execution thread; a direct executor runs the request inline. The writer is not closed by this method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService executor = Executors.newFixedThreadPool(4);
     * StringWriter writer = new StringWriter();
     * HttpRequest.url("http://localhost:18080/text")
     *     .asyncExecute(HttpMethod.GET, writer, executor)
     *     .thenRunAsync(() -> System.out.println("Content: " + writer.toString()));
     * }</pre>
     *
     * @param httpMethod The HTTP method to use (GET, POST, PUT, DELETE, HEAD, etc.). Must not be {@code null}.
     * @param output The writer to write the response body to. Must not be {@code null}.
     * @param executor The executor to use for the asynchronous operation. Must not be {@code null}.
     * @return a ContinuableFuture that completes after the response has been written to the writer
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, or {@code executor} is {@code null}.
     * @throws RejectedExecutionException if {@code executor} refuses the task, for example a bounded executor whose queue is full; exceeding the
     *         client's in-flight limit is instead reported through the returned future
     */
    @Beta
    public ContinuableFuture<Void> asyncExecute(final HttpMethod httpMethod, final Writer output, final Executor executor)
            throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(executor, cs.executor);

        final Callable<Void> cmd = () -> {
            execute(httpMethod, output);

            return null;
        };

        return execute(cmd, executor);
    }

    /**
     * Executes a callable command using the specified executor.
     *
     * @param <R> The result type of the callable
     * @param command The callable command to execute
     * @param executor The executor to use
     * @return A ContinuableFuture that will complete with the result of the callable
     * @throws IllegalArgumentException if {@code command} or {@code executor} is {@code null}
     * @throws RejectedExecutionException if the executor refuses to accept the task
     */
    <R> ContinuableFuture<R> execute(final Callable<? extends R> command, final Executor executor) throws IllegalArgumentException, RejectedExecutionException {
        N.checkArgNotNull(executor, cs.executor);

        return N.asyncExecute(command, executor);
    }

    HttpSettings checkSettings() {
        if (settings == null) {
            settings = new HttpSettings();
        }

        return settings;
    }
}
