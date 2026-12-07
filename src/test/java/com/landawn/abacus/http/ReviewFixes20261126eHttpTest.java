package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.sun.net.httpserver.HttpServer;

/**
 * Review 2026-11-26 (I1a, I1b): empty XML/JSON bodies in {@link OkHttpRequest}, and Kryo replies without a
 * Content-Type in {@link HttpClient} and {@link com.landawn.abacus.http.v2.HttpRequest}.
 */
public class ReviewFixes20261126eHttpTest extends TestBase {

    public static class Bean {
        private String name;

        public Bean() {
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    private HttpServer server;
    private String base;
    private byte[] kryoBytes;
    private byte[] gzippedKryoBytes;

    @BeforeEach
    public void startServer() throws IOException {
        if (HttpUtil.kryoParser != null) {
            final Bean bean = new Bean();
            bean.setName("kryo-bean");
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            HttpUtil.kryoParser.serialize(bean, bos);
            kryoBytes = bos.toByteArray();

            final ByteArrayOutputStream gz = new ByteArrayOutputStream();
            try (GZIPOutputStream out = new GZIPOutputStream(gz)) {
                out.write(kryoBytes);
            }
            gzippedKryoBytes = gz.toByteArray();
        }

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            final String path = ex.getRequestURI().getPath();
            ex.getRequestBody().readAllBytes();

            switch (path) {
                case "/xml204" -> {
                    ex.getResponseHeaders().set("Content-Type", "application/xml");
                    ex.sendResponseHeaders(204, -1);
                }
                case "/json204" -> {
                    ex.getResponseHeaders().set("Content-Type", "application/json");
                    ex.sendResponseHeaders(204, -1);
                }
                case "/xml200empty" -> {
                    ex.getResponseHeaders().set("Content-Type", "application/xml");
                    ex.sendResponseHeaders(200, -1);
                }
                case "/json200empty" -> {
                    ex.getResponseHeaders().set("Content-Type", "application/json");
                    ex.sendResponseHeaders(200, -1);
                }
                case "/kryoNoCT" -> {
                    ex.sendResponseHeaders(200, kryoBytes.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(kryoBytes);
                    }
                }
                case "/kryoGzipNoCT" -> {
                    ex.getResponseHeaders().set("Content-Encoding", "gzip");
                    ex.sendResponseHeaders(200, gzippedKryoBytes.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(gzippedKryoBytes);
                    }
                }
                default -> ex.sendResponseHeaders(404, -1);
            }

            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    public void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    // I1a: OkHttpRequest threw ParsingException ("Unexpected EOF in prolog") for an empty XML body.
    @Test
    public void testOkHttpRequestEmptyXmlBodyMatchesHttpClientAndV2() {
        for (final String path : new String[] { "/xml204", "/xml200empty" }) {
            final String url = base + path;
            assertNull(OkHttpRequest.url(url).get(Bean.class), path);
            assertNull(HttpClient.create(url).get(Bean.class), path);
            assertNull(com.landawn.abacus.http.v2.HttpRequest.url(url).get(Bean.class), path);
        }

        assertNull(OkHttpRequest.url(base + "/xml200empty").execute(HttpMethod.HEAD, Bean.class));
        assertNull(com.landawn.abacus.http.v2.HttpRequest.url(base + "/xml200empty").execute(HttpMethod.HEAD, Bean.class));
    }

    @Test
    public void testOkHttpRequestEmptyJsonBodyMatchesHttpClient() {
        for (final String path : new String[] { "/json204", "/json200empty" }) {
            final String url = base + path;
            assertEquals(HttpClient.create(url).get(Bean.class), OkHttpRequest.url(url).get(Bean.class), path);
        }
    }

    // I1b: the Content-Type fallback for a KRYO request format resolved to NONE (KRYO.contentType() is "").
    @Test
    public void testResponseContentFormatFallsBackToKryo() {
        assertEquals(ContentFormat.KRYO, HttpUtil.getResponseContentFormat(new HashMap<String, Object>(), ContentFormat.KRYO));
        assertEquals(ContentFormat.KRYO, HttpUtil.getResponseContentFormat(null, ContentFormat.KRYO));
    }

    @Test
    public void testHttpClientKryoResponseWithoutContentType() {
        if (HttpUtil.kryoParser == null) {
            return;
        }

        final String url = base + "/kryoNoCT";
        final HttpSettings kryo = HttpSettings.create().setContentFormat(ContentFormat.KRYO);
        assertEquals("kryo-bean", HttpClient.create(url).get(kryo, Bean.class).getName());

        final Bean request = new Bean();
        request.setName("req");
        assertEquals("kryo-bean", HttpClient.create(url).post(request, HttpSettings.create().setContentFormat(ContentFormat.KRYO), Bean.class).getName());

        // Client-level KRYO settings.
        assertEquals("kryo-bean",
                HttpClient.create(url, 1, 10_000, 10_000, HttpSettings.create().setContentFormat(ContentFormat.KRYO)).get(Bean.class).getName());

        final Bean gz = HttpClient.create(base + "/kryoGzipNoCT").get(HttpSettings.create().setContentFormat(ContentFormat.KRYO), Bean.class);
        assertNotNull(gz);
        assertEquals("kryo-bean", gz.getName());
    }

    @Test
    public void testV2HttpRequestKryoResponseWithoutContentType() {
        if (HttpUtil.kryoParser == null) {
            return;
        }

        final String url = base + "/kryoNoCT";
        assertEquals("kryo-bean", com.landawn.abacus.http.v2.HttpRequest.url(url).header("Content-Type", "application/kryo").get(Bean.class).getName());
        assertEquals("kryo-bean",
                com.landawn.abacus.http.v2.HttpRequest.url(url)
                        .header("Content-Type", "application/kryo")
                        .body(java.net.http.HttpRequest.BodyPublishers.ofByteArray(kryoBytes))
                        .post(Bean.class)
                        .getName());

        assertEquals("kryo-bean",
                com.landawn.abacus.http.v2.HttpRequest.url(base + "/kryoGzipNoCT").header("Content-Type", "application/kryo").get(Bean.class).getName());
    }

    // Reference behaviour (already correct on r151): OkHttpRequest falls back to the request's media type.
    @Test
    public void testOkHttpRequestKryoResponseWithoutContentType() {
        if (HttpUtil.kryoParser == null) {
            return;
        }

        assertEquals("kryo-bean", OkHttpRequest.url(base + "/kryoNoCT").header("Content-Type", "application/kryo").get(Bean.class).getName());
        assertEquals("kryo-bean", OkHttpRequest.url(base + "/kryoGzipNoCT").header("Content-Type", "application/kryo").get(Bean.class).getName());
    }
}
