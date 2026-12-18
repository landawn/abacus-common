package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URLEncoder;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.Splitter.MapSplitter;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

/**
 * Regression tests for Wave 4B IO/text fixes (#22, #32, #51, #105, #109, #113, #114,
 * #135, #136, #191, #213, #228, #291, #302, #324, #375, #394, #395).
 */
@Tag("unit")
public class IoTextWave4BFixTest extends TestBase {

    private static final byte[] BROTLI_PAYLOAD = new byte[32_768];

    static {
        new Random(42).nextBytes(BROTLI_PAYLOAD);
    }

    private static byte[] encodeBrotliBlocks(final int blocks) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        // Uncompressed meta-blocks with a 16-bit length. First header includes the extra 0 bit for WBITS 16.
        for (int i = 0; i < blocks; i++) {
            final int header = (((BROTLI_PAYLOAD.length - 1) << 3) | (1 << 19)) << (i == 0 ? 1 : 0);
            bytes.write(header);
            bytes.write(header >>> 8);
            bytes.write(header >>> 16);
            bytes.writeBytes(BROTLI_PAYLOAD);
        }
        bytes.write(3); // Empty final meta-block.
        return bytes.toByteArray();
    }

    private static Object getField(final Object owner, final String fieldName) throws Exception {
        final Field field = owner.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(owner);
    }

    // ---------------------------------------------------------------- #22, #105, #109

    @Test
    public void testBrotliCloseAtRefillAndDrainBoundaries() throws Exception {
        final byte[] encoded = encodeBrotliBlocks(3);
        for (final int size : new int[] { 1, 7, 64 }) {
            try (BrotliInputStream in = new BrotliInputStream(new ByteArrayInputStream(encoded), size)) {
                // Cross a complete refill and leave the second buffer partially drained when possible.
                for (int i = 0; i <= size; i++) {
                    assertEquals(BROTLI_PAYLOAD[i] & 0xFF, in.read());
                }
                assertEquals(size - 1, in.available());
                in.close();
                for (int i = size + 1; i < 2 * size; i++) {
                    assertEquals(BROTLI_PAYLOAD[i] & 0xFF, in.read());
                }
                assertNull(getField(in, "buf"));
                assertThrows(IllegalStateException.class, in::read);
            }
        }
    }

    @Test
    public void testBrotliConcurrentCloseNeverThrowsNpeOrDropsBufferedProgress() throws Exception {
        final byte[] encoded = encodeBrotliBlocks(3);
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // 1. Concurrent close() racing with read(): never NPE and never leaves an empty buffer attached.
            for (int i = 0; i < 120; i++) {
                final BrotliInputStream in = new BrotliInputStream(new ByteArrayInputStream(encoded), 256);
                final CountDownLatch start = new CountDownLatch(1);
                final Future<?> closer = executor.submit(() -> {
                    try {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        in.close();
                    } catch (final Exception e) {
                        throw new RuntimeException(e);
                    }
                });

                start.countDown();
                try {
                    final int value = in.read();
                    assertTrue(value >= -1 && value <= 255);
                } catch (final IllegalStateException | IOException expected) {
                    // Acceptable outcomes on concurrent close.
                }

                closer.get(10, TimeUnit.SECONDS);

                // Drain any bytes legitimately buffered before close, then verify buf is detached.
                final byte[] drain = new byte[512];
                try {
                    in.read(drain);
                } catch (final IllegalStateException expected) {
                    // Already drained.
                }
                assertThrows(IllegalStateException.class, in::read);
                assertNull(getField(in, "buf"));
                assertNull(getField(in, "pendingIOException"));
            }

            // 2. Concurrent close() racing with read(byte[], int, int) when buffered bytes exist:
            // must never throw NPE or ISE and must always preserve the buffered bytes copied into dst.
            for (int i = 0; i < 120; i++) {
                final BrotliInputStream in = new BrotliInputStream(new ByteArrayInputStream(encoded), 256);
                assertEquals(BROTLI_PAYLOAD[0] & 0xFF, in.read()); // 255 bytes remain buffered

                final byte[] dst = new byte[BROTLI_PAYLOAD.length * 2];
                final CountDownLatch start = new CountDownLatch(1);
                final Future<?> closer = executor.submit(() -> {
                    try {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        in.close();
                    } catch (final Exception e) {
                        throw new RuntimeException(e);
                    }
                });

                start.countDown();
                final int copied = in.read(dst, 0, dst.length);
                closer.get(10, TimeUnit.SECONDS);

                assertTrue(copied >= 255, "already-buffered bytes must be preserved on concurrent close, got " + copied);
                assertArrayEquals(Arrays.copyOfRange(BROTLI_PAYLOAD, 1, 256), Arrays.copyOfRange(dst, 0, 255));
                assertThrows(IllegalStateException.class, in::read);
                assertNull(getField(in, "buf"));
                assertNull(getField(in, "pendingIOException"));
            }

            // 3. Concurrent close() racing with skip(long) (both with and without buffered bytes):
            // never throws NPE, and never loses buffered or already-skipped progress.
            for (int i = 0; i < 120; i++) {
                final boolean withBuffered = (i & 1) == 0;
                final BrotliInputStream in = new BrotliInputStream(new ByteArrayInputStream(encoded), 256);
                if (withBuffered) {
                    assertEquals(BROTLI_PAYLOAD[0] & 0xFF, in.read());
                }

                final CountDownLatch start = new CountDownLatch(1);
                final Future<?> closer = executor.submit(() -> {
                    try {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        in.close();
                    } catch (final Exception e) {
                        throw new RuntimeException(e);
                    }
                });

                start.countDown();
                if (withBuffered) {
                    final long skipped = in.skip(Long.MAX_VALUE);
                    assertTrue(skipped >= 255, "already-buffered skipped bytes must not be lost, got " + skipped);
                } else {
                    try {
                        final long skipped = in.skip(Long.MAX_VALUE);
                        assertTrue(skipped >= 0);
                    } catch (final IllegalStateException | IOException expected) {
                        // Acceptable when close happens before any bytes are skipped.
                    }
                }

                closer.get(10, TimeUnit.SECONDS);
                assertThrows(IllegalStateException.class, () -> in.skip(1));
                assertNull(getField(in, "buf"));
                assertNull(getField(in, "pendingIOException"));
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    public void testBrotliAndDecoderInputConcurrentCloseAreIdempotentSingleClose() throws Exception {
        final byte[] encoded = encodeBrotliBlocks(1);
        final int threads = 6;
        final ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            for (int iter = 0; iter < 40; iter++) {
                final AtomicInteger brotliCloses = new AtomicInteger();
                final InputStream brotliSource = new ByteArrayInputStream(encoded) {
                    @Override
                    public void close() {
                        Thread.yield();
                        brotliCloses.incrementAndGet();
                    }
                };
                final BrotliInputStream brotli = new BrotliInputStream(brotliSource);
                final CountDownLatch gate1 = new CountDownLatch(1);
                final List<Future<?>> tasks1 = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    tasks1.add(executor.submit(() -> {
                        try {
                            assertTrue(gate1.await(10, TimeUnit.SECONDS));
                            brotli.close();
                        } catch (final Exception e) {
                            throw new RuntimeException(e);
                        }
                    }));
                }
                gate1.countDown();
                for (final Future<?> f : tasks1) {
                    f.get(10, TimeUnit.SECONDS);
                }
                assertEquals(1, brotliCloses.get(), "BrotliInputStream.close() must close underlying source once");

                final AtomicInteger decoderCloses = new AtomicInteger();
                final InputStream rawSource = new ByteArrayInputStream(encoded) {
                    @Override
                    public void close() {
                        Thread.yield();
                        decoderCloses.incrementAndGet();
                    }
                };
                final DecoderInput decoderInput = new DecoderInput(rawSource);
                final CountDownLatch gate2 = new CountDownLatch(1);
                final List<Future<?>> tasks2 = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    tasks2.add(executor.submit(() -> {
                        try {
                            assertTrue(gate2.await(10, TimeUnit.SECONDS));
                            decoderInput.close();
                        } catch (final Exception e) {
                            throw new RuntimeException(e);
                        }
                    }));
                }
                gate2.countDown();
                for (final Future<?> f : tasks2) {
                    f.get(10, TimeUnit.SECONDS);
                }
                assertEquals(1, decoderCloses.get(), "DecoderInput.close() must close underlying source once");
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    public void testDecoderInputSkipBufferIsVolatileAndNeverRetainedAfterConcurrentClose() throws Exception {
        final Field skipBufferField = DecoderInput.class.getDeclaredField("skipBuffer");
        assertTrue(Modifier.isVolatile(skipBufferField.getModifiers()), "DecoderInput.skipBuffer must be volatile for Dekker recheck");
        skipBufferField.setAccessible(true);

        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            for (int i = 0; i < 150; i++) {
                final DecoderInput input = new DecoderInput(new ByteArrayInputStream(BROTLI_PAYLOAD));
                final InputStream fakeDecoder = new ByteArrayInputStream(BROTLI_PAYLOAD);
                final CountDownLatch start = new CountDownLatch(1);
                final Future<?> closer = executor.submit(() -> {
                    try {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        input.close();
                    } catch (final Exception e) {
                        throw new RuntimeException(e);
                    }
                });

                start.countDown();
                try {
                    input.discard(fakeDecoder, 2048);
                } catch (final IOException expected) {
                    // Closed during discard.
                }
                closer.get(10, TimeUnit.SECONDS);
                assertNull(skipBufferField.get(input), "skipBuffer must not remain attached after concurrent close");
                assertNull(getField(input, "source"));
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    // ---------------------------------------------------------------- #32, #213

    @Test
    public void testLz4CloseAfterFinishDoesNotDoubleCloseFailingSink() throws IOException {
        // 1. Fresh IOException on sink.close() after finish(): closed once, no suppressed duplicate, retry succeeds.
        final class FailingCloseSink extends ByteArrayOutputStream {
            int closes;
            boolean failClose = true;

            @Override
            public void close() throws IOException {
                final int call = ++closes;
                if (failClose) {
                    throw new IOException("sink close #" + call);
                }
            }
        }

        final FailingCloseSink ioSink = new FailingCloseSink();
        final LZ4BlockOutputStream out = new LZ4BlockOutputStream(ioSink, 1024);
        out.write(new byte[] { 10, 20, 30 });
        out.finish();
        assertEquals(0, ioSink.closes);

        final IOException thrown = assertThrows(IOException.class, out::close);
        assertEquals("sink close #1", thrown.getMessage());
        assertEquals(1, ioSink.closes, "sink.close() must not be invoked twice in one close() call after finish()");
        assertEquals(0, thrown.getSuppressed().length, "no duplicate close failure should be attached as suppressed");
        assertThrows(IllegalStateException.class, () -> out.write(1));
        assertThrows(IllegalStateException.class, out::finish);

        // Retry after sink recovers: closes once more, then becomes a no-op.
        ioSink.failClose = false;
        out.close();
        assertEquals(2, ioSink.closes);
        out.close();
        assertEquals(2, ioSink.closes);

        // 2. RuntimeException from sink.close() after finish(): single close, no suppressed.
        final AtomicInteger rtCloses = new AtomicInteger();
        final OutputStream rtSink = new ByteArrayOutputStream() {
            @Override
            public void close() {
                throw new IllegalStateException("rt close #" + rtCloses.incrementAndGet());
            }
        };
        final LZ4BlockOutputStream rtOut = new LZ4BlockOutputStream(rtSink, 1024);
        rtOut.write(1);
        rtOut.finish();
        final IllegalStateException rtThrown = assertThrows(IllegalStateException.class, rtOut::close);
        assertEquals("rt close #1", rtThrown.getMessage());
        assertEquals(1, rtCloses.get());
        assertEquals(0, rtThrown.getSuppressed().length);

        // 3. Error from sink.close() after finish(): single close, no suppressed.
        final AtomicInteger errCloses = new AtomicInteger();
        final OutputStream errSink = new ByteArrayOutputStream() {
            @Override
            public void close() {
                throw new AssertionError("err close #" + errCloses.incrementAndGet());
            }
        };
        final LZ4BlockOutputStream errOut = new LZ4BlockOutputStream(errSink, 1024);
        errOut.write(1);
        errOut.finish();
        final AssertionError errThrown = assertThrows(AssertionError.class, errOut::close);
        assertEquals("err close #1", errThrown.getMessage());
        assertEquals(1, errCloses.get());
        assertEquals(0, errThrown.getSuppressed().length);
    }

    // ---------------------------------------------------------------- #51, #135, #136

    @Test
    public void testSplitFinalTokenSurvivesRepeatedProbesUntilConsumedOrClosed() {
        for (final Splitter splitter : List.of(Splitter.with(','), Splitter.pattern(","))) {
            final Splitter limited = splitter.trimResults().omitEmptyStrings().limit(2);
            try (Stream<String> stream = limited.splitToStream("a, , b,c ")) {
                final var it = Stream.iteratorWithoutCloseWarning(stream);
                assertEquals("a", it.next());
                assertTrue(it.hasNext());
                assertTrue(it.hasNext());
                assertEquals("b,c", it.next());
                assertFalse(it.hasNext());
            }
            try (Stream<String> stream = limited.splitToStream("a, , b,c ")) {
                final var it = Stream.iteratorWithoutCloseWarning(stream);
                assertEquals("a", it.next());
                assertTrue(it.hasNext());
                assertEquals(1, it.count());
                assertFalse(it.hasNext());
            }
            try (Stream<String> stream = limited.splitToStream("a")) {
                final var it = Stream.iteratorWithoutCloseWarning(stream);
                assertTrue(it.hasNext());
                stream.close();
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);
            }
        }
    }

    @Test
    public void testMapSplitterEntryIteratorHasNextNeverThrowsNoSuchElementOnConcurrentClose() throws Exception {
        final String largePairs = "k=v,".repeat(2000) + "last=end";
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            for (final boolean usePattern : new boolean[] { false, true }) {
                for (int i = 0; i < 100; i++) {
                    final MapSplitter splitter = usePattern ? MapSplitter.pattern(",", "=") : MapSplitter.with(",", "=");
                    try (Stream<Map.Entry<String, String>> stream = splitter.splitToStream(largePairs)) {
                        final var it = Stream.iteratorWithoutCloseWarning(stream);
                        final CountDownLatch start = new CountDownLatch(1);
                        final Future<?> closer = executor.submit(() -> {
                            try {
                                assertTrue(start.await(10, TimeUnit.SECONDS));
                                stream.close();
                            } catch (final Exception e) {
                                throw new RuntimeException(e);
                            }
                        });

                        start.countDown();
                        while (it.hasNext()) {
                            try {
                                final Map.Entry<String, String> entry = it.next();
                                assertTrue(entry != null && entry.getKey() != null && entry.getValue() != null,
                                        "entry must never be null or torn on concurrent close");
                            } catch (final NoSuchElementException closedBetweenHasNextAndNext) {
                                // Valid if stream closed between hasNext() and next().
                                break;
                            }
                        }

                        closer.get(10, TimeUnit.SECONDS);
                        assertFalse(it.hasNext());
                        assertThrows(NoSuchElementException.class, it::next);
                    }
                }
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    public void testSplitIteratorCrossThreadCloseStopsCountAndPreventsNullNext() throws Exception {
        final String big = "a,".repeat(100_000) + "a";
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // 1. Prefetched token dropped across threads before hasNext() / count() / next().
            for (final boolean mapMode : new boolean[] { false, true }) {
                try (Stream<?> stream = mapMode ? MapSplitter.with(",", "=").splitToStream("k1=v1,k2=v2") : Splitter.with(',').splitToStream("a,b,c")) {
                    final var it = (ObjIteratorEx<?>) Stream.iteratorWithoutCloseWarning(stream);
                    assertTrue(it.hasNext()); // prefetch first element

                    final Future<?> closer = executor.submit(stream::close);
                    closer.get(10, TimeUnit.SECONDS);

                    assertFalse(it.hasNext());
                    assertEquals(0L, it.count());
                    assertThrows(NoSuchElementException.class, it::next);
                }
            }

            // 2. Concurrent close during SplitIterator.count() terminates cleanly.
            try (Stream<String> stream = Splitter.with(',').splitToStream(big)) {
                final var it = (ObjIteratorEx<String>) Stream.iteratorWithoutCloseWarning(stream);
                assertTrue(it.hasNext());
                final CountDownLatch started = new CountDownLatch(1);
                final Future<Long> counting = executor.submit(() -> {
                    started.countDown();
                    return it.count();
                });
                assertTrue(started.await(10, TimeUnit.SECONDS));
                stream.close();
                final long counted = counting.get(10, TimeUnit.SECONDS);
                assertTrue(counted >= 0 && counted <= 100_001);
                assertFalse(it.hasNext());
            }

            // 3. Tight race between SplitIterator.hasNext()/next() and close(): next() never returns null.
            for (int i = 0; i < 100; i++) {
                try (Stream<String> stream = Splitter.with(',').splitToStream("x,".repeat(1000) + "y")) {
                    final var it = Stream.iteratorWithoutCloseWarning(stream);
                    final CountDownLatch start = new CountDownLatch(1);
                    final Future<?> closer = executor.submit(() -> {
                        try {
                            assertTrue(start.await(10, TimeUnit.SECONDS));
                            stream.close();
                        } catch (final Exception e) {
                            throw new RuntimeException(e);
                        }
                    });
                    start.countDown();
                    while (it.hasNext()) {
                        try {
                            final String token = it.next();
                            assertTrue(token != null, "SplitIterator.next() must never return null");
                        } catch (final NoSuchElementException closedBetweenCalls) {
                            break;
                        }
                    }
                    closer.get(10, TimeUnit.SECONDS);
                    assertFalse(it.hasNext());
                }
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    public void testSplitIteratorFindNextDoesNotSliceAlreadyClosedSource() {
        final class CloseableSequence implements CharSequence {
            private final String text;
            private final int closeOnCharAtIndex;
            private Runnable onCloseTrigger;
            boolean closed;
            int slices;

            CloseableSequence(final String text, final int closeOnCharAtIndex) {
                this.text = text;
                this.closeOnCharAtIndex = closeOnCharAtIndex;
            }

            @Override
            public int length() {
                return text.length();
            }

            @Override
            public char charAt(final int index) {
                if (closed) {
                    throw new IllegalStateException("charAt called after close at index " + index);
                }
                final char ch = text.charAt(index);
                if (index == closeOnCharAtIndex && onCloseTrigger != null) {
                    final Runnable trigger = onCloseTrigger;
                    onCloseTrigger = null;
                    closed = true;
                    trigger.run();
                }
                return ch;
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                if (closed) {
                    throw new IllegalStateException("subSequence called after close");
                }
                slices++;
                return text.substring(start, end);
            }

            @Override
            public String toString() {
                return text;
            }
        }

        // Case 1: active.find(from) finds a delimiter and triggers close on that delimiter charAt.
        for (final Splitter splitter : List.of(Splitter.with(','), Splitter.pattern(","), Splitter.with(',').trimResults().omitEmptyStrings(),
                Splitter.with(',').stripResults().limit(2))) {
            final CloseableSequence src = new CloseableSequence("alpha,beta", 5);
            try (Stream<String> stream = splitter.splitToStream(src)) {
                final var it = Stream.iteratorWithoutCloseWarning(stream);
                src.onCloseTrigger = stream::close;
                assertFalse(it.hasNext());
                assertEquals(0, src.slices, "must not slice an already-closed source after active.find()");
                assertThrows(NoSuchElementException.class, it::next);
            }
        }

        // Case 2: active.find(from) scans to end without finding delimiter, closing on last charAt.
        for (final Splitter splitter : List.of(Splitter.with(','), Splitter.pattern(","), Splitter.with(',').trimResults())) {
            final CloseableSequence src = new CloseableSequence("nodelim", 6);
            try (Stream<String> stream = splitter.splitToStream(src)) {
                final var it = Stream.iteratorWithoutCloseWarning(stream);
                src.onCloseTrigger = stream::close;
                assertFalse(it.hasNext());
                assertEquals(0, src.slices, "must not slice remainder after active.find() closes stream");
            }
        }

        // Case 3: last && omitEmptyStrings branch where close fires on active.find() before substringFunc.isEmpty/substring.
        final CloseableSequence lastSrc = new CloseableSequence("  ,rest", 2);
        try (Stream<String> stream = Splitter.with(',').omitEmptyStrings().trimResults().limit(1).splitToStream(lastSrc)) {
            final var it = Stream.iteratorWithoutCloseWarning(stream);
            lastSrc.onCloseTrigger = stream::close;
            assertFalse(it.hasNext());
            assertEquals(0, lastSrc.slices, "must not inspect or slice last token after close");
        }
    }

    // ---------------------------------------------------------------- #113

    @Test
    public void testDoCopyFileFallsBackToJavaIoOnInvalidPathException(@TempDir final Path tempDir) throws Exception {
        final File sourceFile = tempDir.resolve("src.txt").toFile();
        Files.writeString(sourceFile.toPath(), "hello-fallback-copy", StandardCharsets.UTF_8);

        final File destBacking = tempDir.resolve("dest.txt").toFile();
        final File unmappableDest = new File(destBacking.getPath()) {
            private static final long serialVersionUID = 1L;

            @Override
            public Path toPath() {
                throw new InvalidPathException(getPath(), "unmappable (test)");
            }
        };

        final Method doCopyFile = IOUtil.class.getDeclaredMethod("doCopyFile", File.class, File.class, boolean.class);
        doCopyFile.setAccessible(true);

        // Copy succeeds via java.io fallback without throwing unchecked InvalidPathException.
        doCopyFile.invoke(null, sourceFile, unmappableDest, true);
        assertEquals("hello-fallback-copy", Files.readString(destBacking.toPath(), StandardCharsets.UTF_8));

        // Existing destination still fails with IOException and does not overwrite existing content.
        Files.writeString(destBacking.toPath(), "existing-data", StandardCharsets.UTF_8);
        final InvocationTargetException existsFailure = assertThrows(InvocationTargetException.class,
                () -> doCopyFile.invoke(null, sourceFile, unmappableDest, false));
        assertTrue(existsFailure.getCause() instanceof IOException, "expected IOException, got " + existsFailure.getCause());
        assertEquals("existing-data", Files.readString(destBacking.toPath(), StandardCharsets.UTF_8));

        // Also test openNewCopyChannel directly on an existing unmappable destination (simulating TOCTOU race).
        final Method openNewCopyChannel = IOUtil.class.getDeclaredMethod("openNewCopyChannel", File.class);
        openNewCopyChannel.setAccessible(true);
        final InvocationTargetException toctouFailure = assertThrows(InvocationTargetException.class, () -> openNewCopyChannel.invoke(null, unmappableDest));
        assertTrue(toctouFailure.getCause() instanceof IOException, "expected IOException on TOCTOU race, got " + toctouFailure.getCause());
        assertEquals("existing-data", Files.readString(destBacking.toPath(), StandardCharsets.UTF_8));
    }

    @Test
    public void testDoCopyFileHandlesWindowsAlternateDataStream(@TempDir final Path tempDir) throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name", "").toLowerCase().contains("win"));

        final File srcDir = Files.createDirectory(tempDir.resolve("src")).toFile();
        final File destDir = Files.createDirectory(tempDir.resolve("dest")).toFile();
        final File baseFile = new File(srcDir, "f.txt");
        Files.writeString(baseFile.toPath(), "base", StandardCharsets.UTF_8);

        final File adsSource = new File(srcDir, "f.txt:ads");
        try (FileOutputStream fos = new FileOutputStream(adsSource)) {
            fos.write("ads-payload".getBytes(StandardCharsets.UTF_8));
        } catch (final IOException unsupportedFilesystem) {
            Assumptions.assumeTrue(false, "Filesystem does not support NTFS alternate data streams: " + unsupportedFilesystem.getMessage());
        }

        final File destAds = new File(destDir, "f.txt:ads");
        final Method doCopyFile = IOUtil.class.getDeclaredMethod("doCopyFile", File.class, File.class, boolean.class);
        doCopyFile.setAccessible(true);

        doCopyFile.invoke(null, adsSource, destAds, false);
        assertEquals("ads-payload", IOUtil.readAllToString(destAds, StandardCharsets.UTF_8));

        final InvocationTargetException existsFailure = assertThrows(InvocationTargetException.class, () -> doCopyFile.invoke(null, adsSource, destAds, false));
        assertTrue(existsFailure.getCause() instanceof IOException, "expected IOException, got " + existsFailure.getCause());
    }

    @Test
    public void testOpenNewCopyChannelFallbackDoesNotTruncateCompetingWriterContent(@TempDir final Path tempDir) throws Exception {
        final File sourceFile = tempDir.resolve("src.txt").toFile();
        Files.writeString(sourceFile.toPath(), "source-payload", StandardCharsets.UTF_8);

        final Method doCopyFile = IOUtil.class.getDeclaredMethod("doCopyFile", File.class, File.class, boolean.class);
        doCopyFile.setAccessible(true);

        // A competing writer populates the destination with 7 bytes between createNewFile() and open.
        final File destBacking1 = tempDir.resolve("race-after-create.txt").toFile();
        final File raceAfterCreateDest = new File(destBacking1.getPath()) {
            private static final long serialVersionUID = 1L;

            @Override
            public Path toPath() {
                throw new InvalidPathException(getPath(), "unmappable (test)");
            }

            @Override
            public boolean createNewFile() throws IOException {
                final boolean created = super.createNewFile();
                if (created) {
                    Files.writeString(destBacking1.toPath(), "1234567", StandardCharsets.UTF_8);
                }
                return created;
            }
        };

        final InvocationTargetException raceEx1 = assertThrows(InvocationTargetException.class,
                () -> doCopyFile.invoke(null, sourceFile, raceAfterCreateDest, false));
        assertTrue(raceEx1.getCause() instanceof IOException, "expected IOException, got " + raceEx1.getCause());
        assertTrue(destBacking1.exists(), "competing writer's file must not be deleted");
        assertEquals("1234567", Files.readString(destBacking1.toPath(), StandardCharsets.UTF_8), "competing writer's 7-byte file must not be truncated");

        // A competing writer can reserve an empty file after the initial absence check. Its first
        // write may come much later, so the copy must honor createNewFile() returning false.
        final Path empty = tempDir.resolve("already-reserved.txt");
        final File competing = new File(empty.toString()) {
            private static final long serialVersionUID = 1L;

            @Override
            public Path toPath() {
                throw new InvalidPathException(getPath(), "unmappable (test)");
            }

            @Override
            public boolean createNewFile() throws IOException {
                Files.createFile(empty);
                return super.createNewFile();
            }
        };

        final InvocationTargetException conflict = assertThrows(InvocationTargetException.class, () -> doCopyFile.invoke(null, sourceFile, competing, false));
        assertTrue(conflict.getCause() instanceof IOException);
        assertEquals(0, Files.size(empty));
    }

    @Test
    public void testCopyDoesNotRetryFailedExclusiveCreation(@TempDir final Path tempDir) throws Exception {
        final Method openNewCopyChannel = IOUtil.class.getDeclaredMethod("openNewCopyChannel", File.class);
        openNewCopyChannel.setAccessible(true);

        // Only introduce the competing writer once createNewFile() has been reached. The earlier
        // exists() in prepareOutputPath() must see a genuinely absent destination.
        for (final String content : Arrays.asList(null, "", "1234567")) {
            final Path target = tempDir.resolve(content == null ? "absent" : "competing-" + content.length());
            final IOException failure = new IOException("exclusive creation unavailable");
            final File destination = new File(target.toString()) {
                private static final long serialVersionUID = 1L;

                @Override
                public Path toPath() {
                    throw new InvalidPathException(getPath(), "unmappable (test)");
                }

                @Override
                public boolean createNewFile() throws IOException {
                    if (content != null) {
                        Files.writeString(target, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                    }
                    throw failure;
                }
            };

            final InvocationTargetException thrown = assertThrows(InvocationTargetException.class, () -> openNewCopyChannel.invoke(null, destination));
            assertSame(failure, thrown.getCause());
            if (content == null) {
                assertFalse(Files.exists(target));
            } else {
                assertEquals(content, Files.readString(target, StandardCharsets.UTF_8));
            }
        }
    }

    // ---------------------------------------------------------------- #114

    private static Reader stalledReader() {
        return stalledReader(2);
    }

    private static Reader stalledReader(final int maxCalls) {
        return new Reader() {
            private int calls;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                assertTrue(++calls <= maxCalls, "stalled reader must not be polled repeatedly (calls=" + calls + ")");
                return 0;
            }

            @Override
            public void close() {
            }
        };
    }

    @Test
    public void testContentEqualsHandlesWrappedStalledFilterAndPushbackReaders() throws IOException {
        // PushbackReader wrapping stalled readers must neither fabricate '\0' nor loop forever.
        assertTrue(IOUtil.contentEquals(new PushbackReader(stalledReader()), new PushbackReader(stalledReader())));
        assertTrue(IOUtil.contentEquals(new PushbackReader(stalledReader()), new StringReader("")));
        assertTrue(IOUtil.contentEquals(new StringReader(""), new PushbackReader(stalledReader())));
        assertFalse(IOUtil.contentEquals(new PushbackReader(stalledReader()), new StringReader("\0")));
        assertFalse(IOUtil.contentEquals(new StringReader("\0"), new PushbackReader(stalledReader())));

        // Pushed-back characters are still compared before hitting the stalled delegate
        // (1 opportunistic fill after draining pushback + 2 EOF probes = 3 calls).
        final PushbackReader pb1 = new PushbackReader(stalledReader(3));
        pb1.unread('x');
        assertTrue(IOUtil.contentEquals(pb1, new StringReader("x")));

        final PushbackReader pb2 = new PushbackReader(stalledReader(3));
        pb2.unread('x');
        assertFalse(IOUtil.contentEquals(pb2, new StringReader("x\0")));

        // Custom FilterReader subclasses (both inheriting and overriding read() via super.read()) are also safe.
        final FilterReader plainFilter1 = new FilterReader(stalledReader()) {
        };
        final FilterReader plainFilter2 = new FilterReader(stalledReader()) {
        };
        assertTrue(IOUtil.contentEquals(plainFilter1, plainFilter2));
        assertTrue(IOUtil.contentEquals(new FilterReader(stalledReader()) {
        }, new StringReader("")));
        assertFalse(IOUtil.contentEquals(new FilterReader(stalledReader()) {
        }, new StringReader("\0")));

        final FilterReader delegatingFilter1 = new FilterReader(stalledReader()) {
            @Override
            public int read() throws IOException {
                return super.read();
            }
        };
        final FilterReader delegatingFilter2 = new FilterReader(stalledReader()) {
            @Override
            public int read() throws IOException {
                return super.read();
            }
        };
        assertTrue(IOUtil.contentEquals(delegatingFilter1, delegatingFilter2));
        assertFalse(IOUtil.contentEquals(new FilterReader(stalledReader()) {
            @Override
            public int read() throws IOException {
                return super.read();
            }
        }, new StringReader("\0")));

        // A genuine NUL returned on retry through PushbackReader still compares equal to "\0".
        final Reader transientZeroNul = new Reader() {
            private int calls;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (calls++ == 0) {
                    return 0;
                }
                if (calls == 2) {
                    cbuf[off] = '\0';
                    return 1;
                }
                return -1;
            }

            @Override
            public void close() {
            }
        };
        assertTrue(IOUtil.contentEquals(new PushbackReader(transientZeroNul), new StringReader("\0")));
    }

    // ---------------------------------------------------------------- #191, #324

    @Test
    public void testStringsPredicatesUnwrapImmutableCollectionViewsOverMultisetAndNCopies() {
        final Multiset<String> emptyMultiset = new Multiset<>();
        emptyMultiset.add("", Integer.MAX_VALUE);
        final ImmutableCollection<String> emptyMultisetView = ImmutableCollection.wrap(emptyMultiset);

        final Multiset<String> blankMultiset = new Multiset<>();
        blankMultiset.add("   ", Integer.MAX_VALUE);
        final ImmutableCollection<String> blankMultisetView = ImmutableCollection.wrap(blankMultiset);

        final Multiset<String> mixedMultiset = new Multiset<>();
        mixedMultiset.add("", Integer.MAX_VALUE);
        mixedMultiset.add("hit");
        final ImmutableCollection<String> mixedMultisetView = ImmutableCollection.wrap(mixedMultiset);

        final Multiset<String> nullThenTextMultiset = new Multiset<>();
        nullThenTextMultiset.add(null, Integer.MAX_VALUE);
        nullThenTextMultiset.add("text");
        final ImmutableCollection<String> nullThenTextView = ImmutableCollection.wrap(nullThenTextMultiset);

        final ImmutableCollection<String> emptyCopiesView = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, ""));
        final ImmutableCollection<String> blankCopiesView = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, " \t "));
        final ImmutableCollection<String> nullCopiesView = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, (String) null));
        final ImmutableCollection<String> textCopiesView = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "value"));

        assertTrue(Strings.isAllEmpty(emptyMultisetView));
        assertTrue(Strings.isAllBlank(emptyMultisetView));
        assertTrue(Strings.isAnyEmpty(emptyMultisetView));
        assertTrue(Strings.isAnyBlank(emptyMultisetView));
        assertNull(Strings.firstNonEmpty(emptyMultisetView));
        assertNull(Strings.firstNonBlank(emptyMultisetView));

        assertFalse(Strings.isAllEmpty(blankMultisetView));
        assertTrue(Strings.isAllBlank(blankMultisetView));
        assertFalse(Strings.isAnyEmpty(blankMultisetView));
        assertTrue(Strings.isAnyBlank(blankMultisetView));
        assertEquals("   ", Strings.firstNonEmpty(blankMultisetView));
        assertNull(Strings.firstNonBlank(blankMultisetView));

        assertFalse(Strings.isAllEmpty(mixedMultisetView));
        assertFalse(Strings.isAllBlank(mixedMultisetView));
        assertTrue(Strings.isAnyEmpty(mixedMultisetView));
        assertTrue(Strings.isAnyBlank(mixedMultisetView));
        assertEquals("hit", Strings.firstNonEmpty(mixedMultisetView));
        assertEquals("hit", Strings.firstNonBlank(mixedMultisetView));

        assertEquals("text", Strings.firstNonEmpty(nullThenTextView));
        assertEquals("text", Strings.firstNonBlank(nullThenTextView));
        assertTrue(Strings.isAnyEmpty(nullThenTextView));

        assertTrue(Strings.isAllEmpty(emptyCopiesView));
        assertTrue(Strings.isAllBlank(blankCopiesView));
        assertTrue(Strings.isAllEmpty(nullCopiesView));
        assertFalse(Strings.isAnyEmpty(textCopiesView));
        assertFalse(Strings.isAnyBlank(textCopiesView));
        assertEquals("value", Strings.firstNonEmpty(textCopiesView));
        assertEquals("value", Strings.firstNonBlank(textCopiesView));
        assertNull(Strings.firstNonEmpty(emptyCopiesView));
        assertNull(Strings.firstNonBlank(blankCopiesView));

        // Custom ImmutableCollection subclass must NOT be unwrapped so its overridden iterator is respected.
        final ImmutableCollection<String> customSubclass = new ImmutableCollection<>(Collections.nCopies(3, "ignored")) {
            @Override
            public ObjIterator<String> iterator() {
                return ObjIterator.of("", "custom");
            }
        };
        assertTrue(Strings.isAnyEmpty(customSubclass));
        assertEquals("custom", Strings.firstNonEmpty(customSubclass));

        // #324 contract sanity check for containsUnpairedSurrogate.
        assertFalse(Strings.containsUnpairedSurrogate(null));
        assertFalse(Strings.containsUnpairedSurrogate(""));
        assertTrue(Strings.containsUnpairedSurrogate("\uD800"));
        assertFalse(Strings.containsUnpairedSurrogate("\uD83D\uDE00"));
    }

    // ---------------------------------------------------------------- #228

    @Test
    public void testCsvRefillBufferZeroReadRetryClosingStreamStopsCleanly() {
        // 1. Closing owning stream on single-character zero-read retry after emitting a row.
        final AtomicReference<Stream<String[]>> dataStreamRef = new AtomicReference<>();
        final AtomicBoolean dataReaderClosed = new AtomicBoolean();
        final Reader dataReader = new Reader() {
            private int step;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                switch (step++) {
                    case 0 -> {
                        final String chunk = "id\n1\n";
                        chunk.getChars(0, chunk.length(), cbuf, off);
                        return chunk.length();
                    }
                    case 1 -> {
                        return 0; // initial bulk read returns 0
                    }
                    case 2 -> {
                        dataStreamRef.get().close();
                        return 0; // retry closes stream while returning 0
                    }
                    default -> {
                        fail("reader should not be read again after closing its stream");
                        return -1;
                    }
                }
            }

            @Override
            public void close() {
                dataReaderClosed.set(true);
            }
        };

        try (Stream<String[]> stream = CsvUtil.stream(dataReader, String[].class, true)) {
            dataStreamRef.set(stream);
            final List<String[]> rows = stream.toList();
            assertEquals(1, rows.size());
            assertArrayEquals(new String[] { "1" }, rows.get(0));
        }
        assertTrue(dataReaderClosed.get());

        // 2. Closing owning stream on single-character zero-read retry during header read.
        final AtomicReference<Stream<String[]>> headerStreamRef = new AtomicReference<>();
        final AtomicBoolean headerReaderClosed = new AtomicBoolean();
        final Reader headerReader = new Reader() {
            private int step;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (step++ == 0) {
                    return 0;
                }
                headerStreamRef.get().close();
                return 0;
            }

            @Override
            public void close() {
                headerReaderClosed.set(true);
            }
        };

        try (Stream<String[]> stream = CsvUtil.stream(headerReader, String[].class, true)) {
            headerStreamRef.set(stream);
            assertTrue(stream.toList().isEmpty());
        }
        assertTrue(headerReaderClosed.get());

        // 3. Stalled reader that does NOT close its stream still throws UncheckedIOException.
        final Reader stalled = new Reader() {
            private int calls;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                assertTrue(++calls <= 2);
                return 0;
            }

            @Override
            public void close() {
            }
        };
        try (Stream<String[]> stream = CsvUtil.stream(stalled, String[].class, true)) {
            final UncheckedIOException ex = assertThrows(UncheckedIOException.class, stream::toList);
            assertTrue(ex.getCause() instanceof IOException);
            assertTrue(ex.getCause().getMessage().contains("CSV reader made no progress"));
        }
    }

    // ---------------------------------------------------------------- #375

    @Test
    public void testJoinerAppendBuilderRangeTrailingOmissionAndWidePaddingFallback() {
        final String body64 = "a".repeat(64);
        final String body80 = "0123456789".repeat(8);

        // 1. Trailing-only omission (from == 0, length >= 64, 1 <= omitted <= 32).
        assertEquals("head," + body64, Joiner.with(",").append("head").trimBeforeAppend().append(new StringBuilder(body64 + " ")).toString());
        assertEquals("head," + body64, Joiner.with(",").append("head").trimBeforeAppend().append(new StringBuilder(body64 + " ".repeat(32))).toString());
        assertEquals("head," + body80, Joiner.with(",").append("head").append(new StringBuilder(body80 + "xyz123"), 0, body80.length()).toString());

        // 2. Both leading and trailing omission (from > 0, to < source.length(), length >= 64, 1 <= omitted <= 32).
        assertEquals("head," + body80, Joiner.with(",").append("head").trimBeforeAppend().append(new StringBuilder("   " + body80 + "    ")).toString());
        assertEquals("head," + body80, Joiner.with(",").append("head").append(new StringBuilder("0123" + body80 + "56789"), 4, 4 + body80.length()).toString());
        // omitted == 33 crosses the bulk-copy threshold and falls back to range append.
        assertEquals("head," + body64,
                Joiner.with(",").append("head").trimBeforeAppend().append(new StringBuilder(" ".repeat(16) + body64 + " ".repeat(17))).toString());

        // 3. Wide (> 0xff) character in omitted leading padding takes fallback cleanly.
        assertEquals("head," + body80, Joiner.with(",").append("head").stripBeforeAppend().append(new StringBuilder("\u3000" + body80)).toString());
        assertEquals("head," + body80, Joiner.with(",").append("head").append(new StringBuilder("\u4e2d" + body80), 1, 1 + body80.length()).toString());
        final Joiner widePrefixOther = Joiner.with(",", "\u4e2d", "$").append(body80);
        assertEquals("head," + body80, Joiner.with(",").append("head").merge(widePrefixOther).toString());

        // 4. Wide (> 0xff) character in omitted trailing padding (both trailing-only and leading+trailing).
        assertEquals("head," + body80, Joiner.with(",").append("head").stripBeforeAppend().append(new StringBuilder(body80 + "\u3000")).toString());
        assertEquals("head," + body80, Joiner.with(",").append("head").stripBeforeAppend().append(new StringBuilder("  " + body80 + " \u3000")).toString());
        assertEquals("head," + body80, Joiner.with(",").append("head").append(new StringBuilder(body80 + "\u4e2d"), 0, body80.length()).toString());
        assertEquals("head," + body80, Joiner.with(",").append("head").append(new StringBuilder("ab" + body80 + "c\u4e2d"), 2, 2 + body80.length()).toString());
    }

    // ---------------------------------------------------------------- #394

    @Test
    public void testUrlEncodeLargeAllSafeUtf8FastPathAndSpaceGuard() throws IOException {
        // 1. Large (>= 1024) all-safe UTF-8 form field hits verbatim shortcut on StringBuilder.
        final String allSafeForm = "abcDEF0123456789-_.*".repeat(64); // 1280 chars
        final StringBuilder formOut = new StringBuilder("p?");
        URLEncodedUtil.encode(new Object[] { "k", allSafeForm }, StandardCharsets.UTF_8, formOut);
        assertEquals("p?k=" + allSafeForm, formOut.toString());

        // 2. Large (>= 1024) all-safe UTF-8 component fields (blankAsPlus == false) hit verbatim shortcut.
        final String allSafePath = "/a/b:c@d=e+f$g,h;i-j_k.l~0123456".repeat(40); // 1280 chars
        final StringBuilder pathOut = new StringBuilder();
        URLEncodedUtil.encPath(allSafePath, StandardCharsets.UTF_8, pathOut);
        assertEquals(allSafePath, pathOut.toString());

        final String allSafeUric = "a=1&b=2[3]/4?5-6_7.8~9!*'();:@+$,0123".repeat(32);
        final StringBuilder uricOut = new StringBuilder();
        URLEncodedUtil.encUric(allSafeUric, StandardCharsets.UTF_8, uricOut);
        assertEquals(allSafeUric, uricOut.toString());

        final String allSafeUserInfo = "user-01_23.45!~*'()&:;=+$,6789ab".repeat(36);
        final StringBuilder userInfoOut = new StringBuilder();
        URLEncodedUtil.encUserInfo(allSafeUserInfo, StandardCharsets.UTF_8, userInfoOut);
        assertEquals(allSafeUserInfo, userInfoOut.toString());

        // 3. Large (>= 1024) safe ASCII + spaces form fields: utf8EncodedLength == content.length(),
        //    so only the space guard prevents verbatim copy and ensures spaces become '+'.
        for (final String spaced : List.of("a".repeat(1023) + " ", " " + "b".repeat(1023), "alpha beta gamma ".repeat(80), " ".repeat(1024))) {
            final StringBuilder out = new StringBuilder();
            URLEncodedUtil.encode(new Object[] { "k", spaced }, StandardCharsets.UTF_8, out);
            assertEquals("k=" + URLEncoder.encode(spaced, StandardCharsets.UTF_8), out.toString());
            assertEquals("k=" + spaced.replace(' ', '+'), out.toString());
            assertTrue(out.indexOf(" ") < 0, "form encoding must never leave literal spaces");
        }
    }

    // ---------------------------------------------------------------- #395

    @Test
    public void testDecodeFormFieldFallbackBufferGrowthBeyond64Bytes() {
        // 1. UTF-16BE contiguous percent-escape run > 64 bytes (200 bytes -> grows 64 -> 128 -> 200).
        final String utf16Text = "Abé日\uD83D\uDE00".repeat(20); // 120 chars = 240 UTF-16BE bytes
        final byte[] utf16Bytes = utf16Text.getBytes(StandardCharsets.UTF_16BE);
        assertTrue(utf16Bytes.length > 128);
        final StringBuilder utf16Query = new StringBuilder("q=");
        for (final byte b : utf16Bytes) {
            utf16Query.append(String.format("%%%02X", b & 0xFF));
        }
        assertEquals(utf16Text, URLEncodedUtil.decode(utf16Query.toString(), StandardCharsets.UTF_16BE).get("q"));
        assertEquals(utf16Text, URLEncodedUtil.decodeLenient(utf16Query.toString(), StandardCharsets.UTF_16BE).get("q"));

        // 2. US-ASCII exact 65-byte boundary (grows 64 -> 65 via Math.min(maxBytes, count * 2)) and strict failure past byte 64.
        final String ascii65Query = "q=" + "%41".repeat(65);
        assertEquals("A".repeat(65), URLEncodedUtil.decode(ascii65Query, StandardCharsets.US_ASCII).get("q"));
        assertEquals("A".repeat(65), URLEncodedUtil.decodeLenient(ascii65Query, StandardCharsets.US_ASCII).get("q"));

        final String invalidAsciiQuery = "q=" + "%41".repeat(70) + "%80" + "%42".repeat(5);
        final IllegalArgumentException asciiEx = assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.decode(invalidAsciiQuery, StandardCharsets.US_ASCII));
        assertTrue(asciiEx.getMessage().contains("index 0"));

        // 3. Malformed UTF-8 escape run > 64 bytes and > 128 bytes falling back from appendUtf8Run to bytes growth path.
        final String badUtf8Medium = "q=" + "%41".repeat(80) + "%FF" + "%42".repeat(20); // 101 bytes
        assertEquals("A".repeat(80) + "\uFFFD" + "B".repeat(20), URLEncodedUtil.decodeLenient(badUtf8Medium).get("q"));
        final IllegalArgumentException utf8Ex = assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode(badUtf8Medium));
        assertEquals("Invalid percent-encoded byte sequence at index 0 for charset UTF-8", utf8Ex.getMessage());
        assertTrue(utf8Ex.getCause() instanceof MalformedInputException);

        final String badUtf8Large = "q=" + "%41".repeat(140) + "%C3%28" + "%42".repeat(10); // 152 bytes (64 -> 128 -> 152)
        assertEquals("A".repeat(140) + "\uFFFD(" + "B".repeat(10), URLEncodedUtil.decodeLenient(badUtf8Large).get("q"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode(badUtf8Large));
    }

    // ---------------------------------------------------------------- #291, #302 sanity checks

    @Test
    public void testBufferedReaderAndLz4InputStreamReentrancyThrowsIllegalStateException() throws IOException {
        // #291: BufferedReader.reinit(...) and ensureOpen() reject recursive access during source callback.
        final AtomicReference<BufferedReader> brRef = new AtomicReference<>();
        final Reader reentrantReader = new Reader() {
            private boolean checked;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (!checked) {
                    checked = true;
                    final BufferedReader br = brRef.get();
                    assertThrows(IllegalStateException.class, () -> br.reinit("other"));
                    assertThrows(IllegalStateException.class, () -> br.reinit(new ByteArrayInputStream(new byte[0])));
                    assertThrows(IllegalStateException.class, () -> br.reinit(new StringReader("other")));
                    assertThrows(IllegalStateException.class, br::ensureOpen);
                }
                return -1;
            }

            @Override
            public void close() {
            }
        };
        try (BufferedReader br = new BufferedReader(reentrantReader)) {
            brRef.set(br);
            assertEquals(-1, br.read());
        }

        // #302: LZ4BlockInputStream read/skip/close reject recursive access from source callback.
        final ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (LZ4BlockOutputStream lz4Out = new LZ4BlockOutputStream(compressed, 64)) {
            lz4Out.write("lz4-reentrancy-test".getBytes(StandardCharsets.UTF_8));
        }
        final AtomicReference<LZ4BlockInputStream> lz4Ref = new AtomicReference<>();
        final AtomicBoolean checked = new AtomicBoolean();
        final InputStream reentrantSource = new ByteArrayInputStream(compressed.toByteArray()) {
            @Override
            public int read(final byte[] b, final int off, final int len) {
                if (checked.compareAndSet(false, true)) {
                    final LZ4BlockInputStream in = lz4Ref.get();
                    assertThrows(IllegalStateException.class, in::read);
                    assertThrows(IllegalStateException.class, () -> in.read(new byte[4]));
                    assertThrows(IllegalStateException.class, () -> in.read(new byte[4], 0, 4));
                    assertThrows(IllegalStateException.class, () -> in.skip(1));
                    assertThrows(IllegalStateException.class, in::close);
                }
                return super.read(b, off, len);
            }
        };
        try (LZ4BlockInputStream in = new LZ4BlockInputStream(reentrantSource)) {
            lz4Ref.set(in);
            assertEquals("lz4-reentrancy-test", new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertTrue(checked.get());
        }
    }

    // ---------------------------------------------------------------- Pass-2 S5 #10

    @Test
    public void testMapSplitterForEachPairMatchesEntryIteratorSemanticsAcrossOptions() {
        assertEquals(Map.of(), MapSplitter.with(",", "=").split(null));
        assertEquals(Map.of(), MapSplitter.with(",", "=").split(""));
        assertEquals(Map.of("", ""), MapSplitter.with(",", "=").split("="));
        assertEquals(Map.of("k", ""), MapSplitter.with(",", "=").split("k="));
        assertEquals(Map.of("", "v"), MapSplitter.with(",", "=").split("=v"));

        final MapSplitter trimmedLimited = MapSplitter.with(",", "=").trimResults().omitEmptyStrings().limit(2);
        assertEquals(Map.of("a", "1", "b", "2 , c = 3"), trimmedLimited.split(" a = 1 , , b = 2 , c = 3 "));

        final MapSplitter zeroWidthRegex = MapSplitter.pattern(";", "(?=\\d)").trimResults();
        assertEquals(Map.of("a", "12", "b", "23", "", "45"), zeroWidthRegex.split("a 12;b23;45"));

        final IllegalArgumentException emptyEntryErr = assertThrows(IllegalArgumentException.class,
                () -> MapSplitter.with(",", "=").omitEmptyStrings(false).split("a=1,,b=2"));
        assertEquals("Invalid map entry String: \"\". It does not contain the key-value delimiter", emptyEntryErr.getMessage());

        final IllegalArgumentException missingDelimErr = assertThrows(IllegalArgumentException.class,
                () -> MapSplitter.pattern(",", "=").split("a=1,malformed,b=2"));
        assertEquals("Invalid map entry String: \"malformed\". It does not contain the key-value delimiter", missingDelimErr.getMessage());
    }
}
