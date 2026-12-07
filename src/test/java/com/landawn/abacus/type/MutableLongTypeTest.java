package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.MutableLong;

public class MutableLongTypeTest extends TestBase {

    private MutableLongType mutableLongType;
    private CharacterWriter characterWriter;
    private ResultSet mockResultSet;
    private PreparedStatement mockPreparedStatement;
    private CallableStatement mockCallableStatement;

    @BeforeEach
    public void setUp() {
        mutableLongType = (MutableLongType) createType("MutableLong");
        characterWriter = createCharacterWriter();
        mockResultSet = Mockito.mock(ResultSet.class);
        mockPreparedStatement = Mockito.mock(PreparedStatement.class);
        mockCallableStatement = Mockito.mock(CallableStatement.class);
    }

    @Test
    public void testClazz() {
        Class<MutableLong> clazz = mutableLongType.javaType();
        assertEquals(MutableLong.class, clazz);
    }

    @Test
    public void testIsImmutable() {
        Assertions.assertFalse(mutableLongType.isImmutable());
    }

    @Test
    public void testStringOfNull() {
        String result = mutableLongType.stringOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testStringOfNonNull() {
        MutableLong ml = MutableLong.of(9876543210L);
        String result = mutableLongType.stringOf(ml);
        assertEquals("9876543210", result);
    }

    @Test
    public void testValueOfNull() {
        MutableLong result = mutableLongType.valueOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOfEmptyString() {
        MutableLong result = mutableLongType.valueOf("");
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOfValidString() {
        MutableLong result = mutableLongType.valueOf("123456789012345");
        Assertions.assertNotNull(result);
        assertEquals(123456789012345L, result.value());
    }

    @Test
    public void testValueOfNegativeString() {
        MutableLong result = mutableLongType.valueOf("-9876543210");
        Assertions.assertNotNull(result);
        assertEquals(-9876543210L, result.value());
    }

    @Test
    public void testGetByIndex() throws SQLException {
        Mockito.when(mockResultSet.getLong(1)).thenReturn(999999999L);
        MutableLong result = mutableLongType.get(mockResultSet, 1);
        Assertions.assertNotNull(result);
        assertEquals(999999999L, result.value());
    }

    @Test
    public void testGetByLabel() throws SQLException {
        Mockito.when(mockResultSet.getLong("longColumn")).thenReturn(-555555555L);
        MutableLong result = mutableLongType.get(mockResultSet, "longColumn");
        Assertions.assertNotNull(result);
        assertEquals(-555555555L, result.value());
    }

    @Test
    public void testSetPreparedStatementWithNull() throws SQLException {
        mutableLongType.set(mockPreparedStatement, 1, null);
        Mockito.verify(mockPreparedStatement).setNull(1, Types.BIGINT);
    }

    @Test
    public void testSetPreparedStatementWithNonNull() throws SQLException {
        mutableLongType.set(mockPreparedStatement, 1, MutableLong.of(Long.MAX_VALUE));
        Mockito.verify(mockPreparedStatement).setLong(1, Long.MAX_VALUE);
    }

    @Test
    public void testSetCallableStatementWithNull() throws SQLException {
        mutableLongType.set(mockCallableStatement, "param", null);
        Mockito.verify(mockCallableStatement).setNull("param", Types.BIGINT);
    }

    @Test
    public void testSetCallableStatementWithNonNull() throws SQLException {
        mutableLongType.set(mockCallableStatement, "param", MutableLong.of(Long.MIN_VALUE));
        Mockito.verify(mockCallableStatement).setLong("param", Long.MIN_VALUE);
    }

    @Test
    public void testAppendToWithNull() throws IOException {
        StringWriter writer = new StringWriter();
        mutableLongType.appendTo(writer, null);
        assertEquals("null", writer.toString());
    }

    @Test
    public void testAppendToWithNonNull() throws IOException {
        StringWriter writer = new StringWriter();
        mutableLongType.appendTo(writer, MutableLong.of(100000L));
        assertEquals("100000", writer.toString());
    }

    @Test
    public void testSerializeToWithNull() throws IOException {
        assertDoesNotThrow(() -> {
            mutableLongType.serializeTo(characterWriter, null, null);
        });
    }

    @Test
    public void testSerializeToHonorsNullAndLongStringOptionsTogether() throws IOException {
        JsonXmlSerConfig<?> config = Mockito.mock(JsonXmlSerConfig.class);
        Mockito.when(config.isWriteNullNumberAsZero()).thenReturn(true);
        Mockito.when(config.isWriteLongAsString()).thenReturn(true);
        Mockito.when(config.getStringQuotation()).thenReturn('"');

        mutableLongType.serializeTo(characterWriter, null, config);

        Mockito.verify(characterWriter, Mockito.times(2)).write('"');
        Mockito.verify(characterWriter).write(0L);
    }

    @Test
    public void testSerializeToWithNonNull() throws IOException {
        assertDoesNotThrow(() -> {
            mutableLongType.serializeTo(characterWriter, MutableLong.of(123456L), null);
        });
    }

    // T5-03 (2026-09-06): out-of-range text throws ArithmeticException (Numbers.toXxx contract), not NumberFormatException.
    @Test
    public void reviewFixes20260906_valueOfOutOfRangeThrowsArithmeticException() {
        Assertions.assertThrows(ArithmeticException.class, () -> mutableLongType.valueOf("9223372036854775808"));
        Assertions.assertThrows(ArithmeticException.class, () -> mutableLongType.valueOf("-9223372036854775809"));
        Assertions.assertThrows(NumberFormatException.class, () -> mutableLongType.valueOf("abc"));
        Assertions.assertThrows(NumberFormatException.class, () -> mutableLongType.valueOf(" "));
        assertEquals(Long.MAX_VALUE, mutableLongType.valueOf("9223372036854775807").value());
        Assertions.assertNull(mutableLongType.valueOf(""));
    }

    @Test
    public void testValueOfObjectDirectConversions() {
        Assertions.assertNull(mutableLongType.valueOf((Object) null));
        final MutableLong src = MutableLong.of(77L);
        final MutableLong copy = mutableLongType.valueOf((Object) src);
        Assertions.assertNotSame(src, copy);
        assertEquals(77L, copy.value());
        assertEquals(42L, mutableLongType.valueOf((Object) 42L).value());
        assertEquals(19L, mutableLongType.valueOf((Object) 19).value());
        assertEquals(-5L, mutableLongType.valueOf((Object) (short) -5).value());
        assertEquals(3L, mutableLongType.valueOf((Object) (byte) 3).value());
    }
}
