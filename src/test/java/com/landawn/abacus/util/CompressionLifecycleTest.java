package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("unit")
class CompressionLifecycleTest {
    private static final byte[] PAYLOAD = new byte[32_768];

    static {
        new Random(85).nextBytes(PAYLOAD);
    }

    enum Codec {
        SNAPPY, LZ4, BROTLI;

        InputStream open(final InputStream input) throws IOException {
            return switch (this) {
                case SNAPPY -> new SnappyInputStream(input);
                case LZ4 -> new LZ4BlockInputStream(input);
                case BROTLI -> new BrotliInputStream(input);
            };
        }

        byte[] encode() throws IOException {
            if (this == BROTLI) {
                return brotli(1);
            }

            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (var encoder = this == SNAPPY ? new SnappyOutputStream(bytes, 1024) : new LZ4BlockOutputStream(bytes, 1024)) {
                encoder.write(PAYLOAD);
            }

            return bytes.toByteArray();
        }

        static byte[] brotli(final int blocks) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            // Uncompressed meta-blocks with a 16-bit length. The first header starts with
            // an extra zero bit for WBITS 16. Each block's payload begins on a byte boundary.
            for (int i = 0; i < blocks; i++) {
                final int header = (((PAYLOAD.length - 1) << 3) | (1 << 19)) << (i == 0 ? 1 : 0);
                bytes.write(header);
                bytes.write(header >>> 8);
                bytes.write(header >>> 16);
                bytes.writeBytes(PAYLOAD);
            }
            bytes.write(3); // Empty final block.
            return bytes.toByteArray();
        }
    }

    @ParameterizedTest
    @EnumSource(Codec.class)
    void sourceCallbackCannotAdvanceOrCloseItsDecoder(final Codec codec) throws IOException {
        final class Source extends ByteArrayInputStream {
            InputStream owner;
            boolean checked;

            Source(final byte[] encoded) {
                super(encoded);
            }

            @Override
            public int read(final byte[] b, final int off, final int len) {
                if (owner != null && !checked) {
                    checked = true;
                    assertThrows(IllegalStateException.class, owner::read);
                    assertThrows(IllegalStateException.class, () -> owner.read(new byte[4]));
                    assertThrows(IllegalStateException.class, () -> owner.skip(1));
                    assertThrows(IllegalStateException.class, owner::close);
                    if (codec == Codec.BROTLI) {
                        assertEquals(0, assertDoesNotThrow(() -> owner.read(new byte[0])));
                        assertEquals(0L, assertDoesNotThrow(() -> owner.skip(0)));
                    } else if (codec == Codec.SNAPPY) {
                        assertThrows(IllegalStateException.class, owner::available);
                    }
                }

                return super.read(b, off, len);
            }
        }

        final Source source = new Source(codec.encode());
        try (InputStream in = codec.open(source)) {
            source.owner = in;
            assertArrayEquals(PAYLOAD, in.readAllBytes());
            assertTrue(source.checked);
        }
    }

    @ParameterizedTest
    @EnumSource(Codec.class)
    void closeWhileReadingDoesNotFeedBytesToAClosedDecoder(final Codec codec) throws IOException {
        for (int operation = 0; operation < 3; operation++) {
            final ClosingSource source = new ClosingSource(codec.encode());
            try (InputStream in = codec.open(source)) {
                source.owner = in;
                switch (operation) {
                    case 0 -> assertThrows(IOException.class, in::read);
                    case 1 -> assertThrows(IOException.class, () -> in.read(new byte[64]));
                    case 2 -> assertThrows(IOException.class, () -> in.skip(3000));
                }
                assertTrue(source.closed);
            }
        }
    }

    @Test
    void closedBrotliReportsBufferedProgressWithoutRetainingADeferredFailure() throws Exception {
        // Fill more than one 64 KiB decoder window. After the first read, the next request
        // must drain the local buffer and then go back to the compressed source.
        final byte[] encoded = Codec.brotli(3);
        final int size = 3 * PAYLOAD.length;
        try (var stream = new BrotliInputStream(new ByteArrayInputStream(encoded))) {
            assertEquals(size, stream.skip(Long.MAX_VALUE));
        }

        for (final boolean skip : new boolean[] { false, true }) {
            final ClosingSource source = new ClosingSource(encoded);
            try (var in = new BrotliInputStream(source, 256)) {
                assertEquals(PAYLOAD[0] & 0xff, in.read());
                source.owner = in;
                final long done = skip ? in.skip(size) : in.read(new byte[size]);
                assertTrue(source.closed);
                assertTrue(done >= 255 && done < size);
                assertThrows(IllegalStateException.class, in::read);
                assertDetached(in, "pendingIOException");
                assertDetached(in, "buf");
            }
        }
    }

    private static final class ClosingSource extends ByteArrayInputStream {
        InputStream owner;
        boolean closed;

        ClosingSource(final byte[] encoded) {
            super(encoded);
        }

        @Override
        public int read(final byte[] b, final int off, final int len) {
            if (owner != null && !closed && len > 0) {
                // Simulate a blocked source that returns data when another thread closes it.
                // Complete the close before returning those bytes to make the ordering deterministic.
                final FutureTask<Void> close = new FutureTask<>(() -> {
                    owner.close();
                    return null;
                });
                Thread.startVirtualThread(close);
                try {
                    close.get(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                } catch (final ExecutionException | TimeoutException e) {
                    throw new AssertionError(e);
                }
                assertTrue(closed);
            }

            return super.read(b, off, len);
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    @Test
    void decoderResetsItsReadGuardAndReleasesBoundedSkipStorage() throws Exception {
        final class SingleSource extends InputStream {
            DecoderInput decoder;

            @Override
            public int read() {
                assertThrows(IllegalStateException.class, decoder::checkNotReading);
                return 0;
            }
        }
        final SingleSource source = new SingleSource();
        final DecoderInput input = new DecoderInput(source);
        source.decoder = input;
        try (input) {
            assertEquals(0, input.read());
            input.checkNotReading();
            final InputStream decoded = new ByteArrayInputStream(PAYLOAD);
            assertEquals(1300, input.discard(decoded, 1300));
            assertEquals(1500, input.discard(decoded, 1500));
            assertEquals(2048, input.discard(decoded, Long.MAX_VALUE));
            assertEquals(PAYLOAD[4848] & 0xff, decoded.read());
        }
        assertThrows(IOException.class, input::read);
        assertThrows(IOException.class, () -> input.discard(InputStream.nullInputStream(), 1));
        assertDetached(input, "source");
        assertDetached(input, "skipBuffer");
    }

    @ParameterizedTest
    @EnumSource(Codec.class)
    void zeroReadIsRetriedOnceAndCannotSpin(final Codec codec) throws IOException {
        final class StallingSource extends ByteArrayInputStream {
            int reads;
            boolean stalled;

            StallingSource(final byte[] encoded) {
                super(encoded);
            }

            @Override
            public int read(final byte[] b, final int off, final int len) {
                if (len > 0 && (++reads == 1 || stalled)) {
                    assertTrue(reads <= 2, "decoder kept retrying a source that made no progress");
                    return 0;
                }

                return super.read(b, off, len);
            }
        }

        final StallingSource transientZero = new StallingSource(codec.encode());
        try (InputStream in = codec.open(transientZero)) {
            assertArrayEquals(PAYLOAD, in.readAllBytes());
        }

        final StallingSource stalled = new StallingSource(codec.encode());
        stalled.stalled = true;
        assertThrows(IOException.class, () -> {
            try (InputStream in = codec.open(stalled)) {
                in.readAllBytes();
            }
        });
        assertEquals(2, stalled.reads);
    }

    @ParameterizedTest
    @EnumSource(Codec.class)
    void skipDrainsOnlyTheRequestedBytesAcrossBlocks(final Codec codec) throws IOException {
        try (InputStream in = codec.open(new ByteArrayInputStream(codec.encode()))) {
            int position = 0;
            for (final int step : new int[] { 0, 1, 2, 17, 2000, 2048, 8888, 21, 33, 0 }) {
                in.skipNBytes(step);
                position += step;
                assertEquals(PAYLOAD[position++] & 0xff, in.read());
            }

            // LZ4 may stop at a block boundary. The other codecs keep skipping until EOF.
            if (codec == Codec.LZ4) {
                in.skipNBytes(PAYLOAD.length - position);
            } else {
                assertEquals(PAYLOAD.length - position, in.skip(Long.MAX_VALUE));
            }
            assertEquals(0, in.skip(1));
            assertEquals(-1, in.read());
        }
    }

    @Test
    void brotliReportsAllCompletedSkipsBeforeADeferredFailure() throws IOException {
        // Replace the empty final meta-block with an invalid one. The valid data
        // spans several discard-buffer reads in addition to any buffered bytes.
        final byte[] valid = Codec.BROTLI.encode();
        final byte[] corrupt = Arrays.copyOf(valid, valid.length + 3);
        Arrays.fill(corrupt, valid.length - 1, corrupt.length, (byte) 0xff);

        for (final boolean buffered : new boolean[] { true, false }) {
            try (var in = new BrotliInputStream(new ByteArrayInputStream(corrupt), 4096)) {
                if (buffered) {
                    assertEquals(PAYLOAD[0] & 0xff, in.read());
                }
                assertEquals(buffered ? PAYLOAD.length - 1 : PAYLOAD.length, in.skip(Long.MAX_VALUE));
                assertEquals(0, in.skip(0));
                assertEquals(0, in.read(new byte[0]));
                assertThrows(IOException.class, in::read);
            }
        }
    }

    @Test
    void snappySinkCannotModifyPendingBlock() throws IOException {
        final class Sink extends ByteArrayOutputStream {
            SnappyOutputStream owner;
            int callbacks;

            @Override
            public void write(final byte[] b, final int off, final int len) {
                if (callbacks++ == 0) {
                    assertThrows(IllegalStateException.class, () -> owner.write(9));
                    assertThrows(IllegalStateException.class, () -> owner.write(new byte[] { 7, 8 }));
                    assertThrows(IllegalStateException.class, () -> owner.write(b, off, 1));
                    assertThrows(IllegalStateException.class, owner::flush);
                    assertThrows(IllegalStateException.class, owner::close);
                }
                super.write(b, off, len);
            }
        }

        final Sink sink = new Sink();
        try (SnappyOutputStream out = new SnappyOutputStream(sink, 1024)) {
            sink.owner = out;
            out.write(PAYLOAD);
            assertTrue(sink.callbacks > 0);
            out.flush();
        }
        try (SnappyInputStream in = new SnappyInputStream(new ByteArrayInputStream(sink.toByteArray()))) {
            assertArrayEquals(PAYLOAD, in.readAllBytes());
        }
    }

    @Test
    void snappySinkFlushCannotWriteOrCloseTheEncoder() throws IOException {
        final class Sink extends ByteArrayOutputStream {
            SnappyOutputStream owner;
            int flushes;

            @Override
            public void flush() {
                if (flushes++ == 0) {
                    assertThrows(IllegalStateException.class, () -> owner.write(9));
                    assertThrows(IllegalStateException.class, owner::flush);
                    assertThrows(IllegalStateException.class, owner::close);
                }
            }
        }

        final Sink sink = new Sink();
        try (SnappyOutputStream out = new SnappyOutputStream(sink)) {
            sink.owner = out;
            out.write(1);
            out.flush();
            assertEquals(1, sink.flushes);
            out.write(2);
        }
        try (SnappyInputStream in = new SnappyInputStream(new ByteArrayInputStream(sink.toByteArray()))) {
            assertArrayEquals(new byte[] { 1, 2 }, in.readAllBytes());
        }
    }

    @Test
    void snappyReleasesItsDecoderAndEncoderEvenOnFailedClose() throws Exception {
        final SnappyInputStream input = new SnappyInputStream(new ByteArrayInputStream(Codec.SNAPPY.encode()) {
            @Override
            public void close() throws IOException {
                throw new IOException("read side");
            }
        });
        assertEquals(35, input.skip(35));
        assertThrows(IOException.class, input::close);
        input.close();
        assertDetached(input, "in");

        final SnappyOutputStream output = new SnappyOutputStream(new ByteArrayOutputStream() {
            @Override
            public void close() throws IOException {
                throw new IOException("write side");
            }
        });
        output.write(1);
        assertThrows(IOException.class, output::close);
        output.close();
        assertDetached(output, "out");
        assertDetached(output, "underlying");
    }

    private static void assertDetached(final Object owner, final String fieldName) throws Exception {
        // A closed Xerial stream still points at the original source or target.
        final var field = owner.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        assertNull(field.get(owner));
    }
}
