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
import java.math.BigDecimal;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;

public class BigDecimalTypeTest extends TestBase {

    /** Bean with a BigDecimal property for the JSON round trip (T3-03). */
    public static class PaddedDecimalBean {
        private BigDecimal a;

        public BigDecimal getA() {
            return a;
        }

        public void setA(final BigDecimal a) {
            this.a = a;
        }
    }

    private final BigDecimalType type = new BigDecimalType();

    @Test
    public void test_clazz() {
        assertEquals(BigDecimal.class, type.javaType());
    }

    @Test
    public void test_stringOf() {
        assertEquals("123.456", new BigDecimal("123.456").toString());
        assertEquals("123.456", type.stringOf(new BigDecimal("123.456")));
        assertEquals("0", type.stringOf(BigDecimal.ZERO));
        assertNull(type.stringOf(null));
    }

    @Test
    public void test_valueOf_String_withWhitespace() {
        assertEquals(new BigDecimal("123.456"), type.valueOf("  123.456  "));
    }

    @Test
    public void test_valueOf_String_scientificNotation() {
        BigDecimal result = type.valueOf("1.5E+10");
        assertEquals(new BigDecimal("1.5E+10"), result);
    }

    @Test
    public void test_valueOf_String() {
        assertEquals(new BigDecimal("123.456"), type.valueOf("123.456"));
        assertEquals(new BigDecimal("-789.012"), type.valueOf("-789.012"));
        assertEquals(BigDecimal.ZERO, type.valueOf("0"));
        assertNull(type.valueOf((String) null));
        assertNull(type.valueOf(""));
    }

    @Test
    public void test_valueOf_charArray() {
        char[] chars = "999.999".toCharArray();
        assertEquals(new BigDecimal("999.999"), type.valueOf(chars, 0, 7));

        char[] negChars = "-555.555".toCharArray();
        assertEquals(new BigDecimal("-555.555"), type.valueOf(negChars, 0, 8));

        assertNull(type.valueOf(chars, 0, 0));
    }

    @Test
    public void test_valueOf_charArray_null() {
        assertNull(type.valueOf((char[]) null, 0, 0));
    }

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        // Test with BigDecimal
        BigDecimal value = new BigDecimal("12345.6789");
        when(rs.getBigDecimal(1)).thenReturn(value);
        assertEquals(value, type.get(rs, 1));

        // Test with null
        when(rs.getBigDecimal(2)).thenReturn(null);
        assertNull(type.get(rs, 2));
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        // Test with BigDecimal
        BigDecimal value = new BigDecimal("98765.4321");
        when(rs.getBigDecimal("decimalCol")).thenReturn(value);
        assertEquals(value, type.get(rs, "decimalCol"));

        // Test with null
        when(rs.getBigDecimal("nullCol")).thenReturn(null);
        assertNull(type.get(rs, "nullCol"));
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        // Test with value
        BigDecimal value = new BigDecimal("777.888");
        type.set(stmt, 1, value);
        verify(stmt).setBigDecimal(1, value);

        // Test with null
        type.set(stmt, 2, null);
        verify(stmt).setBigDecimal(2, null);
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        // Test with value
        BigDecimal value = new BigDecimal("333.444");
        type.set(stmt, "param1", value);
        verify(stmt).setBigDecimal("param1", value);

        // Test with null
        type.set(stmt, "param2", null);
        verify(stmt).setBigDecimal("param2", null);
    }

    @Test
    public void test_serializeTo_withoutConfig() throws Exception {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        BigDecimal value = new BigDecimal("123.456");

        type.serializeTo(writer, value, null);
        verify(writer).writeCharacter(value.toString());
    }

    @Test
    public void test_serializeTo_withConfig_asPlain() throws Exception {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.isWriteBigDecimalAsPlain()).thenReturn(true);

        BigDecimal value = new BigDecimal("1.23E+3");
        type.serializeTo(writer, value, config);
        verify(writer).writeCharacter(value.toPlainString());
    }

    @Test
    public void test_serializeTo_null() throws Exception {
        CharacterWriter writer = mock(BufferedJsonWriter.class);

        type.serializeTo(writer, null, null);
        verify(writer).write("null".toCharArray());
    }

    @Test
    public void test_serializeTo_nullAsZero() throws Exception {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.isWriteNullNumberAsZero()).thenReturn(true);

        type.serializeTo(writer, null, config);

        verify(writer).write('0');
    }

    @Test
    public void test_name() {
        assertEquals("BigDecimal", type.name());
    }

    @Test
    public void test_appendTo() throws Exception {
        StringWriter sw = new StringWriter();

        // Test value
        BigDecimal value = new BigDecimal("111.222");
        type.appendTo(sw, value);
        assertEquals("111.222", sw.toString());

        // Test null
        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    // ---- review fixes 2026-09-06: T3-03 valueOf(char[], offset, len) trims like valueOf(String) ----

    @Test
    public void reviewFixes20260906_valueOfCharArrayTrimsLikeValueOfString() {
        assertEquals(new BigDecimal("1.5"), type.valueOf(" 1.5 ".toCharArray(), 0, 5));
        assertEquals(new BigDecimal("1.5"), type.valueOf("\t1.5\n".toCharArray(), 0, 5));
        assertEquals(new BigDecimal("-0.25"), type.valueOf("   -0.25".toCharArray(), 0, 8));
        assertEquals(new BigDecimal("1E+3"), type.valueOf("1E+3  ".toCharArray(), 0, 6));
        // the same padded text through both overloads gives the same value, scale included
        assertEquals(type.valueOf("  42.00  "), type.valueOf("  42.00  ".toCharArray(), 0, 9));
        assertEquals(2, type.valueOf("  42.00  ".toCharArray(), 0, 9).scale());
        // unpadded input is unchanged
        assertEquals(new BigDecimal("999.999"), type.valueOf("999.999".toCharArray(), 0, 7));
    }

    @Test
    public void reviewFixes20260906_valueOfCharArrayTrimsOnlyWithinTheRequestedRange() {
        final char[] buf = "xx 1.5 yy".toCharArray();

        assertEquals(new BigDecimal("1.5"), type.valueOf(buf, 2, 5));
        assertEquals(new BigDecimal("1.5"), type.valueOf(buf, 3, 3));
        // the trailing 'y' is inside the range -> still an error
        assertThrows(NumberFormatException.class, () -> type.valueOf(buf, 2, 6));
    }

    // R11: a blank range must fail exactly as valueOf(String) fails - it trims to "" and BigDecimal rejects that.
    // Returning null here would re-open the JSON-vs-XML split the trim was added to close, in the other direction.
    @Test
    public void reviewFixes20260906_valueOfCharArrayBlankRangeIsRejectedLikeValueOfString() {
        assertThrows(NumberFormatException.class, () -> type.valueOf("   "));
        assertThrows(NumberFormatException.class, () -> type.valueOf("   ".toCharArray(), 0, 3));
        assertThrows(NumberFormatException.class, () -> type.valueOf(new char[] { (char) 9, (char) 10, (char) 32 }, 0, 3));
        assertThrows(NumberFormatException.class, () -> type.valueOf("a  b".toCharArray(), 1, 2));
        // only null and a zero-length range are null, exactly as for valueOf(String)
        assertNull(type.valueOf(new char[0], 0, 0));
        assertNull(type.valueOf(null, 0, 0));
        assertNull(type.valueOf(""));
        assertNull(type.valueOf((String) null));
    }

    @Test
    public void reviewFixes20260906_valueOfCharArrayStillRejectsInnerGarbage() {
        assertThrows(NumberFormatException.class, () -> type.valueOf(" 1 5 ".toCharArray(), 0, 5));
        assertThrows(NumberFormatException.class, () -> type.valueOf(" abc ".toCharArray(), 0, 5));
        // NBSP is not trimmed by String.trim() either, so both overloads reject it alike
        assertThrows(NumberFormatException.class, () -> type.valueOf("\u00a01.5".toCharArray(), 0, 4));
        assertThrows(NumberFormatException.class, () -> type.valueOf("\u00a01.5"));
    }

    @Test
    public void reviewFixes20260906_jsonQuotedPaddedValueParsesIntoBigDecimalField() {
        assertEquals(new BigDecimal("1.5"), N.fromJson("{\"a\":\" 1.5 \"}", PaddedDecimalBean.class).getA());
        assertEquals(new BigDecimal("1.5"), N.fromJson("{\"a\":\"1.5\"}", PaddedDecimalBean.class).getA());
        assertNull(N.fromJson("{\"a\":\"\"}", PaddedDecimalBean.class).getA());
        // R11: a blank value is rejected on both paths, so JSON and XML agree
        assertThrows(NumberFormatException.class, () -> N.fromJson("{\"a\":\"   \"}", PaddedDecimalBean.class));
        assertThrows(NumberFormatException.class, () -> N.fromXml("<paddedDecimalBean><a>   </a></paddedDecimalBean>", PaddedDecimalBean.class));
        assertEquals(new BigDecimal("1.5"), N.fromXml("<paddedDecimalBean><a> 1.5 </a></paddedDecimalBean>", PaddedDecimalBean.class).getA());
    }

    private static final class CustomBigDecimal extends BigDecimal {
        private static final long serialVersionUID = 1L;

        CustomBigDecimal(final String val) {
            super(val);
        }
    }

    @Test
    public void test_valueOf_Object() {
        assertNull(type.valueOf((Object) null));

        // Exact BigDecimal instance is returned unchanged
        final BigDecimal exact = new BigDecimal("123.4500");
        assertSame(exact, type.valueOf((Object) exact));

        // BigDecimal subclass is NOT returned as-is; it delegates to super.valueOf(obj) and yields exact BigDecimal.class
        final BigDecimal sub = new CustomBigDecimal("987.65");
        final BigDecimal convertedSub = type.valueOf((Object) sub);
        assertEquals(new BigDecimal("987.65"), convertedSub);
        assertEquals(BigDecimal.class, convertedSub.getClass());
        assertNotSame(sub, convertedSub);

        // Other objects delegate to super.valueOf(obj) or direct integral conversions
        assertEquals(new BigDecimal("42.5"), type.valueOf((Object) " 42.5 "));
        assertEquals(new BigDecimal("100"), type.valueOf((Object) Integer.valueOf(100)));
        assertEquals(new BigDecimal("9223372036854775807"), type.valueOf((Object) Long.MAX_VALUE));
        assertEquals(new BigDecimal("-32768"), type.valueOf((Object) Short.MIN_VALUE));
        assertEquals(new BigDecimal("127"), type.valueOf((Object) Byte.MAX_VALUE));
        assertEquals(new BigDecimal("123456789012345678901234567890"), type.valueOf((Object) new java.math.BigInteger("123456789012345678901234567890")));
        assertEquals(new BigDecimal("3.25"), type.valueOf((Object) Double.valueOf(3.25)));
        assertThrows(NumberFormatException.class, () -> type.valueOf((Object) "not-a-decimal"));
    }

    @Test
    public void testValueOfCharArrayBoundsValidation() {
        final char[] chars = "123.45".toCharArray();
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(chars, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(chars, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(chars, 4, 5));
        assertThrows(IndexOutOfBoundsException.class, () -> type.valueOf(chars, 2, Integer.MAX_VALUE));
    }
}
