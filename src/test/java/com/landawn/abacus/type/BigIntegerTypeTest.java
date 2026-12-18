package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.StringWriter;
import java.math.BigInteger;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class BigIntegerTypeTest extends TestBase {

    private final BigIntegerType type = new BigIntegerType();

    @Test
    public void test_clazz() {
        assertEquals(BigInteger.class, type.javaType());
    }

    @Test
    public void test_stringOf() {
        assertEquals("123456789", type.stringOf(new BigInteger("123456789")));
        assertEquals("-987654321", type.stringOf(new BigInteger("-987654321")));
        assertEquals("0", type.stringOf(BigInteger.ZERO));
        assertNull(type.stringOf(null));
    }

    @Test
    public void test_valueOf_String_withWhitespace() {
        assertEquals(new BigInteger("123"), type.valueOf("  123  "));
    }

    @Test
    public void test_valueOf_String_veryLarge() {
        String largeNum = "99999999999999999999999999999999999999";
        assertEquals(new BigInteger(largeNum), type.valueOf(largeNum));
    }

    @Test
    public void test_valueOf_String() {
        assertEquals(new BigInteger("123456789"), type.valueOf("123456789"));
        assertEquals(new BigInteger("-987654321"), type.valueOf("-987654321"));
        assertEquals(BigInteger.ZERO, type.valueOf("0"));
        assertNull(type.valueOf((String) null));
        assertNull(type.valueOf(""));
    }

    @Test
    public void test_valueOf_String_invalid() {
        assertThrows(NumberFormatException.class, () -> type.valueOf("abc"));
    }

    @Test
    public void test_get_ResultSet_byIndex_withWhitespace() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("  42  ");
        assertEquals(new BigInteger("42"), type.get(rs, 1));
    }

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        // Test with BigInteger
        when(rs.getString(1)).thenReturn("999999999999");
        assertEquals(new BigInteger("999999999999"), type.get(rs, 1));

        // Test with null
        when(rs.getString(2)).thenReturn(null);
        assertNull(type.get(rs, 2));

        // Test with empty string
        when(rs.getString(3)).thenReturn("");
        assertNull(type.get(rs, 3));
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        // Test with BigInteger
        when(rs.getString("bigIntCol")).thenReturn("888888888888");
        assertEquals(new BigInteger("888888888888"), type.get(rs, "bigIntCol"));

        // Test with null
        when(rs.getString("nullCol")).thenReturn(null);
        assertNull(type.get(rs, "nullCol"));
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        // Test with value
        BigInteger value = new BigInteger("777777777777");
        type.set(stmt, 1, value);
        verify(stmt).setString(1, "777777777777");

        // Test with null
        type.set(stmt, 2, null);
        verify(stmt).setString(2, null);
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        // Test with value
        BigInteger value = new BigInteger("333333333333");
        type.set(stmt, "param1", value);
        verify(stmt).setString("param1", "333333333333");

        // Test with null
        type.set(stmt, "param2", null);
        verify(stmt).setString("param2", null);
    }

    @Test
    public void jdbcUsesTheSameDecimalFormAsTheTypeHandler() throws SQLException {
        final BigInteger value = new BigInteger("12345") {
            private static final long serialVersionUID = 1L;

            @Override
            public String toString() {
                return "decorated " + super.toString();
            }
        };
        final PreparedStatement byIndex = mock(PreparedStatement.class);
        final CallableStatement byName = mock(CallableStatement.class);

        assertEquals("12345", type.stringOf(value));
        type.set(byIndex, 2, value);
        type.set(byName, "amount", value);
        verify(byIndex).setString(2, "12345");
        verify(byName).setString("amount", "12345");
    }

    @Test
    public void shortSlicesFollowBigIntegerDecimalSyntax() {
        for (final String token : new String[] { "+0", "-0", "007", "-999999999999999999", "9999999999999999999", "٠١٢٣", "  +123456789 ", "-０１２" }) {
            final char[] padded = ("a" + token + "b").toCharArray();
            assertEquals(new BigInteger(token.trim()), type.valueOf(padded, 1, token.length()), token);
        }

        for (final String token : new String[] { " ", "-", "+", "12L", "1D", "0xf", "#ff", "000000000000000000x" }) {
            final char[] padded = ("a" + token + "b").toCharArray();
            assertThrows(NumberFormatException.class, () -> type.valueOf(padded, 1, token.length()), token);
        }
    }

    @Test
    public void test_name() {
        assertEquals("BigInteger", type.name());
    }

    @Test
    public void test_appendTo() throws Exception {
        StringWriter sw = new StringWriter();

        // Test value
        BigInteger value = new BigInteger("111111111111");
        type.appendTo(sw, value);
        assertEquals("111111111111", sw.toString());

        // Test null
        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    private static final class CustomBigInteger extends BigInteger {
        private static final long serialVersionUID = 1L;

        CustomBigInteger(final String val) {
            super(val);
        }
    }

    @Test
    public void test_valueOf_Object() {
        assertNull(type.valueOf((Object) null));

        // Exact BigInteger instance is returned unchanged
        final BigInteger exact = new BigInteger("123456789012345678901234567890");
        assertSame(exact, type.valueOf((Object) exact));

        // BigInteger subclass delegates to super.valueOf(obj) and returns exact BigInteger.class
        final BigInteger sub = new CustomBigInteger("987654321");
        final BigInteger convertedSub = type.valueOf((Object) sub);
        assertEquals(new BigInteger("987654321"), convertedSub);
        assertEquals(BigInteger.class, convertedSub.getClass());
        assertNotSame(sub, convertedSub);

        // Other objects delegate to super.valueOf(obj) or lossless integral fast path
        assertEquals(new BigInteger("42"), type.valueOf((Object) " 42 "));
        assertEquals(new BigInteger("-99"), type.valueOf((Object) Long.valueOf(-99L)));
        assertEquals(BigInteger.valueOf(Byte.MIN_VALUE), type.valueOf((Object) Byte.valueOf(Byte.MIN_VALUE)));
        assertEquals(BigInteger.valueOf(Short.MAX_VALUE), type.valueOf((Object) Short.valueOf(Short.MAX_VALUE)));
        assertEquals(BigInteger.valueOf(Integer.MIN_VALUE), type.valueOf((Object) Integer.valueOf(Integer.MIN_VALUE)));
        assertEquals(BigInteger.valueOf(Long.MIN_VALUE), type.valueOf((Object) Long.valueOf(Long.MIN_VALUE)));
        assertEquals(BigInteger.valueOf(Long.MAX_VALUE), type.valueOf((Object) Long.valueOf(Long.MAX_VALUE)));
        assertSame(BigInteger.ZERO, type.valueOf((Object) Integer.valueOf(0)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) "not-an-int"));
    }

    @Test
    public void test_valueOf_charArray() {
        // Null and zero-length slices return null
        assertNull(type.valueOf((char[]) null, 0, 0));
        assertNull(type.valueOf(new char[0], 0, 0));
        assertNull(type.valueOf("123".toCharArray(), 2, 0));

        // Plain and offset slices
        final char[] buf = "xx-123456789012345678901234567890yy".toCharArray();
        assertEquals(new BigInteger("-123456789012345678901234567890"), type.valueOf(buf, 2, buf.length - 4));

        // Leading/trailing ASCII whitespace (<= ' ') is trimmed in-place
        final char[] padded = "xx \t\r\n\0 987654321 \0\n\r\t yy".toCharArray();
        assertEquals(new BigInteger("987654321"), type.valueOf(padded, 2, padded.length - 4));

        // Whitespace-only and invalid slices throw NumberFormatException
        assertThrows(NumberFormatException.class, () -> type.valueOf("   ".toCharArray(), 0, 3));
        assertThrows(NumberFormatException.class, () -> type.valueOf("12\t \r\n34".toCharArray(), 2, 4));
        assertThrows(NumberFormatException.class, () -> type.valueOf(" 12a3 ".toCharArray(), 0, 6));
        assertThrows(NumberFormatException.class, () -> type.valueOf(" 1.5 ".toCharArray(), 0, 5));

        // Out-of-bounds slices throw IndexOutOfBoundsException
        final char[] shortBuf = "123".toCharArray();
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(shortBuf, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(shortBuf, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(shortBuf, 1, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(shortBuf, 4, 1));
    }
}
