package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class StringBuilderTypeTest extends TestBase {

    private final StringBuilderType stringBuilderType = new StringBuilderType();

    @Test
    public void test_get_ResultSet_byIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> stringBuilderType.get(rs, 1));
    }

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> stringBuilderType.get(rs, "col"));
    }

    @Test
    public void test_set_PreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> stringBuilderType.set(stmt, 1, null));
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> stringBuilderType.set(stmt, "param", null));
    }

    @Test
    public void testValueOfCharArraySlice() {
        assertNull(stringBuilderType.valueOf((char[]) null, 0, 0));

        final char[] chars = "hello world".toCharArray();
        final StringBuilder slice = stringBuilderType.valueOf(chars, 6, 5);
        assertEquals("world", slice.toString());

        final StringBuilder empty = stringBuilderType.valueOf(chars, 3, 0);
        assertEquals("", empty.toString());

        assertThrows(IndexOutOfBoundsException.class, () -> stringBuilderType.valueOf(chars, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> stringBuilderType.valueOf(chars, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> stringBuilderType.valueOf(chars, 8, 5));
    }

    @Test
    public void testValueOfObject() {
        assertNull(stringBuilderType.valueOf((Object) null));

        final StringBuilder source = new StringBuilder("abc");
        final StringBuilder copy = stringBuilderType.valueOf((Object) source);
        assertNotSame(source, copy);
        assertEquals("abc", copy.toString());
        source.append("!");
        assertEquals("abc", copy.toString());

        assertEquals("xyz", stringBuilderType.valueOf((Object) new StringBuffer("xyz")).toString());
        assertEquals("plain", stringBuilderType.valueOf((Object) "plain").toString());
        assertEquals("456", stringBuilderType.valueOf((Object) 456).toString());
    }

    @Test
    public void testAppendToNonNullNullAndNullDestination() throws IOException {
        final StringWriter sw = new StringWriter();
        stringBuilderType.appendTo(sw, new StringBuilder("hello"));
        assertEquals("hello", sw.toString());

        final StringBuilder sb = new StringBuilder();
        stringBuilderType.appendTo(sb, new StringBuilder());
        assertEquals("", sb.toString());

        stringBuilderType.appendTo(sb, null);
        assertEquals("null", sb.toString());

        assertThrows(NullPointerException.class, () -> stringBuilderType.appendTo(null, new StringBuilder("x")));
    }

    @Test
    public void testSerializeToNullAsEmpty() throws IOException {
        final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            final com.landawn.abacus.parser.JsonSerConfig config = com.landawn.abacus.parser.JsonSerConfig.create().setWriteNullStringAsEmpty(true);
            stringBuilderType.serializeTo(writer, null, config);
            assertEquals("\"\"", writer.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }

        final com.landawn.abacus.util.BufferedJsonWriter defaultWriter = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            stringBuilderType.serializeTo(defaultWriter, null, null);
            assertEquals("null", defaultWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(defaultWriter);
        }
    }

}
