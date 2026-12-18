package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.Writer;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.CharBuffer;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.NClob;
import java.sql.Ref;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Struct;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.ImmutableSet;
import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Timed;
import com.landawn.abacus.util.Triple;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;

public class UtilsTest extends TestBase {

    @Test
    public void wrappersRejectMissingDestinationsBeforeInvokingElementWriters() {
        final Type<String> element = new StringType() {
            @Override
            public void appendTo(final Appendable out, final String value) {
                throw new AssertionError("Element append must not run");
            }

            @Override
            public void serializeTo(final CharacterWriter out, final String value, final JsonXmlSerConfig<?> config) {
                throw new AssertionError("Element serialization must not run");
            }
        };

        assertRequiresDestination(new OptionalType<>(element), Optional.of("x"));
        assertRequiresDestination(new JdkOptionalType<>(element), java.util.Optional.of("x"));
        assertRequiresDestination(new NullableType<>(element), Nullable.of("x"));
        assertRequiresDestination(new HolderType<>(element), Holder.of("x"));
    }

    private static <T> void assertRequiresDestination(final Type<T> type, final T value) {
        assertThrows(NullPointerException.class, () -> type.appendTo(null, value));
        assertThrows(NullPointerException.class, () -> type.serializeTo(null, value, null));
        assertThrows(NullPointerException.class, () -> type.serializeTo(null, null, null));
    }

    @Test
    public void nullableRejectsMissingWriterBeforeCheckingXmlPresence() {
        final Type<Nullable<String>> type = Type.of("Nullable<String>");
        assertThrows(NullPointerException.class, () -> type.serializeTo(null, Nullable.of(null), XmlSerConfig.create()));
    }

    @Test
    public void ordinaryConversionsDoNotInitializeTheParsers() throws Exception {
        // A fresh loader makes the assertion independent of the order of other parser tests.
        final URL root = Utils.class.getProtectionDomain().getCodeSource().getLocation();
        final URL types = Type.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader isolated = new URLClassLoader(new URL[] { root, types }, ClassLoader.getPlatformClassLoader()) {
            @Override
            protected Class<?> findClass(final String name) throws ClassNotFoundException {
                if (name.equals("com.landawn.abacus.parser.ParserFactory")) {
                    throw new AssertionError("Scalar conversions must not initialize the parser factory");
                }
                return super.findClass(name);
            }
        }) {
            final Class<?> utils = Class.forName(Utils.class.getName(), true, isolated);
            assertSame(isolated, utils.getClassLoader());
            final var convert = utils.getDeclaredMethod("toTimestamp", long.class);
            convert.setAccessible(true);
            assertEquals(new java.sql.Timestamp(42L), convert.invoke(null, 42L));
        }
    }

    @Test
    public void unsupportedStreamConversionsLeaveJdbcValuesUntouched() throws SQLException {
        final SQLXML xml = mock(SQLXML.class);
        final Array array = mock(Array.class);
        final Struct struct = mock(Struct.class);
        final Ref ref = mock(Ref.class);
        when(xml.getString()).thenReturn("<data/>");
        when(array.getArray()).thenReturn(new int[] { 1 });
        when(struct.getAttributes()).thenReturn(new Object[] { 2 });
        when(ref.getObject()).thenReturn("value");

        for (final Object value : List.of(xml, array, struct, ref)) {
            assertThrows(UnsupportedOperationException.class, () -> Type.of(FileReader.class).valueOf(value));
            assertThrows(UnsupportedOperationException.class, () -> Type.of(FileInputStream.class).valueOf(value));
        }
        verifyNoInteractions(xml, array, struct, ref);
    }

    @Test
    public void characterLocatorConversionsKeepTheReadFailureWhenReleaseAlsoFails() throws SQLException {
        final List<Function<NClob, String>> readers = List.of(Type.of(Clob.class)::stringOf, Type.of(NClob.class)::stringOf, Type.of(String.class)::valueOf);
        for (final Function<NClob, String> reader : readers) {
            final NClob lob = mock(NClob.class);
            final SQLException readFailure = new SQLException("read");
            final SQLException freeFailure = new SQLException("free");
            when(lob.length()).thenReturn(1L);
            when(lob.getSubString(1, 1)).thenThrow(readFailure);
            doThrow(freeFailure).when(lob).free();

            final UncheckedSQLException failure = assertThrows(UncheckedSQLException.class, () -> reader.apply(lob));
            assertSame(readFailure, failure.getCause());
            assertEquals(1, failure.getSuppressed().length);
            assertSame(freeFailure, failure.getSuppressed()[0].getCause());
            verify(lob).free();
        }
    }

    @Test
    public void primitiveCopiesFreeTheLocatorOnceWhenBothOperationsThrowTheSameFailure() throws Exception {
        final IllegalStateException failure = new IllegalStateException("driver");
        final Blob blob = mock(Blob.class);
        when(blob.length()).thenThrow(failure);
        doThrow(failure).when(blob).free();

        assertSame(failure, assertThrows(IllegalStateException.class, () -> Type.of(byte[].class).valueOf(blob)));
        assertEquals(0, failure.getSuppressed().length);
        verify(blob).free();

        final Clob clob = mock(Clob.class);
        when(clob.length()).thenThrow(failure);
        doThrow(failure).when(clob).free();

        assertSame(failure, assertThrows(IllegalStateException.class, () -> Type.of(char[].class).valueOf(clob)));
        assertEquals(0, failure.getSuppressed().length);
        verify(clob).free();
    }

    @Test
    public void testOpenBinaryStreamPreservesUncheckedFreeFailure() throws Exception {
        final Blob blob = mock(Blob.class);
        final RuntimeException freeFailure = new IllegalStateException("free");
        when(blob.getBinaryStream()).thenReturn(new ByteArrayInputStream(new byte[0]));
        doThrow(freeFailure).when(blob).free();

        final InputStream stream = Utils.openBinaryStream(blob);

        assertSame(freeFailure, assertThrows(IllegalStateException.class, stream::close));
    }

    @Test
    public void testOpenCharacterStreamPreservesErrorFromFree() throws Exception {
        final Clob clob = mock(Clob.class);
        final AssertionError freeFailure = new AssertionError("free");
        when(clob.getCharacterStream()).thenReturn(new StringReader("value"));
        doThrow(freeFailure).when(clob).free();

        final Reader reader = Utils.openCharacterStream(clob);

        assertSame(freeFailure, assertThrows(AssertionError.class, reader::close));
    }

    @Test
    public void copyingALocatorKeepsTheReadErrorWhenFreeRepeatsIt() throws Exception {
        final Blob blob = mock(Blob.class);
        final IllegalStateException read = new IllegalStateException("read");
        final IOException close = new IOException("close");
        when(blob.getBinaryStream()).thenReturn(new InputStream() {
            @Override
            public int read() {
                throw read;
            }

            @Override
            public void close() throws IOException {
                throw close;
            }
        });
        doThrow(read).when(blob).free();

        assertSame(read, assertThrows(IllegalStateException.class, () -> Type.of(ByteArrayInputStream.class).valueOf(blob)));
        assertEquals(List.of(close), List.of(read.getSuppressed()));
        assertEquals(0, close.getSuppressed().length);
        verify(blob).free();
    }

    @Test
    public void ownedReaderForwardsCursorOperationsUntilClosed() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.getCharacterStream()).thenReturn(new StringReader("abcde"));
        final Reader reader = Utils.openCharacterStream(clob);

        try (reader) {
            assertTrue(reader.markSupported());
            assertEquals('a', reader.read());
            reader.mark(4);
            assertEquals(3, reader.skip(3));
            assertEquals(-2, reader.skip(-2));
            assertEquals('c', reader.read());
            reader.reset();
            assertEquals('b', reader.read());
        }

        assertFalse(reader.markSupported());
        assertThrows(IOException.class, reader::reset);
        verify(clob).free();
    }

    @Test
    public void closedLobStreamsRejectDataEvenWhenTheDriverIgnoresClose() throws Exception {
        final Blob blob = mock(Blob.class);
        final Clob clob = mock(Clob.class);
        when(blob.getBinaryStream()).thenReturn(new ByteArrayInputStream(new byte[] { 1, 2 }));
        when(clob.getAsciiStream()).thenReturn(new ByteArrayInputStream(new byte[] { 1, 2 }));

        for (final InputStream stream : List.of(Utils.openBinaryStream(blob), Utils.openAsciiStream(clob))) {
            assertTrue(stream.markSupported());
            stream.mark(1);
            assertEquals(1, stream.read());
            stream.reset();
            assertEquals(1, stream.read());
            stream.close();
            stream.close();

            assertFalse(stream.markSupported());
            assertThrows(IOException.class, stream::reset);
            assertThrows(IOException.class, stream::available);
            assertThrows(IOException.class, () -> stream.skip(1));
            assertThrows(IOException.class, stream::read);
            assertThrows(IOException.class, () -> stream.read(new byte[1]));
            assertThrows(IOException.class, stream::readAllBytes);
            assertThrows(IOException.class, () -> stream.transferTo(OutputStream.nullOutputStream()));
        }
        verify(blob).free();
        verify(clob).free();
    }

    @Test
    public void failedLobCloseIsTerminalEvenWhenTheDriverRepeatsTheSameFailure() throws Exception {
        final NClob clob = mock(NClob.class);
        final Reader source = mock(Reader.class);
        final IOException readFailure = new IOException("read");
        final RuntimeException failure = new IllegalStateException("close");
        when(clob.getCharacterStream()).thenReturn(source);
        when(source.read()).thenThrow(readFailure).thenReturn(42);
        doThrow(failure).when(source).close();
        doThrow(failure).when(clob).free();

        final Reader reader = Utils.openCharacterStream(clob);
        assertSame(readFailure, assertThrows(IOException.class, reader::read));
        assertEquals(42, reader.read());
        assertSame(failure, assertThrows(IllegalStateException.class, reader::close));
        assertEquals(0, failure.getSuppressed().length);
        reader.close();

        assertThrows(IOException.class, reader::read);
        assertThrows(IOException.class, () -> reader.read(new char[1]));
        assertThrows(IOException.class, () -> reader.read(CharBuffer.allocate(1)));
        assertThrows(IOException.class, () -> reader.transferTo(Writer.nullWriter()));
        assertThrows(IOException.class, () -> reader.skip(1));
        assertThrows(IOException.class, reader::ready);
        assertThrows(IOException.class, () -> reader.mark(1));
        assertThrows(IOException.class, reader::reset);
        verify(source).close();
        verify(clob).free();
    }

    @Test
    public void closingLobReaderDetachesItBeforeCallingTheDriver() throws Exception {
        final Clob clob = mock(Clob.class);
        final Reader source = mock(Reader.class);
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        when(clob.getCharacterStream()).thenReturn(source);
        when(source.read()).thenAnswer(ignored -> {
            reading.countDown();
            assertTrue(released.await(10, TimeUnit.SECONDS));
            return 42;
        });
        final Reader reader = Utils.openCharacterStream(clob);
        doAnswer(ignored -> {
            // Simulate a driver that wakes a blocked read and calls back into the owner.
            released.countDown();
            assertThrows(IOException.class, reader::read);
            reader.close();
            return null;
        }).when(source).close();

        final FutureTask<Integer> pending = new FutureTask<>(reader::read);
        Thread.startVirtualThread(pending);
        try {
            assertTrue(reading.await(10, TimeUnit.SECONDS));
            reader.close();
            assertEquals(42, pending.get(10, TimeUnit.SECONDS));
            assertThrows(IOException.class, reader::read);
            verify(source).close();
            verify(clob).free();
        } finally {
            released.countDown();
        }
    }

    static final class FailingWriter extends Writer {
        private final boolean checked;

        FailingWriter(final boolean checked) {
            this.checked = checked;
        }

        @Override
        public void write(final char[] cbuf, final int off, final int len) throws IOException {
            if (checked) {
                throw new IOException("io");
            }
            throw new IllegalStateException("rt");
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    private static BufferedWriter dirtyWriter(final boolean checked) throws IOException {
        final BufferedWriter bw = Objectory.createBufferedWriter(new FailingWriter(checked));
        bw.write("abc");
        return bw;
    }

    @Test
    public void testRecycleCheckedFailureWithoutPrimary() throws Exception {
        final IOException e = assertThrows(IOException.class, () -> Utils.recycle(dirtyWriter(true), null));
        assertEquals("io", e.getMessage());
    }

    @Test
    public void testRecycleCheckedFailureSuppressedOnPrimary() throws Exception {
        final RuntimeException primary = new RuntimeException("primary");
        Utils.recycle(dirtyWriter(true), primary);
        assertEquals(1, primary.getSuppressed().length);
        assertEquals("io", primary.getSuppressed()[0].getMessage());
    }

    @Test
    public void testRecycleRuntimeFailure() throws Exception {
        final IllegalStateException e = assertThrows(IllegalStateException.class, () -> Utils.recycle(dirtyWriter(false), null));
        assertEquals("rt", e.getMessage());

        final RuntimeException primary = new RuntimeException("primary");
        Utils.recycle(dirtyWriter(false), primary);
        assertEquals(1, primary.getSuppressed().length);
        assertEquals("rt", primary.getSuppressed()[0].getMessage());
    }

    @Test
    public void testNullLobStreamsFreeTheLob() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.getAsciiStream()).thenReturn(null);
        assertNull(Utils.openAsciiStream(clob));
        verify(clob).free();

        final Blob blob = mock(Blob.class);
        final SQLException failure = new SQLException("x");
        when(blob.getBinaryStream()).thenThrow(failure);
        final SQLException thrown = assertThrows(SQLException.class, () -> Utils.openBinaryStream(blob));
        assertSame(failure, thrown);
        verify(blob).free();

        final Blob failingFree = mock(Blob.class);
        when(failingFree.getBinaryStream()).thenThrow(new SQLException("y"));
        doThrow(new SQLException("free")).when(failingFree).free();
        final SQLException thrown2 = assertThrows(SQLException.class, () -> Utils.openBinaryStream(failingFree));
        assertEquals("free", thrown2.getSuppressed()[0].getMessage());
    }

    @Test
    public void tupleStringUsesDeclaredHandlersAndReleasesPartialOutputOnFailure() {
        final IOException cause = new IOException("slot");
        final Type<Pair<String, String>> failing = new PairType<>("String", "String") {
            @Override
            public void serializeTo(final CharacterWriter writer, final Pair<String, String> value, final JsonXmlSerConfig<?> config) throws IOException {
                writer.write("partial");
                throw cause;
            }
        };

        assertNull(failing.stringOf(null));
        assertSame(cause, assertThrows(UncheckedIOException.class, () -> failing.stringOf(Pair.of("a", "b"))).getCause());
        final Type<Timed<Boolean>> timed = Type.of("Timed<BooleanInt>");
        assertEquals("[7, \"1\"]", timed.stringOf(Timed.of(true, 7)));
    }

    @Test
    public void testParseTupleElementsArityZero() {
        assertSame(N.EMPTY_OBJECT_ARRAY, Utils.parseTupleElements("[]", "Tuple0", List.of()));
        assertSame(N.EMPTY_OBJECT_ARRAY, Utils.parseTupleElements("  [   ]  ", "Tuple0", List.of()));

        assertThrows(IllegalArgumentException.class, () -> Utils.parseTupleElements("[1]", "Tuple0", List.of()));
        assertThrows(IllegalArgumentException.class, () -> Utils.parseTupleElements("[null]", "Tuple0", List.of()));
    }

    @Test
    public void testParseTupleElementsNonPooledSlotTypeFallback() {
        // PasswordType("MD5") has name "Password", which differs from the pooled SHA-256 PasswordType instance.
        final PasswordType md5PasswordType = new PasswordType("MD5");
        assertArrayEquals(new Object[] { "secret" }, Utils.parseTupleElements("[\"secret\"]", "Tuple1", List.of(md5PasswordType)));

        // A custom slot may have no registry entry at all.
        final Type<String> customSlotType = new AbstractType<>("UnpooledTupleSlot_" + System.nanoTime()) {
            @Override
            public Class<String> javaType() {
                return String.class;
            }

            @Override
            public String stringOf(final String x) {
                return x;
            }

            @Override
            public String valueOf(final String str) {
                return str == null ? null : "decoded:" + str;
            }
        };

        assertArrayEquals(new Object[] { "decoded:abc" }, Utils.parseTupleElements("[\"abc\"]", "Tuple1", List.of(customSlotType)));
    }

    @Test
    public void containerAppendsCheckPrintWritersAtTheirExistingFlushPoint() throws IOException {
        checkContainerAppend("Pair<String,Integer>", Pair.of("v", 1));
        checkContainerAppend("Triple<String,Integer,String>", Triple.of("v", 1, "z"));
        checkContainerAppend("Tuple2<String,Integer>", Tuple.of("v", 1));
        checkContainerAppend("Timed<String>", Timed.of("v", 1));
        checkContainerAppend("Indexed<String>", Indexed.of("v", 1));
        checkContainerAppend("String[]", new String[] { "a", "b" });
        checkContainerAppend("List<String>", List.of("a", "b"));
        checkContainerAppend("Map<String,Integer>", Map.of("a", 1));
        checkContainerAppend("ImmutableList<String>", ImmutableList.of("a", "b"));
        checkContainerAppend("ImmutableSet<String>", ImmutableSet.of("a", "b"));
        checkContainerAppend("ImmutableMap<String,Integer>", ImmutableMap.of("a", 1));
        checkContainerAppend("Map.Entry<String,Integer>", Map.entry("a", 1));
        checkContainerAppend("Map.ImmutableEntry<String,Integer>", new java.util.AbstractMap.SimpleImmutableEntry<>("a", 1));
    }

    private static void checkContainerAppend(final String name, final Object value) throws IOException {
        final class Destination extends Writer {
            final StringBuilder content = new StringBuilder();
            boolean fail;
            boolean closed;
            int flushes;

            @Override
            public void write(final char[] chars, final int offset, final int length) throws IOException {
                if (fail) {
                    throw new IOException("write failure");
                }
                content.append(chars, offset, length);
            }

            @Override
            public void flush() {
                flushes++;
            }

            @Override
            public void close() {
                closed = true;
            }
        }

        final Type<Object> type = Type.of(name);
        final StringBuilder expected = new StringBuilder();
        type.appendTo(expected, value);

        final Destination destination = new Destination();
        final PrintWriter print = new PrintWriter(destination);
        type.appendTo(print, value);
        assertEquals(expected.toString(), destination.content.toString(), name);
        assertEquals(1, destination.flushes, name);

        final BufferedWriter callerBuffer = new BufferedWriter(print);
        type.appendTo(callerBuffer, value);
        assertEquals(1, destination.flushes, name);
        callerBuffer.flush();
        assertEquals(2, destination.flushes, name);
        assertEquals(expected.toString().repeat(2), destination.content.toString(), name);

        destination.fail = true;
        assertThrows(IOException.class, () -> type.appendTo(print, value), name);
        assertEquals(3, destination.flushes, name);

        // A direct PrintWriter keeps its error flag until the caller clears it.
        destination.fail = false;
        assertThrows(IOException.class, () -> type.appendTo(print, value), name);
        assertEquals(4, destination.flushes, name);
        assertFalse(destination.closed, name);
    }

    @Test
    public void tupleSlotsRejectMissingValuesAfterUnescaping() {
        final Type<Pair<Integer, String>> pair = Type.of("Pair<Integer,String>");
        for (final String token : List.of("\\n", "\\u0000", "\0")) {
            assertThrows(ParsingException.class, () -> pair.valueOf("[1," + token + "]"));
        }
        assertEquals(Pair.of(1, "\n"), pair.valueOf("[1,\"\\n\"]"));
    }

    @Test
    public void tupleSlotsDoNotLookUpOrPublishSyntheticListTypes() {
        final String alias = "NamedTupleSlot_" + System.nanoTime();
        final String listName = "List<" + alias + ">";
        TypeFactory.registerType(alias, String.class, value -> value, value -> "decoded:" + value);
        final Type<Pair<String, Integer>> pair = Type.of("Pair<" + alias + ", Integer>");

        assertEquals(Pair.of("decoded:a,b", 3), pair.valueOf("[\u2003\"a,b\"\u2003, 3]"));
        assertNull(TypeFactory.getTypeIfPresent(listName));

        // A separately registered handler may own this name and return an unrelated type.
        TypeFactory.registerType(listName, String.class, value -> value, value -> "unrelated");
        assertEquals(Pair.of("decoded:b\nc", 7), pair.valueOf("['b\\nc', 7]"));
        assertEquals(Pair.of(null, 9), pair.valueOf("[null,9]"));
    }

    @Test
    public void testWriteStringContentCharArrayNullDelegatesToWriter() throws IOException {
        final BufferedJsonWriter mockWriter = mock(BufferedJsonWriter.class);
        Utils.writeStringContent(mockWriter, (char[]) null, 1, 2, '\'');
        verify(mockWriter).writeCharacter((char[]) null, 1, 2);

        final BufferedJsonWriter realWriter = Objectory.createBufferedJsonWriter();
        try {
            assertThrows(NullPointerException.class, () -> Utils.writeStringContent(realWriter, (char[]) null, 0, 0, '\''));

            final char[] chars = "x'y'z".toCharArray();
            Utils.writeStringContent(realWriter, chars, 1, 3, '\'');
            assertEquals("\\'y\\'", realWriter.toString());
        } finally {
            Objectory.recycle(realWriter);
        }
    }
}
