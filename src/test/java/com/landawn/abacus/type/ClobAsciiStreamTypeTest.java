package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.Writer;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;

public class ClobAsciiStreamTypeTest extends TestBase {

    private final ClobAsciiStreamType type = new ClobAsciiStreamType();

    @Test
    public void test_get_ResultSet_byLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        // Basic get test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.get(rs, "col"));
    }

    @Test
    public void testGet_ResultSet_Int() throws SQLException, IOException {
        ResultSet rs = mock(ResultSet.class);
        Clob clob = mock(Clob.class);
        InputStream expectedStream = new ByteArrayInputStream("test".getBytes());

        when(rs.getClob(1)).thenReturn(clob);
        when(clob.getAsciiStream()).thenReturn(expectedStream);

        InputStream result = type.get(rs, 1);

        assertEquals("test", new String(result.readAllBytes()));
        result.close();
        verify(rs).getClob(1);
        verify(clob).getAsciiStream();
        verify(clob).free();
    }

    @Test
    public void testGet_ResultSet_Int_NullClob() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getClob(1)).thenReturn(null);

        InputStream result = type.get(rs, 1);

        Assertions.assertNull(result);
        verify(rs).getClob(1);
    }

    @Test
    public void testGet_ResultSet_String() throws SQLException, IOException {
        ResultSet rs = mock(ResultSet.class);
        Clob clob = mock(Clob.class);
        InputStream expectedStream = new ByteArrayInputStream("data".getBytes());

        when(rs.getClob("columnName")).thenReturn(clob);
        when(clob.getAsciiStream()).thenReturn(expectedStream);

        InputStream result = type.get(rs, "columnName");

        assertEquals("data", new String(result.readAllBytes()));
        result.close();
        verify(rs).getClob("columnName");
        verify(clob).getAsciiStream();
        verify(clob).free();
    }

    @Test
    public void test_set_CallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        // Basic set test - actual implementation will vary by type
        assertDoesNotThrow(() -> type.set(stmt, "param", null));
    }

    @Test
    public void testSet_PreparedStatement_Int() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        InputStream stream = new ByteArrayInputStream("test".getBytes());

        type.set(stmt, 1, stream);

        verify(stmt).setAsciiStream(1, stream);
    }

    @Test
    public void testSet_PreparedStatement_Int_Null() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        type.set(stmt, 1, null);

        verify(stmt).setAsciiStream(1, null);
    }

    @Test
    public void testSet_CallableStatement_String() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        InputStream stream = new ByteArrayInputStream("test".getBytes());

        type.set(stmt, "paramName", stream);

        verify(stmt).setAsciiStream("paramName", stream);
    }

    @Test
    public void testSet_PreparedStatement_Int_Int() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        InputStream stream = new ByteArrayInputStream("test".getBytes());

        type.set(stmt, 1, stream, 100);

        verify(stmt).setAsciiStream(1, stream, 100);
    }

    @Test
    public void testSet_CallableStatement_String_Int() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        InputStream stream = new ByteArrayInputStream("test".getBytes());

        type.set(stmt, "paramName", stream, 200);

        verify(stmt).setAsciiStream("paramName", stream, 200);
    }

    @Test
    public void testAppendTo_InputStream() throws IOException {
        StringWriter sw = new StringWriter();
        InputStream stream = new ByteArrayInputStream("Hello ASCII".getBytes());

        type.appendTo(sw, stream);

        assertEquals("Hello ASCII", sw.toString());
    }

    @Test
    public void testAppendTo_Writer() throws IOException {
        Writer mockWriter = mock(Writer.class);
        InputStream stream = new ByteArrayInputStream("Test data".getBytes());

        type.appendTo(mockWriter, stream);
        assertNotNull(stream);
    }

    @Test
    public void testSerializeTo_NoQuotation() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        InputStream stream = new ByteArrayInputStream("ASCII content".getBytes());
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getStringQuotation()).thenReturn((char) 0);

        type.serializeTo(mockWriter, stream, config);

        verify(mockWriter, atLeastOnce()).writeCharacter(any(char[].class), anyInt(), anyInt());
    }

    @Test
    public void testSerializeTo_WithQuotation() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        InputStream stream = new ByteArrayInputStream("data".getBytes());
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getStringQuotation()).thenReturn('"');

        type.serializeTo(mockWriter, stream, config);

        verify(mockWriter, times(2)).write('"');
        verify(mockWriter, atLeastOnce()).writeCharacter(any(char[].class), anyInt(), anyInt());
    }

    @Test
    public void testClob2AsciiStream() throws SQLException, IOException {
        Clob clob = mock(Clob.class);
        InputStream expectedStream = new ByteArrayInputStream("clob data".getBytes());
        when(clob.getAsciiStream()).thenReturn(expectedStream);

        InputStream result = ClobAsciiStreamType.clobToAsciiStream(clob);

        assertEquals("clob data", new String(result.readAllBytes()));
        result.close();
        result.close();
        verify(clob).getAsciiStream();
        verify(clob, times(1)).free();
    }

    @Test
    public void testClob2AsciiStream_Null() throws SQLException {
        InputStream result = ClobAsciiStreamType.clobToAsciiStream(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testClob2AsciiStream_FreesClobWhenOpeningFails() throws SQLException {
        final Clob clob = mock(Clob.class);
        final SQLException openFailure = new SQLException("open");
        when(clob.getAsciiStream()).thenThrow(openFailure);

        assertSame(openFailure, assertThrows(SQLException.class, () -> ClobAsciiStreamType.clobToAsciiStream(clob)));
        verify(clob).free();
    }

    @Test
    public void testClob2AsciiStream_ReportsFreeFailureAsIOException() throws SQLException {
        final Clob clob = mock(Clob.class);
        final SQLException freeFailure = new SQLException("free");
        when(clob.getAsciiStream()).thenReturn(new ByteArrayInputStream(new byte[0]));
        doThrow(freeFailure).when(clob).free();

        final InputStream result = ClobAsciiStreamType.clobToAsciiStream(clob);
        final IOException thrown = assertThrows(IOException.class, result::close);

        assertSame(freeFailure, thrown.getCause());
    }

    /**
     * Bug fix verification: serializeTo declares {@code throws IOException}, so an
     * {@link IOException} raised by the underlying stream must propagate as an
     * {@link IOException} to the caller — not be wrapped/swallowed as
     * {@code UncheckedIOException}.
     */
    @Test
    public void testSerializeTo_IOExceptionPropagates() {
        CharacterWriter mockWriter = createCharacterWriter();
        final IOException expected = new IOException("boom");
        InputStream failingStream = new InputStream() {
            @Override
            public int read() throws IOException {
                throw expected;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                throw expected;
            }
        };

        IOException thrown = Assertions.assertThrows(IOException.class, () -> type.serializeTo(mockWriter, failingStream, null));
        assertEquals(expected, thrown);
    }

    @Test
    public void testSerializeTo_SubclassOverrideHonored() throws IOException {
        final ClobAsciiStreamType custom = new ClobAsciiStreamType() {
            @Override
            public String stringOf(final InputStream x) {
                return "CUSTOM";
            }
        };
        final com.landawn.abacus.util.BufferedJsonWriter jsonWriter = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            custom.serializeTo(jsonWriter, new ByteArrayInputStream("raw".getBytes()), com.landawn.abacus.parser.JsonSerConfig.create());
            assertEquals("\"CUSTOM\"", jsonWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(jsonWriter);
        }
    }

}
