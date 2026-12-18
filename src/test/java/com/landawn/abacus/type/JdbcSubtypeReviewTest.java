package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.NClob;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.RowId;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Struct;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.ParsingException;

@Tag("unit")
class JdbcSubtypeReviewTest {
    interface DriverBlob extends Blob {
    }

    interface DriverClob extends Clob {
    }

    interface DriverNClob extends NClob {
    }

    interface DriverSQLXML extends SQLXML {
    }

    interface DriverSQLArray extends Array {
    }

    interface DriverRef extends Ref {
    }

    interface DriverStruct extends Struct {
    }

    interface DriverRowId extends RowId {
    }

    @Test
    void rejectsDriverMismatchesBeforeReturningAndReleasesLocators() throws SQLException {
        final ResultSet rs = mock(ResultSet.class);
        final Blob blob = mock(Blob.class);
        when(rs.getBlob(1)).thenReturn(blob);
        assertThrows(ClassCastException.class, () -> new BlobType(DriverBlob.class).get(rs, 1));
        verify(blob).free();

        final Clob clob = mock(Clob.class);
        when(rs.getClob("value")).thenReturn(clob);
        assertThrows(ClassCastException.class, () -> new ClobType(DriverClob.class).get(rs, "value"));
        verify(clob).free();

        final NClob nclob = mock(NClob.class);
        when(rs.getNClob(1)).thenReturn(nclob);
        assertThrows(ClassCastException.class, () -> new NClobType(DriverNClob.class).get(rs, 1));
        verify(nclob).free();

        final SQLXML sqlxml = mock(SQLXML.class);
        when(rs.getSQLXML("value")).thenReturn(sqlxml);
        assertThrows(ClassCastException.class, () -> new SQLXMLType(DriverSQLXML.class).get(rs, "value"));
        verify(sqlxml).free();

        final Array array = mock(Array.class);
        when(rs.getArray(1)).thenReturn(array);
        assertThrows(ClassCastException.class, () -> new SQLArrayType(DriverSQLArray.class).get(rs, 1));
        verify(array).free();

        final Ref ref = mock(Ref.class);
        when(rs.getRef("value")).thenReturn(ref);
        assertThrows(ClassCastException.class, () -> new RefType(DriverRef.class).get(rs, "value"));

        final Struct struct = mock(Struct.class);
        when(rs.getObject(1)).thenReturn(struct);
        assertThrows(ClassCastException.class, () -> new StructType(DriverStruct.class).get(rs, 1));

        final RowId rowid = mock(RowId.class);
        when(rs.getRowId("value")).thenReturn(rowid);
        assertThrows(ClassCastException.class, () -> new RowIdType(DriverRowId.class).get(rs, "value"));

    }

    @Test
    void preservesReleaseFailureOnRejectedLocator() throws SQLException {
        final ResultSet rs = mock(ResultSet.class);
        final Clob foreign = mock(Clob.class);
        final SQLException failure = new SQLException("release");
        when(rs.getClob(1)).thenReturn(foreign);
        doThrow(failure).when(foreign).free();
        final ClassCastException mismatch = assertThrows(ClassCastException.class, () -> new ClobType(DriverClob.class).get(rs, 1));
        assertSame(failure, mismatch.getSuppressed()[0]);
    }

    @Test
    void indirectReferenceCycleFailsAndLeavesNoStaleState() throws SQLException {
        final Ref first = mock(Ref.class);
        final Ref second = mock(Ref.class);
        when(first.getObject()).thenReturn(second);
        when(second.getObject()).thenReturn(first, "done");
        final RefType type = new RefType();
        assertThrows(ParsingException.class, () -> type.stringOf(first));
        assertEquals("done", type.stringOf(first));
    }
}
