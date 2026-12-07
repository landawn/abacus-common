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

import java.net.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.net.ssl.SSLSocketFactory;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * Configuration settings for HTTP requests.
 * This class provides a fluent interface for configuring various HTTP request parameters
 * including timeouts, headers, SSL settings, proxy configuration, and content format.
 *
 * <p>{@code HttpSettings} is primarily used with {@link HttpClient} and {@link HttpRequest} to
 * customize request behavior globally on a client instance or per-request (headers and content
 * format helpers can also be inspected when building {@link OkHttpRequest} or
 * {@link com.landawn.abacus.http.v2.HttpRequest}).</p>
 *
 * <p><b>Thread-safety:</b> Instances of this class are mutable and are not thread-safe.
 * Construct or {@link #copy() copy} a dedicated instance per thread, or apply external
 * synchronization if a single instance is shared across threads.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * HttpSettings settings = HttpSettings.create()
 *     .setConnectTimeout(5000)
 *     .setReadTimeout(10000)
 *     .header("Authorization", "Bearer token123")
 *     .header("Accept", "application/json")
 *     .setContentType("application/json")
 *     .useCaches(false);
 *
 * // Use with HttpClient
 * HttpClient client = HttpClient.create("http://localhost:18080",
 *     16, 5000, 10000, settings);
 *
 * // Or use with individual requests
 * String response = client.get(settings);
 * }</pre>
 *
 * @see HttpClient
 * @see HttpRequest
 * @see HttpHeaders
 * @see ContentFormat
 */
@SuppressFBWarnings(value = "AT_NONATOMIC_64BIT_PRIMITIVE", justification = "HttpSettings is a mutable, explicitly non-thread-safe request builder; callers must not race reads and writes")
public final class HttpSettings {

    private long connectTimeout;

    private long readTimeout;

    /** Default applied by {@link #useCaches()} when the flag was never set on this instance. */
    static final boolean DEFAULT_USE_CACHES = false;

    /** Default applied by {@link #doInput()} when the flag was never set on this instance. */
    static final boolean DEFAULT_DO_INPUT = true;

    /** Default applied by {@link #doOutput()} when the flag was never set on this instance. */
    static final boolean DEFAULT_DO_OUTPUT = true;

    /** Default applied by {@link #isOneWayRequest()} when the flag was never set on this instance. */
    static final boolean DEFAULT_ONE_WAY_REQUEST = false;

    /** Request buffering remains the default so the JDK can replay redirects and authentication challenges. */
    static final boolean DEFAULT_STREAM_REQUEST_BODY = false;

    // The connection flags are tri-state: null means "never set on this instance", which is
    // what lets HttpClient layer a per-request HttpSettings on top of the client-level defaults.
    // A plain boolean cannot distinguish an explicitly requested false from "unset", so a request
    // settings object created only to add a header used to silently reset these flags.
    private Boolean useCaches;

    private Boolean doInput;

    private Boolean doOutput;

    private Boolean isOneWayRequest;

    private Boolean streamRequestBody;

    private ContentFormat contentFormat;

    private volatile HttpHeaders headers = null;

    private SSLSocketFactory sslSocketFactory;

    private Proxy proxy;

    /**
     * Creates a new HttpSettings instance with default values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = new HttpSettings();  // all values at their defaults
     * settings.setConnectTimeout(5000);            // connect timeout = 5000 ms
     * settings.useCaches(false);                   // caching disabled (the default)
     * }</pre>
     *
     * @see #create()
     */
    public HttpSettings() { //NOSONAR
    }

    /**
     * Creates a new HttpSettings instance with default values.
     * This is a convenience factory method equivalent to calling the constructor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .setConnectTimeout(5000)
     *     .header("Accept", "application/json");
     * }</pre>
     *
     * @return a new HttpSettings instance
     */
    public static HttpSettings create() {
        return new HttpSettings();
    }

    /**
     * Gets the connection timeout in milliseconds.
     * The connection timeout is the time to wait for a connection to be established.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.getConnectTimeout();                  // returns 0 (not set yet)
     *
     * settings.setConnectTimeout(5000);
     * settings.getConnectTimeout();                  // returns 5000
     * }</pre>
     *
     * @return the connection timeout in milliseconds, or 0 if not set
     * @see #setConnectTimeout(long)
     */
    public long getConnectTimeout() {
        return connectTimeout;
    }

    /**
     * Sets the connection timeout in milliseconds.
     *
     * <p>The connection timeout controls how long the client will wait while attempting
     * to establish a connection to the remote server. This timeout begins when the connection
     * attempt starts and expires if the connection cannot be established within the specified time.</p>
     *
     * <p>If the timeout expires before a connection is established, a {@link java.net.SocketTimeoutException}
     * will be thrown. A timeout of 0 means not set: the client-level connect timeout
     * (default 8000 ms) is used instead. Because {@link java.net.HttpURLConnection} exposes an
     * {@code int}-valued timeout, larger positive values are saturated at
     * {@link Integer#MAX_VALUE} when the connection is configured.</p>
     *
     * <p><b>Important:</b> This setting only applies to {@code HttpClient}, not {@code OkHttpClient}.</p>
     *
     * <p><b>Recommended Values:</b></p>
     * <ul>
     *   <li>Fast network environments: 3000-5000ms (3-5 seconds)</li>
     *   <li>Standard environments: 5000-10000ms (5-10 seconds)</li>
     *   <li>Slow or unreliable networks: 10000-30000ms (10-30 seconds)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Set 5 second connection timeout
     * settings.setConnectTimeout(5000);
     *
     * // Set different timeouts for connection and read operations
     * settings.setConnectTimeout(5000)  // 5s to establish connection
     *         .setReadTimeout(10000);   // 10s to read response
     * }</pre>
     *
     * @param connectTimeout the connection timeout in milliseconds (0 = not set; the client-level default applies)
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if {@code connectTimeout} is negative.
     */
    public HttpSettings setConnectTimeout(final long connectTimeout) throws IllegalArgumentException {
        N.checkArgNotNegative(connectTimeout, cs.connectTimeout);
        this.connectTimeout = connectTimeout;

        return this;
    }

    /**
     * Gets the read timeout in milliseconds.
     * The read timeout is the time to wait for data to be available for reading.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.getReadTimeout();                     // returns 0 (not set yet)
     *
     * settings.setReadTimeout(10000);
     * settings.getReadTimeout();                     // returns 10000
     * }</pre>
     *
     * @return the read timeout in milliseconds, or 0 if not set
     * @see #setReadTimeout(long)
     */
    public long getReadTimeout() {
        return readTimeout;
    }

    /**
     * Sets the read timeout in milliseconds.
     * The read timeout is the time to wait for data to be available for reading.
     * A timeout of 0 means not set: the client-level read timeout (default 16000 ms) is used instead.
     * Values above {@link Integer#MAX_VALUE} are saturated when applied to
     * {@link java.net.HttpURLConnection}.
     *
     * <p><b>Note:</b> Only for {@link HttpClient}/{@link HttpRequest}, not for {@code OkHttpRequest} or {@code v2.HttpRequest}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.setReadTimeout(10000);   // 10 seconds
     * }</pre>
     *
     * @param readTimeout the read timeout in milliseconds (0 = not set; the client-level default applies)
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if {@code readTimeout} is negative.
     */
    public HttpSettings setReadTimeout(final long readTimeout) throws IllegalArgumentException {
        N.checkArgNotNegative(readTimeout, cs.readTimeout);
        this.readTimeout = readTimeout;

        return this;
    }

    /**
     * Gets the SSL socket factory used for HTTPS connections.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.getSSLSocketFactory();                // returns null (not set yet)
     *
     * SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
     * settings.setSSLSocketFactory(factory);
     * settings.getSSLSocketFactory();                // returns the configured factory
     * }</pre>
     *
     * @return the SSL socket factory, or {@code null} if not set
     */
    public SSLSocketFactory getSSLSocketFactory() {
        return sslSocketFactory;
    }

    /**
     * Sets the SSL socket factory for HTTPS connections.
     * This allows customization of SSL/TLS behavior, such as certificate validation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * SSLContext sslContext = SSLContext.getInstance("TLS");
     * sslContext.init(null, null, null);   // use the platform's default key/trust managers
     * settings.setSSLSocketFactory(sslContext.getSocketFactory());
     * }</pre>
     *
     * @param sslSocketFactory the SSL socket factory to use; {@code null} leaves the factory unspecified
     *        so client-level or platform defaults apply
     * @return this HttpSettings instance for method chaining
     */
    public HttpSettings setSSLSocketFactory(final SSLSocketFactory sslSocketFactory) {
        this.sslSocketFactory = sslSocketFactory;

        return this;
    }

    /**
     * Gets the proxy configuration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.getProxy();                           // returns null (not set yet)
     *
     * Proxy proxy = new Proxy(Proxy.Type.HTTP,
     *     new InetSocketAddress("proxy.example.com", 8080));
     * settings.setProxy(proxy);
     * settings.getProxy();                           // returns the configured proxy
     * }</pre>
     *
     * @return the proxy, or {@code null} if not set
     */
    public Proxy getProxy() {
        return proxy;
    }

    /**
     * Sets the proxy for HTTP connections.
     * This allows requests to be routed through a proxy server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Proxy proxy = new Proxy(Proxy.Type.HTTP,
     *     new InetSocketAddress("proxy.example.com", 8080));
     * settings.setProxy(proxy);
     * }</pre>
     *
     * @param proxy the proxy to use; {@code null} leaves it unspecified so client-level or platform
     *        proxy selection applies; use {@link Proxy#NO_PROXY} for an explicit direct connection
     * @return this HttpSettings instance for method chaining
     */
    public HttpSettings setProxy(final Proxy proxy) {
        this.proxy = proxy;

        return this;
    }

    /**
     * Gets whether to use caches.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.useCaches();                          // returns false (the default)
     *
     * settings.useCaches(true);
     * settings.useCaches();                          // returns true
     * }</pre>
     *
     * @return {@code true} if caches should be used, {@code false} otherwise
     */
    public boolean useCaches() { // NOSONAR
        return useCaches == null ? DEFAULT_USE_CACHES : useCaches;
    }

    /**
     * Returns the raw tri-state value of the {@code useCaches} flag, or {@code null} if it was never
     * set on this instance. Used by {@link HttpClient} to layer per-request settings over the
     * client-level defaults without letting an unset flag overwrite a configured one.
     *
     * @return {@link Boolean#TRUE}/{@link Boolean#FALSE} if explicitly set, otherwise {@code null}
     */
    Boolean useCachesOrNull() {
        return useCaches;
    }

    /**
     * Sets whether to use caches for HTTP connections.
     * When enabled, the HTTP implementation may cache responses.
     *
     * <p><b>Note:</b> Only for {@link HttpClient}/{@link HttpRequest}, not for {@code OkHttpRequest} or {@code v2.HttpRequest}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.useCaches(false);  // false disables caching (default)
     * settings.useCaches(true);   // true enables caching
     * }</pre>
     *
     * @param useCaches {@code true} to use caches, {@code false} otherwise
     * @return this HttpSettings instance for method chaining
     */
    public HttpSettings useCaches(final boolean useCaches) {
        this.useCaches = useCaches;

        return this;
    }

    /**
     * Gets whether the connection will be used for input.
     * This corresponds to HttpURLConnection's doInput property.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.doInput();                            // returns true (the default)
     *
     * settings.doInput(false);
     * settings.doInput();                            // returns false
     * }</pre>
     *
     * @return {@code true} if the connection will be used for input
     * @see java.net.HttpURLConnection#setDoInput(boolean)
     */
    public boolean doInput() {
        return doInput == null ? DEFAULT_DO_INPUT : doInput;
    }

    /**
     * Returns the raw tri-state value of the {@code doInput} flag, or {@code null} if it was never
     * set on this instance.
     *
     * @return {@link Boolean#TRUE}/{@link Boolean#FALSE} if explicitly set, otherwise {@code null}
     * @see #useCachesOrNull()
     */
    Boolean doInputOrNull() {
        return doInput;
    }

    /**
     * Sets whether the connection will be used for input.
     * This should almost always be {@code true} (the default).
     *
     * <p><b>Note:</b> Only for {@link HttpClient}/{@link HttpRequest}, not for {@code OkHttpRequest} or {@code v2.HttpRequest}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.doInput(true);   // true enables input (default)
     * settings.doInput(false);  // false disables input (rare)
     * }</pre>
     *
     * @param doInput {@code true} if the connection will be used for input
     * @return this HttpSettings instance for method chaining
     * @see java.net.HttpURLConnection#setDoInput(boolean)
     */
    public HttpSettings doInput(final boolean doInput) {
        this.doInput = doInput;

        return this;
    }

    /**
     * Gets whether the connection will be used for output.
     * This corresponds to HttpURLConnection's doOutput property.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.doOutput();                           // returns true (the default)
     *
     * settings.doOutput(false);
     * settings.doOutput();                           // returns false
     * }</pre>
     *
     * @return {@code true} if the connection will be used for output
     * @see java.net.HttpURLConnection#setDoOutput(boolean)
     */
    public boolean doOutput() {
        return doOutput == null ? DEFAULT_DO_OUTPUT : doOutput;
    }

    /**
     * Returns the raw tri-state value of the {@code doOutput} flag, or {@code null} if it was never
     * set on this instance.
     *
     * @return {@link Boolean#TRUE}/{@link Boolean#FALSE} if explicitly set, otherwise {@code null}
     * @see #useCachesOrNull()
     */
    Boolean doOutputOrNull() {
        return doOutput;
    }

    /**
     * Sets whether the connection will be used for output.
     * When disabled, {@link HttpClient} does not write a configured request body. The default is
     * {@code true}, but output is enabled on the underlying connection only for requests that carry
     * a body: methods {@code POST}, {@code PUT} and {@code OPTIONS}, or an explicit
     * request body set through {@code HttpRequest.body(...)}.
     *
     * <p><b>Note:</b> Only for {@link HttpClient}/{@link HttpRequest}, not for {@code OkHttpRequest} or {@code v2.HttpRequest}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.doOutput(true);   // true enables output (default)
     * settings.doOutput(false);  // suppresses a configured POST/PUT/OPTIONS request body
     * }</pre>
     *
     * @param doOutput {@code true} if the connection will be used for output
     * @return this HttpSettings instance for method chaining
     * @see java.net.HttpURLConnection#setDoOutput(boolean)
     */
    public HttpSettings doOutput(final boolean doOutput) {
        this.doOutput = doOutput;

        return this;
    }

    /**
     * Returns whether request bodies executed by the legacy {@link HttpClient} use streaming mode.
     * The default is {@code false}; an unset per-request setting inherits the client setting.
     *
     * @return whether request-body streaming is enabled
     * @see #streamRequestBody(boolean)
     */
    public boolean streamRequestBody() {
        return streamRequestBody == null ? DEFAULT_STREAM_REQUEST_BODY : streamRequestBody;
    }

    /**
     * Enables bounded-buffer request transmission by the legacy {@link HttpClient} and its
     * {@link HttpRequest} facade. Uncompressed {@code File}, {@code byte[]} and {@code String} bodies use
     * fixed-length streaming (a {@code String} is encoded once with the request charset to obtain its length);
     * streams, readers, serialized objects and compressed bodies use chunked streaming.
     * The body is consumed once, and caller-owned streams/readers are not closed. A file must remain
     * unchanged while it is being transmitted.
     *
     * <p>If producing the body fails while it is being streamed (a stream or reader throws, a file cannot be
     * opened, the body cannot be serialized or its request content format cannot be encoded), the connection is
     * disconnected instead of finishing the request, so the server never receives a truncated or empty body as a
     * complete request. The failure itself reaches the caller as it does in buffered mode.</p>
     *
     * <p>A streamed body is finished - the compression encoder flushed and closed, the final chunk or the declared
     * length completed - before the response is read. A failure while finishing it (for example a fixed-length body
     * that ended short, or a connection reset) is treated the same way: the connection is disconnected and the failure
     * reaches the caller ({@code UncheckedIOException} for an {@code IOException}) instead of being logged while the
     * response is read.</p>
     *
     * <p>This is opt-in because {@link java.net.HttpURLConnection} cannot automatically replay a
     * streaming body for authentication challenges or redirects. Such responses can fail instead of
     * being retried. Leave this disabled when automatic replay is required. Some servers do not accept
     * chunked uploads. The option does not change {@code OkHttpClient}, or manually opened connections.</p>
     *
     * @param streamRequestBody {@code true} to avoid the JDK's complete request-body buffer;
     *        {@code false} to retain its default buffering and replay behavior
     * @return this settings instance
     * @see java.net.HttpURLConnection#setFixedLengthStreamingMode(long)
     * @see java.net.HttpURLConnection#setChunkedStreamingMode(int)
     */
    public HttpSettings streamRequestBody(final boolean streamRequestBody) {
        this.streamRequestBody = streamRequestBody;
        return this;
    }

    /** Returns the explicitly set streaming flag, or null when client defaults should apply. */
    Boolean streamRequestBodyOrNull() {
        return streamRequestBody;
    }

    /**
     * Checks whether successful response-body processing is disabled.
     * The client still waits for the response status and checks it for errors.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.isOneWayRequest();                    // returns false (the default)
     *
     * settings.setOneWayRequest(true);
     * settings.isOneWayRequest();                    // returns true
     * }</pre>
     *
     * @return {@code true} if this is a one-way request
     */
    public boolean isOneWayRequest() {
        return isOneWayRequest == null ? DEFAULT_ONE_WAY_REQUEST : isOneWayRequest;
    }

    /**
     * Returns the raw tri-state value of the one-way-request flag, or {@code null} if it was never
     * set on this instance.
     *
     * @return {@link Boolean#TRUE}/{@link Boolean#FALSE} if explicitly set, otherwise {@code null}
     * @see #useCachesOrNull()
     */
    Boolean isOneWayRequestOrNull() {
        return isOneWayRequest;
    }

    /**
     * Sets whether this is a one-way request (fire-and-forget).
     * When {@code true}, the request will be sent but the response body will not be read or
     * deserialized on success, which can improve performance for requests where the response
     * is not needed.
     *
     * <p><b>&#9888;&#65039;</b> The HTTP status is still checked for typed/void result calls: a
     * non-successful response (non-2xx) raises an exception (with the error body included in the
     * message) unless {@link HttpResponse}{@code .class} is requested (in which case {@code null} is
     * returned without reading the body). Requests that explicitly forward the response to a
     * {@code File}, {@code OutputStream}, or {@code Writer} always write the response body and ignore
     * this flag.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .setOneWayRequest(true);  // enable fire-and-forget
     * settings.isOneWayRequest();   // returns true
     * }</pre>
     *
     * @param isOneWayRequest {@code true} for one-way requests
     * @return this HttpSettings instance for method chaining
     */
    public HttpSettings setOneWayRequest(final boolean isOneWayRequest) {
        this.isOneWayRequest = isOneWayRequest;

        return this;
    }

    /**
     * Gets the content format for request/response serialization.
     * If no content format has been explicitly set (or it is {@link ContentFormat#NONE}) and headers
     * are present, the format is derived from the {@code Content-Type} and {@code Content-Encoding} headers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.getContentFormat();                   // returns null (none set, no headers)
     *
     * settings.setContentFormat(ContentFormat.JSON);
     * settings.getContentFormat();                   // returns ContentFormat.JSON
     *
     * HttpSettings.create().setContentFormat(ContentFormat.GZIP).setContentType("application/xml")
     *         .getContentFormat();                   // returns ContentFormat.XML_GZIP
     * }</pre>
     *
     * <p>A compression-only format ({@link ContentFormat#GZIP}, {@link ContentFormat#BR}, ...) is combined with the
     * {@code Content-Type} header when one is set, so the serializer matches the declared media type.</p>
     *
     * @return the configured content format (a compression-only one combined with the {@code Content-Type} header,
     *         when present); when none is configured ({@code null} or
     *         {@link ContentFormat#NONE}) and the headers object exists (for example a header was set, or {@link #headers()}
     *         was called), the format derived from the headers, which is {@link ContentFormat#NONE} when they carry
     *         no {@code Content-Type} or {@code Content-Encoding}; {@code null} only when no format is set and
     *         the headers object was never created
     */
    public ContentFormat getContentFormat() {
        if ((contentFormat == null || contentFormat == ContentFormat.NONE) && headers != null) {
            return HttpUtil.getContentFormat(HttpUtil.getContentType(headers), HttpUtil.getContentEncoding(headers));
        }

        // Bug fix: a compression-only format (GZIP, BR, ...) is combined with the Content-Type header, so GZIP with
        // "application/xml" is XML_GZIP. Returning the bare GZIP selected the JSON serializer and sent JSON under an XML
        // header whenever these settings were used as client defaults.
        if (contentFormat != null && contentFormat != ContentFormat.KRYO && headers != null && Strings.isEmpty(HttpUtil.getContentType(contentFormat))
                && Strings.isNotEmpty(HttpUtil.getContentEncoding(contentFormat))) {
            final String headerContentType = HttpUtil.getContentType(headers);

            if (Strings.isNotEmpty(headerContentType)) {
                final ContentFormat combined = HttpUtil.getContentFormat(headerContentType, HttpUtil.getContentEncoding(contentFormat));

                if (combined != ContentFormat.NONE) {
                    return combined;
                }
            }
        }

        return contentFormat;
    }

    /**
     * Returns the content format exactly as configured through {@link #setContentFormat(ContentFormat)},
     * without deriving one from the headers. Used when this instance is copied into another
     * {@code HttpSettings}: copying the header-derived value would freeze it into the target's field,
     * where it would outlive later header changes that the derivation would otherwise follow
     * (a {@code Content-Type} rewritten by a body setter, for example).
     *
     * @return the configured content format, or {@code null} if none was set
     */
    ContentFormat contentFormatOrNull() {
        return contentFormat;
    }

    /**
     * Returns the live headers object if one has been created, without creating an empty one as
     * {@link #headers()} does. Lets read-only consumers inspect a settings object that is shared as a
     * template without mutating it (an empty {@code HttpHeaders} flips {@link #getContentFormat()}
     * from {@code null} to {@link ContentFormat#NONE}).
     *
     * @return the headers, or {@code null} if no header has ever been set
     */
    HttpHeaders headersOrNull() {
        return headers;
    }

    /**
     * Sets the content format for request serialization and as a fallback for response deserialization.
     * The response's own content headers take precedence when determining its format.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.setContentFormat(ContentFormat.JSON);
     * settings.setContentFormat(ContentFormat.XML);
     * settings.setContentFormat(ContentFormat.FORM_URL_ENCODED);
     * }</pre>
     *
     * @param contentFormat the content format to use; {@code null} or {@link ContentFormat#NONE} leaves
     *        {@link #getContentFormat()} to derive the format from the headers
     * @return this HttpSettings instance for method chaining
     */
    public HttpSettings setContentFormat(final ContentFormat contentFormat) {
        this.contentFormat = contentFormat;

        return this;
    }

    /**
     * Gets the Content-Type header value.
     * If not explicitly set as a header but a content format is configured, the content type is
     * derived from the content format. This is a pure read/derivation: it does not mutate this
     * settings object (the derived value is not written back into the headers).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.getContentType();                     // returns null (no header, no format)
     *
     * settings.setContentType("application/json");
     * settings.getContentType();                     // returns "application/json"
     *
     * // Derived from a configured content format
     * HttpSettings fmt = HttpSettings.create().setContentFormat(ContentFormat.JSON);
     * fmt.getContentType();                          // returns "application/json"
     * }</pre>
     *
     * @return The Content-Type header value; otherwise the content type derived from the configured content format;
     *         {@code null} if there is no such header and the configured format (if any) carries no content type
     *         ({@link ContentFormat#NONE}, {@link ContentFormat#KRYO} and the compression-only formats such as
     *         {@link ContentFormat#GZIP})
     */
    public String getContentType() {
        final String contentType = HttpUtil.getContentType(headers);

        if (Strings.isEmpty(contentType) && contentFormat != null) {
            final String derived = HttpUtil.getContentType(contentFormat);

            if (Strings.isNotEmpty(derived)) {
                return derived;
            }
        }

        return contentType;
    }

    /**
     * Sets the Content-Type header.
     * Common content types include:
     * <ul>
     *   <li>application/json</li>
     *   <li>application/xml</li>
     *   <li>application/x-www-form-urlencoded</li>
     *   <li>text/plain</li>
     *   <li>text/html</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.setContentType("application/json; charset=UTF-8");
     * }</pre>
     *
     * @param contentType the Content-Type header value
     * @return this HttpSettings instance for method chaining
     */
    public HttpSettings setContentType(final String contentType) {
        header(HttpHeaders.Names.CONTENT_TYPE, contentType);

        return this;
    }

    /**
     * Gets the Content-Encoding header value.
     * If not explicitly set as a header but a content format is configured, the content encoding is
     * derived from the content format. This is a pure read/derivation: it does not mutate this
     * settings object (the derived value is not written back into the headers).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create();
     * settings.getContentEncoding();                 // returns null (no header, no format)
     *
     * settings.setContentEncoding("gzip");
     * settings.getContentEncoding();                 // returns "gzip"
     *
     * // Derived from a compressing content format
     * HttpSettings fmt = HttpSettings.create().setContentFormat(ContentFormat.JSON_GZIP);
     * fmt.getContentEncoding();                      // returns "gzip"
     * }</pre>
     *
     * @return The Content-Encoding header value; otherwise the content encoding derived from the configured content
     *         format; {@code null} if there is no such header and the configured format (if any) carries no content
     *         encoding (for example {@link ContentFormat#NONE} or an uncompressed format such as {@link ContentFormat#JSON})
     */
    public String getContentEncoding() {
        final String contentEncoding = HttpUtil.getContentEncoding(headers);

        if (Strings.isEmpty(contentEncoding) && contentFormat != null) {
            final String derived = HttpUtil.getContentEncoding(contentFormat);

            if (Strings.isNotEmpty(derived)) {
                return derived;
            }
        }

        return contentEncoding;
    }

    /**
     * Sets the Content-Encoding header.
     *
     * <p>This method only writes the header; it does not validate that the value is one the client can
     * encode or decode. When the request/response path resolves a {@link ContentFormat} from headers,
     * abacus auto-wraps streams for {@code gzip}, {@code lz4}, and {@code snappy} (both directions),
     * and for {@code br} (Brotli) on the <em>response</em> path only. A Brotli request body fails at
     * wrap time because there is no bundled encoder. Other values such as {@code deflate} are stored as
     * raw header text and are not auto-wrapped by {@link HttpUtil#wrapOutputStream} /
     * {@link HttpUtil#wrapInputStream}. When sending a request body, {@link HttpClient} rejects an encoding
     * declaration that its resolved body format does not implement, including unsupported or stacked
     * encodings, so the header cannot describe compression absent from the transmitted body.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.setContentEncoding("gzip");
     * }</pre>
     *
     * @param contentEncoding the Content-Encoding header value
     * @return this HttpSettings instance for method chaining
     * @see ContentFormat
     * @see HttpUtil#wrapOutputStream(java.io.OutputStream, ContentFormat)
     * @see HttpUtil#wrapInputStream(java.io.InputStream, ContentFormat)
     */
    public HttpSettings setContentEncoding(final String contentEncoding) {
        header(HttpHeaders.Names.CONTENT_ENCODING, contentEncoding);

        return this;
    }

    /**
     * Sets HTTP Basic Authentication header using the specified username and password.
     * This method automatically encodes the credentials and sets the Authorization header.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.basicAuth("username", "password");
     * // This sets the header: "Authorization: Basic dXNlcm5hbWU6cGFzc3dvcmQ="
     * }</pre>
     *
     * @param username the username for authentication
     * @param password the password for authentication
     * @return this HttpSettings instance for method chaining
     */
    @SuppressWarnings("UnusedReturnValue")
    public HttpSettings basicAuth(final String username, final String password) {
        return header(HttpHeaders.Names.AUTHORIZATION, "Basic " + Strings.base64Encode((username + ":" + password).getBytes(Charsets.UTF_8)));
    }

    /**
     * Sets an HTTP header with the specified name and value.
     * If this settings object already has any headers with that name, they are all replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.header("Authorization", "Bearer token123")
     *         .header("Accept", "application/json")
     *         .header("User-Agent", "MyApp/1.0");
     * }</pre>
     *
     * @param name the header name (must not be {@code null})
     * @param value the header value
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if {@code name} is {@code null}.
     * @see HttpHeaders
     */
    public HttpSettings header(final String name, final Object value) throws IllegalArgumentException {
        N.checkArgNotNull(name, cs.name);

        headers().set(name, value);

        return this;
    }

    /**
     * Sets two HTTP headers with the specified names and values.
     * If this settings object already has any headers with those names, they are all replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create()
     *     .headers("Accept", "application/json", "User-Agent", "MyApp/1.0");
     * settings.headers().get("Accept");      // returns "application/json"
     * settings.headers().get("User-Agent");  // returns "MyApp/1.0"
     * }</pre>
     *
     * @param name1 the first header name
     * @param value1 the first header value
     * @param name2 the second header name
     * @param value2 the second header value
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if {@code name1} or {@code name2} is {@code null}.
     * @see HttpHeaders
     */
    public HttpSettings headers(final String name1, final Object value1, final String name2, final Object value2) throws IllegalArgumentException {
        N.checkArgNotNull(name1, cs.name1);
        N.checkArgNotNull(name2, cs.name2);

        final HttpHeaders h = headers();
        h.set(name1, value1);
        h.set(name2, value2);

        return this;
    }

    /**
     * Sets three HTTP headers with the specified names and values.
     * If this settings object already has any headers with those names, they are all replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings settings = HttpSettings.create().headers(
     *     "Accept", "application/json",
     *     "User-Agent", "MyApp/1.0",
     *     "X-Request-Id", "abc-123");
     * settings.headers().get("Accept");        // returns "application/json"
     * settings.headers().get("User-Agent");    // returns "MyApp/1.0"
     * settings.headers().get("X-Request-Id");  // returns "abc-123"
     * }</pre>
     *
     * @param name1 the first header name
     * @param value1 the first header value
     * @param name2 the second header name
     * @param value2 the second header value
     * @param name3 the third header name
     * @param value3 the third header value
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if {@code name1}, {@code name2} or {@code name3} is {@code null}.
     * @see HttpHeaders
     */
    public HttpSettings headers(final String name1, final Object value1, final String name2, final Object value2, final String name3, final Object value3)
            throws IllegalArgumentException {
        N.checkArgNotNull(name1, cs.name1);
        N.checkArgNotNull(name2, cs.name2);
        N.checkArgNotNull(name3, cs.name3);

        final HttpHeaders h = headers();
        h.set(name1, value1);
        h.set(name2, value2);
        h.set(name3, value3);

        return this;
    }

    /**
     * Merges the given header entries into the headers already on this settings object.
     * For each entry in the map, a header with the same name is overwritten with the new value,
     * while any existing headers whose names are <i>not</i> present in the map are kept unchanged.
     * This is a merge, not a replace-all: use {@link #setHeaders(HttpHeaders)} if you want to
     * discard all prior headers and install a fresh set.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * settings.header("Old", "value");                // pre-existing header
     *
     * Map<String, String> headers = Map.of(
     *     "Authorization", "Bearer token123",
     *     "Accept", "application/json",
     *     "User-Agent", "MyApp/1.0"
     * );
     * settings.headers(headers);         // merges the three entries in
     * settings.headers().get("Old");     // still "value" (kept, not in the map)
     * settings.headers().get("Accept");  // "application/json" (added/overwritten)
     * }</pre>
     *
     * @param headers a map containing header names and values to merge in; must not be {@code null}
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if {@code headers} or any key in {@code headers} is {@code null}.
     * @see HttpHeaders
     * @see #setHeaders(HttpHeaders)
     */
    public HttpSettings headers(final Map<String, ?> headers) throws IllegalArgumentException {
        N.checkArgNotNull(headers, cs.headers);

        for (final String key : headers.keySet()) {
            N.checkArgNotNull(key, cs.name);
        }

        headers().setAll(headers);

        return this;
    }

    /**
     * Resets the headers by removing all existing headers first and then adds the specified headers (replace-all).
     *
     * <p>This is the {@link HttpHeaders}-typed, replace-all counterpart of {@link #headers(Map)},
     * which <i>merges</i>. Prefer this clearly-named method over the deprecated
     * {@link #headers(HttpHeaders)} alias.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders custom = HttpHeaders.create().set("Accept", "application/json");
     * HttpSettings settings = HttpSettings.create().header("Old", "value");
     *
     * settings.setHeaders(custom);       // replaces all prior headers
     * settings.headers().get("Accept");  // returns "application/json"
     * settings.headers().get("Old");     // returns null (cleared)
     * }</pre>
     *
     * @param headers the HttpHeaders to set (replacing all existing headers); {@code null} clears all headers
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if copying the supplied headers encounters a {@code null} header name.
     * @see HttpHeaders
     * @see #headers(Map)
     */
    public HttpSettings setHeaders(final HttpHeaders headers) throws IllegalArgumentException {
        if (this.headers == headers) {
            return this;
        }

        if (headers != null) {
            for (final String key : headers.map.keySet()) {
                N.checkArgNotNull(key, cs.name);
            }
        }

        final HttpHeaders h = headers();
        h.clear();

        if (headers != null) {
            h.setAll(headers.map);
        }

        return this;
    }

    /**
     * Resets the headers by removing all existing headers first and then adds the specified headers (replace-all).
     *
     * @param headers the HttpHeaders to set
     * @return this HttpSettings instance for method chaining
     * @throws IllegalArgumentException if copying the supplied headers encounters a {@code null} header name.
     * @see HttpHeaders
     * @deprecated this name collides semantically with {@link #headers(Map)} (which <i>merges</i>);
     *             use {@link #setHeaders(HttpHeaders)} for the replace-all behavior instead.
     */
    @Deprecated
    public HttpSettings headers(final HttpHeaders headers) throws IllegalArgumentException {
        return setHeaders(headers);
    }

    /**
     * Gets the HTTP headers configured in this settings object.
     * If no headers have been set yet, an empty {@link HttpHeaders} instance is created and stored.
     *
     * <p>The returned object is the live instance backing this settings object, not a copy:
     * changes made through it take effect on this {@code HttpSettings}. Use {@link #copy()} first
     * if you need to modify headers without affecting this instance.</p>
     *
     * <p>Headers keep the order in which they were first added: {@link HttpHeaders#headerNames()} lists them, and
     * requests send them, in that order. Replacing the value of a header (under any letter case) keeps its position;
     * removing a header and adding it again moves it to the end. {@link #setHeaders(HttpHeaders)} and
     * {@link #headers(Map)} add headers in the iteration order of their argument.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = settings.headers();
     * headers.set("X-Custom-Header", "value");   // also visible through settings
     * }</pre>
     *
     * @return the live HttpHeaders object backing this settings instance (never {@code null})
     * @see HttpHeaders
     */
    public HttpHeaders headers() {
        if (headers == null) {
            // Insertion order makes the order of the sent headers predictable, and lets copy() presize its map
            // without changing that order.
            headers = new HttpHeaders(new LinkedHashMap<>());
        }

        return headers;
    }

    /**
     * Creates a copy of this HttpSettings object.
     * The copy includes all settings: timeouts, SSL socket factory, proxy, the caching/input/output
     * flags, the one-way and request-body streaming flags, the content format and the headers. The headers are copied into a new
     * {@link HttpHeaders} instance, in the same order, so adding, replacing, or removing headers does not affect
     * the other instance. Mutable header values and the {@code sslSocketFactory} and {@code proxy}
     * references themselves are shared.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpSettings original = HttpSettings.create()
     *     .setConnectTimeout(5000)
     *     .header("Authorization", "Bearer token");
     *
     * HttpSettings copy = original.copy();
     * // copy has the same settings as original
     * }</pre>
     *
     * @return a new HttpSettings instance with the same configuration
     */
    public HttpSettings copy() {
        final HttpSettings copy = new HttpSettings().setConnectTimeout(connectTimeout)
                .setReadTimeout(readTimeout)
                .setSSLSocketFactory(sslSocketFactory)
                .setProxy(proxy)
                .setContentFormat(contentFormat);

        // Assigned directly rather than through the setters: the setters would turn an unset flag
        // into an explicitly-set default and defeat the layering described on useCachesOrNull().
        copy.useCaches = useCaches;
        copy.doInput = doInput;
        copy.doOutput = doOutput;
        copy.isOneWayRequest = isOneWayRequest;
        copy.streamRequestBody = streamRequestBody;

        final HttpHeaders sourceHeaders = headers;

        if (sourceHeaders != null) {
            // These privately owned headers are already normalized by setHeaders/header/set (no two names differ
            // only in case), so HttpHeaders.copy() copies the entries verbatim, without set(..)'s case-insensitive
            // search of every stored name per header. headers() keeps them in a LinkedHashMap, so the presized
            // LinkedHashMap of the copy keeps their order exactly.
            copy.headers = sourceHeaders.copy();
        }

        return copy;
    }

    /**
     * Copies the tri-state connection flags from {@code source} into this instance, preserving
     * the "never set" state so that {@link HttpClient}'s per-request layering keeps working.
     *
     * @param source the settings to copy the flags from; must not be {@code null}
     */
    void copyConnectionFlagsFrom(final HttpSettings source) {
        useCaches = source.useCaches;
        doInput = source.doInput;
        doOutput = source.doOutput;
        isOneWayRequest = source.isOneWayRequest;
        streamRequestBody = source.streamRequestBody;
    }

    /**
     * Returns a string representation of this HttpSettings object.
     * The string includes all configured settings for debugging purposes.
     *
     * @return a string representation of this object
     */
    @Override
    public String toString() {
        return "{connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout + ", sslSocketFactory=" + sslSocketFactory + ", proxy=" + proxy
                + ", useCaches=" + useCaches() + ", doInput=" + doInput() + ", doOutput=" + doOutput() + ", isOneWayRequest=" + isOneWayRequest()
                + ", streamRequestBody=" + streamRequestBody() + ", contentFormat=" + contentFormat + ", headers=" + headers + "}";
    }

}
