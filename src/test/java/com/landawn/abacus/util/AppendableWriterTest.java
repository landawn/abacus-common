package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Flushable;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;

public class AppendableWriterTest extends TestBase {

    @Test
    public void testStringSlicesUseWrappedWriterDirectly() throws IOException {
        final String source = "prefix body suffix";
        final StringWriter target = new StringWriter() {
            @Override
            public void write(final String value, final int offset, final int length) {
                if (!"null".equals(value)) {
                    assertSame(source, value);
                }
                super.write(value, offset, length);
            }

            @Override
            public StringWriter append(final CharSequence sequence, final int start, final int end) {
                throw new AssertionError("Use write(String, int, int) for a Writer target");
            }
        };

        try (AppendableWriter writer = new AppendableWriter(target)) {
            writer.write(source, 7, 4);
            writer.write((String) null, 1, 2);
        }
        assertEquals("bodyul", target.toString());
    }

    private static final class FailingCloseAppendable implements Appendable, AutoCloseable {
        private final IOException failure;

        private FailingCloseAppendable(IOException failure) {
            this.failure = failure;
        }

        @Override
        public Appendable append(CharSequence csq) {
            return this;
        }

        @Override
        public Appendable append(CharSequence csq, int start, int end) {
            return this;
        }

        @Override
        public Appendable append(char c) {
            return this;
        }

        @Override
        public void close() throws IOException {
            throw failure;
        }
    }

    @Test
    public void testConstructorWithValidAppendable() {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        assertEquals("", writer.toString());
    }

    @Test
    public void testConstructorWithNullAppendable() {
        assertThrows(IllegalArgumentException.class, () -> {
            new AppendableWriter(null);
        });
    }

    @Test
    public void testChainedOperations() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.append("Hello").append(' ').append("World");
            assertEquals("Hello World", sb.toString());
        }
    }

    @Test
    public void testMixedWrites() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("Hello");
            writer.write(' ');
            writer.append("World");
            writer.write('!');
            assertEquals("Hello World!", sb.toString());
        }
    }

    @Test
    public void testWithStringBuffer() throws IOException {
        StringBuffer sb = new StringBuffer();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("Hello");
            writer.append(" World");
            assertEquals("Hello World", sb.toString());
        }
    }

    @Test
    public void testAppendChar() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.append('A');
            writer.append('B');
            writer.append('C');
            assertEquals("ABC", sb.toString());
        }
    }

    @Test
    public void testAppendChar_ReturnsSelf() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            Writer result = writer.append('A');
            assertSame(writer, result);
        }
    }

    @Test
    public void testAppendChar_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.append('A'));
    }

    @Test
    public void testAppendCharSequence() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.append("Hello");
            writer.append(" ");
            writer.append("World");
            assertEquals("Hello World", sb.toString());
        }
    }

    @Test
    public void testAppendCharSequenceNull() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.append((CharSequence) null);
            assertEquals("null", sb.toString());
        }
    }

    @Test
    public void testAppendCharSequence_ReturnsSelf() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            Writer result = writer.append("Hello");
            assertSame(writer, result);
        }
    }

    @Test
    public void testAppendCharSequence_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.append("test"));
    }

    @Test
    public void testAppendCharSequenceSubsequence() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.append("Hello World", 0, 5);
            assertEquals("Hello", sb.toString());
        }
    }

    @Test
    public void testAppendCharSequenceSubsequenceMiddle() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.append("Hello World", 6, 11);
            assertEquals("World", sb.toString());
        }
    }

    @Test
    public void testAppendCharSequenceSubsequenceEmpty() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.append("Hello", 0, 0);
            assertEquals("", sb.toString());
        }
    }

    @Test
    public void testAppendCharSequenceSubsequence_ReturnsSelf() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            Writer result = writer.append("Hello", 0, 5);
            assertSame(writer, result);
        }
    }

    @Test
    public void testAppendCharSequenceSubsequence_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.append("Hello", 0, 3));
    }

    @Test
    public void testAppendAfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();

        assertThrows(IOException.class, () -> {
            writer.append('A');
        });
    }

    @Test
    public void testAppendSubsequence() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.append("Hello World", 0, 5);
        Assertions.assertEquals("Hello", sb.toString());
    }

    @Test
    public void testWriteInt() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write(65);
            writer.write(66);
            writer.write(67);
            assertEquals("ABC", sb.toString());
        }
    }

    @Test
    public void testWriteInt_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.write(65));
    }

    @Test
    public void testWriteCharArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            char[] chars = { 'H', 'e', 'l', 'l', 'o' };
            writer.write(chars);
            assertEquals("Hello", sb.toString());
        }
    }

    @Test
    public void testWriteCharArrayEmpty() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            char[] chars = {};
            writer.write(chars);
            assertEquals("", sb.toString());
        }
    }

    @Test
    public void testWriteCharArray_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.write(new char[] { 'A' }));
    }

    @Test
    public void testWriteCharArrayWithOffsetAndLength() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            char[] chars = { 'H', 'e', 'l', 'l', 'o', ' ', 'W', 'o', 'r', 'l', 'd' };
            writer.write(chars, 6, 5);
            assertEquals("World", sb.toString());
        }
    }

    @Test
    public void testWriteCharArrayFullRange() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            char[] chars = { 'T', 'e', 's', 't' };
            writer.write(chars, 0, 4);
            assertEquals("Test", sb.toString());
        }
    }

    @Test
    public void testWriteCharArrayZeroLength() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            char[] chars = { 'T', 'e', 's', 't' };
            writer.write(chars, 0, 0);
            assertEquals("", sb.toString());
        }
    }

    @Test
    public void testWriteCharArrayWithOffsetAndLength_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.write(new char[] { 'A', 'B' }, 0, 1));
    }

    @Test
    public void testWriteString() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("Hello, World!");
            assertEquals("Hello, World!", sb.toString());
        }
    }

    @Test
    public void testWriteStringEmpty() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("");
            assertEquals("", sb.toString());
        }
    }

    @Test
    public void testWriteString_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.write("Test"));
    }

    @Test
    public void testWriteStringWithOffsetAndLength() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("Hello, World!", 7, 5);
            assertEquals("World", sb.toString());
        }
    }

    @Test
    public void testWriteStringSubstring() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("Testing", 0, 4);
            assertEquals("Test", sb.toString());
        }
    }

    @Test
    public void testWriteStringWithOffsetAndLength_AfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();
        assertThrows(IOException.class, () -> writer.write("Hello", 0, 3));
    }

    @Test
    public void testWriteAfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();

        assertThrows(IOException.class, () -> {
            writer.write("Test");
        });
    }

    @Test
    public void testWriteUnicodeCharacters() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("Hello \u4E16\u754C");
            writer.write('!');
            assertTrue(sb.toString().contains("\u4E16\u754C"));
        }
    }

    @Test
    public void testWriteSpecialCharacters() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("\n\t\r");
            assertEquals("\n\t\r", sb.toString());
        }
    }

    @Test
    public void testWriteLargeData() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            StringBuilder largeData = new StringBuilder();
            for (int i = 0; i < 1000; i++) {
                largeData.append("Line ").append(i).append("\n");
            }
            writer.write(largeData.toString());
            assertEquals(largeData.toString(), sb.toString());
        }
    }

    @Test
    public void testWriteCharArrayPortion() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        char[] chars = { 'H', 'e', 'l', 'l', 'o', ' ', 'W', 'o', 'r', 'l', 'd' };
        writer.write(chars, 6, 5);
        Assertions.assertEquals("World", sb.toString());
    }

    @Test
    public void testWriteStringPortion() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.write("Hello World", 6, 5);
        Assertions.assertEquals("World", sb.toString());
    }

    @Test
    public void testFlush() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write("Test");
            writer.flush();
            assertEquals("Test", sb.toString());
        }
    }

    @Test
    public void testFlushWithFlushable() throws IOException {
        StringWriter sw = new StringWriter();
        AppendableWriter writer = new AppendableWriter(sw);
        writer.write("Test");
        writer.flush();
        Assertions.assertEquals("Test", sw.toString());
    }

    @Test
    public void testFlushWithNonFlushable() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.write("Test");
        writer.flush();
        Assertions.assertEquals("Test", sb.toString());
    }

    @Test
    public void testFlushAfterClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.close();

        assertThrows(IOException.class, () -> {
            writer.flush();
        });
    }

    @Test
    public void testClose() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.write("Test");
        writer.close();
        assertEquals("Test", sb.toString());
    }

    @Test
    public void testCloseIdempotent() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.write("Test");
        writer.close();
        writer.close();
        assertEquals("Test", sb.toString());
    }

    @Test
    public void testClosePropagatesIOExceptionFromUnderlyingAppendable() {
        IOException failure = new IOException("close failed");
        AppendableWriter writer = new AppendableWriter(new FailingCloseAppendable(failure));

        IOException thrown = assertThrows(IOException.class, writer::close);
        assertTrue(thrown == failure);
    }

    @Test
    public void testToString() throws IOException {
        StringBuilder sb = new StringBuilder("Initial");
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write(" Data");
            assertEquals("Initial Data", writer.toString());
        }
    }

    @Test
    public void testToStringEmpty() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            assertEquals("", writer.toString());
        }
    }

    private static final class FailingFlushAppendable implements Appendable, java.io.Flushable, AutoCloseable {
        boolean closed;
        private final IOException flushFailure;

        FailingFlushAppendable(IOException flushFailure) {
            this.flushFailure = flushFailure;
        }

        @Override
        public Appendable append(CharSequence csq) {
            return this;
        }

        @Override
        public Appendable append(CharSequence csq, int start, int end) {
            return this;
        }

        @Override
        public Appendable append(char c) {
            return this;
        }

        @Override
        public void flush() throws IOException {
            throw flushFailure;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FailingFlushAndCloseAppendable implements Appendable, java.io.Flushable, AutoCloseable {
        boolean closed;
        private final IOException flushFailure;
        private final IOException closeFailure;

        FailingFlushAndCloseAppendable(IOException flushFailure, IOException closeFailure) {
            this.flushFailure = flushFailure;
            this.closeFailure = closeFailure;
        }

        @Override
        public Appendable append(CharSequence csq) {
            return this;
        }

        @Override
        public Appendable append(CharSequence csq, int start, int end) {
            return this;
        }

        @Override
        public Appendable append(char c) {
            return this;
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

    @Test
    public void testCloseStillReleasesUnderlyingWhenFlushFails() {
        IOException flushFailure = new IOException("flush failed");
        FailingFlushAppendable underlying = new FailingFlushAppendable(flushFailure);
        AppendableWriter writer = new AppendableWriter(underlying);

        // The IOException from flush should propagate, but the underlying close
        // must still have been invoked and the writer state must be marked closed.
        IOException thrown = assertThrows(IOException.class, writer::close);
        assertSame(flushFailure, thrown);
        assertTrue(underlying.closed, "Underlying Appendable must be closed even when flush throws");

        // Subsequent close() should be a no-op (idempotent), not retry flush.
        Assertions.assertDoesNotThrow(writer::close);

        // Further writes must fail because the writer is closed.
        assertThrows(IOException.class, () -> writer.write("x"));
    }

    @Test
    public void testClosePreservesFlushFailureWhenUnderlyingCloseAlsoFails() {
        IOException flushFailure = new IOException("flush failed");
        IOException closeFailure = new IOException("close failed");
        FailingFlushAndCloseAppendable underlying = new FailingFlushAndCloseAppendable(flushFailure, closeFailure);
        AppendableWriter writer = new AppendableWriter(underlying);

        IOException thrown = assertThrows(IOException.class, writer::close);

        assertSame(flushFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(closeFailure, thrown.getSuppressed()[0]);
        assertTrue(underlying.closed, "Underlying Appendable must be closed even when flush throws");
        Assertions.assertDoesNotThrow(writer::close);
        assertThrows(IOException.class, () -> writer.write("x"));
    }

    @Test
    public void testCloseDoesNotSuppressFailureOnItself() {
        IOException sharedFailure = new IOException("shared failure");
        FailingFlushAndCloseAppendable underlying = new FailingFlushAndCloseAppendable(sharedFailure, sharedFailure);
        AppendableWriter writer = new AppendableWriter(underlying);

        IOException thrown = assertThrows(IOException.class, writer::close);

        assertSame(sharedFailure, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertTrue(underlying.closed);
    }

    @Test
    public void testAppendCharSequenceSubsequenceNull_EffectiveLengthIsFour() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.append((CharSequence) null, 0, 4);
        assertEquals("null", sb.toString());

        assertThrows(IndexOutOfBoundsException.class, () -> writer.append((CharSequence) null, 0, 5));
        assertEquals("null", sb.toString());
    }

    @Test
    public void testWriteStringWithOffsetAndLengthNull_EffectiveLengthIsFour() throws IOException {
        StringBuilder sb = new StringBuilder();
        AppendableWriter writer = new AppendableWriter(sb);
        writer.write((String) null, 2, 2);
        assertEquals("ll", sb.toString());

        assertThrows(IndexOutOfBoundsException.class, () -> writer.write((String) null, 0, 5));
        assertEquals("ll", sb.toString());
    }

    private static final class FlushFailingAppendable implements Appendable, Flushable, AutoCloseable {
        private final Throwable flushFailure;
        private final StringBuilder sb = new StringBuilder();
        private int flushes;
        private int closes;

        FlushFailingAppendable(final Throwable flushFailure) {
            this.flushFailure = flushFailure;
        }

        @Override
        public Appendable append(final CharSequence csq) {
            sb.append(csq);
            return this;
        }

        @Override
        public Appendable append(final CharSequence csq, final int start, final int end) {
            sb.append(csq, start, end);
            return this;
        }

        @Override
        public Appendable append(final char c) {
            sb.append(c);
            return this;
        }

        @Override
        public void flush() throws IOException {
            flushes++;
            if (flushFailure instanceof IOException e) {
                throw e;
            } else if (flushFailure instanceof RuntimeException e) {
                throw e;
            } else if (flushFailure instanceof Error e) {
                throw e;
            }
        }

        @Override
        public void close() throws Exception {
            closes++;
            if (flushFailure instanceof Exception e && !(e instanceof IOException) && !(e instanceof RuntimeException)) {
                throw e;
            }
        }
    }

    @Test
    public void testAppendableWriterCloseFlushesFlushableTarget() throws IOException {
        final FlushFailingAppendable target = new FlushFailingAppendable(null);
        final AppendableWriter writer = new AppendableWriter(target);
        writer.write("abc");
        writer.close();
        writer.close();
        assertEquals("abc", target.sb.toString());
        assertEquals(1, target.flushes);
        assertEquals(1, target.closes);
    }

    @Test
    public void testAppendableWriterCloseRethrowsRuntimeException() {
        final IllegalStateException failure = new IllegalStateException("flush");
        final FlushFailingAppendable target = new FlushFailingAppendable(failure);
        final AppendableWriter writer = new AppendableWriter(target);
        assertSame(failure, assertThrows(IllegalStateException.class, writer::close));
        assertEquals(1, target.closes);
    }

    @Test
    public void testAppendableWriterCloseRethrowsError() {
        final AssertionError failure = new AssertionError("flush");
        final AppendableWriter writer = new AppendableWriter(new FlushFailingAppendable(failure));
        assertSame(failure, assertThrows(AssertionError.class, writer::close));
    }

    @Test
    public void testAppendableWriterCloseWrapsCheckedException() {
        final Exception failure = new Exception("close");
        final AppendableWriter writer = new AppendableWriter(new FlushFailingAppendable(failure));
        final RuntimeException thrown = assertThrows(RuntimeException.class, writer::close);
        assertSame(failure, thrown.getCause());
    }

    @Test
    public void closePreservesCleanupFailuresOnDiscardedWrappers() throws IOException {
        final IOException failure = new IOException("write");
        final IOException cleanup = new IOException("cleanup");
        final InvocationTargetException wrapper = new InvocationTargetException(failure);
        wrapper.addSuppressed(cleanup);
        final FlushFailingAppendable target = new FlushFailingAppendable(wrapper);
        final AppendableWriter writer = new AppendableWriter(target);

        final UncheckedIOException thrown = assertThrows(UncheckedIOException.class, writer::close);
        assertSame(failure, thrown.getCause());
        Assertions.assertArrayEquals(new Throwable[] { cleanup }, thrown.getSuppressed());
        writer.close();
        assertEquals(1, target.closes);
    }

    @Test
    public void testWriteCharArrayAcrossAllTargetTypes() throws IOException {
        final char[] full = { 'H', 'e', 'l', 'l', 'o' };
        final char[] sub = { 'x', 'y', 'W', 'o', 'r', 'l', 'd', 'z' };

        final StringBuilder sb = new StringBuilder();
        try (AppendableWriter writer = new AppendableWriter(sb)) {
            writer.write(full);
            writer.write(sub, 2, 5);
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null));
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null, 0, 0));
        }
        assertEquals("HelloWorld", sb.toString());

        final StringBuffer sbuf = new StringBuffer();
        try (AppendableWriter writer = new AppendableWriter(sbuf)) {
            writer.write(full);
            writer.write(sub, 2, 5);
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null));
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null, 0, 0));
        }
        assertEquals("HelloWorld", sbuf.toString());

        final StringWriter jsw = new StringWriter();
        try (AppendableWriter writer = new AppendableWriter(jsw)) {
            writer.write(full);
            writer.write(sub, 2, 5);
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null));
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null, 0, 0));
        }
        assertEquals("HelloWorld", jsw.toString());

        final FlushFailingAppendable custom = new FlushFailingAppendable(null);
        try (AppendableWriter writer = new AppendableWriter(custom)) {
            writer.write(full);
            writer.write(sub, 2, 5);
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null));
            assertThrows(NullPointerException.class, () -> writer.write((char[]) null, 0, 0));
        }
        assertEquals("HelloWorld", custom.sb.toString());
    }

    @Test
    public void testBoundsAndOverflowValidationAcrossSubrangeMethods() throws IOException {
        // Use a custom no-op Appendable to verify AppendableWriter enforces bounds itself
        final Appendable lenientSink = new FailingCloseAppendable(new IOException("unused"));
        final AppendableWriter writer = new AppendableWriter(lenientSink);
        final char[] chars = { 'a', 'b', 'c', 'd', 'e' };

        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(chars, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(chars, 2, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(chars, 4, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(chars, 2, Integer.MAX_VALUE));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(chars, 6, 0));

        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("abcde", -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("abcde", 2, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("abcde", 4, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("abcde", 2, Integer.MAX_VALUE));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write((String) null, 2, Integer.MAX_VALUE));

        assertThrows(IndexOutOfBoundsException.class, () -> writer.append("abcde", -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append("abcde", 3, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append("abcde", 0, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append(null, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append(null, 0, 5));
    }

    @Test
    public void testCloseRestoresInterruptStatusWhenCloseThrowsInterruptedAfterFlushThrowsIOException() {
        final IOException flushBoom = new IOException("flush boom");
        final InterruptedException closeInterrupted = new InterruptedException("close interrupted");

        final class FailingFlushAndInterruptedClose implements Appendable, java.io.Flushable, AutoCloseable {
            @Override
            public Appendable append(final CharSequence csq) {
                return this;
            }

            @Override
            public Appendable append(final CharSequence csq, final int start, final int end) {
                return this;
            }

            @Override
            public Appendable append(final char c) {
                return this;
            }

            @Override
            public void flush() throws IOException {
                throw flushBoom;
            }

            @Override
            public void close() throws Exception {
                throw closeInterrupted;
            }
        }

        Thread.interrupted();
        try {
            final AppendableWriter writer = new AppendableWriter(new FailingFlushAndInterruptedClose());
            final IOException thrown = assertThrows(IOException.class, writer::close);
            assertSame(flushBoom, thrown);
            assertEquals(1, thrown.getSuppressed().length);
            assertSame(closeInterrupted, thrown.getSuppressed()[0]);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
