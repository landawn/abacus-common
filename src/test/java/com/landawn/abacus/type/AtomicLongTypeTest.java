package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.StringWriter;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;

public class AtomicLongTypeTest extends TestBase {

    private final AtomicLongType type = new AtomicLongType();

    @Test
    public void test_clazz() {
        assertEquals(AtomicLong.class, type.javaType());
    }

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        // Test with value
        when(rs.getLong(1)).thenReturn(999999999L);
        assertEquals(999999999L, type.get(rs, 1).get());

        // Test with zero
        when(rs.getLong(2)).thenReturn(0L);
        assertEquals(0L, type.get(rs, 2).get());
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        // Test with value
        when(rs.getLong("longCol")).thenReturn(777777777L);
        assertEquals(777777777L, type.get(rs, "longCol").get());

        // Test with negative
        when(rs.getLong("negCol")).thenReturn(-555555555L);
        assertEquals(-555555555L, type.get(rs, "negCol").get());
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        // Test with value
        type.set(stmt, 1, new AtomicLong(888888888L));
        verify(stmt).setLong(1, 888888888L);

        // Test with null (sets SQL NULL)
        type.set(stmt, 2, null);
        verify(stmt).setNull(2, java.sql.Types.BIGINT);
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        // Test with value
        type.set(stmt, "param1", new AtomicLong(333333333L));
        verify(stmt).setLong("param1", 333333333L);

        // Test with null
        type.set(stmt, "param2", null);
        verify(stmt).setNull("param2", java.sql.Types.BIGINT);
    }

    @Test
    public void test_stringOf() {
        assertEquals("123456789", type.stringOf(new AtomicLong(123456789L)));
        assertEquals("-987654321", type.stringOf(new AtomicLong(-987654321L)));
        assertEquals("0", type.stringOf(new AtomicLong(0L)));
        assertNull(type.stringOf(null));
    }

    @Test
    public void test_valueOf_String() {
        assertEquals(123456789L, type.valueOf("123456789").get());
        assertEquals(-987654321L, type.valueOf("-987654321").get());
        assertEquals(0L, type.valueOf("0").get());
        assertNull(type.valueOf((String) null));
        assertNull(type.valueOf(""));
    }

    @Test
    public void test_appendTo() throws Exception {
        StringWriter sw = new StringWriter();

        // Test value
        type.appendTo(sw, new AtomicLong(123456L));
        assertEquals("123456", sw.toString());

        // Test null
        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    @Test
    public void test_serializeTo() throws Exception {
        CharacterWriter writer = mock(BufferedJsonWriter.class);

        // Test value
        type.serializeTo(writer, new AtomicLong(456789L), null);
        verify(writer).write(456789L);

        // Test null
        type.serializeTo(writer, null, null);
        verify(writer).write("null".toCharArray());
    }

    @Test
    public void test_name() {
        assertEquals("AtomicLong", type.name());
    }

    // T5-07 (2026-09-06): Integer.parseInt/Long.parseLong accepted non-ASCII digits that IntegerType/MutableIntType reject.
    @Test
    public void reviewFixes20260906_valueOfUsesNumbersGrammarLikeIntegerType() {
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("\u0661\u0662\u0663"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> Type.of(Long.class).valueOf("\u0661\u0662\u0663"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("\uFF11\uFF12"));
        assertEquals(42, type.valueOf(" 42 ").get());
        assertEquals(-7, type.valueOf("-7").get());
        assertEquals(16, type.valueOf("0x10").get());
        assertEquals(16, type.valueOf("#10").get());
        assertEquals(10, type.valueOf("010").get()); // R9: a leading zero is decimal padding, never octal
        assertEquals(10L, Type.of(Long.class).valueOf("010").longValue());
        assertEquals(1, type.valueOf("1L").get());
        assertEquals(Long.MAX_VALUE, type.valueOf("9223372036854775807").get());
        assertEquals(Long.MIN_VALUE, type.valueOf("-9223372036854775808").get());
        assertNull(type.valueOf(""));
        assertNull(type.valueOf((String) null));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf(" "));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("\t"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("abc"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("1.5"));
        org.junit.jupiter.api.Assertions.assertThrows(ArithmeticException.class, () -> type.valueOf("9223372036854775808"));
    }

    @Test
    public void testValueOfObjectDirectConversions() {
        final Type<java.util.concurrent.atomic.AtomicLong> type = Type.of(java.util.concurrent.atomic.AtomicLong.class);
        org.junit.jupiter.api.Assertions.assertNull(type.valueOf((Object) null));
        final java.util.concurrent.atomic.AtomicLong src = new java.util.concurrent.atomic.AtomicLong(99L);
        final java.util.concurrent.atomic.AtomicLong copy = type.valueOf((Object) src);
        org.junit.jupiter.api.Assertions.assertNotSame(src, copy);
        org.junit.jupiter.api.Assertions.assertEquals(99L, copy.get());
        org.junit.jupiter.api.Assertions.assertEquals(123L, type.valueOf((Object) 123L).get());
        org.junit.jupiter.api.Assertions.assertEquals(45L, type.valueOf((Object) 45).get());
        org.junit.jupiter.api.Assertions.assertEquals(-12L, type.valueOf((Object) (short) -12).get());
        org.junit.jupiter.api.Assertions.assertEquals(7L, type.valueOf((Object) (byte) 7).get());
    }
}
