package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.type.Type;

public class IOUtilReadTest extends IOUtilTestSupport {

    @Test
    public void propertiesReadOnlyOneDocumentEvenWhenTheLastLineIsUnterminated() {
        for (final String first : List.of("a=1", "a=1\n", "a=1\r\n")) {
            final String[] chunks = { first, null, "b=2" };
            final InputStream stream = resumableBytes(chunks);
            final Reader reader = resumableReaderG043(chunks);
            assertEquals(java.util.Map.of("a", "1"), PropertiesUtil.load(stream));
            assertEquals(java.util.Map.of("a", "1"), PropertiesUtil.load(reader));
            assertEquals(java.util.Map.of("b", "2"), PropertiesUtil.load(stream));
            assertEquals(java.util.Map.of("b", "2"), PropertiesUtil.load(reader));
        }
    }

    @Test
    public void parserAdaptersRememberEofAcrossReadMethodsUntilReset() throws IOException {
        final InputStream bytes = InternalUtil.checkedInput(new ByteArrayInputStream(new byte[] { 'x' }), false);
        final Reader chars = InternalUtil.checkedInput(new StringReader("x"), false);
        assertSame(bytes, InternalUtil.checkedInput(bytes, false));
        assertSame(chars, InternalUtil.checkedInput(chars, false));
        bytes.mark(2);
        chars.mark(2);
        final byte[] data = new byte[2];
        final char[] text = new char[2];
        assertEquals(1, bytes.read(data));
        assertEquals(1, chars.read(text));
        assertEquals(-1, bytes.read());
        assertEquals(-1, chars.read());
        assertEquals(0, bytes.read(data, 1, 0));
        assertEquals(0, chars.read(text, 1, 0));
        assertEquals(-1, bytes.read(data, 1, 1));
        assertEquals(-1, chars.read(text, 1, 1));
        assertEquals(0, bytes.available());
        assertFalse(chars.ready());
        bytes.reset();
        chars.reset();
        assertEquals('x', bytes.read());
        assertEquals('x', chars.read());
        assertEquals(-1, bytes.read(data));
        assertEquals(-1, chars.read(text));
        assertEquals(0, bytes.skip(1));
        assertEquals(0, chars.skip(1));
    }

    @Test
    public void parserSkipCannotResumeTheNextDocumentOrRetryASecondStall() throws IOException {
        for (final String[] chunks : new String[][] { { "a", null, "b" }, { "", "a", null, "b" } }) {
            final InputStream source = resumableBytes(chunks);
            final Reader reader = resumableReaderG043(chunks);
            final InputStream bytes = InternalUtil.checkedInput(source, false);
            final Reader chars = InternalUtil.checkedInput(reader, false);
            assertEquals(1, bytes.skip(2));
            assertEquals(1, chars.skip(2));
            assertEquals(-1, bytes.read(new byte[1]));
            assertEquals(-1, chars.read(new char[1]));
            assertEquals("b", IOUtil.readAllToString(source));
            assertEquals("b", IOUtil.readAllToString(reader));
        }

        final InputStream bytes = InternalUtil.checkedInput(resumableBytes(false, "a", "", "", "b"), false);
        final Reader chars = InternalUtil.checkedInput(resumableReaderG043("a", "", "", "b"), false);
        assertThrows(IOException.class, () -> bytes.skip(2));
        assertThrows(IOException.class, () -> chars.skip(2));
    }

    @Test
    public void parserSkipPreservesMarksAndBackwardSeeks() throws IOException {
        final InputStream bytes = InternalUtil.checkedInput(new ByteArrayInputStream(new byte[] { 'a', 'b' }), false);
        final Reader chars = InternalUtil.checkedInput(new StringReader("ab"), false);
        assertEquals(1, chars.skip(1));
        assertEquals(-1, chars.skip(-1));
        bytes.mark(3);
        chars.mark(3);
        assertEquals(2, bytes.skip(Long.MAX_VALUE));
        assertEquals(2, chars.skip(Long.MAX_VALUE));
        assertEquals(-1, bytes.read());
        assertEquals(-1, chars.read());
        bytes.reset();
        chars.reset();
        assertEquals('a', bytes.read());
        assertEquals('a', chars.read());
    }

    @Test
    public void nestedParserAdaptersCannotTakeOwnershipOfABorrowedSource() throws IOException {
        assertThrows(NullPointerException.class, () -> InternalUtil.checkedInput((InputStream) null, false));
        assertThrows(NullPointerException.class, () -> InternalUtil.checkedInput((Reader) null, false));

        final int[] closes = { 0, 0 };
        final InputStream bytes = InternalUtil.checkedInput(new ByteArrayInputStream(new byte[0]) {
            @Override
            public void close() {
                closes[0]++;
            }
        }, true);
        final Reader chars = InternalUtil.checkedInput(new StringReader("") {
            @Override
            public void close() {
                closes[1]++;
            }
        }, true);

        InternalUtil.checkedInput(InternalUtil.checkedInput(bytes, false), true).close();
        InternalUtil.checkedInput(InternalUtil.checkedInput(chars, false), true).close();
        assertArrayEquals(new int[] { 0, 0 }, closes);
        bytes.close();
        chars.close();
        assertArrayEquals(new int[] { 1, 1 }, closes);
    }

    @Test
    public void aStalledSingleCharacterReadCannotFabricateANul() throws IOException {
        final Reader chars = InternalUtil.checkedInput(resumableReaderG043("", "a", "\0", "", null, "tail"), false);
        assertEquals('a', chars.read());
        assertEquals(0, chars.read());
        assertEquals(-1, chars.read());
        assertEquals(-1, chars.read());
        final Reader stalled = InternalUtil.checkedInput(resumableReaderG043("", "", "b"), false);
        assertThrows(IOException.class, () -> stalled.read());
    }

    @Test
    public void parserReaderReusesItsSingleCharacterBufferAcrossRetriesAndReads() throws IOException {
        final Reader source = new Reader() {
            private final Reader input = resumableReaderG043("", "a", "b", null);
            private char[] firstBuffer;

            @Override
            public int read(final char[] buffer, final int offset, final int length) throws IOException {
                if (firstBuffer == null) {
                    firstBuffer = buffer;
                }
                assertSame(firstBuffer, buffer);
                return input.read(buffer, offset, length);
            }

            @Override
            public void close() throws IOException {
                input.close();
            }
        };
        try (Reader reader = InternalUtil.checkedInput(source, true)) {
            assertEquals('a', reader.read());
            assertEquals('b', reader.read());
            assertEquals(-1, reader.read());
        }
    }

    @Test
    public void parserAdaptersRejectAnOverreportedReadEvenOnARetry() {
        for (final boolean stall : new boolean[] { false, true }) {
            for (final boolean ranged : new boolean[] { false, true }) {
                final InputStream bytes = InternalUtil.checkedInput(new ByteArrayInputStream(new byte[0]) {
                    boolean first = stall;

                    @Override
                    public int read(final byte[] target, final int offset, final int length) {
                        if (first) {
                            first = false;
                            return 0;
                        }

                        return length + 1;
                    }
                }, false);
                final Reader chars = InternalUtil.checkedInput(new StringReader("") {
                    boolean first = stall;

                    @Override
                    public int read(final char[] target, final int offset, final int length) {
                        if (first) {
                            first = false;
                            return 0;
                        }

                        return length + 1;
                    }
                }, false);

                if (ranged) {
                    assertThrows(IOException.class, () -> bytes.read(new byte[5], 1, 2));
                    assertThrows(IOException.class, () -> chars.read(new char[5], 1, 2));
                } else {
                    assertThrows(IOException.class, () -> bytes.read(new byte[5]));
                    assertThrows(IOException.class, () -> chars.read(new char[5]));
                }
            }
        }
    }

    @Test
    public void aBulkReadCannotClaimElementsOutsideTheRequestedRange() {
        for (final boolean afterProgress : new boolean[] { false, true }) {
            final class BadInput extends ByteArrayInputStream {
                boolean first = afterProgress;

                BadInput() {
                    super(new byte[0]);
                }

                @Override
                public int read(final byte[] target, final int off, final int len) {
                    if (first) {
                        first = false;
                        target[off] = 1;
                        return 1;
                    }

                    return len + 1;
                }
            }

            final class BadReader extends StringReader {
                boolean first = afterProgress;
                boolean reported;

                BadReader() {
                    super("");
                }

                @Override
                public int read(final char[] target, final int off, final int len) {
                    if (first) {
                        first = false;
                        target[off] = 'a';
                        return 1;
                    }

                    if (reported) {
                        return -1;
                    }
                    reported = true;
                    return len + 1;
                }
            }

            assertThrows(IOException.class, () -> IOUtil.read(new BadInput(), new byte[8], 1, 3));
            assertThrows(IOException.class, () -> IOUtil.read(new BadReader(), new char[8], 1, 3));
            assertThrows(UncheckedIOException.class, () -> IOUtil.readBytes(new BadInput(), 0, 3));
            assertThrows(UncheckedIOException.class, () -> IOUtil.readAllChars(new BadInput()));
            assertThrows(UncheckedIOException.class, () -> IOUtil.readChars(new BadReader(), 0, 3));
            assertThrows(UncheckedIOException.class, () -> IOUtil.readToString(new BadReader(), 0, 3));
            assertThrows(UncheckedIOException.class, () -> IOUtil.readFirstLine(new BadReader()));
            assertThrows(UncheckedIOException.class, () -> IOUtil.readLastLine(new BadReader()));
            assertThrows(UncheckedIOException.class, () -> IOUtil.readAllLines(new BadReader()));
            assertThrows(IOException.class, () -> IOUtil.write(new BadInput(), 0, 3, java.io.OutputStream.nullOutputStream()));
            assertThrows(IOException.class, () -> IOUtil.write(new BadReader(), 0, 3, java.io.Writer.nullWriter()));
            assertThrows(IOException.class, () -> IOUtil.write(new BadInput(), 0, 3, tempFile));
            assertThrows(IOException.class, () -> IOUtil.write(new BadReader(), 0, 3, tempFile));
        }
    }

    @Test
    public void aPartialReadStopsAtTheFirstEndOfInputOrSecondConsecutiveStall() throws IOException {
        for (final boolean stalled : new boolean[] { false, true }) {
            for (final int size : new int[] { 1, Objectory.BUFFER_SIZE + 7 }) {
                final String prefix = "a".repeat(size);
                final byte[] expected = prefix.getBytes(UTF_8);
                final String[] chunks = stalled ? new String[] { prefix, "", "", "tail" } : new String[] { prefix, null, "tail" };

                final Reader chars = resumableReaderG043(chunks);
                assertArrayEquals(prefix.toCharArray(), IOUtil.readAllChars(chars));
                assertEquals("tail", IOUtil.readAllToString(chars));
                assertEquals(prefix, IOUtil.readAllToString(resumableReaderG043(chunks)));
                assertEquals(prefix, IOUtil.readToString(resumableReaderG043(chunks), 0, size + 1));
                assertEquals(size, IOUtil.skip(resumableReaderG043(chunks), size + 1L));

                final InputStream bytes = resumableBytes(chunks);
                assertArrayEquals(expected, IOUtil.readAllBytes(bytes));
                assertEquals("tail", IOUtil.readAllToString(bytes));
                assertEquals(prefix, IOUtil.readAllToString(resumableBytes(chunks)));
                assertArrayEquals(expected, IOUtil.readBytes(resumableBytes(chunks), 0, size + 1));
                assertEquals(size, IOUtil.skip(resumableBytes(chunks), size + 1L));
            }
        }
    }

    @Test
    public void decodedReadsStopAtTheFirstByteBoundary() {
        for (final boolean ready : new boolean[] { false, true }) {
            // The JDK decoder can encounter EOF while still returning a full character or
            // the replacement character for an incomplete final UTF-8 sequence.
            final String[] chunks = { ready ? "A" : "\u00c2", null, "tail" };
            final String expected = ready ? "A" : "\ufffd";
            final InputStream input = resumableBytes(ready, chunks);
            assertArrayEquals(expected.toCharArray(), IOUtil.readAllChars(input));
            assertEquals("tail", IOUtil.readAllToString(input));

            assertEquals(expected, IOUtil.readToString(resumableBytes(ready, chunks), 0, 5));
            assertArrayEquals(new char[0], IOUtil.readChars(resumableBytes(ready, chunks), 1, 5));
            assertEquals(List.of(expected), IOUtil.readAllLines(resumableBytes(ready, chunks)));
            assertEquals(List.of(expected), IOUtil.readLines(resumableBytes(ready, chunks), 0, 2));
            final List<String> lines = new java.util.ArrayList<>();
            IOUtil.forEachLine(resumableBytes(ready, chunks), lines::add);
            assertEquals(List.of(expected), lines);

            try (LineIterator iterator = LineIterator.of(resumableBytes(ready, chunks))) {
                assertEquals(expected, iterator.next());
                assertFalse(iterator.hasNext());
            }
        }
    }

    @Test
    public void streamTypeWritesExactlyTheBytesBeforeEndOfInput() throws IOException {
        final Type<InputStream> type = Type.of(InputStream.class);
        for (final boolean ready : new boolean[] { false, true }) {
            final String[] chunks = { ready ? "A" : "\u00c2", null, "tail" };
            final String expected = type.stringOf(resumableBytes(ready, chunks));
            final StringBuilder output = new StringBuilder();
            type.appendTo(output, resumableBytes(ready, chunks));
            assertEquals(expected, output.toString());

            final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
            try {
                type.serializeTo(writer, resumableBytes(ready, chunks), null);
                assertEquals(expected, writer.toString());
            } finally {
                Objectory.recycle(writer);
            }
        }
    }

    @Test
    public void jsonReaderDoesNotJoinSeparateInputs() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final InputStream first = resumableBytes(true, "1", null, "2");
        assertEquals(Integer.valueOf(1), parser.deserialize(first, Integer.class));
        assertEquals("2", IOUtil.readAllToString(first));

        final InputStream array = resumableBytes(true, "\u00ef", "\u00bb", "\u00bf", "[[]]", null, "next");
        assertEquals(List.of(List.of()), parser.stream(array, false, Type.of(List.class)).toList());
        assertEquals("next", IOUtil.readAllToString(array));
    }

    @Test
    public void decoderPreservesZeroReadErrorsAndStreamOwnership() {
        assertThrows(UncheckedIOException.class, () -> IOUtil.readAllChars(resumableBytes(true, "", "data")));
        final InputStream utf16 = resumableBytes(true, "\u00ff", "\u00fe", "x", "\0", null, "tail");
        assertEquals("x", IOUtil.readToString(utf16, java.nio.charset.StandardCharsets.UTF_16, 0, 10));
        assertEquals("tail", IOUtil.readAllToString(utf16));

        final int[] closes = { 0 };
        final InputStream stream = new java.io.FilterInputStream(resumableBytes(true, "A", null, "B")) {
            @Override
            public void close() {
                closes[0]++;
            }
        };

        assertEquals(List.of("A"), IOUtil.readAllLines(stream));
        assertEquals(0, closes[0]);
        try (LineIterator lines = LineIterator.of(stream)) {
            assertEquals("B", lines.next());
        }
        assertEquals(1, closes[0]);
    }

    @Test
    public void internalReadHelpersRejectMissingSourcesEvenWithEmptyBuffers() {
        assertThrows(NullPointerException.class, () -> InternalUtil.decodingReader(null, UTF_8));
        assertThrows(NullPointerException.class, () -> InternalUtil.fillChars(null, new char[0], 0));
        assertThrows(NullPointerException.class, () -> InternalUtil.fillBytes(null, new byte[0]));
        assertThrows(NullPointerException.class, () -> InternalUtil.readWithProgress(null, new byte[0], 0, 0));
    }

    private static InputStream resumableBytes(final String[] chunks) {
        return resumableBytes(false, chunks);
    }

    private static InputStream resumableBytes(final boolean ready, final String... chunks) {
        return new InputStream() {
            final Reader reader = resumableReaderG043(chunks);

            @Override
            public int available() {
                return ready ? 1 : 0;
            }

            @Override
            public int read() {
                throw new AssertionError("Expected a bulk read");
            }

            @Override
            public int read(final byte[] target, final int off, final int len) throws IOException {
                final char[] chars = new char[len];
                final int n = reader.read(chars, 0, len);

                for (int i = 0; i < n; i++) {
                    target[off + i] = (byte) chars[i];
                }

                return n;
            }
        };
    }

    @Test
    public void anUnterminatedFinalLineDoesNotReadBeyondTheEndOfInput() throws IOException {
        for (final String[] chunks : new String[][] { { "x\ny", null, "tail" }, { "x\ny", "", "", "tail" } }) {
            final Reader last = resumableReaderG043(chunks);
            assertEquals("y", IOUtil.readLastLine(last));
            assertEquals("tail", IOUtil.readLastLine(last));

            final Reader all = resumableReaderG043(chunks);
            assertEquals(java.util.List.of("x", "y"), IOUtil.readAllLines(all));
            assertEquals("tail", IOUtil.readFirstLine(all));

            try (BufferedReader buffered = new BufferedReader(resumableReaderG043(chunks))) {
                assertEquals(null, IOUtil.readLine(buffered, 2));
                assertEquals("tail", buffered.readLine());
            }

            try (BufferedReader buffered = new BufferedReader(resumableReaderG043(chunks))) {
                assertEquals(java.util.List.of("y"), IOUtil.readLines(buffered, 1, 3));
                assertEquals("tail", buffered.readLine());
            }
        }
    }

    @Test
    public void aBufferedReadAheadReportsEndOfInputOnceAcrossReadMethods() throws IOException {
        final char[] buf = new char[Objectory.BUFFER_SIZE + 1];

        for (final boolean stalled : new boolean[] { false, true }) {
            try (BufferedReader buffered = readyReader("x", stalled)) {
                assertEquals("x", IOUtil.readAllToString(buffered));
                assertEquals("tail", IOUtil.readAllToString(buffered));
            }

            try (BufferedReader buffered = readyReader("x", stalled)) {
                assertEquals(1, buffered.read(buf, 0, 4));
                assertEquals('x', buf[0]);
                assertEquals(0, buffered.read(buf, 0, 0));
                assertEquals(0, buffered.skip(0));
                assertTrue(buffered.ready());
                assertEquals(null, buffered.readLine());
                assertEquals("tail", buffered.readLine());
            }

            try (BufferedReader buffered = readyReader("x", stalled)) {
                assertEquals("x", buffered.readLine());
                assertEquals(-1, buffered.read(buf));
                assertEquals('t', buffered.read());
            }

            try (BufferedReader buffered = readyReader("x", stalled)) {
                assertEquals(1, buffered.read(buf));
                assertEquals(0, buffered.skip(1));
                assertEquals("tail", buffered.readLine());
            }

            try (BufferedReader buffered = readyReader("x\r", stalled)) {
                assertEquals("x", buffered.readLine());
                assertTrue(buffered.ready());
                assertTrue(buffered.ready());
                assertEquals(-1, buffered.read());
                assertEquals("tail", buffered.readLine());
            }

            try (BufferedReader buffered = readyReader("x", stalled)) {
                assertEquals(1, buffered.read(buf));
                buffered.reinit(new StringReader("new"));
                assertEquals("new", buffered.readLine());
            }
        }
    }

    private static BufferedReader readyReader(final String first, final boolean stalled) {
        final Reader source = stalled ? resumableReaderG043(first, "", "", "tail") : resumableReaderG043(first, null, "tail");

        return new BufferedReader(new java.io.FilterReader(source) {
            private int checks;

            @Override
            public boolean ready() {
                // Once the first lookahead sees EOF, the next source read could block.
                return ++checks == 1;
            }
        });
    }

    @Test
    public void lastLineHandlesSplitTerminatorsAndPartialLines() {
        final String segment = "a".repeat(Objectory.BUFFER_SIZE + 5);
        assertEquals(segment, IOUtil.readLastLine(resumableReaderG043("discard\r", "\n", segment, "\r", "\n")));
        assertEquals("end", IOUtil.readLastLine(resumableReaderG043(segment, "\r\nend")));
        assertEquals("", IOUtil.readLastLine(resumableReaderG043(segment, "\r", "\n\n")));
        assertEquals("", IOUtil.readLastLine(resumableReaderG043("x\r", "\r\n")));
        assertEquals("y", IOUtil.readLastLine(resumableReaderG043("x\r", "\n", "", "y", "\r")));
    }

    @Test
    public void discardedLinesDoNotAllocateOneStringPerLine() throws IOException {
        final int count = 120_000;
        final String lines = "discard\r\n".repeat(count) + "last";
        final Reader source = new StringReader(lines);
        IOUtil.readLastLine(new StringReader("discard\nlast"));
        final com.sun.management.ThreadMXBean allocations = allocationCounter();

        try (BufferedReader buffered = new BufferedReader(new StringReader(lines))) {
            final long before = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes();
            final String last = IOUtil.readLastLine(source);
            final String indexed = IOUtil.readLine(buffered, count);
            final long used = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes() - before;

            assertEquals("last", last);
            assertEquals("last", indexed);
            assertTrue(used < 2_000_000L, () -> "Allocated " + used + " bytes for two short lines");
        }
    }

    @Test
    public void aLargeStaleFileLengthCannotForceAnUnrelatedAllocation() throws IOException {
        final byte[] expected = Files.readAllBytes(tempFile.toPath());
        final File reported = new File(tempFile.getPath()) {
            private static final long serialVersionUID = 1L;

            @Override
            public long length() {
                return 16 * IOUtil.ONE_MB;
            }
        };

        IOUtil.readAllBytes(tempFile);
        final com.sun.management.ThreadMXBean allocations = allocationCounter();
        final long before = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes();
        final byte[] result = IOUtil.readAllBytes(reported);
        final long used = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes() - before;

        assertArrayEquals(expected, result);
        assertTrue(used < 4 * IOUtil.ONE_MB, () -> "Allocated " + used + " bytes to read a " + result.length + "-byte file");
    }

    private static com.sun.management.ThreadMXBean allocationCounter() {
        return java.lang.management.ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled() ? bean : null;
    }

    @Test
    public void largeUnknownLengthReadsAssembleTheResultOnce() throws IOException {
        final String text = "ab\u20ac\ud83d\ude00".repeat(210_000) + "tail";
        final byte[] input = text.getBytes(UTF_8);
        // Exclude the exact-length optimization for the JDK ByteArrayInputStream class.
        final InputStream bytes = new ByteArrayInputStream(input) {
        };
        final StringReader chars = new StringReader(text);
        IOUtil.readAllBytes(new ByteArrayInputStream(new byte[1]) {
        });
        IOUtil.readAllChars(new StringReader("x"));

        final com.sun.management.ThreadMXBean allocations = allocationCounter();
        final long before = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes();
        final byte[] byteResult = IOUtil.readAllBytes(bytes);
        final char[] charResult = IOUtil.readAllChars(chars);
        final long used = allocations == null ? 0 : allocations.getCurrentThreadAllocatedBytes() - before;

        assertArrayEquals(input, byteResult);
        assertArrayEquals(text.toCharArray(), charResult);
        assertEquals(-1, bytes.read());
        assertEquals(-1, chars.read());

        // The blocks and the exact result coexist briefly. Allow extra space for
        // partially filled blocks, class loading and the block index on this VM.
        final long resultBytes = input.length + 2L * text.length();
        assertTrue(used < 2 * resultBytes + 2_000_000L, () -> "Allocated " + used + " bytes for " + resultBytes + " bytes of results");
    }

    @Test
    public void invalidBufferSizeCannotTruncateAnExistingFile() throws IOException {
        final byte[] before = Files.readAllBytes(tempFile.toPath());
        assertThrows(IllegalArgumentException.class, () -> IOUtil.newBufferedOutputStream(tempFile, Integer.MAX_VALUE));
        assertArrayEquals(before, Files.readAllBytes(tempFile.toPath()));
        assertThrows(IllegalArgumentException.class, () -> IOUtil.newBufferedInputStream(tempFile, Integer.MAX_VALUE));
    }

    @Test
    public void growingBuffersRespectExactLimitsAndLeaveTheNextElementUnread() throws IOException {
        final String text = "abc\u20ac".repeat(20000);
        final String content = text + "!";
        final byte[] encoded = text.getBytes(UTF_8);
        final ByteArrayInputStream bytes = new ByteArrayInputStream(content.getBytes(UTF_8));
        assertArrayEquals(encoded, IOUtil.readBytes(bytes, 0, encoded.length));
        assertEquals('!', bytes.read());

        final StringReader chars = new StringReader(content);
        assertArrayEquals(text.toCharArray(), IOUtil.readChars(chars, 0, text.length()));
        assertEquals('!', chars.read());
        assertEquals(content, IOUtil.readAllToString(new StringReader(content)));
        final StringReader bounded = new StringReader(content);
        assertEquals(text, IOUtil.readToString(bounded, 0, text.length()));
        assertEquals('!', bounded.read());
    }

    @Test
    public void byteArraySlicesKeepTheirBoundsAndMarksAndYieldIndependentCopies() throws IOException {
        final int size = Objectory.BUFFER_SIZE * 3 + 7;
        final byte[] data = new byte[size + 10];
        new java.util.Random(4987).nextBytes(data);
        final ByteArrayInputStream bytes = new ByteArrayInputStream(data, 4, size);
        bytes.mark(size);

        assertArrayEquals(java.util.Arrays.copyOfRange(data, 7, size + 1), IOUtil.readBytes(bytes, 3, size - 6));
        assertEquals(data[size + 1] & 0xff, bytes.read());
        assertEquals(2, IOUtil.skip(bytes, Long.MAX_VALUE));
        assertEquals(-1, bytes.read());

        bytes.reset();
        final byte[] copy = IOUtil.readAllBytes(bytes);
        assertArrayEquals(java.util.Arrays.copyOfRange(data, 4, size + 4), copy);
        data[4]++;
        assertNotEquals(data[4], copy[0]);
        bytes.reset();
        assertEquals(new String(data, 4, size, UTF_8), IOUtil.readAllToString(bytes, UTF_8));
        assertEquals(0, bytes.available());
    }

    @Test
    public void byteArraySubclassesStillUseTheirBulkReadImplementation() {
        final ByteArrayInputStream input = new ByteArrayInputStream("abcdef".getBytes(UTF_8)) {
            @Override
            public int available() {
                throw new AssertionError("Remaining length is unknown");
            }

            @Override
            public long skip(final long n) {
                throw new AssertionError("Cannot seek");
            }

            @Override
            public int read(final byte[] b, final int offset, final int length) {
                return super.read(b, offset, Math.min(1, length));
            }
        };

        assertArrayEquals("cd".getBytes(UTF_8), IOUtil.readBytes(input, 2, 2));
        assertEquals("ef", IOUtil.readAllToString(input));
    }

    // read

    @Test
    public void testRead_ByteArrayEmptyFile() throws IOException {
        byte[] buf = new byte[100];
        int bytesRead = IOUtil.read(emptyFile, buf);
        assertEquals(-1, bytesRead);
    }

    @Test
    public void testRead_ByteArrayFromFile() throws IOException {
        byte[] buf = new byte[100];
        int bytesRead = IOUtil.read(tempFile, buf);
        assertEquals(TEST_CONTENT.length(), bytesRead);
        assertEquals(TEST_CONTENT, new String(buf, 0, bytesRead, UTF_8));
    }

    @Test
    public void testRead_ByteArrayFromFileWithOffsetAndLength() throws IOException {
        byte[] buf = new byte[100];
        int bytesRead = IOUtil.read(tempFile, buf, 10, 50);
        assertEquals(TEST_CONTENT.length(), bytesRead);
        assertEquals(TEST_CONTENT, new String(buf, 10, bytesRead, UTF_8));
    }

    @Test
    public void testRead_ByteArrayFromInputStream() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            byte[] buf = new byte[100];
            int bytesRead = IOUtil.read(is, buf);
            assertEquals(TEST_CONTENT.length(), bytesRead);
            assertEquals(TEST_CONTENT, new String(buf, 0, bytesRead, UTF_8));
        }
    }

    @Test
    public void testRead_ByteArrayFromInputStreamWithOffsetAndLength() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            byte[] buf = new byte[100];
            int bytesRead = IOUtil.read(is, buf, 10, 50);
            assertEquals(TEST_CONTENT.length(), bytesRead);
            assertEquals(TEST_CONTENT, new String(buf, 10, bytesRead, UTF_8));
        }
    }

    @Test
    public void testRead_ByteArraySmallBuffer() throws IOException {
        byte[] buf = new byte[5];
        int bytesRead = IOUtil.read(tempFile, buf);
        assertEquals(5, bytesRead);
        assertEquals("Hello", new String(buf, 0, bytesRead, UTF_8));
    }

    @Test
    public void testRead_ByteArrayZeroLength() throws IOException {
        byte[] buf = new byte[100];
        int bytesRead = IOUtil.read(tempFile, buf, 0, 0);
        assertEquals(0, bytesRead);
    }

    @Test
    public void testRead_CharArrayEmptyFile() throws IOException {
        char[] buf = new char[100];
        int charsRead = IOUtil.read(emptyFile, buf);
        assertEquals(-1, charsRead);
    }

    @Test
    public void testRead_CharArrayFromFile() throws IOException {
        char[] buf = new char[100];
        int charsRead = IOUtil.read(tempFile, buf);
        assertEquals(TEST_CONTENT.length(), charsRead);
        assertEquals(TEST_CONTENT, new String(buf, 0, charsRead));
    }

    @Test
    public void testRead_CharArrayFromFileWithCharset() throws IOException {
        char[] buf = new char[100];
        int charsRead = IOUtil.read(tempFile, UTF_8, buf);
        assertEquals(TEST_CONTENT.length(), charsRead);
        assertEquals(TEST_CONTENT, new String(buf, 0, charsRead));
    }

    @Test
    public void testRead_CharArrayFromFileWithCharsetOffsetAndLength() throws IOException {
        char[] buf = new char[100];
        int charsRead = IOUtil.read(tempFile, UTF_8, buf, 10, 50);
        assertEquals(TEST_CONTENT.length(), charsRead);
        assertEquals(TEST_CONTENT, new String(buf, 10, charsRead));
    }

    @Test
    public void testRead_CharArrayFromFileWithOffsetAndLength() throws IOException {
        char[] buf = new char[100];
        int charsRead = IOUtil.read(tempFile, buf, 10, 50);
        assertEquals(TEST_CONTENT.length(), charsRead);
        assertEquals(TEST_CONTENT, new String(buf, 10, charsRead));
    }

    @Test
    public void testRead_CharArrayFromReader() throws IOException {
        try (Reader reader = new StringReader(TEST_CONTENT)) {
            char[] buf = new char[100];
            int charsRead = IOUtil.read(reader, buf);
            assertEquals(TEST_CONTENT.length(), charsRead);
            assertEquals(TEST_CONTENT, new String(buf, 0, charsRead));
        }
    }

    @Test
    public void testRead_CharArrayFromReaderWithOffsetAndLength() throws IOException {
        try (Reader reader = new StringReader(TEST_CONTENT)) {
            char[] buf = new char[100];
            int charsRead = IOUtil.read(reader, buf, 10, 50);
            assertEquals(TEST_CONTENT.length(), charsRead);
            assertEquals(TEST_CONTENT, new String(buf, 10, charsRead));
        }
    }

    @Test
    public void testRead_CharArraySmallBuffer() throws IOException {
        char[] buf = new char[5];
        int charsRead = IOUtil.read(tempFile, buf);
        assertEquals(5, charsRead);
        assertEquals("Hello", new String(buf, 0, charsRead));
    }

    @Test
    public void testRead_CharArrayUnicodeContent() throws IOException {
        File unicodeFile = Files.createTempFile(tempFolder, "unicode", ".txt").toFile();
        Files.write(unicodeFile.toPath(), UNICODE_CONTENT.getBytes(UTF_8));

        char[] buf = new char[200];
        int charsRead = IOUtil.read(unicodeFile, UTF_8, buf);
        assertEquals(UNICODE_CONTENT.length(), charsRead);
        assertEquals(UNICODE_CONTENT, new String(buf, 0, charsRead));
    }

    @Test
    public void testRead_CharArrayZeroLength() throws IOException {
        char[] buf = new char[100];
        int charsRead = IOUtil.read(tempFile, buf, 0, 0);
        assertEquals(0, charsRead);
    }

    @Test
    public void testRead_NullBuffer() {
        assertThrows(Exception.class, () -> {
            IOUtil.read(tempFile, (byte[]) null);
        });
    }

    @Test
    public void testRead_NullCharBuffer() {
        assertThrows(Exception.class, () -> {
            IOUtil.read(tempFile, (char[]) null);
        });
    }

    @Test
    public void testReadFamilyReportsMissingFilesUnchecked() {
        final File missing = new File(tempFolder.toFile(), "no-such-checked-read.bin");

        // Every content-returning read wraps the failure, whole-file and sliced alike.
        assertThrows(UncheckedIOException.class, () -> IOUtil.readAllBytes(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readBytes(missing, 0, 10));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readAllChars(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readChars(missing, 0, 10));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readAllToString(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readToString(missing, 0, 10));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readAllLines(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readLines(missing, 0, 10));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readFirstLine(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readLastLine(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.readLine(missing, 0));

        // ...as do the other question-answering methods.
        assertThrows(UncheckedIOException.class, () -> IOUtil.sizeOf(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.sizeOfDirectory(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.sizeOfAsBigInteger(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.sizeOfDirectoryAsBigInteger(missing));
        // map(..) follows the same rule as the rest of the family now: a missing file is a FileNotFoundException
        // wrapped in UncheckedIOException, not a bad argument. All three overloads agree.
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(missing));
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(missing, java.nio.channels.FileChannel.MapMode.READ_ONLY));
        assertThrows(UncheckedIOException.class, () -> IOUtil.map(missing, java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, 4));

        // The low-level buffer fill stays checked: it mirrors InputStream.read and returns a count.
        assertThrows(IOException.class, () -> IOUtil.read(missing, new byte[8]));
    }

    @Test
    public void testReadFileIntoByteBuffer_decompressesGzLikeSiblings() throws Exception {
        // regression: read(File, byte[], off, len) bypassed openFile(), returning raw gzip container
        // bytes while the char[] sibling and readBytes(File, ...) returned decompressed content
        final java.io.File gz = tempFolder.resolve("regression_data.gz").toFile();
        try (java.util.zip.GZIPOutputStream out = IOUtil.newGZIPOutputStream(IOUtil.newFileOutputStream(gz))) {
            out.write("hello world".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        final byte[] buf = new byte[11];
        final int n = IOUtil.read(gz, buf, 0, buf.length);

        assertEquals(11, n);
        assertEquals("hello world", new String(buf, java.nio.charset.StandardCharsets.UTF_8));
    }

    // readAllBytes

    @Test
    public void testReadAllBytes_EmptyFile() {
        byte[] bytes = IOUtil.readAllBytes(emptyFile);
        assertNotNull(bytes);
        assertEquals(0, bytes.length);
    }

    @Test
    public void testReadAllBytes_EmptyInputStream() throws IOException {
        try (InputStream is = new ByteArrayInputStream(new byte[0])) {
            byte[] bytes = IOUtil.readAllBytes(is);
            assertNotNull(bytes);
            assertEquals(0, bytes.length);
        }
    }

    @Test
    public void testReadAllBytes_FromFile() {
        byte[] bytes = IOUtil.readAllBytes(tempFile);
        assertNotNull(bytes);
        assertEquals(TEST_CONTENT, new String(bytes, UTF_8));
    }

    @Test
    public void testReadAllBytes_FromInputStream() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            byte[] bytes = IOUtil.readAllBytes(is);
            assertNotNull(bytes);
            assertEquals(TEST_CONTENT, new String(bytes, UTF_8));
        }
    }

    @Test
    public void testReadAllBytes_LargeData() {
        byte[] bytes = IOUtil.readAllBytes(largeFile);
        assertNotNull(bytes);
        assertTrue(bytes.length > 10000);
    }

    @Test
    public void testReadAllBytes_ZipSkipsLeadingDirectoryEntries() throws Exception {
        final File zipFile = Files.createTempFile(tempFolder, "io-util-directory-first", ".zip").toFile();

        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zipFile.toPath()))) {
            out.putNextEntry(new java.util.zip.ZipEntry("directory/"));
            out.closeEntry();
            out.putNextEntry(new java.util.zip.ZipEntry("directory/entry.txt"));
            out.write("zip-content".getBytes(UTF_8));
            out.closeEntry();
        }

        assertEquals("zip-content", new String(IOUtil.readAllBytes(zipFile), UTF_8));
    }

    @Test
    public void testReadAllBytes_ZipWithOnlyDirectoriesFailsAndClosesArchive() throws Exception {
        final File zipFile = Files.createTempFile(tempFolder, "io-util-directory-only", ".zip").toFile();

        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zipFile.toPath()))) {
            out.putNextEntry(new java.util.zip.ZipEntry("directory/"));
            out.closeEntry();
        }

        final UncheckedIOException error = assertThrows(UncheckedIOException.class, () -> IOUtil.readAllBytes(zipFile));
        assertTrue(error.getCause().getMessage().contains("contains no file entries"));
        assertTrue(zipFile.delete(), "the ZipFile must be closed when opening fails");
    }

    // readAllChars

    @Test
    public void testReadAllChars_EmptyFile() {
        char[] chars = IOUtil.readAllChars(emptyFile);
        assertNotNull(chars);
        assertEquals(0, chars.length);
    }

    @Test
    public void testReadAllChars_EmptyReader() throws IOException {
        try (Reader reader = new StringReader("")) {
            char[] chars = IOUtil.readAllChars(reader);
            assertNotNull(chars);
            assertEquals(0, chars.length);
        }
    }

    @Test
    public void testReadAllChars_FromFile() {
        char[] chars = IOUtil.readAllChars(tempFile);
        assertNotNull(chars);
        assertEquals(TEST_CONTENT, new String(chars));
    }

    @Test
    public void testReadAllChars_FromFileWithEncoding() {
        char[] chars = IOUtil.readAllChars(tempFile, UTF_8);
        assertNotNull(chars);
        assertEquals(TEST_CONTENT, new String(chars));
    }

    @Test
    public void testReadAllChars_FromInputStream() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            char[] chars = IOUtil.readAllChars(is);
            assertNotNull(chars);
            assertEquals(TEST_CONTENT, new String(chars));
        }
    }

    @Test
    public void testReadAllChars_FromInputStreamWithEncoding() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            char[] chars = IOUtil.readAllChars(is, UTF_8);
            assertNotNull(chars);
            assertEquals(TEST_CONTENT, new String(chars));
        }
    }

    @Test
    public void testReadAllChars_FromReader() throws IOException {
        try (Reader reader = new StringReader(TEST_CONTENT)) {
            char[] chars = IOUtil.readAllChars(reader);
            assertNotNull(chars);
            assertEquals(TEST_CONTENT, new String(chars));
        }
    }

    @Test
    public void testReadAllChars_LargeData() {
        char[] chars = IOUtil.readAllChars(largeFile);
        assertNotNull(chars);
        assertTrue(chars.length > 10000);
    }

    @Test
    public void testReadAllChars_MultilineContent() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        char[] chars = IOUtil.readAllChars(multilineFile);
        assertNotNull(chars);
        assertEquals(MULTILINE_CONTENT, new String(chars));
    }

    // readAllLines

    @Test
    public void testReadAllLines_EmptyFile() throws IOException {
        java.util.List<String> lines = IOUtil.readAllLines(emptyFile);
        assertNotNull(lines);
        assertEquals(0, lines.size());
    }

    @Test
    public void testReadAllLines_FromFile() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readAllLines(multilineFile);
        assertNotNull(lines);
        assertEquals(5, lines.size());
        assertEquals("Line 1", lines.get(0));
        assertEquals("Line 2", lines.get(1));
        assertEquals("Line 3", lines.get(2));
        assertEquals("Line 4", lines.get(3));
        assertEquals("Line 5", lines.get(4));
    }

    @Test
    public void testReadAllLines_FromFileWithCharsetEncoding() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readAllLines(multilineFile, UTF_8);
        assertNotNull(lines);
        assertEquals(5, lines.size());
        assertEquals("Line 1", lines.get(0));
    }

    @Test
    public void testReadAllLines_FromFileWithStringEncoding() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readAllLines(multilineFile, "UTF-8");
        assertNotNull(lines);
        assertEquals(5, lines.size());
        assertEquals("Line 1", lines.get(0));
    }

    @Test
    public void testReadAllLines_FromInputStream() throws IOException {
        try (InputStream is = new ByteArrayInputStream(MULTILINE_CONTENT.getBytes(UTF_8))) {
            java.util.List<String> lines = IOUtil.readAllLines(is);
            assertNotNull(lines);
            assertEquals(5, lines.size());
            assertEquals("Line 1", lines.get(0));
            assertEquals("Line 5", lines.get(4));
        }
    }

    @Test
    public void testReadAllLines_FromInputStreamWithEncoding() throws IOException {
        try (InputStream is = new ByteArrayInputStream(MULTILINE_CONTENT.getBytes(UTF_8))) {
            java.util.List<String> lines = IOUtil.readAllLines(is, UTF_8);
            assertNotNull(lines);
            assertEquals(5, lines.size());
            assertEquals("Line 1", lines.get(0));
        }
    }

    @Test
    public void testReadAllLines_FromReader() throws IOException {
        try (Reader reader = new StringReader(MULTILINE_CONTENT)) {
            java.util.List<String> lines = IOUtil.readAllLines(reader);
            assertNotNull(lines);
            assertEquals(5, lines.size());
            assertEquals("Line 1", lines.get(0));
            assertEquals("Line 5", lines.get(4));
        }
    }

    @Test
    public void testReadAllLines_SingleLine() throws IOException {
        File singleLineFile = Files.createTempFile(tempFolder, "single", ".txt").toFile();
        Files.write(singleLineFile.toPath(), "Single Line".getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readAllLines(singleLineFile);
        assertNotNull(lines);
        assertEquals(1, lines.size());
        assertEquals("Single Line", lines.get(0));
    }

    // readAllToString

    @Test
    public void testReadAllToString_EmptyFile() {
        String content = IOUtil.readAllToString(emptyFile);
        assertNotNull(content);
        assertEquals("", content);
    }

    @Test
    public void testReadAllToString_EmptyReader() throws IOException {
        try (Reader reader = new StringReader("")) {
            String content = IOUtil.readAllToString(reader);
            assertNotNull(content);
            assertEquals("", content);
        }
    }

    @Test
    public void testReadAllToString_FromFile() {
        String content = IOUtil.readAllToString(tempFile);
        assertNotNull(content);
        assertEquals(TEST_CONTENT, content);
    }

    @Test
    public void testReadAllToString_FromFileWithCharsetEncoding() {
        String content = IOUtil.readAllToString(tempFile, UTF_8);
        assertNotNull(content);
        assertEquals(TEST_CONTENT, content);
    }

    @Test
    public void testReadAllToString_FromFileWithStringEncoding() {
        String content = IOUtil.readAllToString(tempFile, "UTF-8");
        assertNotNull(content);
        assertEquals(TEST_CONTENT, content);
    }

    @Test
    public void testReadAllToString_FromInputStream() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            String content = IOUtil.readAllToString(is);
            assertNotNull(content);
            assertEquals(TEST_CONTENT, content);
        }
    }

    @Test
    public void testReadAllToString_FromInputStreamWithEncoding() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            String content = IOUtil.readAllToString(is, UTF_8);
            assertNotNull(content);
            assertEquals(TEST_CONTENT, content);
        }
    }

    @Test
    public void testReadAllToString_FromReader() throws IOException {
        try (Reader reader = new StringReader(TEST_CONTENT)) {
            String content = IOUtil.readAllToString(reader);
            assertNotNull(content);
            assertEquals(TEST_CONTENT, content);
        }
    }

    @Test
    public void testReadAllToString_LargeData() {
        String content = IOUtil.readAllToString(largeFile);
        assertNotNull(content);
        assertTrue(content.length() > 10000);
    }

    @Test
    public void testReadAllToString_MultilineContent() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String content = IOUtil.readAllToString(multilineFile);
        assertNotNull(content);
        assertEquals(MULTILINE_CONTENT, content);
    }

    @Test
    public void testReadAllToString_UnicodeContent() throws IOException {
        File unicodeFile = Files.createTempFile(tempFolder, "unicode", ".txt").toFile();
        Files.write(unicodeFile.toPath(), UNICODE_CONTENT.getBytes(UTF_8));

        String content = IOUtil.readAllToString(unicodeFile, UTF_8);
        assertNotNull(content);
        assertEquals(UNICODE_CONTENT, content);
    }

    // readBytes

    @Test
    public void testReadBytes_BreaksOnZeroProgressInputStream() throws IOException {
        final byte[] bytes = IOUtil.readBytes(new ZeroThenEofInputStream(), 0, 10);

        assertNotNull(bytes);
        assertEquals(0, bytes.length);
    }

    @Test
    public void testReadBytes_FromFileOffsetBeyondEnd() throws IOException {
        byte[] bytes = IOUtil.readBytes(tempFile, 1000, 10);
        assertNotNull(bytes);
        assertEquals(0, bytes.length);
    }

    @Test
    public void testReadBytes_FromFileWithOffset() throws IOException {
        byte[] bytes = IOUtil.readBytes(tempFile, 6, 5);
        assertNotNull(bytes);
        assertEquals("World", new String(bytes, UTF_8));
    }

    @Test
    public void testReadBytes_FromFileWithZeroLength() throws IOException {
        byte[] bytes = IOUtil.readBytes(tempFile, 0, 0);
        assertNotNull(bytes);
        assertEquals(0, bytes.length);
    }

    @Test
    public void testReadBytes_FromInputStream_ZeroMaxLen() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            assertEquals(0, IOUtil.readBytes(is, 0L, 0).length);
        }
    }

    @Test
    public void testReadBytes_FromInputStreamWithMaxLen() throws IOException {
        byte[] data = new byte[10000];
        try (InputStream is = new ByteArrayInputStream(data)) {
            byte[] bytes = IOUtil.readBytes(is, 0, 100);
            assertNotNull(bytes);
            assertEquals(100, bytes.length);
        }
    }

    @Test
    public void testReadBytes_FromInputStreamWithOffset() throws IOException {
        byte[] data = "0123456789ABCDEF".getBytes(UTF_8);
        try (InputStream is = new ByteArrayInputStream(data)) {
            byte[] bytes = IOUtil.readBytes(is, 5, 5);
            assertNotNull(bytes);
            assertEquals("56789", new String(bytes, UTF_8));
        }

        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            assertEquals("World", new String(IOUtil.readBytes(is, 6L, 5), UTF_8));
        }
    }

    @Test
    public void testReadBytes_FromInputStreamWithZeroOffset() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            byte[] bytes = IOUtil.readBytes(is, 0, 5);
            assertNotNull(bytes);
            assertEquals("Hello", new String(bytes, UTF_8));
        }
    }

    // G043-01: bounded readBytes whose buffer grows and is capped at maxLength (exactly-full grown array returned as is)
    @Test
    public void testReadBytes_grownBufferCappedAtMaxLength() throws IOException {
        final int bufferSize = Objectory.BUFFER_SIZE;
        final byte[] data = patternBytesG043(bufferSize * 5 + 123);

        for (final int maxLength : new int[] { bufferSize - 1, bufferSize, bufferSize + 1, bufferSize * 2, bufferSize * 3 + 17, data.length - 1, data.length,
                data.length + 1, Integer.MAX_VALUE }) {
            for (final long offset : new long[] { 0, 1, bufferSize, data.length - 5, data.length, data.length + 1L }) {
                final int from = (int) Math.min(offset, data.length);
                final int to = (int) Math.min((long) from + maxLength, data.length);
                final byte[] expected = java.util.Arrays.copyOfRange(data, from, to);

                final byte[] first = IOUtil.readBytes(new ByteArrayInputStream(data), offset, maxLength);
                final byte[] second = IOUtil.readBytes(new ByteArrayInputStream(data), offset, maxLength);

                org.junit.jupiter.api.Assertions.assertArrayEquals(expected, first, "maxLength=" + maxLength + ", offset=" + offset);
                org.junit.jupiter.api.Assertions.assertArrayEquals(expected, second);
                assertTrue(expected.length == 0 || first != second, "every call returns a fresh array");
            }
        }
    }

    // G043-01: a grown array that is returned is exclusively the caller's
    @Test
    public void testReadBytes_grownResultIsExclusive() throws IOException {
        final int bufferSize = Objectory.BUFFER_SIZE;
        final byte[] data = patternBytesG043(bufferSize * 4);
        final int maxLength = bufferSize * 2 + 3;
        final byte[] result = IOUtil.readBytes(new ByteArrayInputStream(data), 0, maxLength);

        assertEquals(maxLength, result.length);
        java.util.Arrays.fill(result, (byte) 0);

        org.junit.jupiter.api.Assertions.assertArrayEquals(java.util.Arrays.copyOf(data, maxLength),
                IOUtil.readBytes(new ByteArrayInputStream(data), 0, maxLength));
        org.junit.jupiter.api.Assertions.assertArrayEquals(data, IOUtil.readAllBytes(new ByteArrayInputStream(data)));
    }

    @Test
    public void testReadBytes_PartialLargeFile() throws IOException {
        byte[] bytes = IOUtil.readBytes(largeFile, 100, 50);
        assertNotNull(bytes);
        assertEquals(50, bytes.length);
    }

    // G043-01: the pooled buffer is never handed out - a result filling it exactly must survive later reads
    @Test
    public void testReadBytes_resultFillingPooledBufferIsACopy() throws IOException {
        final int bufferSize = Objectory.BUFFER_SIZE;
        final byte[] data = patternBytesG043(bufferSize * 2);
        final byte[] result = IOUtil.readBytes(new ByteArrayInputStream(data), 0, bufferSize);
        final byte[] snapshot = result.clone();

        IOUtil.readBytes(new ByteArrayInputStream(new byte[bufferSize * 2]), 0, bufferSize);
        IOUtil.readAllBytes(new ByteArrayInputStream(new byte[bufferSize * 3]));

        org.junit.jupiter.api.Assertions.assertArrayEquals(snapshot, result);
        org.junit.jupiter.api.Assertions.assertArrayEquals(java.util.Arrays.copyOf(data, bufferSize), result);
        result[0] ^= 1;
        org.junit.jupiter.api.Assertions.assertArrayEquals(java.util.Arrays.copyOf(data, bufferSize),
                IOUtil.readBytes(new ByteArrayInputStream(data), 0, bufferSize));
    }

    // readChars

    @Test
    public void testReadChars_BreaksOnZeroProgressReader() throws IOException {
        final char[] chars = IOUtil.readChars(new ZeroThenEofReader(), 0, 10);

        assertNotNull(chars);
        assertEquals(0, chars.length);
    }

    @Test
    public void testReadChars_FromFileOffsetBeyondEnd() throws IOException {
        char[] chars = IOUtil.readChars(tempFile, 1000, 10);
        assertNotNull(chars);
        assertEquals(0, chars.length);
    }

    @Test
    public void testReadChars_FromFileWithEncodingAndOffset() throws IOException {
        char[] chars = IOUtil.readChars(tempFile, UTF_8, 6, 5);
        assertNotNull(chars);
        assertEquals("World", new String(chars));
    }

    @Test
    public void testReadChars_FromFileWithOffset() throws IOException {
        char[] chars = IOUtil.readChars(tempFile, 6, 5);
        assertNotNull(chars);
        assertEquals("World", new String(chars));
    }

    @Test
    public void testReadChars_FromFileWithZeroLength() throws IOException {
        char[] chars = IOUtil.readChars(tempFile, 0, 0);
        assertNotNull(chars);
        assertEquals(0, chars.length);
    }

    @Test
    public void testReadChars_FromInputStreamWithEncodingAndOffset() throws IOException {
        byte[] data = "0123456789ABCDEF".getBytes(UTF_8);
        try (InputStream is = new ByteArrayInputStream(data)) {
            char[] chars = IOUtil.readChars(is, UTF_8, 5, 5);
            assertNotNull(chars);
            assertEquals("56789", new String(chars));
        }
    }

    @Test
    public void testReadChars_FromInputStreamWithOffset() throws IOException {
        byte[] data = "0123456789ABCDEF".getBytes(UTF_8);
        try (InputStream is = new ByteArrayInputStream(data)) {
            char[] chars = IOUtil.readChars(is, 5, 5);
            assertNotNull(chars);
            assertEquals("56789", new String(chars));
        }
    }

    @Test
    public void testReadChars_FromReaderWithOffset() throws IOException {
        try (Reader reader = new StringReader("0123456789ABCDEF")) {
            char[] chars = IOUtil.readChars(reader, 5, 5);
            assertNotNull(chars);
            assertEquals("56789", new String(chars));
        }
        try (Reader reader = new StringReader("Hello World!")) {
            assertEquals("World", new String(IOUtil.readChars(reader, 6L, 5)));
        }
    }

    @Test
    public void testReadChars_FromReaderWithZeroLength() throws IOException {
        try (Reader reader = new StringReader(TEST_CONTENT)) {
            assertEquals(0, IOUtil.readChars(reader, 0, 0).length);
        }
        try (Reader reader = new StringReader("Hello World!")) {
            assertEquals(0, IOUtil.readChars(reader, 0L, 0).length);
        }
    }

    // G043-01: bounded readChars whose buffer grows and is capped at maxLength
    @Test
    public void testReadChars_grownBufferCappedAtMaxLength() throws IOException {
        final int bufferSize = Objectory.BUFFER_SIZE;
        final String data = patternStringG043(bufferSize * 5 + 123);

        for (final int maxLength : new int[] { bufferSize - 1, bufferSize, bufferSize + 1, bufferSize * 2, bufferSize * 3 + 17, data.length() - 1,
                data.length(), data.length() + 1, Integer.MAX_VALUE }) {
            for (final long offset : new long[] { 0, 1, bufferSize, data.length() - 5, data.length(), data.length() + 1L }) {
                final int from = (int) Math.min(offset, data.length());
                final int to = (int) Math.min((long) from + maxLength, data.length());
                final String expected = data.substring(from, to);

                final char[] first = IOUtil.readChars(new StringReader(data), offset, maxLength);
                final char[] second = IOUtil.readChars(new ByteArrayInputStream(data.getBytes(UTF_8)), offset, maxLength);

                assertEquals(expected, new String(first), "maxLength=" + maxLength + ", offset=" + offset);
                assertEquals(expected, new String(second));
                assertTrue(expected.isEmpty() || first != second, "every call returns a fresh array");
            }
        }
    }

    @Test
    public void testReadChars_PartialLargeFile() throws IOException {
        char[] chars = IOUtil.readChars(largeFile, 100, 50);
        assertNotNull(chars);
        assertEquals(50, chars.length);
    }

    // G043-01: the pooled char buffer is never handed out, and a grown result is exclusively the caller's
    @Test
    public void testReadChars_pooledAndGrownResultsAreExclusive() throws IOException {
        final int bufferSize = Objectory.BUFFER_SIZE;
        final String data = patternStringG043(bufferSize * 3);

        final char[] exact = IOUtil.readChars(new StringReader(data), 0, bufferSize);
        final char[] grown = IOUtil.readChars(new StringReader(data), 0, bufferSize * 2 + 1);

        IOUtil.readChars(new StringReader(patternStringG043(bufferSize * 2)), 0, bufferSize);
        IOUtil.readAllChars(new StringReader(data));

        assertEquals(data.substring(0, bufferSize), new String(exact));
        assertEquals(data.substring(0, bufferSize * 2 + 1), new String(grown));

        java.util.Arrays.fill(exact, 'x');
        java.util.Arrays.fill(grown, 'x');

        assertEquals(data.substring(0, bufferSize), new String(IOUtil.readChars(new StringReader(data), 0, bufferSize)));
        assertEquals(data.substring(0, bufferSize * 2 + 1), new String(IOUtil.readChars(new StringReader(data), 0, bufferSize * 2 + 1)));
        assertEquals(data, new String(IOUtil.readAllChars(new StringReader(data))));
    }

    // readFirstLine

    @Test
    public void testReadFirstLine_EmptyFile() throws IOException {
        String firstLine = IOUtil.readFirstLine(emptyFile);
        assertEquals(null, firstLine);
    }

    @Test
    public void testReadFirstLine_FromFile() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String firstLine = IOUtil.readFirstLine(multilineFile);
        assertNotNull(firstLine);
        assertEquals("Line 1", firstLine);
    }

    @Test
    public void testReadFirstLine_FromFileWithEncoding() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String firstLine = IOUtil.readFirstLine(multilineFile, UTF_8);
        assertNotNull(firstLine);
        assertEquals("Line 1", firstLine);
    }

    @Test
    public void testReadFirstLine_FromReader() throws IOException {
        try (Reader reader = new StringReader(MULTILINE_CONTENT)) {
            String firstLine = IOUtil.readFirstLine(reader);
            assertNotNull(firstLine);
            assertEquals("Line 1", firstLine);
        }
    }

    @Test
    public void testReadFirstLine_SingleLineFile() throws IOException {
        File singleLineFile = Files.createTempFile(tempFolder, "single", ".txt").toFile();
        Files.write(singleLineFile.toPath(), "Only Line".getBytes(UTF_8));

        String firstLine = IOUtil.readFirstLine(singleLineFile);
        assertNotNull(firstLine);
        assertEquals("Only Line", firstLine);
    }

    // readLastLine

    @Test
    public void testReadLastLine_EmptyFile() throws IOException {
        String lastLine = IOUtil.readLastLine(emptyFile);
        assertEquals(null, lastLine);
    }

    @Test
    public void testReadLastLine_FromFile() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String lastLine = IOUtil.readLastLine(multilineFile);
        assertNotNull(lastLine);
        assertEquals("Line 5", lastLine);
    }

    @Test
    public void testReadLastLine_FromFileWithEncoding() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String lastLine = IOUtil.readLastLine(multilineFile, UTF_8);
        assertNotNull(lastLine);
        assertEquals("Line 5", lastLine);
    }

    @Test
    public void testReadLastLine_FromReader() throws IOException {
        try (Reader reader = new StringReader(MULTILINE_CONTENT)) {
            String lastLine = IOUtil.readLastLine(reader);
            assertNotNull(lastLine);
            assertEquals("Line 5", lastLine);
        }
    }

    @Test
    public void testReadLastLine_NoTrailingNewline() throws IOException {
        File noNewlineFile = Files.createTempFile(tempFolder, "nonewline", ".txt").toFile();
        Files.write(noNewlineFile.toPath(), "Line 1\nLine 2\nLine 3".getBytes(UTF_8));

        String lastLine = IOUtil.readLastLine(noNewlineFile);
        assertNotNull(lastLine);
        assertEquals("Line 3", lastLine);
    }

    @Test
    public void testReadLastLine_SingleLineFile() throws IOException {
        File singleLineFile = Files.createTempFile(tempFolder, "single", ".txt").toFile();
        Files.write(singleLineFile.toPath(), "Only Line".getBytes(UTF_8));

        String lastLine = IOUtil.readLastLine(singleLineFile);
        assertNotNull(lastLine);
        assertEquals("Only Line", lastLine);
    }

    // readLine

    // G043-01: readLine over a caller's BufferedReader asked the source again after end of input and returned a line read past it
    @Test
    public void testReadLine_bufferedSourceEndOfInputIsSticky() {
        // The unbuffered path already stops at the first end of input.
        assertEquals(null, IOUtil.readLine(resumableReaderG043("a\n", null, "b\n"), 2));
        assertEquals(null, IOUtil.readLine(new java.io.BufferedReader(resumableReaderG043("a\n", null, "b\n")), 2));
    }

    @Test
    public void testReadLine_FirstIndex() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String line = IOUtil.readLine(multilineFile, 0);
        assertEquals("Line 1", line);
    }

    @Test
    public void testReadLine_FromFileByIndex() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String line = IOUtil.readLine(multilineFile, 0);
        assertEquals("Line 1", line);

        line = IOUtil.readLine(multilineFile, 2);
        assertEquals("Line 3", line);

        line = IOUtil.readLine(multilineFile, 4);
        assertEquals("Line 5", line);
    }

    @Test
    public void testReadLine_FromFileWithEncodingByIndex() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String line = IOUtil.readLine(multilineFile, UTF_8, 0);
        assertEquals("Line 1", line);

        line = IOUtil.readLine(multilineFile, UTF_8, 2);
        assertEquals("Line 3", line);
    }

    @Test
    public void testReadLine_FromReaderByIndex() throws IOException {
        try (Reader reader = new StringReader(MULTILINE_CONTENT)) {
            String line = IOUtil.readLine(reader, 2);
            assertEquals("Line 3", line);
        }
    }

    @Test
    public void testReadLine_IndexOutOfBounds() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String line = IOUtil.readLine(multilineFile, 100);
        assertEquals(null, line);
    }

    @Test
    public void testReadLine_LastIndex() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        String line = IOUtil.readLine(multilineFile, 4);
        assertEquals("Line 5", line);
    }

    @Test
    public void testReadLine_NegativeIndex() {
        File multilineFile = tempFile;
        assertThrows(IllegalArgumentException.class, () -> {
            IOUtil.readLine(multilineFile, -1);
        });
    }

    // readLines

    // G043-01: readLines with an offset past end of input over a caller's BufferedReader returned a line read past that end
    @Test
    public void testReadLines_bufferedSourceEndOfInputIsSticky() {
        assertEquals(0, IOUtil.readLines(resumableReaderG043("a\n", null, "b\n"), 2, 1).size());
        assertEquals(0, IOUtil.readLines(new java.io.BufferedReader(resumableReaderG043("a\n", null, "b\n")), 2, 1).size());
    }

    @Test
    public void testReadLines_CountExceedsAvailable() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readLines(multilineFile, 3, 100);
        assertNotNull(lines);
        assertEquals(2, lines.size());
        assertEquals("Line 4", lines.get(0));
        assertEquals("Line 5", lines.get(1));
    }

    @Test
    public void testReadLines_doesNotCloseCallerReader() throws Exception {
        File f = Files.createTempFile(tempFolder, "rl", ".txt").toFile();
        Files.write(f.toPath(), "x\ny\nz\n".getBytes(UTF_8));
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        // Use a BufferedReader so subsequent reads aren't lost — readLines() wraps a
        // non-BufferedReader in a pooled buffer that read-aheads then gets recycled,
        // which is incompatible with the "still advanceable" check below.
        try (Reader r = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(f), UTF_8) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        })) {
            java.util.List<String> first = IOUtil.readLines(r, 0, 1);
            assertEquals(java.util.Collections.singletonList("x"), first);
            assertFalse(closed.get(), "readLines must not close caller's Reader");
            // Reader should still be advanceable.
            java.util.List<String> rest = IOUtil.readLines(r, 0, 10);
            assertEquals(java.util.Arrays.asList("y", "z"), rest);
        }
    }

    @Test
    public void testReadLines_FromFileWithEncodingOffsetAndCount() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readLines(multilineFile, UTF_8, 1, 3);
        assertNotNull(lines);
        assertEquals(3, lines.size());
        assertEquals("Line 2", lines.get(0));
        assertEquals("Line 3", lines.get(1));
        assertEquals("Line 4", lines.get(2));
    }

    @Test
    public void testReadLines_FromFileWithOffsetAndCount() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readLines(multilineFile, 1, 3);
        assertNotNull(lines);
        assertEquals(3, lines.size());
        assertEquals("Line 2", lines.get(0));
        assertEquals("Line 3", lines.get(1));
        assertEquals("Line 4", lines.get(2));
    }

    @Test
    public void testReadLines_FromInputStreamWithEncodingOffsetAndCount() throws IOException {
        try (InputStream is = new ByteArrayInputStream(MULTILINE_CONTENT.getBytes(UTF_8))) {
            java.util.List<String> lines = IOUtil.readLines(is, UTF_8, 1, 3);
            assertNotNull(lines);
            assertEquals(3, lines.size());
            assertEquals("Line 2", lines.get(0));
        }
    }

    @Test
    public void testReadLines_FromInputStreamWithOffsetAndCount() throws IOException {
        try (InputStream is = new ByteArrayInputStream(MULTILINE_CONTENT.getBytes(UTF_8))) {
            java.util.List<String> lines = IOUtil.readLines(is, 1, 3);
            assertNotNull(lines);
            assertEquals(3, lines.size());
            assertEquals("Line 2", lines.get(0));
        }
    }

    @Test
    public void testReadLines_FromReaderWithOffsetAndCount() throws IOException {
        try (Reader reader = new StringReader(MULTILINE_CONTENT)) {
            java.util.List<String> lines = IOUtil.readLines(reader, 1, 3);
            assertNotNull(lines);
            assertEquals(3, lines.size());
            assertEquals("Line 2", lines.get(0));
            assertEquals("Line 3", lines.get(1));
            assertEquals("Line 4", lines.get(2));
        }
    }

    @Test
    public void testReadLines_OffsetBeyondEnd() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readLines(multilineFile, 100, 5);
        assertNotNull(lines);
        assertEquals(0, lines.size());
    }

    @Test
    public void testReadLines_ZeroCount() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readLines(multilineFile, 1, 0);
        assertNotNull(lines);
        assertEquals(0, lines.size());
    }

    @Test
    public void testReadLines_ZeroOffset() throws IOException {
        File multilineFile = Files.createTempFile(tempFolder, "multiline", ".txt").toFile();
        Files.write(multilineFile.toPath(), MULTILINE_CONTENT.getBytes(UTF_8));

        java.util.List<String> lines = IOUtil.readLines(multilineFile, 0, 2);
        assertNotNull(lines);
        assertEquals(2, lines.size());
        assertEquals("Line 1", lines.get(0));
        assertEquals("Line 2", lines.get(1));
    }

    // readToString

    @Test
    public void testReadToString_FromFileFullContent() throws IOException {
        String content = IOUtil.readToString(tempFile, 0, 1000);
        assertNotNull(content);
        assertEquals(TEST_CONTENT, content);
    }

    @Test
    public void testReadToString_FromFileOffsetBeyondEnd() throws IOException {
        String content = IOUtil.readToString(tempFile, 1000, 10);
        assertNotNull(content);
        assertEquals("", content);
    }

    @Test
    public void testReadToString_FromFileWithEncodingAndOffset() throws IOException {
        String content = IOUtil.readToString(tempFile, UTF_8, 6, 5);
        assertNotNull(content);
        assertEquals("World", content);
    }

    @Test
    public void testReadToString_FromFileWithOffset() throws IOException {
        String content = IOUtil.readToString(tempFile, 6, 5);
        assertNotNull(content);
        assertEquals("World", content);
    }

    @Test
    public void testReadToString_FromFileWithZeroLength() throws IOException {
        String content = IOUtil.readToString(tempFile, 0, 0);
        assertNotNull(content);
        assertEquals("", content);
    }

    @Test
    public void testReadToString_FromInputStreamWithEncodingAndOffset() throws IOException {
        byte[] data = "0123456789ABCDEF".getBytes(UTF_8);
        try (InputStream is = new ByteArrayInputStream(data)) {
            String content = IOUtil.readToString(is, UTF_8, 5, 5);
            assertNotNull(content);
            assertEquals("56789", content);
        }
    }

    @Test
    public void testReadToString_FromInputStreamWithOffset() throws IOException {
        byte[] data = "0123456789ABCDEF".getBytes(UTF_8);
        try (InputStream is = new ByteArrayInputStream(data)) {
            String content = IOUtil.readToString(is, 5, 5);
            assertNotNull(content);
            assertEquals("56789", content);
        }
    }

    @Test
    public void testReadToString_FromInputStreamZeroOffset() throws IOException {
        try (InputStream is = new ByteArrayInputStream(TEST_CONTENT.getBytes(UTF_8))) {
            String content = IOUtil.readToString(is, 0, 5);
            assertNotNull(content);
            assertEquals("Hello", content);
        }
    }

    @Test
    public void testReadToString_FromReaderWithOffset() throws IOException {
        try (Reader reader = new StringReader("0123456789ABCDEF")) {
            String content = IOUtil.readToString(reader, 5, 5);
            assertNotNull(content);
            assertEquals("56789", content);
        }
    }

    @Test
    public void testReadToString_FromReaderWithZeroLength() throws IOException {
        try (Reader reader = new StringReader(TEST_CONTENT)) {
            String content = IOUtil.readToString(reader, 0, 0);
            assertNotNull(content);
            assertEquals("", content);
        }
    }

    @Test
    public void testReadToString_PartialLargeFile() throws IOException {
        String content = IOUtil.readToString(largeFile, 100, 50);
        assertNotNull(content);
        assertEquals(50, content.length());
    }

    /**
     * A reader that reports end of input once and then serves more text, as a console does after Ctrl-D.
     * Each {@code null} segment answers one read with -1.
     */
    private static Reader resumableReaderG043(final String... segments) {
        final java.util.Deque<String> queue = new java.util.ArrayDeque<>();

        for (final String segment : segments) {
            queue.add(segment == null ? "\u0000EOF" : segment);
        }

        return new Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (len == 0) {
                    return 0;
                }

                final String head = queue.poll();

                if (head == null || head.equals("\u0000EOF")) {
                    return -1;
                }

                final int n = Math.min(len, head.length());
                head.getChars(0, n, cbuf, off);

                if (n < head.length()) {
                    queue.addFirst(head.substring(n));
                }

                return n;
            }

            @Override
            public void close() {
            }
        };
    }

    private static byte[] patternBytesG043(final int size) {
        final byte[] data = new byte[size];

        for (int i = 0; i < size; i++) {
            data[i] = (byte) (i * 31 + 7);
        }

        return data;
    }

    private static String patternStringG043(final int size) {
        final StringBuilder sb = new StringBuilder(size);

        for (int i = 0; i < size; i++) {
            sb.append((char) ('a' + (i * 7) % 26));
        }

        return sb.toString();
    }

    // ---- perf review 2026-09-26 G043 end ----
}
