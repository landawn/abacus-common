package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.u.OptionalBoolean;

import testfixtures.UtilConverterSources.DriverValue;

public class OptionalBooleanTypeTest extends TestBase {

    private OptionalBooleanType optionalBooleanType;
    private CharacterWriter writer;
    private JsonXmlSerConfig<?> config;

    @BeforeEach
    public void setUp() {
        optionalBooleanType = (OptionalBooleanType) createType("OptionalBoolean");
        writer = createCharacterWriter();
        config = mock(JsonXmlSerConfig.class);
    }

    @Test
    public void testClazz() {
        assertEquals(OptionalBoolean.class, optionalBooleanType.javaType());
    }

    @Test
    public void testIsComparable() {
        assertTrue(optionalBooleanType.isComparable());
    }

    @Test
    public void test_isCsvQuoteRequired() {
        assertFalse(optionalBooleanType.isCsvQuoteRequired());
    }

    @Test
    public void testStringOfWithTrue() {
        OptionalBoolean optTrue = OptionalBoolean.of(true);
        assertEquals("true", optionalBooleanType.stringOf(optTrue));
    }

    @Test
    public void testStringOfWithFalse() {
        OptionalBoolean optFalse = OptionalBoolean.of(false);
        assertEquals("false", optionalBooleanType.stringOf(optFalse));
    }

    @Test
    public void testStringOfWithNull() {
        assertNull(optionalBooleanType.stringOf(null));
    }

    @Test
    public void testStringOfWithEmpty() {
        OptionalBoolean empty = OptionalBoolean.empty();
        assertNull(optionalBooleanType.stringOf(empty));
    }

    @Test
    public void testValueOfWithOtherValues() {
        assertTrue(optionalBooleanType.valueOf("TRUE").get());
        assertTrue(optionalBooleanType.valueOf("True").get());
        assertTrue(optionalBooleanType.valueOf("1").get());
        // "yes" and "no" are not boolean text (code review 2026-10-05).
        assertThrows(IllegalArgumentException.class, () -> optionalBooleanType.valueOf("yes"));
        assertTrue(optionalBooleanType.valueOf("Y").get());
        assertTrue(optionalBooleanType.valueOf("y").get());

        assertFalse(optionalBooleanType.valueOf("FALSE").get());
        assertFalse(optionalBooleanType.valueOf("False").get());
        assertFalse(optionalBooleanType.valueOf("0").get());
        assertThrows(IllegalArgumentException.class, () -> optionalBooleanType.valueOf("no"));
        assertFalse(optionalBooleanType.valueOf("-1").get());
        assertFalse(optionalBooleanType.valueOf("n").get());
        assertFalse(optionalBooleanType.valueOf("N").get());
    }

    @Test
    public void testValueOfWithNull() {
        OptionalBoolean result = optionalBooleanType.valueOf(null);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testValueOfWithEmptyString() {
        OptionalBoolean result = optionalBooleanType.valueOf("");
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testValueOfWithTrue() {
        OptionalBoolean result = optionalBooleanType.valueOf("true");
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertTrue(result.get());
    }

    @Test
    public void testValueOfWithFalse() {
        OptionalBoolean result = optionalBooleanType.valueOf("false");
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertFalse(result.get());
    }

    @Test
    public void testGetTreatsNullConverterResultAsEmpty() throws SQLException {
        N.registerConverter(DriverValue.class, (source, target) -> null);
        final ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1)).thenReturn(new DriverValue());
        when(rs.getObject("flag")).thenReturn(new DriverValue());

        assertTrue(optionalBooleanType.get(rs, 1).isEmpty());
        assertTrue(optionalBooleanType.get(rs, "flag").isEmpty());
    }

    @Test
    public void testGetFromResultSetByIndexWithNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1)).thenReturn(null);

        OptionalBoolean result = optionalBooleanType.get(rs, 1);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testGetFromResultSetByIndexWithBoolean() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1)).thenReturn(Boolean.TRUE);

        OptionalBoolean result = optionalBooleanType.get(rs, 1);
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertTrue(result.get());
    }

    @Test
    public void testGetFromResultSetByIndexWithNonBoolean() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1)).thenReturn("true");

        OptionalBoolean result = optionalBooleanType.get(rs, 1);
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertTrue(result.get());
    }

    @Test
    public void testGetFromResultSetByLabelWithNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("column")).thenReturn(null);

        OptionalBoolean result = optionalBooleanType.get(rs, "column");
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testGetFromResultSetByLabelWithBoolean() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("column")).thenReturn(Boolean.FALSE);

        OptionalBoolean result = optionalBooleanType.get(rs, "column");
        assertNotNull(result);
        assertFalse(result.isEmpty());
        assertFalse(result.get());
    }

    @Test
    public void testSetPreparedStatementWithNull() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        optionalBooleanType.set(stmt, 1, null);
        verify(stmt).setNull(1, java.sql.Types.BOOLEAN);
    }

    @Test
    public void testSetPreparedStatementWithEmpty() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        OptionalBoolean empty = OptionalBoolean.empty();
        optionalBooleanType.set(stmt, 1, empty);
        verify(stmt).setNull(1, java.sql.Types.BOOLEAN);
    }

    @Test
    public void testSetPreparedStatementWithValue() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        OptionalBoolean opt = OptionalBoolean.of(true);
        optionalBooleanType.set(stmt, 1, opt);
        verify(stmt).setBoolean(1, true);
    }

    @Test
    public void testSetCallableStatementWithNull() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        optionalBooleanType.set(stmt, "param", null);
        verify(stmt).setNull("param", java.sql.Types.BOOLEAN);
    }

    @Test
    public void testSetCallableStatementWithEmpty() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        OptionalBoolean empty = OptionalBoolean.empty();
        optionalBooleanType.set(stmt, "param", empty);
        verify(stmt).setNull("param", java.sql.Types.BOOLEAN);
    }

    @Test
    public void testSetCallableStatementWithValue() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        OptionalBoolean opt = OptionalBoolean.of(false);
        optionalBooleanType.set(stmt, "param", opt);
        verify(stmt).setBoolean("param", false);
    }

    @Test
    public void testAppendToWithNull() throws IOException {
        StringBuilder sb = new StringBuilder();
        optionalBooleanType.appendTo(sb, null);
        assertEquals("null", sb.toString());
    }

    @Test
    public void testAppendToWithEmpty() throws IOException {
        StringBuilder sb = new StringBuilder();
        OptionalBoolean empty = OptionalBoolean.empty();
        optionalBooleanType.appendTo(sb, empty);
        assertEquals("null", sb.toString());
    }

    @Test
    public void testAppendToWithTrue() throws IOException {
        StringBuilder sb = new StringBuilder();
        OptionalBoolean opt = OptionalBoolean.of(true);
        optionalBooleanType.appendTo(sb, opt);
        assertEquals("true", sb.toString());
    }

    @Test
    public void testAppendToWithFalse() throws IOException {
        StringBuilder sb = new StringBuilder();
        OptionalBoolean opt = OptionalBoolean.of(false);
        optionalBooleanType.appendTo(sb, opt);
        assertEquals("false", sb.toString());
    }

    @Test
    public void testSerializeToWithNull() throws IOException {
        optionalBooleanType.serializeTo(writer, null, config);
        verify(writer).write(any(char[].class));
    }

    @Test
    public void testSerializeToWithEmpty() throws IOException {
        OptionalBoolean empty = OptionalBoolean.empty();
        optionalBooleanType.serializeTo(writer, empty, config);
        verify(writer).write(any(char[].class));
    }

    @Test
    public void testSerializeToWithTrue() throws IOException {
        OptionalBoolean opt = OptionalBoolean.of(true);
        optionalBooleanType.serializeTo(writer, opt, config);
        verify(writer).write(any(char[].class));
    }

    @Test
    public void testSerializeToWithFalse() throws IOException {
        OptionalBoolean opt = OptionalBoolean.of(false);
        optionalBooleanType.serializeTo(writer, opt, config);
        verify(writer).write(any(char[].class));
    }

    // Bug: valueOf used isEmpty (no trim), so " Y" / blank diverged from AtomicBooleanType.
    @Test
    public void testValueOf_trimsAndTreatsBlankAsEmpty() {
        assertTrue(optionalBooleanType.valueOf("   ").isEmpty());
        assertTrue(optionalBooleanType.valueOf(" Y").get());
        assertTrue(optionalBooleanType.valueOf(" 1 ").get());
        assertTrue(optionalBooleanType.valueOf(" true ").get());
        assertFalse(optionalBooleanType.valueOf(" false ").get());
    }

    // Bug: serializeTo ignored writeNullBooleanAsFalse for null/empty OptionalBoolean.
    @Test
    public void testSerializeTo_nullAndEmpty_honorWriteNullBooleanAsFalse() throws IOException {
        when(config.isWriteNullBooleanAsFalse()).thenReturn(true);

        optionalBooleanType.serializeTo(writer, null, config);
        verify(writer).write(FALSE_CHAR_ARRAY);

        optionalBooleanType.serializeTo(writer, OptionalBoolean.empty(), config);
        verify(writer, org.mockito.Mockito.times(2)).write(FALSE_CHAR_ARRAY);
    }

    // T5-04 (2026-09-06): blank input is treated like empty (documented now); the numeric siblings reject it.
    @Test
    public void reviewFixes20260906_valueOfBlankReturnsEmpty() {
        assertTrue(optionalBooleanType.valueOf(" ").isEmpty());
        assertTrue(optionalBooleanType.valueOf("\t\n").isEmpty());
        assertTrue(optionalBooleanType.valueOf("").isEmpty());
        assertTrue(optionalBooleanType.valueOf((String) null).isEmpty());
        assertTrue(optionalBooleanType.valueOf(" true ").get());
        assertTrue(optionalBooleanType.valueOf(" Y ").get());
        assertFalse(optionalBooleanType.valueOf(" n ").get());
        assertThrows(IllegalArgumentException.class, () -> optionalBooleanType.valueOf(" no "));
    }
}
