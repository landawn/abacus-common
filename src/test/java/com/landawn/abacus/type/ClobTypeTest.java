package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import javax.sql.rowset.serial.SerialClob;
import javax.sql.rowset.serial.SerialException;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.Objectory;

public class ClobTypeTest extends TestBase {

    private final ClobType type = new ClobType();

    @Test
    public void testClazz() {
        Class<Clob> result = type.javaType();
        assertEquals(Clob.class, result);
    }

    @Test
    public void testConcreteClobSubclassMetadata() {
        final ClobType subtype = new ClobType(SerialClob.class);

        assertEquals(SerialClob.class, subtype.javaType());
        assertEquals("SerialClob", subtype.name());
    }

    @Test
    public void testStringOf() {
        Clob clob = mock(Clob.class);
        type.stringOf(clob);
        assertNotNull(clob);
    }

    @Test
    public void test_valueOf_String() {
        // Test with null
        assertThrows(UnsupportedOperationException.class, () -> type.valueOf((String) null));
    }

    @Test
    public void testValueOf_Null() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> type.valueOf(null));
    }

    @Test
    public void testValueOf_EmptyString() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> type.valueOf(""));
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
        Clob expectedClob = mock(Clob.class);
        when(rs.getClob(1)).thenReturn(expectedClob);

        Clob result = type.get(rs, 1);

        assertEquals(expectedClob, result);
        verify(rs).getClob(1);
    }

    @Test
    public void testGet_ResultSet_Int_Null() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getClob(1)).thenReturn(null);

        Clob result = type.get(rs, 1);

        Assertions.assertNull(result);
        verify(rs).getClob(1);
    }

    @Test
    public void testGet_ResultSet_String() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        Clob expectedClob = mock(Clob.class);
        when(rs.getClob("columnName")).thenReturn(expectedClob);

        Clob result = type.get(rs, "columnName");

        assertEquals(expectedClob, result);
        verify(rs).getClob("columnName");
    }

    @Test
    public void testGet_ResultSet_String_Null() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getClob("columnName")).thenReturn(null);

        Clob result = type.get(rs, "columnName");

        Assertions.assertNull(result);
        verify(rs).getClob("columnName");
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
        Clob clob = mock(Clob.class);

        type.set(stmt, 1, clob);

        verify(stmt).setClob(1, clob);
    }

    @Test
    public void testSet_PreparedStatement_Int_Null() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);

        type.set(stmt, 1, null);

        verify(stmt).setClob(1, (Clob) null);
    }

    @Test
    public void testSet_CallableStatement_String() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        Clob clob = mock(Clob.class);

        type.set(stmt, "paramName", clob);

        verify(stmt).setClob("paramName", clob);
    }

    @Test
    public void testSet_CallableStatement_String_Null() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);

        type.set(stmt, "paramName", null);

        verify(stmt).setClob("paramName", (Clob) null);
    }

    @Test
    public void test_name() {
        assertNotNull(type.name());
        assertFalse(type.name().isEmpty());
    }

    /**
     * Bug fix: when getSubString() throws and free() also throws, the original
     * exception must not be lost.  The free() exception is attached as suppressed.
     */
    @Test
    public void testStringOf_getSubStringThrows_freeAlsoThrows_primaryExceptionNotLost() throws SQLException {
        final Clob clob = mock(Clob.class);
        final SQLException getSubStringException = new SQLException("getSubString failed");
        final SQLException freeException = new SQLException("free failed");

        when(clob.length()).thenReturn(5L);
        when(clob.getSubString(1, 5)).thenThrow(getSubStringException);
        doThrow(freeException).when(clob).free();

        final UncheckedSQLException thrown = Assertions.assertThrows(UncheckedSQLException.class, () -> type.stringOf(clob));

        // The primary exception (from getSubString) must be the one that propagates
        assertSame(getSubStringException, thrown.getCause());

        // The free() exception must be attached as a suppressed exception, not lost
        final Throwable[] suppressed = thrown.getSuppressed();
        Assertions.assertEquals(1, suppressed.length);
        Assertions.assertInstanceOf(UncheckedSQLException.class, suppressed[0]);
        assertSame(freeException, ((UncheckedSQLException) suppressed[0]).getCause());
    }

    /**
     * Bug fix: when getSubString() succeeds but free() throws, the free() exception
     * is propagated (there is no primary exception to suppress it against).
     */
    @Test
    public void testStringOf_getSubStringSucceeds_freeThrows_freeExceptionPropagates() throws SQLException {
        final Clob clob = mock(Clob.class);
        final SQLException freeException = new SQLException("free failed");

        when(clob.length()).thenReturn(5L);
        when(clob.getSubString(1, 5)).thenReturn("hello");
        doThrow(freeException).when(clob).free();

        final UncheckedSQLException thrown = Assertions.assertThrows(UncheckedSQLException.class, () -> type.stringOf(clob));
        assertSame(freeException, thrown.getCause());
    }

    /**
     * When getSubString() succeeds and free() also succeeds, the content is returned.
     */
    @Test
    public void testStringOf_successPath() throws SQLException {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(5L);
        when(clob.getSubString(1, 5)).thenReturn("hello");

        final String result = type.stringOf(clob);

        Assertions.assertEquals("hello", result);
        verify(clob).free();
    }

    /**
     * When the clob is too large (length > Integer.MAX_VALUE), an UnsupportedOperationException
     * is thrown.  The free() exception (if any) is attached as suppressed.
     */
    @Test
    public void testStringOf_clobTooLarge_throwsUnsupportedOperation() throws SQLException {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(Integer.MAX_VALUE + 1L);

        Assertions.assertThrows(UnsupportedOperationException.class, () -> type.stringOf(clob));
        verify(clob).free();
    }

    @Test
    public void testStringOfPreservesPrimaryRuntimeFailureWhenFreeFailsUnchecked() throws SQLException {
        final Clob clob = mock(Clob.class);
        final RuntimeException primaryFailure = new IllegalArgumentException();
        final AssertionError cleanupFailure = new AssertionError();

        when(clob.length()).thenThrow(primaryFailure);
        doThrow(cleanupFailure).when(clob).free();

        final RuntimeException thrown = Assertions.assertThrows(RuntimeException.class, () -> type.stringOf(clob));

        assertSame(primaryFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(cleanupFailure, thrown.getSuppressed()[0]);
    }

    @Test
    public void testMultipleOperations() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        PreparedStatement stmt = mock(PreparedStatement.class);
        Clob clob1 = mock(Clob.class);
        Clob clob2 = mock(Clob.class);

        when(rs.getClob(1)).thenReturn(clob1);
        when(rs.getClob(2)).thenReturn(clob2);

        Clob result1 = type.get(rs, 1);
        Clob result2 = type.get(rs, 2);

        assertEquals(clob1, result1);
        assertEquals(clob2, result2);

        type.set(stmt, 1, result1);
        type.set(stmt, 2, result2);

        verify(stmt).setClob(1, clob1);
        verify(stmt).setClob(2, clob2);
    }

    // ---- review fixes 2026-09-06: T3-01 (empty lob) and T3-02 (valueOf(Object) must never free) ----

    @Test
    public void reviewFixes20260906_stringOfZeroLengthLobReturnsEmptyWithoutReadingAndStillFrees() throws SQLException {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(0L);

        assertEquals("", type.stringOf(clob));

        verify(clob, never()).getSubString(anyLong(), anyInt());
        verify(clob, times(1)).free();
    }

    @Test
    public void reviewFixes20260906_stringOfEmptySerialClobReturnsEmptyAndFrees() throws SQLException {
        final SerialClob empty = new SerialClob(new char[0]);

        assertEquals("", type.stringOf(empty));

        // freed: SerialClob rejects every call after free()
        Assertions.assertThrows(SerialException.class, empty::length);
    }

    @Test
    public void reviewFixes20260906_stringOfNonEmptySerialClobStillReadsContent() throws SQLException {
        assertEquals("abc", type.stringOf(new SerialClob("abc".toCharArray())));
        assertEquals("hé😀", type.stringOf(new SerialClob("hé😀".toCharArray())));
        assertEquals(" ", type.stringOf(new SerialClob(new char[] { ' ' })));
    }

    @Test
    public void reviewFixes20260906_stringOfLengthOneStillGoesThroughGetSubString() throws SQLException {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(1L);
        when(clob.getSubString(1, 1)).thenReturn("x");

        assertEquals("x", type.stringOf(clob));

        verify(clob).getSubString(1, 1);
        verify(clob).free();
    }

    @Test
    public void reviewFixes20260906_valueOfObjectClobReturnsSameInstanceWithoutTouchingIt() throws SQLException {
        final Clob clob = mock(Clob.class);

        assertSame(clob, type.valueOf(clob));

        verify(clob, never()).free();
        verify(clob, never()).length();
        verify(clob, never()).getSubString(anyLong(), anyInt());
    }

    @Test
    public void reviewFixes20260906_valueOfObjectSerialClobRemainsUsableAfterwards() throws SQLException {
        final SerialClob sc = new SerialClob("hello".toCharArray());

        assertSame(sc, type.valueOf(sc));
        assertEquals(5L, sc.length());
        assertEquals("hello", sc.getSubString(1, 5));
    }

    @Test
    public void reviewFixes20260906_valueOfObjectNonClobThrowsBeforeAnyRead() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> type.valueOf((Object) "x"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> type.valueOf(42));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> type.valueOf(new char[] { 'a' }));
        // the String overload is unchanged
        Assertions.assertThrows(UnsupportedOperationException.class, () -> type.valueOf("x"));
    }

    @Test
    public void reviewFixes20260906_valueOfObjectNullReturnsNull() {
        Assertions.assertNull(type.valueOf((Object) null));
    }

    @Test
    public void reviewFixes20260906_valueOfObjectSubtypeHandlerAcceptsOnlyItsOwnClass() throws SQLException {
        final ClobType serialType = new ClobType(SerialClob.class);
        final SerialClob sc = new SerialClob("ab".toCharArray());
        final Clob foreign = mock(Clob.class);

        assertSame(sc, serialType.valueOf(sc));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> serialType.valueOf(foreign));

        verify(foreign, never()).free();
        verify(foreign, never()).length();
        assertEquals(2L, sc.length());
    }

    @Test
    public void testClobTypeStringOfNull() {
        assertNull(new ClobType().stringOf(null));
    }

    @Test
    public void testClobTypeFreeFailureIsRethrown() throws Exception {
        final SerialClob clob = new SerialClob("ab".toCharArray()) {
            private static final long serialVersionUID = 1L;

            @Override
            public void free() {
                throw new IllegalStateException("free failed");
            }
        };

        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> new ClobType().stringOf(clob));
        assertEquals("free failed", ex.getMessage());
    }

    @Test
    public void testSerializeTo_NullAndNormalValues() throws Exception {
        // Null writer throws NPE without reading or freeing the Clob
        final Clob untouched = mock(Clob.class);
        assertThrows(NullPointerException.class, () -> type.serializeTo(null, untouched, JsonSerConfig.create()));
        verify(untouched, never()).length();
        verify(untouched, never()).free();

        // Null Clob writes "null"
        final BufferedJsonWriter nullWriter = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(nullWriter, null, JsonSerConfig.create());
            assertEquals("null", nullWriter.toString());
        } finally {
            Objectory.recycle(nullWriter);
        }

        // Non-null Clob unquoted (config == null)
        final SerialClob clob1 = new SerialClob("hello".toCharArray());
        final BufferedJsonWriter unquotedWriter = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(unquotedWriter, clob1, null);
            assertEquals("hello", unquotedWriter.toString());
        } finally {
            Objectory.recycle(unquotedWriter);
        }

        // Non-null Clob quoted and escaped (JsonSerConfig defaults to double-quote)
        final SerialClob clob2 = new SerialClob("a\"b".toCharArray());
        final BufferedJsonWriter quotedWriter = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(quotedWriter, clob2, JsonSerConfig.create());
            assertEquals("\"a\\\"b\"", quotedWriter.toString());
        } finally {
            Objectory.recycle(quotedWriter);
        }

        // Subclass returning null from stringOf writes "null"
        final ClobType nullStringClobType = new ClobType() {
            @Override
            public String stringOf(final Clob x) {
                return null;
            }
        };
        final BufferedJsonWriter nullStrWriter = Objectory.createBufferedJsonWriter();
        try {
            nullStringClobType.serializeTo(nullStrWriter, mock(Clob.class), JsonSerConfig.create());
            assertEquals("null", nullStrWriter.toString());
        } finally {
            Objectory.recycle(nullStrWriter);
        }
    }

    @Test
    public void testSerializeTo_FailingClobLeavesNoUnmatchedQuote() throws Exception {
        final Clob failingClob = mock(Clob.class);
        when(failingClob.length()).thenReturn(5L);
        when(failingClob.getSubString(1, 5)).thenThrow(new SQLException("read failure"));

        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            assertThrows(UncheckedSQLException.class, () -> type.serializeTo(writer, failingClob, JsonSerConfig.create()));
            // Must not leave an unmatched opening quotation mark in the writer
            assertEquals("", writer.toString());
            verify(failingClob).free();
        } finally {
            Objectory.recycle(writer);
        }

        final Clob negativeLenClob = mock(Clob.class);
        when(negativeLenClob.length()).thenReturn(-2L);

        final BufferedJsonWriter writer2 = Objectory.createBufferedJsonWriter();
        try {
            assertThrows(UncheckedSQLException.class, () -> type.serializeTo(writer2, negativeLenClob, JsonSerConfig.create()));
            assertEquals("", writer2.toString());
            verify(negativeLenClob).free();
        } finally {
            Objectory.recycle(writer2);
        }

        final Clob anonSubclass = new javax.sql.rowset.serial.SerialClob("abc".toCharArray()) {
        };
        assertFalse(Type.of(anonSubclass.getClass()).name().isEmpty());
    }
}
