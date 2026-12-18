package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Date;
import java.util.TimeZone;

import javax.xml.datatype.DatatypeFactory;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;

public class BufferedWriterTest extends TestBase {

    @Test
    public void destinationCannotOverwriteTheArrayItIsReading() throws IOException {
        final class InspectingWriter extends Writer {
            BufferedWriter owner;
            final StringBuilder content = new StringBuilder();

            @Override
            public void write(final char[] chars, final int off, final int len) throws IOException {
                assertThrows(IOException.class, () -> owner.write("overwrite"));
                assertThrows(IOException.class, owner::flush);
                assertThrows(IOException.class, owner::close);
                assertThrows(IllegalStateException.class, owner::_reset);
                assertThrows(IllegalStateException.class, owner::reinit);
                assertThrows(IllegalStateException.class, () -> owner.reinit(new StringWriter()));
                content.append(chars, off, len);
            }

            @Override
            public void flush() {
                assertThrows(IOException.class, () -> owner.write("lost"));
            }

            @Override
            public void close() {
                // Caller retains the destination.
            }
        }

        final InspectingWriter destination = new InspectingWriter();
        final BufferedWriter writer = new BufferedWriter(destination);
        destination.owner = writer;
        writer.write("first");
        writer.flush();
        writer.write("second");
        writer.flush();
        assertEquals("firstsecond", destination.content.toString());
        writer.close();
    }

    @Test
    public void recycleDuringDirectWriteLeavesTheWriterWithItsBorrower() throws IOException {
        final class RecyclingWriter extends StringWriter {
            java.io.BufferedWriter owner;

            @Override
            public void write(final String text, final int start, final int length) {
                Objectory.recycle(owner);
                super.write(text, start, length);
            }
        }

        final RecyclingWriter destination = new RecyclingWriter();
        final java.io.BufferedWriter writer = Objectory.createBufferedWriter(destination);
        destination.owner = writer;
        final String data = "x".repeat(Objectory.BUFFER_SIZE + 1);
        try {
            writer.write(data);
            writer.write("tail");
        } finally {
            Objectory.recycle(writer);
        }
        assertEquals(data + "tail", destination.toString());
    }

    @Test
    public void destinationCannotRecycleTheWriterWhileDescribingItsOutput() throws IOException {
        final class DescribingWriter extends StringWriter {
            java.io.BufferedWriter owner;

            @Override
            public String toString() {
                Objectory.recycle(owner);
                assertThrows(IOException.class, () -> owner.write("recursive"));
                return super.toString();
            }
        }

        final DescribingWriter destination = new DescribingWriter();
        final java.io.BufferedWriter writer = Objectory.createBufferedWriter(destination);
        destination.owner = writer;

        try {
            writer.write("first");
            assertEquals("first", writer.toString());
            writer.write("second");
            assertEquals("firstsecond", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void failingDestinationDescriptionReleasesTheCallbackGuard() throws IOException {
        final IllegalStateException failure = new IllegalStateException();
        final StringWriter destination = new StringWriter() {
            @Override
            public String toString() {
                throw failure;
            }
        };

        try (final BufferedWriter writer = new BufferedWriter(destination)) {
            writer.write("first");
            assertSame(failure, assertThrows(IllegalStateException.class, writer::toString));
            writer.write("second");
        }
        assertEquals("firstsecond", destination.getBuffer().toString());
    }

    @Test
    public void closeCanReenterFromDestination() throws IOException {
        final BufferedWriter writer = new BufferedWriter();
        writer.write("first");
        assertThrows(IllegalArgumentException.class, () -> writer.reinit(writer));
        assertEquals("first", writer.toString());

        final StringBuilder content = new StringBuilder();
        final Writer destination = new Writer() {
            @Override
            public void write(final char[] chars, final int off, final int len) throws IOException {
                assertEquals(0, content.length());
                content.append(chars, off, len);
                writer.close();
            }

            @Override
            public void flush() throws IOException {
                writer.close();
            }

            @Override
            public void close() throws IOException {
                assertThrows(IllegalStateException.class, writer::_reset);
                assertThrows(IllegalStateException.class, writer::reinit);
                writer.close();
            }
        };
        writer.reinit(destination);
        writer.write("second".toCharArray());
        writer.close();
        assertEquals("second", content.toString());
        assertThrows(IOException.class, writer::flush);
    }

    // === Constructors ===

    @Test
    public void testDefaultConstructor() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("hello");
        assertEquals("hello", writer.toString());
    }

    @Test
    public void testConstructor_OutputStream() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        BufferedWriter writer = new BufferedWriter(baos);
        writer.write("test");
        writer.flush();
        writer.close();
        assertEquals("test", baos.toString());
    }

    @Test
    public void testConstructor_Writer() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        writer.write("abc");
        writer.flush();
        writer.close();
        assertEquals("abc", sw.toString());
    }

    // === Combined writes ===

    @Test
    public void testCombinedWrites() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("Name: ");
        writer.write(true);
        writer.write(", Age: ");
        writer.writeInt(25);
        writer.write(", Score: ");
        writer.write(99.5);
        String result = writer.toString();
        assertEquals("Name: true, Age: 25, Score: 99.5", result);
    }

    // === Large content to test buffer expansion ===

    @Test
    public void testLargeContent() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        StringBuilder expected = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            String s = "item" + i + ",";
            writer.write(s);
            expected.append(s);
        }
        assertEquals(expected.toString(), writer.toString());
    }

    @Test
    public void testLargeContent_CharArray() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        char[] largeArray = new char[10000];
        java.util.Arrays.fill(largeArray, 'X');
        writer.write(largeArray);
        assertEquals(10000, writer.toString().length());
    }

    // === write(Date) ===

    @Test
    public void testWriteDate() {
        BufferedWriter writer = new BufferedWriter();
        Date date = new Date(0);
        writer.write(date);
        String result = writer.toString();
        assertTrue(result.length() > 0);
    }

    // === write(Calendar) ===

    @Test
    public void testWriteCalendar() {
        BufferedWriter writer = new BufferedWriter();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(0);
        writer.write(cal);
        String result = writer.toString();
        assertTrue(result.length() > 0);
    }

    // === write(boolean) ===

    @Test
    public void testWriteBoolean() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write(true);
        assertEquals("true", writer.toString());
    }

    @Test
    public void testWriteBoolean_False() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write(false);
        assertEquals("false", writer.toString());
    }

    // === write(byte) ===

    @Test
    public void testWriteByte() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write((byte) 127);
        assertEquals("127", writer.toString());
    }

    @Test
    public void testWriteByte_Negative() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write((byte) -1);
        assertEquals("-1", writer.toString());
    }

    // === write(short) ===

    @Test
    public void testWriteShort() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write((short) 32767);
        assertEquals("32767", writer.toString());
    }

    // === write(int) (deprecated, writes char) ===

    @Test
    public void testWriteInt_AsChar() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write((int) 'A');
        assertEquals("A", writer.toString());
    }

    // === write(long) ===

    @Test
    public void testWriteLong() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write(1234567890L);
        assertEquals("1234567890", writer.toString());
    }

    // === write(float) ===

    @Test
    public void testWriteFloat() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write(3.14f);
        assertEquals(CommonUtil.stringOf(3.14f), writer.toString());
    }

    // === write(double) ===

    @Test
    public void testWriteDouble() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write(3.14159);
        assertEquals("3.14159", writer.toString());
    }

    // === write(char) ===

    @Test
    public void testWriteChar() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write('A');
        assertEquals("A", writer.toString());
    }

    @Test
    public void testWriteChar_WithExternalWriter() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        writer.write('Z');
        writer.flush();
        writer.close();
        assertEquals("Z", sw.toString());
    }

    // === write(String) ===

    @Test
    public void testWriteString() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("Hello World");
        assertEquals("Hello World", writer.toString());
    }

    @Test
    public void testWriteString_Null() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write((String) null);
        assertEquals("null", writer.toString());
    }

    @Test
    public void testWriteString_Empty() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("");
        assertEquals("", writer.toString());
    }

    // === write(String, int, int) ===

    @Test
    public void testWriteString_OffsetLen() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("Hello World", 6, 5);
        assertEquals("World", writer.toString());
    }

    @Test
    public void testWriteString_OffsetLen_Null() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write((String) null, 0, 4);
        assertEquals("null", writer.toString());
    }

    @Test
    public void testWriteString_OffsetLen_InvalidBounds() {
        BufferedWriter writer = new BufferedWriter();
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("abc", -1, 1));
    }

    @Test
    public void testWriteString_OffsetLen_ZeroLen() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("abc", 0, 0);
        assertEquals("", writer.toString());
    }

    // Exercise package-private writer pooling and reset paths directly.

    @Test
    public void testWriteNonNull_WithExternalWriter_BufferedAndDirect() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        String large = "Z".repeat(Objectory.BUFFER_SIZE + 5);

        writer.writeNonNull("ab", 0, 2);
        writer.writeNonNull(large, 0, large.length());
        writer.flush();

        assertEquals("ab" + large, sw.toString());
    }

    @Test
    public void outputStreamWriterPreservesStringSlicesAndSplitSurrogatePairs() throws IOException {
        final int block = Objectory.BUFFER_SIZE;
        final String content = ("x".repeat(block - 1) + "\ud83c\udf31" + "y".repeat(block - 1)).repeat(2);
        final String value = "discard" + content + "skip";
        for (final var charset : java.util.List.of(StandardCharsets.UTF_8, StandardCharsets.UTF_16LE)) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (final BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(bytes, charset.newEncoder()))) {
                writer.write("head:");
                writer.write(value, 7, content.length());
                writer.append(value, 7, 7 + content.length());
                writer.write(":tail");
            }
            assertEquals("head:" + content + content + ":tail", bytes.toString(charset));
        }
    }

    @Test
    public void largeStringWriteHonorsAnOverriddenWriterMethod() throws IOException {
        final String data = "a".repeat(2 * Objectory.BUFFER_SIZE + 9);
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final OutputStreamWriter destination = new OutputStreamWriter(bytes, StandardCharsets.UTF_8) {
            @Override
            public void write(final String text, final int start, final int length) throws IOException {
                assertSame(data, text);
                assertEquals(3, start);
                assertEquals(data.length() - 5, length);
                super.write("custom", 0, 6);
            }
        };
        try (final BufferedWriter writer = new BufferedWriter(destination)) {
            writer.write(data, 3, data.length() - 5);
        }
        assertEquals("custom", bytes.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void recyclingAfterLargeStringFailureDoesNotRetryPartialOutput() {
        final IOException failure = new IOException("failed mid-string");
        final class BrokenOutput extends OutputStream {
            int attempts;

            @Override
            public void write(final int value) {
                throw new AssertionError("expected a bulk write");
            }

            @Override
            public void write(final byte[] data, final int offset, final int length) throws IOException {
                if (++attempts >= 2) {
                    throw failure;
                }
            }
        }

        final BrokenOutput output = new BrokenOutput();
        final java.io.BufferedWriter writer = Objectory.createBufferedWriter(output);
        try {
            final String value = "x".repeat(2 * Objectory.BUFFER_SIZE + 1);
            assertSame(failure, assertThrows(IOException.class, () -> writer.write(value)));
        } finally {
            Objectory.recycle(writer);
        }
        assertEquals(2, output.attempts);
    }

    @Test
    @Tag("slow-test")
    public void largeStringEncodingUsesBoundedScratchSpace() throws IOException {
        final var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        final com.sun.management.ThreadMXBean counter = (com.sun.management.ThreadMXBean) bean;
        assumeTrue(counter.isThreadAllocatedMemorySupported() && counter.isThreadAllocatedMemoryEnabled());

        final String content = "text".repeat(262_144);
        try (final BufferedWriter writer = new BufferedWriter(OutputStream.nullOutputStream())) {
            writer.write(content);
            writer.flush();
            final long before = counter.getCurrentThreadAllocatedBytes();
            writer.write(content);
            writer.flush();
            final long bytes = counter.getCurrentThreadAllocatedBytes() - before;
            // Leave room for the largest pooled buffer and encoder overhead. A full char[] alone would take 2 MiB.
            assertTrue(bytes < 1_048_576, "Writing one MiB of ASCII allocated " + bytes + " bytes");
        }
    }

    @Test
    public void testReinit_InternalBufferAfterExternalWriter() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        writer.write("before");
        writer.flush();

        writer.reinit();
        writer.write("after");

        assertEquals("before", sw.toString());
        assertEquals("after", writer.toString());
    }

    @Test
    public void testReinit_WriterClearsInternalBuffer() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("internal");

        StringWriter sw = new StringWriter();
        writer.reinit(sw);
        writer.write("external");
        writer.flush();

        assertEquals("external", sw.toString());
    }

    // === write(char[]) ===

    @Test
    public void testWriteCharArray() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write(new char[] { 'H', 'e', 'l', 'l', 'o' });
        assertEquals("Hello", writer.toString());
    }

    @Test
    public void testWriteCharArray_WithExternalWriter() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        writer.write(new char[] { 'A', 'B', 'C' });
        writer.flush();
        writer.close();
        assertEquals("ABC", sw.toString());
    }

    // === write(char[], int, int) ===

    @Test
    public void testWriteCharArray_OffsetLen() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        char[] chars = { 'H', 'e', 'l', 'l', 'o', ' ', 'W', 'o', 'r', 'l', 'd' };
        writer.write(chars, 6, 5);
        assertEquals("World", writer.toString());
    }

    @Test
    public void testWriteCharArray_OffsetLen_InvalidBounds() {
        BufferedWriter writer = new BufferedWriter();
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(new char[] { 'a' }, -1, 1));
    }

    @Test
    public void testWriteCharArray_OffsetLen_ZeroLen() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write(new char[] { 'a', 'b' }, 0, 0);
        assertEquals("", writer.toString());
    }

    // === Write with external writer large content ===

    @Test
    public void testWriteString_ExternalWriter_LargeContent() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        StringBuilder expected = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            String s = "data" + i;
            writer.write(s);
            expected.append(s);
        }
        writer.flush();
        writer.close();
        assertEquals(expected.toString(), sw.toString());
    }

    @Test
    public void testWriteCharArray_ExternalWriter_LargeContent() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        char[] largeArray = new char[10000];
        java.util.Arrays.fill(largeArray, 'Y');
        writer.write(largeArray);
        writer.flush();
        writer.close();
        assertEquals(10000, sw.toString().length());
    }

    // === DummyWriter ===

    @Test
    public void testDummyWriter_write() {
        BufferedWriter.DummyWriter dw = new BufferedWriter.DummyWriter();
        assertThrows(UnsupportedOperationException.class, () -> dw.write(new char[] { 'a' }, 0, 1));
    }

    // === writeInt(int) ===

    @Test
    public void testWriteInt() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.writeInt(12345);
        assertEquals("12345", writer.toString());
    }

    @Test
    public void testWriteInt_Negative() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.writeInt(-999);
        assertEquals("-999", writer.toString());
    }

    // === newLine() ===

    @Test
    public void testNewLine() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("Line1");
        writer.newLine();
        writer.write("Line2");
        String result = writer.toString();
        assertTrue(result.contains("Line1"));
        assertTrue(result.contains("Line2"));
    }

    // === append(CharSequence) ===

    @Test
    public void testAppendCharSequence() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        Writer returned = writer.append("hello");
        assertEquals("hello", writer.toString());
        assertTrue(returned instanceof BufferedWriter);
    }

    @Test
    public void testAppendCharSequence_Null() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.append(null);
        assertEquals("null", writer.toString());
    }

    // === append(CharSequence, int, int) ===

    @Test
    public void testAppendCharSequence_OffsetLen() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.append("Hello World", 6, 11);
        assertEquals("World", writer.toString());
    }

    // === append(char) ===

    @Test
    public void testAppendChar() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        Writer returned = writer.append('X');
        assertEquals("X", writer.toString());
        assertTrue(returned instanceof BufferedWriter);
    }

    // === flush() ===

    @Test
    public void testFlush() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("data");
        writer.flush();
        assertEquals("data", writer.toString());
    }

    @Test
    public void testFlush_WithExternalWriter() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        writer.write("data");
        writer.flush();
        assertEquals("data", sw.toString());
    }

    @Test
    public void testDummyWriter_flush() {
        BufferedWriter.DummyWriter dw = new BufferedWriter.DummyWriter();
        assertThrows(UnsupportedOperationException.class, () -> dw.flush());
    }

    // === ensureOpen() ===

    @Test
    public void testEnsureOpen_Closed() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.close();
        assertThrows(IOException.class, () -> writer.write('a'));
    }

    // === close() ===

    @Test
    public void testClose() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("data");
        writer.close();
        assertThrows(IOException.class, () -> writer.write("more"));
    }

    @Test
    public void testClose_AlreadyClosed() throws IOException {
        assertDoesNotThrow(() -> {
            BufferedWriter writer = new BufferedWriter();
            writer.close();
            writer.close(); // Should not throw
        });
    }

    @Test
    public void testClose_WithExternalWriter() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        writer.write("data");
        writer.close();
        assertThrows(IOException.class, () -> writer.write("more"));
    }

    @Test
    public void testClosePreservesFlushFailureWhenUnderlyingCloseAlsoFails() throws IOException {
        IOException flushFailure = new IOException("flush failed");
        IOException closeFailure = new IOException("close failed");
        FailingFlushAndCloseWriter out = new FailingFlushAndCloseWriter(flushFailure, closeFailure);
        BufferedWriter writer = new BufferedWriter(out);

        writer.write("data");
        IOException thrown = assertThrows(IOException.class, writer::close);

        assertSame(flushFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(closeFailure, thrown.getSuppressed()[0]);
        assertTrue(out.closed);
        assertThrows(IOException.class, () -> writer.write("more"));
    }

    @Test
    public void testCloseDoesNotSuppressFailureOnItself() throws IOException {
        IOException sharedFailure = new IOException("shared failure");
        FailingFlushAndCloseWriter out = new FailingFlushAndCloseWriter(sharedFailure, sharedFailure);
        BufferedWriter writer = new BufferedWriter(out);

        writer.write("data");
        IOException thrown = assertThrows(IOException.class, writer::close);

        assertSame(sharedFailure, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertTrue(out.closed);
    }

    @Test
    public void testDummyWriter_close() {
        BufferedWriter.DummyWriter dw = new BufferedWriter.DummyWriter();
        assertThrows(UnsupportedOperationException.class, () -> dw.close());
    }

    @Test
    public void testToString_Empty() {
        BufferedWriter writer = new BufferedWriter();
        assertEquals("", writer.toString());
    }

    // === toString() ===

    @Test
    public void testToString() throws IOException {
        BufferedWriter writer = new BufferedWriter();
        writer.write("Hello ");
        writer.write("World");
        assertEquals("Hello World", writer.toString());
    }

    @Test
    public void testToString_WithExternalWriter() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedWriter writer = new BufferedWriter(sw);
        writer.write("test");
        String result = writer.toString();
        assertEquals("test", result);
    }

    private static final class FailingFlushAndCloseWriter extends Writer {
        private final IOException flushFailure;
        private final IOException closeFailure;
        private boolean closed;

        FailingFlushAndCloseWriter(final IOException flushFailure, final IOException closeFailure) {
            this.flushFailure = flushFailure;
            this.closeFailure = closeFailure;
        }

        @Override
        public void write(final char[] cbuf, final int off, final int len) throws IOException {
            // Accept buffered data so close() reaches the flush and close failures.
        }

        @Override
        public void flush() throws IOException {
            throw flushFailure;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            throw closeFailure;
        }
    }

    // === Class structure ===

    @Test
    public void testClassStructure() {
        assertTrue(BufferedWriter.class.isSealed());
    }

    @Test
    public void testWriteCalendarUsesZonedIsoDefaultWithZoneId() throws Exception {
        BufferedWriter writer = new BufferedWriter();
        Calendar cal = Dates.createCalendar(1736917245123L, TimeZone.getTimeZone("Asia/Kolkata"));
        writer.write(cal);
        writer.write('|');
        writer.write((Calendar) null);
        assertEquals("2025-01-15T10:30:45.123+05:30[Asia/Kolkata]|null", writer.toString());
    }

    @Test
    public void testWriteXmlGregorianCalendarKeepsLexicalOffsetAndFraction() throws Exception {
        BufferedWriter writer = new BufferedWriter();
        writer.write(DatatypeFactory.newInstance().newXMLGregorianCalendar("2024-06-15T10:30:00Z"));
        writer.write('|');
        writer.write(DatatypeFactory.newInstance().newXMLGregorianCalendar("2024-06-15T10:30:00.123+09:00"));
        writer.write('|');
        writer.write((javax.xml.datatype.XMLGregorianCalendar) null);
        assertEquals("2024-06-15T10:30:00Z|2024-06-15T10:30:00.123+09:00|null", writer.toString());
    }

    private static String repeat2(final char c, final int n) {
        final char[] a = new char[n];
        java.util.Arrays.fill(a, c);
        return new String(a);
    }

    @Test
    public void testScalarBypassesNearlyFullBuffer() throws IOException {
        final StringWriter sw = new StringWriter();
        final BufferedWriter bw = new BufferedWriter(sw);
        final String filler = repeat2('a', Objectory.BUFFER_SIZE - 3);
        bw.write(filler);
        bw.write(Long.MIN_VALUE);
        bw.flush();
        assertEquals(filler + Long.MIN_VALUE, sw.toString());
        bw.close();
    }

    @Test
    public void testWriteCharFlushesFullBuffer() throws IOException {
        final StringWriter sw = new StringWriter();
        final BufferedWriter bw = new BufferedWriter(sw);
        final int n = Objectory.BUFFER_SIZE + 1;
        for (int i = 0; i < n; i++) {
            bw.write('x');
        }
        assertTrue(sw.toString().length() >= Objectory.BUFFER_SIZE);
        bw.flush();
        assertEquals(n, sw.toString().length());
        bw.close();
    }

    @Test
    public void testWriteNonNullString() throws IOException {
        final BufferedWriter bw = new BufferedWriter();
        bw.writeNonNull("hello");
        assertEquals("hello", bw.toString());
        bw.close();
    }

    @Test
    public void testCloseFailureFromUnderlyingClose() {
        final StringWriter target = new StringWriter() {
            @Override
            public void close() throws IOException {
                throw new IOException("close failed");
            }
        };
        final BufferedWriter bw = new BufferedWriter(target);
        final IOException e = assertThrows(IOException.class, bw::close);
        assertEquals("close failed", e.getMessage());
    }

    @Test
    public void testCloseRuntimeFailureFromFlush() throws IOException {
        final IllegalStateException failure = new IllegalStateException("flush failed");
        final StringWriter target = new StringWriter() {
            @Override
            public void flush() {
                throw failure;
            }
        };
        final BufferedWriter bw = new BufferedWriter(target);
        bw.write("abc");
        assertSame(failure, assertThrows(IllegalStateException.class, bw::close));
    }

    @Test
    public void testCloseErrorFromFlush() throws IOException {
        final AssertionError failure = new AssertionError("flush error");
        final StringWriter target = new StringWriter() {
            @Override
            public void flush() {
                throw failure;
            }
        };
        final BufferedWriter bw = new BufferedWriter(target);
        bw.write("abc");
        assertSame(failure, assertThrows(AssertionError.class, bw::close));
    }

    @Test
    public void testToStringWrapsFlushFailure() throws IOException {
        final java.io.Writer target = new java.io.Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) {
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("flush io");
            }

            @Override
            public void close() {
            }
        };
        final BufferedWriter bw = new BufferedWriter(target);
        final UncheckedIOException e = assertThrows(UncheckedIOException.class, bw::toString);
        assertEquals("flush io", e.getCause().getMessage());
    }

    @Test
    public void testReinitWithNullWriterThrowsNpeAndPreservesState() throws IOException {
        final BufferedWriter bw = new BufferedWriter();
        bw.write("keep");
        assertThrows(NullPointerException.class, () -> bw.reinit((Writer) null));
        assertEquals("keep", bw.toString());
    }

    @Test
    public void testReinitWithWriterRecyclesFlushBuffer() throws IOException {
        final StringWriter sw1 = new StringWriter();
        final BufferedWriter bw = new BufferedWriter(sw1);
        bw.write('a');
        assertTrue(bw._cbuf != null);
        bw.flushBufferToDestination();

        final StringWriter sw2 = new StringWriter();
        bw.reinit(sw2);
        assertTrue(bw._cbuf == null);
        bw.write("b");
        bw.flush();
        assertEquals("a", sw1.toString());
        assertEquals("b", sw2.toString());
        bw.close();
    }

    @Test
    public void testResetMarksWriterClosedAndCloseIsNoOp() throws IOException {
        final StringWriter sw = new StringWriter();
        final BufferedWriter bw = new BufferedWriter(sw);
        bw.write("hello");
        bw.flushBufferToDestination();
        bw._reset();

        assertDoesNotThrow(bw::close);
        assertThrows(IOException.class, () -> bw.write("x"));
        assertThrows(IOException.class, bw::flush);
        assertThrows(UncheckedIOException.class, bw::toString);
    }

    @Test
    public void testWriteEmptyCharArrayDoesNotAllocateFlushBufferOrDirtyDestination() throws IOException {
        final int[] flushes = { 0 };
        final StringWriter sw = new StringWriter() {
            @Override
            public void flush() {
                flushes[0]++;
            }
        };
        final BufferedWriter bw = new BufferedWriter(sw);
        bw.write(new char[0]);
        assertTrue(bw._cbuf == null);
        bw.flushBufferToDestination();
        assertEquals(0, flushes[0]);
        bw.close();
    }

    @Test
    public void testAppendStringAndStringBuilderAndNullRanges() throws IOException {
        final BufferedWriter bw = new BufferedWriter();
        bw.append((CharSequence) null, 1, 3);
        bw.append("|");
        bw.append("Hello World", 6, 11);
        bw.append("|");
        final StringBuilder sb = new StringBuilder("abcdef");
        bw.append(sb);
        bw.append("|");
        bw.append(sb, 2, 5);
        bw.append(sb, 2, 2);
        assertEquals("ul|World|abcdef|cde", bw.toString());

        assertThrows(IndexOutOfBoundsException.class, () -> bw.append((CharSequence) null, 0, 5));
        assertThrows(IndexOutOfBoundsException.class, () -> bw.append("abc", 2, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> bw.append(sb, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> bw.append(sb, 0, 10));

        final StringWriter sw = new StringWriter();
        try (BufferedWriter ext = new BufferedWriter(sw)) {
            ext.append(new StringBuilder("small"));
            final StringBuilder huge = new StringBuilder(Objectory.BUFFER_SIZE + 10);
            for (int i = 0; i < Objectory.BUFFER_SIZE + 10; i++) {
                huge.append('Q');
            }
            ext.append(huge, 0, huge.length());
            ext.flush();
            assertEquals(5 + huge.length(), sw.toString().length());
            assertTrue(sw.toString().startsWith("smallQ"));
        }
    }

    @Test
    public void testExpandCapacityNegativeThrowsOutOfMemoryError() {
        final BufferedWriter bw = new BufferedWriter();
        assertThrows(OutOfMemoryError.class, () -> bw.expandCapacity(-1));
    }
}
