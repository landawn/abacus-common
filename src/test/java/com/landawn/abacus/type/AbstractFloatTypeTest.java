package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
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

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.CharacterWriter;

public class AbstractFloatTypeTest extends TestBase {

    private AbstractFloatType floatType;
    private CharacterWriter writer;

    @BeforeEach
    public void setUp() {
        floatType = createType("Float");
        writer = createCharacterWriter();
    }

    @Test
    public void testStringOf() {
        assertNull(floatType.stringOf(null));

        Float floatValue = 3.14f;
        assertEquals("3.14", floatType.stringOf(floatValue));

        assertEquals("3.14", floatType.stringOf(Double.valueOf(3.14)));
        assertEquals("42", floatType.stringOf(Integer.valueOf(42)));
        assertEquals("100", floatType.stringOf(Long.valueOf(100L)));
    }

    @Test
    public void testValueOf() {
        assertNull(floatType.valueOf(null));
        assertNull(floatType.valueOf(""));
        assertThrows(NumberFormatException.class, () -> assertNull(floatType.valueOf("  ")));

        assertEquals(Float.valueOf(3.14f), floatType.valueOf("3.14"));
        assertEquals(Float.valueOf(-10.5f), floatType.valueOf("-10.5"));
        assertEquals(Float.valueOf(0.0f), floatType.valueOf("0.0"));

        assertEquals(Float.valueOf(3.14f), floatType.valueOf("3.14f"));
        assertEquals(Float.valueOf(3.14f), floatType.valueOf("3.14F"));
        assertEquals(Float.valueOf(3.14f), floatType.valueOf("3.14d"));
        assertEquals(Float.valueOf(3.14f), floatType.valueOf("3.14D"));
        assertEquals(Float.valueOf(100f), floatType.valueOf("100l"));
        assertEquals(Float.valueOf(100f), floatType.valueOf("100L"));

        assertThrows(NumberFormatException.class, () -> floatType.valueOf("abc"));
        assertThrows(NumberFormatException.class, () -> floatType.valueOf("12.34.56"));
        assertThrows(NumberFormatException.class, () -> floatType.valueOf("1a"));
    }

    @Test
    public void testGetFromResultSetByIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1)).thenReturn(3.14f);
        when(rs.getObject(2)).thenReturn(0.0f);

        assertEquals(Float.valueOf(3.14f), floatType.get(rs, 1));
        assertEquals(Float.valueOf(0.0f), floatType.get(rs, 2));

        verify(rs).getObject(1);
        verify(rs).getObject(2);
    }

    @Test
    public void testGetFromResultSetByLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("price")).thenReturn(19.99f);
        when(rs.getObject("discount")).thenReturn(0.15f);

        assertEquals(Float.valueOf(19.99f), floatType.get(rs, "price"));
        assertEquals(Float.valueOf(0.15f), floatType.get(rs, "discount"));

        verify(rs).getObject("price");
        verify(rs).getObject("discount");
    }

    @Test
    public void testSetPreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        // Bug fix: null float should use Types.REAL (single-precision), not Types.FLOAT (double-precision)
        floatType.set(stmt, 1, null);
        verify(stmt).setNull(1, Types.REAL);

        floatType.set(stmt, 2, 3.14f);
        verify(stmt).setFloat(2, 3.14f);

        floatType.set(stmt, 3, Float.valueOf(2.718f));
        verify(stmt).setFloat(3, 2.718f);

        floatType.set(stmt, 4, 42f);
        verify(stmt).setFloat(4, 42.0f);
    }

    @Test
    public void testSetPreparedStatement_NullUsesSqlTypeReal_NotFloat() throws SQLException {
        // Regression test for bug: setNull must use Types.REAL (4-byte single-precision)
        // because setFloat() maps to SQL REAL, not SQL FLOAT (which is double-precision).
        PreparedStatement stmt = mock(PreparedStatement.class);
        floatType.set(stmt, 1, null);
        verify(stmt).setNull(1, Types.REAL);
    }

    @Test
    public void testSetCallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        // Bug fix: null float should use Types.REAL (single-precision), not Types.FLOAT (double-precision)
        floatType.set(stmt, "param1", null);
        verify(stmt).setNull("param1", Types.REAL);

        floatType.set(stmt, "param2", 3.14f);
        verify(stmt).setFloat("param2", 3.14f);

        floatType.set(stmt, "param3", Double.valueOf(2.718));
        verify(stmt).setFloat("param3", 2.718f);

        floatType.set(stmt, "param4", Integer.valueOf(42));
        verify(stmt).setFloat("param4", 42.0f);
    }

    @Test
    public void testSetCallableStatement_NullUsesSqlTypeReal_NotFloat() throws SQLException {
        // Regression test for bug: setNull must use Types.REAL (4-byte single-precision)
        // because setFloat() maps to SQL REAL, not SQL FLOAT (which is double-precision).
        CallableStatement stmt = mock(CallableStatement.class);
        floatType.set(stmt, "ratio", null);
        verify(stmt).setNull("ratio", Types.REAL);
    }

    @Test
    public void testAppendTo() throws IOException {
        StringBuilder sb = new StringBuilder();

        floatType.appendTo(sb, null);
        assertEquals("null", sb.toString());

        sb.setLength(0);
        floatType.appendTo(sb, 3.14f);
        assertEquals("3.14", sb.toString());

        sb.setLength(0);
        floatType.appendTo(sb, Double.valueOf(2.718));
        assertEquals("2.718", sb.toString());

        Appendable errorAppendable = mock(Appendable.class);
        when(errorAppendable.append(anyString())).thenThrow(new IOException("Test exception"));
        assertThrows(IOException.class, () -> floatType.appendTo(errorAppendable, null));
    }

    @Test
    public void testFloatSuffixAfterSpecialValue() {
        final Type<Float> type = Type.of(Float.class);
        assertTrue(Float.isInfinite(type.valueOf("InfinityL")));
        assertEquals(8f, type.valueOf("0x1p3L").floatValue());
    }

    @Test
    public void testValueOf_CharArray_EdgeCases() {
        final Type<Float> primitiveFloatType = createType(float.class);

        // Null and zero-length slices yield defaultValue()
        assertNull(floatType.valueOf((char[]) null, 0, 0));
        assertEquals(0.0f, primitiveFloatType.valueOf((char[]) null, 0, 0));
        assertNull(floatType.valueOf(new char[0], 0, 0));
        assertEquals(0.0f, primitiveFloatType.valueOf(new char[0], 0, 0));
        assertNull(floatType.valueOf("123".toCharArray(), 2, 0));
        assertEquals(0.0f, primitiveFloatType.valueOf("123".toCharArray(), 2, 0));

        // Padded ASCII whitespace (<= ' ') is trimmed in-place
        final char[] padded = "xx \t\n\r3.25 \t\r\n yy".toCharArray();
        assertEquals(3.25f, floatType.valueOf(padded, 2, padded.length - 4));
        assertEquals(3.25f, primitiveFloatType.valueOf(padded, 2, padded.length - 4));

        // Control chars <= ' ' (e.g. NUL) and suffixes inside trimmed slice
        final char[] withNulAndSuffix = "\0 42.5L \0".toCharArray();
        assertEquals(42.5f, floatType.valueOf(withNulAndSuffix, 0, withNulAndSuffix.length));
        assertEquals(Float.POSITIVE_INFINITY, floatType.valueOf("  Infinity  ".toCharArray(), 0, 12));

        // Whitespace-only slices throw NumberFormatException("empty String")
        final NumberFormatException nfe1 = assertThrows(NumberFormatException.class, () -> floatType.valueOf("   ".toCharArray(), 0, 3));
        assertEquals("empty String", nfe1.getMessage());
        final NumberFormatException nfe2 = assertThrows(NumberFormatException.class, () -> primitiveFloatType.valueOf("12\t \r\n34".toCharArray(), 2, 4));
        assertEquals("empty String", nfe2.getMessage());

        // Invalid token inside padded slice
        assertThrows(NumberFormatException.class, () -> floatType.valueOf(" abc ".toCharArray(), 0, 5));

        // Out-of-bounds slices throw IndexOutOfBoundsException
        final char[] buf = "1.5".toCharArray();
        assertThrows(IndexOutOfBoundsException.class, () -> floatType.valueOf(buf, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> floatType.valueOf(buf, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> floatType.valueOf(buf, 1, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> floatType.valueOf(buf, 4, 1));
    }
}
