package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.AbstractTest;

public class BufferedReaderTest extends AbstractTest {

    private static final class FailOnSecondReadReader extends Reader {
        private int readCount;

        @Override
        public int read(final char[] cbuf, final int off, final int len) throws IOException {
            if (readCount++ > 0) {
                throw new IOException("unexpected second underlying read");
            }

            cbuf[off] = 'x';
            return 1;
        }

        @Override
        public void close() {
            // no resources
        }
    }

    private static final class CloseTrackingReader extends StringReader {
        private boolean closed;

        CloseTrackingReader(final String source) {
            super(source);
        }

        @Override
        public void close() {
            closed = true;
            super.close();
        }
    }

    @Test
    public void testConstructorWithString() throws IOException {
        BufferedReader reader = new BufferedReader("Hello World");
        assertEquals('H', reader.read());
        assertEquals("ello World", reader.readLine());
        assertNull(reader.readLine());
    }

    @Test
    public void testConstructorWithInputStream() throws IOException {
        String content = "Hello from stream";
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        BufferedReader reader = new BufferedReader(is);

        assertEquals("Hello from stream", reader.readLine());
        assertNull(reader.readLine());
        reader.close();
    }

    @Test
    public void testConstructorWithReader() throws IOException {
        StringReader sr = new StringReader("Reader content\nLine two");
        BufferedReader reader = new BufferedReader(sr);

        assertEquals("Reader content", reader.readLine());
        assertEquals("Line two", reader.readLine());
        assertNull(reader.readLine());
        reader.close();
    }

    @Test
    public void testRead() throws Exception {
        String str = "abc123456789";
        BufferedReader reader = new BufferedReader(str);

        assertEquals('a', reader.read());
        reader.skip(1);
        assertEquals('c', reader.read());
        assertTrue(reader.ready());
        assertEquals("123456789", reader.readLine());
    }

    @Test
    public void testRead_2() throws Exception {
        File file = new File("./src/test/resources/test.txt");

        if (file.exists()) {
            file.delete();
        }

        file.createNewFile();

        String str = "abc123456789\n\rabc";
        IOUtil.write(str, file);

        InputStream is = new FileInputStream(file);
        BufferedReader reader = new BufferedReader(is);

        assertEquals('a', reader.read());
        reader.skip(1);
        assertEquals('c', reader.read());

        assertTrue(reader.ready());
        assertEquals("123456789", reader.readLine());
        reader.readLine();
        assertEquals("abc", reader.readLine());

        IOUtil.close(is);

        file.delete();
    }

    @Test
    public void testReadCharArray() throws IOException {
        BufferedReader reader = new BufferedReader("Hello World");
        char[] buffer = new char[5];
        int count = reader.read(buffer, 0, 5);

        assertEquals(5, count);
        assertEquals("Hello", new String(buffer, 0, count));
    }

    @Test
    public void testReadCharArray_PartialRead() throws IOException {
        BufferedReader reader = new BufferedReader("Hi");
        char[] buffer = new char[10];
        int count = reader.read(buffer, 0, 10);

        assertEquals(2, count);
        assertEquals("Hi", new String(buffer, 0, count));
    }

    @Test
    public void testReadCharArray_InvalidArgs() throws IOException {
        BufferedReader reader = new BufferedReader("Hello");
        char[] buffer = new char[5];

        assertThrows(IndexOutOfBoundsException.class, () -> reader.read(buffer, -1, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> reader.read(buffer, 0, 10));
    }

    @Test
    public void testReadCharArray_ZeroLength() throws IOException {
        BufferedReader reader = new BufferedReader("Hello");
        char[] buffer = new char[5];
        int count = reader.read(buffer, 0, 0);

        assertEquals(0, count);
    }

    @Test
    public void testRead_EndOfStream() throws IOException {
        BufferedReader reader = new BufferedReader("");
        assertEquals(-1, reader.read());
    }

    @Test
    public void testReadCharArray_LargeBufferFromInputStream() throws IOException {
        char[] source = new char[Objectory.BUFFER_SIZE + 8];
        Arrays.fill(source, 'x');

        InputStream is = new ByteArrayInputStream(new String(source).getBytes(StandardCharsets.UTF_8));
        BufferedReader reader = new BufferedReader(is);
        char[] buffer = new char[source.length];
        int count = reader.read(buffer, 0, buffer.length);

        assertEquals(buffer.length, count);
        assertEquals('x', buffer[0]);
        assertEquals('x', buffer[buffer.length - 1]);
    }

    @Test
    public void testReadDoesNotFillUnderlyingReaderToCapacity() throws IOException {
        BufferedReader reader = new BufferedReader(new FailOnSecondReadReader());

        assertEquals('x', reader.read());
    }

    @Test
    public void testLargeReadUsesOneUnderlyingReadOperation() throws IOException {
        BufferedReader reader = new BufferedReader(new FailOnSecondReadReader());
        char[] buffer = new char[Objectory.BUFFER_SIZE];

        assertEquals(1, reader.read(buffer, 0, buffer.length));
        assertEquals('x', buffer[0]);
    }

    @Test
    public void testReadCharArray_EndOfStream() throws IOException {
        BufferedReader reader = new BufferedReader("");
        char[] buffer = new char[5];
        assertEquals(-1, reader.read(buffer, 0, 5));
    }

    @Test
    public void testReadMultipleLines_FromStream() throws IOException {
        String content = "line1\nline2\nline3";
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        BufferedReader reader = new BufferedReader(is);

        assertEquals("line1", reader.readLine());
        assertEquals("line2", reader.readLine());
        assertEquals("line3", reader.readLine());
        assertNull(reader.readLine());
        reader.close();
    }

    @Test
    public void testReadAfterClose_ThrowsIOException() throws IOException {
        String content = "test";
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        BufferedReader reader = new BufferedReader(is);
        reader.close();

        assertThrows(IOException.class, () -> reader.read());
        assertThrows(IOException.class, () -> reader.readLine());
        assertThrows(IOException.class, () -> reader.ready());
    }

    @Test
    public void testReadCharArray_FromString() throws IOException {
        BufferedReader reader = new BufferedReader("ABCDE");
        char[] buf = new char[3];
        int n = reader.read(buf, 0, 3);
        assertEquals(3, n);
        assertEquals("ABC", new String(buf, 0, n));

        n = reader.read(buf, 0, 3);
        assertEquals(2, n);
        assertEquals("DE", new String(buf, 0, n));

        n = reader.read(buf, 0, 3);
        assertEquals(-1, n);
    }

    @Test
    public void testReadLine() throws IOException {
        BufferedReader reader = new BufferedReader("Line 1\nLine 2\nLine 3");
        assertEquals("Line 1", reader.readLine());
        assertEquals("Line 2", reader.readLine());
        assertEquals("Line 3", reader.readLine());
        assertNull(reader.readLine());
    }

    @Test
    public void testReadLine_CarriageReturn() throws IOException {
        BufferedReader reader = new BufferedReader("Line 1\rLine 2\rLine 3");
        assertEquals("Line 1", reader.readLine());
        assertEquals("Line 2", reader.readLine());
        assertEquals("Line 3", reader.readLine());
        assertNull(reader.readLine());
    }

    @Test
    public void testReadLine_CRLF() throws IOException {
        BufferedReader reader = new BufferedReader("Line 1\r\nLine 2\r\nLine 3");
        assertEquals("Line 1", reader.readLine());
        assertEquals("Line 2", reader.readLine());
        assertEquals("Line 3", reader.readLine());
        assertNull(reader.readLine());
    }

    @Test
    public void testReadLine_EmptyLines() throws IOException {
        BufferedReader reader = new BufferedReader("\n\nline3");
        assertEquals("", reader.readLine());
        assertEquals("", reader.readLine());
        assertEquals("line3", reader.readLine());
        assertNull(reader.readLine());
    }

    @Test
    public void testSkip() throws IOException {
        BufferedReader reader = new BufferedReader("1234567890");
        long skipped = reader.skip(5);
        assertEquals(5, skipped);
        assertEquals('6', reader.read());
    }

    @Test
    public void testSkip_BeyondEnd() throws IOException {
        BufferedReader reader = new BufferedReader("Hi");
        long skipped = reader.skip(100);
        assertEquals(2, skipped);
        assertEquals(-1, reader.read());
    }

    @Test
    public void testSkip_Zero() throws IOException {
        BufferedReader reader = new BufferedReader("Hello");
        long skipped = reader.skip(0);
        assertEquals(0, skipped);
        assertEquals('H', reader.read());
    }

    @Test
    public void testSkip_NegativeThrows() {
        BufferedReader reader = new BufferedReader("Hello");
        assertThrows(IllegalArgumentException.class, () -> reader.skip(-1));
    }

    @Test
    public void testSkip_FromStream() throws IOException {
        String content = "abcdefghij";
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        BufferedReader reader = new BufferedReader(is);

        long skipped = reader.skip(3);
        assertTrue(skipped > 0);
        reader.close();
    }

    @Test
    public void testReady() throws IOException {
        BufferedReader reader = new BufferedReader("Hello");
        assertTrue(reader.ready());
    }

    @Test
    public void testReady_AfterReadLineSkipsLineFeed() throws IOException {
        InputStream is = new ByteArrayInputStream("line1\r\nline2".getBytes(StandardCharsets.UTF_8));
        BufferedReader reader = new BufferedReader(is);

        assertEquals("line1", reader.readLine());
        assertTrue(reader.ready());
        assertEquals('l', reader.read());
    }

    @Test
    public void testReady_FromStream() throws IOException {
        String content = "test";
        InputStream is = new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        BufferedReader reader = new BufferedReader(is);

        assertTrue(reader.ready());
        reader.close();
    }

    @Test
    public void testMarkResetUnsupported() throws IOException {
        BufferedReader reader = new BufferedReader("Hello");

        assertFalse(reader.markSupported());
        assertThrows(IOException.class, () -> reader.mark(3));
        assertThrows(IOException.class, () -> reader.reset());
    }

    @Test
    public void testClose() throws IOException {
        BufferedReader reader = new BufferedReader("Hello");
        assertEquals('H', reader.read());
        reader.close();

        assertThrows(IOException.class, () -> reader.read());
    }

    @Test
    public void testClose_Idempotent() throws IOException {
        assertDoesNotThrow(() -> {
            BufferedReader reader = new BufferedReader("Hello");
            reader.close();
            reader.close(); // should not throw
        });
    }

    @Test
    public void testReinitWithString() throws IOException {
        BufferedReader reader = new BufferedReader("First");
        assertEquals("First", reader.readLine());
        assertNull(reader.readLine());

        reader.reinit("Second");
        assertEquals("Second", reader.readLine());
        assertNull(reader.readLine());
    }

    @Test
    public void testReinitWithStringDetachesPreviousReader() throws IOException {
        CloseTrackingReader previousSource = new CloseTrackingReader("First");
        BufferedReader reader = new BufferedReader(previousSource);

        reader.reinit("Second");
        assertEquals("Second", reader.readLine());
        reader.close();

        assertFalse(previousSource.closed);
        previousSource.close();
    }

    @Test
    public void testReinitWithInputStream() throws IOException {
        BufferedReader reader = new BufferedReader("Initial");
        assertEquals("Initial", reader.readLine());

        InputStream is = new ByteArrayInputStream("FromStream".getBytes(StandardCharsets.UTF_8));
        reader.reinit(is);
        assertEquals("FromStream", reader.readLine());
        assertNull(reader.readLine());
        reader.close();
    }

    @Test
    public void testReinitWithReader() throws IOException {
        BufferedReader reader = new BufferedReader("Initial");
        assertEquals("Initial", reader.readLine());

        reader.reinit(new StringReader("FromReader\nLine2"));
        assertEquals("FromReader", reader.readLine());
        assertEquals("Line2", reader.readLine());
        assertNull(reader.readLine());
        reader.close();
    }

    // Exercise package-private pool/reset helpers directly.

    @Test
    public void testReadLine_IgnoreLeadingLf() throws IOException {
        BufferedReader reader = new BufferedReader(new StringReader("\nSecond"));

        assertEquals("Second", reader.readLine(true));
        assertNull(reader.readLine());
    }

    @Test
    public void testResetAndReinitWithString() throws IOException {
        BufferedReader reader = new BufferedReader(new StringReader("Before"));
        assertEquals("Before", reader.readLine());

        reader._reset();
        reader.reinit("After");

        assertEquals("After", reader.readLine());
        assertNull(reader.readLine());
    }

    @Test
    public void testReadAfterCarriageReturnSkipsLineFeed() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("a\r\nb"));
        assertEquals("a", br.readLine());
        assertEquals('b', br.read());
        assertEquals(-1, br.read());
        assertEquals(-1, br.read());
    }

    @Test
    public void testReadAfterCarriageReturnNotFollowedByLineFeed() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("a\rb"));
        assertEquals("a", br.readLine());
        assertEquals('b', br.read());
    }

    @Test
    public void testReadArrayAfterCarriageReturn() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("a\r\nbc"));
        assertEquals("a", br.readLine());
        final char[] buf = new char[10];
        assertEquals(2, br.read(buf, 0, 10));
        assertEquals("bc", new String(buf, 0, 2));
    }

    @Test
    public void testReadArrayAfterCarriageReturnAtEnd() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("a\r\n"));
        assertEquals("a", br.readLine());
        assertEquals(-1, br.read(new char[10], 0, 10));
    }

    @Test
    public void testSkipVariants() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("a\r\nbcd"));
        assertEquals("a", br.readLine());
        assertEquals(1, br.skip(1));
        assertEquals('c', br.read());

        final BufferedReader br2 = new BufferedReader(new StringReader("xyz"));
        assertEquals(3, br2.skip(10));
        assertEquals(-1, br2.read());

        final BufferedReader bs = new BufferedReader("ab");
        assertEquals(2, bs.skip(5));
        assertEquals(0, bs.skip(5));
    }

    @Test
    public void testReadyAfterCarriageReturn() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("a\r\nb"));
        assertEquals("a", br.readLine());
        assertTrue(br.ready());
        assertEquals('b', br.read());

        final BufferedReader br2 = new BufferedReader(new StringReader("a\r"));
        assertEquals("a", br2.readLine());
        // the underlying StringReader reports ready even at its end
        assertTrue(br2.ready());
        assertEquals(-1, br2.read());
    }

    @Test
    public void testFillKeepsUnreadCharacters() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("hello"));
        assertEquals('h', br.read());
        br.fill();
        assertEquals("ello", br.readLine());
    }

    @Test
    public void testDummyReaderUnsupported() {
        final BufferedReader.DummyReader dummy = new BufferedReader.DummyReader();
        assertThrows(UnsupportedOperationException.class, () -> dummy.read(new char[1], 0, 1));
        assertThrows(UnsupportedOperationException.class, dummy::close);
    }

    @Test
    public void testReinitWithNullStringPreservesPreviousState() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("StillReadable"));
        assertThrows(NullPointerException.class, () -> br.reinit((String) null));
        assertEquals("StillReadable", br.readLine());
        br.close();
    }

    @Test
    public void testReinitWithNullReaderThrowsNpe() throws IOException {
        final BufferedReader br = new BufferedReader("StillReadable");
        assertThrows(NullPointerException.class, () -> br.reinit((Reader) null));
        assertEquals("StillReadable", br.readLine());
        br.close();
    }

    @Test
    public void testReinitWithStringRecyclesInternalBuffer() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("ReaderMode"));
        assertEquals('R', br.read());
        assertTrue(br._cbuf != null);

        br.reinit("StringMode");
        assertNull(br._cbuf);
        assertEquals("StringMode", br.readLine());
    }

    @Test
    public void testResetMarksReaderClosed() throws IOException {
        final BufferedReader br = new BufferedReader(new StringReader("Hello"));
        assertEquals('H', br.read());

        br._reset();
        assertThrows(IOException.class, br::read);
        assertThrows(IOException.class, br::readLine);
        assertThrows(IOException.class, () -> br.skip(1));
        assertThrows(IOException.class, br::ready);
        assertDoesNotThrow(br::close);
    }

    @Test
    public void testReadLineEndingWithCrLfAtBufferBoundary() throws IOException {
        final Reader chunkedCrLfReader = new Reader() {
            private int step;

            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                if (step == 0) {
                    step = 1;
                    cbuf[off] = 'a';
                    cbuf[off + 1] = '\r';
                    return 2;
                } else if (step == 1) {
                    step = 2;
                    cbuf[off] = '\n';
                    return 1;
                }
                return -1;
            }

            @Override
            public void close() {
            }
        };

        try (BufferedReader br = new BufferedReader(chunkedCrLfReader)) {
            assertEquals("a", br.readLine());
            assertNull(br.readLine());
        }
    }

    @Test
    public void testReadLineIgnoreLfInStringMode() throws IOException {
        try (BufferedReader br = new BufferedReader("\nSecond")) {
            assertEquals("Second", br.readLine(true));
            assertNull(br.readLine(true));
        }

        try (BufferedReader br = new BufferedReader("\n")) {
            assertNull(br.readLine(true));
        }
    }

    @Test
    public void testLargeDirectReadRetriesSingleZeroAndTreatsSecondZeroAsEof() throws IOException {
        final java.util.concurrent.atomic.AtomicInteger step = new java.util.concurrent.atomic.AtomicInteger();
        final java.io.Reader zeroOnceReader = new java.io.Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                final int s = step.getAndIncrement();
                if (s == 0) {
                    return 0;
                }
                if (s == 1) {
                    cbuf[off] = 'x';
                    cbuf[off + 1] = 'y';
                    cbuf[off + 2] = 'z';
                    return 3;
                }
                return -1;
            }

            @Override
            public void close() {
            }
        };

        final char[] largeBuf = new char[Objectory.BUFFER_SIZE];
        try (BufferedReader br = new BufferedReader(zeroOnceReader)) {
            assertEquals(3, br.read(largeBuf, 0, largeBuf.length));
            assertEquals("xyz", new String(largeBuf, 0, 3));
            assertEquals(-1, br.read(largeBuf, 0, largeBuf.length));
        }

        final java.util.concurrent.atomic.AtomicInteger zeroCalls = new java.util.concurrent.atomic.AtomicInteger();
        final java.io.Reader alwaysZeroReader = new java.io.Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) {
                zeroCalls.incrementAndGet();
                return 0;
            }

            @Override
            public void close() {
            }
        };

        try (BufferedReader br = new BufferedReader(alwaysZeroReader)) {
            assertEquals(-1, br.read(largeBuf, 0, largeBuf.length));
            assertEquals(2, zeroCalls.get());
        }
    }
}
