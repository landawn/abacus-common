package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.HttpResponseException;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;

/**
 * Regression tests for the 2026-12-06 re-check of an external review of the working copy on r177.
 */
public class Recheck20261206HttpTest extends TestBase {

    /**
     * Issue 4: byteStream() of the error body was opened outside the try that turns a read failure into an empty body,
     * so an unreadable body replaced the HttpResponseException (and its status) with its own exception.
     */
    @Test
    public void testUnreadableErrorBodyKeepsHttpResponseException() {
        final AtomicInteger sourceCalls = new AtomicInteger();
        final ResponseBody unreadable = new ResponseBody() {
            @Override
            public MediaType contentType() {
                return MediaType.get("text/plain; charset=utf-8");
            }

            @Override
            public long contentLength() {
                return 10;
            }

            @Override
            public BufferedSource source() {
                sourceCalls.incrementAndGet();
                throw new IllegalStateException("unreadable body");
            }

            @Override
            public void close() {
                // source() cannot be closed; nothing was opened.
            }
        };

        final OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> new Response.Builder().request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(503)
                .message("Service Unavailable")
                .body(unreadable)
                .build()).build();

        try {
            final HttpResponseException e = assertThrows(HttpResponseException.class,
                    () -> OkHttpRequest.create("http://localhost:9/recheck", client).get(String.class));
            assertEquals(503, e.statusCode());
            assertTrue(e.requestUrl().contains("/recheck"), e.requestUrl());
            assertTrue(sourceCalls.get() > 0, "the error body was never read");
        } finally {
            client.dispatcher().executorService().shutdown();
            client.connectionPool().evictAll();
        }
    }
}
