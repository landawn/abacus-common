package com.landawn.abacus.http.v2;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.http.HttpMethod;
import com.sun.net.httpserver.HttpServer;

public abstract class HttpRequestTestSupport extends TestBase {

    private static HttpServer sharedServer;
    private static int activeClasses;

    protected static String TEST_URL;
    protected static String POST_URL;
    protected static String PUT_URL;
    protected static String PATCH_URL;
    protected static String DELETE_URL;

    protected static String testUrl;
    protected static URI testUri;

    // HttpServer has a non-daemon dispatcher, so waiting for a shutdown hook can keep a launcher alive.
    // Parallel subclasses may still be using the server when another class finishes.
    @BeforeAll
    static synchronized void acquireSharedServer() throws IOException {
        if (sharedServer == null) {
            sharedServer = startSharedTestServer();
            final String base = localUrl(sharedServer);
            TEST_URL = base + "get";
            POST_URL = base + "post";
            PUT_URL = base + "put";
            PATCH_URL = base + "patch";
            DELETE_URL = base + "delete";
            // PER_CLASS test instances are constructed before @BeforeAll. Bind both aliases
            // to the current server here so a restarted server cannot leave a stale address.
            testUrl = TEST_URL;
            testUri = URI.create(TEST_URL);
        }

        activeClasses++;
    }

    @AfterAll
    static synchronized void releaseSharedServer() {
        if (sharedServer != null && --activeClasses == 0) {
            sharedServer.stop(0);
            sharedServer = null;
        }
    }

    public static class TestBean {
        protected String name;
        protected int value;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    protected static HttpRequest newOwnedRequest(final HttpClient ownedClient, final java.net.http.HttpRequest.Builder requestBuilder) {
        final HttpClient.Builder clientBuilder = mock(HttpClient.Builder.class);
        when(clientBuilder.build()).thenReturn(ownedClient);

        return new HttpRequest(TEST_URL, null, null, clientBuilder, requestBuilder).closeHttpClientAfterExecution(true);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    protected static HttpRequest newOwnedAsyncInputStreamRequest(final HttpClient ownedClient, final InputStream delegate) {
        final HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.body()).thenReturn(delegate);
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(java.net.http.HttpHeaders.of(Map.of(), (name, value) -> true));
        when(ownedClient.sendAsync(any(java.net.http.HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn((CompletableFuture) CompletableFuture.completedFuture(response));

        return newOwnedRequest(ownedClient, java.net.http.HttpRequest.newBuilder());
    }

    protected static HttpServer startErrorServer(final int statusCode, final String body) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/", exchange -> {
            final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusCode, bytes.length);

            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(bytes);
            }
        });

        server.start();
        return server;
    }

    private static HttpServer startSharedTestServer() throws IOException {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/", exchange -> {
            final String requestMethod = exchange.getRequestMethod();
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
            exchange.getResponseHeaders().set("X-Request-Method", requestMethod);

            try (InputStream requestBody = exchange.getRequestBody()) {
                requestBody.transferTo(OutputStream.nullOutputStream());
            }

            if (HttpMethod.HEAD.name().equals(requestMethod)) {
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
                return;
            }

            final byte[] responseBody = (requestMethod + " response").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, responseBody.length);

            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(responseBody);
            }
        });

        server.start();
        return server;
    }

    protected static HttpServer startLocalServer(final String body) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/", exchange -> {
            final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);

            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(bytes);
            }
        });

        server.start();
        return server;
    }

    protected static HttpServer startResponseServer(final byte[] body, final String contentType, final String contentEncoding) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/", exchange -> {
            if (contentType != null) {
                exchange.getResponseHeaders().set("Content-Type", contentType);
            }

            if (contentEncoding != null) {
                exchange.getResponseHeaders().set("Content-Encoding", contentEncoding);
            }

            exchange.sendResponseHeaders(200, body.length);

            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(body);
            }
        });

        server.start();
        return server;
    }

    protected static HttpServer startRedirectServer(final String body) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        server.createContext("/target", exchange -> {
            final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);

            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(bytes);
            }
        });

        server.start();
        return server;
    }

    protected static String localUrl(final HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    protected static boolean booleanField(final HttpRequest request, final String fieldName) throws Exception {
        return (boolean) field(request, fieldName);
    }

    protected static Object field(final HttpRequest request, final String fieldName) throws Exception {
        final java.lang.reflect.Field field = HttpRequest.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(request);
    }

    /**
     * The connect timeout the request will execute with: that of its own client builder when it has one
     * (for example because the shared per-timeout client pool is full), else that of its shared client.
     */
    protected static java.util.Optional<java.time.Duration> connectTimeoutOf(final HttpRequest request) throws Exception {
        final HttpClient.Builder clientBuilder = (HttpClient.Builder) field(request, "clientBuilder");

        return clientBuilder != null ? clientBuilder.build().connectTimeout() : ((HttpClient) field(request, "httpClient")).connectTimeout();
    }

    protected static byte[] gzip(final String text) throws IOException {
        final ByteArrayOutputStream compressed = new ByteArrayOutputStream();

        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(text.getBytes(StandardCharsets.UTF_8));
        }

        return compressed.toByteArray();
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    protected static HttpRequest newOwnedSyncRequest(final HttpClient ownedClient, final InputStream body, final String contentEncoding) throws Exception {
        final HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(body);
        when(response.headers()).thenReturn(java.net.http.HttpHeaders.of(
                Map.of("Content-Type", java.util.List.of("text/plain; charset=UTF-8"), "Content-Encoding", java.util.List.of(contentEncoding)),
                (a, b) -> true));
        when(ownedClient.send(any(java.net.http.HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        when(ownedClient.sendAsync(any(java.net.http.HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn((CompletableFuture) CompletableFuture.completedFuture(response));

        return newOwnedRequest(ownedClient, java.net.http.HttpRequest.newBuilder());
    }

    protected static InputStream countingStream(final byte[] bytes, final AtomicInteger closeCount) {
        return new java.io.ByteArrayInputStream(bytes) {
            @Override
            public void close() throws IOException {
                closeCount.incrementAndGet();
                super.close();
            }
        };
    }

    protected static HttpServer startRedirectServer(final int statusCode, final String body) throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(statusCode, -1);
            exchange.close();
        });

        server.createContext("/target", exchange -> {
            final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);

            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(bytes);
            }
        });

        server.start();
        return server;
    }
}
