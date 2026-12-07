package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.LongList;

public class PrimitiveLongListTypeTest extends TestBase {

    private final PrimitiveLongListType type = new PrimitiveLongListType();

    @Test
    public void testClazz() {
        assertEquals(LongList.class, type.javaType());
    }

    @Test
    public void testGetElementTypeReturnTypeNarrowed() {
        // elementType() is covariantly narrowed to Type<Long> (consistent with the other primitive list types).
        final Type<Long> elementType = type.elementType();
        assertNotNull(elementType);
        assertEquals("long", elementType.name());
        assertEquals(long.class, elementType.javaType());
    }

    @Test
    public void testStringOfEmptyList() {
        LongList list = LongList.of(new long[0]);
        assertEquals("[]", type.stringOf(list));
    }

    @Test
    public void testStringOfNonEmptyList() {
        LongList list = LongList.of(new long[] { 1L, 2L, 3L });
        assertEquals("[1, 2, 3]", type.stringOf(list));
    }

    @Test
    public void testValueOfEmptyString() {
        assertNull(type.valueOf(""));
    }

    @Test
    public void testValueOfEmptyArray() {
        LongList result = type.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testValueOfNonEmptyArray() {
        LongList result = type.valueOf("[1, 2, 3]");
        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals(1L, result.get(0));
        assertEquals(2L, result.get(1));
        assertEquals(3L, result.get(2));
    }

    @Test
    public void testAppendToEmptyList() throws IOException {
        StringBuilder sb = new StringBuilder();
        LongList list = LongList.of(new long[0]);
        type.appendTo(sb, list);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendToNonEmptyList() throws IOException {
        StringBuilder sb = new StringBuilder();
        LongList list = LongList.of(new long[] { 1L, 2L, 3L });
        type.appendTo(sb, list);
        assertEquals("[1, 2, 3]", sb.toString());
    }

    @Test
    public void testSerializeToEmptyList() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        LongList list = LongList.of(new long[0]);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        type.serializeTo(writer, list, config);
        verify(writer).write('[');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToNonEmptyList() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        LongList list = LongList.of(new long[] { 1L, 2L });
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        type.serializeTo(writer, list, config);
        verify(writer).write('[');
        verify(writer).write(1L);
        verify(writer).write(new char[] { ',', ' ' });
        verify(writer).write(2L);
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToHonorsWriteLongAsString() throws IOException {
        com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, LongList.of(9007199254740993L), com.landawn.abacus.parser.JsonSerConfig.create().setWriteLongAsString(true));
            assertEquals("[\"9007199254740993\"]", writer.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }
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

    // T8-09 / T8-13 (documented): overflow is an ArithmeticException (not NumberFormatException); blank input is null.
    @Test
    public void reviewFixes20260906_valueOfDocumentedFailureModesAndBlankInput() {
        org.junit.jupiter.api.Assertions.assertThrows(ArithmeticException.class, () -> type.valueOf("[9223372036854775808]"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("[abc]"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1, ]"));
        assertEquals(LongList.of(Long.MAX_VALUE, Long.MIN_VALUE), type.valueOf("[9223372036854775807, -9223372036854775808]"));

        assertNull(type.valueOf("   "));
        assertNull(type.valueOf(""));
        org.junit.jupiter.api.Assertions.assertTrue(type.valueOf("[ ]").isEmpty());
    }

    // ---- deep review 2026-09-25 G016 begin ----
    // G016-01: a LongList written with writeLongAsString (["1", "2"]) must be readable back, as a value and as a bean property.
    @Test
    public void testValueOf_quotedElementsFromWriteLongAsString() {
        final com.landawn.abacus.parser.JsonSerConfig config = com.landawn.abacus.parser.JsonSerConfig.create().setWriteLongAsString(true);
        final LongList list = LongList.of(9007199254740993L, -2L);

        assertEquals(list, type.valueOf("[\"9007199254740993\", \"-2\"]"));

        assertEquals(list, com.landawn.abacus.util.N.fromJson("[\"9007199254740993\", \"-2\"]", LongList.class));

        final java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("ids", list);
        final String mapJson = com.landawn.abacus.util.N.toJson(map, config);
        assertEquals("{\"ids\": [\"9007199254740993\", \"-2\"]}", mapJson);
        final java.util.Map<String, LongList> back = com.landawn.abacus.util.N.fromJson(mapJson,
                Type.<java.util.Map<String, LongList>> of("Map<String, LongList>"));
        assertEquals(list, back.get("ids"));
    }
    // ---- deep review 2026-09-25 G016 end ----
}
