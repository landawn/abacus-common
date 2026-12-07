package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.HttpResponseException;
import com.landawn.abacus.util.ContinuableFuture;
import com.sun.net.httpserver.HttpServer;

public class HttpRequestTest extends TestBase {

    private MockWebServer server;
    private String baseUrl;
    private ExecutorService executor;

    @BeforeEach
    public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        baseUrl = server.url("/").toString();
        executor = Executors.newSingleThreadExecutor();
    }

    @AfterEach
    public void tearDown() throws IOException {
        executor.shutdownNow();
        server.shutdown();
    }

    public static class TestBean {
        public String field1;
        public String field2;

        public String getField1() {
            return field1;
        }

        public void setField1(String field1) {
            this.field1 = field1;
        }

        public String getField2() {
            return field2;
        }

        public void setField2(String field2) {
            this.field2 = field2;
        }
    }

    private static class MockWebServer {
        private ServerSocket serverSocket;
        private Thread serverThread;
        private final Queue<MockResponse> responses = new ConcurrentLinkedQueue<>();
        private final Queue<RecordedRequest> requests = new ConcurrentLinkedQueue<>();

        public void start() throws IOException {
            serverSocket = new ServerSocket(0);
            serverThread = new Thread(() -> {
                try {
                    while (!serverSocket.isClosed()) {
                        Socket socket = serverSocket.accept();
                        handleConnection(socket);
                    }
                } catch (IOException e) {
                }
            });
            serverThread.start();
        }

        private void handleConnection(Socket socket) throws IOException {
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter writer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

            String requestLine = reader.readLine();

            String line;
            int contentLength = 0;
            final Map<String, String> requestHeaders = new LinkedHashMap<>();

            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                final int colon = line.indexOf(':');

                if (colon > 0) {
                    // Header names are recorded lower-cased so lookups are case-insensitive.
                    requestHeaders.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
                }

                if (line.regionMatches(true, 0, "Content-Length:", 0, "Content-Length:".length())) {
                    contentLength = Integer.parseInt(line.substring("Content-Length:".length()).trim());
                }
            }

            final StringBuilder requestBody = new StringBuilder();
            final char[] buffer = new char[1024];

            while (contentLength > 0) {
                final int read = reader.read(buffer, 0, Math.min(contentLength, buffer.length));

                if (read < 0) {
                    break;
                }

                requestBody.append(buffer, 0, read);
                contentLength -= read;
            }

            if (requestLine != null) {
                requests.offer(new RecordedRequest(requestLine, requestHeaders, requestBody.toString()));
            }

            MockResponse response = responses.poll();
            if (response == null) {
                response = new MockResponse().setBody("Default response");
            }

            writer.println("HTTP/1.1 " + response.responseCode + " " + (response.responseCode == 200 ? "OK" : "Status"));
            writer.println("Content-Length: " + response.body.getBytes(StandardCharsets.UTF_8).length);

            for (final Map.Entry<String, String> header : response.headers.entrySet()) {
                writer.println(header.getKey() + ": " + header.getValue());
            }

            writer.println("Connection: close");
            writer.println();
            writer.print(response.body);
            writer.flush();

            socket.close();
        }

        public URL url(String path) throws MalformedURLException {
            return new URL("http://localhost:" + serverSocket.getLocalPort() + path);
        }

        public void enqueue(MockResponse response) {
            responses.offer(response);
        }

        public RecordedRequest takeRequest() {
            return requests.poll();
        }

        public void shutdown() throws IOException {
            serverSocket.close();
            try {
                serverThread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static class MockResponse {
        private String body = "";
        private int responseCode = 200;
        private final Map<String, String> headers = new LinkedHashMap<>();

        public MockResponse setBody(String body) {
            this.body = body;
            return this;
        }

        public MockResponse setResponseCode(int responseCode) {
            this.responseCode = responseCode;
            return this;
        }

        public MockResponse setHeader(String name, String value) {
            headers.put(name, value);
            return this;
        }
    }

    private static class RecordedRequest {
        private final String method;
        private final String path;
        private final Map<String, String> headers;
        private final String body;

        RecordedRequest(String requestLine, Map<String, String> headers, String body) {
            String[] parts = requestLine.split(" ");
            method = parts.length > 0 ? parts[0] : "";
            path = parts.length > 1 ? parts[1] : "";
            this.headers = headers;
            this.body = body;
        }

        public String getMethod() {
            return method;
        }

        public String getPath() {
            return path;
        }

        /**
         * Returns the value of the named request header, matched case-insensitively.
         *
         * @param name the header name
         * @return the header value, or {@code null} when the request did not carry it
         */
        public String getHeader(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        /**
         * Returns the request body exactly as it arrived on the wire.
         *
         * @return the request body; empty when there was none
         */
        public String getBody() {
            return body;
        }
    }

    @Test
    public void testCreate() {
        HttpClient client = HttpClient.create(baseUrl);
        HttpRequest request = HttpRequest.create(client);
        assertNotNull(request);
        assertThrows(IllegalArgumentException.class, () -> HttpRequest.create(null));
    }

    @Test
    public void testConnectTimeout() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.connectTimeout(0L));
        assertSame(request, request.connectTimeout(5000L));
    }

    @Test
    public void testMultipleHeaderCalls() {
        HttpRequest request = HttpRequest.url(baseUrl);
        request.header("Header1", "value1");
        request.header("Header2", "value2");
        request.header("Header3", "value3");
        assertNotNull(request);
    }

    @Test
    public void testChainedMethodCalls() {
        HttpRequest request = HttpRequest.url(baseUrl).header("Accept", "application/json").connectTimeout(5000L).readTimeout(10000L).useCaches(false);
        assertNotNull(request);
    }

    @Test
    public void testUrlStringWithTimeouts() {
        HttpRequest request = HttpRequest.url("https://api.example.com", 5000L, 10000L);
        assertNotNull(request);
    }

    @Test
    public void testConnectTimeout_Duration() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.connectTimeout(Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> request.connectTimeout(Duration.ofNanos(-1)));
    }

    @Test
    public void testUrlString() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertNotNull(request);
    }

    @Test
    public void testUrlURL() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpRequest request = HttpRequest.url(url);
        assertNotNull(request);
    }

    @Test
    public void testUrlURLWithTimeouts() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpRequest request = HttpRequest.url(url, 5000L, 10000L);
        assertNotNull(request);
    }

    @Test
    public void testSettings() {
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpSettings settings = HttpSettings.create().header("Accept", "application/json").setReadTimeout(1234);
        assertSame(request, request.settings(settings));
        assertEquals(1234, request.checkSettings().getReadTimeout());
        assertEquals("application/json", HttpHeaders.valueOf(request.checkSettings().headers().get("Accept")));
    }

    @Test
    public void testBasicAuth() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.basicAuth("user", "password"));
    }

    @Test
    public void testHeader() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.header("X-Custom-Header", "value"));
    }

    @Test
    public void testHeadersWithEmptyMap() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, String> headers = new HashMap<>();
        HttpRequest result = request.headers(headers);
        assertNotNull(result);
    }

    @Test
    public void testHeadersWithTwoParameters() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.headers("Header1", "value1", "Header2", "value2"));
    }

    @Test
    public void testHeadersWithThreeParameters() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.headers("Header1", "value1", "Header2", "value2", "Header3", "value3"));
    }

    @Test
    public void testHeadersWithMap() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, String> headers = new HashMap<>();
        headers.put("Header1", "value1");
        headers.put("Header2", "value2");
        assertSame(request, request.headers(headers));
    }

    @Test
    public void testHeadersWithHttpHeaders() {
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpHeaders headers = HttpHeaders.create().set("Header1", "value1").set("Header2", "value2");
        assertSame(request, request.setHeaders(headers));
    }

    @Test
    public void testReadTimeout() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.readTimeout(0L));
        assertSame(request, request.readTimeout(10000L));
    }

    @Test
    public void testReadTimeout_Duration() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.readTimeout(Duration.ofSeconds(10)));
        assertThrows(IllegalArgumentException.class, () -> request.readTimeout(Duration.ofNanos(-1)));
    }

    @Test
    public void testUseCaches() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.useCaches(true));
    }

    @Test
    public void testSslSocketFactory() throws Exception {
        HttpRequest request = HttpRequest.url(baseUrl);
        SSLContext sslContext = SSLContext.getDefault();
        assertSame(request, request.sslSocketFactory(sslContext.getSocketFactory()));
    }

    @Test
    public void testProxy() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 8080));
        assertSame(request, request.proxy(proxy));
    }

    @Test
    public void testQueryWithEmptyString() {
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpRequest result = request.query("");
        assertNotNull(result);
    }

    @Test
    public void testQueryString() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.query("param1=value1&param2=value2"));
    }

    @Test
    public void testQueryMap() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, Object> params = new HashMap<>();
        params.put("param1", "value1");
        params.put("param2", "value2");
        assertSame(request, request.query(params));
    }

    @Test
    public void testQueryEmptyStringDoesNotAppendQuestionMark() throws IOException {
        server.enqueue(new MockResponse().setBody("GET response"));
        String response = HttpRequest.url(baseUrl).query("").get(String.class);

        assertEquals("GET response", response);
        assertEquals("/", server.takeRequest().getPath());
    }

    @Test
    public void testQueryIsRejectedForPost() {
        HttpRequest request = HttpRequest.url(baseUrl).query("a=b");

        assertThrows(IllegalStateException.class, () -> request.post(String.class));
    }

    @Test
    public void testJsonBodySendsJsonContentType() throws Exception {
        server.enqueue(new MockResponse().setBody("{}"));

        HttpRequest.url(baseUrl).jsonBody("{\"a\":1}").post(String.class);

        RecordedRequest request = server.takeRequest();
        assertEquals("application/json", request.getHeader("Content-Type"));
        assertEquals("{\"a\":1}", request.getBody());
    }

    @Test
    public void testBodyWithoutAnExplicitContentTypeIsLabelledJson() throws Exception {
        server.enqueue(new MockResponse().setBody("{}"));

        Map<String, String> payload = new HashMap<>();
        payload.put("k", "v");
        HttpRequest.url(baseUrl).body(payload).post(String.class);

        RecordedRequest request = server.takeRequest();
        // The body is serialized by the default JSON parser, so the header must say so; the JDK
        // would otherwise supply its legacy application/x-www-form-urlencoded default.
        assertEquals("application/json", request.getHeader("Content-Type"));
        assertEquals("{\"k\": \"v\"}", request.getBody());
    }

    @Test
    public void testRawStringBodyIsLabelledTextPlain() throws Exception {
        server.enqueue(new MockResponse().setBody("{}"));

        HttpRequest.url(baseUrl).body("plain payload").post(String.class);

        RecordedRequest request = server.takeRequest();
        assertEquals("text/plain; charset=UTF-8", request.getHeader("Content-Type"));
        assertEquals("plain payload", request.getBody());
    }

    @Test
    public void testHttpErrorRaisesHttpResponseException() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("missing"));

        HttpResponseException e = assertThrows(HttpResponseException.class, () -> HttpRequest.url(baseUrl).get(String.class));

        assertEquals(404, e.statusCode());
        assertEquals("missing", e.responseBody());
    }

    @Test
    public void testQueryIsAcceptedForHead() throws Exception {
        // Query parameters are a URL feature: they are valid for every method that carries no body.
        server.enqueue(new MockResponse().setResponseCode(200));

        HttpRequest.url(baseUrl).query("a=b").head();

        assertEquals("/?a=b", server.takeRequest().getPath());
    }

    @Test
    public void testQueryIsRejectedForPut() {
        HttpRequest request = HttpRequest.url(baseUrl).query("a=b");

        assertThrows(IllegalStateException.class, () -> request.put(String.class));
    }

    @Test
    public void testJsonBodyWithComplexObject() {
        HttpRequest request = HttpRequest.url(baseUrl);
        TestBean bean = new TestBean();
        bean.field1 = "test1";
        bean.field2 = "test2";
        HttpRequest result = request.jsonBody(bean);
        assertNotNull(result);
    }

    @Test
    public void testJsonBodyString() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.jsonBody("{\"name\":\"John\"}"));
    }

    @Test
    public void testJsonBodyReplacesLookalikeContentType() throws Exception {
        HttpRequest request = HttpRequest.url(baseUrl).header(HttpHeaders.Names.CONTENT_TYPE, "application/jsonp").jsonBody("{}");

        java.lang.reflect.Field settingsField = HttpRequest.class.getDeclaredField("settings");
        settingsField.setAccessible(true);

        assertEquals(HttpHeaders.Values.APPLICATION_JSON, ((HttpSettings) settingsField.get(request)).getContentType());
    }

    @Test
    public void testJsonBodyObject() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, String> obj = new HashMap<>();
        obj.put("name", "John");
        assertSame(request, request.jsonBody(obj));
    }

    @Test
    public void testXmlBodyWithEmptyObject() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, String> obj = new HashMap<>();
        HttpRequest result = request.xmlBody(obj);
        assertNotNull(result);
    }

    @Test
    public void testXmlBodyString() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.xmlBody("<user><name>John</name></user>"));
    }

    @Test
    public void testXmlBodyObject() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, String> obj = new HashMap<>();
        obj.put("name", "John");
        assertSame(request, request.xmlBody(obj));
    }

    @Test
    public void testFormBodyWithEmptyMap() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, String> formData = new HashMap<>();
        HttpRequest result = request.formBody(formData);
        assertNotNull(result);
    }

    @Test
    public void testFormBodyMap() {
        HttpRequest request = HttpRequest.url(baseUrl);
        Map<String, String> formData = new HashMap<>();
        formData.put("field1", "value1");
        formData.put("field2", "value2");
        assertSame(request, request.formBody(formData));
    }

    @Test
    public void testFormBodyObject() {
        HttpRequest request = HttpRequest.url(baseUrl);
        TestBean bean = new TestBean();
        bean.field1 = "value1";
        bean.field2 = "value2";
        assertSame(request, request.formBody(bean));
    }

    @Test
    public void testBody() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertSame(request, request.body("test body"));
    }

    @Test
    public void testBodyIsRejectedForGet() {
        HttpRequest request = HttpRequest.url(baseUrl).jsonBody("{\"a\":1}");

        assertThrows(IllegalStateException.class, () -> request.get(String.class));
    }

    @Test
    public void testBodyIsSentForDelete() throws Exception {
        server.enqueue(new MockResponse().setBody("deleted"));
        HttpRequest request = HttpRequest.url(baseUrl).body("a=b");

        assertEquals("deleted", request.delete(String.class));

        final RecordedRequest recordedRequest = server.takeRequest();
        assertEquals("DELETE", recordedRequest.getMethod());
    }

    @Test
    public void testBodyIsRejectedForHead() {
        HttpRequest request = HttpRequest.url(baseUrl).body("some body");

        assertThrows(IllegalStateException.class, request::head);
    }

    @Test
    public void testGet() throws IOException {
        server.enqueue(new MockResponse().setBody("GET response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpResponse response = request.get();
        assertNotNull(response);
        assertEquals("GET response", response.body(String.class));
    }

    @Test
    public void testGetWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("GET response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        String response = request.get(String.class);
        assertEquals("GET response", response);
    }

    @Test
    public void testGetWithQueryMap() throws IOException {
        server.enqueue(new MockResponse().setBody("GET response"));
        Map<String, Object> params = new HashMap<>();
        params.put("param1", "value1");
        String response = HttpRequest.url(baseUrl).query(params).get(String.class);

        assertEquals("GET response", response);
    }

    @Test
    public void testPostWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("POST response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");
        String response = request.post(String.class);
        assertEquals("POST response", response);
    }

    @Test
    public void testPost() throws IOException {
        server.enqueue(new MockResponse().setBody("POST response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");
        HttpResponse response = request.post();
        assertNotNull(response);
        assertEquals("POST response", response.body(String.class));
    }

    @Test
    public void testPut() throws IOException {
        server.enqueue(new MockResponse().setBody("PUT response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");
        HttpResponse response = request.put();
        assertNotNull(response);
        assertEquals("PUT response", response.body(String.class));
    }

    @Test
    public void testPutWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("PUT response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");
        String response = request.put(String.class);
        assertEquals("PUT response", response);
    }

    @Test
    public void testDelete() throws IOException {
        server.enqueue(new MockResponse().setBody("DELETE response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpResponse response = request.delete();
        assertNotNull(response);
        assertEquals("DELETE response", response.body(String.class));
    }

    @Test
    public void testDeleteWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("DELETE response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        String response = request.delete(String.class);
        assertEquals("DELETE response", response);
    }

    @Test
    public void testHead() throws IOException {
        server.enqueue(new MockResponse());
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpResponse response = request.head();
        assertNotNull(response);
    }

    // M10: head(Class)/asyncHead(Class) are now public.

    @Test
    public void testHeadWithResultClassPublic() throws IOException {
        server.enqueue(new MockResponse());
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpResponse response = request.head(HttpResponse.class);
        assertNotNull(response);
    }

    @Test
    public void testAsyncHeadWithResultClassPublic() throws Exception {
        server.enqueue(new MockResponse());
        HttpRequest request = HttpRequest.url(baseUrl);
        ContinuableFuture<HttpResponse> future = request.asyncHead(HttpResponse.class);
        assertNotNull(future.get());
    }

    @Test
    public void testExecute() throws IOException {
        server.enqueue(new MockResponse().setBody("Execute response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpResponse response = request.execute(HttpMethod.GET);
        assertNotNull(response);
        assertEquals("Execute response", response.body(String.class));
    }

    @Test
    public void testExecuteWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Execute response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        String response = request.execute(HttpMethod.GET, String.class);
        assertEquals("Execute response", response);
    }

    @Test
    public void testExecuteWithNullHttpMethod() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertThrows(IllegalArgumentException.class, () -> request.execute(null, String.class));
    }

    @Test
    public void testExecuteWithPatchMethodRejected() {
        // PATCH is not supported by the underlying HttpURLConnection, so execute(...) rejects it up front.
        HttpRequest request = HttpRequest.url(baseUrl);
        assertThrows(UnsupportedOperationException.class, () -> request.execute(HttpMethod.PATCH));
        assertThrows(UnsupportedOperationException.class, () -> request.execute(HttpMethod.PATCH, String.class));
        assertThrows(UnsupportedOperationException.class, () -> request.execute(HttpMethod.PATCH, new File("test.txt")));
    }

    @Test
    public void testExecuteToFile() throws IOException {
        server.enqueue(new MockResponse().setBody("File content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        File tempFile = File.createTempFile("test", ".txt");
        tempFile.deleteOnExit();

        request.execute(HttpMethod.GET, tempFile);

        String content = new String(Files.readAllBytes(tempFile.toPath()));
        assertEquals("File content", content);
    }

    @Test
    public void testExecuteToFileWithNullHttpMethod() throws IOException {
        HttpRequest request = HttpRequest.url(baseUrl);
        File tempFile = File.createTempFile("test", ".txt");
        tempFile.deleteOnExit();

        assertThrows(IllegalArgumentException.class, () -> request.execute(null, tempFile));
    }

    @Test
    public void testExecuteToOutputStream() throws IOException {
        server.enqueue(new MockResponse().setBody("Stream content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        request.execute(HttpMethod.GET, baos);

        assertEquals("Stream content", baos.toString());
    }

    @Test
    public void testExecuteToOutputStreamWithNullHttpMethod() {
        HttpRequest request = HttpRequest.url(baseUrl);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        assertThrows(IllegalArgumentException.class, () -> request.execute(null, baos));
    }

    @Test
    public void testExecuteToWriter() throws IOException {
        server.enqueue(new MockResponse().setBody("Writer content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        StringWriter writer = new StringWriter();
        request.execute(HttpMethod.GET, writer);

        assertEquals("Writer content", writer.toString());
    }

    @Test
    public void testExecuteToWriterWithNullHttpMethod() {
        HttpRequest request = HttpRequest.url(baseUrl);
        StringWriter writer = new StringWriter();

        assertThrows(IllegalArgumentException.class, () -> request.execute(null, writer));
    }

    @Test
    public void testExecuteHttpMethodPost() throws IOException {
        server.enqueue(new MockResponse().setBody("POST via execute"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test");
        String response = request.execute(HttpMethod.POST, String.class);
        assertEquals("POST via execute", response);
    }

    @Test
    public void testExecuteHttpMethodPut() throws IOException {
        server.enqueue(new MockResponse().setBody("PUT via execute"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test");
        String response = request.execute(HttpMethod.PUT, String.class);
        assertEquals("PUT via execute", response);
    }

    @Test
    public void testExecuteHttpMethodDelete() throws IOException {
        server.enqueue(new MockResponse().setBody("DELETE via execute"));
        HttpRequest request = HttpRequest.url(baseUrl);
        String response = request.execute(HttpMethod.DELETE, String.class);
        assertEquals("DELETE via execute", response);
    }

    @Test
    public void testExecuteHttpMethodHead() throws IOException {
        server.enqueue(new MockResponse());
        HttpRequest request = HttpRequest.url(baseUrl);
        HttpResponse response = request.execute(HttpMethod.HEAD);
        assertNotNull(response);
    }

    @Test
    public void testExecuteWithNullExecutor() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertThrows(IllegalArgumentException.class, () -> request.execute(() -> "test", null));
    }

    @Test
    public void testAsyncGet() throws Exception {
        server.enqueue(new MockResponse().setBody("Async GET response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncGet();
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async GET response", response.body(String.class));
    }

    @Test
    public void testAsyncGetWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async GET response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncGet(executor);
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async GET response", response.body(String.class));
    }

    @Test
    public void testAsyncGetWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async GET response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<String> future = request.asyncGet(String.class);
        String response = future.get();
        assertEquals("Async GET response", response);
    }

    @Test
    public void testAsyncGetWithResultClassAndExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async GET response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<String> future = request.asyncGet(String.class, executor);
        String response = future.get();
        assertEquals("Async GET response", response);
    }

    @Test
    public void testAsyncPost() throws Exception {
        server.enqueue(new MockResponse().setBody("Async POST response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<HttpResponse> future = request.asyncPost();
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async POST response", response.body(String.class));
    }

    @Test
    public void testAsyncPostWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async POST response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<HttpResponse> future = request.asyncPost(executor);
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async POST response", response.body(String.class));
    }

    @Test
    public void testAsyncPostWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async POST response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<String> future = request.asyncPost(String.class);
        String response = future.get();
        assertEquals("Async POST response", response);
    }

    @Test
    public void testAsyncPostWithResultClassAndExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async POST response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<String> future = request.asyncPost(String.class, executor);
        String response = future.get();
        assertEquals("Async POST response", response);
    }

    @Test
    public void testAsyncPut() throws Exception {
        server.enqueue(new MockResponse().setBody("Async PUT response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<HttpResponse> future = request.asyncPut();
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async PUT response", response.body(String.class));
    }

    @Test
    public void testAsyncPutWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async PUT response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<HttpResponse> future = request.asyncPut(executor);
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async PUT response", response.body(String.class));
    }

    @Test
    public void testAsyncPutWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async PUT response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<String> future = request.asyncPut(String.class);
        String response = future.get();
        assertEquals("Async PUT response", response);
    }

    @Test
    public void testAsyncPutWithResultClassAndExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async PUT response"));
        HttpRequest request = HttpRequest.url(baseUrl);
        request.body("test body");

        ContinuableFuture<String> future = request.asyncPut(String.class, executor);
        String response = future.get();
        assertEquals("Async PUT response", response);
    }

    @Test
    public void testAsyncDelete() throws Exception {
        server.enqueue(new MockResponse().setBody("Async DELETE response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncDelete();
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async DELETE response", response.body(String.class));
    }

    @Test
    public void testAsyncDeleteWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async DELETE response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncDelete(executor);
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async DELETE response", response.body(String.class));
    }

    @Test
    public void testAsyncDeleteWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async DELETE response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<String> future = request.asyncDelete(String.class);
        String response = future.get();
        assertEquals("Async DELETE response", response);
    }

    @Test
    public void testAsyncDeleteWithResultClassAndExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async DELETE response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<String> future = request.asyncDelete(String.class, executor);
        String response = future.get();
        assertEquals("Async DELETE response", response);
    }

    @Test
    public void testAsyncHead() throws Exception {
        server.enqueue(new MockResponse());
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncHead();
        HttpResponse response = future.get();
        assertNotNull(response);
    }

    @Test
    public void testAsyncHeadWithExecutor() throws Exception {
        server.enqueue(new MockResponse());
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncHead(executor);
        HttpResponse response = future.get();
        assertNotNull(response);
    }

    @Test
    public void testAsyncHeadWithResultClassAndExecutor() throws Exception {
        server.enqueue(new MockResponse());
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncHead(HttpResponse.class, executor);
        HttpResponse response = future.get();
        assertNotNull(response);
    }

    @Test
    public void testAsyncExecute() throws Exception {
        server.enqueue(new MockResponse().setBody("Async Execute response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncExecute(HttpMethod.GET);
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async Execute response", response.body(String.class));
    }

    @Test
    public void testAsyncExecuteWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async Execute response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<HttpResponse> future = request.asyncExecute(HttpMethod.GET, executor);
        HttpResponse response = future.get();
        assertNotNull(response);
        assertEquals("Async Execute response", response.body(String.class));
    }

    @Test
    public void testAsyncExecuteWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async Execute response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<String> future = request.asyncExecute(HttpMethod.GET, String.class);
        String response = future.get();
        assertEquals("Async Execute response", response);
    }

    @Test
    public void testAsyncExecuteWithResultClassAndExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Async Execute response"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ContinuableFuture<String> future = request.asyncExecute(HttpMethod.GET, String.class, executor);
        String response = future.get();
        assertEquals("Async Execute response", response);
    }

    @Test
    public void testAsyncExecuteWithNullHttpMethod() {
        HttpRequest request = HttpRequest.url(baseUrl);
        assertThrows(IllegalArgumentException.class, () -> request.asyncExecute(null, String.class));
    }

    @Test
    public void testAsyncExecuteToFile() throws Exception {
        server.enqueue(new MockResponse().setBody("File content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        File tempFile = File.createTempFile("test", ".txt");
        tempFile.deleteOnExit();

        ContinuableFuture<Void> future = request.asyncExecute(HttpMethod.GET, tempFile);
        future.get();

        String content = new String(Files.readAllBytes(tempFile.toPath()));
        assertEquals("File content", content);
    }

    @Test
    public void testAsyncExecuteToFileWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("File content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        File tempFile = File.createTempFile("test", ".txt");
        tempFile.deleteOnExit();

        ContinuableFuture<Void> future = request.asyncExecute(HttpMethod.GET, tempFile, executor);
        future.get();

        String content = new String(Files.readAllBytes(tempFile.toPath()));
        assertEquals("File content", content);
    }

    @Test
    public void testAsyncExecuteToOutputStream() throws Exception {
        server.enqueue(new MockResponse().setBody("Stream content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ContinuableFuture<Void> future = request.asyncExecute(HttpMethod.GET, baos);
        future.get();

        assertEquals("Stream content", baos.toString());
    }

    @Test
    public void testAsyncExecuteToOutputStreamWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Stream content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ContinuableFuture<Void> future = request.asyncExecute(HttpMethod.GET, baos, executor);
        future.get();

        assertEquals("Stream content", baos.toString());
    }

    @Test
    public void testAsyncExecuteToWriter() throws Exception {
        server.enqueue(new MockResponse().setBody("Writer content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        StringWriter writer = new StringWriter();
        ContinuableFuture<Void> future = request.asyncExecute(HttpMethod.GET, writer);
        future.get();

        assertEquals("Writer content", writer.toString());
    }

    @Test
    public void testAsyncExecuteToWriterWithExecutor() throws Exception {
        server.enqueue(new MockResponse().setBody("Writer content"));
        HttpRequest request = HttpRequest.url(baseUrl);

        StringWriter writer = new StringWriter();
        ContinuableFuture<Void> future = request.asyncExecute(HttpMethod.GET, writer, executor);
        future.get();

        assertEquals("Writer content", writer.toString());
    }

    @Test
    public void testAsyncExecuteToFileWithNullHttpMethod() throws Exception {
        HttpRequest request = HttpRequest.url(baseUrl);
        File tempFile = File.createTempFile("test", ".txt");
        tempFile.deleteOnExit();

        // Rejected eagerly, like every other asyncExecute overload, instead of only when the
        // returned future is resolved.
        assertThrows(IllegalArgumentException.class, () -> request.asyncExecute(null, tempFile));
    }

    @Test
    public void testAsyncExecuteToOutputStreamWithNullHttpMethod() throws Exception {
        HttpRequest request = HttpRequest.url(baseUrl);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        // Rejected eagerly, like every other asyncExecute overload, instead of only when the
        // returned future is resolved.
        assertThrows(IllegalArgumentException.class, () -> request.asyncExecute(null, baos));
    }

    @Test
    public void testAsyncExecuteToWriterWithNullHttpMethod() throws Exception {
        HttpRequest request = HttpRequest.url(baseUrl);
        StringWriter writer = new StringWriter();

        // Rejected eagerly, like every other asyncExecute overload, instead of only when the
        // returned future is resolved.
        assertThrows(IllegalArgumentException.class, () -> request.asyncExecute(null, writer));
    }

    @Test
    public void testAsyncExecuteWithNullHttpMethodResultClassAndExecutor() {
        HttpRequest request = HttpRequest.url(baseUrl);

        assertThrows(IllegalArgumentException.class, () -> request.asyncExecute(null, String.class, executor));
    }

    // ------------------------------------------------------------------------------------------
    // 2026-09-06 a04 F-2: settings() copies the RAW content format, never a header-derived one.
    // ------------------------------------------------------------------------------------------

    @Test
    public void testSettingsWithJsonHeaderTemplateThenFormBodySendsUrlEncodedForm() {
        // Previously the JSON format derived from the template's Content-Type header was frozen into
        // the request, so formBody(..) relabelled the wire as a form while the body stayed JSON.
        final HttpSettings template = HttpSettings.create().setContentType("application/json");
        final Map<String, Object> form = new LinkedHashMap<>();
        form.put("username", "john doe");
        form.put("password", "s&cret");

        server.enqueue(new MockResponse().setBody("ok"));
        HttpRequest.url(baseUrl).settings(template).formBody(form).post(String.class);

        final RecordedRequest recorded = server.takeRequest();
        assertEquals("application/x-www-form-urlencoded", recorded.getHeader("Content-Type"));
        assertEquals("username=john+doe&password=s%26cret", recorded.getBody());
    }

    @Test
    public void testSettingsWithJsonHeaderTemplateThenXmlContentTypeSendsXml() {
        final HttpSettings template = HttpSettings.create().setContentType("application/json");
        final TestBean bean = new TestBean();
        bean.setField1("a");
        bean.setField2("b");

        server.enqueue(new MockResponse().setBody("ok"));
        HttpRequest.url(baseUrl).settings(template).body(bean).header("Content-Type", "application/xml").post(String.class);

        final RecordedRequest recorded = server.takeRequest();
        assertEquals("application/xml", recorded.getHeader("Content-Type"));
        assertTrue(recorded.getBody().startsWith("<"), recorded.getBody());
        assertTrue(recorded.getBody().contains("<field1>a</field1>"), recorded.getBody());
    }

    @Test
    public void testSettingsWithExplicitJsonFormatStillSerializesBeanAsJson() {
        // Regression guard: an explicitly configured template format is still copied and still wins.
        final HttpSettings template = HttpSettings.create().setContentFormat(ContentFormat.JSON);
        final TestBean bean = new TestBean();
        bean.setField1("a");
        bean.setField2("b");

        server.enqueue(new MockResponse().setBody("ok"));
        final HttpRequest request = HttpRequest.url(baseUrl).settings(template);
        assertEquals(ContentFormat.JSON, request.checkSettings().getContentFormat());

        request.body(bean).post(String.class);

        final RecordedRequest recorded = server.takeRequest();
        assertEquals("application/json", recorded.getHeader("Content-Type"));
        assertTrue(recorded.getBody().startsWith("{"), recorded.getBody());
        assertTrue(recorded.getBody().contains("\"field1\""), recorded.getBody());
    }

    @Test
    public void testSettingsWithJsonHeaderTemplateKeepsThePlainJsonCase() {
        // The merged headers carry the derivation, so a plain JSON post is unchanged.
        final HttpSettings template = HttpSettings.create().setContentType("application/json");
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("k", "v");

        server.enqueue(new MockResponse().setBody("ok"));
        final HttpRequest request = HttpRequest.url(baseUrl).settings(template);
        assertEquals(ContentFormat.JSON, request.checkSettings().getContentFormat());

        request.body(payload).post(String.class);

        final RecordedRequest recorded = server.takeRequest();
        assertEquals("application/json", recorded.getHeader("Content-Type"));
        assertEquals("{\"k\": \"v\"}", recorded.getBody());
    }

    @Test
    public void testSettingsWithEmptyTemplateLeavesContentFormatNull() {
        final HttpRequest request = HttpRequest.url(baseUrl).settings(HttpSettings.create());

        assertNull(request.checkSettings().getContentFormat());
    }

    @Test
    public void testSettingsThenFormBodyEncodesUnicodeValuesAsUtf8PercentEncoding() {
        final HttpSettings template = HttpSettings.create().setContentType("application/json");
        final Map<String, Object> form = new LinkedHashMap<>();
        form.put("name", "café");

        server.enqueue(new MockResponse().setBody("ok"));
        HttpRequest.url(baseUrl).settings(template).formBody(form).post(String.class);

        final RecordedRequest recorded = server.takeRequest();
        assertEquals("application/x-www-form-urlencoded", recorded.getHeader("Content-Type"));
        assertEquals("name=caf%C3%A9", recorded.getBody());
    }

    // ------------------------------------------------------------------------------------------
    // 2026-09-06 a04 F-8 (pinning): PATCH is rejected through the future on the async path.
    // ------------------------------------------------------------------------------------------

    @Test
    public void testAsyncExecuteWithPatchFailsTheFutureWithUnsupportedOperationException() {
        final HttpRequest request = HttpRequest.url(baseUrl);

        final ExecutionException e = assertThrows(ExecutionException.class,
                () -> request.asyncExecute(HttpMethod.PATCH, String.class).get(5, TimeUnit.SECONDS));

        assertTrue(e.getCause() instanceof UnsupportedOperationException, String.valueOf(e.getCause()));
        assertNull(server.takeRequest(), "PATCH must be rejected before any request is sent");
    }

    @TempDir
    Path tempDir;

    private HttpServer server2;
    private String baseUrl2;
    private final AtomicReference<String> lastQuery = new AtomicReference<>();

    @BeforeEach
    public void startServer() throws IOException {
        server2 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server2.createContext("/echo", ex -> {
            lastQuery.set(ex.getRequestURI().getRawQuery());
            final byte[] body;
            try (InputStream in = ex.getRequestBody()) {
                body = in.readAllBytes();
            }
            final byte[] out = body.length == 0 ? "empty".getBytes(StandardCharsets.UTF_8) : body;
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=UTF-8");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server2.start();
        baseUrl2 = "http://127.0.0.1:" + server2.getAddress().getPort() + "/echo";
    }

    @AfterEach
    public void stopServer() {
        server2.stop(0);
    }

    @Test
    public void testQueryWithEmptyMapClearsQuery() {
        final String result = HttpRequest.url(baseUrl2)
                .query(Collections.singletonMap("a", "1"))
                .query(Collections.<String, Object> emptyMap())
                .get(String.class);
        assertEquals("empty", result);
        assertEquals(null, lastQuery.get());

        final Map<String, ?> nullMap = null;
        assertEquals("empty", HttpRequest.url(baseUrl2).query(nullMap).get(String.class));
    }

    @Test
    public void testExecuteWithBodyToFileStreamAndWriter() throws IOException {
        final File out = tempDir.resolve("resp.txt").toFile();
        HttpRequest.url(baseUrl2).body("file-body").execute(HttpMethod.POST, out);
        assertEquals("file-body", new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8));

        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        HttpRequest.url(baseUrl2).body("stream-body").execute(HttpMethod.POST, bos);
        assertEquals("stream-body", bos.toString(StandardCharsets.UTF_8));

        final StringWriter sw = new StringWriter();
        HttpRequest.url(baseUrl2).body("writer-body").execute(HttpMethod.PUT, sw);
        assertEquals("writer-body", sw.toString());
        assertTrue(out.isFile());
    }

    @Test
    public void testCheckUrlRejectsBlankUrlAndConnectMethodRejectedEarly() {
        assertThrows(IllegalArgumentException.class, () -> HttpRequest.url("   "));
        assertThrows(UnsupportedOperationException.class, () -> HttpRequest.url(baseUrl2).execute(HttpMethod.CONNECT));
    }

    @Test
    public void testSettingsReconcilesContentFormatAndRejectsNullHeaderAtomically() {
        // settings(JSON) followed by formBody must reconcile format and send URL-encoded form data, not JSON.
        final Map<String, Object> form = new LinkedHashMap<>();
        form.put("a", "1");
        form.put("b", "2");
        final String formEcho = HttpRequest.url(baseUrl2)
                .settings(HttpSettings.create().setContentFormat(ContentFormat.JSON))
                .formBody(form)
                .post(String.class);
        assertEquals("a=1&b=2", formEcho);

        // settings(XML) followed by jsonBody must reconcile format and send JSON, not XML.
        final String jsonEcho = HttpRequest.url(baseUrl2)
                .settings(HttpSettings.create().setContentFormat(ContentFormat.XML))
                .jsonBody(Map.of("k", "v"))
                .post(String.class);
        assertTrue(jsonEcho.startsWith("{") && jsonEcho.contains("\"k\""), jsonEcho);

        // settings(...) with a wrapped null header key must fail before mutating timeouts or existing headers.
        final Map<String, Object> rawBad = new LinkedHashMap<>();
        rawBad.put("X-New", "1");
        rawBad.put(null, "bad");
        final HttpSettings badSettings = HttpSettings.create().setConnectTimeout(9_999L).setReadTimeout(8_888L);
        badSettings.headers(); // materialize
        // Wrap null key into a fresh HttpSettings via reflection on headers field so settings() hits the sourceHeaders check.
        final HttpRequest request = HttpRequest.url(baseUrl2).connectTimeout(1_111L).readTimeout(2_222L).header("X-Keep", "yes");
        try {
            final java.lang.reflect.Field headersField = HttpSettings.class.getDeclaredField("headers");
            headersField.setAccessible(true);
            headersField.set(badSettings, HttpHeaders.wrap(rawBad));
        } catch (final ReflectiveOperationException e) {
            throw new AssertionError(e);
        }

        assertThrows(IllegalArgumentException.class, () -> request.settings(badSettings));
        assertEquals(1_111L, request.checkSettings().getConnectTimeout());
        assertEquals(2_222L, request.checkSettings().getReadTimeout());
        assertEquals("yes", request.checkSettings().headers().get("X-Keep"));
        assertNull(request.checkSettings().headers().get("X-New"));
    }

    @Test
    public void testJsonBodyAndXmlBodyRejectNullStringWithoutMutatingSettings() {
        final HttpRequest req = HttpRequest.url(baseUrl2).body("keep").header("Content-Type", "text/plain");
        assertThrows(IllegalArgumentException.class, () -> req.jsonBody((String) null));
        assertThrows(IllegalArgumentException.class, () -> req.xmlBody((String) null));
        assertEquals("text/plain", req.checkSettings().getContentType());
        assertEquals("keep", req.post(String.class));
    }
}
