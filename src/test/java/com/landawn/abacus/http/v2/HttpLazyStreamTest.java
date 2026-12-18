package com.landawn.abacus.http.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.Throwables;

public class HttpLazyStreamTest extends HttpRequestTestSupport {
    private static InputStream responseStream(final boolean async, final HttpClient client, final InputStream raw) throws Exception {
        final HttpRequest request = newOwnedSyncRequest(client, raw, "gzip");
        return async ? request.asyncGet(InputStream.class).get(5, TimeUnit.SECONDS) : request.get(InputStream.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void noOpReadsAndSkipsDoNotInitializeOrClose(final boolean async) throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger closes = new AtomicInteger();

        try (InputStream stream = responseStream(async, client, countingStream("not gzip".getBytes(StandardCharsets.UTF_8), closes))) {
            assertEquals(0, stream.read(new byte[0]));
            assertEquals(0, stream.read(new byte[1], 1, 0));
            assertEquals(0, stream.skip(0));
            assertEquals(0, stream.skip(-1));
            assertEquals(0, stream.available());
            assertEquals(0, closes.get());
            verify(client, never()).close();

            // A real read still reports the corrupt header and releases the raw stream and owned client.
            assertThrows(UncheckedIOException.class, stream::read);
            assertEquals(1, closes.get());
            verify(client, times(1)).close();
        }

        assertEquals(1, closes.get());
        verify(client, times(1)).close();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void invalidReadArgumentsDoNotConsumeTheBody(final boolean async) throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger closes = new AtomicInteger();

        try (InputStream stream = responseStream(async, client, countingStream("not gzip".getBytes(StandardCharsets.UTF_8), closes))) {
            assertThrows(IndexOutOfBoundsException.class, () -> stream.read(new byte[1], -1, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> stream.read(new byte[1], 0, -1));
            assertThrows(IndexOutOfBoundsException.class, () -> stream.read(new byte[1], 2, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> stream.read(new byte[1], 1, Integer.MAX_VALUE));
            assertThrows(NullPointerException.class, () -> stream.read(null, 0, 1));
            assertEquals(0, closes.get());
            verify(client, never()).close();
            assertThrows(UncheckedIOException.class, stream::read);
        }

        assertEquals(1, closes.get());
        verify(client, times(1)).close();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void availabilityDoesNotAttemptToReadAHeader(final boolean async) throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final InputStream raw = new InputStream() {
            @Override
            public int read() throws IOException {
                reads.incrementAndGet();
                throw new IOException("No response bytes are ready");
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };

        try (InputStream stream = responseStream(async, client, raw)) {
            assertEquals(0, stream.available());
            assertEquals(0, reads.get());
            assertEquals(0, closes.get());
            verify(client, never()).close();
            assertThrows(UncheckedIOException.class, stream::read);
            assertEquals(1, reads.get());
        }

        assertEquals(1, closes.get());
        verify(client, times(1)).close();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void normalReadsAndPositiveSkipsStillDecode(final boolean async) throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger closes = new AtomicInteger();

        try (InputStream stream = responseStream(async, client, countingStream(gzip("hello"), closes))) {
            assertEquals(0, stream.available());
            assertEquals(0, stream.read(new byte[0]));
            assertEquals(1, stream.skip(1));
            assertEquals('e', stream.read());
            assertTrue(stream.available() >= 0);
            assertEquals(0, stream.read(new byte[1], 0, 0));
            assertEquals(0, stream.skip(0));
            assertEquals(0, stream.skip(-1));
            assertEquals("llo", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            assertEquals(0, closes.get());
            verify(client, never()).close();
        }

        assertEquals(1, closes.get());
        verify(client, times(1)).close();
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void closedStreamRejectsOperationsBeforeDecoding(final boolean async) throws Exception {
        assertClosedStreamRejectsOperations(async, false);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void closedStreamRejectsOperationsAfterDecoding(final boolean async) throws Exception {
        assertClosedStreamRejectsOperations(async, true);
    }

    private static void assertClosedStreamRejectsOperations(final boolean async, final boolean initialize) throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger closes = new AtomicInteger();
        final InputStream stream = responseStream(async, client, countingStream(gzip("hello"), closes));

        if (initialize) {
            assertEquals('h', stream.read());
        }

        stream.close();
        assertRawStreamReleased(stream);
        assertThrows(IOException.class, stream::available);
        assertThrows(IOException.class, stream::read);
        assertThrows(IOException.class, () -> stream.read(new byte[0]));
        assertThrows(IOException.class, () -> stream.skip(0));
        assertThrows(IOException.class, () -> stream.skip(1));
        stream.close();
        assertEquals(1, closes.get());
        verify(client, times(1)).close();
    }

    // A real HTTP stream can retain queued chunks after close. Check the wrapper's
    // references directly to avoid relying on garbage collection timing.
    private static void assertRawStreamReleased(final InputStream stream) throws ReflectiveOperationException {
        for (final Field field : stream.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && InputStream.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                assertNull(field.get(stream), field.getName());
            }
        }
    }

    private static InputStream gzipWithHeaderCallback(final Throwables.Runnable<IOException> callback, final AtomicInteger closes) throws IOException {
        final InputStream bytes = new ByteArrayInputStream(gzip("hello"));
        return new InputStream() {
            private boolean first = true;

            @Override
            public int read() throws IOException {
                if (first) {
                    first = false;
                    callback.run();
                }
                return bytes.read();
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    public void readingTheHeaderCannotStartAnotherDecoder(final boolean async) throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<InputStream> response = new AtomicReference<>();
        final InputStream raw = gzipWithHeaderCallback(() -> {
            final InputStream view = response.get();
            assertEquals(0, view.available());
            assertEquals(0, view.read(new byte[0]));
            assertThrows(IllegalStateException.class, view::read);
            assertThrows(IllegalStateException.class, () -> view.skip(1));
        }, closes);

        try (InputStream stream = responseStream(async, client, raw)) {
            response.set(stream);
            assertEquals("hello", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            verify(client, never()).close();
        }
        assertEquals(1, closes.get());
        verify(client, times(1)).close();
    }

    @Test
    public void closingDuringHeaderInitializationDiscardsTheDecoderAndClosesTheBodyOnce() throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<InputStream> response = new AtomicReference<>();
        final InputStream raw = gzipWithHeaderCallback(() -> response.get().close(), closes);
        final InputStream stream = responseStream(false, client, raw);
        response.set(stream);
        assertThrows(IOException.class, stream::read);
        assertRawStreamReleased(stream);
        stream.close();
        assertEquals(1, closes.get());
        verify(client, times(1)).close();
    }

    @Test
    public void failedDecoderInitializationReleasesTheBodyAndPreservesCleanupFailures() throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final IOException primary = new IOException("header");
        final AssertionError cleanup = new AssertionError("close");
        final InputStream raw = new InputStream() {
            @Override
            public int read() throws IOException {
                throw primary;
            }

            @Override
            public void close() {
                throw cleanup;
            }
        };

        final InputStream stream = responseStream(false, client, raw);
        final UncheckedIOException failure = assertThrows(UncheckedIOException.class, stream::read);
        assertSame(primary, failure.getCause());
        assertEquals(1, failure.getSuppressed().length);
        assertSame(cleanup, failure.getSuppressed()[0]);
        assertRawStreamReleased(stream);
        assertThrows(IOException.class, stream::read);
        stream.close();
        verify(client, times(1)).close();
    }

    @Test
    public void testCompressedFormMultipleEncodingHeadersKryoStreamAndConcurrentLazyClose() throws Exception {
        final byte[] gzForm = gzip("a=1&b=2");
        final byte[] gzText = gzip("hello-multi");
        final com.sun.net.httpserver.HttpServer srv = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/gz-form", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/x-www-form-urlencoded");
            ex.getResponseHeaders().add("Content-Encoding", "gzip");
            ex.sendResponseHeaders(200, gzForm.length);
            try (java.io.OutputStream os = ex.getResponseBody()) {
                os.write(gzForm);
            }
        });
        srv.createContext("/multi-enc", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=UTF-8");
            ex.getResponseHeaders().add("Content-Encoding", "identity");
            ex.getResponseHeaders().add("Content-Encoding", "gzip");
            ex.sendResponseHeaders(200, gzText.length);
            try (java.io.OutputStream os = ex.getResponseBody()) {
                os.write(gzText);
            }
        });
        final boolean kryoAvailable = com.landawn.abacus.parser.ParserFactory.isKryoParserAvailable();
        final com.landawn.abacus.parser.KryoParser kryoParser = kryoAvailable ? com.landawn.abacus.parser.ParserFactory.createKryoParser() : null;
        srv.createContext("/kryo", ex -> {
            final java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            kryoParser.serialize(new java.util.LinkedHashMap<>(java.util.Map.of("k", "v")), bos);
            final byte[] raw = bos.toByteArray();
            ex.getResponseHeaders().add("Content-Type", "application/kryo");
            ex.sendResponseHeaders(200, raw.length);
            try (java.io.OutputStream os = ex.getResponseBody()) {
                os.write(raw);
            }
        });
        srv.createContext("/gz-kryo", ex -> {
            final java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            kryoParser.serialize(new java.util.LinkedHashMap<>(java.util.Map.of("k", "gz")), bos);
            final java.io.ByteArrayOutputStream gzBos = new java.io.ByteArrayOutputStream();
            try (java.util.zip.GZIPOutputStream gzos = new java.util.zip.GZIPOutputStream(gzBos)) {
                gzos.write(bos.toByteArray());
            }
            final byte[] gzRaw = gzBos.toByteArray();
            ex.getResponseHeaders().add("Content-Type", "application/kryo");
            ex.getResponseHeaders().add("Content-Encoding", "gzip");
            ex.sendResponseHeaders(200, gzRaw.length);
            try (java.io.OutputStream os = ex.getResponseBody()) {
                os.write(gzRaw);
            }
        });
        srv.start();

        try {
            final String base = "http://127.0.0.1:" + srv.getAddress().getPort();

            // Compressed application/x-www-form-urlencoded must decompress before decoding.
            final java.util.Map<?, ?> form = HttpRequest.url(base + "/gz-form").get(java.util.Map.class);
            assertEquals("1", form.get("a"));
            assertEquals("2", form.get("b"));

            // Multiple Content-Encoding lines must be joined rather than taking only the first.
            assertEquals("hello-multi", HttpRequest.url(base + "/multi-enc").get(String.class));

            if (kryoAvailable) {
                // Uncompressed Kryo InputStream must not be wrapped in LazyDecodingInputStream.
                try (InputStream is = HttpRequest.url(base + "/kryo").get(InputStream.class)) {
                    assertTrue(is.readAllBytes().length > 0);
                }

                // Compressed Kryo response must decompress and deserialize.
                final java.util.LinkedHashMap<?, ?> gzKryo = HttpRequest.url(base + "/gz-kryo").get(java.util.LinkedHashMap.class);
                assertEquals("gz", gzKryo.get("k"));
            }

            // Concurrent close() racing with lazy decoded() initialization must close raw stream exactly once.
            for (int iter = 0; iter < 10; iter++) {
                final HttpClient client = mock(HttpClient.class);
                final AtomicInteger closes = new AtomicInteger();
                final InputStream stream = responseStream(false, client, countingStream(gzip("concurrent-test"), closes));
                final java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
                final Thread closer = new Thread(() -> {
                    try {
                        start.await();
                        stream.close();
                    } catch (final Exception ignored) {
                    }
                });
                closer.start();
                start.countDown();
                try {
                    stream.read();
                } catch (final Exception ignored) {
                }
                closer.join(5_000);
                stream.close();
                assertEquals(1, closes.get(), "raw stream must be closed exactly once under concurrent read/close");
                verify(client, times(1)).close();
            }
        } finally {
            srv.stop(0);
        }
    }
}
