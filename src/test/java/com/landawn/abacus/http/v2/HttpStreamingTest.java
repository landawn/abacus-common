package com.landawn.abacus.http.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.http.HttpMethod;
import com.sun.net.httpserver.HttpServer;

public class HttpStreamingTest extends TestBase {
    private static final String URL = "http://localhost:18080/stream";

    enum Delivery {
        LINES, PUBLISHER, INPUT_STREAM, BUFFERED_HANDLER, TYPED_INPUT_STREAM
    }

    static Stream<Arguments> deliveryCases() {
        return Stream.of(false, true)
                .flatMap(async -> Stream.of(Delivery.values())
                        .flatMap(delivery -> Stream.of(false, true)
                                .flatMap(owned -> Stream.of("full", "empty", "early").map(mode -> Arguments.of(async, delivery, owned, mode)))));
    }

    static Stream<Arguments> cleanupCases() {
        return Stream.of(false, true)
                .flatMap(publisher -> Stream.of(false, true)
                        .flatMap(owned -> Stream.of(false, true)
                                .flatMap(push -> Stream.of(false, true).map(race -> Arguments.of(publisher, owned, push, race)))));
    }

    static Stream<Arguments> failureCases() {
        return Stream.of(false, true)
                .flatMap(async -> Stream.of(Delivery.PUBLISHER, Delivery.LINES, Delivery.INPUT_STREAM).map(delivery -> Arguments.of(async, delivery)));
    }

    static Stream<Arguments> realOrphanCases() {
        return Stream.concat(
                Stream.of(Delivery.PUBLISHER, Delivery.LINES, Delivery.BUFFERED_HANDLER)
                        .flatMap(delivery -> Stream.of(false, true).map(owned -> Arguments.of(delivery, owned))),
                Stream.of(Arguments.of(Delivery.TYPED_INPUT_STREAM, true)));
    }

    @ParameterizedTest
    @MethodSource("realOrphanCases")
    public void testCancelledRealExchangeReleasesStreamingBody(final Delivery delivery, final boolean owned) throws Exception {
        final CountDownLatch received = new CountDownLatch(1);
        final CountDownLatch releaseHeaders = new CountDownLatch(1);
        final CountDownLatch releaseBody = new CountDownLatch(1);
        final CountDownLatch disposed = new CountDownLatch(1);
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final ExecutorService io = Executors.newSingleThreadExecutor();
        final HttpClient client = HttpClient.newBuilder().executor(io).build();
        server.createContext("/", exchange -> {
            try (exchange) {
                received.countDown();
                try {
                    if (!releaseHeaders.await(15, TimeUnit.SECONDS)) {
                        return;
                    }
                    exchange.sendResponseHeaders(200, 1000000);
                    exchange.getResponseBody().write("first\n".getBytes(StandardCharsets.UTF_8));
                    exchange.getResponseBody().flush();
                    releaseBody.await(15, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        server.start();
        try {
            final HttpRequest request = HttpRequest.create("http://127.0.0.1:" + server.getAddress().getPort(), client).closeHttpClientAfterExecution(owned);
            final CompletableFuture<?> result;
            if (delivery == Delivery.TYPED_INPUT_STREAM) {
                result = request.asyncGet(InputStream.class);
            } else if (delivery == Delivery.PUBLISHER) {
                result = request.asyncGet(info -> BodySubscribers.mapping(BodyHandlers.ofPublisher().apply(info),
                        original -> (Flow.Publisher<List<ByteBuffer>>) subscriber -> original.subscribe(new Flow.Subscriber<>() {
                            @Override
                            public void onSubscribe(final Flow.Subscription subscription) {
                                subscriber.onSubscribe(new Flow.Subscription() {
                                    @Override
                                    public void request(final long n) {
                                        subscription.request(n);
                                    }

                                    @Override
                                    public void cancel() {
                                        try {
                                            subscription.cancel();
                                        } finally {
                                            disposed.countDown();
                                        }
                                    }
                                });
                            }

                            @Override
                            public void onNext(final List<ByteBuffer> item) {
                                subscriber.onNext(item);
                            }

                            @Override
                            public void onError(final Throwable failure) {
                                subscriber.onError(failure);
                            }

                            @Override
                            public void onComplete() {
                                subscriber.onComplete();
                            }
                        })));
            } else if (delivery == Delivery.BUFFERED_HANDLER) {
                result = request.asyncGet(info -> BodySubscribers.mapping(BodySubscribers.ofInputStream(), input -> new BufferedInputStream(input) {
                    @Override
                    public void close() throws IOException {
                        try {
                            super.close();
                        } finally {
                            disposed.countDown();
                        }
                    }
                }));
            } else {
                result = request.asyncGet(info -> BodySubscribers.mapping(BodyHandlers.ofLines().apply(info), lines -> lines.onClose(disposed::countDown)));
            }
            assertTrue(received.await(10, TimeUnit.SECONDS));
            assertTrue(result.cancel(true));
            releaseHeaders.countDown();
            // For the unwrapped JDK subscriber, termination with a stalled body proves cancellation.
            if (delivery != Delivery.TYPED_INPUT_STREAM) {
                assertTrue(disposed.await(10, TimeUnit.SECONDS), "late response body must be closed/cancelled without a consumer");
            }
            if (owned) {
                assertTrue(client.awaitTermination(Duration.ofSeconds(10)));
            } else {
                assertFalse(client.isTerminated());
            }
        } finally {
            releaseHeaders.countDown();
            releaseBody.countDown();
            client.shutdownNow();
            server.stop(0);
            io.shutdownNow();
        }
    }

    private static <T> T readWith(final HttpRequest request, final BodyHandler<T> handler, final boolean async) throws Exception {
        return async ? request.asyncGet(handler).get(10, TimeUnit.SECONDS).body() : request.get(handler).body();
    }

    private static Object openBody(final HttpRequest request, final Delivery delivery, final boolean async) throws Exception {
        return switch (delivery) {
            case LINES -> readWith(request, BodyHandlers.ofLines(), async);
            case PUBLISHER -> readWith(request, BodyHandlers.ofPublisher(), async);
            case INPUT_STREAM -> readWith(request, BodyHandlers.ofInputStream(), async);
            case BUFFERED_HANDLER -> {
                final BodyHandler<BufferedInputStream> handler = info -> BodySubscribers.mapping(BodySubscribers.ofInputStream(), BufferedInputStream::new);
                final BufferedInputStream stream = readWith(request, handler, async);
                yield stream;
            }
            case TYPED_INPUT_STREAM -> async ? request.asyncGet(InputStream.class).get(10, TimeUnit.SECONDS) : request.get(InputStream.class);
        };
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void customInputStreamHandlerPreservesItsExactResult() throws Exception {
        for (final boolean async : new boolean[] { false, true }) {
            for (final boolean owned : new boolean[] { false, true }) {
                final HttpClient client = mock(HttpClient.class);
                final ByteArrayInputStream expected = new ByteArrayInputStream(new byte[] { 42 });
                final HttpResponse response = mock(HttpResponse.class);
                when(response.body()).thenReturn(expected);
                when(client.send(any(java.net.http.HttpRequest.class), any(BodyHandler.class))).thenReturn(response);
                when(client.sendAsync(any(java.net.http.HttpRequest.class), any(BodyHandler.class))).thenReturn(CompletableFuture.completedFuture(response));
                final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);
                try (ByteArrayInputStream body = readWith(request, BodyHandlers.replacing(expected), async)) {
                    assertSame(expected, body);
                    assertEquals(42, body.read());
                }
                verify(client, times(owned ? 1 : 0)).shutdown();
                verify(client, never()).close();
            }
        }
    }

    @ParameterizedTest
    @MethodSource("deliveryCases")
    @SuppressWarnings("unchecked")
    public void testStreamingDeliveryPrecedesConsumptionAndPreservesOwnership(final boolean async, final Delivery delivery, final boolean owned,
            final String mode) throws Exception {
        final CountDownLatch releaseBody = new CountDownLatch(1);
        final String content = mode.equals("empty") ? "" : "first\n" + "caf\u00e9\u4e2d\ud83d\ude00\n".repeat(12000);
        final byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final ExecutorService io = Executors.newSingleThreadExecutor();
        final ExecutorService caller = Executors.newSingleThreadExecutor();
        final HttpClient client = HttpClient.newBuilder().executor(io).build();
        server.createContext("/", exchange -> {
            try (exchange) {
                if (exchange.getRequestURI().getPath().equals("/reuse")) {
                    exchange.sendResponseHeaders(200, 2);
                    exchange.getResponseBody().write(new byte[] { 'o', 'k' });
                } else if (bytes.length == 0) {
                    exchange.sendResponseHeaders(200, -1);
                } else {
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes, 0, 6);
                    exchange.getResponseBody().flush();
                    try {
                        if (!releaseBody.await(20, TimeUnit.SECONDS)) {
                            return;
                        }
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    exchange.getResponseBody().write(bytes, 6, bytes.length - 6);
                }
            }
        });
        server.start();
        try {
            final String url = "http://127.0.0.1:" + server.getAddress().getPort();
            final HttpRequest request = HttpRequest.create(url, client).closeHttpClientAfterExecution(owned);
            // Both caller and client have one thread. Delivery must leave the caller free to release the body gate.
            final Object body = caller.submit(() -> openBody(request, delivery, async)).get(12, TimeUnit.SECONDS);
            if (mode.equals("early")) {
                dispose(body);
                releaseBody.countDown();
            } else {
                caller.submit(releaseBody::countDown).get(5, TimeUnit.SECONDS);
                if (delivery == Delivery.PUBLISHER) {
                    assertEquals(content, consume((Flow.Publisher<List<ByteBuffer>>) body).get(10, TimeUnit.SECONDS));
                } else if (body instanceof InputStream input) {
                    try (input) {
                        assertEquals(content, new String(input.readAllBytes(), StandardCharsets.UTF_8));
                    }
                } else {
                    try (Stream<String> lines = (Stream<String>) body) {
                        assertEquals(content.lines().toList(), lines.toList());
                    }
                }
            }
            if (owned) {
                assertTrue(client.awaitTermination(Duration.ofSeconds(10)), "owned client must terminate after consumption/cancellation");
            } else {
                assertFalse(client.isTerminated());
                assertEquals("ok", HttpRequest.create(url + "/reuse", client).get(String.class));
            }
        } finally {
            releaseBody.countDown();
            client.shutdownNow();
            server.stop(0);
            caller.shutdownNow();
            io.shutdownNow();
        }
    }

    @ParameterizedTest
    @MethodSource("cleanupCases")
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void testCancelledStreamingResponseDisposesOrphanExactlyOnce(final boolean publisher, final boolean owned, final boolean push, final boolean race)
            throws Exception {
        final HttpClient client = mock(HttpClient.class);
        final AtomicInteger disposed = new AtomicInteger();
        final Object body = publisher ? cancellingPublisher(disposed) : Stream.of("unused").onClose(disposed::incrementAndGet);
        final HttpResponse response = mock(HttpResponse.class);
        final AtomicReference<CompletableFuture<?>> publicResult = new AtomicReference<>();
        when(response.body()).thenAnswer(invocation -> {
            if (race) {
                publicResult.get().cancel(true);
            }
            return body;
        });
        final CompletableFuture<HttpResponse<Object>> upstream = new CompletableFuture<>();
        when(client.sendAsync(any(java.net.http.HttpRequest.class), any(BodyHandler.class))).thenReturn(upstream);
        when(client.sendAsync(any(java.net.http.HttpRequest.class), any(BodyHandler.class), any(HttpResponse.PushPromiseHandler.class))).thenReturn(upstream);
        final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);
        final BodyHandler handler = publisher ? BodyHandlers.ofPublisher() : BodyHandlers.ofLines();
        final CompletableFuture<?> result = push ? request.asyncExecute(HttpMethod.GET, handler, (a, b, c) -> {
        }) : request.asyncGet(handler);
        publicResult.set(result);
        if (!race) {
            assertTrue(result.cancel(true));
        }
        assertFalse(upstream.isCancelled());
        upstream.complete(response);
        assertTrue(result.isCancelled());
        assertEquals(1, disposed.get());
        verify(response).body();
        verify(client, times(owned ? 1 : 0)).shutdown();
        verify(client, never()).close();
        verify(client, never()).shutdownNow();
    }

    @ParameterizedTest
    @MethodSource("failureCases")
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void testShutdownFailureDisposesUndeliveredBodyWithoutBlockingClose(final boolean async, final Delivery delivery) throws Exception {
        for (final Throwable failure : new Throwable[] { new IllegalStateException("shutdown failed"), new AssertionError("shutdown failed") }) {
            final HttpClient client = mock(HttpClient.class);
            final AtomicInteger disposed = new AtomicInteger();
            final Object body;
            final BodyHandler<?> handler;
            if (delivery == Delivery.INPUT_STREAM) {
                handler = BodyHandlers.ofInputStream();
                body = new ByteArrayInputStream(new byte[0]) {
                    @Override
                    public void close() {
                        disposed.incrementAndGet();
                    }
                };
            } else {
                handler = delivery == Delivery.PUBLISHER ? BodyHandlers.ofPublisher() : BodyHandlers.ofLines();
                body = delivery == Delivery.PUBLISHER ? cancellingPublisher(disposed) : Stream.empty().onClose(disposed::incrementAndGet);
            }
            final HttpResponse response = mock(HttpResponse.class);
            when(response.body()).thenReturn(body);
            when(client.send(any(java.net.http.HttpRequest.class), any(BodyHandler.class))).thenReturn(response);
            when(client.sendAsync(any(java.net.http.HttpRequest.class), any(BodyHandler.class))).thenReturn(CompletableFuture.completedFuture(response));
            doThrow(failure).when(client).shutdown();
            final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(true);
            if (async) {
                assertSame(failure, assertThrows(CompletionException.class, () -> request.asyncGet(handler).join()).getCause());
            } else {
                assertSame(failure, assertThrows(failure.getClass(), () -> request.get(handler)));
            }
            assertEquals(1, disposed.get());
            verify(client, times(1)).shutdown();
            verify(client, never()).close();
        }
    }

    private static Flow.Publisher<Object> cancellingPublisher(final AtomicInteger disposed) {
        return subscriber -> subscriber.onSubscribe(new Flow.Subscription() {
            @Override
            public void request(final long n) {
                throw new AssertionError("orphan cleanup must not request bytes");
            }

            @Override
            public void cancel() {
                disposed.incrementAndGet();
            }
        });
    }

    private static void dispose(final Object body) throws IOException {
        if (body instanceof InputStream input) {
            input.close();
        } else if (body instanceof Stream<?> stream) {
            stream.close();
        } else if (body instanceof Flow.Publisher<?> publisher) {
            publisher.subscribe(new Flow.Subscriber<Object>() {
                @Override
                public void onSubscribe(final Flow.Subscription subscription) {
                    subscription.cancel();
                }

                @Override
                public void onNext(final Object item) {
                    throw new AssertionError("no demand");
                }

                @Override
                public void onError(final Throwable failure) {
                    throw new AssertionError(failure);
                }

                @Override
                public void onComplete() {
                }
            });
        }
    }

    private static CompletableFuture<String> consume(final Flow.Publisher<List<ByteBuffer>> publisher) {
        final CompletableFuture<String> result = new CompletableFuture<>();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(final Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(final List<ByteBuffer> items) {
                for (final ByteBuffer item : items) {
                    final byte[] chunk = new byte[item.remaining()];
                    item.get(chunk);
                    bytes.writeBytes(chunk);
                }
            }

            @Override
            public void onError(final Throwable failure) {
                result.completeExceptionally(failure);
            }

            @Override
            public void onComplete() {
                result.complete(bytes.toString(StandardCharsets.UTF_8));
            }
        });
        return result;
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void testOwnedClientSnapshotAndPushPromiseUsesNonBlockingShutdown() throws Exception {
        // 1. Mutating closeHttpClientAfterExecution after launching async execution must not close caller's shared client.
        final HttpClient sharedClient = mock(HttpClient.class);
        final CompletableFuture<HttpResponse<String>> upstream = new CompletableFuture<>();
        final HttpResponse<String> response = mock(HttpResponse.class);
        when(response.body()).thenReturn("ok");
        when(sharedClient.sendAsync(any(java.net.http.HttpRequest.class), any(BodyHandler.class))).thenReturn(upstream);

        final HttpRequest sharedReq = HttpRequest.create(URL, sharedClient).closeHttpClientAfterExecution(false);
        final CompletableFuture<HttpResponse<String>> fut = sharedReq.asyncGet(BodyHandlers.ofString());
        // Mutate builder while in flight:
        sharedReq.closeHttpClientAfterExecution(true);
        upstream.complete(response);
        assertEquals("ok", fut.get(5, TimeUnit.SECONDS).body());
        verify(sharedClient, never()).close();
        verify(sharedClient, never()).shutdown();

        // 2. PushPromiseHandler with owned client must use non-blocking shutdown(), not blocking close().
        final HttpClient ownedClient = mock(HttpClient.class);
        final HttpResponse<String> pushResp = mock(HttpResponse.class);
        when(pushResp.body()).thenReturn("pushed");
        when(ownedClient.sendAsync(any(java.net.http.HttpRequest.class), any(BodyHandler.class), any(HttpResponse.PushPromiseHandler.class)))
                .thenReturn(CompletableFuture.completedFuture(pushResp));

        final HttpResponse<String> got = HttpRequest.create(URL, ownedClient)
                .closeHttpClientAfterExecution(true)
                .asyncExecute(HttpMethod.GET, BodyHandlers.ofString(), (req, push, acceptor) -> {
                })
                .get(5, TimeUnit.SECONDS);
        assertEquals("pushed", got.body());
        verify(ownedClient, times(1)).shutdown();
        verify(ownedClient, never()).close();
    }
}
