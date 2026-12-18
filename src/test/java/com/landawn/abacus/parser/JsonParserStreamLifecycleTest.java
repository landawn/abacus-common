package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
@SuppressWarnings("deprecation")
class JsonParserStreamLifecycleTest extends TestBase {
    private static final Type<Map<String, Object>> MAP = Type.of("Map<String, Object>");
    private final JsonParser parser = new JsonParserImpl();

    private static final class ChunkReader extends Reader {
        private final String[] chunks;
        private int index;
        private int closes;
        private Runnable duringSecondRead;

        ChunkReader(final String... chunks) {
            this.chunks = chunks;
        }

        @Override
        public int read(final char[] buffer, final int offset, final int length) throws IOException {
            if (index == chunks.length) {
                return -1;
            }
            final String chunk = chunks[index++];
            if (chunk == null) {
                throw new IOException("read failed");
            }

            chunk.getChars(0, chunk.length(), buffer, offset);
            if (index == 2 && duringSecondRead != null) {
                duringSecondRead.run();
                // Recycling clears the array. The read is still allowed to use it until it returns.
                assertEquals(chunk, new String(buffer, offset, chunk.length()));
            }
            return chunk.length();
        }

        @Override
        public void close() {
            closes++;
        }
    }

    @Test
    void closingDropsTheSourceTokenBuffersAndPrefetchedElements() throws Exception {
        final String json = "[{key:'" + "x".repeat(80_000) + "'}]";
        for (final boolean fromReader : new boolean[] { false, true }) {
            for (int stage = 0; stage < 3; stage++) {
                final JsonDeserConfig config = JsonDeserConfig.create().setIgnoreNullOrEmpty(true);
                final Stream<Map<String, Object>> stream = fromReader ? parser.stream(new StringReader(json), true, config, MAP)
                        : parser.stream(json, config, MAP);
                final var iterator = stream.iterator();
                if (stage >= 1) {
                    assertTrue(iterator.hasNext());
                    assertTrue(iterator.hasNext());
                }
                if (stage == 2) {
                    assertEquals(80_000, ((String) iterator.next().get("key")).length());
                    assertFalse(iterator.hasNext());
                }
                stream.close();
                assertDetached(iterator, json, new IdentityHashMap<>());
                assertFalse(iterator.hasNext());
                assertThrows(NoSuchElementException.class, iterator::next);
            }
        }
    }

    // Inspect library-owned references directly, so the retention check is independent of GC timing.
    private static void assertDetached(final Object value, final Object source, final IdentityHashMap<Object, Boolean> visited) throws IllegalAccessException {
        if (value == null || visited.put(value, Boolean.TRUE) != null) {
            return;
        }
        assertNotSame(source, value);
        assertFalse(value instanceof Reader || value instanceof InputStream || value instanceof JsonReader || value instanceof char[] || value instanceof Map
                || value instanceof JsonParser, value.getClass().getName());
        if (value.getClass().getName().startsWith("com.landawn.abacus.")) {
            for (final Field field : value.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    field.setAccessible(true);
                    assertDetached(field.get(value), source, visited);
                }
            }
        }
    }

    @Test
    void retryingFailedReadsDoesNotLoseTheOpeningTokenOrSeparator() {
        for (final boolean prefetch : new boolean[] { false, true }) {
            for (final boolean own : new boolean[] { false, true }) {
                final ChunkReader source = new ChunkReader("[", null, "{key:1},", null, "{key:2}]", null);
                try (var stream = parser.stream(source, own, JsonDeserConfig.create().setIgnoreNullOrEmpty(prefetch), MAP)) {
                    final var iterator = stream.iterator();
                    assertThrows(UncheckedIOException.class, iterator::hasNext);
                    assertTrue(iterator.hasNext());
                    assertEquals(Map.of("key", 1), iterator.next());
                    assertThrows(UncheckedIOException.class, iterator::next);
                    assertEquals(Map.of("key", 2), iterator.next());
                    assertThrows(UncheckedIOException.class, iterator::hasNext);
                    assertFalse(iterator.hasNext());
                    assertFalse(iterator.hasNext());
                    assertEquals(0, source.closes);
                }
                assertEquals(own ? 1 : 0, source.closes);
            }
        }
    }

    @Test
    void stalledStreamSetupCannotSilentlyDropTheDocument() {
        for (final boolean own : new boolean[] { false, true }) {
            final ChunkReader stalled = new ChunkReader("", "", "[{key:1}]");
            assertThrows(ParsingException.class, () -> parser.stream(stalled, own, MAP).count());
            assertEquals(2, stalled.index);
            assertEquals(own ? 1 : 0, stalled.closes);

            final ChunkReader retry = new ChunkReader("", "[{key:1}]");
            assertEquals(Map.of("key", 1), parser.stream(retry, own, MAP).first().get());
            assertEquals(own ? 1 : 0, retry.closes);
        }
    }

    @Test
    void emptyAndFailingInputsHonorReaderOwnership() {
        for (final boolean own : new boolean[] { false, true }) {
            final ChunkReader blank = new ChunkReader(" ");
            final ChunkReader openingFailure = new ChunkReader((String) null);
            final ChunkReader elementFailure = new ChunkReader("[", "{key:", null);
            assertEquals(0, parser.stream(blank, own, MAP).count());
            assertThrows(UncheckedIOException.class, () -> parser.stream(openingFailure, own, MAP));
            assertThrows(UncheckedIOException.class, () -> parser.stream(elementFailure, own, MAP).toList());
            assertEquals(own ? 1 : 0, blank.closes);
            assertEquals(own ? 1 : 0, openingFailure.closes);
            assertEquals(own ? 1 : 0, elementFailure.closes);
        }
    }

    @Test
    void exhaustedBorrowedIteratorReleasesItsBuffersBeforeClose() throws Exception {
        for (final String input : new String[] { "[]", "[{key:'" + "x".repeat(80_000) + "'}]" }) {
            try (var stream = parser.stream(new StringReader(input), false, MAP)) {
                final var iterator = stream.iterator();
                assertEquals(input.length() > 2, iterator.hasNext());
                if (input.length() > 2) {
                    assertEquals(80_000, ((String) iterator.next().get("key")).length());
                }
                assertFalse(iterator.hasNext());
                assertDetached(iterator, input, new IdentityHashMap<>());
                assertFalse(iterator.hasNext());
                assertThrows(NoSuchElementException.class, iterator::next);
            }
        }
    }

    @Test
    void openingFailurePreservesTheOriginalExceptionAndClosesOnlyOwnedSources() {
        for (final boolean own : new boolean[] { false, true }) {
            final IOException byteFailure = new IOException("input close");
            final InputStream bytes = new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)) {
                @Override
                public void close() throws IOException {
                    throw byteFailure;
                }
            };
            final AssertionError readerFailure = new AssertionError("reader close");
            final Reader reader = new StringReader("{}") {
                @Override
                public void close() {
                    throw readerFailure;
                }
            };
            final Throwable first = assertThrows(UnsupportedOperationException.class, () -> parser.stream(bytes, own, MAP));
            final Throwable second = assertThrows(UnsupportedOperationException.class, () -> parser.stream(reader, own, MAP));
            assertEquals(own ? 1 : 0, first.getSuppressed().length);
            assertEquals(own ? 1 : 0, second.getSuppressed().length);
            if (own) {
                assertSame(byteFailure, first.getSuppressed()[0]);
                assertSame(readerFailure, second.getSuppressed()[0]);
            }
        }
    }

    @Test
    void byteOwnershipPreservesUtf8ReadAheadAndReentrantClose() {
        final String value = "a\u00e9\ud83d\ude03";
        for (final boolean own : new boolean[] { false, true }) {
            final AtomicReference<Stream<?>> current = new AtomicReference<>();
            final AtomicInteger closes = new AtomicInteger();
            final InputStream bytes = new ByteArrayInputStream(("[{key:'" + value + "'},{key:2}]").getBytes(StandardCharsets.UTF_8)) {
                @Override
                public int read(final byte[] target, final int offset, final int length) {
                    // Split multi-byte characters across decoder reads.
                    return super.read(target, offset, Math.min(length, 1));
                }

                @Override
                public void close() {
                    closes.incrementAndGet();
                    current.get().close();
                }
            };
            try (var stream = parser.stream(bytes, own, MAP)) {
                current.set(stream);
                assertEquals(Map.of("key", value), stream.first().get());
            }
            assertEquals(own ? 1 : 0, closes.get());
        }
    }

    @Test
    void closeUnblocksAnOwnedByteReadWithoutWaitingForTheDecoderLock() throws Exception {
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final AtomicInteger closes = new AtomicInteger();
        final InputStream bytes = new InputStream() {
            private boolean first = true;

            @Override
            public int read() throws IOException {
                if (first) {
                    first = false;
                    return '[';
                }
                reading.countDown();
                try {
                    assertTrue(resume.await(10, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
                return ']';
            }

            @Override
            public int read(final byte[] target, final int offset, final int length) throws IOException {
                if (length == 0) {
                    return 0;
                }
                target[offset] = (byte) read();
                return 1;
            }

            @Override
            public void close() {
                closes.incrementAndGet();
                resume.countDown();
            }
        };
        try (var stream = parser.stream(bytes, true, MAP)) {
            final var iterator = stream.iterator();
            final FutureTask<Boolean> read = new FutureTask<>(iterator::hasNext);
            Thread.ofPlatform().daemon().start(read);
            try {
                assertTrue(reading.await(10, TimeUnit.SECONDS));
                stream.close();
                assertEquals(1, closes.get());
            } finally {
                resume.countDown();
            }
            assertFalse(read.get(10, TimeUnit.SECONDS));
            assertDetached(iterator, bytes, new IdentityHashMap<>());
        }
        assertEquals(1, closes.get());
    }

    @Test
    void readerCanCloseItsOwnStreamInsideARead() {
        for (final boolean own : new boolean[] { false, true }) {
            final ChunkReader source = new ChunkReader("[", "{key:1}]");
            try (var stream = parser.stream(source, own, MAP)) {
                source.duringSecondRead = stream::close;
                final var iterator = stream.iterator();
                assertFalse(iterator.hasNext());
                assertThrows(NoSuchElementException.class, iterator::next);
            }
            assertEquals(own ? 1 : 0, source.closes);
        }
    }

    @Test
    void closingOnASeparatorDoesNotStartReadingAnotherElement() {
        final ChunkReader source = new ChunkReader("[{key:1}", ",", null);
        try (var stream = parser.stream(source, false, MAP)) {
            source.duringSecondRead = stream::close;
            final var iterator = stream.iterator();
            assertEquals(Map.of("key", 1), iterator.next());
            assertFalse(iterator.hasNext());
            assertEquals(2, source.index);
        }
        assertEquals(0, source.closes);
    }

    @Test
    void parserCallbackCannotRepublishAValueAfterClose() {
        final AtomicReference<Stream<?>> current = new AtomicReference<>();
        final JsonParser closingParser = new JsonParserImpl() {
            @Override
            protected Object readValue(final JsonReader reader, final boolean nullToEmpty, final Type<?> type) {
                final Object result = super.readValue(reader, nullToEmpty, type);
                current.get().close();
                return result;
            }
        };
        for (final boolean prefetch : new boolean[] { false, true }) {
            try (var stream = closingParser.stream("[{key:1}]", JsonDeserConfig.create().setIgnoreNullOrEmpty(prefetch), MAP)) {
                current.set(stream);
                final var iterator = stream.iterator();
                if (prefetch) {
                    assertFalse(iterator.hasNext());
                }
                assertThrows(NoSuchElementException.class, iterator::next);
                assertFalse(iterator.hasNext());
            }
        }
    }

    @Test
    void concurrentCloseDefersBufferRecyclingUntilAnActiveReadReturns() throws Exception {
        final ChunkReader source = new ChunkReader("[", "{key:1}]");
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        try (var stream = parser.stream(source, true, MAP)) {
            source.duringSecondRead = () -> {
                reading.countDown();
                try {
                    assertTrue(resume.await(10, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            };
            final var iterator = stream.iterator();
            final FutureTask<Boolean> read = new FutureTask<>(iterator::hasNext);
            Thread.startVirtualThread(read);
            try {
                assertTrue(reading.await(10, TimeUnit.SECONDS));
                stream.close();
                assertEquals(1, source.closes);
            } finally {
                resume.countDown();
            }
            assertFalse(read.get(10, TimeUnit.SECONDS));
            assertFalse(iterator.hasNext());
        }
        assertEquals(1, source.closes);
    }
}
