package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class StringBufferTypeTest extends TestBase {

    private final StringBufferType stringBufferType = new StringBufferType();

    @Test
    public void testClazz() {
        assertEquals(StringBuffer.class, stringBufferType.javaType());
    }

    @Test
    public void test_clazz() {
        assertNotNull(stringBufferType.javaType());
    }

    @Test
    public void test_stringOf() {
        // Test with null
        assertNull(stringBufferType.stringOf(null));
    }

    @Test
    public void test_valueOf_String() {
        // Test with null
        Object result = stringBufferType.valueOf((String) null);
        // Result may be null or default value depending on type
        assertNull(result);
    }

    @Test
    public void testIsImmutable() {
        assertFalse(stringBufferType.isImmutable());
    }

    @Test
    public void test_name() {
        assertNotNull(stringBufferType.name());
        assertFalse(stringBufferType.name().isEmpty());
    }

    @Test
    public void test_appendTo() throws IOException {
        StringWriter sw = new StringWriter();
        stringBufferType.appendTo(sw, null);
        assertNotNull(sw.toString());
    }

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> stringBufferType.get(rs, 1));
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> stringBufferType.get(rs, "col"));
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> stringBufferType.set(stmt, 1, null));
    }

    @Test
    public void testValueOfCharArraySlice() {
        assertNull(stringBufferType.valueOf((char[]) null, 0, 0));

        final char[] chars = "hello world".toCharArray();
        final StringBuffer slice = stringBufferType.valueOf(chars, 6, 5);
        assertEquals("world", slice.toString());

        final StringBuffer empty = stringBufferType.valueOf(chars, 3, 0);
        assertEquals("", empty.toString());

        assertThrows(IndexOutOfBoundsException.class, () -> stringBufferType.valueOf(chars, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> stringBufferType.valueOf(chars, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> stringBufferType.valueOf(chars, 8, 5));
    }

    @Test
    public void testValueOfObject() {
        assertNull(stringBufferType.valueOf((Object) null));

        final StringBuffer source = new StringBuffer("abc");
        final StringBuffer copy = stringBufferType.valueOf((Object) source);
        assertNotSame(source, copy);
        assertEquals("abc", copy.toString());
        source.append("!");
        assertEquals("abc", copy.toString());

        assertEquals("xyz", stringBufferType.valueOf((Object) new StringBuilder("xyz")).toString());
        assertEquals("plain", stringBufferType.valueOf((Object) "plain").toString());
        assertEquals("123", stringBufferType.valueOf((Object) 123).toString());
    }

    @Test
    public void testAppendToNonNullAndNullDestination() throws IOException {
        final StringWriter sw = new StringWriter();
        stringBufferType.appendTo(sw, new StringBuffer("hello"));
        assertEquals("hello", sw.toString());

        final StringBuilder sb = new StringBuilder();
        stringBufferType.appendTo(sb, new StringBuffer());
        assertEquals("", sb.toString());

        stringBufferType.appendTo(sb, null);
        assertEquals("null", sb.toString());

        assertThrows(NullPointerException.class, () -> stringBufferType.appendTo(null, new StringBuffer("x")));
    }

    @Test
    public void testSerializeToNullAsEmpty() throws IOException {
        final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            final com.landawn.abacus.parser.JsonSerConfig config = com.landawn.abacus.parser.JsonSerConfig.create().setWriteNullStringAsEmpty(true);
            stringBufferType.serializeTo(writer, null, config);
            assertEquals("\"\"", writer.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }

        final com.landawn.abacus.util.BufferedJsonWriter defaultWriter = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            stringBufferType.serializeTo(defaultWriter, null, null);
            assertEquals("null", defaultWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(defaultWriter);
        }
    }

}
