package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.u.OptionalChar;

public class OptionalCharTypeTest extends TestBase {

    private OptionalCharType optionalCharType;
    private CharacterWriter writer;
    private JsonXmlSerConfig<?> config;

    @BeforeEach
    public void setUp() {
        optionalCharType = (OptionalCharType) createType("OptionalChar");
        writer = createCharacterWriter();
        config = mock(JsonXmlSerConfig.class);
    }

    @Test
    public void testClazz() {
        assertEquals(OptionalChar.class, optionalCharType.javaType());
    }

    @Test
    public void testIsComparable() {
        assertTrue(optionalCharType.isComparable());
    }

    // Family consistency: OptionalChar must require CSV quoting (a char may be ',' or '"').
    @Test
    public void testIsCsvQuoteRequired() {
        assertTrue(optionalCharType.isCsvQuoteRequired());
    }

    @Test
    public void testStringOfWithValue() {
        OptionalChar opt = OptionalChar.of('A');
        assertEquals("A", optionalCharType.stringOf(opt));
    }

    @Test
    public void testStringOfWithNull() {
        assertNull(optionalCharType.stringOf(null));
    }

    @Test
    public void testStringOfWithEmpty() {
        OptionalChar empty = OptionalChar.empty();
        assertNull(optionalCharType.stringOf(empty));
    }

    @Test
    public void testValueOfWithNull() {
        OptionalChar result = optionalCharType.valueOf(null);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testValueOfWithEmptyString() {
        OptionalChar result = optionalCharType.valueOf("");
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testValueOfWithSingleChar() {
        OptionalChar result = optionalCharType.valueOf("X");
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals('X', result.get());
    }

    @Test
    public void testValueOfWithNumberString() {
        OptionalChar result = optionalCharType.valueOf("65");
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals('A', result.get());
    }

    @Test
    public void testGetFromResultSetByIndexWithNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1)).thenReturn(null);

        OptionalChar result = optionalCharType.get(rs, 1);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testGetFromResultSetByIndexWithCharacter() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("Z");

        OptionalChar result = optionalCharType.get(rs, 1);
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals('Z', result.get());
    }

    @Test
    public void testGetFromResultSetByIndexWithInteger() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("a");

        OptionalChar result = optionalCharType.get(rs, 1);
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals('a', result.get());
    }

    @Test
    public void testGetFromResultSetByIndexWithString() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("B");

        OptionalChar result = optionalCharType.get(rs, 1);
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals('B', result.get());
    }

    @Test
    public void testGetFromResultSetByLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("column")).thenReturn("Q");

        OptionalChar result = optionalCharType.get(rs, "column");
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertEquals('Q', result.get());
    }

    @Test
    public void testSetPreparedStatementWithNull() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        optionalCharType.set(stmt, 1, null);
        verify(stmt).setNull(1, java.sql.Types.VARCHAR);
    }

    @Test
    public void testSetPreparedStatementWithEmpty() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        OptionalChar empty = OptionalChar.empty();
        optionalCharType.set(stmt, 1, empty);
        verify(stmt).setNull(1, java.sql.Types.VARCHAR);
    }

    @Test
    public void testSetPreparedStatementWithValue() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        OptionalChar opt = OptionalChar.of('M');
        optionalCharType.set(stmt, 1, opt);
        verify(stmt).setString(1, "M");
    }

    @Test
    public void testSetCallableStatementWithNull() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        optionalCharType.set(stmt, "param", null);
        verify(stmt).setNull("param", java.sql.Types.VARCHAR);
    }

    @Test
    public void testSetCallableStatementWithEmpty() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        OptionalChar empty = OptionalChar.empty();
        optionalCharType.set(stmt, "param", empty);
        verify(stmt).setNull("param", java.sql.Types.VARCHAR);
    }

    @Test
    public void testSetCallableStatementWithValue() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        OptionalChar opt = OptionalChar.of('K');
        optionalCharType.set(stmt, "param", opt);
        verify(stmt).setString("param", "K");
    }

    @Test
    public void testAppendToWithNull() throws IOException {
        StringBuilder sb = new StringBuilder();
        optionalCharType.appendTo(sb, null);
        assertEquals("null", sb.toString());
    }

    @Test
    public void testAppendToWithEmpty() throws IOException {
        StringBuilder sb = new StringBuilder();
        OptionalChar empty = OptionalChar.empty();
        optionalCharType.appendTo(sb, empty);
        assertEquals("null", sb.toString());
    }

    @Test
    public void testAppendToWithValue() throws IOException {
        StringBuilder sb = new StringBuilder();
        OptionalChar opt = OptionalChar.of('$');
        optionalCharType.appendTo(sb, opt);
        assertEquals("$", sb.toString());
    }

    @Test
    public void testSerializeToWithNull() throws IOException {
        optionalCharType.serializeTo(writer, null, config);
        verify(writer).write(any(char[].class));
    }

    @Test
    public void testSerializeToWithEmpty() throws IOException {
        OptionalChar empty = OptionalChar.empty();
        optionalCharType.serializeTo(writer, empty, config);
        verify(writer).write(any(char[].class));
    }

    @Test
    public void testSerializeToWithValueNoQuotation() throws IOException {
        when(config.getCharQuotation()).thenReturn((char) 0);
        OptionalChar opt = OptionalChar.of('@');
        optionalCharType.serializeTo(writer, opt, config);
        verify(writer).writeCharacter('@');
    }

    @Test
    public void testSerializeToWithValueWithQuotation() throws IOException {
        when(config.getCharQuotation()).thenReturn('\'');
        OptionalChar opt = OptionalChar.of('#');
        optionalCharType.serializeTo(writer, opt, config);
        verify(writer, times(2)).write('\'');
        verify(writer).writeCharacter('#');
    }

    @Test
    public void testSerializeToWithNullConfig() throws IOException {
        OptionalChar opt = OptionalChar.of('*');
        optionalCharType.serializeTo(writer, opt, null);
        verify(writer).writeCharacter('*');
    }

    @Test
    public void testSerializeToEscapesSingleQuoteWhenQuotedBySingleQuote() throws IOException {
        when(config.getCharQuotation()).thenReturn('\'');
        OptionalChar opt = OptionalChar.of('\'');
        optionalCharType.serializeTo(writer, opt, config);
        verify(writer, times(2)).write('\'');
        verify(writer).write('\\');
        verify(writer).writeCharacter('\'');
    }

    // T5-05 (2026-09-06): only the first character of a longer column value is kept (documented now).
    @Test
    public void reviewFixes20260906_getMultiCharStringKeepsFirstChar() throws SQLException {
        final ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("AB");
        when(rs.getString("c")).thenReturn("AB");
        when(rs.getString(2)).thenReturn("\uD83D\uDE00");
        when(rs.getString(3)).thenReturn("\u0000x");
        when(rs.getString(4)).thenReturn("");
        when(rs.getString(5)).thenReturn(null);

        assertEquals('A', optionalCharType.get(rs, 1).get());
        assertEquals('A', optionalCharType.get(rs, "c").get());
        assertEquals('\uD83D', optionalCharType.get(rs, 2).get());
        assertEquals('\u0000', optionalCharType.get(rs, 3).get());
        assertTrue(optionalCharType.get(rs, 4).isEmpty());
        assertTrue(optionalCharType.get(rs, 5).isEmpty());
    }

    @Test
    public void testValueOfObjectNumericAndOutOfRange() {
        assertEquals(OptionalChar.empty(), optionalCharType.valueOf((Object) null));
        assertEquals(OptionalChar.of('A'), optionalCharType.valueOf((Object) OptionalChar.of('A')));
        assertEquals(OptionalChar.of('Z'), optionalCharType.valueOf((Object) Character.valueOf('Z')));
        assertEquals(OptionalChar.of('\u0005'), optionalCharType.valueOf((Object) Integer.valueOf(5)));
        assertEquals(OptionalChar.of('A'), optionalCharType.valueOf((Object) Double.valueOf(65.0)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> optionalCharType.valueOf((Object) Integer.valueOf(-1)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> optionalCharType.valueOf((Object) Integer.valueOf(70000)));
    }
}
