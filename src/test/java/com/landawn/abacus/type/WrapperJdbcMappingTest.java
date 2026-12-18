package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;

public class WrapperJdbcMappingTest extends TestBase {
    @ParameterizedTest
    @ValueSource(strings = { "JdkOptional", "Optional", "Nullable", "Holder" })
    void discardedLocatorsPreserveTheNullCheckFailure(String wrapper) throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Blob blob = mock(Blob.class);
        final SQLException failure = new SQLException("status");
        final SQLException release = new SQLException("free");
        when(rs.getBlob(1)).thenReturn(blob);
        when(rs.wasNull()).thenThrow(failure);
        doThrow(release).when(blob).free();

        final Type<?> type = Type.of(wrapper + "<Blob>");
        assertSame(failure, assertThrows(SQLException.class, () -> type.get(rs, 1)));
        assertEquals(List.of(release), List.of(failure.getSuppressed()));
        verify(blob).free();
    }

    @Test
    void repeatedStatusFailureOnFreeCannotFormASuppressionCycle() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Blob blob = mock(Blob.class);
        final InputStream stream = mock(InputStream.class);
        final Clob clob = mock(Clob.class);
        final Reader reader = mock(Reader.class);
        final SQLException status = new SQLException("status");
        final IOException close = new IOException("close");

        when(rs.getBlob(1)).thenReturn(blob);
        when(blob.getBinaryStream()).thenReturn(stream);
        when(rs.getClob("text")).thenReturn(clob);
        when(clob.getCharacterStream()).thenReturn(reader);
        when(rs.wasNull()).thenThrow(status);
        doThrow(status).when(blob).free();
        doThrow(status).when(clob).free();
        doThrow(close).when(reader).close();

        assertSame(status, assertThrows(SQLException.class, () -> Type.of("Optional<BlobInputStream>").get(rs, 1)));
        assertEquals(0, status.getSuppressed().length);
        verify(stream).close();
        verify(blob).free();

        assertSame(status, assertThrows(SQLException.class, () -> Type.of("Holder<ClobReader>").get(rs, "text")));
        assertEquals(List.of(close), List.of(status.getSuppressed()));
        assertEquals(0, close.getSuppressed().length);
        verify(reader).close();
        verify(clob).free();
    }

    @ParameterizedTest
    @ValueSource(strings = { "JdkOptional", "Optional", "Nullable", "Holder" })
    void onlyDiscardedJdbcReadersAreClosedByTheWrapper(String wrapper) throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Clob discarded = mock(Clob.class);
        final Clob accepted = mock(Clob.class);
        final Reader first = mock(Reader.class);
        final Reader second = mock(Reader.class);
        when(rs.getClob("value")).thenReturn(discarded, accepted);
        when(rs.wasNull()).thenReturn(true, false);
        when(discarded.getCharacterStream()).thenReturn(first);
        when(accepted.getCharacterStream()).thenReturn(second);

        final Type<?> type = Type.of(wrapper + "<ClobReader>");
        assertEquals(wrap(wrapper, null), type.get(rs, "value"));
        verify(first).close();
        verify(discarded).free();

        final Reader reader = (Reader) Utils.unwrapValue(type.get(rs, "value"));
        verify(second, never()).close();
        verify(accepted, never()).free();
        reader.close();
        verify(second).close();
        verify(accepted).free();
    }

    @Test
    void failedOuterNullCheckReleasesTheInnerResourceOnlyOnce() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Blob blob = mock(Blob.class);
        final InputStream input = mock(InputStream.class);
        final RuntimeException failure = new IllegalStateException("driver");
        when(rs.getBlob("value")).thenReturn(blob);
        when(blob.getBinaryStream()).thenReturn(input);
        when(rs.wasNull()).thenReturn(false).thenThrow(failure);
        doThrow(failure).when(input).close();

        final Type<?> type = Type.of("Holder<Optional<BlobInputStream>>");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> type.get(rs, "value")));
        assertEquals(0, failure.getSuppressed().length);
        verify(input).close();
        verify(blob).free();
    }

    @Test
    void upperBoundedHandlersReleaseDiscardedResourcesAtEveryWrapperLevel() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final Blob discarded = mock(Blob.class);
        final Blob nested = mock(Blob.class);
        final InputStream input = mock(InputStream.class);
        final SQLException failure = new SQLException("status");
        final SQLException release = new SQLException("free");
        when(rs.getBlob(1)).thenReturn(discarded, nested);
        when(nested.getBinaryStream()).thenReturn(input);
        when(rs.wasNull()).thenReturn(true, false).thenThrow(failure);
        doThrow(release).when(nested).free();

        assertEquals(Optional.empty(), Type.of("Optional<? extends Blob>").get(rs, 1));
        verify(discarded).free();

        final Type<?> type = Type.of("Holder<? extends Optional<? extends BlobInputStream>>");
        assertSame(failure, assertThrows(SQLException.class, () -> type.get(rs, 1)));
        assertSame(release, failure.getSuppressed()[0].getCause());
        verify(input).close();
        verify(nested).free();
    }

    @Test
    void discardedStreamCloseFailureIsReportedAndCustomStreamsAreLeftAlone() throws Exception {
        final ResultSet rs = mock(ResultSet.class);
        final InputStream input = mock(InputStream.class);
        final IOException failure = new IOException("stream");
        when(rs.getBinaryStream(1)).thenReturn(input);
        when(rs.wasNull()).thenReturn(true);
        doThrow(failure).when(input).close();

        final Type<?> type = Type.of("JdkOptional<InputStream>");
        assertSame(failure, assertThrows(SQLException.class, () -> type.get(rs, 1)).getCause());
        verify(input).close();

        final Reader shared = mock(Reader.class);
        final ReaderType custom = new ReaderType() {
            @Override
            public Reader get(final ResultSet ignored, final int index) {
                return shared;
            }
        };
        Utils.isJdbcNull(rs, custom, custom.get(rs, 1));
        verify(shared, never()).close();
    }

    @ParameterizedTest
    @ValueSource(strings = { "JdkOptional", "Optional", "Nullable", "Holder" })
    void emptyWrappersPreserveTheDeclaredNullEncoding(String wrapper) throws Exception {
        final Type<Object> type = Type.of(wrapper + "<Base64Encoded>");
        final CallableStatement stmt = mock(CallableStatement.class);
        type.set(stmt, 1, wrap(wrapper, null));
        type.set(stmt, "value", null);
        verify(stmt).setString(1, "");
        verify(stmt).setString("value", "");
    }

    @ParameterizedTest
    @ValueSource(strings = { "JdkOptional", "Optional", "Nullable", "Holder" })
    void collectionsUseTheirJsonJdbcRepresentation(String wrapper) throws Exception {
        Type<Object> type = TypeFactory.getType(wrapper + "<List<String>>");
        Type<List<String>> element = TypeFactory.getType("List<String>");
        for (List<String> value : List.of(List.<String> of(), List.of("\u6C49\u5B57", "a,b", "\uD83D\uDE00"))) {
            String json = element.stringOf(value);
            PreparedStatement stmt = mock(PreparedStatement.class);
            CallableStatement call = mock(CallableStatement.class);
            type.set(stmt, 1, wrap(wrapper, value));
            type.set(call, "value", wrap(wrapper, value));
            verify(stmt).setString(1, json);
            verify(call).setString("value", json);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString(1)).thenReturn(json);
            when(rs.getString("value")).thenReturn(json);
            assertEquals(json, type.stringOf(type.get(rs, 1)));
            assertEquals(json, type.stringOf(type.get(rs, "value")));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "JdkOptional", "Optional", "Nullable", "Holder" })
    void nullAndEmptyWrappersUseThePrimitiveNullMapping(String wrapper) throws Exception {
        Type<Object> type = TypeFactory.getType(wrapper + "<int>");
        for (Object value : new Object[] { null, wrap(wrapper, null), type.valueOf((String) null) }) {
            PreparedStatement stmt = mock(PreparedStatement.class);
            CallableStatement call = mock(CallableStatement.class);
            type.set(stmt, 1, value);
            type.set(call, "value", value);
            verify(stmt).setNull(1, Types.INTEGER);
            verify(call).setNull("value", Types.INTEGER);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "JdkOptional", "Optional", "Nullable", "Holder" })
    void integerValuesUseNativeBinding(String wrapper) throws Exception {
        Type<Object> type = TypeFactory.getType(wrapper + "<Integer>");
        for (int value : new int[] { Integer.MIN_VALUE, 0, Integer.MAX_VALUE }) {
            PreparedStatement stmt = mock(PreparedStatement.class);
            CallableStatement call = mock(CallableStatement.class);
            type.set(stmt, 1, wrap(wrapper, value));
            type.set(call, "value", wrap(wrapper, value));
            verify(stmt).setInt(1, value);
            verify(call).setInt("value", value);
        }
    }

    private static Object wrap(String wrapper, Object value) {
        return switch (wrapper) {
            case "JdkOptional" -> java.util.Optional.ofNullable(value);
            case "Optional" -> Optional.ofNullable(value);
            case "Nullable" -> Nullable.of(value);
            case "Holder" -> Holder.of(value);
            default -> throw new AssertionError(wrapper);
        };
    }
}
