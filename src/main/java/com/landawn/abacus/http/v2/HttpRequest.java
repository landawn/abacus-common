/*
 * Copyright (C) 2023 HaiYang Li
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

package com.landawn.abacus.http.v2;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.net.Authenticator;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpResponse.PushPromiseHandler;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.BaseStream;

import javax.net.ssl.SSLSession;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.exception.HttpResponseException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.http.ContentFormat;
import com.landawn.abacus.http.HttpHeaders;
import com.landawn.abacus.http.HttpMethod;
import com.landawn.abacus.http.HttpUtil;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.URLEncodedUtil;
import com.landawn.abacus.util.cs;

/**
 * A fluent HTTP request builder and executor based on Java 11+ HttpClient.
 * This class provides a convenient API for building and executing HTTP requests with various features
 * such as headers, query parameters, request bodies, authentication, and timeouts.
 *
 * <p>This implementation uses the modern Java {@link java.net.http.HttpClient} introduced in Java 11,
 * providing support for HTTP/2.</p>
 *
 * <p><b>Thread-safety:</b> Instances of this class are mutable builders and are not thread-safe.
 * Each request should be configured and executed from a single thread; the underlying
 * {@code java.net.http.HttpClient} is itself thread-safe and is reused across calls when possible.</p>
 *
 * <p><b>HTTP errors:</b> overloads accepting a result {@code Class} throw {@link HttpResponseException}
 * for non-2xx responses, including when the result class is {@code null} or {@code Void.class}.
 * The exception retains the status, headers, response URI and at most
 * {@link HttpUtil#MAX_ERROR_BODY_SIZE} decoded body bytes. The reason phrase is {@code null},
 * because the JDK response API does not expose one. Missing or unreadable error bodies produce
 * an empty captured body; a multibyte character split at the byte limit is replaced when decoded.
 * The built-in String response overloads throw HttpResponseException if an error body cannot be decoded,
 * retaining its raw byte prefix and decoding failure through {@link HttpResponseException#rawResponseBody()}
 * and {@link HttpResponseException#responseBodyDecodingFailure()}. Custom body handlers retain their own behavior.</p>
 *
 * <p><b>Streaming responses:</b> close returned InputStream bodies to release their request-owned clients.
 * For Java stream, Flow.Publisher, and HTTP/2 push-promise bodies (including {@code BodyHandlers.ofLines()},
 * {@code BodyHandlers.ofPublisher()}, and {@code PushPromiseHandler}), an owned client begins orderly, nonblocking shutdown before
 * delivery. Consume or close streams, publishers, and accepted push promises (or cancel their subscriptions/futures)
 * to allow an owned client to terminate. Arbitrary custom containers of streaming resources retain their handler's
 * cleanup responsibilities. Caller-owned clients are left open. An {@code InputStream} obtained through a
 * result {@code Class} ({@code get(InputStream.class)}, {@code asyncGet(InputStream.class)}, or a supertype
 * such as {@code Object.class}) is delivered <i>decoded</i>: a {@code Content-Encoding} the library
 * understands (gzip, br, snappy, lz4) is removed lazily on the first read or positive skip, so a corrupt encoding surfaces
 * from that operation rather than from the call that returned the stream. Before decoding starts, {@code available()}
 * returns zero; zero-length reads and nonpositive skips do not initialize the decoder. Such streams must still be closed.</p>
 *
 * <p><b>Client reuse:</b> {@code url(..)} requests share one default client. Requests with a connect
 * timeout (the timeout-taking {@code url(..)} factories, or {@link #connectTimeout(Duration)} with no other
 * client-level setting) share one client per distinct timeout, for up to 16
 * timeouts. Shared clients are never closed, so their connections are reused across requests. Other
 * client-level configuration, such as {@link #authenticator(Authenticator)}, builds a client that belongs
 * to the request and is closed after execution.</p>
 *
 * <p><b>Redirects:</b> the shared default client and every client this class creates itself (the
 * timeout-taking {@code url(..)} factories and fluent client-level configuration such as
 * {@link #connectTimeout(Duration)}) follow redirects with {@link HttpClient.Redirect#NORMAL}, like the
 * {@code com.landawn.abacus.http.HttpRequest} and {@code OkHttpRequest} builders. A caller-supplied client
 * ({@code create(.., HttpClient)}) keeps its own policy, including when fluent configuration copies it into
 * a replacement client; the JDK default for such a client is {@link HttpClient.Redirect#NEVER}, in which case
 * the overloads accepting a result {@code Class} throw {@link HttpResponseException} for a 3xx response.</p>
 *
 * <p><b>Asynchronous cancellation:</b> cancelling a future returned by an {@code async*} method does not
 * abort the in-flight exchange. The request runs to completion, after which its body and any owned client
 * are released; the cancelled future simply never observes the result.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Simple GET request
 * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/users")
 *     .header("Accept", "application/json")
 *     .get();
 *
 * // POST request with JSON body
 * User user = new User("John", "Doe");
 * User createdUser = HttpRequest.url("http://localhost:18080/users")
 *     .jsonBody(user)
 *     .post(User.class);
 *
 * // Asynchronous request
 * CompletableFuture<String> future = HttpRequest.url("http://localhost:18080/data")
 *     .asyncGet(String.class);
 * }</pre>
 *
 * @see URLEncodedUtil
 * @see HttpHeaders
 * @see HttpMethod
 */
public final class HttpRequest {

    private static final HttpClient DEFAULT_HTTP_CLIENT = newClientBuilder().build();

    /**
     * The most connect timeouts {@link #TIMEOUT_CLIENTS} holds a shared client for. Once it is full, a request
     * with any other connect timeout builds its own client and closes it after execution.
     */
    static final int MAX_TIMEOUT_CLIENTS = 16;

    /**
     * Shared clients that differ from {@link #DEFAULT_HTTP_CLIENT} only in their connect timeout, keyed by that
     * timeout. Like the default client they are never closed, so their connection pools (keep-alive connections,
     * no repeated TCP/TLS handshakes) serve every request that uses the same timeout. Entries are never evicted:
     * a pending request may already hold the client, so an evicted client could not be closed, and an unclosed
     * one keeps its selector thread until it is garbage collected.
     */
    private static final Map<Duration, HttpClient> TIMEOUT_CLIENTS = new ConcurrentHashMap<>();

    private final String url;
    private final URI uri;
    private HttpClient httpClient;
    private final java.net.http.HttpRequest.Builder requestBuilder;

    private Object query;

    private HttpClient.Builder clientBuilder;
    private BodyPublisher bodyPublisher;
    private String requestContentType;

    private boolean requireNewClient = false;

    private boolean closeHttpClientAfterExecution = false;

    /**
     * Creates a request with the supplied target, client configuration and request builder.
     *
     * @param url the URL text; may be null or empty when {@code uri} is supplied
     * @param uri the target URI; may be null when {@code url} is nonempty
     * @param httpClient the HTTP client, or null to select a default or newly built client
     * @param clientBuilder the optional builder for a new HTTP client
     * @param requestBuilder the request builder; must not be null
     * @throws IllegalArgumentException if {@code url} is null or empty and {@code uri} is null, or if {@code requestBuilder} is null
     */
    HttpRequest(final String url, final URI uri, final HttpClient httpClient, final HttpClient.Builder clientBuilder,
            final java.net.http.HttpRequest.Builder requestBuilder) throws IllegalArgumentException {
        N.checkArgument(!(Strings.isEmpty(url) && uri == null), "'uri' or 'url' cannot be null or empty");
        N.checkArgNotNull(requestBuilder, cs.requestBuilder);

        this.url = url;
        this.uri = uri;
        this.httpClient = httpClient;
        this.clientBuilder = clientBuilder;
        this.requestBuilder = requestBuilder;
    }

    /**
     * Creates a new HttpRequest instance with the specified URL and HTTP client.
     *
     * <p>Note: only non-emptiness of {@code url} is checked here. Scheme/host validity is not
     * verified at construction; an {@link IllegalArgumentException} may be thrown later, when the
     * request is executed, if it is not a valid {@code http} or {@code https} URI.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpClient client = HttpClient.newHttpClient();
     * HttpRequest request = HttpRequest.create("http://localhost:18080/users", client);
     * // configure, then execute (network call happens only on get()/post()/etc.):
     * // String body = request.get(String.class);
     * }</pre>
     *
     * @param url the URL string for the request
     * @param httpClient the HttpClient to use for executing the request; {@code null} selects the shared
     *        default client (which follows redirects, see the class documentation)
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null} or empty.
     */
    public static HttpRequest create(final String url, final HttpClient httpClient) throws IllegalArgumentException {
        return new HttpRequest(url, null, httpClient, null, java.net.http.HttpRequest.newBuilder()).closeHttpClientAfterExecution(false);
    }

    /**
     * Creates a new HttpRequest instance with the specified URL and HTTP client.
     *
     * <p>Note: the URL is not validated here. An {@link IllegalArgumentException} may be
     * thrown later, when the request is executed, if it is not a valid {@code http} or
     * {@code https} URI.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpClient client = HttpClient.newHttpClient();
     * URL url = new URL("http://localhost:18080/users");
     * HttpRequest request = HttpRequest.create(url, client);
     * // String body = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param url the URL object for the request
     * @param httpClient the HttpClient to use for executing the request; {@code null} selects the shared
     *        default client (which follows redirects, see the class documentation)
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null}.
     */
    public static HttpRequest create(final URL url, final HttpClient httpClient) throws IllegalArgumentException {
        N.checkArgNotNull(url, cs.url);

        return new HttpRequest(url.toString(), null, httpClient, null, java.net.http.HttpRequest.newBuilder()).closeHttpClientAfterExecution(false);
    }

    /**
     * Creates a new HttpRequest instance with the specified URI and HTTP client.
     *
     * <p>Note: only non-nullity of {@code uri} is checked here. Scheme/host validity is not
     * verified at construction; an {@link IllegalArgumentException} may be thrown later, when the
     * request is executed, if its scheme is not {@code http} or {@code https}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpClient client = HttpClient.newHttpClient();
     * URI uri = URI.create("http://localhost:18080/users");
     * HttpRequest request = HttpRequest.create(uri, client);
     * // String body = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param uri the URI object for the request
     * @param httpClient the HttpClient to use for executing the request; {@code null} selects the shared
     *        default client (which follows redirects, see the class documentation)
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code uri} is {@code null}.
     */
    public static HttpRequest create(final URI uri, final HttpClient httpClient) throws IllegalArgumentException {
        return new HttpRequest(null, uri, httpClient, null, java.net.http.HttpRequest.newBuilder()).closeHttpClientAfterExecution(false);
    }

    /**
     * Creates a new HttpRequest instance with the specified URL using the default HTTP client.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest request = HttpRequest.url("http://localhost:18080/users");
     * }</pre>
     *
     * <p>Note: only non-emptiness of {@code url} is checked here. Scheme/host validity is not
     * verified at construction; an {@link IllegalArgumentException} may be thrown later, when the
     * request is executed, if it is not a valid {@code http} or {@code https} URI.</p>
     *
     * @param url the URL string for the request
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null} or empty.
     */
    public static HttpRequest url(final String url) throws IllegalArgumentException {
        return new HttpRequest(url, null, DEFAULT_HTTP_CLIENT, null, java.net.http.HttpRequest.newBuilder()).closeHttpClientAfterExecution(false);
    }

    /**
     * Creates a new HttpRequest instance with the specified URL and timeout settings.
     * A connect timeout of {@code 0} uses the shared default client. Any other connect timeout uses a shared
     * client created for that timeout, so repeated requests reuse its connections. Up to
     * 16 distinct connect timeouts get a shared client. Once that limit is reached,
     * a request with a new timeout builds its own client and closes it after execution.
     * The read timeout applies to this request only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest request = HttpRequest.url("http://localhost:18080/data", 5000, 30000);
     * }</pre>
     *
     * @param url the URL string for the request
     * @param connectTimeoutInMillis the connection timeout in milliseconds; {@code 0} means no connect timeout
     *        (the JDK default, unbounded)
     * @param readTimeoutInMillis the maximum duration allowed for the response, in milliseconds; {@code 0} means
     *        no response timeout (the JDK default, unbounded)
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null} or empty, or either timeout is negative.
     */
    public static HttpRequest url(final String url, final long connectTimeoutInMillis, final long readTimeoutInMillis) throws IllegalArgumentException {
        return withTimeouts(url, null, connectTimeoutInMillis, readTimeoutInMillis);
    }

    /**
     * Creates a new HttpRequest instance with the specified URL using the default HTTP client.
     *
     * <p>Note: the URL is not validated here. An {@link IllegalArgumentException} may be
     * thrown later, when the request is executed, if it is not a valid {@code http} or
     * {@code https} URI.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * URL url = new URL("http://localhost:18080/users");
     * HttpRequest request = HttpRequest.url(url);  // uses the default HttpClient
     * // String body = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param url the URL object for the request
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null}.
     */
    public static HttpRequest url(final URL url) throws IllegalArgumentException {
        N.checkArgNotNull(url, cs.url);

        return new HttpRequest(url.toString(), null, DEFAULT_HTTP_CLIENT, null, java.net.http.HttpRequest.newBuilder()).closeHttpClientAfterExecution(false);
    }

    /**
     * Creates a new HttpRequest instance with the specified URL and timeout settings.
     * A connect timeout of {@code 0} uses the shared default client. Any other connect timeout uses a shared
     * client created for that timeout, so repeated requests reuse its connections. Up to
     * 16 distinct connect timeouts get a shared client. Once that limit is reached,
     * a request with a new timeout builds its own client and closes it after execution.
     * The read timeout applies to this request only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * URL url = new URL("http://localhost:18080/data");
     * HttpRequest request = HttpRequest.url(url, 5000, 30000);  // 5s connect, 30s response timeout
     * // String body = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param url the URL object for the request
     * @param connectTimeoutInMillis the connection timeout in milliseconds; {@code 0} means no connect timeout
     *        (the JDK default, unbounded)
     * @param readTimeoutInMillis the maximum duration allowed for the response, in milliseconds; {@code 0} means
     *        no response timeout (the JDK default, unbounded)
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code url} is {@code null} or either timeout is negative.
     */
    public static HttpRequest url(final URL url, final long connectTimeoutInMillis, final long readTimeoutInMillis) throws IllegalArgumentException {
        N.checkArgNotNull(url, cs.url);

        return withTimeouts(url.toString(), null, connectTimeoutInMillis, readTimeoutInMillis);
    }

    /**
     * Creates a new HttpRequest instance with the specified URI using the default HTTP client.
     *
     * <p>Note: only non-nullity of {@code uri} is checked here. Scheme/host validity is not
     * verified at construction; an {@link IllegalArgumentException} may be thrown later, when the
     * request is executed, if its scheme is not {@code http} or {@code https}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * URI uri = URI.create("http://localhost:18080/users");
     * HttpRequest request = HttpRequest.url(uri);  // uses the default HttpClient
     * // String body = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param uri the URI object for the request
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code uri} is {@code null}.
     */
    public static HttpRequest url(final URI uri) throws IllegalArgumentException {
        return new HttpRequest(null, uri, DEFAULT_HTTP_CLIENT, null, java.net.http.HttpRequest.newBuilder()).closeHttpClientAfterExecution(false);
    }

    /**
     * Creates a new HttpRequest instance with the specified URI and timeout settings.
     * A connect timeout of {@code 0} uses the shared default client. Any other connect timeout uses a shared
     * client created for that timeout, so repeated requests reuse its connections. Up to
     * 16 distinct connect timeouts get a shared client. Once that limit is reached,
     * a request with a new timeout builds its own client and closes it after execution.
     * The read timeout applies to this request only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * URI uri = URI.create("http://localhost:18080/data");
     * HttpRequest request = HttpRequest.url(uri, 5000, 30000);  // 5s connect, 30s response timeout
     * // String body = request.get(String.class);  // network call happens here (when executed)
     * }</pre>
     *
     * @param uri the URI object for the request
     * @param connectTimeoutInMillis the connection timeout in milliseconds; {@code 0} means no connect timeout
     *        (the JDK default, unbounded)
     * @param readTimeoutInMillis the maximum duration allowed for the response, in milliseconds; {@code 0} means
     *        no response timeout (the JDK default, unbounded)
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if {@code uri} is {@code null}, or either timeout is negative.
     */
    public static HttpRequest url(final URI uri, final long connectTimeoutInMillis, final long readTimeoutInMillis) throws IllegalArgumentException {
        return withTimeouts(null, uri, connectTimeoutInMillis, readTimeoutInMillis);
    }

    /**
     * Records whether the {@link HttpClient} used to run this request is owned by the request and must
     * therefore be closed once execution finishes. Clients built for fluent client-level configuration
     * are owned. The shared clients (the default one and the per-connect-timeout ones) are not, and
     * neither is a caller-supplied client.
     *
     * @param shouldClose {@code true} to close the client after this request completes
     * @return this HttpRequest instance for method chaining
     */
    HttpRequest closeHttpClientAfterExecution(final boolean shouldClose) {
        closeHttpClientAfterExecution = shouldClose;

        return this;
    }

    /**
     * Sets the connection timeout for this request.
     * If the request would otherwise use a shared client, and no other client-level setting has been made,
     * it switches to the shared client for this timeout (see {@link #url(String, long, long)}). Otherwise it
     * creates a new HttpClient builder if one doesn't exist, or copies settings from the existing client.
     * The connection timeout is the maximum time to wait when establishing a connection to the server.
     * If the connection cannot be established within this timeout, the request will fail.
     * A {@code null} or zero duration leaves the current setting unchanged; a negative duration is rejected.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/data")
     *     .connectTimeout(Duration.ofSeconds(10))
     *     .get();
     * }</pre>
     *
     * @param connectTimeout the connection timeout; {@code null} or zero leaves the current setting unchanged
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code connectTimeout} is negative.
     */
    public HttpRequest connectTimeout(final Duration connectTimeout) throws IllegalArgumentException {
        if (connectTimeout != null && !connectTimeout.isZero()) {
            // Validate before initClientBuilder(): otherwise a rejected value would still leave this
            // request owning a replacement client that swaps out the caller's client on execution.
            N.checkArgument(!connectTimeout.isNegative(), "connectTimeout cannot be negative: %s", connectTimeout);

            if (clientBuilder == null && isSharedClient(httpClient)) {
                // A shared client's configuration is newClientBuilder() plus at most a connect timeout,
                // so the shared client for the new timeout is an exact replacement.
                final HttpClient timeoutClient = timeoutClient(connectTimeout);

                if (timeoutClient != null) {
                    httpClient = timeoutClient;
                    return this;
                }
            }

            initClientBuilder();
            clientBuilder.connectTimeout(connectTimeout);
        }

        return this;
    }

    /**
     * Sets the connection timeout for this request, in milliseconds.
     * This is a convenience overload of {@link #connectTimeout(Duration)} that provides parity with
     * the {@code com.landawn.abacus.http.HttpRequest} and {@code OkHttpRequest} builders.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/data")
     *     .connectTimeout(10_000L)
     *     .get();
     * }</pre>
     *
     * @param connectTimeoutInMillis the connection timeout in milliseconds ({@code 0} leaves the current
     *        setting unchanged, so a previously configured timeout survives)
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code connectTimeoutInMillis} is negative.
     */
    public HttpRequest connectTimeout(final long connectTimeoutInMillis) throws IllegalArgumentException {
        // Rejected rather than mapped to null: a negative millis value is as meaningless as the negative
        // Duration this overload delegates to, and silently discarding it leaves the request with no
        // timeout at all - for example when the caller passes an already-expired deadline.
        N.checkArgNotNegative(connectTimeoutInMillis, cs.connectTimeoutInMillis);

        return connectTimeout(connectTimeoutInMillis > 0 ? Duration.ofMillis(connectTimeoutInMillis) : null);
    }

    /**
     * Creates the builder for every client this class owns. The JDK default is {@link HttpClient.Redirect#NEVER};
     * the sibling builders follow redirects, and a typed overload would otherwise throw on a plain 302.
     *
     * @return a new builder that follows redirects with {@link HttpClient.Redirect#NORMAL}
     */
    private static HttpClient.Builder newClientBuilder() {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL);
    }

    /**
     * Returns the shared client for {@code connectTimeout}, creating it if the pool has room.
     *
     * @param connectTimeout a positive connect timeout
     * @return the shared client, or {@code null} if none exists and {@link #MAX_TIMEOUT_CLIENTS} is reached
     */
    private static HttpClient timeoutClient(final Duration connectTimeout) {
        final HttpClient client = TIMEOUT_CLIENTS.get(connectTimeout);

        if (client != null) {
            return client;
        }

        // Locked so that concurrent misses cannot push the pool past its bound.
        synchronized (TIMEOUT_CLIENTS) {
            if (TIMEOUT_CLIENTS.size() < MAX_TIMEOUT_CLIENTS) {
                return TIMEOUT_CLIENTS.computeIfAbsent(connectTimeout, it -> newClientBuilder().connectTimeout(it).build());
            }

            return TIMEOUT_CLIENTS.get(connectTimeout);
        }
    }

    /**
     * Tells whether {@code client} is one of the shared clients this class creates. {@code null} counts
     * too, because it selects {@link #DEFAULT_HTTP_CLIENT} at execution time.
     */
    private static boolean isSharedClient(final HttpClient client) {
        return client == null || client == DEFAULT_HTTP_CLIENT || TIMEOUT_CLIENTS.containsValue(client);
    }

    private void initClientBuilder() {
        if (clientBuilder == null) {
            // A caller-supplied client's own policy is copied over this default below.
            clientBuilder = newClientBuilder();
        }

        if (httpClient != null && !requireNewClient && isSharedClient(httpClient)) {
            // A shared client is newClientBuilder() plus at most a connect timeout. Rebuild exactly that
            // instead of copying its resolved JDK defaults (SSL context/parameters, version) as explicit settings.
            httpClient.connectTimeout().ifPresent(it -> clientBuilder.connectTimeout(it));

            requireNewClient = true;
        } else if (httpClient != null && !requireNewClient) {
            httpClient.cookieHandler().ifPresent(it -> clientBuilder.cookieHandler(it));
            httpClient.connectTimeout().ifPresent(it -> clientBuilder.connectTimeout(it));
            httpClient.proxy().ifPresent(it -> clientBuilder.proxy(it));
            httpClient.authenticator().ifPresent(it -> clientBuilder.authenticator(it));
            httpClient.executor().ifPresent(it -> clientBuilder.executor(it));

            if (httpClient.followRedirects() != null) {
                clientBuilder.followRedirects(httpClient.followRedirects());
            }

            if (httpClient.sslContext() != null) {
                clientBuilder.sslContext(httpClient.sslContext());
            }

            if (httpClient.sslParameters() != null) {
                clientBuilder.sslParameters(httpClient.sslParameters());
            }

            if (httpClient.version() != null) {
                clientBuilder.version(httpClient.version());
            }

            requireNewClient = true;
        }

        // Any client produced by this builder is owned by this request. In particular,
        // fluent client-level configuration replaces even a caller-supplied client with
        // a newly built one, so that replacement must be closed after execution.
        closeHttpClientAfterExecution = true;
    }

    /**
     * Sets the timeout for the request to complete. Despite the legacy method name, this delegates to
     * {@link java.net.http.HttpRequest.Builder#timeout(Duration)}; it is not a per-read inactivity timeout.
     * A {@code null} or zero duration leaves the current setting unchanged; a negative duration is rejected.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/slow-endpoint")
     *     .readTimeout(Duration.ofSeconds(60))
     *     .get();
     * }</pre>
     *
     * @param readTimeout the request timeout (maximum duration allowed for the response); {@code null} or zero leaves the current setting unchanged
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code readTimeout} is negative.
     */
    public HttpRequest readTimeout(final Duration readTimeout) throws IllegalArgumentException {
        if (readTimeout != null && !readTimeout.isZero()) {
            requestBuilder.timeout(readTimeout);
        }

        return this;
    }

    /**
     * Sets the request-completion timeout, in milliseconds. Despite the legacy method name, this is not a per-read inactivity timeout.
     * This is a convenience overload of {@link #readTimeout(Duration)} that provides parity with
     * the {@code com.landawn.abacus.http.HttpRequest} and {@code OkHttpRequest} builders.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/slow-endpoint")
     *     .readTimeout(60_000L)
     *     .get();
     * }</pre>
     *
     * @param readTimeoutInMillis the maximum duration allowed for the response, in milliseconds ({@code 0}
     *        leaves the current setting unchanged, so a previously configured timeout survives)
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code readTimeoutInMillis} is negative.
     */
    public HttpRequest readTimeout(final long readTimeoutInMillis) throws IllegalArgumentException {
        // See connectTimeout(long): a negative value is rejected instead of being silently discarded.
        N.checkArgNotNegative(readTimeoutInMillis, cs.readTimeoutInMillis);

        return readTimeout(readTimeoutInMillis > 0 ? Duration.ofMillis(readTimeoutInMillis) : null);
    }

    /**
     * Creates the request of the {@code url(.., long, long)} factories. A connect timeout of {@code 0} means
     * "no connect timeout" (the JDK default) and keeps the shared default client. A positive value is applied
     * through {@link #connectTimeout(Duration)}, which selects the shared client for it. A negative value is
     * rejected rather than discarded, matching {@link #connectTimeout(long)} and the sibling
     * {@code com.landawn.abacus.http.HttpClient}, whose constructor refuses a negative
     * {@code connectTimeoutInMillis}.
     *
     * @param url the URL text, or {@code null} when {@code uri} is given
     * @param uri the target URI, or {@code null} when {@code url} is given
     * @param connectTimeoutInMillis the connection timeout in milliseconds; {@code 0} for none
     * @param readTimeoutInMillis the maximum duration allowed for the response, in milliseconds; {@code 0} for none
     * @return a new HttpRequest instance
     * @throws IllegalArgumentException if either timeout is negative, or the target is missing.
     */
    private static HttpRequest withTimeouts(final String url, final URI uri, final long connectTimeoutInMillis, final long readTimeoutInMillis)
            throws IllegalArgumentException {
        // Checked first, so a negative connect timeout is still reported before the other argument errors.
        N.checkArgNotNegative(connectTimeoutInMillis, cs.connectTimeoutInMillis);

        return new HttpRequest(url, uri, DEFAULT_HTTP_CLIENT, null, withReadTimeout(java.net.http.HttpRequest.newBuilder(), readTimeoutInMillis))
                .connectTimeout(connectTimeoutInMillis > 0 ? Duration.ofMillis(connectTimeoutInMillis) : null);
    }

    /**
     * Applies the response timeout of the {@code url(.., long, long)} factories. See
     * {@link #withTimeouts(String, URI, long, long)} for the {@code 0}/negative contract.
     *
     * @param builder the request builder to configure
     * @param readTimeoutInMillis the maximum duration allowed for the response, in milliseconds; {@code 0} for none
     * @return {@code builder}
     * @throws IllegalArgumentException if {@code readTimeoutInMillis} is negative.
     */
    private static java.net.http.HttpRequest.Builder withReadTimeout(final java.net.http.HttpRequest.Builder builder, final long readTimeoutInMillis)
            throws IllegalArgumentException {
        N.checkArgNotNegative(readTimeoutInMillis, cs.readTimeoutInMillis);

        if (readTimeoutInMillis > 0) {
            builder.timeout(Duration.ofMillis(readTimeoutInMillis));
        }

        return builder;
    }

    /**
     * Sets the authenticator for this request.
     * The authenticator will be used to provide credentials when the server requests authentication
     * (for example, HTTP Basic authentication). This is useful for scenarios requiring dynamic
     * credential retrieval or advanced authentication mechanisms.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Authenticator auth = new Authenticator() {
     *     @Override
     *     protected PasswordAuthentication getPasswordAuthentication() {
     *         return new PasswordAuthentication("username", "password".toCharArray());
     *     }
     * };
     *
     * HttpRequest.url("http://localhost:18080/secure")
     *     .authenticator(auth)
     *     .get();
     * }</pre>
     *
     * @param authenticator the authenticator to use for providing credentials
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code authenticator} is {@code null}.
     * @see #basicAuth(String, Object)
     */
    public HttpRequest authenticator(final Authenticator authenticator) throws IllegalArgumentException {
        N.checkArgNotNull(authenticator, cs.authenticator);

        initClientBuilder();

        clientBuilder.authenticator(authenticator);

        return this;
    }

    /**
     * Sets the Basic Authentication header for this request.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/secure")
     *     .basicAuth("username", "password")
     *     .get();
     * }</pre>
     *
     * @param username the username for authentication
     * @param password the password for authentication; a {@code char[]} is converted with
     *                 {@code new String(char[])}, any other value with {@link String#valueOf(Object)}
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if the resulting header value contains characters the JDK client
     *         rejects; see {@link #header(String, Object)} for the header restrictions
     * @see #basicAuth(String, String)
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest basicAuth(final String username, final Object password) throws IllegalArgumentException {
        final String pwd = password instanceof char[] cs ? new String(cs) : String.valueOf(password);
        header(HttpHeaders.Names.AUTHORIZATION, "Basic " + Strings.base64Encode((username + ":" + pwd).getBytes(Charsets.UTF_8)));

        return this;
    }

    /**
     * Sets the {@code Authorization} header using HTTP Basic authentication.
     * This is the {@link String}-typed overload that provides cross-builder signature parity with
     * the {@code com.landawn.abacus.http.HttpRequest} and {@code OkHttpRequest} builders (which both
     * expose {@code basicAuth(String, String)}); the {@link #basicAuth(String, Object)} overload is
     * retained for {@code char[]} passwords.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/secure")
     *     .basicAuth("username", "password")
     *     .get();
     * }</pre>
     *
     * @param username the username for authentication
     * @param password the password for authentication
     * @return this HttpRequest instance for method chaining
     * @see HttpHeaders
     */
    public HttpRequest basicAuth(final String username, final String password) {
        return basicAuth(username, (Object) password);
    }

    /**
     * Sets the HTTP header specified by {@code name/value}.
     * If this HttpRequest already has any headers with that name, they are all replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/data")
     *     .header("Accept", "application/json")
     *     .header("User-Agent", "MyApp/1.0")
     *     .get();
     * }</pre>
     *
     * <p>The JDK client validates headers eagerly: names it manages itself ({@code Connection},
     * {@code Content-Length}, {@code Expect}, {@code Host}, {@code Upgrade}; the set can be relaxed with the
     * {@code jdk.httpclient.allowRestrictedHeaders} system property) and names or values containing illegal
     * characters are rejected here, not at execution. A {@code null} value is sent as an empty string.</p>
     *
     * @param name the header name
     * @param value the header value, converted with {@link HttpHeaders#valueOf(String, Object)} ({@code null}
     *        becomes {@code ""}; a {@code Collection} is joined with {@code ", "}, or with {@code "; "} on
     *        the {@code Cookie} field)
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code name} is {@code null}, is a restricted header name or {@code name}/{@code value}
     *         contains characters that are illegal in an HTTP header.
     * @throws ArithmeticException if {@code value} is an {@link java.time.Instant} whose epoch-millisecond value overflows a {@code long}
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest header(final String name, final Object value) throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(name, cs.name);

        // Use setHeader (replace) rather than header (append) so the documented
        // "any headers with that name are all replaced" contract holds. Otherwise
        // repeated header(...) / setContentType(...) calls produce duplicate headers
        // (e.g. two Content-Type values after header("Content-Type", ...) + jsonBody(...)).
        // The value is rendered by the field-aware HttpHeaders.valueOf(name, value), so a Collection on a
        // field with its own list grammar - Cookie, whose cookie-pairs RFC 6265 5.4 separates with "; " -
        // is not comma-joined into a malformed header line.
        final String formattedValue = HttpHeaders.valueOf(name, value);
        requestBuilder.setHeader(name, formattedValue);
        if (HttpHeaders.Names.CONTENT_TYPE.equalsIgnoreCase(name)) {
            requestContentType = formattedValue;
        }

        return this;
    }

    /**
     * Sets HTTP headers specified by {@code name1/value1}, {@code name2/value2}.
     * If this HttpRequest already has any headers with those names, they are all replaced.
     * This is a convenience method for setting multiple headers in one call.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/data")
     *     .headers("Accept", "application/json", "User-Agent", "MyApp/1.0")
     *     .get();
     * }</pre>
     *
     * @param name1 the first header name
     * @param value1 the first header value (will be converted to string)
     * @param name2 the second header name
     * @param value2 the second header value (will be converted to string)
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if a name is {@code null} or restricted, or a name/value contains illegal characters;
     *         see {@link #header(String, Object)}
     * @throws ArithmeticException if a header value is an {@link java.time.Instant} whose epoch-millisecond value overflows a {@code long}
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest headers(final String name1, final Object value1, final String name2, final Object value2)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(name1, cs.name1);
        N.checkArgNotNull(name2, cs.name2);

        return header(name1, value1).header(name2, value2);
    }

    /**
     * Sets HTTP headers specified by {@code name1/value1}, {@code name2/value2}, {@code name3/value3}.
     * If this HttpRequest already has any headers with those names, they are all replaced.
     * This is a convenience method for setting multiple headers in one call.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/data")
     *     .headers("Accept", "application/json",
     *              "User-Agent", "MyApp/1.0",
     *              "X-Custom-Header", "custom-value")
     *     .get();
     * }</pre>
     *
     * @param name1 the first header name
     * @param value1 the first header value (will be converted to string)
     * @param name2 the second header name
     * @param value2 the second header value (will be converted to string)
     * @param name3 the third header name
     * @param value3 the third header value (will be converted to string)
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if a name is {@code null} or restricted, or a name/value contains illegal characters;
     *         see {@link #header(String, Object)}
     * @throws ArithmeticException if a header value is an {@link java.time.Instant} whose epoch-millisecond value overflows a {@code long}
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest headers(final String name1, final Object value1, final String name2, final Object value2, final String name3, final Object value3)
            throws IllegalArgumentException, ArithmeticException {
        N.checkArgNotNull(name1, cs.name1);
        N.checkArgNotNull(name2, cs.name2);
        N.checkArgNotNull(name3, cs.name3);

        return header(name1, value1).header(name2, value2).header(name3, value3);
    }

    /**
     * Merges the given header entries into the headers already on this request.
     * For each entry in the map, a header with the same name is overwritten with the new value,
     * while any existing headers whose names are <i>not</i> present in the map are kept unchanged.
     * This is a merge, not a replace-all: headers not present in the map remain unchanged.
     * Create a new request when you need to discard all prior headers and install a fresh set.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> headers = new HashMap<>();
     * headers.put("Accept", "application/json");
     * headers.put("Authorization", "Bearer token123");
     *
     * HttpRequest.url("http://localhost:18080/data")
     *     .headers(headers)
     *     .get();
     * }</pre>
     *
     * @param headers a map containing header names and values
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if a name is {@code null} or restricted, or a name/value contains illegal characters;
     *         see {@link #header(String, Object)}. Entries before the offending one have already been applied.
     * @throws ArithmeticException if a header value is an {@link java.time.Instant} whose epoch-millisecond value overflows a {@code long}.
     *         Entries before the offending one have already been applied.
     * @see HttpHeaders
     * @see HttpHeaders.Names
     * @see HttpHeaders.Values
     */
    public HttpRequest headers(final Map<String, ?> headers) throws IllegalArgumentException, ArithmeticException {
        if (N.notEmpty(headers)) {
            for (final Map.Entry<String, ?> entry : headers.entrySet()) {
                header(entry.getKey(), entry.getValue());
            }
        }

        return this;
    }

    /**
     * Sets query parameters, typically used for {@code GET} or {@code DELETE} requests.
     * The query string is appended to the URL for any request method (unlike
     * {@link com.landawn.abacus.http.HttpRequest}, which rejects queries on other methods).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpRequest.url("http://localhost:18080/search")
     *     .query("q=java&limit=10")
     *     .get();
     * }</pre>
     *
     * @param query the query string
     * @return this HttpRequest instance for method chaining
     */
    public HttpRequest query(final String query) {
        this.query = query;

        return this;
    }

    /**
     * Sets query parameters, typically used for {@code GET} or {@code DELETE} requests.
     * The parameters are URL-encoded and appended to the URL for any request method (unlike
     * {@link com.landawn.abacus.http.HttpRequest}, which rejects queries on other methods).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> params = new HashMap<>();
     * params.put("q", "java programming");
     * params.put("limit", 10);
     *
     * HttpRequest.url("http://localhost:18080/search")
     *     .query(params)
     *     .get();
     * }</pre>
     *
     * @param queryParams a map containing query parameter names and values
     * @return this HttpRequest instance for method chaining
     */
    public HttpRequest query(final Map<String, ?> queryParams) {
        query = queryParams;

        return this;
    }

    /**
     * Sets the request body as JSON with Content-Type: application/json.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String json = "{\"name\":\"John\",\"age\":30}";
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(json)
     *     .post();
     * }</pre>
     *
     * @param json the JSON string to send as the request body (must not be {@code null})
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code json} is {@code null}
     * @see #jsonBody(Object)
     */
    public HttpRequest jsonBody(final String json) throws IllegalArgumentException {
        N.checkArgNotNull(json, cs.json);
        // Build the body first: a serialization/encoding failure must not leave the Content-Type
        // switched while the previously configured body stays in place.
        final BodyPublisher publisher = BodyPublishers.ofString(json);

        setContentType(HttpHeaders.Values.APPLICATION_JSON);

        bodyPublisher = publisher;

        return this;
    }

    /**
     * Sets the request body as JSON with Content-Type: application/json.
     * The object will be serialized to JSON using the default JSON serializer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(user)
     *     .post();
     * }</pre>
     *
     * @param obj the object to serialize to JSON and send as the request body
     * @return this HttpRequest instance for method chaining
     * @throws com.landawn.abacus.exception.ParsingException if serializing {@code obj} to JSON fails because of unsupported or cyclic content
     * @throws UncheckedIOException if a value serializer cannot read an underlying stream or reader while serializing {@code obj}
     * @see #jsonBody(String)
     */
    public HttpRequest jsonBody(final Object obj) throws com.landawn.abacus.exception.ParsingException, UncheckedIOException {
        // Build the body first: a serialization/encoding failure must not leave the Content-Type
        // switched while the previously configured body stays in place.
        final BodyPublisher publisher = BodyPublishers.ofString(N.toJson(obj));

        setContentType(HttpHeaders.Values.APPLICATION_JSON);

        bodyPublisher = publisher;

        return this;
    }

    /**
     * Sets the request body as XML with Content-Type: application/xml.
     * The provided XML string will be sent as-is in the request body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String xml = "<user><name>John</name><age>30</age></user>";
     * HttpRequest.url("http://localhost:18080/users")
     *     .xmlBody(xml)
     *     .post();
     * }</pre>
     *
     * @param xml the XML string to send as the request body (must not be {@code null})
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code xml} is {@code null}
     * @see #xmlBody(Object)
     */
    public HttpRequest xmlBody(final String xml) throws IllegalArgumentException {
        N.checkArgNotNull(xml, cs.xml);
        // Build the body first: a serialization/encoding failure must not leave the Content-Type
        // switched while the previously configured body stays in place.
        final BodyPublisher publisher = BodyPublishers.ofString(xml);

        setContentType(HttpHeaders.Values.APPLICATION_XML);

        bodyPublisher = publisher;

        return this;
    }

    /**
     * Sets the request body as XML with Content-Type: application/xml.
     * The object will be serialized to XML using the default XML serializer.
     * This is useful when you have a POJO that you want to send as XML.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = new User("John", 30);
     * HttpRequest.url("http://localhost:18080/users")
     *     .xmlBody(user)
     *     .post();
     * }</pre>
     *
     * @param obj the object to serialize to XML and send as the request body
     * @return this HttpRequest instance for method chaining
     * @throws com.landawn.abacus.exception.ParsingException if serializing {@code obj} to XML fails because of unsupported or cyclic content
     * @throws UncheckedIOException if a value serializer cannot read an underlying stream or reader while serializing {@code obj}
     * @see #xmlBody(String)
     */
    public HttpRequest xmlBody(final Object obj) throws com.landawn.abacus.exception.ParsingException, UncheckedIOException {
        // Build the body first: a serialization/encoding failure must not leave the Content-Type
        // switched while the previously configured body stays in place.
        final BodyPublisher publisher = BodyPublishers.ofString(N.toXml(obj));

        setContentType(HttpHeaders.Values.APPLICATION_XML);

        bodyPublisher = publisher;

        return this;
    }

    /**
     * Sets the request body as form data with Content-Type: application/x-www-form-urlencoded.
     * The map entries will be encoded as form fields.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> formData = new HashMap<>();
     * formData.put("username", "john_doe");
     * formData.put("password", "secret123");
     *
     * HttpRequest.url("http://localhost:18080/login")
     *     .formBody(formData)
     *     .post();
     * }</pre>
     *
     * @param formBodyByMap a map containing form field names and values
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if a key of {@code formBodyByMap} is {@code null}, a key is empty and its value is {@code null}, or
     *         text to encode contains malformed UTF-16; the map is encoded eagerly by {@link URLEncodedUtil#encode(Object)},
     *         and on failure neither the body nor the {@code Content-Type} of this request is changed
     * @throws ClassCastException if a non-null key of {@code formBodyByMap} is not a {@code String}
     * @see #formBody(Object)
     */
    public HttpRequest formBody(final Map<?, ?> formBodyByMap) throws IllegalArgumentException, ClassCastException {
        // Build the body first: a serialization/encoding failure must not leave the Content-Type
        // switched while the previously configured body stays in place.
        final BodyPublisher publisher = BodyPublishers.ofString(URLEncodedUtil.encode(formBodyByMap));

        setContentType(HttpHeaders.Values.APPLICATION_URL_ENCODED);

        bodyPublisher = publisher;

        return this;
    }

    /**
     * Sets the request body as form data with Content-Type: application/x-www-form-urlencoded.
     * The bean properties will be encoded as form fields. Property values are read from their fields
     * (through the getter only for an {@code @AccessFieldByMethod} property or one without a usable field), and {@code null} properties are omitted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LoginRequest login = new LoginRequest();
     * login.setUsername("john_doe");
     * login.setPassword("secret123");
     *
     * HttpRequest.url("http://localhost:18080/login")
     *     .formBody(login)
     *     .post();
     * }</pre>
     *
     * @param formBodyByBean a bean object whose properties will be used as form fields
     * @return this HttpRequest instance for method chaining
     * @throws IllegalArgumentException if {@code formBodyByBean} is a {@code Map} with a {@code null} key or an {@code Object[]} with a
     *         {@code null} name element or odd length, an effective field name is empty and its value is {@code null}, or text to encode
     *         contains malformed UTF-16; the value is encoded eagerly by {@link URLEncodedUtil#encode(Object)},
     *         and on failure neither the body nor the {@code Content-Type} of this request is changed
     * @throws ClassCastException if {@code formBodyByBean} is a {@code Map} with a non-null key, or an {@code Object[]} with a non-null
     *         name element, that is not a {@code String}
     * @see #formBody(Map)
     */
    public HttpRequest formBody(final Object formBodyByBean) throws IllegalArgumentException, ClassCastException {
        // Build the body first: a serialization/encoding failure must not leave the Content-Type
        // switched while the previously configured body stays in place.
        final BodyPublisher publisher = BodyPublishers.ofString(URLEncodedUtil.encode(formBodyByBean));

        setContentType(HttpHeaders.Values.APPLICATION_URL_ENCODED);

        bodyPublisher = publisher;

        return this;
    }

    private void setContentType(final String contentType) {
        header(HttpHeaders.Names.CONTENT_TYPE, contentType);
    }

    /**
     * Sets the request body with a custom BodyPublisher instance.
     * This allows full control over the request body content and is useful for advanced scenarios
     * such as streaming data, multipart form data, or custom content types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BodyPublisher publisher = BodyPublishers.ofFile(Paths.get("data.bin"));
     * HttpRequest.url("http://localhost:18080/upload")
     *     .header("Content-Type", "application/octet-stream")
     *     .body(publisher)
     *     .post();
     * }</pre>
     *
     * @param bodyPublisher the BodyPublisher to use for sending the request body
     * @return this HttpRequest instance for method chaining
     * @see java.net.http.HttpRequest.BodyPublishers
     */
    public HttpRequest body(final BodyPublisher bodyPublisher) {
        this.bodyPublisher = bodyPublisher;

        return this;
    }

    /**
     * Executes a GET request and returns the response with a String body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/users")
     *     .header("Accept", "application/json")
     *     .get();
     *
     * if (response.statusCode() == 200) {
     *     String body = response.body();
     * }
     * }</pre>
     *
     * @return the HTTP response with String body
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the body of a non-2xx response cannot be decoded
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    public HttpResponse<String> get() throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return get(createStringResponseBodyHandler(HttpMethod.GET));
    }

    /**
     * Executes a GET request with a custom response body handler.
     * This allows you to control how the response body is processed, such as saving to a file,
     * reading as bytes, or handling as an input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse<byte[]> response = HttpRequest.url("http://localhost:18080/image.png")
     *     .get(BodyHandlers.ofByteArray());
     * byte[] imageData = response.body();
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return the HTTP response with the processed body
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> HttpResponse<T> get(final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return execute(HttpMethod.GET, responseBodyHandler);
    }

    /**
     * Executes a GET request and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization based on the response content type.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     * For {@code InputStream.class} (or a supertype of it) the body is returned as a stream that is
     * decoded lazily on the first read or positive skip, see the class documentation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = HttpRequest.url("http://localhost:18080/users/123")
     *     .get(User.class);
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return the deserialized response body, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class}
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI, or a parser
     *         for the response content format (such as XML or Kryo) is unavailable.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the response status is not 2xx
     * @throws RuntimeException if the request is interrupted (the current thread's interrupt status is restored), or the response body cannot be
     *         converted to {@code resultClass}
     */
    public <T> T get(final Class<T> resultClass) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return execute(HttpMethod.GET, resultClass);
    }

    /**
     * Executes a POST request and returns the response with a String body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User newUser = new User("John", "Doe");
     * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(newUser)
     *     .post();
     * }</pre>
     *
     * @return the HTTP response with String body
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the body of a non-2xx response cannot be decoded
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    public HttpResponse<String> post() throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return post(createStringResponseBodyHandler(HttpMethod.POST));
    }

    /**
     * Executes a POST request with a custom response body handler.
     * This allows you to control how the response body is processed, such as saving to a file,
     * reading as bytes, or handling as an input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User requestData = new User("John", "Doe");
     * HttpResponse<InputStream> response = HttpRequest.url("http://localhost:18080/data")
     *     .jsonBody(requestData)
     *     .post(BodyHandlers.ofInputStream());
     * try (InputStream body = response.body()) {
     *     // Consume the response body.
     * }
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return the HTTP response with the processed body
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> HttpResponse<T> post(final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return execute(HttpMethod.POST, responseBodyHandler);
    }

    /**
     * Executes a POST request and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization based on the response content type.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User newUser = new User("John", "Doe");
     * User createdUser = HttpRequest.url("http://localhost:18080/users")
     *     .jsonBody(newUser)
     *     .post(User.class);
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return the deserialized response body, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class}
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI, or a parser
     *         for the response content format (such as XML or Kryo) is unavailable.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the response status is not 2xx
     * @throws RuntimeException if the request is interrupted (the current thread's interrupt status is restored), or the response body cannot be
     *         converted to {@code resultClass}
     */
    public <T> T post(final Class<T> resultClass) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return execute(HttpMethod.POST, resultClass);
    }

    /**
     * Executes a PUT request and returns the response with a String body.
     * PUT requests are typically used to update or replace a resource on the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User updatedUser = new User("John", "Smith");
     * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .put();
     * }</pre>
     *
     * @return the HTTP response with String body
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the body of a non-2xx response cannot be decoded
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    public HttpResponse<String> put() throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return put(createStringResponseBodyHandler(HttpMethod.PUT));
    }

    /**
     * Executes a PUT request with a custom response body handler.
     * This allows you to control how the response body is processed, such as saving to a file,
     * reading as bytes, or handling as an input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User updatedUser = new User("John", "Smith");
     * Path outputPath = Paths.get("response.json");
     * HttpResponse<Path> response = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .put(BodyHandlers.ofFile(outputPath));
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return the HTTP response with the processed body
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> HttpResponse<T> put(final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return execute(HttpMethod.PUT, responseBodyHandler);
    }

    /**
     * Executes a PUT request and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization based on the response content type.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User updatedUser = new User("John", "Smith");
     * User result = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updatedUser)
     *     .put(User.class);
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return the deserialized response body, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class}
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI, or a parser
     *         for the response content format (such as XML or Kryo) is unavailable.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the response status is not 2xx
     * @throws RuntimeException if the request is interrupted (the current thread's interrupt status is restored), or the response body cannot be
     *         converted to {@code resultClass}
     */
    public <T> T put(final Class<T> resultClass) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return execute(HttpMethod.PUT, resultClass);
    }

    /**
     * Executes a PATCH request and returns the response with a String body.
     * PATCH requests are typically used to apply partial updates to a resource on the server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> updates = new HashMap<>();
     * updates.put("email", "newemail@example.com");
     *
     * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updates)
     *     .patch();
     * }</pre>
     *
     * @return the HTTP response with String body
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the body of a non-2xx response cannot be decoded
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    public HttpResponse<String> patch() throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return patch(createStringResponseBodyHandler(HttpMethod.PATCH));
    }

    /**
     * Executes a PATCH request with a custom response body handler.
     * This allows you to control how the response body is processed, such as saving to a file,
     * reading as bytes, or handling as an input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> updates = new HashMap<>();
     * updates.put("status", "active");
     *
     * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updates)
     *     .patch(BodyHandlers.ofString());
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return the HTTP response with the processed body
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> HttpResponse<T> patch(final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return execute(HttpMethod.PATCH, responseBodyHandler);
    }

    /**
     * Executes a PATCH request and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization based on the response content type.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> updates = new HashMap<>();
     * updates.put("email", "newemail@example.com");
     *
     * User result = HttpRequest.url("http://localhost:18080/users/123")
     *     .jsonBody(updates)
     *     .patch(User.class);
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return the deserialized response body, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class}
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI, or a parser
     *         for the response content format (such as XML or Kryo) is unavailable.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the response status is not 2xx
     * @throws RuntimeException if the request is interrupted (the current thread's interrupt status is restored), or the response body cannot be
     *         converted to {@code resultClass}
     */
    public <T> T patch(final Class<T> resultClass) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return execute(HttpMethod.PATCH, resultClass);
    }

    /**
     * Executes a DELETE request and returns the response with a String body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/users/123")
     *     .delete();
     * }</pre>
     *
     * @return the HTTP response with String body
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the body of a non-2xx response cannot be decoded
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    public HttpResponse<String> delete() throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return delete(createStringResponseBodyHandler(HttpMethod.DELETE));
    }

    /**
     * Executes a DELETE request with a custom response body handler.
     * This allows you to control how the response body is processed, such as saving to a file,
     * reading as bytes, or handling as an input stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse<Void> response = HttpRequest.url("http://localhost:18080/users/123")
     *     .delete(BodyHandlers.discarding());
     * System.out.println("Deleted with status: " + response.statusCode());
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return the HTTP response with the processed body
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> HttpResponse<T> delete(final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return execute(HttpMethod.DELETE, responseBodyHandler);
    }

    /**
     * Executes a DELETE request and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization based on the response content type.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DeleteResponse result = HttpRequest.url("http://localhost:18080/users/123")
     *     .delete(DeleteResponse.class);
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return the deserialized response body, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class}
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI, or a parser
     *         for the response content format (such as XML or Kryo) is unavailable.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the response status is not 2xx
     * @throws RuntimeException if the request is interrupted (the current thread's interrupt status is restored), or the response body cannot be
     *         converted to {@code resultClass}
     */
    public <T> T delete(final Class<T> resultClass) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return execute(HttpMethod.DELETE, resultClass);
    }

    /**
     * Executes a HEAD request and returns the response.
     * HEAD requests are used to retrieve headers without the response body, which is useful
     * for checking if a resource exists, getting metadata, or checking content length.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse<Void> response = HttpRequest.url("http://localhost:18080/large-file.zip")
     *     .head();
     * long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(0);
     * System.out.println("File size: " + contentLength + " bytes");
     * }</pre>
     *
     * @return the HTTP response (with no body, only headers)
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    public HttpResponse<Void> head() throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return head(BodyHandlers.discarding());
    }

    /**
     * Executes a HEAD request with a custom response body handler.
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for the response body
     * @return the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    private <T> HttpResponse<T> head(final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return execute(HttpMethod.HEAD, responseBodyHandler);
    }

    /**
     * Executes an HTTP request with the specified method and returns the response with a String body.
     * This is a generic execution method that allows you to specify any HTTP method dynamically.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse<String> response = HttpRequest.url("http://localhost:18080/data")
     *     .execute(HttpMethod.GET);
     * }</pre>
     *
     * @param httpMethod the HTTP method to use (GET, POST, PUT, PATCH, DELETE, HEAD)
     * @return the HTTP response with String body
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, the request URL (with any configured query) is not a valid {@code http}
     *         or {@code https} URI, or {@code httpMethod} is {@link HttpMethod#CONNECT}, which the JDK client rejects.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the body of a non-2xx response cannot be decoded
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     */
    @Beta
    public HttpResponse<String> execute(final HttpMethod httpMethod) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        return execute(httpMethod, createStringResponseBodyHandler(httpMethod));
    }

    /**
     * Executes an HTTP request with the specified method and custom response body handler.
     * This is a generic execution method that provides full control over both the HTTP method
     * and how the response is processed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpResponse<byte[]> response = HttpRequest.url("http://localhost:18080/image")
     *     .execute(HttpMethod.GET, BodyHandlers.ofByteArray());
     * }</pre>
     *
     * @param <T> the response body type
     * @param httpMethod the HTTP method to use (GET, POST, PUT, PATCH, DELETE, HEAD)
     * @param responseBodyHandler the handler for processing the response body
     * @return the HTTP response with the processed body
     * @throws IllegalArgumentException if {@code httpMethod} or {@code responseBodyHandler} is {@code null}, the request URL (with any configured
     *         query) is not a valid {@code http} or {@code https} URI, or {@code httpMethod} is {@link HttpMethod#CONNECT}, which the JDK client
     *         rejects.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error
     * @throws RuntimeException if the request is interrupted; the current thread's interrupt status is restored
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    @Beta
    public <T> HttpResponse<T> execute(final HttpMethod httpMethod, final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        final HttpClient httpClientToUse = checkUrlAndHttpClient();
        // Snapshot ownership at launch so later mutations on this mutable builder cannot close a caller-owned client.
        final boolean ownedClient = closeHttpClientAfterExecution && !isSharedClient(httpClientToUse);
        final HttpResponse<T> response;

        try {
            final java.net.http.HttpRequest builtRequest = requestBuilder.method(httpMethod.name(), checkBodyPublisher()).build();
            if (responseBodyHandler instanceof StringResponseBodyHandler stringHandler && stringHandler.fallbackCharset == null) {
                stringHandler.fallbackCharset = HttpUtil.getCharset(builtRequest.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null));
            }
            response = httpClientToUse.send(builtRequest, responseBodyHandler);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            final RuntimeException primary = ExceptionUtil.toRuntimeException(e, true);
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, primary);
            throw primary;
        } catch (final IOException e) {
            final RuntimeException primary = ExceptionUtil.toRuntimeException(e, true);
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, primary);
            throw primary;
        } catch (final RuntimeException | Error e) {
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, e);
            throw e;
        }

        // Successful send transfers cleanup to response preparation: immediate close for ordinary
        // bodies, close-on-stream-close for InputStream, orderly shutdown for Java streams/publishers.
        final T responseBody;

        try {
            checkStringBodyDecoding(response, responseBodyHandler);
            responseBody = response.body();
        } catch (final RuntimeException | Error e) {
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, e);
            throw e;
        }

        return prepareResponseForClientCleanup(response, responseBody, httpClientToUse, ownedClient);
    }

    /**
     * Executes an HTTP request with the specified method and returns the response body deserialized to the specified type.
     * This is a generic execution method that automatically handles JSON/XML deserialization.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User user = HttpRequest.url("http://localhost:18080/users/123")
     *     .execute(HttpMethod.GET, User.class);
     * }</pre>
     *
     * @param <T> the type of the result
     * @param httpMethod the HTTP method to use (GET, POST, PUT, PATCH, DELETE, HEAD)
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return the deserialized response body, or {@code null} if {@code resultClass} is {@code null}, {@code Void.class}, or {@code void.class}
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, the request URL (with any configured query) is not a valid {@code http}
     *         or {@code https} URI, {@code httpMethod} is {@link HttpMethod#CONNECT}, which the JDK client rejects, or a parser for the response
     *         content format (such as XML or Kryo) is unavailable.
     * @throws UncheckedIOException if sending the request or receiving the response fails with an I/O error, or (as {@link HttpResponseException})
     *         the response status is not 2xx
     * @throws RuntimeException if the request is interrupted (the current thread's interrupt status is restored), or the response body cannot be
     *         converted to {@code resultClass}
     */
    @Beta
    public <T> T execute(final HttpMethod httpMethod, final Class<T> resultClass) throws IllegalArgumentException, UncheckedIOException, RuntimeException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);

        final HttpClient httpClientToUse = checkUrlAndHttpClient();
        final boolean ownedClient = closeHttpClientAfterExecution && !isSharedClient(httpClientToUse);
        final HttpResponse<?> response;
        final String reqContentType;

        try {
            final java.net.http.HttpRequest builtRequest = requestBuilder.method(httpMethod.name(), checkBodyPublisher()).build();
            reqContentType = requestContentType != null ? requestContentType : builtRequest.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null);
            final BodyHandler<?> responseBodyHandler = createResponseBodyHandler(resultClass, reqContentType);
            response = httpClientToUse.send(builtRequest, responseBodyHandler);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            final RuntimeException primary = ExceptionUtil.toRuntimeException(e, true);
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, primary);
            throw primary;
        } catch (final IOException e) {
            final RuntimeException primary = ExceptionUtil.toRuntimeException(e, true);
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, primary);
            throw primary;
        } catch (final RuntimeException | Error e) {
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, e);
            throw e;
        }

        final Object responseBody;

        try {
            responseBody = response.body();
        } catch (final RuntimeException | Error e) {
            doAfterExecutionPreservingPrimary(httpClientToUse, ownedClient, e);
            throw e;
        }

        return getBody(prepareResponseForClientCleanup((HttpResponse<Object>) response, responseBody, httpClientToUse, ownedClient), resultClass,
                reqContentType);
    }

    private HttpClient checkUrlAndHttpClient() {
        final boolean hasNoQuery = query == null || (query instanceof String strQuery && Strings.isEmpty(strQuery))
                || (query instanceof Map<?, ?> mapQuery && mapQuery.isEmpty());

        if (hasNoQuery) {
            if (uri == null) {
                requestBuilder.uri(URI.create(url));
            } else {
                requestBuilder.uri(uri);
            }
        } else {
            if (uri == null) {
                // Explicit UTF-8 (HttpUtil.DEFAULT_CHARSET). The 2-arg overload uses the library default,
                // which is UTF-8 as well, not the JVM platform charset.
                requestBuilder.uri(URI.create(URLEncodedUtil.encode(url, query, HttpUtil.DEFAULT_CHARSET)));
            } else {
                requestBuilder.uri(URI.create(URLEncodedUtil.encode(uri.toString(), query, HttpUtil.DEFAULT_CHARSET)));
            }
        }

        if (httpClient == null || requireNewClient) {
            if (clientBuilder == null) {
                return DEFAULT_HTTP_CLIENT;
            } else {
                return clientBuilder.build();
            }
        } else {
            return httpClient;
        }
    }

    /**
     * Releases the {@link HttpClient} used for this request when that client is owned by the request.
     * The shared default client is never closed. Closing is best effort: any exception raised while
     * closing is swallowed. Calling this method more than once for the same client is harmless.
     *
     * @param httpClientUsed the client that executed the request
     */
    void doAfterExecution(final HttpClient httpClientUsed) {
        doAfterExecution(httpClientUsed, closeHttpClientAfterExecution && !isSharedClient(httpClientUsed));
    }

    private static void doAfterExecution(final HttpClient httpClientUsed, final boolean ownedClient) {
        try {
            closeOwnedHttpClient(httpClientUsed, ownedClient);
        } catch (final Exception e) {
            // ignore — best effort cleanup
        }
    }

    private static void doAfterExecutionPreservingPrimary(final HttpClient httpClientUsed, final boolean ownedClient, final Throwable primary) {
        try {
            closeOwnedHttpClient(httpClientUsed, ownedClient);
        } catch (final RuntimeException | Error cleanupFailure) {
            if (cleanupFailure != primary) {
                primary.addSuppressed(cleanupFailure);
            }
        } catch (final Exception e) {
            // Preserve the established best-effort treatment of checked close failures.
        }
    }

    private static void doAfterExecutionPropagatingUnchecked(final HttpClient httpClientUsed, final boolean ownedClient) {
        try {
            closeOwnedHttpClient(httpClientUsed, ownedClient);
        } catch (final RuntimeException | Error e) {
            throw e;
        } catch (final Exception e) {
            // Preserve the established best-effort treatment of checked close failures.
        }
    }

    /**
     * @throws Exception if closing an owned HTTP client through {@link AutoCloseable#close()} fails
     */
    private static void closeOwnedHttpClient(final HttpClient httpClientUsed, final boolean ownedClient) throws Exception {
        // A shared client (the default one or a per-connect-timeout one) serves other requests and is never closed.
        if (ownedClient && httpClientUsed instanceof AutoCloseable ac) {
            // Java 21+ HttpClient implements AutoCloseable; shut it down to release internal executor threads.
            ac.close();
        }
    }

    private static void shutdownStreamingClient(final HttpClient httpClientUsed, final boolean ownedClient, final Object body) {
        try {
            if (ownedClient) {
                // close() waits for consumption, which cannot start until this response is delivered.
                // Orderly shutdown preserves the in-flight body while rejecting further requests.
                httpClientUsed.shutdown();
            }
        } catch (final RuntimeException | Error e) {
            closeOrphanedAsyncResult(body);
            throw e;
        }
    }

    /**
     * Executes a GET request asynchronously and returns a CompletableFuture with a String body response.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<HttpResponse<String>> future = HttpRequest.url("http://localhost:18080/users")
     *     .asyncGet();
     *
     * future.thenAccept(response -> {
     *     if (response.statusCode() == 200) {
     *         System.out.println(response.body());
     *     }
     * });
     * }</pre>
     *
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public CompletableFuture<HttpResponse<String>> asyncGet() throws IllegalArgumentException {
        return asyncGet(createStringResponseBodyHandler(HttpMethod.GET));
    }

    /**
     * Executes a GET request asynchronously with a custom response body handler.
     * The request executes in the background, allowing the calling thread to continue processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<HttpResponse<byte[]>> future =
     *     HttpRequest.url("http://localhost:18080/large-file")
     *         .asyncGet(BodyHandlers.ofByteArray());
     *
     * future.thenAccept(response -> {
     *     System.out.println("Downloaded " + response.body().length + " bytes");
     * });
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncGet(final HttpResponse.BodyHandler<T> responseBodyHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return asyncExecute(HttpMethod.GET, responseBodyHandler);
    }

    /**
     * Executes a GET request asynchronously and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization in the background.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<User> future = HttpRequest.url("http://localhost:18080/users/123")
     *     .asyncGet(User.class);
     *
     * future.thenAccept(System.out::println);
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return a CompletableFuture that completes with the deserialized response body (or {@code null} when {@code resultClass} is {@code null},
     *         {@code Void.class}, or {@code void.class}), or exceptionally with {@link HttpResponseException} (surfacing as
     *         {@code CompletionException}/{@code ExecutionException}) for a non-2xx status
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public <T> CompletableFuture<T> asyncGet(final Class<T> resultClass) throws IllegalArgumentException {
        return asyncExecute(HttpMethod.GET, resultClass);
    }

    /**
     * Executes a GET request asynchronously with a custom response body handler and push promise handler.
     * The push promise handler is used for HTTP/2 server push, which allows the server to send
     * additional resources before the client requests them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PushPromiseHandler<String> pushHandler = (initiatingRequest, pushPromiseRequest, acceptor) -> {
     *     acceptor.apply(BodyHandlers.ofString());
     * };
     *
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/page")
     *         .asyncGet(BodyHandlers.ofString(), pushHandler);
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @param pushPromiseHandler the handler for processing HTTP/2 server push promises
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} or {@code pushPromiseHandler} is {@code null}, or the request URL (with any
     *         configured query) is not a valid {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.PushPromiseHandler
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncGet(final HttpResponse.BodyHandler<T> responseBodyHandler,
            final PushPromiseHandler<T> pushPromiseHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        N.checkArgNotNull(pushPromiseHandler, cs.pushPromiseHandler);

        return asyncExecute(HttpMethod.GET, responseBodyHandler, pushPromiseHandler);
    }

    /**
     * Executes a POST request asynchronously and returns a CompletableFuture with a String body response.
     * The request executes in the background, allowing the calling thread to continue processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User newUser = new User("John", "Doe");
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users")
     *         .jsonBody(newUser)
     *         .asyncPost();
     *
     * future.thenAccept(response -> {
     *     System.out.println("Created user: " + response.body());
     * });
     * }</pre>
     *
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public CompletableFuture<HttpResponse<String>> asyncPost() throws IllegalArgumentException {
        return asyncPost(createStringResponseBodyHandler(HttpMethod.POST));
    }

    /**
     * Executes a POST request asynchronously with a custom response body handler.
     * This allows you to control how the response body is processed while the request executes
     * in the background.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ReportRequest reportRequest = new ReportRequest("monthly");
     * CompletableFuture<HttpResponse<Path>> future =
     *     HttpRequest.url("http://localhost:18080/report")
     *         .jsonBody(reportRequest)
     *         .asyncPost(BodyHandlers.ofFile(Paths.get("report.pdf")));
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncPost(final HttpResponse.BodyHandler<T> responseBodyHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return asyncExecute(HttpMethod.POST, responseBodyHandler);
    }

    /**
     * Executes a POST request asynchronously and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization in the background.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User newUser = new User("John", "Doe");
     * CompletableFuture<User> future =
     *     HttpRequest.url("http://localhost:18080/users")
     *         .jsonBody(newUser)
     *         .asyncPost(User.class);
     *
     * future.thenAccept(createdUser -> {
     *     System.out.println("Created user with ID: " + createdUser.getId());
     * });
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return a CompletableFuture that completes with the deserialized response body (or {@code null} when {@code resultClass} is {@code null},
     *         {@code Void.class}, or {@code void.class}), or exceptionally with {@link HttpResponseException} (surfacing as
     *         {@code CompletionException}/{@code ExecutionException}) for a non-2xx status
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public <T> CompletableFuture<T> asyncPost(final Class<T> resultClass) throws IllegalArgumentException {
        return asyncExecute(HttpMethod.POST, resultClass);
    }

    /**
     * Executes a POST request asynchronously with a custom response body handler and push promise handler.
     * The push promise handler is used for HTTP/2 server push, which allows the server to send
     * additional resources before the client requests them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PushPromiseHandler<String> pushHandler = (initiatingRequest, pushPromiseRequest, acceptor) -> {
     *     acceptor.apply(BodyHandlers.ofString());
     * };
     *
     * User data = new User("John", "Doe");
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/submit")
     *         .jsonBody(data)
     *         .asyncPost(BodyHandlers.ofString(), pushHandler);
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @param pushPromiseHandler the handler for processing HTTP/2 server push promises
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} or {@code pushPromiseHandler} is {@code null}, or the request URL (with any
     *         configured query) is not a valid {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.PushPromiseHandler
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncPost(final HttpResponse.BodyHandler<T> responseBodyHandler,
            final PushPromiseHandler<T> pushPromiseHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        N.checkArgNotNull(pushPromiseHandler, cs.pushPromiseHandler);

        return asyncExecute(HttpMethod.POST, responseBodyHandler, pushPromiseHandler);
    }

    /**
     * Executes a PUT request asynchronously and returns a CompletableFuture with a String body response.
     * The request executes in the background, allowing the calling thread to continue processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User updatedUser = new User("John", "Smith");
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updatedUser)
     *         .asyncPut();
     * }</pre>
     *
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public CompletableFuture<HttpResponse<String>> asyncPut() throws IllegalArgumentException {
        return asyncPut(createStringResponseBodyHandler(HttpMethod.PUT));
    }

    /**
     * Executes a PUT request asynchronously with a custom response body handler.
     * This allows you to control how the response body is processed while the request executes
     * in the background.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User updatedUser = new User("John", "Smith");
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updatedUser)
     *         .asyncPut(BodyHandlers.ofString());
     *
     * future.thenAccept(response -> {
     *     System.out.println("Updated: " + response.body());
     * });
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncPut(final HttpResponse.BodyHandler<T> responseBodyHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return asyncExecute(HttpMethod.PUT, responseBodyHandler);
    }

    /**
     * Executes a PUT request asynchronously and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization in the background.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * User updatedUser = new User("John", "Smith");
     * CompletableFuture<User> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updatedUser)
     *         .asyncPut(User.class);
     *
     * future.thenAccept(user -> {
     *     System.out.println("Updated user: " + user.getName());
     * });
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return a CompletableFuture that completes with the deserialized response body (or {@code null} when {@code resultClass} is {@code null},
     *         {@code Void.class}, or {@code void.class}), or exceptionally with {@link HttpResponseException} (surfacing as
     *         {@code CompletionException}/{@code ExecutionException}) for a non-2xx status
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public <T> CompletableFuture<T> asyncPut(final Class<T> resultClass) throws IllegalArgumentException {
        return asyncExecute(HttpMethod.PUT, resultClass);
    }

    /**
     * Executes a PUT request asynchronously with a custom response body handler and push promise handler.
     * The push promise handler is used for HTTP/2 server push, which allows the server to send
     * additional resources before the client requests them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PushPromiseHandler<String> pushHandler = (initiatingRequest, pushPromiseRequest, acceptor) -> {
     *     acceptor.apply(BodyHandlers.ofString());
     * };
     *
     * User updatedUser = new User("John", "Smith");
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updatedUser)
     *         .asyncPut(BodyHandlers.ofString(), pushHandler);
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @param pushPromiseHandler the handler for processing HTTP/2 server push promises
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} or {@code pushPromiseHandler} is {@code null}, or the request URL (with any
     *         configured query) is not a valid {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.PushPromiseHandler
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncPut(final HttpResponse.BodyHandler<T> responseBodyHandler,
            final PushPromiseHandler<T> pushPromiseHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        N.checkArgNotNull(pushPromiseHandler, cs.pushPromiseHandler);

        return asyncExecute(HttpMethod.PUT, responseBodyHandler, pushPromiseHandler);
    }

    /**
     * Executes a PATCH request asynchronously and returns a CompletableFuture with a String body response.
     * The request executes in the background, allowing the calling thread to continue processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> updates = new HashMap<>();
     * updates.put("email", "newemail@example.com");
     *
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updates)
     *         .asyncPatch();
     *
     * future.thenAccept(response -> {
     *     System.out.println("Patched: " + response.body());
     * });
     * }</pre>
     *
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public CompletableFuture<HttpResponse<String>> asyncPatch() throws IllegalArgumentException {
        return asyncPatch(createStringResponseBodyHandler(HttpMethod.PATCH));
    }

    /**
     * Executes a PATCH request asynchronously with a custom response body handler.
     * This allows you to control how the response body is processed while the request executes
     * in the background.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> updates = new HashMap<>();
     * updates.put("status", "active");
     *
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updates)
     *         .asyncPatch(BodyHandlers.ofString());
     *
     * future.thenAccept(response -> {
     *     System.out.println("Response: " + response.body());
     * });
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncPatch(final HttpResponse.BodyHandler<T> responseBodyHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return asyncExecute(HttpMethod.PATCH, responseBodyHandler);
    }

    /**
     * Executes a PATCH request asynchronously and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization in the background.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> updates = new HashMap<>();
     * updates.put("email", "newemail@example.com");
     *
     * CompletableFuture<User> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updates)
     *         .asyncPatch(User.class);
     *
     * future.thenAccept(user -> {
     *     System.out.println("Updated user: " + user.getEmail());
     * });
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return a CompletableFuture that completes with the deserialized response body (or {@code null} when {@code resultClass} is {@code null},
     *         {@code Void.class}, or {@code void.class}), or exceptionally with {@link HttpResponseException} (surfacing as
     *         {@code CompletionException}/{@code ExecutionException}) for a non-2xx status
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public <T> CompletableFuture<T> asyncPatch(final Class<T> resultClass) throws IllegalArgumentException {
        return asyncExecute(HttpMethod.PATCH, resultClass);
    }

    /**
     * Executes a PATCH request asynchronously with a custom response body handler and push promise handler.
     * The push promise handler is used for HTTP/2 server push, which allows the server to send
     * additional resources before the client requests them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PushPromiseHandler<String> pushHandler = (initiatingRequest, pushPromiseRequest, acceptor) -> {
     *     acceptor.apply(BodyHandlers.ofString());
     * };
     *
     * Map<String, Object> updates = Map.of("status", "active");
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .jsonBody(updates)
     *         .asyncPatch(BodyHandlers.ofString(), pushHandler);
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @param pushPromiseHandler the handler for processing HTTP/2 server push promises
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} or {@code pushPromiseHandler} is {@code null}, or the request URL (with any
     *         configured query) is not a valid {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.PushPromiseHandler
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncPatch(final HttpResponse.BodyHandler<T> responseBodyHandler,
            final PushPromiseHandler<T> pushPromiseHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        N.checkArgNotNull(pushPromiseHandler, cs.pushPromiseHandler);

        return asyncExecute(HttpMethod.PATCH, responseBodyHandler, pushPromiseHandler);
    }

    /**
     * Executes a DELETE request asynchronously and returns a CompletableFuture with a String body response.
     * The request executes in the background, allowing the calling thread to continue processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .asyncDelete();
     *
     * future.thenAccept(response -> {
     *     System.out.println("Deleted with status: " + response.statusCode());
     * });
     * }</pre>
     *
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public CompletableFuture<HttpResponse<String>> asyncDelete() throws IllegalArgumentException {
        return asyncDelete(createStringResponseBodyHandler(HttpMethod.DELETE));
    }

    /**
     * Executes a DELETE request asynchronously with a custom response body handler.
     * This allows you to control how the response body is processed while the request executes
     * in the background.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<HttpResponse<Void>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .asyncDelete(BodyHandlers.discarding());
     *
     * future.thenAccept(response -> {
     *     System.out.println("Deleted with status: " + response.statusCode());
     * });
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncDelete(final HttpResponse.BodyHandler<T> responseBodyHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        return asyncExecute(HttpMethod.DELETE, responseBodyHandler);
    }

    /**
     * Executes a DELETE request asynchronously and returns the response body deserialized to the specified type.
     * This method automatically handles JSON/XML deserialization in the background.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<DeleteResponse> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .asyncDelete(DeleteResponse.class);
     *
     * future.thenAccept(result -> {
     *     System.out.println("Delete result: " + result.getMessage());
     * });
     * }</pre>
     *
     * @param <T> the type of the result
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return a CompletableFuture that completes with the deserialized response body (or {@code null} when {@code resultClass} is {@code null},
     *         {@code Void.class}, or {@code void.class}), or exceptionally with {@link HttpResponseException} (surfacing as
     *         {@code CompletionException}/{@code ExecutionException}) for a non-2xx status
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public <T> CompletableFuture<T> asyncDelete(final Class<T> resultClass) throws IllegalArgumentException {
        return asyncExecute(HttpMethod.DELETE, resultClass);
    }

    /**
     * Executes a DELETE request asynchronously with a custom response body handler and push promise handler.
     * The push promise handler is used for HTTP/2 server push, which allows the server to send
     * additional resources before the client requests them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PushPromiseHandler<String> pushHandler = (initiatingRequest, pushPromiseRequest, acceptor) -> {
     *     acceptor.apply(BodyHandlers.ofString());
     * };
     *
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .asyncDelete(BodyHandlers.ofString(), pushHandler);
     * }</pre>
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @param pushPromiseHandler the handler for processing HTTP/2 server push promises
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} or {@code pushPromiseHandler} is {@code null}, or the request URL (with any
     *         configured query) is not a valid {@code http} or {@code https} URI.
     * @see java.net.http.HttpResponse.PushPromiseHandler
     */
    public <T> CompletableFuture<HttpResponse<T>> asyncDelete(final HttpResponse.BodyHandler<T> responseBodyHandler,
            final PushPromiseHandler<T> pushPromiseHandler) throws IllegalArgumentException {
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        N.checkArgNotNull(pushPromiseHandler, cs.pushPromiseHandler);

        return asyncExecute(HttpMethod.DELETE, responseBodyHandler, pushPromiseHandler);
    }

    /**
     * Executes a HEAD request asynchronously and returns a CompletableFuture with no response body.
     * The request executes in the background, allowing the calling thread to continue processing.
     * HEAD requests are useful for checking if a resource exists or getting metadata without
     * downloading the full response body.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<HttpResponse<Void>> future =
     *     HttpRequest.url("http://localhost:18080/large-file.zip")
     *         .asyncHead();
     *
     * future.thenAccept(response -> {
     *     long size = response.headers().firstValueAsLong("Content-Length").orElse(0);
     *     System.out.println("File size: " + size + " bytes");
     * });
     * }</pre>
     *
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if the request URL (with any configured query) is not a valid {@code http} or {@code https} URI.
     */
    public CompletableFuture<HttpResponse<Void>> asyncHead() throws IllegalArgumentException {
        return asyncHead(BodyHandlers.discarding());
    }

    /**
     * Executes a HEAD request asynchronously with a custom response body handler.
     *
     * @param <T> the response body type
     * @param responseBodyHandler the handler for processing the response body
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code responseBodyHandler} is {@code null}, or the request URL (with any configured query) is not a valid
     *         {@code http} or {@code https} URI.
     */
    <T> CompletableFuture<HttpResponse<T>> asyncHead(final HttpResponse.BodyHandler<T> responseBodyHandler) throws IllegalArgumentException {
        return asyncExecute(HttpMethod.HEAD, responseBodyHandler);
    }

    /**
     * Executes an HTTP request asynchronously with the specified method and returns a CompletableFuture with a String body response.
     * This is a generic async execution method that allows you to specify any HTTP method dynamically.
     * The request executes in the background, allowing the calling thread to continue processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/data")
     *         .asyncExecute(HttpMethod.GET);
     *
     * future.thenAccept(response -> {
     *     System.out.println("Response: " + response.body());
     * });
     * }</pre>
     *
     * @param httpMethod the HTTP method to use (GET, POST, PUT, PATCH, DELETE, HEAD)
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, the request URL (with any configured query) is not a valid {@code http}
     *         or {@code https} URI, or {@code httpMethod} is {@link HttpMethod#CONNECT}, which the JDK client rejects.
     */
    @Beta
    public CompletableFuture<HttpResponse<String>> asyncExecute(final HttpMethod httpMethod) throws IllegalArgumentException {
        return asyncExecute(httpMethod, createStringResponseBodyHandler(httpMethod));
    }

    /**
     * Executes an HTTP request asynchronously with the specified method and custom response body handler.
     * This is a generic async execution method that provides full control over both the HTTP method
     * and how the response is processed. The request executes in the background.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<HttpResponse<byte[]>> future =
     *     HttpRequest.url("http://localhost:18080/image")
     *         .asyncExecute(HttpMethod.GET, BodyHandlers.ofByteArray());
     *
     * future.thenAccept(response -> {
     *     System.out.println("Downloaded " + response.body().length + " bytes");
     * });
     * }</pre>
     *
     * @param <T> the response body type
     * @param httpMethod the HTTP method to use (GET, POST, PUT, PATCH, DELETE, HEAD)
     * @param responseBodyHandler the handler for processing the response body
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code httpMethod} or {@code responseBodyHandler} is {@code null}, the request URL (with any configured
     *         query) is not a valid {@code http} or {@code https} URI, or {@code httpMethod} is {@link HttpMethod#CONNECT}, which the JDK client
     *         rejects.
     * @see java.net.http.HttpResponse.BodyHandlers
     */
    @Beta
    public <T> CompletableFuture<HttpResponse<T>> asyncExecute(final HttpMethod httpMethod, final HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IllegalArgumentException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);

        final HttpClient httpClientToUse = checkUrlAndHttpClient();
        final ClientCleanup clientCleanup = new ClientCleanup(httpClientToUse, closeHttpClientAfterExecution && !isSharedClient(httpClientToUse));

        try {
            final java.net.http.HttpRequest builtRequest = requestBuilder.method(httpMethod.name(), checkBodyPublisher()).build();
            if (responseBodyHandler instanceof StringResponseBodyHandler stringHandler && stringHandler.fallbackCharset == null) {
                stringHandler.fallbackCharset = HttpUtil.getCharset(builtRequest.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null));
            }
            return observeAsyncExecution(httpClientToUse.sendAsync(builtRequest, responseBodyHandler), response -> {
                checkStringBodyDecoding(response, responseBodyHandler);
                return prepareResponseForClientCleanup(response, clientCleanup);
            }, clientCleanup);
        } catch (final RuntimeException | Error e) {
            clientCleanup.preservePrimary(e);
            throw e;
        }
    }

    /**
     * Executes an HTTP request asynchronously with the specified method and returns the response body deserialized to the specified type.
     * This is a generic async execution method that automatically handles JSON/XML deserialization in the background.
     * An exception is thrown if the response status code indicates an error (not 2xx).
     *
     * <p>A structured (JSON, XML or Kryo) body is parsed while it is still arriving, on the default asynchronous executor of
     * {@link CompletableFuture} (normally {@link java.util.concurrent.ForkJoinPool#commonPool()}), so a slow response keeps one
     * of that pool's threads reading for the length of its transfer. The JDK's response stream waits through managed blocking,
     * which lets the common pool add compensating workers instead of starving other tasks. {@code String}, {@code byte[]} and
     * results without a structured content format are received completely before they are converted.
     * Note for XML: parsing from the arriving stream stops at the end of the root element and does not reject content after it
     * (a second root element or trailing text), so such a malformed body is read as its first root element.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CompletableFuture<User> future =
     *     HttpRequest.url("http://localhost:18080/users/123")
     *         .asyncExecute(HttpMethod.GET, User.class);
     *
     * future.thenAccept(user -> {
     *     System.out.println("User: " + user.getName());
     * });
     * }</pre>
     *
     * @param <T> the type of the result
     * @param httpMethod the HTTP method to use (GET, POST, PUT, PATCH, DELETE, HEAD)
     * @param resultClass the class of the result type to deserialize the response body into (may be {@code null}, {@code Void.class}, or
     *        {@code void.class} to discard the response body)
     * @return a CompletableFuture that completes with the deserialized response body (or {@code null} when {@code resultClass} is {@code null},
     *         {@code Void.class}, or {@code void.class}), or exceptionally with {@link HttpResponseException} (surfacing as
     *         {@code CompletionException}/{@code ExecutionException}) for a non-2xx status
     * @throws IllegalArgumentException if {@code httpMethod} is {@code null}, the request URL (with any configured query) is not a valid {@code http}
     *         or {@code https} URI, or {@code httpMethod} is {@link HttpMethod#CONNECT}, which the JDK client rejects.
     */
    @Beta
    public <T> CompletableFuture<T> asyncExecute(final HttpMethod httpMethod, final Class<T> resultClass) throws IllegalArgumentException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);

        final HttpClient httpClientToUse = checkUrlAndHttpClient();
        final ClientCleanup clientCleanup = new ClientCleanup(httpClientToUse, closeHttpClientAfterExecution && !isSharedClient(httpClientToUse));

        try {
            final java.net.http.HttpRequest builtRequest = requestBuilder.method(httpMethod.name(), checkBodyPublisher()).build();
            final String reqContentType = requestContentType != null ? requestContentType
                    : builtRequest.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null);
            final BodyHandler<?> responseBodyHandler = createResponseBodyHandler(resultClass, reqContentType);
            // Typed errors are streamed and read only to a bounded prefix. Move their conversion
            // off the client's I/O executor, which may have only one thread needed to deliver bytes.
            return observeAsyncExecution(httpClientToUse.sendAsync(builtRequest, responseBodyHandler),
                    response -> getBody(prepareResponseForClientCleanup(response, clientCleanup), resultClass, reqContentType), clientCleanup, true);
        } catch (final RuntimeException | Error e) {
            clientCleanup.preservePrimary(e);
            throw e;
        }
    }

    /**
     * Executes an HTTP request asynchronously with the specified method, custom response body handler, and push promise handler.
     * The push promise handler is used for HTTP/2 server push, which allows the server to send
     * additional resources before the client requests them. This is a generic async execution method
     * that provides full control over all aspects of the request and response processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PushPromiseHandler<String> pushHandler = (initiatingRequest, pushPromiseRequest, acceptor) -> {
     *     System.out.println("Server push for: " + pushPromiseRequest.uri());
     *     acceptor.apply(BodyHandlers.ofString());
     * };
     *
     * CompletableFuture<HttpResponse<String>> future =
     *     HttpRequest.url("http://localhost:18080/page")
     *         .asyncExecute(HttpMethod.GET, BodyHandlers.ofString(), pushHandler);
     * }</pre>
     *
     * @param <T> the response body type
     * @param httpMethod the HTTP method to use (GET, POST, PUT, PATCH, DELETE, HEAD)
     * @param responseBodyHandler the handler for processing the response body
     * @param pushPromiseHandler the handler for processing HTTP/2 server push promises
     * @return a CompletableFuture that will complete with the HTTP response
     * @throws IllegalArgumentException if {@code httpMethod}, {@code responseBodyHandler} or {@code pushPromiseHandler} is {@code null}, the request
     *         URL (with any configured query) is not a valid {@code http} or {@code https} URI, or {@code httpMethod} is {@link HttpMethod#CONNECT},
     *         which the JDK client rejects.
     * @see java.net.http.HttpResponse.PushPromiseHandler
     */
    @Beta
    public <T> CompletableFuture<HttpResponse<T>> asyncExecute(final HttpMethod httpMethod, final HttpResponse.BodyHandler<T> responseBodyHandler,
            final PushPromiseHandler<T> pushPromiseHandler) throws IllegalArgumentException {
        N.checkArgNotNull(httpMethod, cs.httpMethod);
        N.checkArgNotNull(responseBodyHandler, cs.responseBodyHandler);
        N.checkArgNotNull(pushPromiseHandler, cs.pushPromiseHandler);

        final HttpClient httpClientToUse = checkUrlAndHttpClient();
        final ClientCleanup clientCleanup = new ClientCleanup(httpClientToUse, closeHttpClientAfterExecution && !isSharedClient(httpClientToUse), true);

        try {
            // Accepted HTTP/2 push promises may outlive the main response; orderly non-blocking shutdown()
            // avoids deadlocking in HttpClient.close() before the caller can observe or consume pushed streams.
            return observeAsyncExecution(
                    httpClientToUse.sendAsync(requestBuilder.method(httpMethod.name(), checkBodyPublisher()).build(), responseBodyHandler, pushPromiseHandler),
                    response -> {
                        clientCleanup.shutdownStreaming(response.body());
                        return response;
                    }, clientCleanup);
        } catch (final RuntimeException | Error e) {
            clientCleanup.preservePrimary(e);
            throw e;
        }
    }

    private <S, T> CompletableFuture<T> observeAsyncExecution(final CompletableFuture<S> upstream, final Function<? super S, ? extends T> resultMapper,
            final ClientCleanup clientCleanup) {
        return observeAsyncExecution(upstream, resultMapper, clientCleanup, false);
    }

    private <S, T> CompletableFuture<T> observeAsyncExecution(final CompletableFuture<S> upstream, final Function<? super S, ? extends T> resultMapper,
            final ClientCleanup clientCleanup, final boolean asyncMapping) {
        final CompletableFuture<T> result = new CompletableFuture<>();

        // This observer is deliberately not exposed to callers. Cancelling the public result
        // therefore cannot detach cleanup from the request that is still running upstream.
        final BiConsumer<S, Throwable> completion = (upstreamResult, upstreamFailure) -> {
            if (upstreamFailure != null) {
                clientCleanup.preservePrimaryAsync(upstreamFailure);
                result.completeExceptionally(upstreamFailure);
                return;
            }

            final T mappedResult;

            try {
                mappedResult = resultMapper.apply(upstreamResult);
            } catch (final Throwable e) {
                clientCleanup.preservePrimaryAsync(e);
                result.completeExceptionally(e);
                return;
            }

            if (!result.complete(mappedResult)) {
                closeOrphanedAsyncResult(mappedResult);
            }
        };

        if (asyncMapping) {
            // Dispatch the consuming observer itself: an intermediate async stage could finish
            // before registration and let a subsequent synchronous observer block the caller.
            upstream.whenCompleteAsync(completion);
        } else {
            upstream.whenComplete(completion);
        }

        return result;
    }

    @SuppressWarnings("unused")
    private static void closeOrphanedAsyncResult(final Object result) {
        try {
            final Object body = result instanceof HttpResponse<?> response ? response.body() : result;

            if (body instanceof InputStream inputStream) {
                inputStream.close();
            } else if (body instanceof BaseStream<?, ?> stream) {
                stream.close();
            } else if (body instanceof Flow.Publisher<?> publisher) {
                // No recipient can subscribe after failed delivery. Cancel without requesting bytes.
                publisher.subscribe(new Flow.Subscriber<Object>() {
                    @Override
                    public void onSubscribe(final Flow.Subscription subscription) {
                        subscription.cancel();
                    }

                    @Override
                    public void onNext(final Object item) {
                        // No demand is issued.
                    }

                    @Override
                    public void onError(final Throwable failure) {
                        // The public result already has its outcome.
                    }

                    @Override
                    public void onComplete() {
                        // Nothing remains to release.
                    }
                });
            }
        } catch (final Exception | Error e) {
            // Delivery failed or the public result already has an outcome; cleanup must not replace
            // that outcome. CleanupInputStream still releases its client in this path.
        }
    }

    // Static so async callbacks and CleanupInputStream never pin HttpRequest.this (and its BodyPublisher).
    private static final class ClientCleanup {
        private final HttpClient httpClientUsed;
        private final boolean ownedClient;
        private final boolean nonBlockingAsyncCleanup;
        private final AtomicBoolean claimed = new AtomicBoolean();

        private ClientCleanup(final HttpClient httpClientUsed, final boolean ownedClient) {
            this(httpClientUsed, ownedClient, false);
        }

        private ClientCleanup(final HttpClient httpClientUsed, final boolean ownedClient, final boolean nonBlockingAsyncCleanup) {
            this.httpClientUsed = httpClientUsed;
            this.ownedClient = ownedClient;
            this.nonBlockingAsyncCleanup = nonBlockingAsyncCleanup;
        }

        private void bestEffort() {
            if (claimed.compareAndSet(false, true)) {
                doAfterExecution(httpClientUsed, ownedClient);
            }
        }

        private void preservePrimary(final Throwable primary) {
            if (claimed.compareAndSet(false, true)) {
                doAfterExecutionPreservingPrimary(httpClientUsed, ownedClient, primary);
            }
        }

        private void preservePrimaryAsync(final Throwable primary) {
            if (nonBlockingAsyncCleanup) {
                if (claimed.compareAndSet(false, true) && ownedClient) {
                    try {
                        httpClientUsed.shutdown();
                    } catch (final RuntimeException | Error cleanupFailure) {
                        if (cleanupFailure != primary) {
                            primary.addSuppressed(cleanupFailure);
                        }
                    }
                }
            } else {
                preservePrimary(primary);
            }
        }

        private void propagateUnchecked() {
            if (claimed.compareAndSet(false, true)) {
                doAfterExecutionPropagatingUnchecked(httpClientUsed, ownedClient);
            }
        }

        private void shutdownStreaming(final Object body) {
            if (claimed.compareAndSet(false, true)) {
                shutdownStreamingClient(httpClientUsed, ownedClient, body);
            }
        }
    }

    private static <T> HttpResponse<T> prepareResponseForClientCleanup(final HttpResponse<T> response, final T responseBody, final HttpClient httpClientUsed,
            final boolean ownedClient) {
        // An InputStream body is always wrapped, as in r148 (pinned by HttpCleanupPerformance20261008Test); for a
        // caller-owned client the wrapper's cleanup does nothing. Only the non-stream work is skipped for such a client.
        if (responseBody instanceof InputStream inputStream) {
            @SuppressWarnings("unchecked")
            final T body = (T) new CleanupInputStream(inputStream,
                    inputStream instanceof ParsedBodyInputStream ? () -> doAfterExecution(httpClientUsed, ownedClient)
                            : () -> doAfterExecutionPropagatingUnchecked(httpClientUsed, ownedClient));

            return new DelegatingHttpResponse<>(response, body);
        }

        if (!ownedClient) {
            return response;
        }

        if (responseBody instanceof BaseStream<?, ?> || responseBody instanceof Flow.Publisher<?>) {
            shutdownStreamingClient(httpClientUsed, true, responseBody);
        } else {
            doAfterExecution(httpClientUsed, true);
        }
        return response;
    }

    private static <T> HttpResponse<T> prepareResponseForClientCleanup(final HttpResponse<T> response, final ClientCleanup clientCleanup) {
        final T responseBody = response.body();

        if (responseBody instanceof InputStream inputStream) {
            @SuppressWarnings("unchecked")
            final T body = (T) new CleanupInputStream(inputStream,
                    inputStream instanceof ParsedBodyInputStream ? clientCleanup::bestEffort : clientCleanup::propagateUnchecked);

            return new DelegatingHttpResponse<>(response, body);
        }

        if (!clientCleanup.ownedClient) {
            return response;
        }

        if (responseBody instanceof BaseStream<?, ?> || responseBody instanceof Flow.Publisher<?>) {
            clientCleanup.shutdownStreaming(responseBody);
        } else {
            clientCleanup.bestEffort();
        }
        return response;
    }

    private static final class DelegatingHttpResponse<T> implements HttpResponse<T> {
        private final HttpResponse<T> response;
        private final T body;

        private DelegatingHttpResponse(final HttpResponse<T> response, final T body) {
            this.response = response;
            this.body = body;
        }

        @Override
        public int statusCode() {
            return response.statusCode();
        }

        @Override
        public java.net.http.HttpRequest request() {
            return response.request();
        }

        @Override
        public Optional<HttpResponse<T>> previousResponse() {
            return response.previousResponse();
        }

        @Override
        public java.net.http.HttpHeaders headers() {
            return response.headers();
        }

        @Override
        public T body() {
            return body;
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return response.sslSession();
        }

        @Override
        public URI uri() {
            return response.uri();
        }

        @Override
        public HttpClient.Version version() {
            return response.version();
        }
    }

    private static final class CleanupInputStream extends InputStream {
        private final InputStream inputStream;
        private Runnable cleanup;
        private final AtomicBoolean closed = new AtomicBoolean();

        private CleanupInputStream(final InputStream inputStream, final Runnable cleanup) {
            this.inputStream = inputStream;
            this.cleanup = cleanup;
        }

        @Override
        public int read() throws IOException {
            return inputStream.read();
        }

        @Override
        public int read(final byte[] b) throws IOException {
            return inputStream.read(b);
        }

        @Override
        public int read(final byte[] b, final int off, final int length) throws IOException {
            return inputStream.read(b, off, length);
        }

        @Override
        public long skip(final long n) throws IOException {
            return inputStream.skip(n);
        }

        @Override
        public int available() throws IOException {
            return inputStream.available();
        }

        @Override
        public void close() throws IOException {
            if (!closed.compareAndSet(false, true)) {
                return;
            }

            // The callback can capture the request and its upload body. Only the winning close
            // needs it, including when either close step fails.
            final Runnable cleanupAction = cleanup;
            cleanup = null;

            try {
                inputStream.close();
            } catch (final IOException | RuntimeException | Error e) {
                try {
                    cleanupAction.run();
                } catch (final RuntimeException | Error cleanupFailure) {
                    if (cleanupFailure != e) {
                        e.addSuppressed(cleanupFailure);
                    }
                }

                throw e;
            }

            cleanupAction.run();
        }

        @Override
        public synchronized void mark(final int readlimit) {
            inputStream.mark(readlimit);
        }

        @Override
        public synchronized void reset() throws IOException {
            inputStream.reset();
        }

        @Override
        public boolean markSupported() {
            return inputStream.markSupported();
        }
    }

    private BodyPublisher checkBodyPublisher() {
        return bodyPublisher == null ? BodyPublishers.noBody() : bodyPublisher;
    }

    @SuppressWarnings("unused")
    private BodyHandler<Object> createResponseBodyHandler(final Class<?> resultClass) {
        return createResponseBodyHandler(resultClass, requestContentType);
    }

    private BodyHandler<Object> createResponseBodyHandler(final Class<?> resultClass, final String reqContentType) {
        final ContentFormat reqFormat = HttpUtil.getContentFormat(reqContentType, null);
        return responseInfo -> {
            final BodySubscriber<?> subscriber;
            if (!HttpUtil.isSuccessfulResponseCode(responseInfo.statusCode())) {
                // Select this before the result type: even Void errors need bounded diagnostics,
                // and buffering compressed errors first would leave their memory use unbounded.
                subscriber = BodySubscribers.ofInputStream();
            } else if (resultClass == null || resultClass.equals(Void.class) || resultClass.equals(void.class)) {
                subscriber = BodySubscribers.discarding();
            } else if (resultClass.isAssignableFrom(InputStream.class)) { // Intentional support for supertypes of InputStream.
                subscriber = BodySubscribers.ofInputStream();
            } else {
                final ContentFormat format = resolveResponseContentFormat(responseInfo.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null),
                        getContentEncodingHeader(responseInfo.headers()), reqFormat);
                // Parsers can consume a bounded-buffer Reader directly. Explicit text/byte results and
                // conversions without a known structured format still need the complete value.
                // XML is streamed too (lower memory) although its Reader parse, unlike the String parse, does not reject
                // content after the root element (a second root, trailing text): the first root is read.
                subscriber = !String.class.equals(resultClass) && !byte[].class.equals(resultClass) && format != null && format != ContentFormat.NONE
                        && format != ContentFormat.FORM_URL_ENCODED ? BodySubscribers.mapping(BodySubscribers.ofInputStream(), ParsedBodyInputStream::new)
                                : BodySubscribers.ofByteArray();
            }
            // Only adapt the subscriber's type here; blocking body reads must happen after delivery.
            return BodySubscribers.mapping(subscriber, body -> body);
        };
    }

    private static String getContentEncodingHeader(final java.net.http.HttpHeaders headers) {
        final List<String> values = headers.allValues(HttpHeaders.Names.CONTENT_ENCODING);

        if (values.isEmpty()) {
            return null;
        }

        return values.size() == 1 ? values.get(0) : Strings.join(values, ", ");
    }

    // ContentFormat.KRYO carries "kryo" as its contentEncoding() even though it is a serialization
    // format rather than a compression coding; exclude it from compression/decompression predicates.
    private static boolean isCompressedFormat(final ContentFormat format) {
        return format != null && format != ContentFormat.KRYO && Strings.isNotEmpty(HttpUtil.getContentEncoding(format));
    }

    private static ContentFormat resolveDecompressionFormat(final String respContentEncoding) {
        if (Strings.isEmpty(respContentEncoding)) {
            return ContentFormat.NONE;
        }

        final ContentFormat format = HttpUtil.getContentFormat(null, respContentEncoding);
        return isCompressedFormat(format) ? format : ContentFormat.NONE;
    }

    private static ContentFormat resolveResponseContentFormat(final String respContentType, final String respContentEncoding,
            final ContentFormat requestContentFormat) {
        // Fix (review 2026-11-26): ContentFormat.KRYO declares an empty contentType(), so a Content-Type-less reply to
        // an application/kryo request resolved to NONE and its Kryo bytes were parsed as JSON. Fall back to the
        // request's "application/kryo" media type, as HttpUtil.getResponseContentFormat (HttpClient) and OkHttpRequest do.
        final boolean kryoFallback = Strings.isEmpty(respContentType) && requestContentFormat == ContentFormat.KRYO;
        final String fallbackContentType = kryoFallback ? HttpHeaders.Values.APPLICATION_KRYO
                : Strings.isEmpty(respContentType) && requestContentFormat != null ? requestContentFormat.contentType() : respContentType;
        final ContentFormat format = HttpUtil.getContentFormat(fallbackContentType, respContentEncoding);

        if (format == ContentFormat.NONE && Strings.isNotEmpty(respContentEncoding)) {
            final ContentFormat encodingFormat = resolveDecompressionFormat(respContentEncoding);
            if (isCompressedFormat(encodingFormat)) {
                // When the response declared a media type that has no compressed ContentFormat variant
                // (e.g. FORM_URL_ENCODED or KRYO with gzip), retain the media type for deserialization while
                // callers decompress via resolveDecompressionFormat(respContentEncoding). When Content-Type
                // was omitted, fall back to the encoding-only format (matching existing JSON fallback), except
                // for a Kryo request, whose media type is retained as above.
                if (Strings.isNotEmpty(respContentType) || kryoFallback) {
                    final ContentFormat mediaFormat = HttpUtil.getContentFormat(fallbackContentType, null);
                    return mediaFormat != ContentFormat.NONE ? mediaFormat : encodingFormat;
                }
                return encodingFormat;
            }
        }

        return format;
    }

    // Marks a stream consumed internally, whose client cleanup retains the buffered-result policy.
    private static final class ParsedBodyInputStream extends FilterInputStream {
        private ParsedBodyInputStream(final InputStream input) {
            super(input);
        }
    }

    /**
     * Creates a String handler that decompresses the response before decoding with its declared charset.
     * The JDK's {@link BodyHandlers#ofString()} handles the charset but does not decompress the body.
     *
     * @param httpMethod the request method, used to identify responses that cannot carry content
     * @return a body handler that decompresses the response body and decodes it with the charset
     *         declared by the response {@code Content-Type} (falling back to the request charset, or UTF-8)
     */
    private BodyHandler<String> createStringResponseBodyHandler(final HttpMethod httpMethod) {
        // Decode diagnostics belong to one execution. Never cache this stateful handler across requests.
        return new StringResponseBodyHandler(httpMethod, requestContentType != null ? HttpUtil.getCharset(requestContentType) : null);
    }

    private static final class StringResponseBodyHandler implements BodyHandler<String> {
        private final HttpMethod method;
        private volatile Charset fallbackCharset;
        // Publishing a failure also publishes its raw prefix and charset to synchronous/async response checks.
        private volatile RuntimeException decodingFailure;
        private byte[] rawBody;
        private Charset charset;

        private StringResponseBodyHandler(final HttpMethod method, final Charset fallbackCharset) {
            this.method = method;
            this.fallbackCharset = fallbackCharset;
        }

        @Override
        public HttpResponse.BodySubscriber<String> apply(final HttpResponse.ResponseInfo responseInfo) {
            final String contentType = responseInfo.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null);
            final String encoding = getContentEncodingHeader(responseInfo.headers());
            final Charset fb = fallbackCharset != null ? fallbackCharset : HttpUtil.DEFAULT_CHARSET;
            final Charset responseCharset = HttpUtil.getCharset(contentType, fb);
            final ContentFormat format = HttpUtil.hasResponseBody(method == null ? null : method.name(), responseInfo.statusCode())
                    ? resolveDecompressionFormat(encoding)
                    : ContentFormat.NONE;
            final boolean error = !HttpUtil.isSuccessfulResponseCode(responseInfo.statusCode());

            return BodySubscribers.mapping(BodySubscribers.ofByteArray(), bytes -> {
                try {
                    return new String(decompress(bytes, format), responseCharset);
                } catch (final RuntimeException failure) {
                    if (!error) {
                        throw failure;
                    }
                    rawBody = Arrays.copyOf(bytes, Math.min(bytes.length, HttpUtil.MAX_ERROR_BODY_SIZE));
                    charset = responseCharset;
                    decodingFailure = failure;
                    // Complete transport first so the exception can retain the actual response URI and headers.
                    // This placeholder is never delivered: checkStringBodyDecoding throws before returning a response.
                    return Strings.EMPTY;
                }
            });
        }
    }

    private static void checkStringBodyDecoding(final HttpResponse<?> response, final BodyHandler<?> handler) {
        if (handler instanceof StringResponseBodyHandler stringHandler && stringHandler.decodingFailure != null) {
            throw new HttpResponseException(response.uri() == null ? null : response.uri().toString(), response.statusCode(), null, response.headers().map(),
                    new String(stringHandler.rawBody, stringHandler.charset), stringHandler.rawBody, stringHandler.decodingFailure);
        }
    }

    private static java.net.http.HttpRequest initialRequest(final HttpResponse<?> httpResponse) {
        HttpResponse<?> cur = httpResponse;
        while (cur.previousResponse().isPresent()) {
            cur = cur.previousResponse().get();
        }
        return cur.request();
    }

    private static <T> T getBody(final HttpResponse<?> httpResponse, final Class<T> resultClass, final String reqContentType) {
        final String contentType = httpResponse.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null);
        final String contentEncoding = getContentEncodingHeader(httpResponse.headers());
        final java.net.http.HttpRequest request = httpResponse.request();
        final java.net.http.HttpRequest initReq = reqContentType != null ? null : initialRequest(httpResponse);
        final String effectiveReqContentType = reqContentType != null ? reqContentType
                : (initReq == null ? null : initReq.headers().firstValue(HttpHeaders.Names.CONTENT_TYPE).orElse(null));
        final ContentFormat reqFormat = HttpUtil.getContentFormat(effectiveReqContentType, null);
        final Charset reqCharset = HttpUtil.getCharset(effectiveReqContentType);
        final boolean hasBody = HttpUtil.hasResponseBody(request == null ? null : request.method(), httpResponse.statusCode());
        final ContentFormat responseContentFormat = hasBody ? resolveResponseContentFormat(contentType, contentEncoding, reqFormat) : ContentFormat.NONE;
        final ContentFormat decompressionFormat = hasBody ? resolveDecompressionFormat(contentEncoding) : ContentFormat.NONE;
        final Charset responseCharset = HttpUtil.getCharset(contentType, reqCharset);

        if (!HttpUtil.isSuccessfulResponseCode(httpResponse.statusCode())) {
            throw readHttpError(httpResponse, decompressionFormat, responseCharset);
        }

        if (resultClass == null || Void.class.equals(resultClass) || void.class.equals(resultClass)) {
            return null; // refer to isOneWayRequest.
        }

        final Object body = httpResponse.body();

        if (body instanceof InputStream stream && !resultClass.isAssignableFrom(InputStream.class)) {
            final InputStream decodedStream = isCompressedFormat(decompressionFormat) ? new LazyDecodingInputStream(stream, decompressionFormat) : stream;
            try (PushbackInputStream input = new PushbackInputStream(decodedStream, 1)) {
                if (responseContentFormat == null || responseContentFormat == ContentFormat.NONE || responseContentFormat == ContentFormat.FORM_URL_ENCODED) {
                    // HEAD/204/205 ignore format headers and retain the original direct String conversion.
                    return convertDecodedBody(IOUtil.readAllBytes(input), responseContentFormat, responseCharset, resultClass);
                }

                final int firstByte = input.read();
                if (firstByte < 0) {
                    // Empty String and empty Reader parsing differ for XML. Peek after decoding so a
                    // compressed empty body also retains the original String-parser default values.
                    // (A non-empty XML body is parsed from the stream below, which reads its first root element and does
                    // not reject content after it.)
                    return convertDecodedBody(N.EMPTY_BYTE_ARRAY, responseContentFormat, responseCharset, resultClass);
                }
                input.unread(firstByte);

                final T result = responseContentFormat == ContentFormat.KRYO ? HttpUtil.getParser(responseContentFormat).deserialize(input, resultClass)
                        : HttpUtil.getParser(responseContentFormat).deserialize(IOUtil.newInputStreamReader(input, responseCharset), resultClass);
                // The former byte-array subscriber consumed the complete response before returning.
                // Drain unread trailing bytes, including compression trailers, without retaining them.
                input.transferTo(OutputStream.nullOutputStream());
                return result;
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        if (body instanceof byte[] rawBytes) {
            return convertDecodedBody(decompress(rawBytes, decompressionFormat), responseContentFormat, responseCharset, resultClass);
        }

        if (body instanceof InputStream stream && isCompressedFormat(decompressionFormat)) {
            // Every other result type is delivered decoded; a stream must be too. Decoding is lazy so
            // the async path still completes at header delivery (GZIPInputStream reads its header
            // eagerly) and a stalled server cannot pin the completion thread.
            return N.convert(new LazyDecodingInputStream(stream, decompressionFormat), resultClass);
        }

        return N.convert(body, resultClass);
    }

    private static <T> T convertDecodedBody(final byte[] bytes, final ContentFormat contentFormat, final Charset charset, final Class<T> resultClass) {
        if (byte[].class.equals(resultClass)) {
            return (T) bytes;
        }

        if (String.class.equals(resultClass)) {
            return (T) new String(bytes, charset);
        }

        if (contentFormat == ContentFormat.KRYO) {
            final var parser = HttpUtil.getParser(contentFormat);
            return bytes.length == 0 ? N.defaultValueOf(resultClass) : parser.deserialize(new ByteArrayInputStream(bytes), resultClass);
        }

        final String text = new String(bytes, charset);
        if (contentFormat == ContentFormat.FORM_URL_ENCODED) {
            return URLEncodedUtil.decode(text, charset, resultClass);
        } else if (contentFormat != null && contentFormat != ContentFormat.NONE) {
            return HttpUtil.getParser(contentFormat).deserialize(text, resultClass);
        }

        return N.convert(text, resultClass);
    }

    /**
     * Removes a response {@code Content-Encoding} from an {@code InputStream} result on its first read or positive skip. The raw
     * stream is the deferred-cleanup stream, so closing this one (directly, or through the decoder, which
     * closes what it wraps) releases an owned client exactly once. If wrapping fails - a corrupt or empty
     * compressed body - the raw stream is closed before the failure propagates.
     */
    private static final class LazyDecodingInputStream extends InputStream {
        private static final InputStream CLOSED_SENTINEL = InputStream.nullInputStream();

        private final InputStream rawStream;
        private final ContentFormat contentFormat;
        private final AtomicBoolean closed = new AtomicBoolean();
        // AtomicReference publishes the initialized decoder safely across threads and coordinates concurrent close()
        // without holding a lock across blocking header reads inside HttpUtil.wrapInputStream.
        private final AtomicReference<InputStream> decodedRef = new AtomicReference<>();

        private LazyDecodingInputStream(final InputStream rawStream, final ContentFormat contentFormat) {
            this.rawStream = rawStream;
            this.contentFormat = contentFormat;
        }

        /**
         * @throws IOException if this stream is closed
         * @throws UncheckedIOException if initializing the response decompressor fails, including an empty or malformed compressed header
         */
        private InputStream decoded() throws IOException, UncheckedIOException {
            ensureOpen();

            final InputStream existing = decodedRef.get();
            if (existing != null) {
                if (existing == CLOSED_SENTINEL) {
                    throw new IOException("Stream closed");
                }
                return existing;
            }

            final InputStream created;
            try {
                created = HttpUtil.wrapInputStream(rawStream, contentFormat);
            } catch (final RuntimeException | Error e) {
                // Nothing was handed out yet, so the raw stream (and its owned client) would leak.
                if (closed.compareAndSet(false, true)) {
                    decodedRef.set(CLOSED_SENTINEL);
                    try {
                        rawStream.close();
                    } catch (final IOException | RuntimeException | Error closeFailure) {
                        if (closeFailure != e) {
                            e.addSuppressed(closeFailure);
                        }
                    }
                }

                throw e;
            }

            if (decodedRef.compareAndSet(null, created)) {
                return created;
            }

            // A concurrent close() won the race; release the newly created decoder (and its native resources).
            // Two threads initializing (reading) at once is NOT supported, like any InputStream: both decoders consume
            // header bytes from the shared raw stream, and closing this loser's decoder may close that raw stream too.
            final InputStream winner = decodedRef.get();
            if (created != rawStream) {
                IOUtil.closeQuietly(created);
            }
            if (winner == CLOSED_SENTINEL || closed.get()) {
                throw new IOException("Stream closed");
            }
            return winner;
        }

        /**
         * Verifies that operations may still use this response stream.
         *
         * @throws IOException if this stream is closed
         */
        private void ensureOpen() throws IOException {
            if (closed.get()) {
                throw new IOException("Stream closed");
            }
        }

        /**
         * @throws IOException if this stream is closed, or if reading decoded response bytes fails
         * @throws UncheckedIOException if initializing the response decompressor fails, including an empty or malformed compressed header
         */
        @Override
        public int read() throws IOException, UncheckedIOException {
            return decoded().read();
        }

        /**
         * @throws NullPointerException if {@code b} is null
         * @throws IndexOutOfBoundsException if {@code off} or {@code length} is negative, or the requested range exceeds {@code b}
         * @throws IOException if this stream is closed, or if reading decoded response bytes fails
         * @throws UncheckedIOException if initializing the response decompressor fails, including an empty or malformed compressed header
         */
        @Override
        public int read(final byte[] b, final int off, final int length) throws IOException, UncheckedIOException {
            Objects.checkFromIndexSize(off, length, b.length);
            ensureOpen();

            // Decoder construction can consume a header and block, so validate/no-op before initializing it.
            if (length == 0) {
                return 0;
            }

            return decoded().read(b, off, length);
        }

        /**
         * @throws IOException if this stream is closed, or if skipping decoded response bytes fails
         * @throws UncheckedIOException if initializing the response decompressor fails, including an empty or malformed compressed header
         */
        @Override
        public long skip(final long n) throws IOException, UncheckedIOException {
            ensureOpen();

            if (n <= 0) {
                return 0;
            }

            return decoded().skip(n);
        }

        /**
         * @throws IOException if this stream is closed, or if querying the decoded response stream fails
         */
        @Override
        public int available() throws IOException, UncheckedIOException {
            ensureOpen();

            // Encoded-byte availability cannot predict decoded bytes; probing must not read a decoder header.
            final InputStream d = decodedRef.get();
            return d == null || d == CLOSED_SENTINEL ? 0 : d.available();
        }

        @Override
        public void close() throws IOException {
            if (!closed.compareAndSet(false, true)) {
                return;
            }

            // The decoder closes the raw stream itself; close whichever one is live, never both.
            final InputStream d = decodedRef.getAndSet(CLOSED_SENTINEL);
            if (d != null && d != CLOSED_SENTINEL) {
                d.close();
            } else {
                rawStream.close();
            }
        }
    }

    @SuppressWarnings("resource")
    private static HttpResponseException readHttpError(final HttpResponse<?> response, final ContentFormat contentFormat, final Charset charset) {
        final Object body = response.body();
        InputStream input = body instanceof InputStream stream ? stream : body instanceof byte[] bytes ? new ByteArrayInputStream(bytes) : null;
        String captured = Strings.EMPTY;
        try {
            if (input != null) {
                // Assignment after construction preserves the raw stream for cleanup if wrapping fails.
                input = HttpUtil.wrapInputStream(input, contentFormat);
                captured = new String(input.readNBytes(HttpUtil.MAX_ERROR_BODY_SIZE), charset);
            }
        } catch (final IOException | RuntimeException e) {
            // A corrupt or unavailable error body must not erase the known status and headers.
        } catch (final Error primary) {
            // Fatal read failures still own the response stream; preserve them while releasing it.
            if (input != null) {
                try {
                    input.close();
                } catch (final IOException | RuntimeException | Error cleanupFailure) {
                    if (cleanupFailure != primary) {
                        primary.addSuppressed(cleanupFailure);
                    }
                }
            }
            throw primary;
        }

        final HttpResponseException failure = new HttpResponseException(response.uri() == null ? null : response.uri().toString(), response.statusCode(), null,
                response.headers().map(), captured);
        if (input != null) {
            try {
                input.close();
            } catch (final IOException | RuntimeException | Error cleanupFailure) {
                // CleanupInputStream closes an owned client too; keep that secondary to the HTTP error.
                failure.addSuppressed(cleanupFailure);
            }
        }
        return failure;
    }

    private static byte[] decompress(final byte[] body, final ContentFormat contentFormat) {
        // Nothing to remove: HttpUtil.wrapInputStream hands back the stream unchanged for non-compressed
        // formats (NONE, JSON, XML, KRYO, ..), so the round trip through a stream would only copy the
        // whole body. Same predicate getBody applies before it decodes an InputStream result.
        if (!isCompressedFormat(contentFormat)) {
            return body;
        }

        final InputStream input = HttpUtil.wrapInputStream(new ByteArrayInputStream(body), contentFormat);

        try {
            return IOUtil.readAllBytes(input);
        } finally {
            IOUtil.close(input);
        }
    }
}
