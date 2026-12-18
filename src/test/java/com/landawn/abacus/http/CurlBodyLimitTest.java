package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.Buffer;
import okio.BufferedSink;

@Tag("unit")
class CurlBodyLimitTest {
    private static class Upload extends RequestBody {
        private final long reportedLength;
        private final int bytes;
        private int writes;

        Upload(final long reportedLength, final int bytes) {
            this.reportedLength = reportedLength;
            this.bytes = bytes;
        }

        @Override
        public MediaType contentType() {
            return MediaType.get("text/plain");
        }

        @Override
        public long contentLength() throws IOException {
            if (reportedLength == -2) {
                throw new IOException("Size unavailable");
            }
            return reportedLength;
        }

        @Override
        public void writeTo(final BufferedSink sink) throws IOException {
            writes++;
            final String block = "x".repeat(8192);
            for (int remaining = bytes; remaining > 0; remaining -= block.length()) {
                sink.writeUtf8(block, 0, Math.min(block.length(), remaining));
            }
        }
    }

    private static String intercept(final Upload upload) throws IOException {
        final Request request = new Request.Builder().url("https://example.com/upload").post(upload).build();
        final Interceptor.Chain chain = mock(Interceptor.Chain.class);
        final Response response = mock(Response.class);
        when(chain.request()).thenReturn(request);
        when(chain.proceed(request)).thenAnswer(call -> {
            try (Buffer transmitted = new Buffer()) {
                request.body().writeTo(transmitted);
                assertEquals(upload.bytes, transmitted.size());
            }
            return response;
        });

        final AtomicReference<String> log = new AtomicReference<>();
        assertSame(response, new CurlInterceptor(log::set).intercept(chain));
        return log.get();
    }

    @Test
    void unknownAndOversizedBodiesAreWrittenOnlyForTransmission() throws IOException {
        for (final long length : new long[] { -1, -2, CurlInterceptor.MAX_LOGGED_BODY_BYTES + 1L }) {
            final Upload upload = new Upload(length, length > 0 ? (int) length : 512);
            final String log = intercept(upload);
            assertEquals(1, upload.writes);
            assertTrue(log.contains("# Request body omitted"));
            assertTrue(log.contains("curl -X POST"));
            assertFalse(log.contains("--data-raw"));
        }
    }

    @Test
    void underestimatedLengthDoesNotLogPartialBody() throws IOException {
        final Upload upload = new Upload(1, CurlInterceptor.MAX_LOGGED_BODY_BYTES + 1);
        final String log = intercept(upload);
        assertEquals(2, upload.writes);
        assertTrue(log.contains("# Request body omitted"));
        assertFalse(log.contains("--data-raw"));
        assertFalse(log.contains("xxxx"));
    }

    @Test
    void wrappedCaptureLimitExceptionDoesNotPreventTransmission() throws IOException {
        final Upload upload = new Upload(1, CurlInterceptor.MAX_LOGGED_BODY_BYTES + 8192) {
            @Override
            public void writeTo(final BufferedSink sink) throws IOException {
                try {
                    super.writeTo(sink);
                } catch (final IOException failure) {
                    throw new IOException("Upload failed", failure);
                }
            }
        };

        final String log = intercept(upload);
        assertEquals(2, upload.writes);
        assertTrue(log.contains("# Request body omitted"));
        assertFalse(log.contains("--data-raw"));
    }

    @Test
    void uncheckedCaptureLimitExceptionDoesNotPreventTransmission() throws IOException {
        final Upload upload = new Upload(1, CurlInterceptor.MAX_LOGGED_BODY_BYTES + 8192) {
            @Override
            public void writeTo(final BufferedSink sink) {
                try {
                    super.writeTo(sink);
                } catch (final IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
        };

        final String log = intercept(upload);
        assertEquals(2, upload.writes);
        assertTrue(log.contains("# Request body omitted"));
        assertFalse(log.contains("--data-raw"));
        assertFalse(log.contains("xxxx"));
    }

    @Test
    void unrelatedFailureAfterOverflowIsPropagated() {
        final IllegalStateException error = new IllegalStateException("Upload failed");
        final Upload upload = new Upload(1, CurlInterceptor.MAX_LOGGED_BODY_BYTES + 8192) {
            @Override
            public void writeTo(final BufferedSink sink) {
                try {
                    super.writeTo(sink);
                } catch (final IOException failure) {
                    throw error;
                }
            }
        };

        assertSame(error, assertThrows(IllegalStateException.class, () -> intercept(upload)));
        assertEquals(1, upload.writes);
    }

    @Test
    void exactLimitIsStillLogged() throws IOException {
        final int size = CurlInterceptor.MAX_LOGGED_BODY_BYTES;
        final String log = intercept(new Upload(size, size));
        assertTrue(log.contains("--data-raw '" + "x".repeat(size) + "'"));
    }
}
