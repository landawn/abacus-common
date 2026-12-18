package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

@Tag("unit")
class HttpSubmissionReviewTest {
    @Test
    @SuppressWarnings("deprecation")
    void failedRequestSetupReleasesConnectionAndSlot() throws Exception {
        final IllegalStateException setupFailure = new IllegalStateException("header");
        final IllegalStateException cleanupFailure = new IllegalStateException("disconnect");
        final var active = new java.util.concurrent.atomic.AtomicInteger();
        final URL url = new URL(null, "http://example.test", new URLStreamHandler() {
            @Override
            protected HttpURLConnection openConnection(final URL target) {
                return new HttpURLConnection(target) {
                    @Override
                    public void connect() {
                    }

                    @Override
                    public void disconnect() {
                        throw cleanupFailure;
                    }

                    @Override
                    public boolean usingProxy() {
                        return false;
                    }

                    @Override
                    public void setRequestProperty(final String key, final String value) {
                        throw setupFailure;
                    }
                };
            }
        });

        try (HttpClient client = HttpClient.create(url, 1, 5000, 5000, null, active)) {
            assertSame(setupFailure, assertThrows(IllegalStateException.class, () -> client.get(HttpSettings.create().header("X-Value", "a"))));
            assertEquals(0, active.get());
            assertEquals(List.of(cleanupFailure), List.of(setupFailure.getSuppressed()));
        }
    }

    @Test
    void openingFailureDisconnectsAndKeepsTheOriginalError() throws Exception {
        final IOException openingFailure = new IOException("open");
        final IllegalStateException disconnectFailure = new IllegalStateException("disconnect");
        final HttpURLConnection connection = new HttpURLConnection(URI.create("http://example.test").toURL()) {
            @Override
            public void connect() {
            }

            @Override
            public void disconnect() {
                throw disconnectFailure;
            }

            @Override
            public boolean usingProxy() {
                return false;
            }

            @Override
            public OutputStream getOutputStream() throws IOException {
                throw openingFailure;
            }
        };

        assertSame(openingFailure, assertThrows(IOException.class, () -> HttpUtil.getOutputStream(connection, ContentFormat.NONE, null, null)));
        assertEquals(List.of(disconnectFailure), List.of(openingFailure.getSuppressed()));
    }

    @Test
    @SuppressWarnings("deprecation")
    void encoderFailureRetainsBothCleanupFailuresExactlyOnce() throws Exception {
        final IllegalStateException disconnectFailure = new IllegalStateException("disconnect");
        final IOException closeFailure = new IOException("close");
        final HttpURLConnection connection = new HttpURLConnection(URI.create("http://example.test").toURL()) {
            @Override
            public void connect() {
            }

            @Override
            public void disconnect() {
                throw disconnectFailure;
            }

            @Override
            public boolean usingProxy() {
                return false;
            }

            @Override
            public OutputStream getOutputStream() {
                return new OutputStream() {
                    @Override
                    public void write(final int value) {
                    }

                    @Override
                    public void close() throws IOException {
                        throw closeFailure;
                    }
                };
            }
        };

        final URL url = new URL(null, "http://example.test", new URLStreamHandler() {
            @Override
            protected HttpURLConnection openConnection(final URL target) {
                return connection;
            }
        });
        final HttpSettings settings = HttpSettings.create().streamRequestBody(true).setContentFormat(ContentFormat.JSON_BR);
        try (HttpClient client = HttpClient.create(url)) {
            final var failure = assertThrows(UnsupportedOperationException.class, () -> client.post(Map.of("a", 1), settings, String.class));
            assertEquals(List.of(disconnectFailure, closeFailure), List.of(failure.getSuppressed()));
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    void appendingQueryParametersRetainsCustomUrlHandler() throws Exception {
        final var opened = new ArrayDeque<URL>();
        final URL url = new URL(null, "http://example.test/resource?first=1#ref", new URLStreamHandler() {
            @Override
            protected HttpURLConnection openConnection(final URL target) {
                opened.add(target);
                return new HttpURLConnection(target) {
                    @Override
                    public void connect() {
                    }

                    @Override
                    public void disconnect() {
                    }

                    @Override
                    public boolean usingProxy() {
                        return false;
                    }
                };
            }
        });

        try (HttpClient client = HttpClient.create(url)) {
            final HttpURLConnection connection = client.openConnection(HttpMethod.GET, Map.of("next", "a&b"), null, false);
            try {
                assertEquals(1, opened.size());
                assertEquals("http://example.test/resource?first=1&next=a%26b#ref", opened.remove().toString());
            } finally {
                connection.disconnect();
            }
            // The equals sign selects an already encoded query. A bare value would be escaped by the client.
            assertThrows(IllegalArgumentException.class, () -> client.openConnection(HttpMethod.GET, "q=invalid query", null, false));
            assertEquals(0, opened.size());
        }
    }

    @Test
    void queuedCallsCaptureTheirOwnHeadersAndPayloadRouting() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                final String response = exchange.getRequestHeaders().getFirst("X-Value") + "/" + exchange.getRequestURI().getRawQuery();
                final byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();

        final String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        final ArrayDeque<Runnable> queue = new ArrayDeque<>();
        try (HttpClient client = HttpClient.create(url, 1, 5000, 5000, queue::add)) {
            final HttpSettings settings = HttpSettings.create().header("X-Value", "first");
            final var first = client.asyncGet("q=1", settings);
            settings.header("X-Value", "changed");

            final HttpRequest request = HttpRequest.url(url).header("X-Value", "second").query("q=2");
            final var second = request.asyncGet(String.class, queue::add);
            final StringWriter writer = new StringWriter();
            final var third = request.header("X-Value", "third").query("q=3").asyncExecute(HttpMethod.GET, writer, queue::add);
            request.body("later");

            final OkHttpRequest ok = OkHttpRequest.url(url).header("X-Value", "fourth").query("q=4");
            final var fourth = ok.asyncGet(String.class, queue::add);
            ok.header("X-Value", "changed").query("q=5");

            while (!queue.isEmpty()) {
                queue.remove().run();
            }
            assertEquals("first/q=1", first.get(5, TimeUnit.SECONDS));
            assertEquals("second/q=2", second.get(5, TimeUnit.SECONDS));
            third.get(5, TimeUnit.SECONDS);
            assertEquals("third/q=3", writer.toString());
            assertEquals("fourth/q=4", fourth.get(5, TimeUnit.SECONDS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void asyncBuilderFailureStaysWithTheSubmittedRequest() {
        final ArrayDeque<Runnable> queue = new ArrayDeque<>();
        final OkHttpRequest request = OkHttpRequest.url("http://127.0.0.1/").jsonBody("{}");
        final var failed = request.asyncGet(queue::add);
        request.body((okhttp3.RequestBody) null);
        queue.remove().run();
        final var exception = assertThrows(ExecutionException.class, () -> failed.get(5, TimeUnit.SECONDS));
        assertEquals(IllegalArgumentException.class, exception.getCause().getClass());
    }

    @Test
    void selfMergeDoesNotReorderAccessOrderedHeaders() {
        final var backing = new LinkedHashMap<String, Object>(8, 0.75f, true);
        backing.put("A", "one");
        backing.put("B", "two");
        final HttpHeaders headers = HttpHeaders.wrap(backing);
        assertSame(headers, headers.setAll(backing));
        assertEquals(List.of("A", "B"), List.copyOf(backing.keySet()));
    }
}
