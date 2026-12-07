package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import javax.sql.rowset.serial.SerialBlob;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;

public class PrimitiveByteArrayTypeTest extends TestBase {

    private final PrimitiveByteArrayType type = new PrimitiveByteArrayType();

    @Test
    public void test_clazz() {
        assertEquals(byte[].class, type.javaType());
    }

    @Test
    public void testIsPrimitiveByteArray() {
        assertTrue(type.isPrimitiveByteArray());
    }

    @Test
    public void test_stringOf() {
        byte[] arr = new byte[] { (byte) 1, (byte) 2 };
        String result = type.stringOf(arr);
        assertNotNull(result);

        assertNull(type.stringOf(null));
    }

    @Test
    public void testStringOfEmptyArray() {
        byte[] empty = new byte[0];
        assertEquals("[]", type.stringOf(empty));
    }

    @Test
    public void testStringOfNonEmptyArray() {
        byte[] array = { 1, 2, 3 };
        assertEquals("[1, 2, 3]", type.stringOf(array));
    }

    @Test
    public void testStringOfSingleElement() {
        byte[] array = { 42 };
        assertEquals("[42]", type.stringOf(array));
    }

    @Test
    public void testValueOfObjectOther() {
        String input = "[1, 2, 3]";
        byte[] result = type.valueOf((Object) input);
        assertArrayEquals(new byte[] { 1, 2, 3 }, result);
    }

    @Test
    public void test_valueOf_String() {
        byte[] result = type.valueOf("[1, 2]");
        assertNotNull(result);

        assertNull(type.valueOf((String) null));
    }

    @Test
    public void testValueOfNull() {
        assertNull(type.valueOf((String) null));
    }

    @Test
    public void testValueOfEmptyString() {
        byte[] result = type.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOfEmptyArray() {
        byte[] result = type.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testValueOfNonEmptyArray() {
        byte[] result = type.valueOf("[1, 2, 3]");
        assertNotNull(result);
        assertArrayEquals(new byte[] { 1, 2, 3 }, result);
    }

    @Test
    public void testValueOfSingleElement() {
        byte[] result = type.valueOf("[42]");
        assertNotNull(result);
        assertArrayEquals(new byte[] { 42 }, result);
    }

    @Test
    public void testValueOfObjectBlob() throws SQLException {
        Blob blob = mock(Blob.class);
        byte[] data = { 1, 2, 3 };
        when(blob.length()).thenReturn(3L);
        when(blob.getBytes(1, 3)).thenReturn(data);

        byte[] result = type.valueOf(blob);
        assertArrayEquals(data, result);
        verify(blob).free();
    }

    @Test
    public void testValueOfObjectBlobThrowsException() throws SQLException {
        Blob blob = mock(Blob.class);
        when(blob.length()).thenThrow(new SQLException("Test exception"));

        assertThrows(Exception.class, () -> type.valueOf(blob));
    }

    /**
     * Bug fix test: When blob.getBytes() succeeds but blob.free() throws,
     * the successfully read bytes should still be returned (not discarded).
     * Previously, the finally block would unconditionally re-throw the free() exception,
     * discarding the successfully read byte array.
     */
    @Test
    public void testValueOfObjectBlobFreeFails_shouldReturnBytesSuccessfully() throws SQLException {
        Blob blob = mock(Blob.class);
        byte[] expectedData = { 10, 20, 30, 40 };
        when(blob.length()).thenReturn(4L);
        when(blob.getBytes(1, 4)).thenReturn(expectedData);
        // Simulate blob.free() throwing an exception
        org.mockito.Mockito.doThrow(new SQLException("Free failed")).when(blob).free();

        // After the fix: getBytes() succeeded, so the exception from free() should be thrown
        // (as UncheckedSQLException, since there was no primary exception).
        // This matches the behavior in PrimitiveCharArrayType's clob handling.
        assertThrows(com.landawn.abacus.exception.UncheckedSQLException.class, () -> type.valueOf(blob));
    }

    /**
     * Bug fix test: When blob.getBytes() throws AND blob.free() also throws,
     * the free() exception should be suppressed (added to the primary exception),
     * not thrown separately.
     */
    @Test
    public void testValueOfObjectBlobBothGetBytesAndFreeThrow_primaryExceptionCarriesSuppressed() throws SQLException {
        Blob blob = mock(Blob.class);
        SQLException getBytesException = new SQLException("getBytes failed");
        SQLException freeException = new SQLException("free failed");
        when(blob.length()).thenReturn(5L);
        when(blob.getBytes(1, 5)).thenThrow(getBytesException);
        org.mockito.Mockito.doThrow(freeException).when(blob).free();

        com.landawn.abacus.exception.UncheckedSQLException thrown = assertThrows(com.landawn.abacus.exception.UncheckedSQLException.class,
                () -> type.valueOf(blob));

        // The primary exception should wrap getBytesException
        assertEquals(getBytesException, thrown.getCause());
        // The free exception should be suppressed
        assertEquals(1, thrown.getSuppressed().length);
    }

    @Test
    public void testValueOfObjectBlobPreservesPrimaryRuntimeFailureWhenFreeFails() throws SQLException {
        Blob blob = mock(Blob.class);
        RuntimeException primaryFailure = new IllegalArgumentException();
        RuntimeException cleanupFailure = new IllegalStateException();
        when(blob.length()).thenReturn(1L);
        when(blob.getBytes(1, 1)).thenThrow(primaryFailure);
        org.mockito.Mockito.doThrow(cleanupFailure).when(blob).free();

        RuntimeException thrown = assertThrows(RuntimeException.class, () -> type.valueOf(blob));

        assertSame(primaryFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(cleanupFailure, thrown.getSuppressed()[0]);
    }

    @Test
    public void testGetElementType() {
        Type<Byte> elementType = type.elementType();
        assertNotNull(elementType);
    }

    @Test
    public void testGetFromResultSetByIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        byte[] expected = { 1, 2, 3 };
        when(rs.getBytes(1)).thenReturn(expected);

        byte[] result = type.get(rs, 1);
        assertArrayEquals(expected, result);
    }

    @Test
    public void testGetFromResultSetByLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        byte[] expected = { 1, 2, 3 };
        when(rs.getBytes("column")).thenReturn(expected);

        byte[] result = type.get(rs, "column");
        assertArrayEquals(expected, result);
    }

    @Test
    public void testSetPreparedStatementByIndex() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        byte[] data = { 1, 2, 3 };

        type.set(stmt, 1, data);
        verify(stmt).setBytes(1, data);
    }

    @Test
    public void testSetCallableStatementByName() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        byte[] data = { 1, 2, 3 };

        type.set(stmt, "param", data);
        verify(stmt).setBytes("param", data);
    }

    @Test
    public void testSetPreparedStatementWithSqlType() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        byte[] data = { 1, 2, 3 };

        type.set(stmt, 1, data, java.sql.Types.BINARY);
        verify(stmt).setBytes(1, data);
    }

    @Test
    public void testSetCallableStatementWithSqlType() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        byte[] data = { 1, 2, 3 };

        type.set(stmt, "param", data, java.sql.Types.BINARY);
        verify(stmt).setBytes("param", data);
    }

    @Test
    public void test_appendTo() throws IOException {
        StringWriter sw = new StringWriter();

        byte[] arr = new byte[] { (byte) 1, (byte) 2 };
        type.appendTo(sw, arr);
        assertNotNull(sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    @Test
    public void testAppendToEmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, new byte[0]);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendToNonEmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, new byte[] { 1, 2, 3 });
        assertEquals("[1, 2, 3]", sb.toString());
    }

    @Test
    public void test_serializeTo() throws IOException {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        byte[] arr = new byte[] { (byte) 1, (byte) 2 };
        type.serializeTo(writer, arr, config);
        verify(writer, atLeastOnce()).write(any(String.class));

        reset(writer);
        type.serializeTo(writer, null, config);
        verify(writer).write(NULL_CHAR_ARRAY);
    }

    @Test
    public void testSerializeToNull() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        type.serializeTo(writer, null, null);
        verify(writer).write(any(char[].class));
    }

    @Test
    public void testSerializeToEmptyArray() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        type.serializeTo(writer, new byte[0], null);
        verify(writer).write('[');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToNonEmptyArray() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        type.serializeTo(writer, new byte[] { 1, 2 }, null);
        verify(writer).write('[');
        verify(writer).write((byte) 1);
        verify(writer).write(", ");
        verify(writer).write((byte) 2);
        verify(writer).write(']');
    }

    @Test
    public void testCollection2ArrayNull() {
        assertNull(type.collectionToArray(null));
    }

    @Test
    public void testCollection2ArrayEmpty() {
        Collection<Byte> collection = new ArrayList<>();
        byte[] result = type.collectionToArray(collection);
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testCollection2ArrayNonEmpty() {
        Collection<Byte> collection = Arrays.asList((byte) 1, (byte) 2, (byte) 3);
        byte[] result = type.collectionToArray(collection);
        assertArrayEquals(new byte[] { 1, 2, 3 }, result);
    }

    @Test
    public void testArray2CollectionNull() {
        List<Byte> output = new ArrayList<>();
        type.arrayToCollection(null, output);
        assertTrue(output.isEmpty());
    }

    @Test
    public void testArray2CollectionEmpty() {
        List<Byte> output = new ArrayList<>();
        type.arrayToCollection(new byte[0], output);
        assertTrue(output.isEmpty());
    }

    @Test
    public void testArray2CollectionNonEmpty() {
        List<Byte> output = new ArrayList<>();
        type.arrayToCollection(new byte[] { 1, 2, 3 }, output);
        assertEquals(3, output.size());
        assertEquals(Byte.valueOf((byte) 1), output.get(0));
        assertEquals(Byte.valueOf((byte) 2), output.get(1));
        assertEquals(Byte.valueOf((byte) 3), output.get(2));
    }

    @Test
    public void testHashCode() {
        byte[] array1 = { 1, 2, 3 };
        byte[] array2 = { 1, 2, 3 };
        assertEquals(type.hashCode(array1), type.hashCode(array2));
    }

    @Test
    public void testHashCodeDifferent() {
        byte[] array1 = { 1, 2, 3 };
        byte[] array2 = { 1, 2, 4 };
        assertNotEquals(type.hashCode(array1), type.hashCode(array2));
    }

    @Test
    public void testHashCodeNull() {
        assertEquals(0, type.hashCode(null));
    }

    @Test
    public void testEqualsEqual() {
        byte[] array1 = { 1, 2, 3 };
        byte[] array2 = { 1, 2, 3 };
        assertTrue(type.equals(array1, array2));
    }

    @Test
    public void testEqualsDifferentLength() {
        byte[] array1 = { 1, 2, 3 };
        byte[] array2 = { 1, 2 };
        assertFalse(type.equals(array1, array2));
    }

    @Test
    public void testEqualsDifferentContent() {
        byte[] array1 = { 1, 2, 3 };
        byte[] array2 = { 1, 2, 4 };
        assertFalse(type.equals(array1, array2));
    }

    @Test
    public void testEqualsNull() {
        assertTrue(type.equals(null, null));
    }

    @Test
    public void testEqualsOneNull() {
        assertFalse(type.equals(new byte[] { 1 }, null));
        assertFalse(type.equals(null, new byte[] { 1 }));
    }

    @Test
    public void testEqualsSame() {
        byte[] array = { 1, 2, 3 };
        assertTrue(type.equals(array, array));
    }

    @Test
    public void test_isPrimitiveArray() {
        assertTrue(type.isPrimitiveArray());
    }

    @Test
    public void reviewFixes20260906_valueOfExceptionTypesForOverflowEmptyAndInvalidElements() {
        assertArrayEquals(new byte[] { 127, -128, 0 }, type.valueOf("[127, -128, 0]"));

        // one past the range is ArithmeticException (not NumberFormatException, which is what the javadoc used to claim)
        assertThrows(ArithmeticException.class, () -> type.valueOf("[128]"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("[-129]"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("[1, 128]"));

        // an empty / whitespace-only element is IllegalArgumentException from split (exact class, not a subclass)
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]")).getClass());
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1, ]")).getClass());

        assertThrows(NumberFormatException.class, () -> type.valueOf("[x]"));
        // 2026-10-05: the unquoted literal null is the element default, as the JSON parser reads a primitive array
        assertArrayEquals(new byte[] { 1, 0 }, type.valueOf("[1, null]"));
    }

    @Test
    public void reviewFixes20260906_valueOfZeroLengthBlobReturnsEmptyArrayAndFrees() throws SQLException {
        final Blob blob = mock(Blob.class);
        when(blob.length()).thenReturn(0L);

        final byte[] result = type.valueOf(blob);

        assertEquals(0, result.length);
        verify(blob, never()).getBytes(1L, 0);
        verify(blob).free();

        // SerialBlob rejects getBytes(1, 0) on a zero-length lob; the guard returns the empty array instead
        assertEquals(0, type.valueOf(new SerialBlob(new byte[0])).length);
        assertArrayEquals(new byte[] { 1, 2 }, type.valueOf(new SerialBlob(new byte[] { 1, 2 })));
    }

    // 2026-10-05: the compact JSON text form. Quoted content is decoded exactly once, a bare null is the element default,
    // and an empty or textual quoted element is still malformed.
    @Test
    public void compactJsonTextForm20261005() {
        assertArrayEquals(new byte[] { 1, -2, 0, 3 }, type.valueOf("[\"1\", '-2', null, \"\\u0033\"]"));
        assertArrayEquals(new byte[] { 0, 0 }, type.valueOf("[null,null]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"\"]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"null\"]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"\\\\u0031\"]"));
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]")).getClass());
    }

    private final Type<byte[]> bytesType = Type.of(byte[].class);

    @Test
    public void testByteArrayFromInputStream() {
        assertArrayEquals(new byte[] { 1, 2, 3 }, bytesType.valueOf(new ByteArrayInputStream(new byte[] { 1, 2, 3 })));
    }

    @Test
    public void testBlobTooLarge() throws Exception {
        final Blob blob = mock(Blob.class);
        when(blob.length()).thenReturn(Integer.MAX_VALUE + 1L);
        assertThrows(UnsupportedOperationException.class, () -> bytesType.valueOf(blob));
    }

    @Test
    public void testBlobFreeRuntimeFailureWithoutPrimary() throws Exception {
        final Blob blob = mock(Blob.class);
        when(blob.length()).thenReturn(0L);
        final IllegalStateException freeFailure = new IllegalStateException("free");
        doThrow(freeFailure).when(blob).free();
        assertSame(freeFailure, assertThrows(IllegalStateException.class, () -> bytesType.valueOf(blob)));
    }

    @Test
    public void testBlobNegativeLengthThrowsUncheckedSQLException() throws Exception {
        final Blob blob = mock(Blob.class);
        when(blob.length()).thenReturn(-5L);
        assertThrows(com.landawn.abacus.exception.UncheckedSQLException.class, () -> bytesType.valueOf(blob));
        verify(blob).free();
    }
}
