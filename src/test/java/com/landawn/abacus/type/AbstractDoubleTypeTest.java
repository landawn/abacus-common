package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;

public class AbstractDoubleTypeTest extends TestBase {
    private Type<Double> type;
    private CharacterWriter writer;

    @Mock
    private ResultSet resultSet;

    @Mock
    private PreparedStatement preparedStatement;

    @Mock
    private CallableStatement callableStatement;

    @Mock
    private JsonXmlSerConfig<?> config;

    @BeforeEach
    public void setUp() {
        MockitoAnnotations.openMocks(this);
        type = createType(Double.class);
        writer = createCharacterWriter();
    }

    @Test
    public void testStringOf_DoubleValue() {
        assertEquals("0.0", type.stringOf(0.0));
        assertEquals("1.23", type.stringOf(1.23));
        assertEquals("-45.67", type.stringOf(-45.67));
        assertEquals("1.7976931348623157E308", type.stringOf(Double.MAX_VALUE));
        assertEquals("4.9E-324", type.stringOf(Double.MIN_VALUE));
    }

    @Test
    public void testStringOf_SpecialValues() {
        assertEquals("NaN", type.stringOf(Double.NaN));
        assertEquals("Infinity", type.stringOf(Double.POSITIVE_INFINITY));
        assertEquals("-Infinity", type.stringOf(Double.NEGATIVE_INFINITY));
    }

    @Test
    public void testValueOf_String_ValidDouble() {
        assertEquals(0.0, type.valueOf("0.0"));
        assertEquals(1.23, type.valueOf("1.23"));
        assertEquals(-45.67, type.valueOf("-45.67"));
        assertEquals(1.0E10, type.valueOf("1.0E10"));
        assertEquals(-3.14E-5, type.valueOf("-3.14E-5"));
    }

    @Test
    public void testValueOf_String_WithSuffix() {
        assertEquals(42.5, type.valueOf("42.5l"));
        assertEquals(42.5, type.valueOf("42.5L"));
        assertEquals(42.5, type.valueOf("42.5f"));
        assertEquals(42.5, type.valueOf("42.5F"));
        assertEquals(42.5, type.valueOf("42.5d"));
        assertEquals(42.5, type.valueOf("42.5D"));
    }

    @Test
    public void testValueOf_String_Null() {
        Double result = type.valueOf((String) null);
        assertNull(result);
    }

    @Test
    public void testValueOf_String_Empty() {
        Double result = type.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOf_String_SpecialValues() {
        assertEquals(Double.NaN, type.valueOf("NaN"));
        assertEquals(Double.POSITIVE_INFINITY, type.valueOf("Infinity"));
        assertEquals(Double.NEGATIVE_INFINITY, type.valueOf("-Infinity"));
    }

    @Test
    public void testValueOf_String_InvalidFormat() {
        assertThrows(NumberFormatException.class, () -> type.valueOf("abc"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("12.34.56"));
    }

    @Test
    public void testValueOf_String_SingleCharSuffix() {
        assertEquals(1.0, type.valueOf("1"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("l"));
    }

    @Test
    public void testGet_ResultSet_ByIndex() throws SQLException {
        when(resultSet.getObject(1)).thenReturn(123.45);
        assertEquals(123.45, type.get(resultSet, 1));
        verify(resultSet).getObject(1);
    }

    @Test
    public void testGet_ResultSet_ByLabel() throws SQLException {
        when(resultSet.getObject("price")).thenReturn(99.99);
        assertEquals(99.99, type.get(resultSet, "price"));
        verify(resultSet).getObject("price");
    }

    @Test
    public void testSet_PreparedStatement_Null() throws SQLException {
        type.set(preparedStatement, 1, null);
        verify(preparedStatement).setNull(1, Types.DOUBLE);
    }

    @Test
    public void testSet_PreparedStatement_DoubleValue() throws SQLException {
        type.set(preparedStatement, 1, 42.5);
        verify(preparedStatement).setDouble(1, 42.5);
    }

    @Test
    public void testSet_PreparedStatement_NumberValue() throws SQLException {
        type.set(preparedStatement, 1, 100d);
        verify(preparedStatement).setDouble(1, 100.0);

        type.set(preparedStatement, 2, 42d);
        verify(preparedStatement).setDouble(2, 42.0);

        type.set(preparedStatement, 3, 3.14d);
        verify(preparedStatement).setDouble(3, 3.14);
    }

    @Test
    public void testSet_CallableStatement_Null() throws SQLException {
        type.set(callableStatement, "param", null);
        verify(callableStatement).setNull("param", Types.DOUBLE);
    }

    @Test
    public void testSet_CallableStatement_DoubleValue() throws SQLException {
        type.set(callableStatement, "param", -5.5);
        verify(callableStatement).setDouble("param", -5.5);
    }

    @Test
    public void testSet_CallableStatement_NumberValue() throws SQLException {
        type.set(callableStatement, "param", 127d);
        verify(callableStatement).setDouble("param", 127.0);
    }

    @Test
    public void testAppendTo_DoubleValue() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, 42.5);
        assertEquals("42.5", sb.toString());
    }

    @Test
    public void testAppendTo_NumberValue() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, 100d);
        assertEquals("100.0", sb.toString());
    }

    @Test
    public void testAppendTo_SpecialValues() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, Double.NaN);
        assertEquals("NaN", sb.toString());

        sb = new StringBuilder();
        type.appendTo(sb, Double.POSITIVE_INFINITY);
        assertEquals("Infinity", sb.toString());
    }

    @Test
    public void testSerializeTo_Null_NoConfig() throws IOException {
        assertDoesNotThrow(() -> {
            type.serializeTo(writer, null, null);
        });
    }

    @Test
    public void testSerializeTo_DoubleValue_NoConfig() throws IOException {
        assertDoesNotThrow(() -> {
            type.serializeTo(writer, 42.5, null);
        });
    }

    @Test
    public void testSerializeTo_Null_WithWriteNullNumberAsZero() throws IOException {
        assertDoesNotThrow(() -> {
            when(config.isWriteNullNumberAsZero()).thenReturn(true);
            type.serializeTo(writer, null, config);
        });
    }

    @Test
    public void testSerializeTo_Null_WithoutWriteNullNumberAsZero() throws IOException {
        assertDoesNotThrow(() -> {
            when(config.isWriteNullNumberAsZero()).thenReturn(false);
            type.serializeTo(writer, null, config);
        });
    }

    @Test
    public void testSerializeTo_NumberValue() throws IOException {
        assertDoesNotThrow(() -> {
            type.serializeTo(writer, 100d, config);

            type.serializeTo(writer, 3.14d, config);
        });
    }

    @Test
    public void testSerializeTo_SpecialValues() throws IOException {
        assertDoesNotThrow(() -> {
            type.serializeTo(writer, Double.NaN, config);

            type.serializeTo(writer, Double.POSITIVE_INFINITY, config);
        });
    }

    @Test
    public void testValueOf_CharArray_EdgeCases() {
        final Type<Double> primitiveDoubleType = createType(double.class);

        // Null and zero-length slices yield defaultValue()
        assertNull(type.valueOf((char[]) null, 0, 0));
        assertEquals(0.0d, primitiveDoubleType.valueOf((char[]) null, 0, 0));
        assertNull(type.valueOf(new char[0], 0, 0));
        assertEquals(0.0d, primitiveDoubleType.valueOf(new char[0], 0, 0));
        assertNull(type.valueOf("123".toCharArray(), 2, 0));
        assertEquals(0.0d, primitiveDoubleType.valueOf("123".toCharArray(), 2, 0));

        // Padded ASCII whitespace (<= ' ') is trimmed in-place
        final char[] padded = "xx \t\n\r12.345 \t\r\n yy".toCharArray();
        assertEquals(12.345d, type.valueOf(padded, 2, padded.length - 4));
        assertEquals(12.345d, primitiveDoubleType.valueOf(padded, 2, padded.length - 4));

        // Control chars <= ' ' (e.g. NUL) and suffixes inside trimmed slice
        final char[] withNulAndSuffix = "\0 42.5L \0".toCharArray();
        assertEquals(42.5d, type.valueOf(withNulAndSuffix, 0, withNulAndSuffix.length));
        assertEquals(Double.POSITIVE_INFINITY, type.valueOf("  Infinity  ".toCharArray(), 0, 12));

        // Whitespace-only slices throw NumberFormatException("empty String")
        final NumberFormatException nfe1 = assertThrows(NumberFormatException.class, () -> type.valueOf("   ".toCharArray(), 0, 3));
        assertEquals("empty String", nfe1.getMessage());
        final NumberFormatException nfe2 = assertThrows(NumberFormatException.class, () -> primitiveDoubleType.valueOf("12\t \r\n34".toCharArray(), 2, 4));
        assertEquals("empty String", nfe2.getMessage());

        // Invalid token inside padded slice
        assertThrows(NumberFormatException.class, () -> type.valueOf(" abc ".toCharArray(), 0, 5));

        // Out-of-bounds slices throw IndexOutOfBoundsException
        final char[] buf = "1.5".toCharArray();
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(buf, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(buf, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(buf, 1, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(buf, 4, 1));
    }
}
