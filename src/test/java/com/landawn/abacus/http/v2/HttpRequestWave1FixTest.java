package com.landawn.abacus.http.v2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.HttpResponseException;

public class HttpRequestWave1FixTest extends TestBase {
    private static final String URL = "http://example.test/resource";

    static Stream<Arguments> executionModes() {
        return Stream.of(false, true).flatMap(async -> Stream.of(false, true).map(owned -> Arguments.of(async, owned)));
    }

    // ---- Finding #239: getBody failure cleanup must close BaseStream and cancel Flow.Publisher ----

    @ParameterizedTest
    @MethodSource("executionModes")
    public void testGetBodyClosesBaseStreamOnErrorStatus(final boolean async, final boolean owned) throws Exception {
        for (final Throwable closeFailure : new Throwable[] { null, new IllegalStateException("stream close runtime"),
                new AssertionError("stream close error") }) {
            final AtomicInteger closeCalls = new AtomicInteger();
            final Stream<String> bodyStream = Stream.of("err").onClose(() -> {
                closeCalls.incrementAndGet();
                rethrowUnchecked(closeFailure);
            });
            final HttpResponse<Object> response = mockResponse(500, bodyStream, null);
            final HttpClient client = mockClient(response);
            final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);

            final HttpResponseException error = executeExpecting(async, () -> request.get(String.class), () -> request.asyncGet(String.class),
                    HttpResponseException.class);
            assertEquals(500, error.statusCode());
            assertEquals(1, closeCalls.get());
            assertSuppressedMatches(error, closeFailure);
            verify(client, times(owned ? 1 : 0)).shutdown();
            verify(client, never()).close();
        }
    }

    @ParameterizedTest
    @MethodSource("executionModes")
    public void testGetBodyClosesBaseStreamOnMetadataAndConversionFailure(final boolean async, final boolean owned) throws Exception {
        // (1) Failing response metadata access (headers() throws).
        {
            final IllegalStateException metadataFailure = new IllegalStateException("headers unavailable");
            final AssertionError closeFailure = new AssertionError("stream close error");
            final AtomicInteger closeCalls = new AtomicInteger();
            final Stream<String> bodyStream = Stream.of("ok").onClose(() -> {
                closeCalls.incrementAndGet();
                throw closeFailure;
            });
            final HttpResponse<Object> response = mockResponse(200, bodyStream, metadataFailure);
            final HttpClient client = mockClient(response);
            final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);

            final IllegalStateException thrown = executeExpecting(async, () -> request.get(String.class), () -> request.asyncGet(String.class),
                    IllegalStateException.class);
            assertSame(metadataFailure, thrown);
            assertEquals(1, closeCalls.get());
            assertSuppressedMatches(thrown, closeFailure);
            verify(client, times(owned ? 1 : 0)).shutdown();
            verify(client, never()).close();
        }

        // (2) Conversion failure on 2xx response (Stream cannot be converted to Integer).
        {
            final IllegalStateException closeFailure = new IllegalStateException("stream close on convert fail");
            final AtomicInteger closeCalls = new AtomicInteger();
            final Stream<String> bodyStream = Stream.of("not-an-int").onClose(() -> {
                closeCalls.incrementAndGet();
                throw closeFailure;
            });
            final HttpResponse<Object> response = mockResponse(200, bodyStream, null);
            final HttpClient client = mockClient(response);
            final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);

            final RuntimeException thrown = executeExpecting(async, () -> request.get(Integer.class), () -> request.asyncGet(Integer.class),
                    RuntimeException.class);
            assertEquals(1, closeCalls.get());
            assertSuppressedMatches(thrown, closeFailure);
            verify(client, times(owned ? 1 : 0)).shutdown();
            verify(client, never()).close();
        }
    }

    @ParameterizedTest
    @MethodSource("executionModes")
    public void testGetBodyCancelsFlowPublisherOnErrorStatus(final boolean async, final boolean owned) throws Exception {
        for (final Throwable cancelFailure : new Throwable[] { null, new IllegalStateException("publisher cancel runtime"),
                new AssertionError("publisher cancel error") }) {
            final AtomicInteger subscribeCalls = new AtomicInteger();
            final AtomicInteger cancelCalls = new AtomicInteger();
            final AtomicInteger requestCalls = new AtomicInteger();
            final Flow.Publisher<List<ByteBuffer>> publisher = trackingPublisher(subscribeCalls, cancelCalls, requestCalls, cancelFailure);
            final HttpResponse<Object> response = mockResponse(500, publisher, null);
            final HttpClient client = mockClient(response);
            final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);

            final HttpResponseException error = executeExpecting(async, () -> request.get(String.class), () -> request.asyncGet(String.class),
                    HttpResponseException.class);
            assertEquals(500, error.statusCode());
            assertEquals(1, subscribeCalls.get());
            assertEquals(1, cancelCalls.get());
            assertEquals(0, requestCalls.get());
            assertSuppressedMatches(error, cancelFailure);
            verify(client, times(owned ? 1 : 0)).shutdown();
            verify(client, never()).close();
        }
    }

    @ParameterizedTest
    @MethodSource("executionModes")
    public void testGetBodyCancelsFlowPublisherOnMetadataAndConversionFailure(final boolean async, final boolean owned) throws Exception {
        // (1) Failing response metadata access (headers() throws).
        {
            final IllegalStateException metadataFailure = new IllegalStateException("headers unavailable");
            final AssertionError cancelFailure = new AssertionError("publisher cancel error");
            final AtomicInteger subscribeCalls = new AtomicInteger();
            final AtomicInteger cancelCalls = new AtomicInteger();
            final AtomicInteger requestCalls = new AtomicInteger();
            final Flow.Publisher<List<ByteBuffer>> publisher = trackingPublisher(subscribeCalls, cancelCalls, requestCalls, cancelFailure);
            final HttpResponse<Object> response = mockResponse(200, publisher, metadataFailure);
            final HttpClient client = mockClient(response);
            final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);

            final IllegalStateException thrown = executeExpecting(async, () -> request.get(String.class), () -> request.asyncGet(String.class),
                    IllegalStateException.class);
            assertSame(metadataFailure, thrown);
            assertEquals(1, subscribeCalls.get());
            assertEquals(1, cancelCalls.get());
            assertEquals(0, requestCalls.get());
            assertSuppressedMatches(thrown, cancelFailure);
            verify(client, times(owned ? 1 : 0)).shutdown();
            verify(client, never()).close();
        }

        // (2) Conversion failure on 2xx response (Flow.Publisher cannot be converted to Integer).
        {
            final IllegalStateException cancelFailure = new IllegalStateException("publisher cancel on convert fail");
            final AtomicInteger subscribeCalls = new AtomicInteger();
            final AtomicInteger cancelCalls = new AtomicInteger();
            final AtomicInteger requestCalls = new AtomicInteger();
            final Flow.Publisher<List<ByteBuffer>> publisher = trackingPublisher(subscribeCalls, cancelCalls, requestCalls, cancelFailure);
            final HttpResponse<Object> response = mockResponse(200, publisher, null);
            final HttpClient client = mockClient(response);
            final HttpRequest request = HttpRequest.create(URL, client).closeHttpClientAfterExecution(owned);

            final RuntimeException thrown = executeExpecting(async, () -> request.get(Integer.class), () -> request.asyncGet(Integer.class),
                    RuntimeException.class);
            assertEquals(1, subscribeCalls.get());
            assertEquals(1, cancelCalls.get());
            assertEquals(0, requestCalls.get());
            assertSuppressedMatches(thrown, cancelFailure);
            verify(client, times(owned ? 1 : 0)).shutdown();
            verify(client, never()).close();
        }
    }

    // ---- helpers ----

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static HttpClient mockClient(final HttpResponse<Object> response) throws Exception {
        final HttpClient client = mock(HttpClient.class);
        when(client.send(any(java.net.http.HttpRequest.class), any(BodyHandler.class))).thenReturn(response);
        when(client.sendAsync(any(java.net.http.HttpRequest.class), any(BodyHandler.class)))
                .thenReturn((CompletableFuture) CompletableFuture.completedFuture(response));
        return client;
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<Object> mockResponse(final int status, final Object body, final RuntimeException headersFailure) {
        final HttpResponse<Object> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.uri()).thenReturn(URI.create(URL));
        if (headersFailure != null) {
            when(response.headers()).thenThrow(headersFailure);
        } else {
            when(response.headers()).thenReturn(java.net.http.HttpHeaders.of(Map.of("Content-Type", List.of("text/plain; charset=UTF-8")), (k, v) -> true));
        }
        when(response.body()).thenReturn(body);
        return response;
    }

    private static Flow.Publisher<List<ByteBuffer>> trackingPublisher(final AtomicInteger subscribeCalls, final AtomicInteger cancelCalls,
            final AtomicInteger requestCalls, final Throwable cancelFailure) {
        return subscriber -> {
            subscribeCalls.incrementAndGet();
            subscriber.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(final long n) {
                    requestCalls.incrementAndGet();
                }

                @Override
                public void cancel() {
                    cancelCalls.incrementAndGet();
                    rethrowUnchecked(cancelFailure);
                }
            });
        };
    }

    private static <E extends Throwable> E executeExpecting(final boolean async, final Runnable syncCall, final Supplier<CompletableFuture<?>> asyncCall,
            final Class<E> expectedType) {
        if (async) {
            final CompletionException completion = assertThrows(CompletionException.class, () -> asyncCall.get().join());
            return assertInstanceOf(expectedType, completion.getCause());
        }
        return assertThrows(expectedType, syncCall::run);
    }

    private static void assertSuppressedMatches(final Throwable primary, final Throwable expectedSuppressed) {
        if (expectedSuppressed == null) {
            assertEquals(0, primary.getSuppressed().length);
        } else {
            assertEquals(1, primary.getSuppressed().length);
            assertSame(expectedSuppressed, primary.getSuppressed()[0]);
        }
    }

    private static void rethrowUnchecked(final Throwable failure) {
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }
}
