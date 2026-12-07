package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.IOUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public class HttpClientTest extends TestBase {

    private MockWebServer server;
    private String baseUrl;
    private ExecutorService executor;

    @Test
    public void testRequestCharsetFallsBackToClientContentTypeWhenRequestHasUnrelatedHeaders() {
        final HttpSettings defaults = HttpSettings.create().setContentType("text/plain; charset=ISO-8859-1");
        final HttpClient client = HttpClient.create(baseUrl, 1, 1_000, 1_000, defaults);

        try {
            final HttpSettings requestSettings = HttpSettings.create().header("X-Trace-Id", "123");
            assertEquals(StandardCharsets.ISO_8859_1, client.getRequestCharset(requestSettings));

            requestSettings.setContentType("text/plain; charset=UTF-16");
            assertEquals(StandardCharsets.UTF_16, client.getRequestCharset(requestSettings));
        } finally {
            client.close();
        }
    }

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

    private static class MockWebServer {
        private ServerSocket serverSocket;
        private Thread serverThread;
        // The test thread enqueues responses while the server thread polls them. LinkedList has
        // no cross-thread visibility guarantees and occasionally made an enqueued response look
        // absent, yielding the fixture's fallback 404.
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
            InputStream input = socket.getInputStream();
            PrintWriter writer = new PrintWriter(socket.getOutputStream());

            String requestLine = readLine(input);
            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(input)) != null && !line.isEmpty()) {
                String[] parts = line.split(": ", 2);
                if (parts.length == 2) {
                    headers.put(parts[0], parts[1]);
                }
            }

            int contentLength = 0;

            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if ("Content-Length".equalsIgnoreCase(entry.getKey())) {
                    contentLength = Integer.parseInt(entry.getValue());
                    break;
                }
            }

            byte[] body = input.readNBytes(contentLength);
            RecordedRequest request = new RecordedRequest(requestLine, headers, body);
            requests.offer(request);

            MockResponse response = responses.poll();
            if (response == null) {
                response = new MockResponse().setResponseCode(404).setBody("Not Found");
            }

            writer.println("HTTP/1.1 " + response.responseCode + " " + response.reasonPhrase);
            writer.println("Content-Length: " + response.body.length());
            writer.println();
            writer.print(response.body);
            writer.flush();

            socket.close();
        }

        private static String readLine(InputStream input) throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            int ch;

            while ((ch = input.read()) != -1) {
                if (ch == '\n') {
                    break;
                }

                if (ch != '\r') {
                    line.write(ch);
                }
            }

            return ch == -1 && line.size() == 0 ? null : new String(line.toByteArray(), StandardCharsets.ISO_8859_1);
        }

        public URL url(String path) {
            try {
                return new URL("http://localhost:" + serverSocket.getLocalPort() + path);
            } catch (MalformedURLException e) {
                throw new RuntimeException(e);
            }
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
        private int responseCode = 200;
        private String reasonPhrase = "OK";
        private String body = "";

        public MockResponse setResponseCode(int code) {
            this.responseCode = code;
            return this;
        }

        public MockResponse setBody(String body) {
            this.body = body;
            return this;
        }
    }

    private static class RecordedRequest {
        private final String requestLine;
        private final Map<String, String> headers;
        private final byte[] body;

        public RecordedRequest(String requestLine, Map<String, String> headers, byte[] body) {
            this.requestLine = requestLine;
            this.headers = headers;
            this.body = body;
        }

        public String getMethod() {
            return requestLine.split(" ")[0];
        }

        public String getPath() {
            return requestLine.split(" ")[1];
        }

        public String getHeader(String name) {
            return headers.entrySet().stream().filter(entry -> name.equalsIgnoreCase(entry.getKey())).map(Map.Entry::getValue).findFirst().orElse(null);
        }

        public byte[] getBody() {
            return body;
        }
    }

    @Test
    public void testCheckSupportedProtocol_InvalidProtocol() {
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create("ftp://example.com"));
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create("file:///tmp/test"));
    }

    @Test
    public void testCreateWithString() {
        HttpClient client = HttpClient.create("https://api.example.com");
        assertNotNull(client);
        assertEquals("https://api.example.com", client.url());
    }

    @Test
    public void testCreateWithStringMaxConnectionAndTimeouts() {
        HttpClient client = HttpClient.create("https://api.example.com", 16, 5000L, 10000L);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithStringMaxTimeoutsAndSettings() {
        HttpSettings settings = HttpSettings.create().header("Accept", "application/json");
        HttpClient client = HttpClient.create("https://api.example.com", 16, 5000L, 10000L, settings);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithStringAndSharedConnectionCounter() {
        AtomicInteger counter = new AtomicInteger(0);
        HttpClient client = HttpClient.create("https://api.example.com", 16, 5000L, 10000L, null, counter);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithStringAndExecutor() {
        HttpClient client = HttpClient.create("https://api.example.com", 16, 5000L, 10000L, executor);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithStringSettingsAndExecutor() {
        HttpSettings settings = HttpSettings.create();
        HttpClient client = HttpClient.create("https://api.example.com", 16, 5000L, 10000L, settings, executor);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithStringAllOptions() {
        HttpSettings settings = HttpSettings.create();
        AtomicInteger counter = new AtomicInteger(0);
        HttpClient client = HttpClient.create("https://api.example.com", 16, 5000L, 10000L, settings, counter, executor);
        assertNotNull(client);
    }

    @Test
    public void testCreate_Timeouts() {
        HttpClient client = HttpClient.create("http://localhost:9999", 5000L, 10000L);
        assertNotNull(client);
        assertEquals("http://localhost:9999", client.url());
    }

    @Test
    public void testCreateWithURL() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpClient client = HttpClient.create(url);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLAndMaxConnection() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpClient client = HttpClient.create(url, 32);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLAndTimeouts() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpClient client = HttpClient.create(url, 5000L, 10000L);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLMaxConnectionAndTimeouts() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpClient client = HttpClient.create(url, 16, 5000L, 10000L);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLAndSettings() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpSettings settings = HttpSettings.create();
        HttpClient client = HttpClient.create(url, 16, 5000L, 10000L, settings);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLAndSharedCounter() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        AtomicInteger counter = new AtomicInteger(0);
        HttpClient client = HttpClient.create(url, 16, 5000L, 10000L, null, counter);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLAndExecutor() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpClient client = HttpClient.create(url, 16, 5000L, 10000L, executor);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLSettingsAndExecutor() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpSettings settings = HttpSettings.create();
        HttpClient client = HttpClient.create(url, 16, 5000L, 10000L, settings, executor);
        assertNotNull(client);
    }

    @Test
    public void testCreateWithURLAllOptions() throws MalformedURLException {
        URL url = new URL("https://api.example.com");
        HttpSettings settings = HttpSettings.create();
        AtomicInteger counter = new AtomicInteger(0);
        HttpClient client = HttpClient.create(url, 16, 5000L, 10000L, settings, counter, executor);
        assertNotNull(client);
    }

    @Test
    public void testInvalidArguments() {
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create(""));
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create((String) null, 16, 5000L, 10000L));
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create("https://api.example.com", -1, 5000L, 10000L));
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create("https://api.example.com", 16, -1L, 10000L));
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create("https://api.example.com", 16, 5000L, -1L));
        assertThrows(IllegalArgumentException.class, () -> HttpClient.create("https://api.example.com", 16, 5000L, 10000L, null, (AtomicInteger) null));
        assertThrows(IllegalArgumentException.class,
                () -> HttpClient.create(new URL("https://api.example.com"), 16, 5000L, 10000L, null, (AtomicInteger) null));
    }

    @Test
    public void testCreateCopiesSettingsDefensively() throws IOException {
        HttpSettings settings = HttpSettings.create().useCaches(false).header("X-Test", "initial");
        HttpClient client = HttpClient.create(baseUrl, 16, 5000L, 10000L, settings);

        settings.useCaches(true).header("X-Test", "mutated");

        HttpURLConnection connection = client.openConnection(HttpMethod.GET, null, false);
        assertFalse(connection.getUseCaches());
        assertEquals("initial", connection.getRequestProperty("X-Test"));
        connection.disconnect();
    }

    @Test
    public void testOpenConnectionMergesClientAndRequestHeaders() throws IOException {
        HttpSettings baseSettings = HttpSettings.create().header("X-Base", "base").header("X-Override", "base");
        HttpClient client = HttpClient.create(baseUrl, 16, 5000L, 10000L, baseSettings);
        HttpSettings requestSettings = HttpSettings.create().header("X-Request", "request").header("X-Override", "request");

        HttpURLConnection connection = client.openConnection(HttpMethod.GET, requestSettings, false);

        assertEquals("base", connection.getRequestProperty("X-Base"));
        assertEquals("request", connection.getRequestProperty("X-Request"));
        assertEquals("request", connection.getRequestProperty("X-Override"));
        connection.disconnect();
    }

    @Test
    public void testOpenConnectionInheritsClientProxyWhenRequestProxyIsUnspecified() throws IOException {
        final Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 18080));
        final HttpSettings baseSettings = HttpSettings.create().setProxy(proxy);
        final HttpClient client = HttpClient.create(baseUrl, 16, 5000L, 10000L, baseSettings);
        final HttpSettings requestSettings = HttpSettings.create().header("X-Trace-Id", "123");

        try {
            final HttpURLConnection connection = client.openConnection(HttpMethod.GET, requestSettings, false);

            assertTrue(connection.usingProxy());
            connection.disconnect();
        } finally {
            client.close();
        }
    }

    @Test
    public void testOpenConnectionInheritsClientSslFactoryWhenRequestFactoryIsUnspecified() throws GeneralSecurityException {
        final SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(null, null, null);
        final SSLSocketFactory sslSocketFactory = sslContext.getSocketFactory();
        final HttpSettings baseSettings = HttpSettings.create().setSSLSocketFactory(sslSocketFactory);
        final HttpClient client = HttpClient.create("https://example.com", 16, 5000L, 10000L, baseSettings);
        final HttpSettings requestSettings = HttpSettings.create().header("X-Trace-Id", "123");

        try {
            final HttpsURLConnection connection = (HttpsURLConnection) client.openConnection(HttpMethod.GET, requestSettings, false);

            assertSame(sslSocketFactory, connection.getSSLSocketFactory());
            connection.disconnect();
        } finally {
            client.close();
        }
    }

    @Test
    public void testGet() throws IOException {
        server.enqueue(new MockResponse().setBody("Hello World"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.get();
        assertEquals("Hello World", response);
    }

    @Test
    public void testGetWithSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("Hello World"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create().header("Accept", "text/plain");
        String response = client.get(settings);
        assertEquals("Hello World", response);
    }

    @Test
    public void testGetWithQueryParameters() throws IOException {
        server.enqueue(new MockResponse().setBody("Hello World"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.get("param=value");
        assertEquals("Hello World", response);

        RecordedRequest request = server.takeRequest();
        assertTrue(request.getPath().contains("param=value"));
    }

    @Test
    public void testGetWithQueryParametersAndSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("Hello World"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.get("param=value", settings);
        assertEquals("Hello World", response);
    }

    @Test
    public void testGetWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("test response"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.get(String.class);
        assertEquals("test response", response);
    }

    @Test
    public void testGetWithSettingsAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("test response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.get(settings, String.class);
        assertEquals("test response", response);
    }

    @Test
    public void testGetWithQueryParametersAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("test response"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.get("param=value", String.class);
        assertEquals("test response", response);
    }

    @Test
    public void testGetWithAllParametersAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("test response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.get("param=value", settings, String.class);
        assertEquals("test response", response);
    }

    @Test
    public void testGetWithQueryParametersMap() throws IOException {
        server.enqueue(new MockResponse().setBody("Hello World"));
        HttpClient client = HttpClient.create(baseUrl);
        Map<String, Object> params = new HashMap<>();
        params.put("key", "value");
        String response = client.get(params);
        assertEquals("Hello World", response);
    }

    @Test
    public void testGetHttpResponseRequestUrlContainsQueryParameters() throws IOException {
        server.enqueue(new MockResponse().setBody("Hello World"));
        HttpClient client = HttpClient.create(baseUrl);

        HttpResponse response = client.get("param=value", HttpResponse.class);

        assertNotNull(response);
        assertTrue(response.requestUrl().contains("param=value"));
    }

    @Test
    public void testGetWithContentFormat_settings() throws IOException {
        server.enqueue(new MockResponse().setBody("content"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create().setContentFormat(com.landawn.abacus.http.ContentFormat.JSON);
        String result = client.get(settings);
        assertEquals("content", result);
    }

    @Test
    public void testGetWithContentEncodingInSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("encoded response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create().setContentType("text/plain").header("Accept-Encoding", "gzip");
        String result = client.get(settings);
        assertEquals("encoded response", result);
    }

    @Test
    public void testGetWithSettingsOverridingClientDefaults() throws IOException {
        server.enqueue(new MockResponse().setBody("override response"));
        HttpSettings baseSettings = HttpSettings.create().setContentFormat(com.landawn.abacus.http.ContentFormat.JSON);
        HttpClient client = HttpClient.create(baseUrl, 8, 5000L, 10000L, baseSettings);
        HttpSettings requestSettings = HttpSettings.create().header("X-Custom", "value");
        String result = client.get(requestSettings);
        assertEquals("override response", result);
    }

    @Test
    public void testDelete() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.delete();
        assertEquals("Deleted", response);
    }

    @Test
    public void testDeleteWithSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.delete(settings);
        assertEquals("Deleted", response);
    }

    @Test
    public void testDeleteWithQueryParameters() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.delete("id=123");
        assertEquals("Deleted", response);
    }

    @Test
    public void testDeleteWithQueryParametersAndSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.delete("id=123", settings);
        assertEquals("Deleted", response);
    }

    @Test
    public void testDeleteWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.delete(String.class);
        assertEquals("Deleted", response);
    }

    @Test
    public void testDeleteWithSettingsAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.delete(settings, String.class);
        assertEquals("Deleted", response);
    }

    @Test
    public void testDeleteWithQueryParametersAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.delete("id=123", String.class);
        assertEquals("Deleted", response);
    }

    @Test
    public void testDeleteWithAllParametersAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.delete("id=123", settings, String.class);
        assertEquals("Deleted", response);
    }

    @Test
    public void testPost() throws IOException {
        server.enqueue(new MockResponse().setBody("Created"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.post("test data");
        assertEquals("Created", response);
    }

    @Test
    public void testPostWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Created"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.post("test data", String.class);
        assertEquals("Created", response);
    }

    @Test
    public void testPostWithSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("Created"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.post("test data", settings);
        assertEquals("Created", response);
    }

    @Test
    public void testPostWithSettingsAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Created"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.post("test data", settings, String.class);
        assertEquals("Created", response);
    }

    @Test
    public void testPostAndPutWithDoOutputFalseSuppressRequestBody() {
        server.enqueue(new MockResponse().setBody("POST accepted"));
        server.enqueue(new MockResponse().setBody("PUT accepted"));

        HttpSettings settings = HttpSettings.create().doOutput(false);

        try (HttpClient client = HttpClient.create(baseUrl)) {
            assertEquals("POST accepted", client.post("must not be sent", settings));
            RecordedRequest postRequest = server.takeRequest();
            assertEquals("POST", postRequest.getMethod());
            assertEquals(0, postRequest.getBody().length);
            assertNull(postRequest.getHeader("Transfer-Encoding"));
            assertTrue(postRequest.getHeader("Content-Length") == null || "0".equals(postRequest.getHeader("Content-Length")));

            assertEquals("PUT accepted", client.put("must not be sent", settings));
            RecordedRequest putRequest = server.takeRequest();
            assertEquals("PUT", putRequest.getMethod());
            assertEquals(0, putRequest.getBody().length);
            assertNull(putRequest.getHeader("Transfer-Encoding"));
            assertTrue(putRequest.getHeader("Content-Length") == null || "0".equals(putRequest.getHeader("Content-Length")));
        }
    }

    @Test
    public void testPost_File() throws IOException {
        File tempFile = File.createTempFile("test", ".txt");
        IOUtil.write("test content", tempFile);
        server.enqueue(new MockResponse().setBody("OK"));
        HttpClient client = HttpClient.create(baseUrl);
        assertEquals("OK", client.post(tempFile, String.class));
        tempFile.delete();
    }

    @Test
    public void testPost_InputStream() throws IOException {
        java.io.InputStream is = new java.io.ByteArrayInputStream("test content".getBytes());
        server.enqueue(new MockResponse().setBody("OK"));
        HttpClient client = HttpClient.create(baseUrl);
        assertEquals("OK", client.post(is, String.class));
    }

    @Test
    public void testPost_Reader() throws IOException {
        java.io.Reader reader = new java.io.StringReader("test content");
        server.enqueue(new MockResponse().setBody("OK"));
        HttpClient client = HttpClient.create(baseUrl);
        assertEquals("OK", client.post(reader, String.class));
    }

    @Test
    public void testPut() throws IOException {
        server.enqueue(new MockResponse().setBody("Updated"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.put("test data");
        assertEquals("Updated", response);
    }

    @Test
    public void testPutWithResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Updated"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.put("test data", String.class);
        assertEquals("Updated", response);
    }

    @Test
    public void testPutWithSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("Updated"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.put("test data", settings);
        assertEquals("Updated", response);
    }

    @Test
    public void testPutWithSettingsAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Updated"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.put("test data", settings, String.class);
        assertEquals("Updated", response);
    }

    @Test
    public void testPutWithMap() throws IOException {
        server.enqueue(new MockResponse().setBody("put response"));
        HttpClient client = HttpClient.create(baseUrl);
        java.util.Map<String, String> body = new HashMap<>();
        body.put("key", "value");
        String result = client.put(body, String.class);
        assertEquals("put response", result);
    }

    @Test
    public void testHead() throws IOException {
        server.enqueue(new MockResponse());
        HttpClient client = HttpClient.create(baseUrl);
        // M14: head() now returns an HttpResponse (status + headers) instead of void.
        HttpResponse response = client.head();
        assertNotNull(response);

        RecordedRequest request = server.takeRequest();
        assertEquals("HEAD", request.getMethod());
    }

    @Test
    public void testHeadWithSettings() throws IOException {
        server.enqueue(new MockResponse());
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        HttpResponse response = client.head(settings);
        assertNotNull(response);

        RecordedRequest request = server.takeRequest();
        assertEquals("HEAD", request.getMethod());
    }

    @Test
    public void testExecuteWithHttpMethod() throws IOException {
        server.enqueue(new MockResponse().setBody("Response"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.execute(HttpMethod.GET, null);
        assertEquals("Response", response);
    }

    @Test
    public void testExecuteWithHttpMethodAndResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody("Response"));
        HttpClient client = HttpClient.create(baseUrl);
        String response = client.execute(HttpMethod.GET, null, String.class);
        assertEquals("Response", response);
    }

    @Test
    public void testExecuteWithHttpMethodAndSettings() throws IOException {
        server.enqueue(new MockResponse().setBody("Response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.execute(HttpMethod.GET, null, settings);
        assertEquals("Response", response);
    }

    @Test
    public void testExecuteWithAllParameters() throws IOException {
        server.enqueue(new MockResponse().setBody("Response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        String response = client.execute(HttpMethod.GET, null, settings, String.class);
        assertEquals("Response", response);
    }

    @Test
    public void testExecuteToFile() throws IOException {
        server.enqueue(new MockResponse().setBody("File content"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        File tempFile = File.createTempFile("test", ".txt");
        tempFile.deleteOnExit();

        client.execute(HttpMethod.GET, null, settings, tempFile);

        String content = new String(Files.readAllBytes(tempFile.toPath()));
        assertEquals("File content", content);
    }

    @Test
    public void testExecuteToOutputStream() throws IOException {
        server.enqueue(new MockResponse().setBody("Stream content"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        client.execute(HttpMethod.GET, null, settings, baos);

        assertEquals("Stream content", baos.toString());
    }

    @Test
    public void testExecuteToWriter() throws IOException {
        server.enqueue(new MockResponse().setBody("Writer content"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        StringWriter writer = new StringWriter();
        client.execute(HttpMethod.GET, null, settings, writer);

        assertEquals("Writer content", writer.toString());
    }

    @Test
    public void testExecute_404Error() {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("Not Found"));
        HttpClient client = HttpClient.create(baseUrl);
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> client.get());
    }

    @Test
    public void testExecute_500Error() {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("Internal Server Error"));
        HttpClient client = HttpClient.create(baseUrl);
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> client.get());
    }

    @Test
    public void testExecuteWithOutputStreamResult() throws IOException {
        server.enqueue(new MockResponse().setBody("stream response"));
        HttpClient client = HttpClient.create(baseUrl);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        client.execute(com.landawn.abacus.http.HttpMethod.POST, "test body", null, baos);
        assertEquals("stream response", baos.toString());
    }

    @Test
    public void testExecuteWithWriterResult() throws IOException {
        server.enqueue(new MockResponse().setBody("writer response"));
        HttpClient client = HttpClient.create(baseUrl);
        StringWriter sw = new StringWriter();
        client.execute(com.landawn.abacus.http.HttpMethod.POST, "test body", null, sw);
        assertEquals("writer response", sw.toString());
    }

    @Test
    public void testExecuteHead() throws IOException {
        server.enqueue(new MockResponse().setBody(""));
        HttpClient client = HttpClient.create(baseUrl);
        client.execute(com.landawn.abacus.http.HttpMethod.HEAD, null, String.class);

        assertEquals("HEAD", server.takeRequest().getMethod());
    }

    @Test
    public void testIsOneWayRequest_viaVoidResultClass() throws IOException {
        server.enqueue(new MockResponse().setBody(""));
        HttpClient client = HttpClient.create(baseUrl);
        assertNull(client.get(Void.class));
        assertEquals("GET", server.takeRequest().getMethod());
    }

    @Test
    public void testOpenConnectionWithHttpMethodSettingsDoOutputAndResultClass() throws IOException {
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        HttpURLConnection connection = client.openConnection(HttpMethod.GET, settings, false);
        assertNotNull(connection);
        assertEquals("GET", connection.getRequestMethod());
    }

    @Test
    public void testOpenConnectionWithAllParameters() throws IOException {
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();
        HttpURLConnection connection = client.openConnection(HttpMethod.GET, "param=value", settings, false);
        assertNotNull(connection);
        String urlStr = connection.getURL().toString();
        assertTrue(urlStr.contains("param=value"));
    }

    @Test
    public void testOpenConnection() throws IOException {
        HttpClient client = HttpClient.create(baseUrl);
        HttpURLConnection connection = client.openConnection(HttpMethod.GET, null, false);
        assertNotNull(connection);
        assertEquals("GET", connection.getRequestMethod());
    }

    @Test
    public void testOpenConnectionRequestSettingsOverrideBaseUseCaches() throws IOException {
        HttpSettings baseSettings = HttpSettings.create().useCaches(false);
        HttpClient client = HttpClient.create(baseUrl, 16, 5000L, 10000L, baseSettings);
        HttpSettings requestSettings = HttpSettings.create().useCaches(true);

        HttpURLConnection connection = client.openConnection(HttpMethod.GET, requestSettings, false);
        assertTrue(connection.getUseCaches());
        connection.disconnect();
    }

    @Test
    public void testOpenConnectionSaturatesLongRequestTimeouts() throws IOException {
        final HttpClient client = HttpClient.create(baseUrl);
        final HttpSettings requestSettings = HttpSettings.create().setConnectTimeout(Long.MAX_VALUE).setReadTimeout(Long.MAX_VALUE);

        try {
            final HttpURLConnection connection = client.openConnection(HttpMethod.GET, requestSettings, false);

            assertEquals(Integer.MAX_VALUE, connection.getConnectTimeout());
            assertEquals(Integer.MAX_VALUE, connection.getReadTimeout());
            connection.disconnect();
        } finally {
            client.close();
        }
    }

    @Test
    public void testOpenConnectionWithQueryParameters() throws IOException {
        HttpClient client = HttpClient.create(baseUrl);
        HttpURLConnection connection = client.openConnection(HttpMethod.GET, "param=value", null, false);
        assertNotNull(connection);
        String urlStr = connection.getURL().toString();
        assertTrue(urlStr.contains("param=value"));
    }

    @Test
    public void testOpenConnectionDoesNotExhaustConnectionLimit() throws IOException {
        HttpClient client = HttpClient.create(baseUrl, 1);

        HttpURLConnection firstConnection = client.openConnection(HttpMethod.GET, null, false);
        assertNotNull(firstConnection);
        firstConnection.disconnect();

        HttpURLConnection secondConnection = client.openConnection(HttpMethod.GET, null, false);
        assertNotNull(secondConnection);
        secondConnection.disconnect();

        server.enqueue(new MockResponse().setBody("OK"));
        assertEquals("OK", client.get());
    }

    @Test
    public void testClose() {
        HttpClient client = HttpClient.create("https://api.example.com");
        client.close();
        assertNotNull(client);
    }

    @Test
    public void testCloseDoesNotShutDownCallerOwnedExecutor() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        final HttpClient client = HttpClient.create("https://api.example.com", 1, 1_000L, 1_000L, executor);

        try {
            client.close();

            assertFalse(executor.isShutdown());
            assertEquals(42, executor.submit(() -> 42).get());
        } finally {
            executor.shutdownNow();
        }
    }

    // M13: HttpClient implements AutoCloseable (usable in try-with-resources).
    @Test
    public void testAutoCloseable() throws IOException {
        server.enqueue(new MockResponse().setBody("OK"));
        try (HttpClient client = HttpClient.create(baseUrl)) {
            assertTrue(client instanceof AutoCloseable);
            assertEquals("OK", client.get());
        }
    }

    @Test
    public void testAsyncGet() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncGet();
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncGetWithSettings() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncGet(settings);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncGetWithQueryParameters() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncGet("param=value");
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncGetWithQueryParametersAndSettings() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncGet("param=value", settings);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncGetWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncGet(String.class);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncGetWithSettingsAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncGet(settings, String.class);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncGetWithQueryParametersAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncGet("param=value", String.class);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncGetWithAllParametersAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncGet("param=value", settings, String.class);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncDelete() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncDelete();
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncDeleteWithSettings() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncDelete(settings);
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncDeleteWithQueryParameters() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncDelete("id=123");
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncDeleteWithQueryParametersAndSettings() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncDelete("id=123", settings);
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncDeleteWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncDelete(String.class);
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncDeleteWithSettingsAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncDelete(settings, String.class);
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncDeleteWithQueryParametersAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncDelete("id=123", String.class);
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncDeleteWithAllParametersAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async deleted"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncDelete("id=123", settings, String.class);
        String response = future.get();
        assertEquals("Async deleted", response);
    }

    @Test
    public void testAsyncPost() throws Exception {
        server.enqueue(new MockResponse().setBody("Async created"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncPost("test data");
        String response = future.get();
        assertEquals("Async created", response);
    }

    @Test
    public void testAsyncPostWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async created"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncPost("test data", String.class);
        String response = future.get();
        assertEquals("Async created", response);
    }

    @Test
    public void testAsyncPostWithSettings() throws Exception {
        server.enqueue(new MockResponse().setBody("Async created"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncPost("test data", settings);
        String response = future.get();
        assertEquals("Async created", response);
    }

    @Test
    public void testAsyncPostWithSettingsAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async created"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncPost("test data", settings, String.class);
        String response = future.get();
        assertEquals("Async created", response);
    }

    @Test
    public void testAsyncPut() throws Exception {
        server.enqueue(new MockResponse().setBody("Async updated"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncPut("test data");
        String response = future.get();
        assertEquals("Async updated", response);
    }

    @Test
    public void testAsyncPutWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async updated"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncPut("test data", String.class);
        String response = future.get();
        assertEquals("Async updated", response);
    }

    @Test
    public void testAsyncPutWithSettings() throws Exception {
        server.enqueue(new MockResponse().setBody("Async updated"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncPut("test data", settings);
        String response = future.get();
        assertEquals("Async updated", response);
    }

    @Test
    public void testAsyncPutWithSettingsAndResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async updated"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncPut("test data", settings, String.class);
        String response = future.get();
        assertEquals("Async updated", response);
    }

    @Test
    public void testAsyncHead() throws Exception {
        server.enqueue(new MockResponse());
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<HttpResponse> future = client.asyncHead();
        HttpResponse response = future.get();

        assertEquals(200, response.statusCode());

        RecordedRequest request = server.takeRequest();
        assertEquals("HEAD", request.getMethod());
    }

    @Test
    public void testAsyncHeadWithSettings() throws Exception {
        server.enqueue(new MockResponse());
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<HttpResponse> future = client.asyncHead(settings);
        HttpResponse response = future.get();

        assertEquals(200, response.statusCode());

        RecordedRequest request = server.takeRequest();
        assertEquals("HEAD", request.getMethod());
    }

    @Test
    public void testAsyncExecute() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncExecute(HttpMethod.GET, null);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncExecuteWithResultClass() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);

        ContinuableFuture<String> future = client.asyncExecute(HttpMethod.GET, null, String.class);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncExecuteWithSettings() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncExecute(HttpMethod.GET, null, settings);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncExecuteWithAllParameters() throws Exception {
        server.enqueue(new MockResponse().setBody("Async response"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ContinuableFuture<String> future = client.asyncExecute(HttpMethod.GET, null, settings, String.class);
        String response = future.get();
        assertEquals("Async response", response);
    }

    @Test
    public void testAsyncExecuteToFile() throws Exception {
        server.enqueue(new MockResponse().setBody("File content"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        File tempFile = File.createTempFile("test", ".txt");
        tempFile.deleteOnExit();

        ContinuableFuture<Void> future = client.asyncExecute(HttpMethod.GET, null, settings, tempFile);
        future.get();

        String content = new String(Files.readAllBytes(tempFile.toPath()));
        assertEquals("File content", content);
    }

    @Test
    public void testAsyncExecuteToOutputStream() throws Exception {
        server.enqueue(new MockResponse().setBody("Stream content"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ContinuableFuture<Void> future = client.asyncExecute(HttpMethod.GET, null, settings, baos);
        future.get();

        assertEquals("Stream content", baos.toString());
    }

    @Test
    public void testAsyncExecuteToWriter() throws Exception {
        server.enqueue(new MockResponse().setBody("Writer content"));
        HttpClient client = HttpClient.create(baseUrl);
        HttpSettings settings = HttpSettings.create();

        StringWriter writer = new StringWriter();
        ContinuableFuture<Void> future = client.asyncExecute(HttpMethod.GET, null, settings, writer);
        future.get();

        assertEquals("Writer content", writer.toString());
    }

    // ------------------------------------------------------------------------------------------
    // 2026-09-08 spillover S3 ITEM 1 (finding 42): PATCH/CONNECT are refused by HttpClient itself,
    // with the same UnsupportedOperationException HttpRequest raises, instead of reaching
    // HttpURLConnection.setRequestMethod and surfacing as UncheckedIOException(ProtocolException).
    // ------------------------------------------------------------------------------------------

    @Test
    public void reviewFixes20260908_patchAndConnectAreRejectedByEveryEntryPoint() throws Exception {
        final HttpClient client = HttpClient.create(baseUrl);

        try {
            for (final HttpMethod method : new HttpMethod[] { HttpMethod.PATCH, HttpMethod.CONNECT }) {
                final HttpSettings settings = HttpSettings.create();

                final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class, () -> client.execute(method, "body"));
                assertTrue(e.getMessage().contains("HttpMethod." + method.name()), e.getMessage());
                assertTrue(e.getMessage().contains("java.net.HttpURLConnection"), e.getMessage());

                assertThrows(UnsupportedOperationException.class, () -> client.execute(method, "body", String.class));
                assertThrows(UnsupportedOperationException.class, () -> client.execute(method, "body", settings));
                assertThrows(UnsupportedOperationException.class, () -> client.execute(method, "body", settings, String.class));
                assertThrows(UnsupportedOperationException.class, () -> client.execute(method, "body", settings, new File("unused.txt")));
                assertThrows(UnsupportedOperationException.class, () -> client.execute(method, "body", settings, new ByteArrayOutputStream()));
                assertThrows(UnsupportedOperationException.class, () -> client.execute(method, "body", settings, new StringWriter()));

                // the advanced, caller-managed connection factories refuse the method as well
                assertThrows(UnsupportedOperationException.class, () -> client.openConnection(method, settings, false));
                assertThrows(UnsupportedOperationException.class, () -> client.openConnection(method, null, settings, false));

                // asynchronously the same exception arrives through the future
                final ExecutionException async = assertThrows(ExecutionException.class, () -> client.asyncExecute(method, "body").get());
                assertTrue(async.getCause() instanceof UnsupportedOperationException, String.valueOf(async.getCause()));

                assertNull(server.takeRequest(), method + " must be rejected before any request is sent");
            }

            // The seven methods HttpURLConnection can issue are unaffected.
            server.enqueue(new MockResponse().setBody("ok"));
            assertEquals("ok", client.execute(HttpMethod.GET, null));
        } finally {
            client.close();
        }
    }

    @Test
    public void reviewFixes20260908_rejectedMethodDoesNotConsumeAnInFlightSlot() throws Exception {
        // maxConnection == 1: had the guard run after the in-flight counter was incremented, the
        // rejected request would have leaked the only slot and this GET would be refused.
        final HttpClient client = HttpClient.create(baseUrl, 1, 1_000, 1_000);

        try {
            for (int i = 0; i < 5; i++) {
                assertThrows(UnsupportedOperationException.class, () -> client.execute(HttpMethod.PATCH, "body"));
            }

            server.enqueue(new MockResponse().setBody("still usable"));
            assertEquals("still usable", client.execute(HttpMethod.GET, null));
        } finally {
            client.close();
        }
    }

    // ------------------------------------------------------------------------------------------
    // 2026-09-08 spillover S3 ITEM 3 (finding 46): a Cookie collection reaches the wire as ONE
    // header line whose cookie-pairs are separated by "; " (RFC 6265 5.4), not comma-joined.
    // ------------------------------------------------------------------------------------------

    @Test
    public void reviewFixes20260908_cookieCollectionIsSentAsOneSemicolonJoinedLine() throws Exception {
        final HttpSettings settings = HttpSettings.create()
                .header("Cookie", Arrays.asList("a=1", "b=2"))
                .header("Accept-Encoding", Arrays.asList("gzip", "br"));
        final HttpClient client = HttpClient.create(baseUrl);

        try {
            // The request property is set by setHttpProperties(..) while the connection is opened, so the
            // rendering can be read back without a round trip.
            final HttpURLConnection connection = client.openConnection(HttpMethod.GET, settings, false);
            assertEquals("a=1; b=2", connection.getRequestProperty("Cookie"));
            // every other multiply-valued field keeps the comma-separated list grammar
            assertEquals("gzip, br", connection.getRequestProperty("Accept-Encoding"));
            connection.disconnect();

            server.enqueue(new MockResponse().setBody("ok"));
            assertEquals("ok", client.execute(HttpMethod.GET, null, settings));

            final RecordedRequest recorded = server.takeRequest();
            assertEquals("a=1; b=2", recorded.getHeader("Cookie"));
            assertEquals("gzip, br", recorded.getHeader("Accept-Encoding"));
        } finally {
            client.close();
        }
    }

    @Test
    public void testOpenConnectionDoesNotMaterialiseHeadersOnPerRequestSettings() {
        // Applying the per-request headers must only read the caller's settings: creating an empty
        // HttpHeaders on them flipped their getContentFormat() from null to NONE.
        final HttpSettings template = HttpSettings.create().setConnectTimeout(1234);
        assertNull(template.getContentFormat());

        final HttpClient client = HttpClient.create("http://localhost:1/never-connected");
        final HttpURLConnection connection = client.openConnection(HttpMethod.GET, template, false);
        connection.disconnect();

        assertNull(template.getContentFormat());
        assertTrue(template.toString().contains("headers=null"), template.toString());
        assertEquals(1234, connection.getConnectTimeout());
    }

    @Test
    public void testOpenConnectionStillAppliesPerRequestSettingsHeaders() {
        final HttpSettings template = HttpSettings.create().header("X-Trace", "abc");
        final HttpClient client = HttpClient.create("http://localhost:1/never-connected");
        final HttpURLConnection connection = client.openConnection(HttpMethod.GET, template, false);
        connection.disconnect();

        assertEquals("abc", connection.getRequestProperty("X-Trace"));
    }

    // ---- deep review 2026-10-26 G003 begin ----
    // G003-01: with streamRequestBody(true) a body source failing mid-transfer must abort the request. Closing the chunked
    // stream used to send the final chunk, so the server processed the truncated body as a complete request.
    @Test
    public void testExecute_streamedBodySourceFailureAbortsRequest() throws Exception {
        final java.util.concurrent.BlockingQueue<String> outcomes = new java.util.concurrent.LinkedBlockingQueue<>();
        final com.sun.net.httpserver.HttpServer httpServer = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/upload", exchange -> {
            try (exchange) {
                try {
                    outcomes.add("complete:" + exchange.getRequestBody().readAllBytes().length);
                } catch (final IOException e) {
                    outcomes.add("aborted");
                    return;
                }

                exchange.sendResponseHeaders(204, -1);
            }
        });
        httpServer.start();

        try {
            final HttpClient client = HttpClient.create("http://127.0.0.1:" + httpServer.getAddress().getPort() + "/upload");

            for (final ContentFormat format : new ContentFormat[] { null, ContentFormat.GZIP }) {
                final HttpSettings settings = HttpSettings.create().streamRequestBody(true).setReadTimeout(5_000).setContentFormat(format);
                final InputStream failingSource = new InputStream() {
                    private int count = 0;

                    @Override
                    public int read() throws IOException {
                        final byte[] one = new byte[1];
                        return read(one, 0, 1) < 0 ? -1 : one[0];
                    }

                    @Override
                    public int read(final byte[] b, final int off, final int len) throws IOException {
                        if (count >= 20_000) {
                            throw new IOException("source failed");
                        }

                        final int n = Math.min(len, 20_000 - count);
                        Arrays.fill(b, off, off + n, (byte) 'a');
                        count += n;
                        return n;
                    }
                };

                final com.landawn.abacus.exception.UncheckedIOException e = assertThrows(com.landawn.abacus.exception.UncheckedIOException.class,
                        () -> client.post(failingSource, settings, Void.class));
                assertEquals("source failed", e.getCause().getMessage());
                assertEquals("aborted", outcomes.poll(10, java.util.concurrent.TimeUnit.SECONDS), String.valueOf(format));
            }
        } finally {
            httpServer.stop(0);
        }
    }

    // G003-01: with streamRequestBody(true) a missing File body was announced as Content-Length 0 (File.length()), so the empty
    // request was already complete on the wire when opening the file failed. Nothing may reach the server.
    @Test
    public void testExecute_streamedMissingFileBodySendsNothing(@org.junit.jupiter.api.io.TempDir final java.nio.file.Path directory) {
        final File missing = directory.resolve("missing.bin").toFile();
        final HttpClient client = HttpClient.create(baseUrl, 2, 5_000, 5_000);
        final HttpSettings settings = HttpSettings.create().streamRequestBody(true);

        server.enqueue(new MockResponse().setBody("first"));
        server.enqueue(new MockResponse().setBody("second"));

        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> client.post(missing, settings, Void.class));

        // The mock server handles connections one at a time in arrival order, so once this request has completed every
        // earlier request is recorded.
        assertNotNull(client.get(String.class));
        assertEquals("GET", server.takeRequest().getMethod());
        assertNull(server.takeRequest());
    }
    // ---- deep review 2026-10-26 G003 end ----

    // ---- deep review 2026-10-26 verify G120 begin ----
    // G003-01/G004-02: a streamed body failing in a Reader, in the serializer (RuntimeException) or in the encoder (Brotli: HttpUtil and
    // HttpClient both disconnect) is aborted on the wire; successful streamed bodies, the in-flight slot and the next request are unaffected.
    @Test
    public void testExecute_streamedBodyFailuresAbortAndClientStaysUsable() throws Exception {
        final java.util.concurrent.BlockingQueue<String> uploads = new java.util.concurrent.LinkedBlockingQueue<>();
        final java.util.concurrent.BlockingQueue<String> pings = new java.util.concurrent.LinkedBlockingQueue<>();
        final com.sun.net.httpserver.HttpServer httpServer = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/", exchange -> {
            try (exchange) {
                final java.util.concurrent.BlockingQueue<String> outcomes = exchange.getRequestURI().getPath().equals("/ping") ? pings : uploads;

                try {
                    outcomes.add("complete:" + exchange.getRequestBody().readAllBytes().length);
                } catch (final IOException e) {
                    outcomes.add("aborted");
                    return;
                }

                final byte[] response = "pong".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        httpServer.start();

        try {
            final String url = "http://127.0.0.1:" + httpServer.getAddress().getPort();
            final AtomicInteger counter = new AtomicInteger();
            final HttpClient client = HttpClient.create(url + "/upload", 4, 5_000, 5_000, HttpSettings.create(), counter, executor);
            final HttpClient ping = HttpClient.create(url + "/ping", 4, 5_000, 5_000, HttpSettings.create(), counter, executor);
            final HttpSettings streamed = HttpSettings.create().streamRequestBody(true);

            // Leaves a keep-alive connection in the JDK cache for the next request to pick up.
            assertEquals("pong", ping.get(String.class));
            assertEquals("complete:0", pings.poll(10, java.util.concurrent.TimeUnit.SECONDS));

            final java.io.Reader failingReader = new java.io.Reader() {
                private int count = 0;

                @Override
                public int read(final char[] buffer, final int off, final int len) throws IOException {
                    if (count >= 20_000) {
                        throw new IOException("reader failed");
                    }

                    final int n = Math.min(len, 20_000 - count);
                    Arrays.fill(buffer, off, off + n, 'r');
                    count += n;
                    return n;
                }

                @Override
                public void close() {
                }
            };

            final com.landawn.abacus.exception.UncheckedIOException readerFailure = assertThrows(com.landawn.abacus.exception.UncheckedIOException.class,
                    () -> client.post(failingReader, streamed, String.class));
            assertEquals("reader failed", readerFailure.getCause().getMessage());
            assertEquals("aborted", uploads.poll(10, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, counter.get());
            assertEquals("pong", ping.get(String.class));
            assertEquals("complete:0", pings.poll(10, java.util.concurrent.TimeUnit.SECONDS));

            final Map<String, Object> unserializable = new java.util.LinkedHashMap<>();
            unserializable.put("a", "x".repeat(20_000));
            unserializable.put("b", new Object() {
            });

            assertThrows(RuntimeException.class, () -> client.post(unserializable, streamed, String.class));
            assertEquals("aborted", uploads.poll(10, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, counter.get());
            assertEquals("pong", ping.get(String.class));
            assertEquals("complete:0", pings.poll(10, java.util.concurrent.TimeUnit.SECONDS));

            final UnsupportedOperationException brotli = assertThrows(UnsupportedOperationException.class,
                    () -> client.post(Map.of("a", 1), streamed.copy().setContentFormat(ContentFormat.JSON_BR), String.class));
            assertEquals("Unsupported content encoding: Brotli for HTTP request", brotli.getMessage());
            assertEquals(0, brotli.getSuppressed().length);
            assertEquals("aborted", uploads.poll(10, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, counter.get());
            assertEquals("pong", ping.get(String.class));
            assertEquals("complete:0", pings.poll(10, java.util.concurrent.TimeUnit.SECONDS));

            // Successful streamed Reader / serialized bodies arrive complete, exactly as in the default buffered mode.
            for (final HttpSettings settings : new HttpSettings[] { HttpSettings.create(), streamed }) {
                assertEquals("pong", client.post(new java.io.StringReader("r".repeat(20_000)), settings, String.class));
                assertEquals("complete:20000", uploads.poll(10, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals("pong", client.post(Map.of("a", "x".repeat(20_000)), settings, String.class));
                assertEquals("complete:" + com.landawn.abacus.util.N.toJson(Map.of("a", "x".repeat(20_000))).length(),
                        uploads.poll(10, java.util.concurrent.TimeUnit.SECONDS));
            }

            // The default buffered mode is unchanged: a failing body sends nothing at all.
            final IllegalStateException bufferedFailure = assertThrows(IllegalStateException.class, () -> client.post(new java.io.Reader() {
                @Override
                public int read(final char[] buffer, final int off, final int len) {
                    throw new IllegalStateException("buffered reader failed");
                }

                @Override
                public void close() {
                }
            }, String.class));
            assertEquals("buffered reader failed", bufferedFailure.getMessage());
            assertEquals(0, counter.get());
            assertEquals("pong", ping.get(String.class));
            assertEquals("complete:0", pings.poll(10, java.util.concurrent.TimeUnit.SECONDS));
            assertNull(uploads.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS));
            assertEquals(0, counter.get());
        } finally {
            httpServer.stop(0);
        }
    }
    // ---- deep review 2026-10-26 verify G120 end ----

    @TempDir
    Path tempDir;

    private HttpServer server2;
    private String baseUrl2;

    @BeforeEach
    public void startServer() throws IOException {
        server2 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server2.createContext("/json", ex -> respond(ex, "application/json", "{\"a\":1,\"b\":\"x\"}".getBytes(StandardCharsets.UTF_8)));
        server2.createContext("/form", ex -> respond(ex, "application/x-www-form-urlencoded", "a=1&b=x".getBytes(StandardCharsets.UTF_8)));
        server2.createContext("/text", ex -> respond(ex, "text/plain; charset=UTF-8", "hello".getBytes(StandardCharsets.UTF_8)));
        server2.createContext("/echo", ex -> {
            final byte[] body;
            try (InputStream in = ex.getRequestBody()) {
                body = in.readAllBytes();
            }
            final String encoding = ex.getRequestHeaders().getFirst("Content-Encoding");
            if (encoding != null) {
                ex.getResponseHeaders().add("Content-Encoding", encoding);
            }
            respond(ex, ex.getRequestHeaders().getFirst("Content-Type"), body);
        });
        server2.start();
        baseUrl2 = "http://127.0.0.1:" + server2.getAddress().getPort();
    }

    @AfterEach
    public void stopServer() {
        if (server2 != null) {
            server2.stop(0);
        }
    }

    private static void respond(final HttpExchange ex, final String contentType, final byte[] body) throws IOException {
        if (contentType != null) {
            ex.getResponseHeaders().add("Content-Type", contentType);
        }
        ex.sendResponseHeaders(200, body.length == 0 ? -1 : body.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(body);
        }
    }

    @Test
    public void testGetDeserializesJsonIntoMap() {
        final HttpClient client = HttpClient.create(baseUrl2 + "/json");
        final Map<?, ?> map = client.get(Map.class);
        assertEquals(2, map.size());
        assertEquals("x", map.get("b"));
    }

    @Test
    public void testGetBytesAndFormDecoding() {
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), HttpClient.create(baseUrl2 + "/text").get(byte[].class));

        final Map<?, ?> form = HttpClient.create(baseUrl2 + "/form").get(Map.class);
        assertEquals("1", String.valueOf(form.get("a")));
        assertEquals("x", String.valueOf(form.get("b")));
    }

    @Test
    public void testExecuteToOutputStreamAndWriter() {
        final HttpClient client = HttpClient.create(baseUrl2 + "/text");

        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        client.execute(HttpMethod.GET, null, HttpSettings.create(), bos);
        assertEquals("hello", bos.toString(StandardCharsets.UTF_8));

        final StringWriter sw = new StringWriter();
        client.execute(HttpMethod.GET, null, HttpSettings.create(), sw);
        assertEquals("hello", sw.toString());
    }

    @Test
    public void testExecuteRequestBodyVariants() throws IOException {
        final HttpClient client = HttpClient.create(baseUrl2 + "/echo");

        final File out = tempDir.resolve("out.txt").toFile();
        client.executeRequestBody(HttpMethod.POST, "abc", HttpSettings.create(), out);
        assertEquals("abc", new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8));

        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        client.executeRequestBody(HttpMethod.POST, "def", HttpSettings.create(), bos);
        assertEquals("def", bos.toString(StandardCharsets.UTF_8));

        final StringWriter sw = new StringWriter();
        client.executeRequestBody(HttpMethod.PUT, "ghi", HttpSettings.create(), sw);
        assertEquals("ghi", sw.toString());
    }

    @Test
    public void testKryoRoundTrip() {
        if (HttpUtil.kryoParser == null) {
            return; // kryo not on the class path
        }

        final HttpClient client = HttpClient.create(baseUrl2 + "/echo");
        final List<String> request = new ArrayList<>(Arrays.asList("a", "b"));
        final Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("list", request);

        final Object result = client.post(wrapper, HttpSettings.create().setContentFormat(ContentFormat.KRYO), LinkedHashMap.class);
        assertEquals(wrapper, result);
    }

    @Test
    public void testContentFormatLayeringAndOptOut() {
        final HttpClient gzipJsonClient = HttpClient.create(baseUrl2 + "/echo", 4, 5_000, 5_000,
                HttpSettings.create().setContentFormat(ContentFormat.JSON_GZIP));
        // Per-request plain text Content-Type opts out of client's JSON_GZIP format instead of falling back to JSON_GZIP.
        assertEquals(ContentFormat.NONE, gzipJsonClient.getContentFormat(HttpSettings.create().setContentType("text/plain")));

        final HttpClient xmlClient = HttpClient.create(baseUrl2 + "/echo", 4, 5_000, 5_000, HttpSettings.create().setContentFormat(ContentFormat.XML));
        // Per-request compression-only format combines with client's XML media type.
        assertEquals(ContentFormat.XML_GZIP, xmlClient.getContentFormat(HttpSettings.create().setContentFormat(ContentFormat.GZIP)));
        assertEquals(ContentFormat.XML_GZIP, xmlClient.getContentFormat(HttpSettings.create().setContentEncoding("gzip")));
        // A per-request Content-Type next to a compression-only format keeps its media type (it must not fall back to JSON).
        assertEquals(ContentFormat.XML_GZIP,
                xmlClient.getContentFormat(HttpSettings.create().setContentFormat(ContentFormat.GZIP).setContentType("application/xml")));
        final HttpClient jsonClient = HttpClient.create(baseUrl2 + "/echo", 4, 5_000, 5_000, HttpSettings.create().setContentFormat(ContentFormat.JSON));
        assertEquals(ContentFormat.XML_GZIP,
                jsonClient.getContentFormat(HttpSettings.create().setContentFormat(ContentFormat.GZIP).setContentType("application/xml")));
        assertEquals(ContentFormat.JSON_GZIP, jsonClient.getContentFormat(HttpSettings.create().setContentFormat(ContentFormat.GZIP)));

        // The same GZIP + XML settings as client defaults (no per-request override) must also serialize as XML.
        final HttpClient gzipXmlDefaultsClient = HttpClient.create(baseUrl2 + "/echo", 4, 5_000, 5_000,
                HttpSettings.create().setContentFormat(ContentFormat.GZIP).setContentType("application/xml"));
        assertEquals(ContentFormat.XML_GZIP, gzipXmlDefaultsClient.getContentFormat(null));
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("n", 3);
        final byte[] wire = gzipXmlDefaultsClient.post(body, byte[].class);
        final String echoed = new String(wire, java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(echoed.startsWith("<"), echoed);
        assertTrue(echoed.contains("<n>3</n>"), echoed);

        final HttpClient gzipHeaderClient = HttpClient.create(baseUrl2 + "/echo", 4, 5_000, 5_000, HttpSettings.create().setContentEncoding("gzip"));
        assertEquals(ContentFormat.XML_GZIP, gzipHeaderClient.getContentFormat(HttpSettings.create().setContentType("application/xml")));
    }

    // Buffered and compressed text bodies must complete the charset encoding: a stateful charset's final shift sequence
    // and a trailing unpaired surrogate's replacement byte were lost because the encoder was only flushed, never closed.
    @Test
    public void testBufferedAndCompressedTextBodiesCompleteTheCharsetEncoding() {
        final HttpClient client = HttpClient.create(baseUrl2 + "/echo");
        final java.nio.charset.Charset iso2022jp = java.nio.charset.Charset.forName("ISO-2022-JP");

        final String jp = "日";
        final String loneSurrogate = "a\ud800";
        final byte[] expectedJp = jp.getBytes(iso2022jp);
        final byte[] expectedUtf8 = loneSurrogate.getBytes(java.nio.charset.StandardCharsets.UTF_8);

        for (final boolean gzip : new boolean[] { false, true }) {
            for (final boolean streamed : new boolean[] { false, true }) {
                final java.util.function.Function<String, HttpSettings> settings = contentType -> {
                    final HttpSettings s = HttpSettings.create().streamRequestBody(streamed).setContentType(contentType);
                    return gzip ? s.setContentEncoding("gzip") : s;
                };
                final String label = "gzip=" + gzip + ", streamed=" + streamed;

                assertArrayEquals(expectedJp, client.post(jp, settings.apply("text/plain; charset=ISO-2022-JP"), byte[].class), label);
                assertArrayEquals(expectedJp, client.post(new java.io.StringReader(jp), settings.apply("text/plain; charset=ISO-2022-JP"), byte[].class),
                        label);
                assertArrayEquals(expectedUtf8, client.post(loneSurrogate, settings.apply("text/plain; charset=UTF-8"), byte[].class), label);
            }
        }
    }

    @Test
    public void testDoOutputFalseSkipsBodyAndPrimitiveVoidIsOneWay() {
        final HttpClient client = HttpClient.create(baseUrl2 + "/echo");
        assertTrue(client.isOneWayRequest(null, void.class, null, null, null));

        // Even with a conflicting Content-Encoding on settings, doOutput(false) suppresses body output cleanly.
        final String echoed = client.post("ignored-body", HttpSettings.create().doOutput(false).setContentEncoding("deflate"), String.class);
        assertEquals("", echoed);
    }

    @Test
    public void testExecuteEmptyResponsesReturnDefaultsForJsonXmlAndKryo() throws IOException {
        final HttpServer emptyServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        emptyServer.createContext("/empty-200-json", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        emptyServer.createContext("/empty-204-json", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        emptyServer.createContext("/empty-200-xml", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/xml");
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        emptyServer.createContext("/empty-204-xml", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/xml");
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        emptyServer.createContext("/empty-200-kryo", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/kryo");
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        emptyServer.createContext("/empty-204-kryo", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/kryo");
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        emptyServer.start();

        try {
            final String root = "http://127.0.0.1:" + emptyServer.getAddress().getPort();

            for (final String path : new String[] { "/empty-200-json", "/empty-204-json" }) {
                final HttpClient client = HttpClient.create(root + path);
                final Map<?, ?> map = client.execute(HttpMethod.GET, null, null, Map.class);
                assertNotNull(map, path);
                assertTrue(map.isEmpty(), path);

                final LinkedHashMap<?, ?> linkedMap = client.execute(HttpMethod.GET, null, null, LinkedHashMap.class);
                assertNotNull(linkedMap, path);
                assertTrue(linkedMap.isEmpty(), path);

                assertEquals(0, client.execute(HttpMethod.GET, null, null, int.class), path);
            }

            for (final String path : new String[] { "/empty-200-xml", "/empty-204-xml" }) {
                final HttpClient client = HttpClient.create(root + path);
                assertNull(client.execute(HttpMethod.GET, null, null, Map.class), path);
                assertNull(client.execute(HttpMethod.GET, null, null, LinkedHashMap.class), path);
                assertEquals(0, client.execute(HttpMethod.GET, null, null, int.class), path);
            }

            if (HttpUtil.kryoParser != null) {
                for (final String path : new String[] { "/empty-200-kryo", "/empty-204-kryo" }) {
                    final HttpClient client = HttpClient.create(root + path);
                    assertNull(client.execute(HttpMethod.GET, null, null, Map.class), path);
                    assertNull(client.execute(HttpMethod.GET, null, null, LinkedHashMap.class), path);
                    assertEquals(0, client.execute(HttpMethod.GET, null, null, int.class), path);
                }
            }
        } finally {
            emptyServer.stop(0);
        }
    }

    @Test
    public void testKryoPerRequestOverJsonClientAndCompressedFormAndPatchEarlyCheck() {
        // PATCH must fail up front even with a conflicting Content-Encoding header.
        final HttpClient jsonClient = HttpClient.create(baseUrl2 + "/echo", 4, 5_000, 5_000, HttpSettings.create().setContentFormat(ContentFormat.JSON));
        assertThrows(UnsupportedOperationException.class,
                () -> jsonClient.execute(HttpMethod.PATCH, Map.of("a", 1), HttpSettings.create().setContentEncoding("deflate"), String.class));

        // Compression-only GZIP with FORM_URL_ENCODED Content-Type must serialize as form-urlencoded, not JSON.
        final Map<String, Object> form = new LinkedHashMap<>();
        form.put("k", "v");
        final String echoedForm = jsonClient.post(form,
                HttpSettings.create().setContentType("application/x-www-form-urlencoded").setContentFormat(ContentFormat.GZIP), String.class);
        assertEquals("k=v", echoedForm);

        if (HttpUtil.kryoParser != null) {
            // Per-request KRYO over a JSON default client must send application/kryo (not inherit application/json).
            assertEquals(ContentFormat.KRYO, jsonClient.getContentFormat(HttpSettings.create().setContentFormat(ContentFormat.KRYO)));
            final Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("k", "kryo-val");
            final Map<?, ?> roundTrip = jsonClient.post(payload, HttpSettings.create().setContentFormat(ContentFormat.KRYO), LinkedHashMap.class);
            assertEquals(payload, roundTrip);

            // Compression-only GZIP with application/kryo Content-Type must serialize as Kryo + GZIP, not JSON.
            final Map<?, ?> gzippedKryo = jsonClient.post(payload,
                    HttpSettings.create().setContentType("application/kryo").setContentFormat(ContentFormat.GZIP), LinkedHashMap.class);
            assertEquals(payload, gzippedKryo);
        }
    }

    @Test
    public void testBufferedBodyFailureDisconnectsAndEmptyQueryPreservesCustomUrlHandler() throws Exception {
        final java.util.concurrent.atomic.AtomicBoolean disconnected = new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicInteger opened = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.net.URL customUrl = new java.net.URL("http", "127.0.0.1", 80, "/custom", new java.net.URLStreamHandler() {
            @Override
            protected java.net.URLConnection openConnection(final java.net.URL u) {
                opened.incrementAndGet();
                return new java.net.HttpURLConnection(u) {
                    @Override
                    public void disconnect() {
                        disconnected.set(true);
                    }

                    @Override
                    public boolean usingProxy() {
                        return false;
                    }

                    @Override
                    public void connect() {
                    }

                    @Override
                    public OutputStream getOutputStream() {
                        return new OutputStream() {
                            @Override
                            public void write(final int b) throws IOException {
                                throw new IOException("write failed");
                            }

                            @Override
                            public void write(final byte[] b, final int off, final int len) throws IOException {
                                throw new IOException("write failed");
                            }
                        };
                    }

                    @Override
                    public InputStream getInputStream() {
                        return new java.io.ByteArrayInputStream("custom-ok".getBytes(StandardCharsets.UTF_8));
                    }

                    @Override
                    public int getResponseCode() {
                        return 200;
                    }
                };
            }
        });

        final HttpClient client = HttpClient.create(customUrl);
        // Empty query map must reuse _url without re-parsing, preserving the custom URLStreamHandler.
        assertEquals("custom-ok", client.get(java.util.Collections.emptyMap(), null, String.class));
        assertEquals(1, opened.get());

        // Buffered-mode body write failure must disconnect the connection rather than leaking it.
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> client.post("payload", String.class));
        assertTrue(disconnected.get(), "connection must be disconnected on buffered body write failure");
    }

    @Test
    public void testUntypedResponseObjectAndScalarDecodingMatchesHttpResponse() {
        assertEquals("hello", HttpClient.create(baseUrl2 + "/text").get(Object.class));
        assertEquals(Map.of("a", 1, "b", "x"), HttpClient.create(baseUrl2 + "/json").get(Object.class));

        final HttpClient echoClient = HttpClient.create(baseUrl2 + "/echo");
        assertEquals(Integer.valueOf(42), echoClient.post("42", HttpSettings.create().setContentType("text/plain"), Integer.class));
        assertEquals("plain text body", echoClient.post("plain text body", HttpSettings.create().setContentType("text/plain"), Object.class));
    }
}
