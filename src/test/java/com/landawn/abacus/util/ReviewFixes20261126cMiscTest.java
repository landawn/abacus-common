package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.AccessFieldByMethod;
import com.landawn.abacus.exception.HttpResponseException;
import com.landawn.abacus.http.ContentFormat;
import com.landawn.abacus.http.HttpRequest;
import com.landawn.abacus.http.HttpSettings;
import com.landawn.abacus.http.HttpUtil;
import com.landawn.abacus.http.OkHttpRequest;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.pool.AbstractPool;
import com.landawn.abacus.pool.ActivityPrint;
import com.landawn.abacus.pool.EvictionPolicy;
import com.landawn.abacus.pool.KeyedObjectPool;
import com.landawn.abacus.pool.ObjectPool;
import com.landawn.abacus.pool.PoolFactory;
import com.landawn.abacus.pool.Poolable;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests for the 2026-11-26 review-2 fix round (helper E-misc): HttpDate weekday separators, all-or-nothing
 * {@code Beans.mergeInto}, the pool destroy paths, and the HTTP compression reconcile/decompression split.
 */
public class ReviewFixes20261126cMiscTest extends TestBase {

    // ---------------------------------------------------------------- #14 HttpDate.parse weekday separators

    @Test
    public void testHttpDateParseAcceptsSpacesAroundSingleWeekdayComma() {
        final Date expected = HttpUtil.HttpDate.parse("Sun, 06 Nov 1994 08:49:37 GMT");
        assertNotNull(expected);

        // One comma with any spacing before and after it is accepted, as in r148.
        assertEquals(expected, HttpUtil.HttpDate.parse("Sun , 06 Nov 1994 08:49:37 GMT"));
        assertEquals(expected, HttpUtil.HttpDate.parse("Sun ,06 Nov 1994 08:49:37 GMT"));
        assertEquals(expected, HttpUtil.HttpDate.parse("Mon ,06 Nov 1994 08:49:37 GMT"));
        assertEquals(expected, HttpUtil.HttpDate.parse("Sun,06 Nov 1994 08:49:37 GMT"));
        assertEquals(expected, HttpUtil.HttpDate.parse("Sun  ,  06 Nov 1994 08:49:37 GMT"));

        // A repeated comma or a missing separator is still rejected.
        assertNull(HttpUtil.HttpDate.parse("Sun,, 06 Nov 1994 08:49:37 GMT"));
        assertNull(HttpUtil.HttpDate.parse("Sun , , 06 Nov 1994 08:49:37 GMT"));
        assertNull(HttpUtil.HttpDate.parse("Sun06 Nov 1994 08:49:37 GMT"));
    }

    // ---------------------------------------------------------------- #30 Beans.mergeInto all-or-nothing

    @AccessFieldByMethod
    public static class ThrowingSource {
        private String a = "A";
        private String b = "B";

        public String getA() {
            return a;
        }

        public void setA(final String a) {
            this.a = a;
        }

        public String getB() {
            throw new IllegalStateException("getB fails");
        }

        public void setB(final String b) {
            this.b = b;
        }
    }

    public static class MergeTarget {
        private String a = "oldA";
        private String b = "oldB";

        public String getA() {
            return a;
        }

        public void setA(final String a) {
            this.a = a;
        }

        public String getB() {
            return b;
        }

        public void setB(final String b) {
            this.b = b;
        }
    }

    private static void assertUntouched(final MergeTarget target) {
        assertEquals("oldA", target.getA());
        assertEquals("oldB", target.getB());
    }

    @Test
    public void testMergeIntoLeavesTargetUntouchedWhenSourceGetterThrows() {
        assertEquals(N.asList("a", "b"), Beans.getPropNameList(ThrowingSource.class));

        final MergeTarget t2 = new MergeTarget();
        assertThrows(RuntimeException.class, () -> Beans.mergeInto(new ThrowingSource(), t2));
        assertUntouched(t2);

        final MergeTarget t3 = new MergeTarget();
        assertThrows(RuntimeException.class, () -> Beans.mergeInto(new ThrowingSource(), t3, (x, y) -> x));
        assertUntouched(t3);

        final MergeTarget t3SelectFirst = new MergeTarget();
        assertThrows(RuntimeException.class, () -> Beans.mergeInto(new ThrowingSource(), t3SelectFirst, Fn.selectFirst()));
        assertUntouched(t3SelectFirst);

        final MergeTarget t4 = new MergeTarget();
        assertThrows(RuntimeException.class, () -> Beans.mergeInto(new ThrowingSource(), t4, true, null));
        assertUntouched(t4);

        final MergeTarget t5 = new MergeTarget();
        assertThrows(RuntimeException.class, () -> Beans.mergeInto(new ThrowingSource(), t5, true, null, (x, y) -> x));
        assertUntouched(t5);

        // Merging still works when nothing throws.
        final MergeTarget source = new MergeTarget();
        source.setA("newA");
        source.setB(null);
        final MergeTarget target = new MergeTarget();
        Beans.mergeInto(source, target, true, null, Fn.selectFirst());
        assertEquals("newA", target.getA());
        assertNull(target.getB());
    }

    // ---------------------------------------------------------------- #60 pool destroy paths

    // An element destroyed by the keyed pool while DEBUG logging is on must still be destroyed when its activityPrint()
    // throws: the log line reads it first, and a throwing read used to escape before destroy() ran.
    @Test
    public void testKeyedPoolDestroysElementWhoseActivityPrintThrowsWithDebugLogging() {
        final String loggerName = AbstractPool.class.getName();
        final org.apache.logging.log4j.Level previous = org.apache.logging.log4j.LogManager.getLogger(loggerName).getLevel();
        org.apache.logging.log4j.core.config.Configurator.setLevel(loggerName, org.apache.logging.log4j.Level.DEBUG);

        try {
            assertTrue(LoggerFactory.getLogger(AbstractPool.class).isDebugEnabled(), "DEBUG logging could not be enabled for " + loggerName);
            final boolean[] shouldFail = { false };
            final int[] destroyCount = { 0 };
            final Poolable faulty = new Poolable() {
                private final ActivityPrint ap = new ActivityPrint(Long.MAX_VALUE, Long.MAX_VALUE);

                @Override
                public ActivityPrint activityPrint() {
                    if (shouldFail[0]) {
                        throw new IllegalStateException("activityPrint boom");
                    }
                    return ap;
                }

                @Override
                public void destroy(final Caller caller) {
                    destroyCount[0]++;
                }
            };

            final KeyedObjectPool<String, Poolable> pool = PoolFactory.createKeyedObjectPool(4, 0);

            try {
                assertTrue(pool.put("k", faulty));
                shouldFail[0] = true;

                pool.clear();
                assertEquals(1, destroyCount[0]);
                assertEquals(0, pool.size());
            } finally {
                shouldFail[0] = false;
                pool.close();
            }
        } finally {
            org.apache.logging.log4j.core.config.Configurator.setLevel(loggerName, previous);
        }
    }

    private static final class ReAddingPoolable implements Poolable {
        private final ActivityPrint liveAp = new ActivityPrint(1_000_000, 1_000_000);
        // Created up front with a 1 ms lifetime; the test sleeps before polling, so it is expired by then.
        private final ActivityPrint expiredAp = new ActivityPrint(1, 1);
        private ObjectPool<Poolable> pool;
        private boolean reAdd;
        private boolean reAdded;
        private boolean expired;
        private int destroyCount;

        @Override
        public ActivityPrint activityPrint() {
            if (reAdd) {
                reAdd = false;
                // Re-admit this very instance while it is still live, then report it expired.
                reAdded = pool.add(this);
                expired = true;
            }

            return expired ? expiredAp : liveAp;
        }

        @Override
        public void destroy(final Caller caller) {
            destroyCount++;
        }
    }

    // poll()/poll(timeout): an element whose activityPrint() re-adds itself and then reports expired is owned by the
    // re-admission; only that one is destroyed (r148 destroyed the instance twice and counted two evictions).
    @Test
    public void testPollDestroysSelfReAddingExpiredElementOnce() throws Exception {
        for (final boolean measured : new boolean[] { false, true }) {
            for (final boolean timed : new boolean[] { false, true }) {
                final ObjectPool<Poolable> pool = measured ? PoolFactory.createObjectPool(4, 0, EvictionPolicy.FIFO, false, 0.5f, 1000, e -> 10)
                        : PoolFactory.createObjectPool(4, 0);

                try {
                    final ReAddingPoolable element = new ReAddingPoolable();
                    element.pool = pool;
                    assertTrue(pool.add(element));
                    element.reAdd = true;
                    Thread.sleep(20);
                    assertTrue(element.expiredAp.isExpired());

                    final Object polled = timed ? pool.poll(10, java.util.concurrent.TimeUnit.MILLISECONDS) : pool.poll();
                    final String context = "measured=" + measured + " timed=" + timed;

                    assertTrue(element.reAdded, context);
                    assertNull(polled, context);
                    assertEquals(0, pool.size(), context);
                    assertEquals(1, element.destroyCount, context);
                    assertEquals(1, pool.stats().evictionCount(), context);
                    assertEquals(measured ? 0 : -1, pool.stats().dataSize(), context); // -1: no memory measure
                } finally {
                    pool.close();
                }
            }
        }
    }

    // ---------------------------------------------------------------- #59 HTTP compression reconcile / decompression

    private static byte[] gzip(final byte[] bytes) throws Exception {
        final ByteArrayOutputStream bos = new ByteArrayOutputStream();

        try (GZIPOutputStream out = new GZIPOutputStream(bos)) {
            out.write(bytes);
        }

        return bos.toByteArray();
    }

    // settings(JSON_GZIP | XML_LZ4).formBody(map) sends the form body, still compressed with gzip / lz4 (r148 sent the
    // map serialized as JSON / XML under the form Content-Type).
    @Test
    public void testFormBodyKeepsCompressionOfJsonOrXmlCompressedSettings() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                final byte[] raw = exchange.getRequestBody().readAllBytes();
                final String contentEncoding = exchange.getRequestHeaders().getFirst("Content-Encoding");
                final String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                String body;

                try {
                    InputStream in = new ByteArrayInputStream(raw);

                    if ("gzip".equalsIgnoreCase(contentEncoding)) {
                        in = new GZIPInputStream(in);
                    } else if ("lz4".equalsIgnoreCase(contentEncoding)) {
                        in = HttpUtil.wrapInputStream(in, ContentFormat.LZ4);
                    }

                    body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                } catch (final Exception e) {
                    body = "<undecodable " + e + ">";
                }

                final byte[] out = ("CT=" + contentType + "|CE=" + contentEncoding + "|BODY=" + body).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(200, out.length);
                exchange.getResponseBody().write(out);
            } finally {
                exchange.close();
            }
        });
        server.start();

        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            final Map<String, Object> form = new LinkedHashMap<>();
            form.put("a", "1");
            form.put("b", "2");

            final String gzipResult = HttpRequest.url(url)
                    .settings(HttpSettings.create().setContentFormat(ContentFormat.JSON_GZIP))
                    .formBody(form)
                    .post(String.class);
            final String[] gzipParts = gzipResult.split("\\|", 3);
            assertTrue(gzipParts[0].startsWith("CT=application/x-www-form-urlencoded"), gzipResult);
            assertEquals("CE=gzip", gzipParts[1], gzipResult);
            assertEquals("BODY=a=1&b=2", gzipParts[2], gzipResult);

            final String lz4Result = HttpRequest.url(url)
                    .settings(HttpSettings.create().setContentFormat(ContentFormat.XML_LZ4))
                    .formBody(form)
                    .post(String.class);
            final String[] lz4Parts = lz4Result.split("\\|", 3);
            assertTrue(lz4Parts[0].startsWith("CT=application/x-www-form-urlencoded"), lz4Result);
            assertEquals("CE=lz4", lz4Parts[1], lz4Result);
            assertEquals("BODY=a=1&b=2", lz4Parts[2], lz4Result);
        } finally {
            server.stop(0);
        }
    }

    private static final List<String> KRYO_VALUE = new ArrayList<>(N.asList("x", "y", "z"));

    // Serves a gzip-compressed body: a Kryo-serialized KRYO_VALUE under "application/kryo" for a path containing
    // "kryo", otherwise "a=1&b=2" under the form media type; status 500 for a path containing "err".
    private static HttpServer startGzipResponseServer() throws Exception {
        final ByteArrayOutputStream kryoBytes = new ByteArrayOutputStream();

        if (ParserFactory.isKryoParserAvailable()) {
            ParserFactory.createKryoParser().serialize(KRYO_VALUE, kryoBytes);
        }

        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                final String path = exchange.getRequestURI().getPath();
                final int code = path.contains("err") ? 500 : 200;
                final String contentType = path.contains("kryo") ? "application/kryo" : "application/x-www-form-urlencoded";
                final byte[] out = gzip(path.contains("kryo") ? kryoBytes.toByteArray() : "a=1&b=2".getBytes(StandardCharsets.UTF_8));
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.getResponseHeaders().set("Content-Encoding", "gzip");
                exchange.sendResponseHeaders(code, out.length);
                exchange.getResponseBody().write(out);
            } catch (final Exception e) {
                throw new RuntimeException(e);
            } finally {
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    // OkHttpRequest decompresses a gzip response whose media type has no compressed ContentFormat constant (form,
    // Kryo), and a gzip error body; r148 parsed or reported the still-compressed bytes. An explicit Accept-Encoding
    // header turns off OkHttp's own transparent gzip handling, so the decompression below is OkHttpRequest's.
    @Test
    public void testOkHttpRequestDecompressesGzipFormResponse() throws Exception {
        final HttpServer server = startGzipResponseServer();

        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort();
            final Map<?, ?> formResult = OkHttpRequest.url(url + "/form").header("Accept-Encoding", "gzip").get(Map.class);
            assertEquals("1", String.valueOf(formResult.get("a")));
            assertEquals("2", String.valueOf(formResult.get("b")));
            assertEquals(2, formResult.size());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void testOkHttpRequestDecompressesGzipErrorBody() throws Exception {
        final HttpServer server = startGzipResponseServer();

        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort();
            final HttpResponseException e = assertThrows(HttpResponseException.class,
                    () -> OkHttpRequest.url(url + "/err-form").header("Accept-Encoding", "gzip").get(String.class));
            assertEquals(500, e.statusCode());
            assertEquals("a=1&b=2", e.responseBody());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void testOkHttpRequestDecompressesGzipKryoResponse() throws Exception {
        assertTrue(ParserFactory.isKryoParserAvailable(), "Kryo is a test dependency");

        final HttpServer server = startGzipResponseServer();

        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort();
            final List<?> kryoResult = OkHttpRequest.url(url + "/kryo").header("Accept-Encoding", "gzip").get(ArrayList.class);
            assertEquals(KRYO_VALUE, kryoResult);
        } finally {
            server.stop(0);
        }
    }
}
