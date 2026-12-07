package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;

public class BooleanIntTypeTest extends TestBase {

    private final BooleanIntType type = new BooleanIntType();

    @Test
    public void testDefaultValue() {
        Boolean result = type.defaultValue();
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testStringOf_True() {
        String result = type.stringOf(Boolean.TRUE);
        assertEquals("1", result);
    }

    @Test
    public void testStringOf_False() {
        String result = type.stringOf(Boolean.FALSE);
        assertEquals("0", result);
    }

    @Test
    public void testStringOf_Null() {
        String result = type.stringOf(null);
        assertEquals("0", result);
    }

    @Test
    public void testValueOf_One() {
        Boolean result = type.valueOf("1");
        assertEquals(Boolean.TRUE, result);
    }

    @Test
    public void testValueOf_Other() {
        // Every accepted text is read, not only 1/0; text is never parsed as a number (code review 2026-10-05).
        assertEquals(Boolean.TRUE, type.valueOf("Y"));
        assertEquals(Boolean.TRUE, type.valueOf("true"));
        assertEquals(Boolean.FALSE, type.valueOf("-1"));
        assertEquals(Boolean.FALSE, type.valueOf("n"));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf("1.0"));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf("2"));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf("-2"));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf("abc"));
    }

    @Test
    public void testValueOf_CharArray_One() {
        char[] chars = { '1' };
        Boolean result = type.valueOf(chars, 0, 1);
        assertEquals(Boolean.TRUE, result);
    }

    @Test
    public void testValueOf_Zero() {
        Boolean result = type.valueOf("0");
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testValueOf_CharArray_Zero() {
        char[] chars = { '0' };
        Boolean result = type.valueOf(chars, 0, 1);
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testValueOf_CharArray_Empty() {
        char[] chars = { '1' };
        Boolean result = type.valueOf(chars, 0, 0);
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    public void testValueOf_CharArray_MultipleChars() {
        char[] chars = { '1', '0' };
        // Text is never parsed as a number: "10" and "01" are rejected, "-1" is false, and other text is rejected.
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(chars, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(new char[] { '0', '1' }, 0, 2));
        assertEquals(Boolean.FALSE, type.valueOf(new char[] { '-', '1' }, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(new char[] { 'a', 'b' }, 0, 2));
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.get(rs, "col"));
    }

    @Test
    public void testGet_ResultSet_Int_Positive() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt(1)).thenReturn(5);

        Boolean result = type.get(rs, 1);

        assertEquals(Boolean.TRUE, result);
        verify(rs).getInt(1);
    }

    @Test
    public void testGet_ResultSet_Int_Zero() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt(1)).thenReturn(0);

        Boolean result = type.get(rs, 1);

        assertEquals(Boolean.FALSE, result);
        verify(rs).getInt(1);
    }

    @Test
    public void testGet_ResultSet_Int_Negative() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt(1)).thenReturn(-1);

        Boolean result = type.get(rs, 1);

        assertEquals(Boolean.FALSE, result);
        verify(rs).getInt(1);
    }

    @Test
    public void testGet_ResultSet_String() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("columnName")).thenReturn(1);

        Boolean result = type.get(rs, "columnName");

        assertEquals(Boolean.TRUE, result);
        verify(rs).getInt("columnName");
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

        verify(stmt).setInt(1, 1);
    }

    @Test
    public void testSet_PreparedStatement_Int_False() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        type.set(stmt, 1, Boolean.FALSE);

        verify(stmt).setInt(1, 0);
    }

    @Test
    public void testSet_PreparedStatement_Int_Null() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        type.set(stmt, 1, null);

        verify(stmt).setNull(1, Types.INTEGER);
    }

    @Test
    public void testSet_CallableStatement_String_True() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", Boolean.TRUE);

        verify(stmt).setInt("paramName", 1);
    }

    @Test
    public void testSet_CallableStatement_String_False() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", Boolean.FALSE);

        verify(stmt).setInt("paramName", 0);
    }

    @Test
    public void testSet_CallableStatement_String_Null() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", null);

        verify(stmt).setNull("paramName", Types.INTEGER);
    }

    @Test
    public void testAppendTo() throws IOException {
        StringWriter sw = new StringWriter();
        type.appendTo(sw, Boolean.TRUE);
        assertEquals("1", sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, Boolean.FALSE);
        assertEquals("0", sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("0", sw.toString());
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

        verify(mockWriter).write("1");
    }

    @Test
    public void testSerializeTo_WithQuotation() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn('"');

        type.serializeTo(mockWriter, Boolean.FALSE, config);

        verify(mockWriter).write("0");
        verify(mockWriter, times(2)).write('"');
    }

    @Test
    public void testSerializeTo_NullConfig() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();

        type.serializeTo(mockWriter, Boolean.TRUE, null);

        verify(mockWriter).write("1");
    }

    @Test
    public void testIsImmutable() {
        assertTrue(type.isImmutable());
    }

}
