package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.HttpResponseException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.sun.net.httpserver.HttpServer;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;

@SuppressWarnings("deprecation")
public class HttpWave1FixTest extends TestBase {

    @Test
    @SuppressWarnings("unchecked")
    public void responseFormatAndCharsetReuseTheSameHeaderValues() throws Exception {
        final HttpURLConnection connection = mock2xxConnection("text/plain", new ByteArrayInputStream(new byte[] { (byte) 0xe9 }));
        final Map<String, List<String>> headers = mock(Map.class);
        when(headers.get("Content-Type")).thenReturn(List.of("text/plain; charset=ISO-8859-1"));
        when(headers.get("Content-Encoding")).thenReturn(List.of("identity"));
        when(connection.getHeaderFields()).thenReturn(headers);

        try (HttpClient client = HttpClient.create(connection.getURL(), 1, 1000, 1000, HttpSettings.create().setContentFormat(ContentFormat.XML))) {
            assertEquals("\u00e9", client.get(Object.class));
            verify(headers).get("Content-Type");
            verify(headers).get("Content-Encoding");
        }
    }

    // ---- Finding #2: Bodyless 4xx/5xx responses must not attach spurious suppressed FileNotFoundException/IOException ----

    @Test
    public void testBodyless4xxAnd5xxHaveNoSuppressedException_mockConnection() throws Exception {
        for (final int status : new int[] { 404, 410, 500, 503 }) {
            final HttpURLConnection connection = mock(HttpURLConnection.class);
            final URL url = urlFor(connection, "http://example.test/bodyless/" + status);
            when(connection.getURL()).thenReturn(url);
            when(connection.getResponseCode()).thenReturn(status);
            when(connection.getResponseMessage()).thenReturn("Error " + status);
            when(connection.getHeaderFields()).thenReturn(Map.of("Content-Type", List.of("text/plain; charset=UTF-8")));
            when(connection.getErrorStream()).thenReturn(null);
            when(connection.getInputStream()).thenThrow(status == 404 || status == 410 ? new FileNotFoundException(url.toString())
                    : new IOException("Server returned HTTP response code: " + status));

            final AtomicInteger active = new AtomicInteger();
            try (HttpClient client = HttpClient.create(url, 1, 1000, 1000, null, active)) {
                final HttpResponseException error = assertThrows(HttpResponseException.class, () -> client.get(String.class));
                assertEquals(status, error.statusCode());
                assertEquals("", error.responseBody());
                assertEquals(0, error.getSuppressed().length, "bodyless " + status + " must not have suppressed exceptions");
                verify(connection, never()).getInputStream();
                assertEquals(0, active.get());
            }
        }
    }

    @Test
    public void testBodyless4xxAnd5xxHaveNoSuppressedException_realServer() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/404", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.createContext("/500", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.createContext("/500-gzip", exchange -> {
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.start();

        try {
            final String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            for (final Object[] testCase : new Object[][] { { "/404", 404 }, { "/500", 500 }, { "/500-gzip", 500 } }) {
                final String path = (String) testCase[0];
                final int expectedStatus = (Integer) testCase[1];
                try (HttpClient client = HttpClient.create(baseUrl + path)) {
                    final HttpResponseException error = assertThrows(HttpResponseException.class, () -> client.get(String.class));
                    assertEquals(expectedStatus, error.statusCode());
                    assertEquals("", error.responseBody());
                    assertEquals(0, error.getSuppressed().length, "real server bodyless " + path + " must not attach suppressed failure");
                }
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void testNonErrorStatusBelow400StillFallsBackToInputStream() throws Exception {
        final AtomicBoolean closed = new AtomicBoolean();
        final InputStream redirectBody = new ByteArrayInputStream("moved here".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() {
                closed.set(true);
            }
        };
        final HttpURLConnection connection = mock(HttpURLConnection.class);
        final URL url = urlFor(connection, "http://example.test/redirect");
        when(connection.getURL()).thenReturn(url);
        when(connection.getResponseCode()).thenReturn(302);
        when(connection.getResponseMessage()).thenReturn("Found");
        when(connection.getHeaderFields()).thenReturn(Map.of("Content-Type", List.of("text/plain; charset=UTF-8")));
        when(connection.getErrorStream()).thenReturn(null);
        doReturn(redirectBody).when(connection).getInputStream();

        final AtomicInteger active = new AtomicInteger();
        try (HttpClient client = HttpClient.create(url, 1, 1000, 1000, null, active)) {
            final HttpResponseException error = assertThrows(HttpResponseException.class, () -> client.get(String.class));
            assertEquals(302, error.statusCode());
            assertEquals("moved here", error.responseBody());
            assertEquals(0, error.getSuppressed().length);
            assertTrue(closed.get());
            assertEquals(0, active.get());
        }
    }

    // ---- Finding #3: Connection/socket cleanup on fileInputStream.close() and pre-getOutputStream failures ----

    @Test
    public void testWriteRequestDisconnectsOnFileInputStreamCloseFailure(@TempDir final Path dir) throws Exception {
        final Path tempFile = dir.resolve("payload.bin");
        Files.write(tempFile, "hello file".getBytes(StandardCharsets.UTF_8));
        final File file = tempFile.toFile();

        for (final boolean streaming : new boolean[] { true, false }) {
            for (final Throwable closeFailure : new Throwable[] { new IOException("file close io"), new IllegalStateException("file close runtime"),
                    new AssertionError("file close error") }) {
                final IllegalStateException disconnectFailure = new IllegalStateException("disconnect failure");
                final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/upload").toURL());
                connection.disconnectFailure = disconnectFailure;
                final AtomicInteger active = new AtomicInteger();

                try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/upload"), 1, 1000, 1000,
                        HttpSettings.create().streamRequestBody(streaming), active)) {
                    final InputStream failingFileStream = new ByteArrayInputStream("hello file".getBytes(StandardCharsets.UTF_8)) {
                        @Override
                        public void close() throws IOException {
                            rethrow(closeFailure);
                        }
                    };

                    final Throwable thrown = assertThrows(Throwable.class,
                            () -> client.writeRequest(connection, file, null, StandardCharsets.UTF_8, ContentFormat.NONE, null, null, f -> failingFileStream));
                    assertSame(closeFailure, thrown);
                    assertEquals(1, connection.disconnectCalls.get(), "streaming=" + streaming);
                    assertEquals(1, connection.outputCloseCalls.get(), "streaming=" + streaming);
                    assertEquals(List.of(disconnectFailure), List.of(thrown.getSuppressed()));
                }
            }
        }
    }

    @Test
    public void testPreGetOutputStreamFailuresDisconnectExactlyOnce(@TempDir final Path dir) throws Exception {
        // (1) connection.getDoOutput() fails after openConnection() returns.
        {
            final IllegalStateException doOutputFailure = new IllegalStateException("getDoOutput failed");
            final IllegalStateException disconnectFailure = new IllegalStateException("disconnect failed");
            final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/do-output").toURL()) {
                @Override
                public boolean getDoOutput() {
                    throw doOutputFailure;
                }
            };
            connection.disconnectFailure = disconnectFailure;
            final AtomicInteger active = new AtomicInteger();
            try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/do-output"), 1, 1000, 1000, null, active)) {
                assertSame(doOutputFailure, assertThrows(IllegalStateException.class, () -> client.post("body", String.class)));
                assertTrue(connection.requestMethodSet);
                assertEquals(1, connection.disconnectCalls.get());
                assertEquals(0, connection.getOutputStreamCalls.get());
                assertEquals(List.of(disconnectFailure), List.of(doOutputFailure.getSuppressed()));
                assertEquals(0, active.get());
            }
        }

        // (2) str.getBytes(requestCharset) fails on a decode-only charset in streaming mode.
        final Charset decodeOnly = Charset.availableCharsets().values().stream().filter(c -> !c.canEncode()).findFirst().orElse(null);
        if (decodeOnly != null) {
            final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/charset").toURL());
            final AtomicInteger active = new AtomicInteger();
            final HttpSettings settings = HttpSettings.create().streamRequestBody(true).setContentType("text/plain; charset=" + decodeOnly.name());
            try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/charset"), 1, 1000, 1000, settings, active)) {
                assertThrows(UnsupportedOperationException.class, () -> client.post("payload", String.class));
                assertEquals(1, connection.disconnectCalls.get());
                assertEquals(0, connection.getOutputStreamCalls.get());
                assertEquals(0, active.get());
            }
        }

        // (3) setFixedLengthStreamingMode throws IllegalStateException.
        {
            final IllegalStateException fixedFailure = new IllegalStateException("fixed streaming mode");
            final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/fixed").toURL()) {
                @Override
                public void setFixedLengthStreamingMode(final long contentLength) {
                    throw fixedFailure;
                }
            };
            final AtomicInteger active = new AtomicInteger();
            try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/fixed"), 1, 1000, 1000,
                    HttpSettings.create().streamRequestBody(true), active)) {
                assertSame(fixedFailure,
                        assertThrows(IllegalStateException.class, () -> client.post("payload".getBytes(StandardCharsets.UTF_8), String.class)));
                assertEquals(1, connection.disconnectCalls.get());
                assertEquals(0, connection.getOutputStreamCalls.get());
                assertEquals(0, active.get());
            }
        }

        // (4) setChunkedStreamingMode throws IllegalStateException.
        {
            final IllegalStateException chunkedFailure = new IllegalStateException("chunked streaming mode");
            final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/chunked").toURL()) {
                @Override
                public void setChunkedStreamingMode(final int chunklen) {
                    throw chunkedFailure;
                }
            };
            final AtomicInteger active = new AtomicInteger();
            try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/chunked"), 1, 1000, 1000,
                    HttpSettings.create().streamRequestBody(true), active)) {
                assertSame(chunkedFailure, assertThrows(IllegalStateException.class, () -> client.post(Map.of("k", "v"), String.class)));
                assertEquals(1, connection.disconnectCalls.get());
                assertEquals(0, connection.getOutputStreamCalls.get());
                assertEquals(0, active.get());
            }
        }

        // (5) Missing File fails in IOUtil.newFileInputStream before getOutputStream (streaming and buffered).
        final File missingFile = dir.resolve("does-not-exist.bin").toFile();
        for (final boolean streaming : new boolean[] { true, false }) {
            final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/missing-file").toURL());
            final AtomicInteger active = new AtomicInteger();
            try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/missing-file"), 1, 1000, 1000,
                    HttpSettings.create().streamRequestBody(streaming), active)) {
                assertThrows(UncheckedIOException.class, () -> client.post(missingFile, String.class));
                assertEquals(1, connection.disconnectCalls.get(), "missing file streaming=" + streaming);
                assertEquals(0, connection.getOutputStreamCalls.get(), "missing file streaming=" + streaming);
                assertEquals(0, active.get());
            }
        }

        // (6) connection.setRequestProperty fails inside writeRequest (after openConnection returns).
        {
            final IllegalStateException propFailure = new IllegalStateException("setRequestProperty in writeRequest");
            final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/prop").toURL()) {
                @Override
                public void setRequestProperty(final String key, final String value) {
                    if (HttpHeaders.Names.CONTENT_TYPE.equalsIgnoreCase(key)) {
                        throw propFailure;
                    }
                    super.setRequestProperty(key, value);
                }
            };
            final AtomicInteger active = new AtomicInteger();
            try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/prop"), 1, 1000, 1000, null, active)) {
                assertSame(propFailure, assertThrows(IllegalStateException.class, () -> client.post("payload", String.class)));
                assertTrue(connection.requestMethodSet);
                assertEquals(1, connection.disconnectCalls.get());
                assertEquals(0, connection.getOutputStreamCalls.get());
                assertEquals(0, active.get());
            }
        }
    }

    @Test
    public void testWriteRequestDoesNotDoubleCloseOutputStreamWhenCloseThrows() throws Exception {
        for (final boolean streaming : new boolean[] { true, false }) {
            final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/close-fail").toURL()) {
                @Override
                public OutputStream getOutputStream() {
                    getOutputStreamCalls.incrementAndGet();
                    return new OutputStream() {
                        @Override
                        public void write(final int b) {
                            written.write(b);
                        }

                        @Override
                        public void close() throws IOException {
                            throw new IOException("close failure #" + outputCloseCalls.incrementAndGet());
                        }
                    };
                }
            };
            final AtomicInteger active = new AtomicInteger();
            try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/close-fail"), 1, 1000, 1000,
                    HttpSettings.create().streamRequestBody(streaming), active)) {
                final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> client.post("payload", String.class));
                final IOException cause = assertInstanceOf(IOException.class, thrown.getCause());
                assertEquals("close failure #1", cause.getMessage());
                assertEquals(0, thrown.getSuppressed().length, "streaming=" + streaming);
                assertEquals(0, cause.getSuppressed().length, "streaming=" + streaming);
                assertEquals(1, connection.outputCloseCalls.get(), "streaming=" + streaming);
                assertEquals(1, connection.disconnectCalls.get(), "streaming=" + streaming);
                assertEquals(0, active.get(), "streaming=" + streaming);
            }
        }

        // Disconnect failure is still suppressed onto the primary close failure without closing os a second time.
        final IllegalStateException disconnectFailure = new IllegalStateException("disconnect failure");
        final RecordingConnection connection = new RecordingConnection(URI.create("http://example.test/close-disconnect-fail").toURL()) {
            @Override
            public OutputStream getOutputStream() {
                getOutputStreamCalls.incrementAndGet();
                return new OutputStream() {
                    @Override
                    public void write(final int b) {
                        written.write(b);
                    }

                    @Override
                    public void close() throws IOException {
                        throw new IOException("close failure #" + outputCloseCalls.incrementAndGet());
                    }
                };
            }
        };
        connection.disconnectFailure = disconnectFailure;
        final AtomicInteger active = new AtomicInteger();
        try (HttpClient client = HttpClient.create(urlFor(connection, "http://example.test/close-disconnect-fail"), 1, 1000, 1000, null, active)) {
            final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> client.post("payload", String.class));
            final IOException cause = assertInstanceOf(IOException.class, thrown.getCause());
            assertEquals("close failure #1", cause.getMessage());
            assertEquals(List.of(disconnectFailure), List.of(cause.getSuppressed()));
            assertEquals(1, connection.outputCloseCalls.get());
            assertEquals(1, connection.disconnectCalls.get());
            assertEquals(0, active.get());
        }
    }

    // ---- Finding #87: Null charset in HttpUtil.readErrorResponse defaults to DEFAULT_CHARSET (UTF-8) ----

    @Test
    public void testReadErrorResponseNullCharsetDefaultsToUtf8() throws Exception {
        final String expected = "error caf\u00e9 \u4e2d";
        final byte[] utf8Bytes = expected.getBytes(StandardCharsets.UTF_8);

        // Plain body with null charset.
        final AtomicBoolean plainClosed = new AtomicBoolean();
        final HttpResponseException plainError = HttpUtil.readErrorResponse("http://example.test/err", 500, "Server Error", Map.of(),
                () -> new ByteArrayInputStream(utf8Bytes) {
                    @Override
                    public void close() {
                        plainClosed.set(true);
                    }
                }, ContentFormat.NONE, null);
        assertEquals(500, plainError.statusCode());
        assertEquals(expected, plainError.responseBody());
        assertEquals(0, plainError.getSuppressed().length);
        assertTrue(plainClosed.get());

        // Compressed body with null charset.
        final AtomicBoolean gzipClosed = new AtomicBoolean();
        final byte[] gzipped = gzip(utf8Bytes);
        final HttpResponseException gzipError = HttpUtil.readErrorResponse("http://example.test/err-gz", 502, "Bad Gateway", Map.of(),
                () -> new ByteArrayInputStream(gzipped) {
                    @Override
                    public void close() {
                        gzipClosed.set(true);
                    }
                }, ContentFormat.JSON_GZIP, null);
        assertEquals(502, gzipError.statusCode());
        assertEquals(expected, gzipError.responseBody());
        assertEquals(0, gzipError.getSuppressed().length);
        assertTrue(gzipClosed.get());

        // Null source or null stream with null charset.
        final HttpResponseException nullSource = HttpUtil.readErrorResponse("http://example.test/none", 404, "Not Found", Map.of(), null, ContentFormat.NONE,
                null);
        assertEquals("", nullSource.responseBody());
        assertEquals(0, nullSource.getSuppressed().length);

        final HttpResponseException nullStream = HttpUtil.readErrorResponse("http://example.test/null", 404, "Not Found", Map.of(), () -> null,
                ContentFormat.NONE, null);
        assertEquals("", nullStream.responseBody());
        assertEquals(0, nullStream.getSuppressed().length);
    }

    // ---- Findings #88 & #206: OkHttpRequest.execute suppresses stream & response close failures and error-body failures ----

    @Test
    public void testOkHttpExecuteSuppresses2xxStreamAndResponseCloseFailures() {
        // String result: IOException during read (wrapped as UncheckedIOException by IOUtil.readAllToString),
        // with IOException / RuntimeException / AssertionError on stream close and distinct failure on ResponseBody.close().
        for (final Throwable streamCloseFailure : new Throwable[] { new IOException("stream close io"), new IllegalStateException("stream close runtime"),
                new AssertionError("stream close error") }) {
            final IOException readFailure = new IOException("read failed");
            final IllegalStateException respCloseFailure = new IllegalStateException("resp close failed");
            final AtomicInteger streamCloses = new AtomicInteger();
            final AtomicInteger respCloses = new AtomicInteger();

            final OkHttpClient client = interceptingOkHttpClient(200, "OK", "text/plain; charset=UTF-8", null,
                    failingResponseBody("text/plain; charset=UTF-8", null, readFailure, streamCloseFailure, respCloseFailure, streamCloses, respCloses));
            try {
                final UncheckedIOException thrown = assertThrows(UncheckedIOException.class,
                        () -> OkHttpRequest.create("http://example.test/ok", client).get(String.class));
                assertSame(readFailure, thrown.getCause());
                assertEquals(List.of(streamCloseFailure, respCloseFailure), List.of(thrown.getSuppressed()));
                assertEquals(1, streamCloses.get());
                assertEquals(1, respCloses.get());
            } finally {
                shutdownOkHttpClient(client);
            }
        }

        // JSON Map result: PushbackInputStream.read() throws checked IOException directly before OkHttpRequest wraps it.
        {
            final IOException readFailure = new IOException("json read failed");
            final AssertionError streamCloseFailure = new AssertionError("json stream close error");
            final AtomicInteger streamCloses = new AtomicInteger();
            final AtomicInteger respCloses = new AtomicInteger();

            final OkHttpClient client = interceptingOkHttpClient(200, "OK", "application/json; charset=UTF-8", null,
                    failingResponseBody("application/json; charset=UTF-8", null, readFailure, streamCloseFailure, null, streamCloses, respCloses));
            try {
                final UncheckedIOException thrown = assertThrows(UncheckedIOException.class,
                        () -> OkHttpRequest.create("http://example.test/json", client).get(Map.class));
                assertSame(readFailure, thrown.getCause());
                assertEquals(List.of(streamCloseFailure), List.of(readFailure.getSuppressed()));
                assertEquals(1, streamCloses.get());
                assertEquals(1, respCloses.get());
            } finally {
                shutdownOkHttpClient(client);
            }
        }

        // RuntimeException and Error during read with AssertionError during close: primary must never be replaced.
        for (final Throwable readFailure : new Throwable[] { new IllegalStateException("read runtime"), new AssertionError("read error") }) {
            final AssertionError streamCloseFailure = new AssertionError("stream close error");
            final AtomicInteger streamCloses = new AtomicInteger();
            final AtomicInteger respCloses = new AtomicInteger();

            final OkHttpClient client = interceptingOkHttpClient(200, "OK", "text/plain; charset=UTF-8", null,
                    failingResponseBody("text/plain; charset=UTF-8", null, readFailure, streamCloseFailure, null, streamCloses, respCloses));
            try {
                final Throwable thrown = assertThrows(readFailure.getClass(),
                        () -> OkHttpRequest.create("http://example.test/fatal", client).get(String.class));
                assertSame(readFailure, thrown);
                assertEquals(List.of(streamCloseFailure), List.of(thrown.getSuppressed()));
                assertEquals(1, streamCloses.get());
                assertEquals(1, respCloses.get());
            } finally {
                shutdownOkHttpClient(client);
            }
        }

        // 2xx compressed response failing in wrapInputStream (corrupt gzip header) with AssertionError on close.
        {
            final AssertionError streamCloseFailure = new AssertionError("gzip stream close error");
            final AtomicInteger streamCloses = new AtomicInteger();
            final AtomicInteger respCloses = new AtomicInteger();

            final OkHttpClient client = interceptingOkHttpClient(200, "OK", "text/plain; charset=UTF-8", "gzip",
                    failingResponseBody("text/plain; charset=UTF-8", new byte[] { 1, 2, 3 }, null, streamCloseFailure, null, streamCloses, respCloses));
            try {
                final UncheckedIOException thrown = assertThrows(UncheckedIOException.class,
                        () -> OkHttpRequest.create("http://example.test/bad-gzip", client).get(String.class));
                assertEquals(List.of(streamCloseFailure), List.of(thrown.getSuppressed()));
                assertEquals(1, streamCloses.get());
                assertEquals(1, respCloses.get());
            } finally {
                shutdownOkHttpClient(client);
            }
        }
    }

    @Test
    public void testOkHttpExecuteSuppressesErrorBodyReadDecompressAndCloseFailures() {
        // (1) Error body read fails and stream close throws AssertionError: both suppressed on HttpResponseException.
        {
            final IOException readFailure = new IOException("error body read");
            final AssertionError streamCloseFailure = new AssertionError("error body close");
            final AtomicInteger streamCloses = new AtomicInteger();
            final AtomicInteger respCloses = new AtomicInteger();

            final OkHttpClient client = interceptingOkHttpClient(503, "Service Unavailable", "text/plain; charset=UTF-8", null,
                    failingResponseBody("text/plain; charset=UTF-8", null, readFailure, streamCloseFailure, null, streamCloses, respCloses));
            try {
                final HttpResponseException error = assertThrows(HttpResponseException.class,
                        () -> OkHttpRequest.create("http://example.test/err", client).get(String.class));
                assertEquals(503, error.statusCode());
                assertEquals("", error.responseBody());
                assertEquals(List.of(readFailure, streamCloseFailure), List.of(error.getSuppressed()));
                assertEquals(1, streamCloses.get());
                assertEquals(1, respCloses.get());
            } finally {
                shutdownOkHttpClient(client);
            }
        }

        // (2) Error body decompression fails (corrupt gzip) and raw stream close fails: both suppressed on HttpResponseException.
        {
            final IOException streamCloseFailure = new IOException("corrupt gzip close");
            final AtomicInteger streamCloses = new AtomicInteger();
            final AtomicInteger respCloses = new AtomicInteger();

            final OkHttpClient client = interceptingOkHttpClient(500, "Server Error", "text/plain; charset=UTF-8", "gzip",
                    failingResponseBody("text/plain; charset=UTF-8", new byte[] { 1, 2, 3 }, null, streamCloseFailure, null, streamCloses, respCloses));
            try {
                final HttpResponseException error = assertThrows(HttpResponseException.class,
                        () -> OkHttpRequest.create("http://example.test/err-gzip", client).get(String.class));
                assertEquals(500, error.statusCode());
                assertEquals("", error.responseBody());
                assertEquals(2, error.getSuppressed().length);
                assertInstanceOf(UncheckedIOException.class, error.getSuppressed()[0]);
                assertSame(streamCloseFailure, error.getSuppressed()[1]);
                assertEquals(1, streamCloses.get());
                assertEquals(1, respCloses.get());
            } finally {
                shutdownOkHttpClient(client);
            }
        }

        // (3) Error body reads cleanly, and ResponseBody.close() throws when OkHttpRequest.execute closes resp.
        {
            final IllegalStateException respCloseFailure = new IllegalStateException("resp close on error");
            final AtomicInteger streamCloses = new AtomicInteger();
            final AtomicInteger respCloses = new AtomicInteger();

            final OkHttpClient client = interceptingOkHttpClient(502, "Bad Gateway", "text/plain; charset=UTF-8", null, failingResponseBody(
                    "text/plain; charset=UTF-8", "bad gateway".getBytes(StandardCharsets.UTF_8), null, null, respCloseFailure, streamCloses, respCloses));
            try {
                final HttpResponseException error = assertThrows(HttpResponseException.class,
                        () -> OkHttpRequest.create("http://example.test/err-resp-close", client).get(String.class));
                assertEquals(502, error.statusCode());
                assertEquals("bad gateway", error.responseBody());
                assertEquals(List.of(respCloseFailure), List.of(error.getSuppressed()));
                assertEquals(1, streamCloses.get());
                assertEquals(1, respCloses.get());
            } finally {
                shutdownOkHttpClient(client);
            }
        }
    }

    // ---- Finding #352: HttpClient.execute suppresses 2xx response stream close failures without double-closing ----

    @Test
    public void testHttpClientExecuteSuppresses2xxResponseStreamCloseFailures() throws Exception {
        // String result: IOUtil.readAllToString wraps read IOException in UncheckedIOException.
        for (final Throwable closeFailure : new Throwable[] { new IOException("close io"), new IllegalStateException("close runtime"),
                new AssertionError("close error") }) {
            final IOException readFailure = new IOException("2xx read failed");
            final AtomicInteger closeCount = new AtomicInteger();
            final HttpURLConnection connection = mock2xxConnection("text/plain; charset=UTF-8", failingInputStream(readFailure, closeFailure, closeCount));
            final AtomicInteger active = new AtomicInteger();

            try (HttpClient client = HttpClient.create(connection.getURL(), 1, 1000, 1000, null, active)) {
                final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> client.get(String.class));
                assertSame(readFailure, thrown.getCause());
                assertEquals(List.of(closeFailure), List.of(thrown.getSuppressed()));
                assertEquals(1, closeCount.get());
                assertEquals(0, active.get());
            }
        }

        // JSON Map result: PushbackInputStream.read() throws checked IOException directly.
        {
            final IOException readFailure = new IOException("2xx json read failed");
            final AssertionError closeFailure = new AssertionError("2xx json close error");
            final AtomicInteger closeCount = new AtomicInteger();
            final HttpURLConnection connection = mock2xxConnection("application/json; charset=UTF-8",
                    failingInputStream(readFailure, closeFailure, closeCount));
            final AtomicInteger active = new AtomicInteger();

            try (HttpClient client = HttpClient.create(connection.getURL(), 1, 1000, 1000, null, active)) {
                final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> client.get(Map.class));
                assertSame(readFailure, thrown.getCause());
                assertEquals(List.of(closeFailure), List.of(readFailure.getSuppressed()));
                assertEquals(1, closeCount.get());
                assertEquals(0, active.get());
            }
        }

        // RuntimeException and Error during read with AssertionError on close.
        for (final Throwable readFailure : new Throwable[] { new IllegalStateException("2xx runtime"), new AssertionError("2xx error") }) {
            final AssertionError closeFailure = new AssertionError("2xx close error");
            final AtomicInteger closeCount = new AtomicInteger();
            final HttpURLConnection connection = mock2xxConnection("text/plain; charset=UTF-8", failingInputStream(readFailure, closeFailure, closeCount));
            final AtomicInteger active = new AtomicInteger();

            try (HttpClient client = HttpClient.create(connection.getURL(), 1, 1000, 1000, null, active)) {
                final Throwable thrown = assertThrows(readFailure.getClass(), () -> client.get(String.class));
                assertSame(readFailure, thrown);
                assertEquals(List.of(closeFailure), List.of(thrown.getSuppressed()));
                assertEquals(1, closeCount.get());
                assertEquals(0, active.get());
            }
        }
    }

    // ---- Finding #353: HttpUtil.getInputStream suppresses close failures on raw-stream and error-stream branches ----

    @Test
    public void testHttpUtilGetInputStreamSuppressesCloseFailuresOnRawStreamBranch() throws Exception {
        for (final Throwable closeFailure : new Throwable[] { new IOException("raw close io"), new IllegalStateException("raw close runtime"),
                new AssertionError("raw close error") }) {
            // (a) Corrupt gzip bytes -> UncheckedIOException from wrapInputStream, with closeFailure suppressed.
            final AtomicInteger corruptCloses = new AtomicInteger();
            final HttpURLConnection corruptConn = mock(HttpURLConnection.class);
            when(corruptConn.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[] { 1, 2, 3 }) {
                @Override
                public void close() throws IOException {
                    corruptCloses.incrementAndGet();
                    rethrow(closeFailure);
                }
            });
            final UncheckedIOException wrapped = assertThrows(UncheckedIOException.class, () -> HttpUtil.getInputStream(corruptConn, ContentFormat.JSON_GZIP));
            assertEquals(List.of(closeFailure), List.of(wrapped.getSuppressed()));
            assertEquals(1, corruptCloses.get());

            // (b) LinkageError from read() during wrapInputStream -> Error propagates with closeFailure suppressed.
            final NoClassDefFoundError linkageError = new NoClassDefFoundError("missing codec");
            final AtomicInteger errorCloses = new AtomicInteger();
            final HttpURLConnection errorConn = mock(HttpURLConnection.class);
            when(errorConn.getInputStream()).thenReturn(failingInputStream(linkageError, closeFailure, errorCloses));
            final LinkageError thrownError = assertThrows(LinkageError.class, () -> HttpUtil.getInputStream(errorConn, ContentFormat.JSON_GZIP));
            assertSame(linkageError, thrownError);
            assertEquals(List.of(closeFailure), List.of(thrownError.getSuppressed()));
            assertEquals(1, errorCloses.get());
        }
    }

    @Test
    public void testHttpUtilGetInputStreamSuppressesCloseFailuresOnErrorStreamBranch() throws Exception {
        for (final Throwable closeFailure : new Throwable[] { new IOException("error stream close io"), new IllegalStateException("error stream close runtime"),
                new AssertionError("error stream close error") }) {
            // (a) Corrupt gzip error stream -> UncheckedIOException with [closeFailure, initialIo] suppressed.
            final IOException initialIo = new IOException("HTTP 500");
            final AtomicInteger corruptCloses = new AtomicInteger();
            final HttpURLConnection corruptConn = mock(HttpURLConnection.class);
            when(corruptConn.getInputStream()).thenThrow(initialIo);
            when(corruptConn.getErrorStream()).thenReturn(new ByteArrayInputStream(new byte[] { 1, 2, 3 }) {
                @Override
                public void close() throws IOException {
                    corruptCloses.incrementAndGet();
                    rethrow(closeFailure);
                }
            });
            final UncheckedIOException wrapped = assertThrows(UncheckedIOException.class, () -> HttpUtil.getInputStream(corruptConn, ContentFormat.JSON_GZIP));
            assertEquals(List.of(closeFailure, initialIo), List.of(wrapped.getSuppressed()));
            assertEquals(1, corruptCloses.get());

            // (b) LinkageError on error stream wrap -> Error propagates with [closeFailure, initialIo] suppressed.
            final IOException initialIo2 = new IOException("HTTP 502");
            final NoClassDefFoundError linkageError = new NoClassDefFoundError("missing error codec");
            final AtomicInteger errorCloses = new AtomicInteger();
            final HttpURLConnection errorConn = mock(HttpURLConnection.class);
            when(errorConn.getInputStream()).thenThrow(initialIo2);
            when(errorConn.getErrorStream()).thenReturn(failingInputStream(linkageError, closeFailure, errorCloses));
            final LinkageError thrownError = assertThrows(LinkageError.class, () -> HttpUtil.getInputStream(errorConn, ContentFormat.JSON_GZIP));
            assertSame(linkageError, thrownError);
            assertEquals(List.of(closeFailure, initialIo2), List.of(thrownError.getSuppressed()));
            assertEquals(1, errorCloses.get());
        }
    }

    // ---- Findings #354 & #269: 4-digit-year dd-MMM-yyyy HH:mm:ss z formats and documented fallback behavior ----

    @Test
    public void testHttpDateParseFourDigitYearHyphenatedFormatsAndFallback() {
        final Date nov1994 = HttpUtil.HttpDate.parse("Sun, 06 Nov 1994 08:49:37 GMT");
        assertNotNull(nov1994);
        for (final String value : List.of("Sun, 06-Nov-1994 08:49:37 GMT", "Sun 06-Nov-1994 08:49:37 GMT", "Sun,06-Nov-1994 08:49:37 GMT",
                "Mon, 06-Nov-1994 10:49:37 +0200", "Sun, 06 Nov 1994 08:49:37 GMT trailing", "Mon, 06 Nov 1994 08:49:37 GMT")) {
            assertEquals(nov1994, HttpUtil.HttpDate.parse(value), value);
        }

        assertEquals(new Date(0), HttpUtil.HttpDate.parse("Thu, 01-Jan-1970 00:00:00 GMT"));
        assertEquals(HttpUtil.HttpDate.parse("Wed, 21 Oct 2015 07:28:00 GMT"), HttpUtil.HttpDate.parse("Wed, 21-Oct-2015 07:28:00 GMT"));
        assertEquals(HttpUtil.HttpDate.parse("Fri, 31 Dec 1999 23:59:59 GMT"), HttpUtil.HttpDate.parse("Fri, 31-Dec-1999 23:59:59 GMT"));
        assertEquals(HttpUtil.HttpDate.parse("Wed, 01 Jan 2020 00:00:00 GMT"), HttpUtil.HttpDate.parse("Wed, 01-Jan-2020 00:00:00 GMT"));
        assertFalse(HttpUtil.HttpDate.parse("Wed, 01-Jan-2020 00:00:00 GMT").equals(HttpUtil.HttpDate.parse("Wed, 01-Jan-1920 00:00:00 GMT")));
    }

    // ---- helpers ----

    private static URL urlFor(final HttpURLConnection connection, final String spec) throws Exception {
        return new URL(null, spec, new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(final URL ignored) {
                return connection;
            }
        });
    }

    private static HttpURLConnection mock2xxConnection(final String contentType, final InputStream bodyStream) throws Exception {
        final HttpURLConnection connection = mock(HttpURLConnection.class);
        final URL url = urlFor(connection, "http://example.test/ok");
        when(connection.getURL()).thenReturn(url);
        when(connection.getResponseCode()).thenReturn(200);
        when(connection.getResponseMessage()).thenReturn("OK");
        when(connection.getHeaderFields()).thenReturn(Map.of("Content-Type", List.of(contentType)));
        doReturn(bodyStream).when(connection).getInputStream();
        return connection;
    }

    private static InputStream failingInputStream(final Throwable readFailure, final Throwable closeFailure, final AtomicInteger closeCount) {
        return new InputStream() {
            @Override
            public int read() throws IOException {
                rethrow(readFailure);
                return -1;
            }

            @Override
            public int read(final byte[] b, final int off, final int len) throws IOException {
                rethrow(readFailure);
                return -1;
            }

            @Override
            public void close() throws IOException {
                closeCount.incrementAndGet();
                rethrow(closeFailure);
            }
        };
    }

    private static OkHttpClient interceptingOkHttpClient(final int code, final String message, final String contentType, final String contentEncoding,
            final ResponseBody body) {
        return new OkHttpClient.Builder().addInterceptor(chain -> {
            final Response.Builder builder = new Response.Builder().request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(message)
                    .header("Content-Type", contentType)
                    .body(body);
            if (contentEncoding != null) {
                builder.header("Content-Encoding", contentEncoding);
            }
            return builder.build();
        }).build();
    }

    private static ResponseBody failingResponseBody(final String mediaType, final byte[] initialBytes, final Throwable readFailure,
            final Throwable streamCloseFailure, final Throwable respCloseFailure, final AtomicInteger streamCloses, final AtomicInteger respCloses) {
        final Buffer delegate = new Buffer();
        if (initialBytes != null) {
            delegate.write(initialBytes);
        }
        final BufferedSource source = Okio.buffer(new ForwardingSource(delegate) {
            @Override
            public long read(final Buffer sink, final long byteCount) throws IOException {
                if (readFailure != null) {
                    rethrow(readFailure);
                }
                return super.read(sink, byteCount);
            }

            @Override
            public void close() throws IOException {
                streamCloses.incrementAndGet();
                super.close();
                if (streamCloseFailure != null) {
                    rethrow(streamCloseFailure);
                }
            }
        });
        return new ResponseBody() {
            @Override
            public MediaType contentType() {
                return MediaType.get(mediaType);
            }

            @Override
            public long contentLength() {
                return -1;
            }

            @Override
            public BufferedSource source() {
                return source;
            }

            @Override
            public void close() {
                respCloses.incrementAndGet();
                super.close();
                if (respCloseFailure instanceof RuntimeException runtime) {
                    throw runtime;
                }
                if (respCloseFailure instanceof Error error) {
                    throw error;
                }
            }
        };
    }

    private static void shutdownOkHttpClient(final OkHttpClient client) {
        client.dispatcher().executorService().shutdownNow();
        client.connectionPool().evictAll();
    }

    private static void rethrow(final Throwable failure) throws IOException {
        if (failure instanceof IOException io) {
            throw io;
        }
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }

    private static byte[] gzip(final byte[] bytes) throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(bytes);
        }
        return output.toByteArray();
    }

    private static class RecordingConnection extends HttpURLConnection {
        final AtomicInteger disconnectCalls = new AtomicInteger();
        final AtomicInteger getOutputStreamCalls = new AtomicInteger();
        final AtomicInteger outputCloseCalls = new AtomicInteger();
        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        boolean requestMethodSet;
        RuntimeException disconnectFailure;

        RecordingConnection(final URL url) {
            super(url);
        }

        @Override
        public void setRequestMethod(final String method) throws java.net.ProtocolException {
            super.setRequestMethod(method);
            requestMethodSet = true;
        }

        @Override
        public void connect() {
        }

        @Override
        public void disconnect() {
            disconnectCalls.incrementAndGet();
            if (disconnectFailure != null) {
                throw disconnectFailure;
            }
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public OutputStream getOutputStream() {
            getOutputStreamCalls.incrementAndGet();
            return new OutputStream() {
                @Override
                public void write(final int b) {
                    written.write(b);
                }

                @Override
                public void close() {
                    outputCloseCalls.incrementAndGet();
                }
            };
        }
    }
}
