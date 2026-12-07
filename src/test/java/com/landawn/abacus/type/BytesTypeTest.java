package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class BytesTypeTest extends TestBase {

    private final BytesType type = new BytesType();

    @Test
    public void testClazz() {
        Class<byte[]> result = type.javaType();
        assertEquals(byte[].class, result);
    }

    @Test
    public void testRoundTrip() {
        byte[] original = new byte[256];
        for (int i = 0; i < 256; i++) {
            original[i] = (byte) i;
        }

        String base64 = type.stringOf(original);
        byte[] restored = type.valueOf(base64);

        Assertions.assertArrayEquals(original, restored);
    }

    @Test
    public void testLargeArray() {
        byte[] largeArray = new byte[10000];
        for (int i = 0; i < largeArray.length; i++) {
            largeArray[i] = (byte) (i % 256);
        }

        String base64 = type.stringOf(largeArray);
        byte[] restored = type.valueOf(base64);

        Assertions.assertArrayEquals(largeArray, restored);
    }

    @Test
    public void testStringOf_EmptyArray() {
        byte[] bytes = new byte[0];
        String result = type.stringOf(bytes);
        Assertions.assertNotNull(result);
        assertEquals("", result);
    }

    @Test
    public void testStringOf_SimpleArray() {
        byte[] bytes = new byte[] { 1, 2, 3 };
        String result = type.stringOf(bytes);
        Assertions.assertNotNull(result);
        assertEquals("AQID", result);
    }

    @Test
    public void testStringOf_AllByteValues() {
        byte[] bytes = new byte[] { (byte) 0, (byte) 127, (byte) -128, (byte) -1 };
        String result = type.stringOf(bytes);
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.matches("^[A-Za-z0-9+/]*={0,2}$"));
    }

    @Test
    public void testSpecialCases() {
        byte[] special = new byte[] { 0, 1, 2, 3, 61, 62, 63, 64, 65 };

        String base64 = type.stringOf(special);
        byte[] restored = type.valueOf(base64);

        Assertions.assertArrayEquals(special, restored);
    }

    @Test
    public void test_valueOf_String() {
        // Test with null
        Object result = type.valueOf((String) null);
        // Result may be null or default value depending on type
        assertNull(result);
    }

    @Test
    public void testValueOf_Null() {
        byte[] result = type.valueOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOf_EmptyString() {
        byte[] result = type.valueOf("");
        Assertions.assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testValueOf_ValidBase64() {
        String base64 = "AQID";
        byte[] result = type.valueOf(base64);

        Assertions.assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals((byte) 1, result[0]);
        assertEquals((byte) 2, result[1]);
        assertEquals((byte) 3, result[2]);
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.get(rs, "col"));
    }

    @Test
    public void testGet_ResultSet_Int() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        byte[] expectedBytes = new byte[] { 10, 20, 30 };
        when(rs.getBytes(1)).thenReturn(expectedBytes);

        byte[] result = type.get(rs, 1);

        Assertions.assertArrayEquals(expectedBytes, result);
        verify(rs).getBytes(1);
    }

    @Test
    public void testGet_ResultSet_Int_Null() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getBytes(1)).thenReturn(null);

        byte[] result = type.get(rs, 1);

        Assertions.assertNull(result);
        verify(rs).getBytes(1);
    }

    @Test
    public void testGet_ResultSet_String() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        byte[] expectedBytes = new byte[] { -1, 0, 1 };
        when(rs.getBytes("columnName")).thenReturn(expectedBytes);

        byte[] result = type.get(rs, "columnName");

        Assertions.assertArrayEquals(expectedBytes, result);
        verify(rs).getBytes("columnName");
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.set(stmt, "param", null));
    }

    @Test
    public void testSet_PreparedStatement_Int() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        byte[] bytes = new byte[] { 1, 2, 3, 4, 5 };

        type.set(stmt, 1, bytes);

        verify(stmt).setBytes(1, bytes);
    }

    @Test
    public void testSet_CallableStatement_String() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        byte[] bytes = new byte[] { 100, -100 };

        type.set(stmt, "paramName", bytes);

        verify(stmt).setBytes("paramName", bytes);
    }

    @Test
    public void testSet_CallableStatement_String_Null() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", null);

        verify(stmt).setBytes("paramName", null);
    }

    @Test
    public void test_name() {
        assertNotNull(type.name());
        assertFalse(type.name().isEmpty());
    }

    // ---- review fixes 2026-09-06: T3-09 documented Base64 failures and handler registration ----

    @Test
    public void reviewFixes20260906_valueOfMalformedPaddingThrowsIllegalArgument() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("AQID=")); // wrong padding
        Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("AQ!D")); // outside the alphabet
        Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("A")); // too short
        // missing padding is tolerated by the decoder
        Assertions.assertArrayEquals(new byte[] { 1 }, type.valueOf("AQ"));
        Assertions.assertArrayEquals(new byte[] { 1 }, type.valueOf("AQ=="));
    }

    @Test
    public void reviewFixes20260906_registeredUnderNameBytesNotUnderByteArrayClass() {
        Assertions.assertTrue(Type.<byte[]> of("Bytes") instanceof BytesType);
        Assertions.assertTrue(Type.of(byte[].class) instanceof PrimitiveByteArrayType);
        assertEquals("AQID", Type.<byte[]> of("Bytes").stringOf(new byte[] { 1, 2, 3 }));
        assertEquals("[1, 2, 3]", Type.of(byte[].class).stringOf(new byte[] { 1, 2, 3 }));
    }

    // ---- bug review 2026-10-02 G013 begin ----
    // G013-01: a byte[] handed to valueOf(Object) was rendered as "[1, 2, 3]" and Base64-decoded -> IllegalArgumentException.
    @Test
    public void testValueOfObject_byteArrayReturnedAsIs() {
        // Called through the Type interface (erased signature), as the parsers and converters do.
        final Type<byte[]> bytesType = type;
        final byte[] bytes = { 1, 2, 3 };

        Assertions.assertSame(bytes, bytesType.valueOf(bytes));
        Assertions.assertSame(bytes, Type.<byte[]> of("Bytes").valueOf(bytes));
        Assertions.assertArrayEquals(new byte[0], bytesType.valueOf(new byte[0]));
        // Other objects still go through their string form.
        Assertions.assertArrayEquals(new byte[] { 1, 2, 3 }, bytesType.valueOf((Object) "AQID"));
        Assertions.assertNull(bytesType.valueOf((Object) null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> bytesType.valueOf(new Byte[] { 1, 2, 3 }));
    }
    // ---- bug review 2026-10-02 G013 end ----

    @Test
    public void testEqualsAndHashCodeContentBased() {
        final byte[] a = { 1, 2, 3 };
        final byte[] b = { 1, 2, 3 };
        final byte[] c = { 1, 2, 4 };

        Assertions.assertTrue(type.equals(a, b));
        Assertions.assertFalse(type.equals(a, c));
        Assertions.assertTrue(type.equals(null, null));
        Assertions.assertFalse(type.equals(a, null));
        assertEquals(type.hashCode(a), type.hashCode(b));
        assertEquals(0, type.hashCode(null));
    }

}
