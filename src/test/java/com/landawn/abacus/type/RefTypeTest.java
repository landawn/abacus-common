package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.util.N;

public class RefTypeTest extends TestBase {

    private RefType refType;

    @BeforeEach
    public void setUp() {
        refType = (RefType) createType("Ref");
    }

    @Test
    public void testClazz() {
        assertEquals(Ref.class, refType.javaType());
    }

    @Test
    public void testImplementationHandlerPreservesJdbcValuesAndNulls() throws SQLException {
        final Ref value = mock(Ref.class);
        final Type<Ref> implementationType = TypeFactory.getType(value.getClass());
        final ResultSet rs = mock(ResultSet.class);
        final PreparedStatement statement = mock(PreparedStatement.class);
        final CallableStatement callableStatement = mock(CallableStatement.class);
        when(rs.getRef(1)).thenReturn(value);
        when(rs.getRef("value")).thenReturn(value);

        assertEquals(value.getClass(), implementationType.javaType());
        assertSame(value, implementationType.get(rs, 1));
        assertSame(value, implementationType.get(rs, "value"));
        assertNull(implementationType.get(rs, 2));
        assertNull(implementationType.get(rs, "empty"));

        implementationType.set(statement, 1, value);
        implementationType.set(statement, 2, null);
        implementationType.set(callableStatement, "value", value);
        implementationType.set(callableStatement, "empty", null);

        verify(statement).setRef(1, value);
        verify(statement).setRef(2, null);
        verify(callableStatement).setObject("value", value);
        verify(callableStatement).setObject("empty", null);
        verifyNoInteractions(value);
    }

    @Test
    public void testIsSerializable() {
        assertFalse(refType.isSerializable());
    }

    static Stream<Arguments> stringOfValues() {
        return Stream.of(Arguments.of("referenced value", "referenced value"), Arguments.of(42, "42"),
                Arguments.of(new Object[] { "a", 1, null }, "[\"a\", 1, null]"), Arguments.of(null, null));
    }

    @ParameterizedTest
    @MethodSource("stringOfValues")
    public void testStringOf(final Object payload, final String expected) throws SQLException {
        final Ref value = mock(Ref.class);
        when(value.getObject()).thenReturn(payload);
        final Type<Ref> implementationType = TypeFactory.getType(value.getClass());

        assertEquals(expected, refType.stringOf(value));
        assertEquals(expected, implementationType.stringOf(value));
        assertEquals(expected, N.stringOf(value));
        verify(value, times(3)).getObject();
        verifyNoMoreInteractions(value);
    }

    @Test
    public void testStringOfNull() {
        assertNull(refType.stringOf(null));
    }

    @Test
    public void testStringOfWrapsSqlException() throws SQLException {
        final Ref value = mock(Ref.class);
        final SQLException failure = new SQLException("Cannot read JDBC value", "HY000", 17);
        when(value.getObject()).thenThrow(failure);
        final Type<Ref> implementationType = TypeFactory.getType(value.getClass());

        for (final Type<Ref> handler : java.util.List.of(refType, implementationType)) {
            final UncheckedSQLException thrown = assertThrows(UncheckedSQLException.class, () -> handler.stringOf(value));
            assertSame(failure, thrown.getCause());
            assertEquals("HY000", thrown.getSQLState());
            assertEquals(17, thrown.getErrorCode());
        }
        verify(value, times(2)).getObject();
        verifyNoMoreInteractions(value);
    }

    @Test
    public void testValueOf() {
        assertThrows(UnsupportedOperationException.class, () -> refType.valueOf("test"));
    }

    @Test
    public void testGetByColumnIndex() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        Ref ref = mock(Ref.class);
        when(rs.getRef(1)).thenReturn(ref);

        assertEquals(ref, refType.get(rs, 1));
    }

    @Test
    public void testGetByColumnLabel() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        Ref ref = mock(Ref.class);
        when(rs.getRef("column")).thenReturn(ref);

        assertEquals(ref, refType.get(rs, "column"));
    }

    @Test
    public void testSetPreparedStatement() throws SQLException {
        PreparedStatement stmt = mock(PreparedStatement.class);
        Ref ref = mock(Ref.class);

        refType.set(stmt, 1, ref);
        verify(stmt).setRef(1, ref);
    }

    @Test
    public void testSetCallableStatement() throws SQLException {
        CallableStatement stmt = mock(CallableStatement.class);
        Ref ref = mock(Ref.class);

        refType.set(stmt, "param", ref);
        verify(stmt).setObject("param", ref);
    }

    // FINDING R04-6 (2026-09-08): BlobType/ClobType/NClobType were given a valueOf(Object) identity/null override;
    // RefType was not, so both null and a genuine Ref fell through to AbstractType.valueOf(Object), which
    // renders the value with the handler of its own runtime class and feeds the text to the always-throwing
    // valueOf(String).
    @Test
    public void reviewFixes20260908_valueOfObjectReturnsSameInstanceOrNull() {
        final Ref value = mock(Ref.class);

        assertSame(value, refType.valueOf(value));
        assertNull(refType.valueOf((Object) null));
    }

    @Test
    public void reviewFixes20260908_valueOfObjectRejectsForeignValues() {
        assertThrows(UnsupportedOperationException.class, () -> refType.valueOf((Object) "x"));
        assertThrows(UnsupportedOperationException.class, () -> refType.valueOf(42));
        // the String overload is unchanged
        assertThrows(UnsupportedOperationException.class, () -> refType.valueOf("x"));
    }

    // ---- deep review 2026-10-27 G135 begin ----
    // G135 (G019-02, doc fix): a referenced Struct/Array/Ref/SQLXML/RowId is formatted by its own handler, but the same value
    // nested inside the referenced object (a Struct attribute, an array/collection element) is rejected by the JSON serializer
    // with ParsingException "Unsupported class ...". Pinned as documented.
    @Test
    public void testStringOf_referencedJdbcValueIsFormattedButNestedOneThrowsParsingException() throws SQLException {
        for (final java.util.Map.Entry<String, Object> e : StructTypeTest.nestedJdbcValues().entrySet()) {
            final Object nested = e.getValue();

            final Ref direct = mock(Ref.class);
            when(direct.getObject()).thenReturn(nested);
            assertEquals(N.stringOf(nested), refType.stringOf(direct), e.getKey());

            final java.sql.Struct referencedStruct = mock(java.sql.Struct.class);
            when(referencedStruct.getAttributes()).thenReturn(new Object[] { "Alice", nested });

            for (final Object referent : new Object[] { referencedStruct, new Object[] { nested }, java.util.List.of(nested) }) {
                final Ref value = mock(Ref.class);
                when(value.getObject()).thenReturn(referent);
                final Type<Ref> implementationType = TypeFactory.getType(value.getClass());

                final com.landawn.abacus.exception.ParsingException thrown = assertThrows(com.landawn.abacus.exception.ParsingException.class,
                        () -> refType.stringOf(value), e.getKey());
                org.junit.jupiter.api.Assertions.assertTrue(thrown.getMessage().startsWith("Unsupported class: "), thrown.getMessage());
                assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> implementationType.stringOf(value), e.getKey());
                assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> N.stringOf(value), e.getKey());
            }
        }
    }
    // ---- deep review 2026-10-27 G135 end ----

    private interface RefSubtypeA extends Ref {
    }

    private interface RefSubtypeB extends Ref {
    }

    @Test
    public void testAppendToAndSerializeToSemantics() throws Exception {
        final Ref untouched = mock(Ref.class);
        assertThrows(NullPointerException.class, () -> refType.appendTo(null, untouched));
        assertThrows(NullPointerException.class, () -> refType.serializeTo(null, untouched, null));
        verifyNoInteractions(untouched);

        final StringBuilder sb = new StringBuilder();
        refType.appendTo(sb, null);
        assertEquals("null", sb.toString());

        final Ref refVal = mock(Ref.class);
        when(refVal.getObject()).thenReturn("it's");
        sb.setLength(0);
        refType.appendTo(sb, refVal);
        assertEquals("it's", sb.toString());

        final Ref refReturningNull = mock(Ref.class);
        when(refReturningNull.getObject()).thenReturn(null);
        sb.setLength(0);
        refType.appendTo(sb, refReturningNull);
        assertEquals("null", sb.toString());

        final com.landawn.abacus.parser.JsonSerConfig doubleQuoteConfig = com.landawn.abacus.parser.JsonSerConfig.create();
        final com.landawn.abacus.parser.JsonSerConfig singleQuoteConfig = com.landawn.abacus.parser.JsonSerConfig.create().setStringQuotation('\'');

        final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            refType.serializeTo(writer, null, doubleQuoteConfig);
            assertEquals("null", writer.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }

        final com.landawn.abacus.util.BufferedJsonWriter nullObjWriter = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            refType.serializeTo(nullObjWriter, refReturningNull, doubleQuoteConfig);
            assertEquals("null", nullObjWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(nullObjWriter);
        }

        final com.landawn.abacus.util.BufferedJsonWriter unquotedWriter = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            refType.serializeTo(unquotedWriter, refVal, null);
            assertEquals("it's", unquotedWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(unquotedWriter);
        }

        final com.landawn.abacus.util.BufferedJsonWriter quotedWriter = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            refType.serializeTo(quotedWriter, refVal, singleQuoteConfig);
            assertEquals("'it\\'s'", quotedWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(quotedWriter);
        }

        final Ref failingRef = mock(Ref.class);
        when(failingRef.getObject()).thenThrow(new SQLException("boom"));
        final com.landawn.abacus.util.BufferedJsonWriter failingWriter = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            assertThrows(UncheckedSQLException.class, () -> refType.serializeTo(failingWriter, failingRef, doubleQuoteConfig));
            assertEquals("", failingWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(failingWriter);
        }
    }

    @Test
    public void testSubtypeSpecificValueOfObjectRejectsSiblingRef() {
        final Type<RefSubtypeA> typeA = TypeFactory.getType(RefSubtypeA.class);
        final RefSubtypeA refA = mock(RefSubtypeA.class);
        final RefSubtypeB refB = mock(RefSubtypeB.class);

        assertSame(refA, typeA.valueOf((Object) refA));
        assertNull(typeA.valueOf((Object) null));
        assertThrows(UnsupportedOperationException.class, () -> typeA.valueOf((Object) refB));
        verifyNoInteractions(refA, refB);
    }
}
