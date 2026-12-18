package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import javax.sql.rowset.serial.SerialClob;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.HBaseColumn;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.ShortList;

public class AbstractStringTypeTest extends TestBase {

    private Type<String> stringType;
    private CharacterWriter writer;
    private JsonXmlSerConfig<?> config;

    @BeforeEach
    public void setUp() {
        stringType = createType("String");
        writer = createCharacterWriter();
        config = mock(JsonXmlSerConfig.class);
    }

    @Test
    public void testClazz() {
        assertEquals(String.class, stringType.javaType());
    }

    @Test
    public void testIsString() {
        assertTrue(stringType.isString());
    }

    @Test
    public void testStringOf() {
        assertNull(stringType.stringOf(null));
        assertEquals("", stringType.stringOf(""));
        assertEquals("hello", stringType.stringOf("hello"));
        assertEquals("world", stringType.stringOf("world"));
        assertEquals("  spaces  ", stringType.stringOf("  spaces  "));
    }

    @Test
    public void testValueOfString() {
        assertNull(stringType.valueOf((String) null));
        assertEquals("", stringType.valueOf(""));
        assertEquals("hello", stringType.valueOf("hello"));
        assertEquals("world", stringType.valueOf("world"));
        assertEquals("  spaces  ", stringType.valueOf("  spaces  "));
    }

    @Test
    public void testValueOfCharArray() {
        assertNull(stringType.valueOf(null, 0, 0));
        assertEquals("", stringType.valueOf(new char[0], 0, 0));
        assertEquals("", stringType.valueOf(new char[] { 'a', 'b', 'c' }, 0, 0));

        char[] chars = "hello world".toCharArray();
        assertEquals("hello world", stringType.valueOf(chars, 0, 11));
        assertEquals("hello", stringType.valueOf(chars, 0, 5));
        assertEquals("world", stringType.valueOf(chars, 6, 5));
        assertEquals("lo wo", stringType.valueOf(chars, 3, 5));
    }

    @Test
    public void testValueOfObject() throws SQLException {
        assertNull(stringType.valueOf((Object) null));

        Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(5L);
        when(clob.getSubString(1, 5)).thenReturn("hello");

        assertEquals("hello", stringType.valueOf(clob));
        verify(clob).getSubString(1, 5);
        verify(clob).free();

        Clob errorClob = mock(Clob.class);
        when(errorClob.length()).thenThrow(new SQLException("Read error"));

        assertThrows(UncheckedSQLException.class, () -> stringType.valueOf(errorClob));

        Clob freeErrorClob = mock(Clob.class);
        when(freeErrorClob.length()).thenReturn(3L);
        when(freeErrorClob.getSubString(1, 3)).thenReturn("foo");
        doThrow(new SQLException("Free error")).when(freeErrorClob).free();

        assertEquals("123", stringType.valueOf(123));
        assertEquals("true", stringType.valueOf(true));
    }

    @Test
    public void testValueOfClob_FreeThrowsAfterRead_PropagatesFreeException() throws SQLException {
        Clob clob = mock(Clob.class);
        SQLException freeException = new SQLException("Free error");

        when(clob.length()).thenReturn(3L);
        when(clob.getSubString(1, 3)).thenReturn("foo");
        doThrow(freeException).when(clob).free();

        UncheckedSQLException thrown = assertThrows(UncheckedSQLException.class, () -> stringType.valueOf(clob));

        assertSame(freeException, thrown.getCause());
    }

    @Test
    public void testValueOfClob_ReadThrowsAndFreeThrows_PreservesPrimaryException() throws SQLException {
        Clob clob = mock(Clob.class);
        SQLException readException = new SQLException("Read error");
        SQLException freeException = new SQLException("Free error");

        when(clob.length()).thenReturn(3L);
        when(clob.getSubString(1, 3)).thenThrow(readException);
        doThrow(freeException).when(clob).free();

        UncheckedSQLException thrown = assertThrows(UncheckedSQLException.class, () -> stringType.valueOf(clob));

        assertSame(readException, thrown.getCause());
        assertEquals(1, thrown.getSuppressed().length);
        assertTrue(thrown.getSuppressed()[0] instanceof UncheckedSQLException);
        assertSame(freeException, ((UncheckedSQLException) thrown.getSuppressed()[0]).getCause());
    }

    @Test
    public void testValueOfClobPreservesPrimaryErrorWhenFreeFailsUnchecked() throws SQLException {
        Clob clob = mock(Clob.class);
        AssertionError primaryFailure = new AssertionError();
        RuntimeException cleanupFailure = new IllegalStateException();

        when(clob.length()).thenThrow(primaryFailure);
        doThrow(cleanupFailure).when(clob).free();

        AssertionError thrown = assertThrows(AssertionError.class, () -> stringType.valueOf(clob));

        assertSame(primaryFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(cleanupFailure, thrown.getSuppressed()[0]);
    }

    @Test
    public void testGetFromResultSetByIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("value1");
        when(rs.getString(2)).thenReturn(null);
        when(rs.getString(3)).thenReturn("");

        assertEquals("value1", stringType.get(rs, 1));
        assertNull(stringType.get(rs, 2));
        assertEquals("", stringType.get(rs, 3));

        verify(rs).getString(1);
        verify(rs).getString(2);
        verify(rs).getString(3);
    }

    @Test
    public void testGetFromResultSetByLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("name")).thenReturn("John");
        when(rs.getString("description")).thenReturn(null);
        when(rs.getString("notes")).thenReturn("");

        assertEquals("John", stringType.get(rs, "name"));
        assertNull(stringType.get(rs, "description"));
        assertEquals("", stringType.get(rs, "notes"));

        verify(rs).getString("name");
        verify(rs).getString("description");
        verify(rs).getString("notes");
    }

    @Test
    public void testSetPreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        stringType.set(stmt, 1, "hello");
        verify(stmt).setString(1, "hello");

        stringType.set(stmt, 2, null);
        verify(stmt).setString(2, null);

        stringType.set(stmt, 3, "");
        verify(stmt).setString(3, "");
    }

    @Test
    public void testSetCallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        stringType.set(stmt, "param1", "world");
        verify(stmt).setString("param1", "world");

        stringType.set(stmt, "param2", null);
        verify(stmt).setString("param2", null);

        stringType.set(stmt, "param3", "");
        verify(stmt).setString("param3", "");
    }

    @Test
    public void testAppendTo() throws IOException {
        StringBuilder sb = new StringBuilder();

        stringType.appendTo(sb, null);
        assertEquals("null", sb.toString());

        sb.setLength(0);
        stringType.appendTo(sb, "hello");
        assertEquals("hello", sb.toString());

        sb.setLength(0);
        stringType.appendTo(sb, "");
        assertEquals("", sb.toString());
    }

    @Test
    void missingDestinationIsRejectedBeforeReadingOutputOptions() {
        assertThrows(NullPointerException.class, () -> stringType.serializeTo(null, "text", config));
        assertThrows(NullPointerException.class, () -> stringType.serializeTo(null, null, config));
        assertThrows(NullPointerException.class, () -> Type.of(java.time.DayOfWeek.class).serializeTo(null, java.time.DayOfWeek.SUNDAY, config));
        verifyNoInteractions(config);
    }

    @Test
    public void testSerializeTo() throws IOException {
        stringType.serializeTo(writer, null, null);
        verify(writer).write(any(char[].class));

        stringType.serializeTo(writer, "", null);
        verify(writer).writeCharacter("");

        stringType.serializeTo(writer, "hello", null);
        verify(writer).writeCharacter("hello");

        when(config.isWriteNullStringAsEmpty()).thenReturn(true);
        when(config.getStringQuotation()).thenReturn((char) 0);
        stringType.serializeTo(writer, null, config);
        verify(writer, times(2)).writeCharacter("");

        when(config.getStringQuotation()).thenReturn('"');
        stringType.serializeTo(writer, "world", config);
        verify(writer, times(2)).write('"');
        verify(writer).writeCharacter("world");
    }

    // T3-01: getSubString(1, 0) is rejected by the JDK's own SerialClob for a zero-length lob (SerialException); the
    // guard sits inside the try so free() still runs.
    @Test
    public void reviewFixes20260906_valueOfClob_zeroLength_returnsEmptyAndFrees() throws SQLException {
        Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(0L);

        assertEquals("", stringType.valueOf(clob));
        verify(clob, never()).getSubString(anyLong(), anyInt());
        verify(clob, times(1)).free();

        assertEquals("", stringType.valueOf(new SerialClob(new char[0])));
        assertEquals("abc", stringType.valueOf(new SerialClob("abc".toCharArray())));
    }

    @Test
    public void testClobTooLarge() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(Integer.MAX_VALUE + 1L);
        assertThrows(UnsupportedOperationException.class, () -> Type.of(String.class).valueOf((Object) clob));
        verify(clob).free();
    }

    @Test
    public void testClobNegativeLengthThrowsUncheckedSQLExceptionAndFrees() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(-1L);

        final UncheckedSQLException thrown = assertThrows(UncheckedSQLException.class, () -> stringType.valueOf((Object) clob));
        assertTrue(thrown.getCause() instanceof SQLException);
        assertEquals("Negative Clob length: -1", thrown.getCause().getMessage());
        verify(clob, never()).getSubString(anyLong(), anyInt());
        verify(clob, times(1)).free();
    }

    @Test
    public void testClobFreeFailsWithoutPrimaryFailure() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(2L);
        when(clob.getSubString(1, 2)).thenReturn("ab");
        final IllegalStateException freeFailure = new IllegalStateException("free failed");
        doThrow(freeFailure).when(clob).free();
        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> Type.of(String.class).valueOf((Object) clob));
        assertSame(freeFailure, thrown);
    }

    @Test
    public void testDoubleValueOfSuffixFallback() {
        final Type<Double> type = Type.of(double.class);
        assertEquals(Double.POSITIVE_INFINITY, type.valueOf("InfinityL"));
        assertEquals(8.0, type.valueOf("0x1p3L"));
    }

    @Test
    public void testIntegerValueOfSuffixFallback() {
        final Type<Integer> type = Type.of(int.class);
        assertEquals(12, type.valueOf("12L"));
        assertEquals(Integer.MIN_VALUE, type.valueOf("-2147483648F"));
    }

    @Test
    public void testStringBuilderAndBufferTypes() {
        final Type<StringBuilder> sb = Type.of(StringBuilder.class);
        assertFalse(sb.isImmutable());
        assertNull(sb.valueOf((String) null));
        assertNull(Type.of(StringBuffer.class).valueOf((String) null));
    }

    @Test
    public void testHBaseColumnInvalidFormat() {
        final Type<HBaseColumn<String>> type = TypeFactory.getType("HBaseColumn<String>");
        assertThrows(IllegalArgumentException.class, () -> type.valueOf("noSeparator"));
    }

    @Test
    public void testCharacterArraySerializeToXmlWriter() throws Exception {
        final CharacterArrayType type = new CharacterArrayType();
        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
        try {
            type.serializeTo(writer, new Character[] { 'a', 'b' }, null);
            // XML text keeps the array delimiters and escapes the quote characters
            assertEquals("[&apos;a&apos;, &apos;b&apos;]", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void testPrimitiveListTypesNullHandling() throws Exception {
        final Type<ByteList> byteListType = Type.of(ByteList.class);
        assertNull(byteListType.stringOf(null));

        final Class<?>[] classes = { ByteList.class, ShortList.class, IntList.class, LongList.class, FloatList.class, DoubleList.class, CharList.class };
        for (final Class<?> cls : classes) {
            @SuppressWarnings("unchecked")
            final Type<Object> type = (Type<Object>) Type.of(cls);
            final StringBuilder sb = new StringBuilder();
            type.appendTo(sb, null);
            assertEquals("null", sb.toString(), cls.getName());
        }
    }

    @Test
    public void testMutableTypeConstructor() {
        final MutableType<MutableInt> type = new MutableType<>("MyMutableInt") {
            @Override
            public Class<MutableInt> javaType() {
                return MutableInt.class;
            }

            @Override
            public String stringOf(final MutableInt x) {
                return x == null ? null : String.valueOf(x.value());
            }

            @Override
            public MutableInt valueOf(final String str) {
                return str == null ? null : MutableInt.of(Integer.parseInt(str));
            }
        };
        assertEquals("MyMutableInt", type.name());
        assertEquals(3, type.valueOf("3").value());
    }
}
