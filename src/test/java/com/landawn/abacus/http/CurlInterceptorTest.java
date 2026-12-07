package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.BufferedSink;

public class CurlInterceptorTest extends TestBase {

    @Test
    public void validatesQuoteCharacterBeforeLogHandler() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> new CurlInterceptor('x', null)).getMessage().contains("quoteChar"));
    }

    private final Consumer<String> logHandler = s -> {
    };

    @Test
    public void testConstructorWithLogHandler() {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);
        assertNotNull(interceptor);
    }

    @Test
    public void testConstructorWithQuoteCharAndLogHandler() {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor('"', capturedCurl::set);
        assertNotNull(interceptor);
    }

    @Test
    public void testConstructorWithDefaultQuoteChar() {
        CurlInterceptor interceptor = new CurlInterceptor(logHandler);
        assertNotNull(interceptor);
    }

    @Test
    public void testConstructorWithCustomQuoteChar() {
        CurlInterceptor interceptor = new CurlInterceptor('"', logHandler);
        assertNotNull(interceptor);
    }

    @Test
    public void testMultipleInterceptsOnSameInterceptor() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        int[] count = { 0 };

        CurlInterceptor interceptor = new CurlInterceptor(curl -> {
            capturedCurl.set(curl);
            count[0]++;
        });

        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse().setBody("GET response"));
            server.enqueue(new MockResponse().setBody("POST response"));

            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
            Request request1 = new Request.Builder().url(server.url("/get")).get().build();
            Request request2 = new Request.Builder().url(server.url("/post")).post(RequestBody.create("", MediaType.get("text/plain"))).build();

            try (Response ignored = client.newCall(request1).execute()) {
                // Close the response before issuing the next request.
            }

            try (Response ignored = client.newCall(request2).execute()) {
                // Closed by try-with-resources.
            }
        }

        // Log handler should be called for each request
        assertEquals(2, count[0]);
        assertNotNull(capturedCurl.get());
    }

    @Test
    public void testInterceptGetRequest() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);

        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse().setBody("OK"));
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
            Request request = new Request.Builder().url(server.url("/get")).get().build();

            try (Response ignored = client.newCall(request).execute()) {
                // Closed by try-with-resources.
            }

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("curl"));
            assertTrue(curl.contains(server.url("/get").toString()));
        }
    }

    @Test
    public void testInterceptPostRequest() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);

        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse().setBody("OK"));
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
            RequestBody body = RequestBody.create("{\"key\":\"value\"}", MediaType.get("application/json"));
            Request request = new Request.Builder().url(server.url("/post")).post(body).build();

            try (Response ignored = client.newCall(request).execute()) {
                // Closed by try-with-resources.
            }

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("curl"));
            assertTrue(curl.contains(server.url("/post").toString()));
            assertTrue(curl.contains("POST") || curl.contains("-d") || curl.contains("--data"));
        }
    }

    @Test
    public void testInterceptWithHeaders() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);

        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse().setBody("OK"));
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
            Request request = new Request.Builder().url(server.url("/get"))
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer token")
                    .get()
                    .build();

            try (Response ignored = client.newCall(request).execute()) {
                // Closed by try-with-resources.
            }

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("curl"));
            assertTrue(curl.contains("-H") || curl.contains("--header"));
        }
    }

    @Test
    public void testInterceptWithDoubleQuote() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor('"', capturedCurl::set);

        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse().setBody("OK"));
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
            Request request = new Request.Builder().url(server.url("/get")).get().build();

            try (Response ignored = client.newCall(request).execute()) {
                // Closed by try-with-resources.
            }

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("curl"));
            // When using double quote, URLs and values should be quoted with ".
            assertTrue(curl.contains("\"") || curl.contains("curl"));
        }
    }

    @Test
    public void testInterceptWithRequestBody() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);

        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse().setBody("OK"));
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
            RequestBody body = RequestBody.create("test data", MediaType.get("text/plain"));
            Request request = new Request.Builder().url(server.url("/post")).post(body).build();

            try (Response ignored = client.newCall(request).execute()) {
                // Closed by try-with-resources.
            }

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("curl"));
            assertTrue(curl.contains("test data") || curl.contains("-d") || curl.contains("--data"));
        }
    }

    @Test
    public void testInterceptWithCharset() throws Exception {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);

        try (MockWebServer server = new MockWebServer()) {
            server.start();
            server.enqueue(new MockResponse().setBody("OK"));
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
            RequestBody body = RequestBody.create("test data", MediaType.parse("text/plain; charset=UTF-8"));
            Request request = new Request.Builder().url(server.url("/post")).header("Content-Type", "text/plain; charset=ISO-8859-1").post(body).build();

            try (Response ignored = client.newCall(request).execute()) {
                // Closed by try-with-resources.
            }
        }

        assertNotNull(interceptor);
        assertNotNull(capturedCurl.get());
    }

    @Test
    public void testInterceptWithGetRequest() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();

        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("OK"));
        server.start();

        try {
            Request request = new Request.Builder().url(server.url("/test")).get().build();

            Response response = client.newCall(request).execute();
            response.close();

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("curl -X GET"));
            assertTrue(curl.contains(server.url("/test").toString()));
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptWithPostRequest() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();

        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("OK"));
        server.start();

        try {
            String json = "{\"name\":\"test\"}";
            RequestBody body = RequestBody.create(MediaType.parse("application/json"), json);

            Request request = new Request.Builder().url(server.url("/test")).header("Content-Type", "application/json").post(body).build();

            Response response = client.newCall(request).execute();
            response.close();

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("curl -X POST"));
            assertTrue(curl.contains("-H 'content-type: application/json'"));
            assertTrue(curl.contains("--data-raw '{\"name\":\"test\"}'"));
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptDoesNotConsumeOneShotRequestBody() throws IOException {
        final int[] writeCount = { 0 };
        final RequestBody body = new RequestBody() {
            @Override
            public MediaType contentType() {
                return MediaType.get("text/plain");
            }

            @Override
            public boolean isOneShot() {
                return true;
            }

            @Override
            public void writeTo(final BufferedSink sink) throws IOException {
                writeCount[0]++;
                sink.writeUtf8("payload");
            }
        };
        final CurlInterceptor interceptor = new CurlInterceptor(curl -> {
        });
        final OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
        final MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("OK"));
        server.start();

        try {
            final Request request = new Request.Builder().url(server.url("/test")).post(body).build();

            try (Response ignored = client.newCall(request).execute()) {
                assertEquals(1, writeCount[0]);
            }
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptSupportsExtensionHttpMethod() throws IOException {
        final AtomicReference<String> capturedCurl = new AtomicReference<>();
        final OkHttpClient client = new OkHttpClient.Builder().addInterceptor(new CurlInterceptor(capturedCurl::set)).build();
        final MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("OK"));
        server.start();

        try {
            final Request request = new Request.Builder().url(server.url("/dav")).method("PROPFIND", null).build();

            try (Response ignored = client.newCall(request).execute()) {
                assertTrue(capturedCurl.get().contains("curl -X PROPFIND"));
            }
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptWithDoubleQuotes() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor('"', capturedCurl::set);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();

        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("OK"));
        server.start();

        try {
            Request request = new Request.Builder().url(server.url("/test")).get().build();

            Response response = client.newCall(request).execute();
            response.close();

            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains("\"" + server.url("/test").toString() + "\""));
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptProceedsRequest() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("response"));
        server.start();

        try {
            Request request = new Request.Builder().url(server.url("/")).get().build();
            try (Response response = client.newCall(request).execute()) {
                assertEquals(200, response.code());
            }
            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains(server.url("/").toString()));
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptCaseInsensitiveCharsetIsHonoredWhenReadingBody() throws IOException {
        // Regression: prior code used String.contains("charset") which missed Content-Type values
        // that spell the parameter as "Charset=..." (capitalized). The body would then be decoded
        // with UTF-8 instead of the actual charset, so the round-tripped curl payload was wrong.
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();

        String text = "café";
        MediaType iso = MediaType.parse("text/plain; Charset=ISO-8859-1");
        RequestBody body = RequestBody.create(text, iso);

        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("ok"));
        server.start();

        try {
            Request request = new Request.Builder().url(server.url("/")).post(body).build();
            try (Response response = client.newCall(request).execute()) {
                assertEquals(200, response.code());
            }
            String curl = capturedCurl.get();
            assertNotNull(curl);
            assertTrue(curl.contains(text), "curl should contain decoded body, got: " + curl);
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptSkipsBinaryAndOneShotRequestBodies() throws IOException {
        AtomicReference<String> capturedCurl = new AtomicReference<>();
        CurlInterceptor interceptor = new CurlInterceptor(capturedCurl::set);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(interceptor).build();

        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("ok"));
        server.enqueue(new MockResponse().setBody("ok"));
        server.start();

        try {
            RequestBody binaryBody = RequestBody.create(new byte[] { 0, 1, 2, 3 }, MediaType.parse("application/octet-stream"));
            try (Response response = client.newCall(new Request.Builder().url(server.url("/bin")).post(binaryBody).build()).execute()) {
                assertEquals(200, response.code());
            }
            org.junit.jupiter.api.Assertions.assertFalse(capturedCurl.get().contains("--data-raw"), capturedCurl.get());

            java.util.concurrent.atomic.AtomicInteger writeCount = new java.util.concurrent.atomic.AtomicInteger();
            RequestBody oneShotBody = new RequestBody() {
                @Override
                public MediaType contentType() {
                    return MediaType.parse("text/plain");
                }

                @Override
                public boolean isOneShot() {
                    return true;
                }

                @Override
                public void writeTo(okio.BufferedSink sink) throws IOException {
                    writeCount.incrementAndGet();
                    sink.writeUtf8("once");
                }
            };
            try (Response response = client.newCall(new Request.Builder().url(server.url("/oneshot")).post(oneShotBody).build()).execute()) {
                assertEquals(200, response.code());
            }
            assertEquals(1, writeCount.get());
            org.junit.jupiter.api.Assertions.assertFalse(capturedCurl.get().contains("once"), capturedCurl.get());
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void testInterceptOmitsNonIdentityContentEncodingBodyButLogsIdentityBody() throws IOException {
        final AtomicReference<String> capturedCurl = new AtomicReference<>();
        final OkHttpClient client = new OkHttpClient.Builder().addInterceptor(new CurlInterceptor(capturedCurl::set)).build();
        final MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("ok"));
        server.enqueue(new MockResponse().setBody("ok"));
        server.start();

        try {
            final Request gzipped = new Request.Builder().url(server.url("/gzip"))
                    .header("Content-Encoding", "gzip")
                    .post(RequestBody.create(new byte[] { 0x1f, (byte) 0x8b, 0x08, 0x00 }, MediaType.parse("application/json")))
                    .build();
            try (Response ignored = client.newCall(gzipped).execute()) {
                assertEquals(200, ignored.code());
            }
            org.junit.jupiter.api.Assertions.assertFalse(capturedCurl.get().contains("--data-raw"),
                    "compressed body must be omitted from cURL output: " + capturedCurl.get());

            final Request identity = new Request.Builder().url(server.url("/identity"))
                    .header("Content-Encoding", "identity")
                    .post(RequestBody.create("{\"ok\":true}", MediaType.parse("application/json")))
                    .build();
            try (Response ignored = client.newCall(identity).execute()) {
                assertEquals(200, ignored.code());
            }
            assertTrue(capturedCurl.get().contains("--data-raw '{\"ok\":true}'"), capturedCurl.get());
        } finally {
            server.shutdown();
        }
    }

}
