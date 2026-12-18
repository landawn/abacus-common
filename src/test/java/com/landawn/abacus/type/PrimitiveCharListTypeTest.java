package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharacterWriter;

public class PrimitiveCharListTypeTest extends TestBase {

    private final PrimitiveCharListType type = new PrimitiveCharListType();

    @Test
    public void testClazz() {
        assertEquals(CharList.class, type.javaType());
    }

    @Test
    public void testStringOfEmptyList() {
        CharList list = CharList.of(new char[0]);
        assertEquals("[]", type.stringOf(list));
    }

    @Test
    public void testStringOfNonEmptyList() {
        CharList list = CharList.of(new char[] { 'a', 'b', 'c' });
        assertEquals("['a', 'b', 'c']", type.stringOf(list));
    }

    @Test
    public void test_valueOf_String() {
        // Test with null
        Object result = type.valueOf((String) null);
        // Result may be null or default value depending on type
        assertNull(result);
    }

    @Test
    public void testValueOfEmptyString() {
        assertNull(type.valueOf(""));
    }

    @Test
    public void testValueOfEmptyArray() {
        CharList result = type.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testValueOfNonEmptyArray() {
        CharList result = type.valueOf("['a', 'b', 'c']");
        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals('a', result.get(0));
        assertEquals('b', result.get(1));
        assertEquals('c', result.get(2));
    }

    @Test
    public void testAppendToEmptyList() throws IOException {
        StringBuilder sb = new StringBuilder();
        CharList list = CharList.of(new char[0]);
        type.appendTo(sb, list);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendToNonEmptyList() throws IOException {
        StringBuilder sb = new StringBuilder();
        CharList list = CharList.of(new char[] { 'a', 'b', 'c' });
        type.appendTo(sb, list);
        assertEquals("[a, b, c]", sb.toString());
    }

    @Test
    public void testSerializeToEmptyList() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        CharList list = CharList.of(new char[0]);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        type.serializeTo(writer, list, config);
        verify(writer).write('[');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToNonEmptyList() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        CharList list = CharList.of(new char[] { 'a', 'b' });
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        type.serializeTo(writer, list, config);
        verify(writer).write('[');
        verify(writer).writeCharacter('a');
        verify(writer).write(", ");
        verify(writer).writeCharacter('b');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToWithQuotation() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        CharList list = CharList.of(new char[] { 'a' });
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn('\'');

        type.serializeTo(writer, list, config);
        verify(writer).write('[');
        verify(writer, times(2)).write('\'');
        verify(writer).writeCharacter('a');
        verify(writer).write(']');
    }

    @Test
    public void test_name() {
        assertNotNull(type.name());
        assertFalse(type.name().isEmpty());
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.get(rs, "col"));
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.set(stmt, "param", null));
    }

    // T8-09 / T8-13 (documented): a multi-character unquoted token must be a numeric code; blank input is null.
    @Test
    public void reviewFixes20260906_valueOfDocumentedFailureModesAndBlankInput() {
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("[abc]"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("[65536]"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("[-1]"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]"));
        assertEquals(CharList.of('A'), type.valueOf("[65]"));
        assertEquals(CharList.of('a', '中'), type.valueOf("[a, 中]"));
        final CharList special = CharList.of('a', '\'', ',', ' ', '"', '\\', '/', '\b', '\r', '\n', '\t', '\f', (char) 1, (char) 0xD800);
        assertEquals(Type.of(char[].class).stringOf(special.toArray()), type.stringOf(special));
        assertEquals(special, type.valueOf(type.stringOf(special)));

        assertNull(type.valueOf("   "));
        assertNull(type.valueOf(""));
        org.junit.jupiter.api.Assertions.assertTrue(type.valueOf("[ ]").isEmpty());
    }

    @Test
    public void testValueOfMalformedUnicodeEscapeInQuotedElementThrowsIllegalArgumentException() {
        final Type<CharList> charListType = TypeFactory.getType(CharList.class);

        assertThrows(IllegalArgumentException.class, () -> charListType.valueOf("['\\u12']"));
        assertThrows(IllegalArgumentException.class, () -> charListType.valueOf("['a', '\\uZZZZ']"));
        assertEquals(CharList.of('a', (char) 0xE9), charListType.valueOf("['a', '\\u00E9']"));
    }
}
