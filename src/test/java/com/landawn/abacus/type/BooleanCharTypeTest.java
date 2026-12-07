package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;

public class BooleanCharTypeTest extends TestBase {

    private final BooleanCharType type = new BooleanCharType();

    @Test
    public void testClazz() {
        Class<Boolean> result = type.javaType();
        assertEquals(Boolean.class, result);
    }

    @Test
    public void testDefaultValue() {
        Boolean result = type.defaultValue();
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void test_isCsvQuoteRequired() {
        boolean result = type.isCsvQuoteRequired();
        Assertions.assertFalse(result);
    }

    @Test
    public void testStringOf_True() {
        String result = type.stringOf(Boolean.TRUE);
        assertEquals("Y", result);
    }

    @Test
    public void testStringOf_False() {
        String result = type.stringOf(Boolean.FALSE);
        assertEquals("N", result);
    }

    @Test
    public void testStringOf_Null() {
        String result = type.stringOf(null);
        assertEquals("N", result);
    }

    @Test
    public void testValueOf_N() {
        Boolean result = type.valueOf("N");
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testValueOf_Other() {
        // Every accepted text is read, not only Y/N; anything else is rejected (code review 2026-10-05).
        assertEquals(Boolean.TRUE, type.valueOf("1"));
        assertEquals(Boolean.FALSE, type.valueOf("false"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("X"));
    }

    @Test
    public void testValueOf_CharArray_N() {
        char[] chars = { 'N' };
        Boolean result = type.valueOf(chars, 0, 1);
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void test_valueOf_String() {
        // Test with null
        Object result = type.valueOf((String) null);
        // Result may be null or default value depending on type
        assertNotNull(result);
    }

    @Test
    public void testValueOf_Y_Uppercase() {
        Boolean result = type.valueOf("Y");
        assertEquals(Boolean.TRUE, result);
    }

    @Test
    public void testValueOf_Y_Lowercase() {
        Boolean result = type.valueOf("y");
        assertEquals(Boolean.TRUE, result);
    }

    @Test
    public void testValueOf_Null() {
        Boolean result = type.valueOf((String) null);
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testValueOf_CharArray_Y_Uppercase() {
        char[] chars = { 'Y' };
        Boolean result = type.valueOf(chars, 0, 1);
        assertEquals(Boolean.TRUE, result);
    }

    @Test
    public void testValueOf_CharArray_Y_Lowercase() {
        char[] chars = { 'y' };
        Boolean result = type.valueOf(chars, 0, 1);
        assertEquals(Boolean.TRUE, result);
    }

    @Test
    public void testValueOf_CharArray_Null() {
        Boolean result = type.valueOf(null, 0, 0);
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testValueOf_CharArray_Empty() {
        char[] chars = { 'Y' };
        Boolean result = type.valueOf(chars, 0, 0);
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testValueOf_CharArray_MultipleChars() {
        char[] chars = { 'Y', 'E', 'S' };
        // Text that is none of the accepted texts is rejected (code review 2026-10-05).
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf(chars, 0, 3));
        assertEquals(Boolean.TRUE, type.valueOf("TRUE".toCharArray(), 0, 4));
        assertEquals(Boolean.FALSE, type.valueOf("-1".toCharArray(), 0, 2));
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
        when(rs.getString(1)).thenReturn("Y");

        Boolean result = type.get(rs, 1);

        assertEquals(Boolean.TRUE, result);
        verify(rs).getString(1);
    }

    @Test
    public void testGet_ResultSet_Int_N() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("N");

        Boolean result = type.get(rs, 1);

        assertEquals(Boolean.FALSE, result);
        verify(rs).getString(1);
    }

    @Test
    public void testGet_ResultSet_String() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("columnName")).thenReturn("y");

        Boolean result = type.get(rs, "columnName");

        assertEquals(Boolean.TRUE, result);
        verify(rs).getString("columnName");
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.set(stmt, "param", null));
    }

    @Test
    public void testSet_PreparedStatement_Int_True() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        type.set(stmt, 1, Boolean.TRUE);

        verify(stmt).setString(1, "Y");
    }

    @Test
    public void testSet_PreparedStatement_Int_False() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        type.set(stmt, 1, Boolean.FALSE);

        verify(stmt).setString(1, "N");
    }

    @Test
    public void testSet_PreparedStatement_Int_Null() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        type.set(stmt, 1, null);

        verify(stmt).setNull(1, Types.VARCHAR);
    }

    @Test
    public void testSet_CallableStatement_String_True() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", Boolean.TRUE);

        verify(stmt).setString("paramName", "Y");
    }

    @Test
    public void testSet_CallableStatement_String_False() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", Boolean.FALSE);

        verify(stmt).setString("paramName", "N");
    }

    @Test
    public void testSet_CallableStatement_String_Null() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", null);

        verify(stmt).setNull("paramName", Types.VARCHAR);
    }

    @Test
    public void testAppendTo() throws IOException {
        StringWriter sw = new StringWriter();
        type.appendTo(sw, Boolean.TRUE);
        assertEquals("Y", sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, Boolean.FALSE);
        assertEquals("N", sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("N", sw.toString());
    }

    @Test
    public void test_serializeTo() throws IOException {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        type.serializeTo(writer, null, config);
        verify(writer, atLeastOnce()).write(any(String.class));
    }

    @Test
    public void testSerializeTo_NoQuotation() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn((char) 0);

        type.serializeTo(mockWriter, Boolean.TRUE, config);

        verify(mockWriter).write("Y");
    }

    @Test
    public void testSerializeTo_WithQuotation() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn('\'');

        type.serializeTo(mockWriter, Boolean.FALSE, config);

        verify(mockWriter, times(2)).write('\'');
        verify(mockWriter).write("N");
        verify(mockWriter, times(2)).write('\'');
    }

    @Test
    public void testSerializeTo_NullConfig() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();

        type.serializeTo(mockWriter, Boolean.TRUE, null);

        verify(mockWriter).write("Y");
    }

    // --- regression tests for 2026-06-10 deep-review fixes ---

    @Test
    public void testValueOfObjectBooleanAndNumber() {
        // regression: the inherited valueOf(Object) stringified Boolean.TRUE to "true", which the
        // Y/N parser mapped to FALSE; same family bug in BooleanIntType
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.TRUE, type.valueOf(Boolean.TRUE));
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.FALSE, type.valueOf(Boolean.FALSE));
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.TRUE, type.valueOf(1));
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.FALSE, type.valueOf(0));
        org.junit.jupiter.api.Assertions.assertTrue(type.isComparable());

        final BooleanIntType intType = (BooleanIntType) createType("BooleanInt");
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.TRUE, intType.valueOf(Boolean.TRUE));
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.TRUE, intType.valueOf(1));
        // Only 1, 0 and -1 are boolean values (code review 2026-10-05).
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> intType.valueOf(2));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf(2));
        org.junit.jupiter.api.Assertions.assertEquals(Boolean.FALSE, intType.valueOf(0));
        org.junit.jupiter.api.Assertions.assertTrue(intType.isComparable());
    }

    @Test
    public void testBooleanCharValueOfNullObject() {
        assertSame(Boolean.FALSE, new BooleanCharType().valueOf((Object) null));
    }

    @Test
    public void testIsImmutable() {
        Assertions.assertTrue(type.isImmutable());
    }
}
